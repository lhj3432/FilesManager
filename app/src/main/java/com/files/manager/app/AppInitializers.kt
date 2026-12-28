/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.app

import android.os.Build
import android.webkit.WebView
import com.files.manager.BuildConfig
import com.files.manager.coil.initializeCoil
import com.files.manager.filejob.fileJobNotificationTemplate
import com.files.manager.hiddenapi.HiddenApi
import com.files.manager.provider.FileSystemProviders
import com.files.manager.settings.Settings
import com.files.manager.storage.StorageVolumeListLiveData
import com.files.manager.theme.custom.CustomThemeHelper
import com.files.manager.theme.night.NightModeHelper
import com.files.manager.viewer.image.ImageEditTempFiles
import java.io.File

val appInitializers = listOf(
    ::cleanupTempCaches,
    ::disableHiddenApiChecks,
    ::initializeWebViewDebugging,
    ::initializeCoil,
    ::initializeFileSystemProviders,
    ::initializeLiveDataObjects,
    ::initializeCustomTheme,
    ::initializeNightMode,
    ::createNotificationChannels
)

private fun cleanupTempCaches() {
    // Listing and deleting files in the cache directory used to happen synchronously in
    // Application.onCreate(); move it off the main thread so cold start stays short.
    Thread({
        ImageEditTempFiles.cleanUp(application.cacheDir)
        // Copies handed over to other apps by "Open with" are scratch data that is recreated on
        // demand, so anything a previous run left behind goes away here.
        listOfNotNull(application.cacheDir, application.externalCacheDir).forEach { cacheDir ->
            File(cacheDir, "open_cache").deleteRecursively()
        }
    }, "TempCacheCleanup").start()
}

private fun disableHiddenApiChecks() {
    HiddenApi.disableHiddenApiChecks()
}

private fun initializeWebViewDebugging() {
    if (BuildConfig.DEBUG) {
        WebView.setWebContentsDebuggingEnabled(true)
    }
}

private fun initializeFileSystemProviders() {
    FileSystemProviders.install()
    FileSystemProviders.overflowWatchEvents = true
}

private fun initializeLiveDataObjects() {
    // Force initialization of LiveData objects so that it won't happen on a background thread.
    StorageVolumeListLiveData.value
    Settings.FILE_LIST_DEFAULT_DIRECTORY.value
}

private fun initializeCustomTheme() {
    CustomThemeHelper.initialize(application)
}

private fun initializeNightMode() {
    NightModeHelper.initialize(application)
}

private fun createNotificationChannels() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        notificationManager.createNotificationChannels(
            listOf(
                backgroundActivityStartNotificationTemplate.channelTemplate,
                fileJobNotificationTemplate.channelTemplate
            ).map { it.create(application) }
        )
    }
}
