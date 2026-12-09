/*
 * Copyright (c) 2023 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.provider.archive

import android.content.Context
import java8.nio.file.Path
import com.files.manager.fileaction.ArchivePasswordDialogActivity
import com.files.manager.fileaction.ArchivePasswordDialogFragment
import com.files.manager.provider.common.UserAction
import com.files.manager.provider.common.UserActionRequiredException
import com.files.manager.util.createIntent
import com.files.manager.util.putArgs
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume

class ArchivePasswordRequiredException(
    private val file: Path,
    reason: String?
) :
    UserActionRequiredException(file.toString(), null, reason) {

    override fun getUserAction(continuation: Continuation<Boolean>, context: Context): UserAction {
        return UserAction(
            ArchivePasswordDialogActivity::class.createIntent().putArgs(
                ArchivePasswordDialogFragment.Args(file) { continuation.resume(it) }
            ), ArchivePasswordDialogFragment.getTitle(context),
            ArchivePasswordDialogFragment.getMessage(file, context)
        )
    }
}
