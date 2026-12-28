package com.github.yuriysemen.resipark.monitor

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Plays the gate audio (REQ-048 §4). Jitter buffer: playback starts once [PREBUFFER_CHUNKS]
 * (about 160 ms) are queued, and after an underrun waits to refill. Nothing is ever dropped to
 * catch up, so a poor link adds delay but no gaps in what was received.
 */
class GateAudioPlayer {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    @Volatile private var muted = false
    private var thread: Thread? = null

    @Synchronized
    fun start() {
        if (running) return
        running = true
        queue.clear()
        thread = Thread({ run() }, "gate-audio").apply { start() }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        queue.clear()
    }

    fun write(pcm: ByteArray) {
        if (running) queue.offer(pcm)
    }

    /** Silenced while this monitor's talk button is held, so its own voice doesn't come back. */
    fun setMuted(m: Boolean) {
        muted = m
    }

    /** Milliseconds of audio waiting to be played. */
    val bufferedMs: Int get() = queue.size * 20

    private fun run() {
        val minBuf = AudioTrack.getMinBufferSize(
            MonitorProtocol.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(MonitorProtocol.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, MonitorProtocol.CHUNK_BYTES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack failed", e)
            return
        }
        val silence = ByteArray(MonitorProtocol.CHUNK_BYTES)
        try {
            track.play()
            var buffering = true
            while (running) {
                if (buffering) {
                    if (queue.size >= PREBUFFER_CHUNKS) buffering = false
                    else { Thread.sleep(10); continue }
                }
                val chunk = queue.poll(60, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    buffering = true // underrun: refill before playing on
                    continue
                }
                track.write(if (muted) silence else chunk, 0, chunk.size)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Playback stopped", e)
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    private companion object {
        const val TAG = "GateAudioPlayer"
        const val PREBUFFER_CHUNKS = 8
    }
}

/** The monitor's microphone while the talk button is held (REQ-048 §5). */
class TalkRecorder(private val onChunk: (ByteArray) -> Unit) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Caller checks RECORD_AUDIO. False if the microphone can't be opened. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            MonitorProtocol.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MonitorProtocol.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, MonitorProtocol.CHUNK_BYTES * 8)
            )
        } catch (e: Exception) {
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release(); return false
        }
        val aec = if (AcousticEchoCanceler.isAvailable()) runCatching {
            AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
        }.getOrNull() else null
        running = true
        thread = Thread({
            try {
                record.startRecording()
                while (running) {
                    val chunk = ByteArray(MonitorProtocol.CHUNK_BYTES)
                    var got = 0
                    while (got < chunk.size && running) {
                        val n = record.read(chunk, got, chunk.size - got)
                        if (n < 0) throw IllegalStateException("read $n")
                        got += n
                    }
                    if (got == chunk.size) onChunk(chunk)
                }
            } catch (e: Exception) {
                Log.w("TalkRecorder", "stopped", e)
            } finally {
                runCatching { record.stop() }
                aec?.release()
                record.release()
                running = false
            }
        }, "talk-mic").apply { start() }
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }
}
