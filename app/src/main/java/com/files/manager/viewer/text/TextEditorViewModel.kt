/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package com.files.manager.viewer.text

import android.content.Context
import android.os.Parcelable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java8.nio.file.Path
import java8.nio.file.StandardOpenOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import com.files.manager.filejob.FileJobService
import com.files.manager.provider.common.newByteChannel
import com.files.manager.provider.common.readAllBytes
import com.files.manager.provider.common.size
import com.files.manager.util.ActionState
import com.files.manager.util.DataState
import com.files.manager.util.isFinished
import com.files.manager.util.isReady
import com.files.manager.util.toError
import com.files.manager.util.toLoading
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/*
 * The text editor works in two modes:
 *
 * - Editable: the whole file is loaded into the EditText. Only files up to [EDITABLE_MAX_SIZE] are
 *   opened this way, as a larger editable buffer would make the UI unusable.
 * - Paged: larger files are opened read-only, and only a window of [PAGE_SIZE] bytes is read and
 *   decoded at a time, so that arbitrarily large files (logs, dumps, ...) can be browsed without
 *   loading them into memory. Page boundaries are aligned to character boundaries, so multi-byte
 *   encodings (UTF-8, UTF-16, ...) are never split in the middle of a character.
 */
class TextEditorViewModel(file: Path) : ViewModel() {
    private val _file = MutableStateFlow(file)
    val file = _file.asStateFlow()

    private val _size = MutableStateFlow(0L)
    val size = _size.asStateFlow()

    private val _mode = MutableStateFlow(Mode.Loading)
    val mode = _mode.asStateFlow()

    private val _bytesState = MutableStateFlow<DataState<ByteArray>>(DataState.Loading())

    private val _textState = MutableStateFlow<DataState<String>>(DataState.Loading())
    val textState = _textState.asStateFlow()

    private val _pageState = MutableStateFlow<DataState<Page>>(DataState.Loading())
    val pageState = _pageState.asStateFlow()

    val encoding = MutableStateFlow(StandardCharsets.UTF_8)

    private var loadJob: Job? = null
    private var pageJob: Job? = null

    /** Start byte offsets of the visited pages, used to navigate backwards. */
    private val pageStartOffsets = mutableListOf<Long>()
    private var pageIndex = 0
    private var lastPageBytes: ByteArray? = null

    init {
        viewModelScope.launch {
            _file.collectLatest {
                loadJob?.cancel()?.also { loadJob = null }
                loadJob = launch {
                    mapFileToState(it)
                    if (isActive) {
                        loadJob = null
                    }
                }
            }
        }
        viewModelScope.launch {
            _bytesState.combine(encoding) { bytesState, encoding -> bytesState to encoding }
                .collectLatest { (bytesState, encoding) ->
                    if (_mode.value != Mode.Editable) {
                        return@collectLatest
                    }
                    when (bytesState) {
                        is DataState.Loading -> _textState.value = _textState.value.toLoading()
                        is DataState.Success -> {
                            _textState.value = _textState.value.toLoading()
                            try {
                                val text = withContext(Dispatchers.Default) {
                                    String(bytesState.data, encoding)
                                }
                                currentCoroutineContext().ensureActive()
                                _textState.value = DataState.Success(text)
                            } catch (e: CancellationException) {
                                e.printStackTrace()
                            } catch (e: Exception) {
                                _textState.value = _textState.value.toError(e)
                            }
                        }
                        is DataState.Error ->
                            _textState.value = _textState.value.toError(bytesState.throwable)
                    }
                }
        }
        viewModelScope.launch {
            // Re-decode the current page when the user switches to another encoding.
            encoding.collectLatest { encoding ->
                if (_mode.value != Mode.Paged) {
                    return@collectLatest
                }
                val bytes = lastPageBytes ?: return@collectLatest
                val startOffset = pageStartOffsets.getOrNull(pageIndex) ?: return@collectLatest
                _pageState.value = _pageState.value.toLoading()
                try {
                    val (text, consumedSize) = withContext(Dispatchers.Default) {
                        decodeWindow(bytes, encoding)
                    }
                    currentCoroutineContext().ensureActive()
                    _pageState.value = DataState.Success(
                        Page(text, pageIndex + 1, startOffset, startOffset + consumedSize, _size.value)
                    )
                } catch (e: CancellationException) {
                    e.printStackTrace()
                } catch (e: Exception) {
                    _pageState.value = _pageState.value.toError(e)
                }
            }
        }
    }

    fun reload() {
        viewModelScope.launch {
            loadJob?.cancel()?.also { loadJob = null }
            pageJob?.cancel()?.also { pageJob = null }
            loadJob = launch {
                mapFileToState(_file.value)
                if (isActive) {
                    loadJob = null
                }
            }
        }
    }

    private suspend fun mapFileToState(file: Path) {
        _mode.value = Mode.Loading
        _textState.value = _textState.value.toLoading()
        _pageState.value = _pageState.value.toLoading()
        try {
            val size = runInterruptible(Dispatchers.IO) { file.size() }
            _size.value = size
            if (size > EDITABLE_MAX_SIZE) {
                pageStartOffsets.clear()
                pageIndex = 0
                lastPageBytes = null
                _mode.value = Mode.Paged
                loadPage(file, 0L, 0)
            } else {
                _mode.value = Mode.Editable
                val bytes = runInterruptible(Dispatchers.IO) {
                    file.readAllBytes()
                }
                currentCoroutineContext().ensureActive()
                _bytesState.value = DataState.Success(bytes)
            }
        } catch (e: CancellationException) {
            e.printStackTrace()
        } catch (e: Exception) {
            _bytesState.value = _bytesState.value.toError(e)
            _pageState.value = _pageState.value.toError(e)
        }
    }

    fun nextPage() {
        val page = (_pageState.value as? DataState.Success)?.data ?: return
        if (page.isLast) {
            return
        }
        loadPageAsync(_file.value, page.endOffset, pageIndex + 1)
    }

    fun previousPage() {
        if (pageIndex <= 0) {
            return
        }
        val startOffset = pageStartOffsets.getOrNull(pageIndex - 1) ?: return
        loadPageAsync(_file.value, startOffset, pageIndex - 1)
    }

    fun firstPage() {
        if (pageIndex == 0) {
            return
        }
        loadPageAsync(_file.value, 0L, 0)
    }

    fun lastPage() {
        val size = _size.value
        if (size <= PAGE_SIZE) {
            return
        }
        val startOffset = ((size - 1) / PAGE_SIZE) * PAGE_SIZE
        if (startOffset == pageStartOffsets.getOrNull(pageIndex)) {
            return
        }
        loadPageAsync(_file.value, startOffset, Int.MAX_VALUE)
    }

    private fun loadPageAsync(file: Path, startOffset: Long, index: Int) {
        viewModelScope.launch {
            pageJob?.cancel()?.also { pageJob = null }
            pageJob = launch {
                loadPage(file, startOffset, index)
                if (isActive) {
                    pageJob = null
                }
            }
        }
    }

    private suspend fun loadPage(file: Path, startOffset: Long, index: Int) {
        _pageState.value = _pageState.value.toLoading()
        try {
            val bytes = runInterruptible(Dispatchers.IO) { readWindow(file, startOffset) }
            val (text, consumedSize) = withContext(Dispatchers.Default) {
                decodeWindow(bytes, encoding.value)
            }
            currentCoroutineContext().ensureActive()
            lastPageBytes = bytes
            // Int.MAX_VALUE means "append as a new page", used when jumping to the last page
            // without knowing its index.
            pageIndex = if (index == Int.MAX_VALUE) pageStartOffsets.size else index
            if (pageStartOffsets.size > pageIndex) {
                pageStartOffsets[pageIndex] = startOffset
                while (pageStartOffsets.size > pageIndex + 1) {
                    pageStartOffsets.removeAt(pageStartOffsets.size - 1)
                }
            } else {
                while (pageStartOffsets.size < pageIndex) {
                    // Should never happen, but keep offsets and indexes consistent anyway.
                    pageStartOffsets += startOffset
                }
                pageStartOffsets += startOffset
            }
            _pageState.value = DataState.Success(
                Page(text, pageIndex + 1, startOffset, startOffset + consumedSize, _size.value)
            )
        } catch (e: CancellationException) {
            e.printStackTrace()
        } catch (e: Exception) {
            _pageState.value = _pageState.value.toError(e)
        }
    }

    private fun readWindow(file: Path, startOffset: Long): ByteArray =
        file.newByteChannel(setOf(StandardOpenOption.READ)).use { channel ->
            channel.position(startOffset)
            val buffer = ByteBuffer.allocate(PAGE_SIZE)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) == -1) {
                    break
                }
            }
            buffer.array().copyOf(buffer.position())
        }

    /**
     * Decodes a page of raw bytes, trimming the window so that it starts and ends at character
     * boundaries of [encoding]. Returns the decoded text and the number of bytes (counted from the
     * beginning of [bytes]) that were consumed.
     */
    private fun decodeWindow(bytes: ByteArray, encoding: Charset): Pair<String, Int> {
        if (bytes.isEmpty()) {
            return "" to 0
        }
        // The window may start in the middle of a character (when the previous page was truncated
        // at a boundary that this page starts after, or for UTF-16 alignments); skip up to 3 bytes
        // at the beginning, and up to 3 bytes at the end, until the window decodes cleanly.
        for (startSkip in 0..3) {
            if (startSkip >= bytes.size) {
                break
            }
            for (endTrim in 0..3) {
                val end = bytes.size - endTrim
                if (end <= startSkip) {
                    break
                }
                val text = tryDecodeStrictly(bytes, startSkip, end, encoding) ?: continue
                return text to end
            }
        }
        // Fallback: decode leniently so that we never fail to show something.
        return String(bytes, 0, bytes.size, encoding) to bytes.size
    }

    private fun tryDecodeStrictly(
        bytes: ByteArray,
        start: Int,
        end: Int,
        encoding: Charset
    ): String? =
        try {
            encoding.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, end - start))
                .toString()
        } catch (e: CharacterCodingException) {
            null
        }

    /** A page of a file that is too large to be opened in [Mode.Editable]. */
    data class Page(
        val text: String,
        val pageNumber: Int,
        val startOffset: Long,
        val endOffset: Long,
        val size: Long
    ) {
        val isFirst: Boolean
            get() = startOffset <= 0L

        val isLast: Boolean
            get() = endOffset >= size

        val percent: Int
            get() = if (size <= 0L) {
                100
            } else {
                ((endOffset * 100) / size).toInt().coerceIn(0, 100)
            }
    }

    val isTextChanged = MutableStateFlow(false)

    private val _writeFileState =
        MutableStateFlow<ActionState<Pair<Path, String>, Unit>>(ActionState.Ready())
    val writeFileState = _writeFileState.asStateFlow()

    fun writeFile(path: Path, text: String, context: Context) {
        viewModelScope.launch {
            check(_writeFileState.value.isReady)
            val argument = path to text
            _writeFileState.value = ActionState.Running(argument)
            val bytes = withContext(Dispatchers.Default) {
                text.toByteArray(encoding.value)
            }
            FileJobService.write(path, bytes, context) { successful ->
                if (successful) {
                    loadJob?.cancel()?.also { loadJob = null }
                    pageJob?.cancel()?.also { pageJob = null }
                    _bytesState.value = DataState.Success(bytes)
                }
                _writeFileState.value = if (successful) {
                    ActionState.Success(argument, Unit)
                } else {
                    // The error will be toasted by service so we should never show it in UI, but we
                    // need a non-null value here.
                    ActionState.Error(argument, Throwable())
                }
            }
        }
    }

    fun finishWritingFile() {
        viewModelScope.launch {
            check(_writeFileState.value.isFinished)
            _writeFileState.value = ActionState.Ready()
        }
    }

    private var editTextSavedState: Parcelable? = null

    fun setEditTextSavedState(editTextSavedState: Parcelable?) {
        this.editTextSavedState = editTextSavedState
    }

    fun removeEditTextSavedState(): Parcelable? {
        val savedState = editTextSavedState
        editTextSavedState = null
        return savedState
    }

    override fun onCleared() {
        // Closing the editor must release everything it held: pending reads, decoded pages and the
        // loaded copy of the file. No temporary files are ever created by this screen.
        loadJob?.cancel()
        pageJob?.cancel()
        loadJob = null
        pageJob = null
        lastPageBytes = null
        pageStartOffsets.clear()
        _bytesState.value = DataState.Loading()
        _textState.value = DataState.Loading()
        _pageState.value = DataState.Loading()
    }

    enum class Mode {
        Loading,
        Editable,
        Paged
    }

    companion object {
        /** Files larger than this are opened read-only in [Mode.Paged]. */
        const val EDITABLE_MAX_SIZE = 4L * 1024 * 1024

        /** Files larger than this show a warning even when they can still be edited. */
        const val LARGE_FILE_WARNING_SIZE = 1024 * 1024

        /** Number of bytes decoded at a time in [Mode.Paged]. */
        private const val PAGE_SIZE = 256 * 1024
    }
}
