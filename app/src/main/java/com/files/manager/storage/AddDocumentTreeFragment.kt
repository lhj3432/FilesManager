/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.storage

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContract
import androidx.fragment.app.Fragment
import com.files.manager.file.DocumentTreeUri
import com.files.manager.file.asDocumentTreeUriOrNull
import com.files.manager.file.takePersistablePermission
import com.files.manager.filelist.FileListActivity
import com.files.manager.util.finish
import com.files.manager.util.launchSafe

class AddDocumentTreeFragment : Fragment() {
    private val openDocumentTreeLauncher = registerForActivityResult(
        OpenSystemDocumentTreeContract(), this::onOpenDocumentTreeResult
    )

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        if (savedInstanceState == null) {
            openDocumentTreeLauncher.launchSafe(null, this)
        }
    }

    private fun onOpenDocumentTreeResult(result: Uri?) {
        val treeUri = result?.asDocumentTreeUriOrNull()
        if (treeUri != null) {
            addDocumentTree(treeUri)
        }
        finish()
    }

    private fun addDocumentTree(treeUri: DocumentTreeUri) {
        treeUri.takePersistablePermission()
        val documentTree = DocumentTree(null, null, treeUri)
        Storages.addOrReplace(documentTree)
    }

    /**
     * Same as [androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree], but
     * excludes our own folder picker, since picking our own provider as an external storage would
     * just duplicate a local storage that is already available in this app.
     */
    private class OpenSystemDocumentTreeContract : ActivityResultContract<Uri?, Uri?>() {
        override fun createIntent(context: Context, input: Uri?): Intent =
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                input?.let { putExtra("android.provider.extra.INITIAL_URI", it) }
                putExtra(
                    "android.intent.extra.EXCLUDE_COMPONENTS",
                    arrayOf(ComponentName(context, FileListActivity::class.java))
                )
            }

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}
