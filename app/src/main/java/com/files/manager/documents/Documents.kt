/*
 * Copyright (c) 2024 FilesManager contributors. All Rights Reserved.
 */

package com.files.manager.documents

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.util.Base64
import java.io.File
import java8.nio.file.Path
import com.files.manager.R
import com.files.manager.compat.getDescriptionCompat
import com.files.manager.compat.isPrimaryCompat
import com.files.manager.compat.pathCompat
import com.files.manager.compat.storageVolumesCompat
import com.files.manager.compat.uuidCompat

/**
 * Shared logic of the documents provider that exposes the local storages of this app to the system
 * document picker, so that other apps can pick folders and files here.
 */
object Documents {
    private const val ROOT_DOCUMENT_ID_PREFIX = "root_"
    private const val FILE_DOCUMENT_ID_PREFIX = "file_"

    private const val ROOT_ID_PRIMARY = "primary"

    data class Root(val id: String, val file: File, val title: String) {
        val isWritable: Boolean
            get() = file.canWrite()
    }

    fun authority(context: Context): String = context.getString(R.string.documents_provider_authority)

    /**
     * The roots shown to the system picker. Only local storages are exposed: document tree (SAF)
     * storages and archives are backed by other providers and cannot be served from here.
     */
    fun getRoots(context: Context): List<Root> {
        val roots = mutableListOf<Root>()
        val volumes = runCatching {
            context.getSystemService(StorageManager::class.java).storageVolumesCompat
        }.getOrNull().orEmpty()
        for (volume in volumes) {
            val path = runCatching { volume.pathCompat }.getOrNull()
                ?.takeIf { it.isNotEmpty() } ?: continue
            val isPrimary = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                runCatching { volume.isPrimaryCompat }.getOrDefault(false)
            val title = runCatching { volume.getDescriptionCompat(context) }.getOrNull()
                ?.takeIf { it.isNotEmpty() } ?: File(path).name
            val id = if (isPrimary) {
                ROOT_ID_PRIMARY
            } else {
                "volume-" + (
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        runCatching { volume.uuidCompat }.getOrNull()
                    } else {
                        null
                    } ?: path.hashCode().toString()
                    )
            }
            if (roots.any { it.id == id }) {
                continue
            }
            roots += Root(id, File(path), title)
        }
        if (roots.none { it.id == ROOT_ID_PRIMARY }) {
            val primaryFile = Environment.getExternalStorageDirectory() ?: return roots
            roots.add(
                0, Root(
                    ROOT_ID_PRIMARY, primaryFile,
                    context.getString(R.string.documents_root_primary_title)
                )
            )
        }
        return roots
    }

    fun rootDocumentId(root: Root): String = ROOT_DOCUMENT_ID_PREFIX + root.id

    fun documentIdFor(file: File): String =
        FILE_DOCUMENT_ID_PREFIX + encodePath(file.absolutePath)

    fun fileFor(context: Context, documentId: String): File? {
        val roots = getRoots(context)
        return when {
            documentId.startsWith(ROOT_DOCUMENT_ID_PREFIX) -> {
                val rootId = documentId.substring(ROOT_DOCUMENT_ID_PREFIX.length)
                roots.firstOrNull { it.id == rootId }?.file
            }
            documentId.startsWith(FILE_DOCUMENT_ID_PREFIX) -> {
                val path = decodePath(documentId.substring(FILE_DOCUMENT_ID_PREFIX.length))
                    ?: return null
                val file = File(path)
                // Only ever serve files that live inside one of the published roots.
                file.takeIf { candidate -> roots.any { isUnder(candidate, it.file) } }
            }
            else -> null
        }
    }

    fun isRootDocumentId(documentId: String): Boolean =
        documentId.startsWith(ROOT_DOCUMENT_ID_PREFIX)

    /**
     * Builds the document tree URI that the system picker would return for [path], or `null` when
     * the path is not backed by one of our roots (e.g. an archive or a document tree storage).
     */
    fun treeUriFor(context: Context, path: Path): Uri? {
        val file = runCatching { path.toFile() }.getOrNull() ?: return null
        val roots = getRoots(context)
        if (roots.none { isUnder(file, it.file) }) {
            return null
        }
        return DocumentsContract.buildTreeDocumentUri(authority(context), documentIdFor(file))
    }

    private fun isUnder(file: File, root: File): Boolean {
        val filePath = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val rootPath = runCatching { root.canonicalPath }.getOrElse { root.absolutePath }
        return filePath == rootPath || filePath.startsWith(rootPath.trimEnd('/') + "/")
    }

    private fun encodePath(path: String): String =
        Base64.encodeToString(
            path.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )

    private fun decodePath(encoded: String): String? =
        try {
            String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            null
        }
}

/** The document tree URI of our provider for [this] path, or `null` if it isn't backed by a root. */
fun Path.treeUriOrNull(context: Context): Uri? = Documents.treeUriFor(context, this)
