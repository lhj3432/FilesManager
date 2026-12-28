/*
 * Copyright (c) 2024 FilesManager contributors. All Rights Reserved.
 */

package com.files.manager.documents

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import com.files.manager.R
import com.files.manager.file.MimeType
import com.files.manager.file.guessFromPath

/**
 * Exposes the local storages of this app to the system document picker, so that this app can act as
 * a folder picker for other apps (ACTION_OPEN_DOCUMENT_TREE) as well as a document provider for
 * ACTION_OPEN_DOCUMENT / ACTION_CREATE_DOCUMENT.
 *
 * Only local (Linux) storages are served; document tree storages and archives are backed by other
 * providers and are intentionally not exposed here.
 */
class LocalDocumentsProvider : DocumentsProvider() {
    private val appContext: Context
        get() = checkNotNull(context) { "Provider is not attached to a context" }

    private fun authority(): String = Documents.authority(appContext)

    private fun fileForDocumentId(documentId: String): File =
        Documents.fileFor(appContext, documentId)
            ?: throw FileNotFoundException("Unknown document: $documentId")

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val columns = resolveProjection(projection, DEFAULT_ROOT_PROJECTION)
        val cursor = MatrixCursor(columns)
        for (root in Documents.getRoots(appContext)) {
            val row = arrayOfNulls<Any>(columns.size)
            for ((index, column) in columns.withIndex()) {
                row[index] = when (column) {
                    Root.COLUMN_ROOT_ID -> root.id
                    Root.COLUMN_DOCUMENT_ID -> Documents.rootDocumentId(root)
                    Root.COLUMN_TITLE -> root.title
                    Root.COLUMN_SUMMARY -> root.file.absolutePath
                    Root.COLUMN_FLAGS -> ROOT_FLAGS
                    Root.COLUMN_ICON -> R.drawable.directory_icon_white_24dp
                    COLUMN_AVAILABLE -> 1
                    else -> null
                }
            }
            cursor.addRow(row)
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val file = fileForDocumentId(documentId)
        val columns = resolveProjection(projection, DEFAULT_DOCUMENT_PROJECTION)
        val cursor = MatrixCursor(columns)
        includeFile(cursor, columns, documentId, file, Documents.isRootDocumentId(documentId))
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val parent = fileForDocumentId(parentDocumentId)
        val columns = resolveProjection(projection, DEFAULT_DOCUMENT_PROJECTION)
        val cursor = MatrixCursor(columns)
        val children = runCatching { parent.listFiles() }.getOrNull() ?: emptyArray()
        for (child in children.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))) {
            includeFile(cursor, columns, Documents.documentIdFor(child), child, false)
        }
        return cursor
    }

    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<out String>?
    ): Cursor {
        val columns = resolveProjection(projection, DEFAULT_DOCUMENT_PROJECTION)
        val cursor = MatrixCursor(columns)
        val root = Documents.getRoots(appContext).firstOrNull { it.id == rootId } ?: return cursor
        val queryLowercase = query.lowercase()
        val queue = ArrayDeque<Pair<File, Int>>()
        queue += root.file to 0
        var count = 0
        while (queue.isNotEmpty() && count < SEARCH_RESULT_LIMIT) {
            val (directory, depth) = queue.removeFirst()
            if (depth > SEARCH_DEPTH_LIMIT) {
                continue
            }
            val children = runCatching { directory.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (child.name.lowercase().contains(queryLowercase)) {
                    includeFile(cursor, columns, Documents.documentIdFor(child), child, false)
                    if (++count >= SEARCH_RESULT_LIMIT) {
                        break
                    }
                }
                if (child.isDirectory) {
                    queue += child to depth + 1
                }
            }
        }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val file = fileForDocumentId(documentId)
        val modeBits = when (mode) {
            "r" -> ParcelFileDescriptor.MODE_READ_ONLY
            "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            "wa" -> ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_APPEND
            "rw" -> ParcelFileDescriptor.MODE_READ_WRITE
            "rwt" -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE
            else -> throw IllegalArgumentException("Invalid mode: $mode")
        }
        signal?.throwIfCanceled()
        return ParcelFileDescriptor.open(file, modeBits)
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        val parent = fileForDocumentId(parentDocumentId)
        val name = requireValidDisplayName(displayName)
        val file = File(parent, name)
        if (file.exists()) {
            throw IOException("File already exists: $file")
        }
        val created = if (mimeType == Document.MIME_TYPE_DIR) {
            file.mkdir()
        } else {
            parent.mkdirs()
            file.createNewFile()
        }
        if (!created && !file.exists()) {
            throw IOException("Failed to create $file")
        }
        return DocumentsContract.buildDocumentUri(authority(), Documents.documentIdFor(file))
            .toString()
    }

    override fun deleteDocument(documentId: String) {
        val file = fileForDocumentId(documentId)
        if (Documents.isRootDocumentId(documentId)) {
            throw IOException("Cannot delete a root: $file")
        }
        if (!file.delete()) {
            throw IOException("Failed to delete $file")
        }
    }

    override fun removeDocument(documentId: String, parentDocumentId: String) {
        deleteDocument(documentId)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val file = fileForDocumentId(documentId)
        if (Documents.isRootDocumentId(documentId)) {
            throw IOException("Cannot rename a root: $file")
        }
        val name = requireValidDisplayName(displayName)
        val target = File(file.parentFile, name)
        if (target.exists() && target.absolutePath != file.absolutePath) {
            throw IOException("File already exists: $target")
        }
        if (!file.renameTo(target)) {
            throw IOException("Failed to rename $file to $target")
        }
        return DocumentsContract.buildDocumentUri(authority(), Documents.documentIdFor(target))
            .toString()
    }

    override fun moveDocument(
        documentId: String,
        sourceParentDocumentId: String,
        targetParentDocumentId: String
    ): String {
        val file = fileForDocumentId(documentId)
        if (Documents.isRootDocumentId(documentId)) {
            throw IOException("Cannot move a root: $file")
        }
        val targetParent = fileForDocumentId(targetParentDocumentId)
        val target = File(targetParent, file.name)
        if (target.exists()) {
            throw IOException("File already exists: $target")
        }
        if (!file.renameTo(target)) {
            throw IOException("Failed to move $file to $target")
        }
        return DocumentsContract.buildDocumentUri(authority(), Documents.documentIdFor(target))
            .toString()
    }

    override fun copyDocument(documentId: String, targetParentDocumentId: String): String {
        val file = fileForDocumentId(documentId)
        if (Documents.isRootDocumentId(documentId)) {
            throw IOException("Cannot copy a root: $file")
        }
        val targetParent = fileForDocumentId(targetParentDocumentId)
        val target = File(targetParent, file.name)
        if (target.exists()) {
            throw IOException("File already exists: $target")
        }
        copyFile(file, target)
        return DocumentsContract.buildDocumentUri(authority(), Documents.documentIdFor(target))
            .toString()
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        val parent = fileForDocumentId(parentDocumentId)
        val document = fileForDocumentId(documentId)
        val parentPath = runCatching { parent.canonicalPath }.getOrElse { parent.absolutePath }
        val documentPath = runCatching { document.canonicalPath }
            .getOrElse { document.absolutePath }
        return documentPath == parentPath ||
            documentPath.startsWith(parentPath.trimEnd('/') + "/")
    }

    override fun getDocumentType(documentId: String): String = mimeTypeFor(fileForDocumentId(documentId))

    private fun includeFile(
        cursor: MatrixCursor,
        columns: Array<String>,
        documentId: String,
        file: File,
        isRoot: Boolean
    ) {
        val isDirectory = file.isDirectory
        val row = arrayOfNulls<Any>(columns.size)
        for ((index, column) in columns.withIndex()) {
            row[index] = when (column) {
                Document.COLUMN_DOCUMENT_ID -> documentId
                Document.COLUMN_DISPLAY_NAME -> file.name.ifEmpty { file.absolutePath }
                Document.COLUMN_MIME_TYPE -> mimeTypeFor(file)
                Document.COLUMN_SIZE -> if (isDirectory) null else file.length()
                Document.COLUMN_LAST_MODIFIED -> file.lastModified().takeIf { it > 0L }
                Document.COLUMN_FLAGS -> flagsFor(file, isDirectory, isRoot)
                Document.COLUMN_SUMMARY -> if (isRoot) file.absolutePath else null
                else -> null
            }
        }
        cursor.addRow(row)
    }

    private fun mimeTypeFor(file: File): String =
        if (file.isDirectory) {
            Document.MIME_TYPE_DIR
        } else {
            MimeType.guessFromPath(file.name).value
        }

    private fun flagsFor(file: File, isDirectory: Boolean, isRoot: Boolean): Int {
        val writable = file.canWrite()
        var flags = 0
        if (isDirectory) {
            if (writable) {
                flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
            }
            if (writable && !isRoot) {
                flags = flags or Document.FLAG_SUPPORTS_DELETE
                flags = flags or Document.FLAG_SUPPORTS_RENAME
            }
        } else if (writable) {
            flags = flags or Document.FLAG_SUPPORTS_WRITE
            flags = flags or Document.FLAG_SUPPORTS_DELETE
            flags = flags or Document.FLAG_SUPPORTS_RENAME
        }
        return flags
    }

    private fun requireValidDisplayName(displayName: String): String {
        val name = displayName.trim()
        require(name.isNotEmpty()) { "Invalid display name: $displayName" }
        require(name != "." && name != "..") { "Invalid display name: $displayName" }
        require(!name.contains('/') && !name.contains('\\') && !name.contains('\u0000')) {
            "Invalid display name: $displayName"
        }
        return name
    }

    private fun copyFile(source: File, target: File) {
        if (source.isDirectory) {
            if (!target.mkdirs() && !target.isDirectory) {
                throw IOException("Failed to create $target")
            }
            val children = source.listFiles() ?: emptyArray()
            for (child in children) {
                copyFile(child, File(target, child.name))
            }
        } else {
            source.inputStream().use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    private fun resolveProjection(
        projection: Array<out String>?,
        defaultProjection: Array<String>
    ): Array<String> {
        val columns = projection?.filterNotNull()?.filter { it.isNotEmpty() }.orEmpty()
        return if (columns.isEmpty()) defaultProjection else columns.toTypedArray()
    }

    companion object {
        private const val COLUMN_AVAILABLE = "available"

        private const val ROOT_FLAGS = Root.FLAG_LOCAL_ONLY or
            Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD

        private const val SEARCH_RESULT_LIMIT = 200
        private const val SEARCH_DEPTH_LIMIT = 6

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            COLUMN_AVAILABLE
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SUMMARY
        )
    }
}
