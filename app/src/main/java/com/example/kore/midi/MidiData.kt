package com.example.kore.midi

import kotlin.math.abs

/**
 * 格式化后的时间轴标准音符
 * @param startTimeMs 该音符开始的绝对时间（毫秒）
 * @param endTimeMs   该音符结束的绝对时间（毫秒）
 * @param pitch       标准MIDI编号（如60代表C4）
 */
data class StandardMidiNote(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val pitch: Int
)

/**
 * 原始MIDI音符结构
 */
data class RawMidiData(
    val startTick: Long,
    val durationTick: Long,
    val pitch: Int
)

/**
 * 实时打分结果数据包
 */
data class ScoreResult(
    val scoreState: ScoreState,
    val scoreDelta: Int,
    val currentPitch: Int,
    val expectedPitch: Int,
    val pitchDeviation: Float // 用户的音高偏离度，以半音为单位。例如：+0.3表示偏高30音分，-0.5表示偏低50音分
)

enum class ScoreState { PERFECT, GOOD, MISS }

/**
 * 基于 BPM 的时间轴转换器
 */
object MidiTimeConverter {
    /**
     * 将解析出的原始 Tick 列表批量转换为毫秒时间轴列表
     * @param rawNotes 包含 startTick, durationTick, pitch 的原始数据
     * @param bpm 歌曲固定的BPM速度
     * @param ppq MIDI文件的时钟分辨率（默认480）
     */
    fun convertTicksToMs(
        rawNotes: List<RawMidiData>,
        bpm: Int,
        ppq: Int = 480
    ): List<StandardMidiNote> {
        val tickDurationMs = (60.0 * 1000.0) / (bpm * ppq)
        return rawNotes.map { raw ->
            val startTimeMs = (raw.startTick * tickDurationMs).toLong()
            val endTimeMs = ((raw.startTick + raw.durationTick) * tickDurationMs).toLong()
            StandardMidiNote(startTimeMs, endTimeMs, raw.pitch)
        }
    }
}

/**
 * 硬件延迟校准比对裁判引擎
 */
class MidiScoreEngine(
    private val midiTimeline: List<StandardMidiNote>,
    private val latencyMs: Int // 联动传入：当前测出来的硬件延迟毫秒数
) {
    /**
     * 输入当前伴奏播放器的毫秒进度与大爷唱出的真实频率，输出打分判定
     * @param currentPlayTimeMs 播放器当前的进度 (player.currentPosition)
     * @param userHz 麦克风实时测出的大爷发声赫兹
     */
    fun evaluatePitchRealTime(currentPlayTimeMs: Long, userHz: Float): ScoreResult {
        // 1. 通过减去硬件延迟，修正实际发音的绝对时间戳
        val correctedVoiceTimeMs = currentPlayTimeMs - latencyMs

        // 2. 检索当前修正时间戳下对应的标准音符
        val expectedNote = midiTimeline.find { correctedVoiceTimeMs in it.startTimeMs..it.endTimeMs }

        // 如果用户未发音，判定为 MISS 且不打分
        if (userHz <= 0f) {
            return ScoreResult(ScoreState.MISS, 0, 0, expectedNote?.pitch ?: 0, 0f)
        }

        // 3. 将真实赫兹转化为浮点数形式的 MIDI Note 音高值，以精确计算偏差分值
        val userPitchFraction = 12.0 * Math.log(userHz.toDouble() / 440.0) / Math.log(2.0) + 69.0
        val userMidiPitch = Math.round(userPitchFraction).toInt()

        // 如果当前没有标准音符（属于空拍/伴奏间奏段），我们依然返回用户的真实音高，但判定为 MISS 且得分增量为 0
        if (expectedNote == null) {
            return ScoreResult(ScoreState.MISS, 0, userMidiPitch, 0, 0f)
        }

        // 4. 支持高一个八度或低一个八度比对，并在此基础上计算偏差与判定得分
        val targetPitches = listOf(expectedNote.pitch - 12, expectedNote.pitch, expectedNote.pitch + 12)
        val closestExpectedPitch = targetPitches.minByOrNull { abs(userPitchFraction - it) } ?: expectedNote.pitch

        // 5. 计算相对于最接近期望音高值的偏差（单位：半音）
        val pitchDeviation = (userPitchFraction - closestExpectedPitch).toFloat()
        val absDeviation = abs(pitchDeviation)

        // 6. 得分判定规则
        //    - 偏差在 50 音分（0.5 半音）以内判定为 PERFECT，得 10 分
        //    - 偏差在 90 音分（0.9 半音）以内判定为 GOOD，得 5 分
        //    - 超过则判定为 MISS，得 0 分
        return when {
            absDeviation <= 0.5f -> ScoreResult(ScoreState.PERFECT, 10, userMidiPitch, closestExpectedPitch, pitchDeviation)
            absDeviation <= 0.9f -> ScoreResult(ScoreState.GOOD, 5, userMidiPitch, closestExpectedPitch, pitchDeviation)
            else -> ScoreResult(ScoreState.MISS, 0, userMidiPitch, closestExpectedPitch, pitchDeviation)
        }
    }

    /**
     * 计算整首歌理论上全部唱准（PERFECT）的最大可能总得分（依据 MIDI 文件计算）
     */
    fun calculateMaxPerfectScore(sampleRate: Int, bufferSize: Int): Int {
        val frameDurationMs = (bufferSize / 2.0 / sampleRate) * 1000.0
        if (frameDurationMs <= 0.0) return 0

        // 查找音谱时间轴中的最大结束时间
        val maxTimeMs = midiTimeline.maxOfOrNull { it.endTimeMs } ?: return 0

        var maxScore = 0
        var timeMs = 0.0
        while (timeMs <= maxTimeMs) {
            // 检查当前时间戳是否落在任何标准音符的区间内
            val hasNote = midiTimeline.any { timeMs.toLong() in it.startTimeMs..it.endTimeMs }
            if (hasNote) {
                maxScore += 10
            }
            timeMs += frameDurationMs
        }
        return maxScore
    }
}

/**
 * YIN 音高检测器算法实现
 */
object YinPitchDetector {
    /**
     * 运行 YIN 音高检测算法
     * @param samples 输入的 normalized 单声道 16-bit PCM 数组（范围 [-1.0, 1.0]）
     * @param sampleRate 音频采样率 (Hz)
     * @param threshold 最小周期差分累计阈值（通常为 0.15）
     */
    fun detect(samples: FloatArray, sampleRate: Int, threshold: Float = 0.15f): Float {
        val size = samples.size
        val halfSize = size / 2
        if (halfSize <= 0) return -1f
        
        val yinBuffer = FloatArray(halfSize)
        
        // Step 1: 差分函数计算 d_t(tau)
        for (tau in 0 until halfSize) {
            var sum = 0f
            for (i in 0 until halfSize) {
                val delta = samples[i] - samples[i + tau]
                sum += delta * delta
            }
            yinBuffer[tau] = sum
        }
        
        // Step 2: 累积均值归一化差分函数计算 d'_t(tau)
        yinBuffer[0] = 1f
        var runningSum = 0f
        for (tau in 1 until halfSize) {
            runningSum += yinBuffer[tau]
            if (runningSum > 0f) {
                yinBuffer[tau] *= tau / runningSum
            } else {
                yinBuffer[tau] = 1f
            }
        }
        
        // Step 3: 绝对阈值选择
        var tauFound = -1
        for (tau in 2 until halfSize) {
            if (yinBuffer[tau] < threshold) {
                var t = tau
                while (t + 1 < halfSize && yinBuffer[t + 1] < yinBuffer[t]) {
                    t++
                }
                tauFound = t
                break
            }
        }
        
        // 后备逻辑：如果没有低于阈值的候选，寻找合理的局部极小值
        if (tauFound == -1) {
            var minVal = 1e9f
            var minTau = -1
            for (tau in 2 until halfSize) {
                if (yinBuffer[tau] < minVal) {
                    minVal = yinBuffer[tau]
                    minTau = tau
                }
            }
            if (minTau != -1 && minVal < 0.35f) {
                tauFound = minTau
            }
        }
        
        if (tauFound != -1) {
            // Step 4: 抛物线插值微调周期（Sub-sample Interpolation）
            val betterTau: Float
            if (tauFound > 0 && tauFound + 1 < halfSize) {
                val s0 = yinBuffer[tauFound - 1]
                val s1 = yinBuffer[tauFound]
                val s2 = yinBuffer[tauFound + 1]
                val denom = s2 - 2 * s1 + s0
                betterTau = if (Math.abs(denom) > 1e-5f) {
                    tauFound + (s0 - s2) / (2 * denom)
                } else {
                    tauFound.toFloat()
                }
            } else {
                betterTau = tauFound.toFloat()
            }
            
            val pitchHz = sampleRate.toFloat() / betterTau
            // 人唱歌通常频率在 50Hz 到 1200Hz 之间
            if (pitchHz in 50f..1200f) {
                return pitchHz
            }
        }
        
        return -1f
    }
}

/**
 * 二进制 MIDI 标准文件解析器 (Standard MIDI File Parser)
 */
object MidiFileParser {
    /**
     * 解析标准 MIDI 文件，提取 Ticks 分辨率和所有音符数据
     * @return Pair<Int, List<RawMidiData>>，第一个值为 PPQ，第二个值为音符列表
     */
    fun parseMidi(inputStream: java.io.InputStream): Pair<Int, List<RawMidiData>> {
        val rawNotes = mutableListOf<RawMidiData>()
        val activeNotes = mutableMapOf<Int, Long>() // pitch -> startTick
        var ppq = 480 // 默认值
        
        try {
            val header = ByteArray(4)
            if (inputStream.read(header) != 4 || String(header) != "MThd") {
                return Pair(ppq, emptyList())
            }
            
            // 读取 header length (4 字节)
            val headerLength = (inputStream.read() shl 24) or (inputStream.read() shl 16) or (inputStream.read() shl 8) or inputStream.read()
            val format = (inputStream.read() shl 8) or inputStream.read()
            val numTracks = (inputStream.read() shl 8) or inputStream.read()
            val division = (inputStream.read() shl 8) or inputStream.read()
            
            ppq = division and 0x7FFF
            
            // 跳过其余的 MThd 字节
            val remainingHeader = headerLength - 6
            if (remainingHeader > 0) {
                inputStream.skip(remainingHeader.toLong())
            }
            
            // 解析所有 Tracks
            for (t in 0 until numTracks) {
                val trackHeader = ByteArray(4)
                if (inputStream.read(trackHeader) != 4 || String(trackHeader) != "MTrk") {
                    break
                }
                
                val trackLength = (inputStream.read() shl 24) or (inputStream.read() shl 16) or (inputStream.read() shl 8) or inputStream.read()
                
                // 将轨道内容读入内存缓冲区以便快速解析
                val trackBytes = ByteArray(trackLength)
                var bytesRead = 0
                while (bytesRead < trackLength) {
                    val r = inputStream.read(trackBytes, bytesRead, trackLength - bytesRead)
                    if (r <= 0) break
                    bytesRead += r
                }
                
                var pos = 0
                var absoluteTick = 0L
                var runningStatus = 0
                
                fun readVarLen(): Long {
                    var value = 0L
                    var b: Int
                    do {
                        if (pos >= trackBytes.size) return value
                        b = trackBytes[pos++].toInt() and 0xFF
                        value = (value shl 7) or (b and 0x7F).toLong()
                    } while ((b and 0x80) != 0)
                    return value
                }
                
                while (pos < trackBytes.size) {
                    val delta = readVarLen()
                    absoluteTick += delta
                    
                    var status = trackBytes[pos++].toInt() and 0xFF
                    if (status < 0x80) {
                        status = runningStatus
                        pos-- // 回退
                    } else {
                        runningStatus = status
                    }
                    
                    val eventType = status and 0xF0
                    
                    if (status == 0xFF) {
                        // Meta Event
                        val metaType = trackBytes[pos++].toInt() and 0xFF
                        val metaLength = readVarLen().toInt()
                        pos += metaLength // 跳过非音高相关的 Meta 消息
                    } else if (eventType == 0xF0) {
                        // SysEx Event
                        val sysexLength = readVarLen().toInt()
                        pos += sysexLength
                    } else {
                        // Voice Event
                        when (eventType) {
                            0x90 -> {
                                val pitch = trackBytes[pos++].toInt() and 0xFF
                                val velocity = trackBytes[pos++].toInt() and 0xFF
                                if (velocity > 0) {
                                    activeNotes[pitch] = absoluteTick
                                } else {
                                    val start = activeNotes.remove(pitch)
                                    if (start != null) {
                                        rawNotes.add(RawMidiData(start, absoluteTick - start, pitch))
                                    }
                                }
                            }
                            0x80 -> {
                                val pitch = trackBytes[pos++].toInt() and 0xFF
                                val velocity = trackBytes[pos++].toInt() and 0xFF
                                val start = activeNotes.remove(pitch)
                                if (start != null) {
                                    rawNotes.add(RawMidiData(start, absoluteTick - start, pitch))
                                }
                            }
                            0xA0, 0xB0, 0xE0 -> {
                                pos += 2
                            }
                            0xC0, 0xD0 -> {
                                pos += 1
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            try {
                inputStream.close()
            } catch (e: Exception) {}
        }
        
        return Pair(ppq, rawNotes)
    }
}
