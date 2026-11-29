package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Interactive line-buffered stream reader implementing [KNodeReadlineInterface] with prompt,
 * history, TTY cursor editing, `SIGINT`, `question`, and async iteration support.
 */
class ReadlineInterface(
    private val options: KNodeReadlineOptions,
    private val loop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeReadlineInterface {
    private class PendingQuestion(
        val resolvers: KNodePromiseResolvers<String>,
        var abortDisposable: KNodeDisposable? = null
    )

    private val lock = KNodePlatformLock()
    private val lineListeners = mutableListOf<(String) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val pauseListeners = mutableListOf<() -> Unit>()
    private val resumeListeners = mutableListOf<() -> Unit>()
    private val sigIntListeners = mutableListOf<() -> Unit>()
    private val historyListeners = mutableListOf<(List<String>) -> Unit>()
    private val questionQueue = ArrayDeque<PendingQuestion>()
    private val historyList = mutableListOf<String>()

    private val lineBuffer = StringBuilder()
    private var cursorPos: Int = 0
    private var promptText: String = options.prompt
    private var historyIndex: Int = -1
    private var pausedFlag: Boolean = false
    private var closedFlag: Boolean = false
    private var sawTrailingCrAtNanos: Long? = null
    private var escapeAccum = StringBuilder()

    val terminal: Boolean = options.terminal
        ?: ((options.input as? KNodeTtyReadStream)?.isTTY == true ||
            (options.output as? KNodeTtyWriteStream)?.isTTY == true)

    private val inputDisposables = mutableListOf<KNodeDisposable>()
    private var signalDisposable: KNodeDisposable? = null

    init {
        if (options.signal?.aborted == true) {
            closedFlag = true
        } else {
            inputDisposables.add(options.input.onData { chunk -> handleChunk(chunk) })
            inputDisposables.add(options.input.onEnd { handleInputEnd() })
            inputDisposables.add(options.input.onClose { close() })
            inputDisposables.add(options.input.onError { err ->
                rejectQuestions(err)
            })
            options.signal?.let { sig ->
                signalDisposable = sig.addAbortListener { reason ->
                    rejectQuestions(reason)
                    close()
                }
            }
            if (options.input.isPaused) {
                options.input.resume()
            }
        }
    }

    override val isDisposed: Boolean
        get() = lock.withLock { closedFlag }

    override val line: String
        get() = lock.withLock { lineBuffer.toString() }

    override val cursor: Int
        get() = lock.withLock { cursorPos }

    fun getHistory(): List<String> = lock.withLock { historyList.toList() }

    fun lines(): ReadlineAsyncIterator = ReadlineAsyncIterator(this, loop)

    override fun question(query: String, signal: KNodeAbortSignal?): KNodePromise<String> {
        if (signal != null && signal.aborted) {
            return KNodePromise.reject(signal.reason ?: KNodeAbortError(), loop)
        }
        if (lock.withLock { closedFlag }) {
            return KNodePromise.reject(
                KNodeException("readline was closed", code = "ERR_USE_AFTER_CLOSE"),
                loop
            )
        }
        val resolvers = KNodePromise.withResolvers<String>(loop)
        val pending = PendingQuestion(resolvers)
        lock.withLock {
            questionQueue.addLast(pending)
        }
        if (signal != null) {
            pending.abortDisposable = signal.addAbortListener { reason ->
                val removed = lock.withLock { questionQueue.remove(pending) }
                if (removed) {
                    resolvers.reject(reason)
                }
            }
        }
        if (query.isNotEmpty()) {
            writeOutput(query)
        }
        return resolvers.promise
    }

    override fun prompt(preserveCursor: Boolean) {
        if (lock.withLock { closedFlag }) return
        if (pausedFlag) resume()
        val text = lock.withLock { promptText }
        if (text.isNotEmpty()) {
            writeOutput(text)
        }
        if (!preserveCursor) {
            lock.withLock { cursorPos = lineBuffer.length }
        }
    }

    override fun setPrompt(prompt: String) {
        lock.withLock {
            promptText = prompt
        }
    }

    override fun getPrompt(): String = lock.withLock { promptText }

    override fun pause(): KNodeReadlineInterface {
        val shouldEmit = lock.withLock {
            if (pausedFlag || closedFlag) false
            else {
                pausedFlag = true
                true
            }
        }
        if (shouldEmit) {
            options.input.pause()
            val listeners = lock.withLock { pauseListeners.toList() }
            for (l in listeners) l()
        }
        return this
    }

    override fun resume(): KNodeReadlineInterface {
        val shouldEmit = lock.withLock {
            if (!pausedFlag || closedFlag) false
            else {
                pausedFlag = false
                true
            }
        }
        if (shouldEmit) {
            options.input.resume()
            val listeners = lock.withLock { resumeListeners.toList() }
            for (l in listeners) l()
        }
        return this
    }

    override fun write(data: String) {
        if (lock.withLock { closedFlag }) {
            throw KNodeException("readline was closed", code = "ERR_USE_AFTER_CLOSE")
        }
        if (pausedFlag) {
            resume()
        }
        processText(data)
    }

    override fun close() {
        val pair = lock.withLock {
            if (closedFlag) {
                null
            } else {
                closedFlag = true
                val qCopy = questionQueue.toList()
                questionQueue.clear()
                closeListeners.toList() to qCopy
            }
        } ?: return
        val (listeners, pendingQuestions) = pair
        signalDisposable?.dispose()
        for (disp in inputDisposables) {
            disp.dispose()
        }
        for (pending in pendingQuestions) {
            pending.abortDisposable?.dispose()
            pending.resolvers.reject(KNodeException("readline was closed", code = "ERR_USE_AFTER_CLOSE"))
        }
        for (l in listeners) l()
    }

    override fun dispose() {
        close()
    }

    override fun onLine(listener: (String) -> Unit): KNodeDisposable =
        registerListener(lineListeners, listener)

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        registerListener(closeListeners, listener)

    override fun onPause(listener: () -> Unit): KNodeDisposable =
        registerListener(pauseListeners, listener)

    override fun onResume(listener: () -> Unit): KNodeDisposable =
        registerListener(resumeListeners, listener)

    override fun onSigInt(listener: () -> Unit): KNodeDisposable =
        registerListener(sigIntListeners, listener)

    fun onHistory(listener: (List<String>) -> Unit): KNodeDisposable =
        registerListener(historyListeners, listener)

    private fun <T> registerListener(list: MutableList<T>, listener: T): KNodeDisposable {
        lock.withLock { list.add(listener) }
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                lock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        list.remove(listener)
                    }
                }
            }
        }
    }

    private fun handleChunk(chunk: KNodeBuffer) {
        if (chunk.length == 0) return
        processText(chunk.toString())
    }

    private fun handleInputEnd() {
        val remaining = lock.withLock {
            sawTrailingCrAtNanos = null
            if (lineBuffer.isEmpty()) null
            else {
                val text = lineBuffer.toString()
                lineBuffer.clear()
                cursorPos = 0
                text
            }
        }
        if (remaining != null) {
            submitLine(remaining)
        }
        close()
    }

    private fun processText(text: String) {
        if (terminal) {
            processTerminalText(text)
            return
        }
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val trailingCrNanos = lock.withLock {
                val prev = sawTrailingCrAtNanos
                sawTrailingCrAtNanos = null
                prev
            }
            if (trailingCrNanos != null && ch == '\n') {
                val elapsedMs = (loop.hook.monotonicNanos() - trailingCrNanos) / 1_000_000L
                if (elapsedMs <= options.crlfDelayMs) {
                    i++
                    continue
                }
            }
            when (ch) {
                '\r' -> {
                    val completed = lock.withLock {
                        val s = lineBuffer.toString()
                        lineBuffer.clear()
                        cursorPos = 0
                        if (i + 1 >= text.length) {
                            sawTrailingCrAtNanos = loop.hook.monotonicNanos()
                        }
                        s
                    }
                    submitLine(completed)
                    if (i + 1 < text.length && text[i + 1] == '\n') {
                        i += 2
                    } else {
                        i++
                    }
                }
                '\n' -> {
                    val completed = lock.withLock {
                        val s = lineBuffer.toString()
                        lineBuffer.clear()
                        cursorPos = 0
                        s
                    }
                    submitLine(completed)
                    i++
                }
                else -> {
                    lock.withLock {
                        lineBuffer.insert(cursorPos, ch)
                        cursorPos++
                    }
                    i++
                }
            }
        }
    }

    private fun processTerminalText(text: String) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (escapeAccum.isNotEmpty() || ch == '\u001B') {
                escapeAccum.append(ch)
                val seq = escapeAccum.toString()
                if (seq.length == 1) {
                    i++
                    continue
                }
                if (seq == "\u001B[") {
                    i++
                    continue
                }
                if (seq.startsWith("\u001B[") && seq.length == 3) {
                    escapeAccum.clear()
                    handleAnsiArrow(seq[2])
                    i++
                    continue
                }
                if (seq.length > 6 || !ch.isDigit() && ch != ';') {
                    escapeAccum.clear()
                }
                i++
                continue
            }

            when (ch) {
                '\u0003' -> {
                    val sigListeners = lock.withLock { sigIntListeners.toList() }
                    if (sigListeners.isNotEmpty()) {
                        for (l in sigListeners) l()
                    } else {
                        close()
                        return
                    }
                }
                '\u0004' -> {
                    val isEmpty = lock.withLock { lineBuffer.isEmpty() }
                    if (isEmpty) {
                        close()
                        return
                    }
                }
                '\u0008', '\u007F' -> {
                    val deleted = lock.withLock {
                        if (cursorPos > 0) {
                            lineBuffer.deleteAt(cursorPos - 1)
                            cursorPos--
                            true
                        } else {
                            false
                        }
                    }
                    if (deleted) writeOutput("\b \b")
                }
                '\r', '\n' -> {
                    val completed = lock.withLock {
                        val s = lineBuffer.toString()
                        lineBuffer.clear()
                        cursorPos = 0
                        historyIndex = -1
                        s
                    }
                    writeOutput("\n")
                    submitLine(completed)
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') {
                        i++
                    }
                }
                else -> {
                    lock.withLock {
                        lineBuffer.insert(cursorPos, ch)
                        cursorPos++
                    }
                    writeOutput(ch.toString())
                }
            }
            i++
        }
    }

    private fun handleAnsiArrow(code: Char) {
        when (code) {
            'C' -> lock.withLock {
                if (cursorPos < lineBuffer.length) cursorPos++
            }
            'D' -> lock.withLock {
                if (cursorPos > 0) cursorPos--
            }
            'A' -> lock.withLock {
                if (historyList.isNotEmpty()) {
                    historyIndex = (historyIndex + 1).coerceAtMost(historyList.lastIndex)
                    lineBuffer.clear()
                    lineBuffer.append(historyList[historyIndex])
                    cursorPos = lineBuffer.length
                }
            }
            'B' -> lock.withLock {
                if (historyIndex > 0) {
                    historyIndex--
                    lineBuffer.clear()
                    lineBuffer.append(historyList[historyIndex])
                    cursorPos = lineBuffer.length
                } else {
                    historyIndex = -1
                    lineBuffer.clear()
                    cursorPos = 0
                }
            }
        }
    }

    private fun submitLine(lineValue: String) {
        recordHistory(lineValue)
        val pendingQuestion = lock.withLock {
            if (questionQueue.isNotEmpty()) questionQueue.removeFirst() else null
        }
        if (pendingQuestion != null) {
            pendingQuestion.abortDisposable?.dispose()
            pendingQuestion.resolvers.resolve(lineValue)
            return
        }
        val listeners = lock.withLock { lineListeners.toList() }
        for (l in listeners) l(lineValue)
    }

    private fun recordHistory(lineValue: String) {
        if (options.historySize <= 0 || lineValue.isEmpty()) return
        val updated = lock.withLock {
            if (options.removeHistoryDuplicates) {
                historyList.remove(lineValue)
            }
            historyList.add(0, lineValue)
            while (historyList.size > options.historySize) {
                historyList.removeAt(historyList.lastIndex)
            }
            historyList.toList()
        }
        val listeners = lock.withLock { historyListeners.toList() }
        for (l in listeners) l(updated)
    }

    private fun rejectQuestions(reason: Throwable) {
        val pending = lock.withLock {
            val copy = questionQueue.toList()
            questionQueue.clear()
            copy
        }
        for (q in pending) {
            q.abortDisposable?.dispose()
            q.resolvers.reject(reason)
        }
    }

    private fun writeOutput(text: String) {
        val out = options.output ?: return
        if (out.isWritable) {
            out.write(KNodeBuffer.from(text))
        }
    }
}
