/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.viewer.text

import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.SubMenu
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import java8.nio.file.Path
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize
import com.files.manager.R
import com.files.manager.databinding.TextEditorFragmentBinding
import com.files.manager.ui.ThemedFastScroller
import com.files.manager.util.ActionState
import com.files.manager.util.DataState
import com.files.manager.util.ParcelableArgs
import com.files.manager.util.addOnBackPressedCallback
import com.files.manager.util.args
import com.files.manager.util.extraPath
import com.files.manager.util.fadeInUnsafe
import com.files.manager.util.fadeOutUnsafe
import com.files.manager.util.isReady
import com.files.manager.util.showToast
import com.files.manager.util.viewModels
import java.nio.charset.Charset

class TextEditorFragment : Fragment(), ConfirmReloadDialogFragment.Listener,
    ConfirmCloseDialogFragment.Listener {
    private val args by args<Args>()
    private lateinit var argsFile: Path

    private lateinit var binding: TextEditorFragmentBinding

    private lateinit var menuBinding: MenuBinding

    private val viewModel by viewModels { { TextEditorViewModel(argsFile) } }

    private lateinit var onBackPressedCallback: OnBackPressedCallback

    private var isSettingText = false

    private var isLargeFileWarningShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setHasOptionsMenu(true)

        onBackPressedCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                ConfirmCloseDialogFragment.show(this@TextEditorFragment)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        TextEditorFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val argsFile = args.intent.extraPath
        if (argsFile == null) {
            // TODO: Show a toast.
            finish()
            return
        }
        this.argsFile = argsFile

        val activity = requireActivity() as AppCompatActivity
        // The fragment view is created after the activity, so the action bar can be set up
        // directly instead of deferring to a deprecated launchWhenCreated coroutine.
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar!!.setDisplayHomeAsUpEnabled(true)

        // TODO: Move reload-prevent here so that we can also handle save-as, etc. Or maybe just get
        //  rid of the mPathLiveData in TextEditorViewModel.
        ThemedFastScroller.create(binding.scrollView)
        // Manually save and restore state in view model to avoid TransactionTooLargeException.
        binding.textEdit.isSaveEnabled = false
        val textEditSavedState = viewModel.removeEditTextSavedState()
        if (textEditSavedState != null) {
            binding.textEdit.onRestoreInstanceState(textEditSavedState)
        }
        binding.textEdit.doAfterTextChanged {
            if (isSettingText) {
                return@doAfterTextChanged
            }
            // Might happen if the animation is running and user is quick enough.
            if (viewModel.textState.value !is DataState.Success) {
                return@doAfterTextChanged
            }
            viewModel.isTextChanged.value = true
        }

        binding.pageFirst.setOnClickListener { viewModel.firstPage() }
        binding.pagePrevious.setOnClickListener { viewModel.previousPage() }
        binding.pageNext.setOnClickListener { viewModel.nextPage() }
        binding.pageLast.setOnClickListener { viewModel.lastPage() }

        // The back pressed callback and the state collectors are bound to the view lifecycle owner,
        // which only exists once the view has been created; registering them any earlier throws.
        addOnBackPressedCallback(onBackPressedCallback)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isTextChanged.collect {
                        onBackPressedCallback.isEnabled = viewModel.isTextChanged.value
                    }
                }
                launch { viewModel.encoding.collect { onEncodingChanged(it) } }
                launch { viewModel.textState.collect { onTextStateChanged(it) } }
                launch { viewModel.mode.collect { onModeChanged(it) } }
                launch { viewModel.pageState.collect { onPageStateChanged(it) } }
                launch { viewModel.isTextChanged.collect { onIsTextChangedChanged(it) } }
                launch { viewModel.writeFileState.collect { onWriteFileStateChanged(it) } }
            }
        }

        // TODO: Request storage permission if not granted.
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        if (viewModel.mode.value == TextEditorViewModel.Mode.Editable) {
            viewModel.setEditTextSavedState(binding.textEdit.onSaveInstanceState())
        } else {
            viewModel.removeEditTextSavedState()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        menuBinding = MenuBinding.inflate(menu, inflater)
    }

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)

        updateSaveMenuItem()
        updateEncodingMenuItems()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_save -> {
                save()
                true
            }
            R.id.action_reload -> {
                onReload()
                true
            }
            Menu.FIRST -> {
                viewModel.encoding.value = Charset.forName(item.titleCondensed!!.toString())
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    fun onSupportNavigateUp(): Boolean {
        if (onBackPressedCallback.isEnabled) {
            onBackPressedCallback.handleOnBackPressed()
            return true
        }
        return false
    }

    override fun finish() {
        requireActivity().finish()
    }

    private fun onEncodingChanged(encoding: Charset) {
        updateEncodingMenuItems()
    }

    private fun updateEncodingMenuItems() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        val charsetName = viewModel.encoding.value.name()
        val charsetItem = menuBinding.encodingSubMenu.children
            .find { it.titleCondensed == charsetName }!!
        charsetItem.isChecked = true
    }

    private fun onTextStateChanged(state: DataState<String>) {
        updateTitle()
        when (state) {
            is DataState.Loading -> {
                if (viewModel.mode.value == TextEditorViewModel.Mode.Paged) {
                    return
                }
                binding.progress.fadeInUnsafe()
                binding.errorText.fadeOutUnsafe()
                binding.textEdit.fadeOutUnsafe()
            }
            is DataState.Success -> {
                if (viewModel.mode.value == TextEditorViewModel.Mode.Paged) {
                    return
                }
                binding.progress.fadeOutUnsafe()
                binding.errorText.fadeOutUnsafe()
                binding.textEdit.fadeInUnsafe()
                if (!viewModel.isTextChanged.value) {
                    setText(state.data)
                }
            }
            is DataState.Error -> {
                state.throwable.printStackTrace()
                binding.progress.fadeOutUnsafe()
                binding.errorText.fadeInUnsafe()
                binding.errorText.text = state.throwable.toString()
                binding.textEdit.fadeOutUnsafe()
            }
        }
    }

    private fun onModeChanged(mode: TextEditorViewModel.Mode) {
        if (!this::binding.isInitialized) {
            return
        }
        when (mode) {
            TextEditorViewModel.Mode.Loading -> {
                binding.pageBar.isVisible = false
                binding.largeText.isVisible = false
            }
            TextEditorViewModel.Mode.Editable -> {
                binding.pageBar.isVisible = false
                binding.largeText.isVisible = false
                val size = viewModel.size.value
                if (!isLargeFileWarningShown && size > TextEditorViewModel.LARGE_FILE_WARNING_SIZE) {
                    isLargeFileWarningShown = true
                    showToast(
                        getString(
                            R.string.text_editor_large_file_warning_format,
                            Formatter.formatFileSize(requireContext(), size)
                        )
                    )
                }
            }
            TextEditorViewModel.Mode.Paged -> {
                binding.pageBar.isVisible = true
                binding.textEdit.isVisible = false
                val size = viewModel.size.value
                if (!isLargeFileWarningShown) {
                    isLargeFileWarningShown = true
                    showToast(
                        getString(
                            R.string.text_editor_large_file_read_only_format,
                            Formatter.formatFileSize(requireContext(), size)
                        )
                    )
                }
            }
        }
        updateSaveMenuItem()
    }

    private fun onPageStateChanged(state: DataState<TextEditorViewModel.Page>) {
        if (!this::binding.isInitialized) {
            return
        }
        when (state) {
            is DataState.Loading -> {
                if (viewModel.mode.value != TextEditorViewModel.Mode.Paged) {
                    return
                }
                binding.progress.fadeInUnsafe()
                binding.errorText.fadeOutUnsafe()
                binding.largeText.fadeOutUnsafe()
            }
            is DataState.Success -> {
                if (viewModel.mode.value != TextEditorViewModel.Mode.Paged) {
                    return
                }
                binding.progress.fadeOutUnsafe()
                binding.errorText.fadeOutUnsafe()
                binding.largeText.fadeInUnsafe()
                binding.largeText.text = state.data.text
                binding.scrollView.scrollTo(0, 0)
                updatePageBar(state.data)
            }
            is DataState.Error -> {
                state.throwable.printStackTrace()
                binding.progress.fadeOutUnsafe()
                binding.errorText.fadeInUnsafe()
                binding.errorText.text = state.throwable.toString()
                binding.largeText.fadeOutUnsafe()
            }
        }
    }

    private fun updatePageBar(page: TextEditorViewModel.Page) {
        binding.pageIndicator.text = getString(
            R.string.text_editor_page_format, page.pageNumber, page.percent
        )
        binding.pageFirst.isEnabled = !page.isFirst
        binding.pagePrevious.isEnabled = !page.isFirst
        binding.pageNext.isEnabled = !page.isLast
        binding.pageLast.isEnabled = !page.isLast
    }

    private fun setText(text: String?) {
        // This is also called after saving because we'll be updating our state of the unchanged
        // text, but we don't want to call TextView.setText() again which resets things like cursor
        // position.
        if (binding.textEdit.text.toString() != text) {
            isSettingText = true
            binding.textEdit.setText(text)
            isSettingText = false
        }
        viewModel.isTextChanged.value = false
    }

    private fun onIsTextChangedChanged(changed: Boolean) {
        updateTitle()
    }

    private fun updateTitle() {
        val fileName = viewModel.file.value.fileName.toString()
        val changed = viewModel.isTextChanged.value
        requireActivity().title = getString(
            if (changed) {
                R.string.text_editor_title_changed_format
            } else {
                R.string.text_editor_title_format
            }, fileName
        )
    }

    private fun onReload() {
        if (viewModel.isTextChanged.value) {
            ConfirmReloadDialogFragment.show(this)
        } else {
            reload()
        }
    }

    override fun reload() {
        viewModel.isTextChanged.value = false
        viewModel.reload()
    }

    private fun save() {
        if (viewModel.mode.value != TextEditorViewModel.Mode.Editable) {
            return
        }
        val text = binding.textEdit.text.toString()
        viewModel.writeFile(argsFile, text, requireContext())
    }

    private fun onWriteFileStateChanged(state: ActionState<Pair<Path, String>, Unit>) {
        when (state) {
            is ActionState.Ready, is ActionState.Running -> updateSaveMenuItem()
            is ActionState.Success -> {
                showToast(R.string.text_editor_save_success)
                viewModel.finishWritingFile()
                viewModel.isTextChanged.value = false
            }
            // The error will be toasted by service so we should never show it in UI.
            is ActionState.Error -> viewModel.finishWritingFile()
        }
    }

    private fun updateSaveMenuItem() {
        if (!this::menuBinding.isInitialized) {
            return
        }
        // Saving is only meaningful in the editable mode; paged files are opened read-only.
        menuBinding.saveItem.isEnabled = viewModel.writeFileState.value.isReady &&
            viewModel.mode.value == TextEditorViewModel.Mode.Editable
    }

    @Parcelize
    class Args(val intent: Intent) : ParcelableArgs

    private class MenuBinding private constructor(
        val menu: Menu,
        val saveItem: MenuItem,
        val encodingSubMenu: SubMenu
    ) {
        companion object {
            fun inflate(menu: Menu, inflater: MenuInflater): MenuBinding {
                inflater.inflate(R.menu.text_editor, menu)
                val encodingSubMenu = menu.findItem(R.id.action_encoding).subMenu!!
                for ((charsetName, charset) in Charset.availableCharsets()) {
                    // HACK: Use titleCondensed to store charset name.
                    encodingSubMenu.add(Menu.NONE, Menu.FIRST, Menu.NONE, charset.displayName())
                        .titleCondensed = charsetName
                }
                encodingSubMenu.setGroupCheckable(Menu.NONE, true, true)
                return MenuBinding(menu, menu.findItem(R.id.action_save), encodingSubMenu)
            }
        }
    }
}
