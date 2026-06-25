package com.example.kore

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.Exception
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.PI

object AudioCalibrator {

    private const val SAMPLE_RATE = 44100
    private const val BEEP_FREQ = 1000.0 // 1000 Hz
    private const val BEEP_DURATION_MS = 100
    private const val CALIBRATION_DURATION_MS = 1200
    private const val SILENCE_BEFORE_BEEP_MS = 300

    /**
     * Identifies the current active audio output route (speaker, wired, or bluetooth).
     */
    fun getActiveRoute(context: Context): String {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var hasWired = false
        var hasBluetooth = false
        for (device in devices) {
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET -> hasWired = true
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> hasBluetooth = true
            }
        }
        return when {
            hasWired -> "wired"
            hasBluetooth -> "bluetooth"
            else -> "speaker"
        }
    }

    /**
     * Translates a route name into a human-readable string.
     */
    fun getActiveRouteLabel(context: Context): String {
        return when (getActiveRoute(context)) {
            "wired" -> "有线耳机"
            "bluetooth" -> "蓝牙耳机"
            else -> "扬声器外放"
        }
    }

    /**
     * Performs a loopback audio latency calibration.
     * Plays a 100ms beep at 1000Hz, records the audio, and computes the delay.
     * Returns the measured latency in milliseconds, or throws an exception if failed.
     */
    suspend fun calibrate(context: Context): Int = withContext(Dispatchers.IO) {
        val channelIn = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelIn, encoding)
        val bufferSize = max(minBufferSize * 2, 2048)

        // Generate beep samples
        val beepSamplesCount = (SAMPLE_RATE * BEEP_DURATION_MS) / 1000
        val beepBuffer = ShortArray(beepSamplesCount)
        for (i in 0 until beepSamplesCount) {
            beepBuffer[i] = (sin(2.0 * PI * BEEP_FREQ * i / SAMPLE_RATE) * Short.MAX_VALUE * 0.7).toInt().toShort()
        }

        // Initialize AudioTrack for static playback
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(beepBuffer.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        audioTrack.write(beepBuffer, 0, beepBuffer.size)

        // Initialize AudioRecord
        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            channelIn,
            encoding,
            bufferSize
        )

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioTrack.release()
            throw Exception("麦克风初始化失败，请检查录音权限。")
        }

        val totalSamplesToRecord = (SAMPLE_RATE * CALIBRATION_DURATION_MS) / 1000
        val recordedData = ShortArray(totalSamplesToRecord)

        var writeIndex = 0
        var playIndex = -1

        // Start recording
        audioRecord.startRecording()

        try {
            val tempBuffer = ShortArray(1024)
            val silenceSamplesCount = (SAMPLE_RATE * SILENCE_BEFORE_BEEP_MS) / 1000

            while (writeIndex < totalSamplesToRecord) {
                val remaining = totalSamplesToRecord - writeIndex
                val toRead = tempBuffer.size.coerceAtMost(remaining)
                val readSize = audioRecord.read(tempBuffer, 0, toRead)
                if (readSize > 0) {
                    System.arraycopy(tempBuffer, 0, recordedData, writeIndex, readSize)
                    
                    // If we have recorded enough silence and haven't played yet, trigger the beep!
                    if (playIndex == -1 && writeIndex >= silenceSamplesCount) {
                        playIndex = writeIndex
                        audioTrack.play()
                    }
                    
                    writeIndex += readSize
                } else if (readSize < 0) {
                    throw Exception("录音数据读取错误，错误码: $readSize")
                }
            }
        } finally {
            // Guarantee resource cleanup
            try {
                audioRecord.stop()
            } catch (e: Exception) {
                // Ignore
            }
            try {
                audioRecord.release()
            } catch (e: Exception) {
                // Ignore
            }
            try {
                audioTrack.stop()
            } catch (e: Exception) {
                // Ignore
            }
            try {
                audioTrack.release()
            } catch (e: Exception) {
                // Ignore
            }
        }

        // Run Onset Detection algorithm
        if (playIndex == -1) {
            throw Exception("校准失败: 未能触发音频播放。")
        }

        // 1. Analyze background noise in the silence period (0 to playIndex)
        var noiseSum = 0L
        val noiseEndIndex = playIndex.coerceAtMost(recordedData.size)
        for (i in 0 until noiseEndIndex) {
            noiseSum += abs(recordedData[i].toInt())
        }
        val noiseAvg = if (noiseEndIndex > 0) noiseSum.toDouble() / noiseEndIndex else 0.0

        // 2. Set adaptive threshold (at least 600 to prevent silent room false triggers)
        val threshold = max(noiseAvg * 4.5, 600.0)

        // 3. Scan from playIndex to find the beep onset
        var detectIndex = -1
        val windowMs = 15
        val windowSamples = (SAMPLE_RATE * windowMs) / 1000 // 15ms window

        for (i in playIndex until recordedData.size - windowSamples) {
            if (abs(recordedData[i].toInt()) > threshold) {
                // Verify the signal remains loud for the window duration to filter out transient pop noise
                var loudCount = 0
                for (j in 0 until windowSamples) {
                    if (abs(recordedData[i + j].toInt()) > threshold * 0.7) {
                        loudCount++
                    }
                }
                // If at least 80% of samples are above 0.7 * threshold, it is the beep onset
                if (loudCount > windowSamples * 0.8) {
                    detectIndex = i
                    break
                }
            }
        }

        if (detectIndex == -1) {
            throw Exception("未检测到校准音。请调大媒体音量，并将麦克风靠近发声器重试。")
        }

        // 4. Calculate latency in milliseconds
        val latencySamples = detectIndex - playIndex
        val latencyMs = (latencySamples * 1000.0 / SAMPLE_RATE).toInt()

        // Sane range validation
        if (latencyMs < 5 || latencyMs > 800) {
            throw Exception("校准数据异常 (测得 $latencyMs 毫秒)。请在安静环境下重试。")
        }

        // Save to SharedPreferences
        val activeRoute = getActiveRoute(context)
        val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
        prefs.edit().putInt("calibrated_latency_$activeRoute", latencyMs).apply()

        return@withContext latencyMs
    }

    /**
     * Retrieves the saved calibrated latency for the current active route.
     * Returns -1 if no calibration has been performed yet for this route.
     */
    fun getCalibratedLatency(context: Context): Int {
        val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
        val activeRoute = getActiveRoute(context)
        return prefs.getInt("calibrated_latency_$activeRoute", -1)
    }

    /**
     * Clears the saved calibrated latency for the current active route.
     */
    fun clearCalibratedLatency(context: Context) {
        val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
        val activeRoute = getActiveRoute(context)
        prefs.edit().remove("calibrated_latency_$activeRoute").apply()
    }
}
