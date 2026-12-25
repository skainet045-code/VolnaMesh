package com.volnamesh.app.data.transport.wifidirect

import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One framed full-duplex stream used by both Wi-Fi Direct TCP and Bluetooth RFCOMM.
 * Writes are serialized; one reader owns the input stream for its complete lifetime.
 */
class SocketPacketConnection(
    private val input: InputStream,
    private val output: OutputStream,
    private val closeAction: () -> Unit,
    private val scope: CoroutineScope,
    private val onFrame: suspend (ByteArray) -> Unit,
    private val onClosed: (Throwable?) -> Unit
) {
    private val writeMutex = Mutex()
    private val closed = AtomicBoolean(false)
    private var readerJob: Job? = null

    fun start() {
        check(readerJob == null) { "Socket reader already started" }
        readerJob = scope.launch(Dispatchers.IO) {
            var failure: Throwable? = null
            try {
                while (!closed.get()) {
                    val frame = SocketFrameCodec.readFrame(input) ?: break
                    onFrame(frame)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                failure = error
            } finally {
                closeInternal()
                onClosed(failure)
            }
        }
    }

    suspend fun send(payload: ByteArray) {
        val frame = SocketFrameCodec.encode(payload)
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                check(!closed.get()) { "Socket connection is closed" }
                output.write(frame)
                output.flush()
            }
        }
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching(closeAction)
            readerJob?.cancel()
        }
    }

    private fun closeInternal() {
        if (closed.compareAndSet(false, true)) runCatching(closeAction)
    }
}
