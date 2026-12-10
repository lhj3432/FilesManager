/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.viewer.image

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.widget.ViewPager2
import dev.chrisbanes.insetter.applySystemWindowInsetsToPadding
import java8.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.WriteWith
import me.minetsh.imaging.IMGEditActivity
import com.files.manager.R
import com.files.manager.databinding.ImageViewerFragmentBinding
import com.files.manager.file.fileProviderUri
import com.files.manager.provider.common.delete
import com.files.manager.provider.common.newInputStream
import com.files.manager.provider.common.newOutputStream
import com.files.manager.ui.DepthPageTransformer
import com.files.manager.util.ParcelableArgs
import com.files.manager.util.ParcelableListParceler
import com.files.manager.util.ParcelableState
import com.files.manager.util.args
import com.files.manager.util.createSendImageIntent
import com.files.manager.util.extraPath
import com.files.manager.util.extraPathList
import com.files.manager.util.finish
import com.files.manager.util.getState
import com.files.manager.util.mediumAnimTime
import com.files.manager.util.putState
import com.files.manager.util.showToast
import com.files.manager.util.startActivitySafe
import com.files.manager.util.withChooser
import me.zhanghai.android.systemuihelper.SystemUiHelper
import java.io.File
import java.io.IOException

class ImageViewerFragment : Fragment(), ConfirmDeleteDialogFragment.Listener {
    private val args by args<Args>()
    private val argsPaths by lazy { args.intent.extraPathList }

    private lateinit var paths: MutableList<Path>

    private lateinit var binding: ImageViewerFragmentBinding

    private lateinit var systemUiHelper: SystemUiHelper

    private lateinit var adapter: ImageViewerAdapter

    private var editTargetPath: Path? = null

    private var editSourceFile: File? = null

    private var editResultFile: File? = null

    private val editImageLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val targetPath = editTargetPath ?: return@registerForActivityResult
            val sourceFile = editSourceFile
            val resultFile = editResultFile ?: return@registerForActivityResult
            editTargetPath = null
            editSourceFile = null
            editResultFile = null
            if (result.resultCode != Activity.RESULT_OK || !resultFile.isFile
                || resultFile.length() == 0L
            ) {
                sourceFile?.delete()
                resultFile.delete()
                return@registerForActivityResult
            }
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    // Read the edited image before opening the target for writing, so that a
                    // decode failure cannot truncate the original file.
                    val bytes = withContext(Dispatchers.IO) { resultFile.readBytes() }
                    withContext(Dispatchers.IO) {
                        targetPath.newOutputStream().use { it.write(bytes) }
                    }
                    if (::adapter.isInitialized) {
                        adapter.replace(paths)
                    }
                    showToast(R.string.image_edit_save_success)
                } catch (e: Exception) {
                    e.printStackTrace()
                    // Best effort restore from the copy taken before editing.
                    if (sourceFile != null) {
                        try {
                            withContext(Dispatchers.IO) {
                                sourceFile.inputStream().use { input ->
                                    targetPath.newOutputStream().use { output ->
                                        input.copyTo(output)
                                    }
                                }
                            }
                        } catch (restoreError: Exception) {
                            restoreError.printStackTrace()
                        }
                    }
                    showToast(e.toString())
                } finally {
                    sourceFile?.delete()
                    resultFile.delete()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        paths = (savedInstanceState?.getState<State>()?.paths ?: argsPaths).toMutableList()

        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        ImageViewerFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        if (paths.isEmpty()) {
            // TODO: Show a toast.
            finish()
            return
        }

        val activity = activity as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar!!.setDisplayHomeAsUpEnabled(true)
        // Our app bar will draw the status bar background.
        activity.window.statusBarColor = Color.TRANSPARENT
        binding.appBarLayout.applySystemWindowInsetsToPadding(left = true, top = true, right = true)
        systemUiHelper = SystemUiHelper(
            activity, SystemUiHelper.LEVEL_IMMERSIVE, SystemUiHelper.FLAG_IMMERSIVE_STICKY
        ) { visible: Boolean ->
            binding.appBarLayout.animate()
                .alpha(if (visible) 1f else 0f)
                .translationY(if (visible) 0f else -binding.appBarLayout.bottom.toFloat())
                .setDuration(mediumAnimTime.toLong())
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        }
        // This will set up window flags.
        systemUiHelper.show()
        adapter = ImageViewerAdapter(viewLifecycleOwner) { systemUiHelper.toggle() }.apply {
            replace(paths)
        }
        binding.viewPager.apply {
            // 1 is the default for the old androidx.viewpager.widget.ViewPager.
            offscreenPageLimit = 1
            adapter = this@ImageViewerFragment.adapter
            // ViewPager saves its position and will restore it later.
            setCurrentItem(args.position, false)
            setPageTransformer(DepthPageTransformer)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    updateTitle()
                }
            })
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)

        if (paths.isEmpty()) {
            // We did finish the activity in onActivityCreated(), however we will still be called
            // here before the activity is actually finished.
            return
        }

        updateTitle()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)

        outState.putState(State(paths))
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        inflater.inflate(R.menu.image_viewer, menu)
        // Handle the edit action directly so that it cannot be consumed by another menu
        // dispatcher (which would fall through to the file list instead of the editor).
        menu.findItem(R.id.action_edit_image)?.setOnMenuItemClickListener {
            editImage()
            true
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.action_edit_image -> {
                editImage()
                true
            }
            R.id.action_delete -> {
                confirmDelete()
                true
            }
            R.id.action_share -> {
                share()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    private fun editImage() {
        val path = currentPath
        val extension = path.fileName.toString().substringAfterLast('.', "").lowercase()
        if (extension !in EDITABLE_IMAGE_EXTENSIONS) {
            showToast(R.string.image_edit_unsupported_format)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val appContext = context ?: return@launch
            val timestamp = System.currentTimeMillis()
            val sourceFile = File(appContext.cacheDir, "image_edit_source_$timestamp.$extension")
            val resultFile = File(appContext.cacheDir, "image_edit_result_$timestamp.$extension")
            try {
                withContext(Dispatchers.IO) {
                    path.newInputStream().use { input ->
                        sourceFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                sourceFile.delete()
                showToast(e.toString())
                return@launch
            }
            editTargetPath = path
            editSourceFile = sourceFile
            editResultFile = resultFile
            val intent = Intent(appContext, IMGEditActivity::class.java)
                .putExtra(IMGEditActivity.EXTRA_IMAGE_PATH, sourceFile.absolutePath)
                .putExtra(IMGEditActivity.EXTRA_IMAGE_SAVE_PATH, resultFile.absolutePath)
            try {
                editImageLauncher.launch(intent)
            } catch (e: Exception) {
                e.printStackTrace()
                editTargetPath = null
                editSourceFile = null
                editResultFile = null
                sourceFile.delete()
                resultFile.delete()
                showToast(e.toString())
            }
        }
    }

    private fun confirmDelete() {
        ConfirmDeleteDialogFragment.show(currentPath, this)
    }

    override fun delete(path: Path) {
        try {
            path.delete()
        } catch (e: IOException) {
            e.printStackTrace()
            showToast(e.toString())
            return
        }
        paths.removeAll(listOf(path))
        if (paths.isEmpty()) {
            finish()
            return
        }
        adapter.replace(paths)
        // ViewPager only asynchronously sets current item to 0, which isn't a desirable behavior
        // for us and will make updateTitle() crash for index out of bounds.
        if (binding.viewPager.currentItem > paths.lastIndex) {
            binding.viewPager.currentItem = paths.lastIndex
        }
        updateTitle()
        // Work around blank screen due to ViewPager2.PageTransformer not being called (and thus the
        // next item keeps its 0 alpha) when we have offscreenPageLimit = 1.
        binding.viewPager.doOnPreDraw { binding.viewPager.requestTransform() }
    }

    private fun updateTitle() {
        val path = currentPath
        requireActivity().title = path.fileName.toString()
        val size = paths.size
        binding.toolbar.subtitle = if (size > 1) {
            getString(
                R.string.image_viewer_subtitle_format, binding.viewPager.currentItem + 1, size
            )
        } else {
            null
        }
    }

    private fun share() {
        val path = currentPath
        val intent = path.fileProviderUri.createSendImageIntent()
            .apply { extraPath = path }
            .withChooser()
        startActivitySafe(intent)
    }

    private val currentPath: Path
        get() = paths[binding.viewPager.currentItem]

    @Parcelize
    class Args(val intent: Intent, val position: Int) : ParcelableArgs

    @Parcelize
    private class State(val paths: @WriteWith<ParcelableListParceler> List<Path>) : ParcelableState

    companion object {
        // BitmapFactory based editor: animated / vector formats are not supported.
        private val EDITABLE_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    }
}
