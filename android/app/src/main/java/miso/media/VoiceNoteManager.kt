package miso.media

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import kotlin.math.min

data class RecordedVoiceNote(
    val file: File,
    val bytes: ByteArray,
    val durationMs: Int,
    val waveform: ByteArray
)

/**
 * Native Android voice-note recorder and playback helper.
 * Never accesses the microphone until [startRecording] is explicitly called after user action.
 */
class VoiceNoteManager(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var startTimeMs: Long = 0L
    private val amplitudeSamples = mutableListOf<Byte>()

    private var player: MediaPlayer? = null
    private var playingTempFile: File? = null

    fun startRecording(): Boolean {
        stopRecordingCleanup()
        return runCatching {
            val dir = File(context.cacheDir, "miso_voice").apply { mkdirs() }
            val out = File(dir, "voice_${System.currentTimeMillis()}.m4a")
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(24_000) // ~3 KB/s -> crisp voice within BLE mesh limits
            r.setMaxDuration(45_000) // Cap at 45s (~135 KB) so encrypted chunks stay BLE-friendly
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            currentFile = out
            startTimeMs = System.currentTimeMillis()
            amplitudeSamples.clear()
            true
        }.getOrElse {
            stopRecordingCleanup()
            false
        }
    }

    /** Samples current microphone amplitude (0..100) for live waveform visualization. */
    fun sampleAmplitude(): Int {
        val raw = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        val normalized = min(100, (raw / 260).coerceIn(6, 100))
        if (amplitudeSamples.size < 240) {
            amplitudeSamples.add(normalized.toByte())
        }
        return normalized
    }

    fun elapsedMs(): Int = (System.currentTimeMillis() - startTimeMs).coerceAtLeast(0L).toInt()

    fun finishRecording(): RecordedVoiceNote? {
        val file = currentFile ?: return null
        val duration = elapsedMs().coerceAtLeast(400)
        val ok = runCatching {
            recorder?.stop()
            recorder?.release()
            recorder = null
            true
        }.getOrDefault(false)
        currentFile = null
        if (!ok || !file.exists() || file.length() <= 0L) {
            runCatching { file.delete() }
            return null
        }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        runCatching { file.delete() }
        val condensedWave = downsampleWaveform(amplitudeSamples, 32)
        return RecordedVoiceNote(
            file = file,
            bytes = bytes,
            durationMs = duration,
            waveform = condensedWave
        )
    }

    fun cancelRecording() {
        stopRecordingCleanup()
    }

    private fun stopRecordingCleanup() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        currentFile?.let { runCatching { it.delete() } }
        currentFile = null
        amplitudeSamples.clear()
    }

    fun playBytes(
        bytes: ByteArray,
        speed: Float = 1.0f,
        onCompletion: () -> Unit
    ): Boolean {
        stopPlayback()
        return runCatching {
            val dir = File(context.cacheDir, "miso_play").apply { mkdirs() }
            val temp = File(dir, "play_${System.currentTimeMillis()}.m4a")
            temp.writeBytes(bytes)
            playingTempFile = temp
            val mp = MediaPlayer().apply {
                setDataSource(temp.absolutePath)
                prepare()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    playbackParams = playbackParams.setSpeed(speed)
                }
                setOnCompletionListener {
                    stopPlayback()
                    onCompletion()
                }
                start()
            }
            player = mp
            true
        }.getOrElse {
            stopPlayback()
            false
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                player?.let { mp ->
                    if (mp.isPlaying) {
                        mp.playbackParams = mp.playbackParams.setSpeed(speed)
                    }
                }
            }
        }
    }

    fun playbackProgress(): Float {
        val mp = player ?: return 0f
        return runCatching {
            val dur = mp.duration.coerceAtLeast(1)
            (mp.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        }.getOrDefault(0f)
    }

    fun isPlaying(): Boolean = runCatching { player?.isPlaying == true }.getOrDefault(false)

    fun stopPlayback() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playingTempFile?.let { runCatching { it.delete() } }
        playingTempFile = null
    }

    private fun downsampleWaveform(samples: List<Byte>, targetBars: Int): ByteArray {
        if (samples.isEmpty()) {
            return ByteArray(targetBars) { 28 }
        }
        if (samples.size <= targetBars) {
            return ByteArray(targetBars) { idx ->
                samples[(idx * samples.size) / targetBars]
            }
        }
        val out = ByteArray(targetBars)
        val bucket = samples.size.toFloat() / targetBars.toFloat()
        for (i in 0 until targetBars) {
            val start = (i * bucket).toInt().coerceIn(0, samples.lastIndex)
            val end = (((i + 1) * bucket).toInt()).coerceIn(start + 1, samples.size)
            var sum = 0
            for (j in start until end) sum += (samples[j].toInt() and 0xFF)
            out[i] = (sum / (end - start)).coerceIn(8, 100).toByte()
        }
        return out
    }
}
