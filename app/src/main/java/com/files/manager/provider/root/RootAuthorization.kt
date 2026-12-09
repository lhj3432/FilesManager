/*
 * Copyright (c) 2024 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.provider.root

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.files.manager.app.application
import com.files.manager.provider.remote.IRemoteFileService
import com.files.manager.provider.remote.RemoteFileSystemException
import rikka.shizuku.Shizuku

/**
 * 记忆 Shizuku / root 的授权状态，避免每次冷启动都重新申请授权。
 *
 * - 授权成功后把所用后端（Shizuku 或 libsu）持久化到私有 SharedPreferences；
 * - 冷启动时若记忆仍有效，走「信任路径」：跳过权限检测与 requestPermission，
 *   直接建立连接，不再弹出授权框；
 * - 一旦检测到记忆的权限失效（权限被撤销、服务停止、binder 未就绪、绑定失败等），
 *   清除记忆并回退到完整流程重新检测并按需申请授权，成功后重新记忆。
 *
 * 注意：Android 的 Binder 连接无法跨进程持久化，冷启动仍需重新 bindUserService，
 * 但不会再触发 requestPermission（授权弹框）；libsu 的 su 授权由系统 root 管理器记忆。
 */
object RootAuthorization {
    private const val PREF_NAME = "root_authorization"
    private const val KEY_BACKEND = "authorized_backend"

    private const val BACKEND_SHIZUKU = "shizuku"
    private const val BACKEND_LIBSU = "libsu"

    // ShizukuProvider 在进程启动时异步投递 binder，冷启动初期 pingBinder() 可能短暂为 false。
    private const val BINDER_WAIT_MILLIS = 1500L
    private const val BINDER_POLL_INTERVAL_MILLIS = 50L

    private val LOG_TAG = RootAuthorization::class.java.simpleName

    private val preferences by lazy {
        application.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    /** 供 RemoteInterface 使用的连接创建入口。 */
    @Throws(RemoteFileSystemException::class)
    fun launchService(): IRemoteFileService {
        val remembered = rememberedBackend()
        if (remembered != null) {
            if (isRememberedUsable(remembered)) {
                try {
                    return launchTrusted(remembered)
                } catch (e: Exception) {
                    // 记忆的连接已失效：清除记忆，回退完整流程重新检测并申请。
                    Log.w(LOG_TAG, "Remembered authorization is no longer usable", e)
                    forget()
                }
            } else {
                // 记忆的权限已失效（被撤销 / 服务停止 / su 不可用）：清除后重走流程。
                forget()
            }
        }
        return launchWithDetection()
    }

    /** 完整流程：检测可用后端 -> 按需申请授权 -> 建立连接 -> 成功后记忆。 */
    @Throws(RemoteFileSystemException::class)
    private fun launchWithDetection(): IRemoteFileService {
        val service: IRemoteFileService
        val backend: String
        if (ShizukuFileServiceLauncher.isAvailable()) {
            service = ShizukuFileServiceLauncher.launchService()
            backend = BACKEND_SHIZUKU
        } else {
            service = LibSuFileServiceLauncher.launchService()
            backend = BACKEND_LIBSU
        }
        remember(backend)
        return service
    }

    /** 信任已记忆的授权：跳过权限检测与申请，直接建立连接。 */
    @Throws(RemoteFileSystemException::class)
    private fun launchTrusted(backend: String): IRemoteFileService = when (backend) {
        BACKEND_SHIZUKU ->
            ShizukuFileServiceLauncher.launchService(skipPermissionRequest = true)
        BACKEND_LIBSU -> LibSuFileServiceLauncher.launchService()
        else -> throw RemoteFileSystemException("Unknown root backend: $backend")
    }

    /** 记忆的权限是否仍然有效：只读检测，不弹框、不申请。 */
    private fun isRememberedUsable(backend: String): Boolean = when (backend) {
        BACKEND_SHIZUKU -> awaitShizukuBinder() && (try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        })
        BACKEND_LIBSU -> (try {
            LibSuFileServiceLauncher.isSuAvailable()
        } catch (e: Exception) {
            false
        })
        else -> false
    }

    /** 冷启动初期短暂等待 Shizuku binder 投递，避免把「尚未就绪」误判为「授权失效」。 */
    private fun awaitShizukuBinder(): Boolean {
        if (Shizuku.pingBinder()) {
            return true
        }
        val deadline = SystemClock.uptimeMillis() + BINDER_WAIT_MILLIS
        while (SystemClock.uptimeMillis() < deadline) {
            try {
                Thread.sleep(BINDER_POLL_INTERVAL_MILLIS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
            if (Shizuku.pingBinder()) {
                return true
            }
        }
        return Shizuku.pingBinder()
    }

    private fun rememberedBackend(): String? = try {
        preferences.getString(KEY_BACKEND, null)
    } catch (e: Exception) {
        Log.w(LOG_TAG, "Failed to read remembered backend", e)
        null
    }

    private fun remember(backend: String) {
        try {
            preferences.edit().putString(KEY_BACKEND, backend).apply()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to remember backend", e)
        }
    }

    private fun forget() {
        try {
            preferences.edit().remove(KEY_BACKEND).apply()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to forget backend", e)
        }
    }
}
