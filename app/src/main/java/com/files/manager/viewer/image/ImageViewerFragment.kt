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
import com.files.manager.provider.common.exists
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

    private var editOriginalPath: Path? = null

    private var editSourceFile: File? = null

    private var editResultFile: File? = null

    private val editImageLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val originalPath = editOriginalPath
            val resultFile = editResultFile
            editOriginalPath = null
            editSourceFile = null
            editResultFile = null
            if (originalPath == null || resultFile == null
                || result.resultCode != Activity.RESULT_OK || !resultFile.isFile
                || resultFile.length() == 0L
            ) {
                // Canceled, failed, or the session state was lost (e.g. the viewer was recreated
                // while the editor was open): drop all scratch files right away.
                cleanUpImageEditTempFiles()
                return@registerForActivityResult
            }
            viewLifecycleOwner.lifecycleScope.launch {
                var savedPath: Path? = null
                try {
                    // Read the edited image before opening the destination for writing.
                    val bytes = withContext(Dispatchers.IO) { resultFile.readBytes() }
                    savedPath = withContext(Dispatchers.IO) {
                        val target = editedCopyPath(originalPath)
                        target.newOutputStream().use { it.write(bytes) }
                        target
                    }
                    savedPath?.let { saved ->
                        showToast(
                            getString(R.string.image_edit_save_as_success, saved.fileName)
                        )
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    // Remove a partially written copy; the original image is never modified.
                    savedPath?.let { path ->
                        try {
                            withContext(Dispatchers.IO) { path.delete() }
                        } catch (deleteError: Exception) {
                            deleteError.printStackTrace()
                        }
                    }
                    showToast(e.toString())
                } finally {
                    // Only the saved copy in the original directory survives; every scratch file
                    // is removed as soon as the editor is closed.
                    cleanUpImageEditTempFiles()
                }
            }
        }

    /**
     * Deletes every temporary file the image editor produced. The sweep also covers files left by
     * a session whose state was lost (rotation or process recreation), so nothing is kept around
     * once the editor is closed.
     */
    private fun cleanUpImageEditTempFiles() {
        editSourceFile = null
        editResultFile = null
        val cacheDir = context?.applicationContext?.cacheDir ?: return
        ImageEditTempFiles.cleanUp(cacheDir)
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

    override fun onDestroy() {
        super.onDestroy()

        val activity = activity
        if (activity != null && activity.isChangingConfigurations) {
            // The fragment is only being recreated (rotation): the editor may still be open and
            // needs its scratch files, so keep them.
            return
        }
        // The viewer is going away for good: release everything the image editor produced.
        editOriginalPath = null
        cleanUpImageEditTempFiles()
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)

        inflater.inflate(R.menu.image_viewer, menu)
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

    private fun editedCopyPath(original: Path): Path {
        val fileName = original.fileName.toString()
        val dotIndex = fileName.lastIndexOf('.')
        val baseName = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        val extension = if (dotIndex > 0) fileName.substring(dotIndex) else ""
        val parent = original.parent
            ?: throw IOException("Cannot determine the directory of $original")
        var target = parent.resolve("$baseName-fix$extension")
        var index = 1
        while (target.exists()) {
            if (index > 999) {
                throw IOException("Too many edited copies for $fileName")
            }
            target = parent.resolve("$baseName-fix-$index$extension")
            index++
        }
        return target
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
            val sourceFile = ImageEditTempFiles.createSource(appContext.cacheDir, extension)
            val resultFile = ImageEditTempFiles.createResult(appContext.cacheDir, extension)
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
            editOriginalPath = path
            editSourceFile = sourceFile
            editResultFile = resultFile
            val intent = Intent(appContext, IMGEditActivity::class.java)
                .putExtra(IMGEditActivity.EXTRA_IMAGE_PATH, sourceFile.absolutePath)
                .putExtra(IMGEditActivity.EXTRA_IMAGE_SAVE_PATH, resultFile.absolutePath)
            try {
                editImageLauncher.launch(intent)
            } catch (e: Exception) {
                e.printStackTrace()
                editOriginalPath = null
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
