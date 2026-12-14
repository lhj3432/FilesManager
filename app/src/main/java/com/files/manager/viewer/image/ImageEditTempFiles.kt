/*
 * Copyright (c) 2024 FilesManager contributors
 * All Rights Reserved.
 */

package com.files.manager.viewer.image

import java.io.File

/**
 * Manages the temporary files used by the built-in image editor.
 *
 * Files are created with [File.createTempFile] so that their names are unique even when several
 * edits are launched in quick succession. A stale file can be left behind if the process is killed
 * while editing, so [cleanUp] removes any leftover file on the next application start.
 */
object ImageEditTempFiles {
    private const val PREFIX = "image_edit_"

    fun createSource(cacheDir: File, extension: String): File =
        File.createTempFile("${PREFIX}source_", ".$extension", cacheDir)

    fun createResult(cacheDir: File, extension: String): File =
        File.createTempFile("${PREFIX}result_", ".$extension", cacheDir)

    fun cleanUp(cacheDir: File) {
        cacheDir.listFiles { file -> file.isFile && file.name.startsWith(PREFIX) }
            ?.forEach { it.delete() }
    }
}
