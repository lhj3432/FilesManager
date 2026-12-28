/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.filelist

import android.os.AsyncTask
import java8.nio.file.DirectoryIteratorException
import java8.nio.file.Path
import com.files.manager.file.FileItem
import com.files.manager.file.loadFileItem
import com.files.manager.provider.common.newDirectoryStream
import com.files.manager.util.CloseableLiveData
import com.files.manager.util.Failure
import com.files.manager.util.Loading
import com.files.manager.util.Stateful
import com.files.manager.util.Success
import com.files.manager.util.valueCompat
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

class FileListLiveData(private val path: Path) : CloseableLiveData<Stateful<List<FileItem>>>() {
    private var future: Future<Unit>? = null

    private val observer: PathObserver

    @Volatile
    private var isChangedWhileInactive = false

    init {
        loadValue()
        observer = PathObserver(path) { onChangeObserved() }
    }

    fun loadValue() {
        future?.cancel(true)
        value = Loading(value?.value)
        future = (AsyncTask.THREAD_POOL_EXECUTOR as ExecutorService).submit<Unit> {
            val value = try {
                val fileList = mutableListOf<FileItem>()
                var pendingCount = 0
                path.newDirectoryStream().use { directoryStream ->
                    for (childPath in directoryStream) {
                        // Directory listings can be very large, and canceling the future does not
                        // interrupt the loop by itself: bail out as soon as we are canceled so a
                        // quick path change does not leave stale scans running.
                        if (Thread.interrupted()) {
                            throw InterruptedException()
                        }
                        try {
                            fileList.add(childPath.loadFileItem())
                        } catch (e: DirectoryIteratorException) {
                            // TODO: Ignoring such a file can be misleading and we need to support
                            //  files without information.
                            e.printStackTrace()
                        } catch (e: IOException) {
                            e.printStackTrace()
                        }
                        // Publish partial results so large directories show up while scanning
                        // instead of after it.
                        if (++pendingCount >= BATCH_SIZE) {
                            pendingCount = 0
                            postValue(Loading(fileList.toList()))
                        }
                    }
                }
                Success(fileList as List<FileItem>)
            } catch (e: InterruptedException) {
                // Canceled by a newer load; nothing to publish.
                return@submit
            } catch (e: Exception) {
                Failure(valueCompat.value, e)
            }
            postValue(value)
        }
    }

    private fun onChangeObserved() {
        if (hasActiveObservers()) {
            loadValue()
        } else {
            isChangedWhileInactive = true
        }
    }

    override fun onActive() {
        if (isChangedWhileInactive) {
            loadValue()
            isChangedWhileInactive = false
        }
    }

    override fun close() {
        observer.close()
        future?.cancel(true)
    }

    companion object {
        /** Number of entries loaded between two partial list publications. */
        private const val BATCH_SIZE = 200
    }
}
