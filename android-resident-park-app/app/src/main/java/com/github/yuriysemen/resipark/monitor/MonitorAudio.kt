package com.github.yuriysemen.resipark.monitor

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.util.Log
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The gate microphone, streamed while at least one monitor listens (REQ-048 §4): unprocessed
 * `MIC` source, 48 kHz mono 16-bit, 20 ms chunks, continuous (no gaps: one blocking reader thread).
 */
class MicCapture(private val onChunk: (ByteArray) -> Unit) {
    @Volatile private var thread: Thread? = null
    @Volatile private var running = false

    val isRunning: Boolean get() = running

    /** False if the microphone can't be opened (no permission, or in use). Caller checks permission. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            MonitorProtocol.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                MonitorProtocol.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, MonitorProtocol.CHUNK_BYTES * 8)
            )
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord failed", e)
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        running = true
        thread = Thread({
            try {
                record.startRecording()
                while (running) {
                    val chunk = ByteArray(MonitorProtocol.CHUNK_BYTES)
                    var got = 0
                    while (got < chunk.size && running) {
                        val n = record.read(chunk, got, chunk.size - got)
                        if (n < 0) throw IllegalStateException("AudioRecord.read $n")
                        got += n
                    }
                    if (got == chunk.size) onChunk(chunk)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Microphone stopped", e)
            } finally {
                runCatching { record.stop() }
                record.release()
                running = false
            }
        }, "monitor-mic").apply { start() }
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private companion object { const val TAG = "MicCapture" }
}

/**
 * Plays a monitor's talk-back on the loudspeaker (REQ-048 §5): a short tone first, so people at the
 * gate know someone speaks, then the voice. Media stream, so ringer and silent mode don't mute it;
 * the media volume is raised to the talk-back setting while talking and restored afterwards.
 */
class TalkPlayer(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var thread: Thread? = null
    @Volatile private var playing = false

    @Synchronized
    fun start(volume: Float) {
        if (playing) return
        // The previous talk may still be playing out its last chunks.
        thread?.join(1_000)
        playing = true
        queue.clear()
        thread = Thread({ run(volume) }, "monitor-talk").apply { start() }
    }

    fun write(pcm: ByteArray) {
        if (playing && queue.size < MAX_QUEUED) queue.offer(pcm)
    }

    /** Lets what's queued finish, then stops. */
    @Synchronized
    fun stop() {
        playing = false
    }

    private fun run(volume: Float) {
        val stream = AudioManager.STREAM_MUSIC
        val oldVolume = audioManager.getStreamVolume(stream)
        val max = audioManager.getStreamMaxVolume(stream)
        runCatching {
            audioManager.setStreamVolume(stream, (volume.coerceIn(0f, 1f) * max).toInt().coerceAtLeast(1), 0)
        }
        var track: AudioTrack? = null
        try {
            runCatching {
                val tone = ToneGenerator(stream, 90)
                tone.startTone(ToneGenerator.TONE_PROP_ACK, 250)
                Thread.sleep(300)
                tone.release()
            }
            val minBuf = AudioTrack.getMinBufferSize(
                MonitorProtocol.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            track = AudioTrack.Builder()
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
                .setBufferSizeInBytes(maxOf(minBuf, MonitorProtocol.CHUNK_BYTES * 8))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            while (playing || queue.isNotEmpty()) {
                val chunk = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                track.write(chunk, 0, chunk.size)
            }
            // Let the last buffer play out.
            Thread.sleep(200)
        } catch (e: Exception) {
            Log.w("TalkPlayer", "Playback failed", e)
        } finally {
            runCatching { track?.stop() }
            track?.release()
            runCatching { audioManager.setStreamVolume(stream, oldVolume, 0) }
        }
    }

    private companion object {
        /** 10 s of audio; more means the speaker can't keep up, drop rather than grow forever. */
        const val MAX_QUEUED = 500
    }
}
