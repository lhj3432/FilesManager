/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.util

import android.os.PowerManager
import com.files.manager.app.powerManager

/**
 * Keeps the CPU awake while background file jobs are running.
 *
 * This used to also hold a Wi-Fi lock, which only made sense for network storages; this app only
 * operates on local storage, so the Wi-Fi lock (and the ACCESS_WIFI_STATE permission it needed)
 * is gone.
 */
class WakeLock(tag: String) {
    private val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    var isAcquired: Boolean = false
        set(value) {
            if (field == value) {
                return
            }
            if (value) {
                wakeLock.acquire()
            } else {
                wakeLock.release()
            }
            field = value
        }
}
