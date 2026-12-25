package com.volnamesh.app.audio

import android.content.Context
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.data.transport.HybridTransportManager
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.SecretKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Connects the codec/audio hardware to the shared encrypted Mesh transport. */
class PttAudioSession(
    context: Context,
    private val transportManager: HybridTransportManager,
    private val senderId: String,
    private val channelId: Int,
    private val channelKey: SecretKey,
    private val packetEncryption: MeshPacketEncryption = MeshPacketEncryption()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val player = PttAudioPlayer(context)
    private val recorder = PttAudioRecorder { encoded, sampleCount, sampleRate ->
        val frame = encodeFrame(encoded, sampleCount, sampleRate)
        val packet = packetEncryption.seal(
            plaintext = frame,
            key = channelKey,
            senderId = senderId,
            channelId = channelId,
            payloadType = MeshPayloadType.PTT_AUDIO
        )
        val result = transportManager.send(packet)
        result.getOrThrow()
    }

    val microphoneLevel = recorder.level
    val activeSpeaker = player.activeSpeaker

    fun start() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            transportManager.localPackets.collect { packet ->
                if (packet.channelId != channelId || packet.payloadType != MeshPayloadType.PTT_AUDIO) {
                    return@collect
                }
                runCatching {
                    val plaintext = packetEncryption.open(packet, channelKey)
                    val frame = decodeFrame(plaintext)
                    player.enqueue(packet.senderId, frame.encoded, frame.sampleCount, frame.sampleRate)
                }
            }
        }
    }

    suspend fun startTalking(sampleRate: Int = VoiceCodec.SAMPLE_RATE_16_KHZ) {
        check(running.get()) { "PTT session is not started" }
        transportManager.setPttActive(true)
        try {
            recorder.start(sampleRate = sampleRate, frameDurationMs = FRAME_DURATION_MS)
        } catch (error: Throwable) {
            transportManager.setPttActive(false)
            throw error
        }
    }

    suspend fun stopTalking() {
        try {
            recorder.stop()
            player.endTransmission()
        } finally {
            transportManager.setPttActive(false)
        }
    }

    suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        recorder.stop()
        transportManager.setPttActive(false)
        player.stop()
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    private data class DecodedFrame(
        val sampleRate: Int,
        val sampleCount: Int,
        val encoded: ByteArray
    )

    private fun encodeFrame(encoded: ByteArray, sampleCount: Int, sampleRate: Int): ByteArray {
        require(encoded.size <= MAX_ENCODED_FRAME_BYTES)
        return ByteBuffer.allocate(FRAME_HEADER_BYTES + encoded.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(sampleRate)
            .putInt(sampleCount)
            .put(encoded)
            .array()
    }

    private fun decodeFrame(bytes: ByteArray): DecodedFrame {
        require(bytes.size in (FRAME_HEADER_BYTES + 4)..(FRAME_HEADER_BYTES + MAX_ENCODED_FRAME_BYTES))
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val sampleRate = buffer.int
        val sampleCount = buffer.int
        require(sampleRate == VoiceCodec.SAMPLE_RATE_8_KHZ ||
            sampleRate == VoiceCodec.SAMPLE_RATE_16_KHZ)
        require(sampleCount in 1..(sampleRate * FRAME_DURATION_MS / 1_000))
        val encoded = ByteArray(buffer.remaining()).also(buffer::get)
        return DecodedFrame(sampleRate, sampleCount, encoded)
    }

    companion object {
        private const val FRAME_DURATION_MS = 200
        private const val FRAME_HEADER_BYTES = 8
        private const val MAX_ENCODED_FRAME_BYTES = 8 * 1024
    }
}
