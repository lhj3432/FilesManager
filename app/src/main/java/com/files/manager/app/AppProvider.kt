/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.app

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.util.Log

lateinit var application: Application private set

class AppProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        // ContentProvider 的 context 通常是 Application，但部分 ROM 上可能是包装过的 Context，
        // 这里做兼容取值，避免类型转换异常直接导致进程启动失败。
        val app = (context as? Application)
            ?: (context?.applicationContext as? Application)
        if (app != null) {
            application = app
        }
        // 初始化器逐项隔离：任何一项失败都只记录日志，不再让整个应用在启动时崩溃。
        for (initializer in appInitializers) {
            try {
                initializer()
            } catch (t: Throwable) {
                Log.e(LOG_TAG, "App initializer failed: $initializer", t)
            }
        }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<String?>?,
        selection: String?,
        selectionArgs: Array<String?>?,
        sortOrder: String?
    ): Cursor? {
        throw UnsupportedOperationException()
    }

    override fun getType(uri: Uri): String? {
        throw UnsupportedOperationException()
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException()
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String?>?): Int {
        throw UnsupportedOperationException()
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String?>?
    ): Int {
        throw UnsupportedOperationException()
    }

    companion object {
        private const val LOG_TAG = "AppProvider"
    }
}
