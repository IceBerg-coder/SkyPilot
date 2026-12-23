package com.skypilot.agent.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-duplex PCM audio engine for Gemini Live API:
 * - Captures 16 kHz, 16-bit LE mono PCM from microphone (with hardware AEC + NS when supported)
 * - Plays back 24 kHz, 16-bit LE mono PCM chunks with instant flush on barge-in interruption
 */
class LiveAudioEngine(private val scope: CoroutineScope) {

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null

    private var recordJob: Job? = null
    private var playbackJob: Job? = null

    private val playbackQueue = LinkedBlockingQueue<ByteArray>()
    private val isMuted = AtomicBoolean(false)
    private val running = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    fun start(onPcmChunkBase64: (String) -> Unit): Boolean {
        if (running.getAndSet(true)) return true

        val recMinBuf = AudioRecord.getMinBufferSize(
            GeminiLiveProtocol.INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                GeminiLiveProtocol.INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recMinBuf * 2
            )
        }.getOrNull()

        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            running.set(false)
            return false
        }

        // Attach hardware echo cancellation & noise suppression when available
        val sessionId = record.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = runCatching {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }

        val playMinBuf = AudioTrack.getMinBufferSize(
            GeminiLiveProtocol.OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(GeminiLiveProtocol.OUTPUT_SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(playMinBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioRecord = record
        audioTrack = track
        playbackQueue.clear()

        record.startRecording()
        track.play()

        // 100ms chunks of 16kHz 16-bit mono PCM = 3200 bytes
        val chunkSize = 3200
        recordJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(chunkSize)
            while (isActive && running.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0 && !isMuted.get()) {
                    val b64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                    onPcmChunkBase64(b64)
                }
            }
        }

        playbackJob = scope.launch(Dispatchers.IO) {
            while (isActive && running.get()) {
                val chunk = try {
                    playbackQueue.take()
                } catch (_: InterruptedException) {
                    break
                }
                if (chunk.isNotEmpty() && running.get()) {
                    track.write(chunk, 0, chunk.size)
                }
            }
        }

        return true
    }

    fun enqueueOutputPcm(pcm24kBytes: ByteArray) {
        if (!running.get() || pcm24kBytes.isEmpty()) return
        playbackQueue.offer(pcm24kBytes)
    }

    fun flushPlayback() {
        playbackQueue.clear()
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            if (running.get()) audioTrack?.play()
        }
    }

    fun setMuted(muted: Boolean) {
        isMuted.set(muted)
    }

    fun isMuted(): Boolean = isMuted.get()

    fun stop() {
        if (!running.getAndSet(false)) return
        recordJob?.cancel()
        playbackJob?.cancel()
        recordJob = null
        playbackJob = null
        playbackQueue.clear()

        runCatching { echoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        echoCanceler = null
        noiseSuppressor = null

        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioRecord = null
        audioTrack = null
    }
}
