/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.filelist

import java8.nio.file.Path
import com.files.manager.file.MimeType
import com.files.manager.file.isSupportedArchive
import com.files.manager.provider.archive.archiveFile
import com.files.manager.provider.archive.isArchivePath
import com.files.manager.provider.document.isDocumentPath
import com.files.manager.provider.document.resolver.DocumentResolver
import com.files.manager.provider.linux.isLinuxPath

val Path.name: String
    get() = fileName?.toString() ?: if (isArchivePath) archiveFile.fileName.toString() else "/"

fun Path.toUserFriendlyString(): String = if (isLinuxPath) toFile().path else toUri().toString()

fun Path.isArchiveFile(mimeType: MimeType): Boolean = !isArchivePath && mimeType.isSupportedArchive

val Path.isLocalPath: Boolean
    get() =
        isLinuxPath || (isDocumentPath && DocumentResolver.isLocal(this as DocumentResolver.Path))

val Path.isRemotePath: Boolean
    get() = !isLocalPath
