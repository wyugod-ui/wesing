package com.example.kore

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.lang.Exception
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.PI

object AudioCalibrator {

    private const val DEFAULT_SAMPLE_RATE = 44100
    private const val BEEP_FREQ = 1000.0 // 1000 Hz
    private const val BEEP_DURATION_MS = 100
    private const val CALIBRATION_DURATION_MS = 1200
    private const val SILENCE_BEFORE_BEEP_MS = 300
    private const val CALIBRATION_TRIALS = 3
    private const val MAX_TRIAL_SPREAD_MS = 60

    private data class RouteInfo(
        val category: String,
        val label: String,
        val identity: String
    )

    private data class LatencyMeasurement(
        val latencyMs: Int,
        val routedDevice: AudioDeviceInfo?
    )

    private val mediaAttributes: AudioAttributes
        get() = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

    /**
     * Identifies the current active audio output route (speaker, wired, or bluetooth).
     */
    fun getActiveRoute(context: Context): String {
        return resolveActiveRoute(context).category
    }

    /**
     * Translates a route name into a human-readable string.
     */
    fun getActiveRouteLabel(context: Context): String {
        return resolveActiveRoute(context).label
    }

    private fun resolveActiveRoute(
        context: Context,
        routedDevice: AudioDeviceInfo? = null
    ): RouteInfo {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val device = routedDevice ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            audioManager.getAudioDevicesForAttributes(mediaAttributes).firstOrNull()
        } else {
            // Older Android versions do not expose the media strategy's active device.
            // Connected Bluetooth/wired outputs take precedence over the built-in speaker.
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            outputs.firstOrNull { deviceCategory(it) == ROUTE_BLUETOOTH }
                ?: outputs.firstOrNull { deviceCategory(it) == ROUTE_WIRED }
                ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?: outputs.firstOrNull()
        }

        val category = device?.let(::deviceCategory) ?: ROUTE_SPEAKER
        val label = when (category) {
            ROUTE_BLUETOOTH -> "蓝牙设备"
            ROUTE_WIRED -> "有线/USB 音频设备"
            else -> "手机扬声器"
        }
        val identity = device?.let {
            val stableName = it.address.takeIf(String::isNotBlank)
                ?: it.productName?.toString()?.takeIf(String::isNotBlank)
                ?: "default"
            "${it.type}:$stableName"
        } ?: "${AudioDeviceInfo.TYPE_BUILTIN_SPEAKER}:default"
        return RouteInfo(category, label, identity)
    }

    private fun deviceCategory(device: AudioDeviceInfo): String = when (device.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID -> ROUTE_BLUETOOTH

        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_AUX_LINE -> ROUTE_WIRED

        else -> ROUTE_SPEAKER
    }

    private fun calibrationPreferenceKey(routeInfo: RouteInfo, sampleRate: Int): String {
        val deviceHash = routeInfo.identity.lowercase().hashCode().toUInt().toString(16)
        return "calibrated_latency_v2_${routeInfo.category}_${deviceHash}_$sampleRate"
    }

    /**
     * Performs a loopback audio latency calibration.
     * Plays a 100ms beep at 1000Hz, records the audio, and computes the delay.
     * Returns the measured latency in milliseconds, or throws an exception if failed.
     */
    suspend fun calibrate(context: Context): Int = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
        val sampleRate = prefs.getInt("audio_sample_rate", DEFAULT_SAMPLE_RATE)
        val measurements = mutableListOf<LatencyMeasurement>()
        var lastError: Exception? = null

        repeat(CALIBRATION_TRIALS) { trialIndex ->
            try {
                measurements += measureLatencyOnce(context, sampleRate)
            } catch (error: Exception) {
                lastError = error
            }
            if (trialIndex < CALIBRATION_TRIALS - 1) delay(150)
        }

        if (measurements.size < 2) {
            throw lastError ?: Exception("校准失败，请检查音量、麦克风和当前音频设备。")
        }

        val sortedLatencies = measurements.map { it.latencyMs }.sorted()
        val spreadMs = sortedLatencies.last() - sortedLatencies.first()
        if (spreadMs > MAX_TRIAL_SPREAD_MS) {
            throw Exception("校准结果波动过大（$spreadMs 毫秒），请保持设备和环境稳定后重试。")
        }

        val measuredRoutes = measurements.map {
            resolveActiveRoute(context, it.routedDevice)
        }
        if (measuredRoutes.map { it.identity }.distinct().size > 1) {
            throw Exception("校准期间音频输出设备发生变化，请保持当前设备连接后重试。")
        }

        val middle = sortedLatencies.size / 2
        val latencyMs = if (sortedLatencies.size % 2 == 0) {
            (sortedLatencies[middle - 1] + sortedLatencies[middle]) / 2
        } else {
            sortedLatencies[middle]
        }
        val routeInfo = measuredRoutes.first()
        prefs.edit()
            .putInt(calibrationPreferenceKey(routeInfo, sampleRate), latencyMs)
            .putInt("calibrated_latency_${routeInfo.category}", latencyMs)
            .apply()
        latencyMs
    }

    private fun measureLatencyOnce(context: Context, sampleRate: Int): LatencyMeasurement {
        if (ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw Exception("没有麦克风权限，无法进行延迟校准。")
        }

        val channelIn = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelIn, encoding)
        val bufferSize = max(minBufferSize * 2, 2048)

        // Generate beep samples
        val beepSamplesCount = (sampleRate * BEEP_DURATION_MS) / 1000
        val beepBuffer = ShortArray(beepSamplesCount)
        for (i in 0 until beepSamplesCount) {
            beepBuffer[i] = (sin(2.0 * PI * BEEP_FREQ * i / sampleRate) * Short.MAX_VALUE * 0.7).toInt().toShort()
        }

        // Use the same streaming output path as the application's media playback.
        val minOutputBufferSize = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            encoding
        )
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(mediaAttributes)
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(max(minOutputBufferSize, beepBuffer.size * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        // Initialize AudioRecord
        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            channelIn,
            encoding,
            bufferSize
        )

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioTrack.release()
            throw Exception("麦克风初始化失败，请检查录音权限。")
        }

        val totalSamplesToRecord = (sampleRate * CALIBRATION_DURATION_MS) / 1000
        val recordedData = ShortArray(totalSamplesToRecord)

        var writeIndex = 0
        var playIndex = -1
        var routedDevice: AudioDeviceInfo? = null
        var calibrationAec: AcousticEchoCanceler? = null
        var calibrationNs: NoiseSuppressor? = null

        // Start recording
        audioRecord.startRecording()

        try {
            if (AcousticEchoCanceler.isAvailable()) {
                calibrationAec = AcousticEchoCanceler.create(audioRecord.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                calibrationNs = NoiseSuppressor.create(audioRecord.audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (_: Exception) {
            calibrationAec?.release()
            calibrationNs?.release()
            calibrationAec = null
            calibrationNs = null
        }

        try {
            val tempBuffer = ShortArray(1024)
            val silenceSamplesCount = (sampleRate * SILENCE_BEFORE_BEEP_MS) / 1000

            while (writeIndex < totalSamplesToRecord) {
                val remaining = totalSamplesToRecord - writeIndex
                val toRead = tempBuffer.size.coerceAtMost(remaining)
                val readSize = audioRecord.read(tempBuffer, 0, toRead)
                if (readSize > 0) {
                    System.arraycopy(tempBuffer, 0, recordedData, writeIndex, readSize)
                    
                    // If we have recorded enough silence and haven't played yet, trigger the beep!
                    if (playIndex == -1 && writeIndex >= silenceSamplesCount) {
                        // read() has already advanced the capture head by readSize samples.
                        playIndex = writeIndex + readSize
                        audioTrack.play()
                        val written = audioTrack.write(
                            beepBuffer,
                            0,
                            beepBuffer.size,
                            AudioTrack.WRITE_BLOCKING
                        )
                        if (written != beepBuffer.size) {
                            throw Exception("校准失败: 校准音写入不完整 ($written/${beepBuffer.size})。")
                        }
                        routedDevice = audioTrack.routedDevice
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
            try {
                calibrationAec?.release()
                calibrationNs?.release()
            } catch (_: Exception) {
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
        val windowSamples = (sampleRate * windowMs) / 1000 // 15ms window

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
        val latencyMs = (latencySamples * 1000.0 / sampleRate).toInt()

        // Sane range validation
        if (latencyMs < 5 || latencyMs > 800) {
            throw Exception("校准数据异常 (测得 $latencyMs 毫秒)。请在安静环境下重试。")
        }

        return LatencyMeasurement(latencyMs, routedDevice)
    }

    /**
     * Retrieves the saved calibrated latency for the current active route.
     * Returns -1 if no calibration has been performed yet for this route.
     */
    fun getCalibratedLatency(context: Context): Int {
        val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
        val sampleRate = prefs.getInt("audio_sample_rate", DEFAULT_SAMPLE_RATE)
        val routeInfo = resolveActiveRoute(context)
        val routeSpecificKey = calibrationPreferenceKey(routeInfo, sampleRate)
        return if (prefs.contains(routeSpecificKey)) {
            prefs.getInt(routeSpecificKey, -1)
        } else {
            prefs.getInt("calibrated_latency_${routeInfo.category}", -1)
        }
    }

    /**
     * Clears the saved calibrated latency for the current active route.
     */
    fun clearCalibratedLatency(context: Context) {
        val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
        val sampleRate = prefs.getInt("audio_sample_rate", DEFAULT_SAMPLE_RATE)
        val routeInfo = resolveActiveRoute(context)
        prefs.edit()
            .remove(calibrationPreferenceKey(routeInfo, sampleRate))
            .remove("calibrated_latency_${routeInfo.category}")
            .apply()
    }

    private const val ROUTE_SPEAKER = "speaker"
    private const val ROUTE_WIRED = "wired"
    private const val ROUTE_BLUETOOTH = "bluetooth"
}
