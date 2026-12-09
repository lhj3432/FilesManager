package com.files.manager.util

import android.os.storage.StorageVolume
import com.files.manager.compat.directoryCompat

val StorageVolume.isMounted: Boolean
    get() = directoryCompat != null
