package com.example.kore.midi

import kotlin.math.abs
import kotlin.math.floor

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

data class MidiTempoEvent(
    val tick: Long,
    val microsecondsPerQuarterNote: Int
)

data class ParsedMidiFile(
    val ppq: Int,
    val notes: List<RawMidiData>,
    val tempoEvents: List<MidiTempoEvent>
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

    fun convertTicksToMs(
        rawNotes: List<RawMidiData>,
        tempoEvents: List<MidiTempoEvent>,
        ppq: Int
    ): List<StandardMidiNote> {
        if (ppq <= 0) return emptyList()

        val normalizedTempos = buildList {
            add(MidiTempoEvent(0L, DEFAULT_TEMPO_US_PER_QUARTER))
            addAll(
                tempoEvents
                    .filter { it.tick >= 0L && it.microsecondsPerQuarterNote > 0 }
                    .sortedBy { it.tick }
            )
        }.groupBy { it.tick }
            .map { (_, eventsAtTick) -> eventsAtTick.last() }
            .sortedBy { it.tick }

        fun tickToMilliseconds(targetTick: Long): Long {
            if (targetTick <= 0L) return 0L

            var elapsedMicroseconds = 0.0
            var segmentStartTick = 0L
            var tempoUsPerQuarter = DEFAULT_TEMPO_US_PER_QUARTER

            for (tempoEvent in normalizedTempos) {
                if (tempoEvent.tick <= segmentStartTick) {
                    tempoUsPerQuarter = tempoEvent.microsecondsPerQuarterNote
                    continue
                }
                if (tempoEvent.tick >= targetTick) break

                elapsedMicroseconds += (tempoEvent.tick - segmentStartTick).toDouble() *
                    tempoUsPerQuarter.toDouble() / ppq.toDouble()
                segmentStartTick = tempoEvent.tick
                tempoUsPerQuarter = tempoEvent.microsecondsPerQuarterNote
            }

            elapsedMicroseconds += (targetTick - segmentStartTick).toDouble() *
                tempoUsPerQuarter.toDouble() / ppq.toDouble()
            return (elapsedMicroseconds / 1000.0).toLong()
        }

        return rawNotes
            .sortedWith(compareBy<RawMidiData> { it.startTick }.thenBy { it.pitch })
            .map { raw ->
                StandardMidiNote(
                    startTimeMs = tickToMilliseconds(raw.startTick),
                    endTimeMs = tickToMilliseconds(raw.startTick + raw.durationTick),
                    pitch = raw.pitch
                )
            }
    }

    private const val DEFAULT_TEMPO_US_PER_QUARTER = 500_000
}

/**
 * 硬件延迟校准比对裁判引擎
 */
class MidiScoreEngine(
    private val midiTimeline: List<StandardMidiNote>,
    private val latencyMs: Int // 联动传入：当前测出来的硬件延迟毫秒数
) {
    private val sortedTimeline = midiTimeline.sortedWith(
        compareBy<StandardMidiNote> { it.startTimeMs }
            .thenBy { it.endTimeMs }
            .thenBy { it.pitch }
    )
    private var noteCursor = 0
    private var lastLookupTimeMs: Long? = null
    private var lastCreditedFrameEndMs: Double? = null
    private var accumulatedScore = 0.0
    private var emittedScore = 0

    /**
     * 输入当前伴奏播放器的毫秒进度与大爷唱出的真实频率，输出打分判定
     * @param currentPlayTimeMs 播放器当前的进度 (player.currentPosition)
     * @param userHz 麦克风实时测出的大爷发声赫兹
     */
    fun evaluatePitchRealTime(
        currentPlayTimeMs: Long,
        userHz: Float,
        analyzedFrameDurationMs: Double = DEFAULT_ANALYSIS_FRAME_MS
    ): ScoreResult {
        // 1. 通过减去硬件延迟，修正实际发音的绝对时间戳
        val correctedVoiceTimeMs = currentPlayTimeMs - latencyMs

        // 2. 检索当前修正时间戳下对应的标准音符
        val expectedNote = findExpectedNote(correctedVoiceTimeMs)

        val boundedFrameDuration = analyzedFrameDurationMs.coerceIn(1.0, MAX_CREDIT_INTERVAL_MS)
        val frameStartMs = correctedVoiceTimeMs - boundedFrameDuration / 2.0
        val frameEndMs = correctedVoiceTimeMs + boundedFrameDuration / 2.0

        // 如果用户未发音，判定为 MISS 且不打分
        if (userHz <= 0f) {
            advanceScoringWindow(frameEndMs)
            return ScoreResult(ScoreState.MISS, 0, 0, expectedNote?.pitch ?: 0, 0f)
        }

        // 3. 将真实赫兹转化为浮点数形式的 MIDI Note 音高值，以精确计算偏差分值
        val userPitchFraction = 12.0 * Math.log(userHz.toDouble() / 440.0) / Math.log(2.0) + 69.0
        val userMidiPitch = Math.round(userPitchFraction).toInt()

        // 如果当前没有标准音符（属于空拍/伴奏间奏段），我们依然返回用户的真实音高，但判定为 MISS 且得分增量为 0
        if (expectedNote == null) {
            advanceScoringWindow(frameEndMs)
            return ScoreResult(ScoreState.MISS, 0, userMidiPitch, 0, 0f)
        }

        // 4. 只匹配标准音及其相邻高低八度三个离散点。
        val closestExpectedPitch = closestSupportedOctavePitch(userPitchFraction, expectedNote.pitch)
        val pitchDeviation = (userPitchFraction - closestExpectedPitch).toFloat()
        val absDeviation = abs(pitchDeviation)

        // 5. 得分判定规则
        //    - 偏差在 30 音分（0.3 半音）以内判定为 PERFECT，得 10 分
        //    - 偏差在 60 音分（0.6 半音）以内判定为 GOOD，得 5 分
        //    - 超过则判定为 MISS，得 0 分
        val scoreState = when {
            absDeviation <= PERFECT_TOLERANCE_SEMITONES -> ScoreState.PERFECT
            absDeviation <= GOOD_TOLERANCE_SEMITONES -> ScoreState.GOOD
            else -> ScoreState.MISS
        }
        val scoreDelta = accumulateTimeWeightedScore(
            frameStartMs = frameStartMs,
            frameEndMs = frameEndMs,
            expectedNote = expectedNote,
            scoreState = scoreState
        )
        return ScoreResult(scoreState, scoreDelta, userMidiPitch, closestExpectedPitch, pitchDeviation)
    }

    private fun accumulateTimeWeightedScore(
        frameStartMs: Double,
        frameEndMs: Double,
        expectedNote: StandardMidiNote,
        scoreState: ScoreState
    ): Int {
        val previousFrameEnd = lastCreditedFrameEndMs
        val nonOverlappingStart = maxOf(frameStartMs, previousFrameEnd ?: frameStartMs)
        lastCreditedFrameEndMs = maxOf(previousFrameEnd ?: frameEndMs, frameEndMs)

        val overlapStart = maxOf(nonOverlappingStart, expectedNote.startTimeMs.toDouble())
        val overlapEnd = minOf(frameEndMs, expectedNote.endTimeMs.toDouble())
        val creditedDurationMs = (overlapEnd - overlapStart).coerceAtLeast(0.0)
        val qualityMultiplier = when (scoreState) {
            ScoreState.PERFECT -> 1.0
            ScoreState.GOOD -> 0.5
            ScoreState.MISS -> 0.0
        }

        accumulatedScore += creditedDurationMs * SCORE_POINTS_PER_MS * qualityMultiplier
        val roundedScore = floor(accumulatedScore).toInt()
        val delta = (roundedScore - emittedScore).coerceAtLeast(0)
        emittedScore = roundedScore
        return delta
    }

    private fun findExpectedNote(timeMs: Long): StandardMidiNote? {
        if (lastLookupTimeMs?.let { timeMs < it } == true) {
            noteCursor = 0
        }
        lastLookupTimeMs = timeMs

        while (noteCursor < sortedTimeline.size && sortedTimeline[noteCursor].endTimeMs <= timeMs) {
            noteCursor++
        }
        var index = noteCursor
        while (index < sortedTimeline.size && sortedTimeline[index].startTimeMs <= timeMs) {
            val note = sortedTimeline[index]
            if (timeMs < note.endTimeMs) return note
            index++
        }
        return null
    }

    private fun advanceScoringWindow(frameEndMs: Double) {
        val previousFrameEnd = lastCreditedFrameEndMs
        lastCreditedFrameEndMs = maxOf(previousFrameEnd ?: frameEndMs, frameEndMs)
    }

    /**
     * 计算整首歌理论上全部唱准（PERFECT）的最大可能总得分（依据 MIDI 文件计算）
     */
    fun calculateMaxPerfectScore(): Int {
        if (midiTimeline.isEmpty()) return 0

        val sortedNotes = midiTimeline.sortedBy { it.startTimeMs }
        var mergedStart = sortedNotes.first().startTimeMs
        var mergedEnd = sortedNotes.first().endTimeMs
        var totalScorableDurationMs = 0L

        for (note in sortedNotes.drop(1)) {
            if (note.startTimeMs <= mergedEnd) {
                mergedEnd = maxOf(mergedEnd, note.endTimeMs)
            } else {
                totalScorableDurationMs += (mergedEnd - mergedStart).coerceAtLeast(0L)
                mergedStart = note.startTimeMs
                mergedEnd = note.endTimeMs
            }
        }
        totalScorableDurationMs += (mergedEnd - mergedStart).coerceAtLeast(0L)
        return floor(totalScorableDurationMs * SCORE_POINTS_PER_MS).toInt()
    }

    companion object {
        const val PERFECT_TOLERANCE_SEMITONES = 0.3f
        const val GOOD_TOLERANCE_SEMITONES = 0.6f

        fun closestSupportedOctavePitch(userPitch: Double, expectedPitch: Int): Int {
            val lowerOctave = expectedPitch - 12
            val upperOctave = expectedPitch + 12
            val distanceToLower = abs(userPitch - lowerOctave)
            val distanceToExpected = abs(userPitch - expectedPitch)
            val distanceToUpper = abs(userPitch - upperOctave)
            return when {
                distanceToLower <= distanceToExpected && distanceToLower <= distanceToUpper -> lowerOctave
                distanceToUpper < distanceToExpected -> upperOctave
                else -> expectedPitch
            }
        }

        fun deviationFromSupportedOctavePoint(userPitch: Double, expectedPitch: Int): Float {
            return (userPitch - closestSupportedOctavePitch(userPitch, expectedPitch)).toFloat()
        }

        private const val SCORE_POINTS_PER_MS = 0.2 // 10 points per 50 ms
        private const val DEFAULT_ANALYSIS_FRAME_MS = 50.0
        private const val MAX_CREDIT_INTERVAL_MS = 250.0
    }
}

/**
 * YIN 音高检测器算法实现
 */
class YinPitchDetector(maxWindowSize: Int = 2048) {
    private val windowCapacity = maxWindowSize.coerceAtLeast(4)
    private val yinBuffer = FloatArray(windowCapacity / 2)

    /**
     * 运行 YIN 音高检测算法
     * @param samples 输入的 normalized 单声道 16-bit PCM 数组（范围 [-1.0, 1.0]）
     * @param sampleRate 音频采样率 (Hz)
     * @param threshold 最小周期差分累计阈值（通常为 0.15）
     */
    fun detect(
        samples: FloatArray,
        sampleCount: Int,
        sampleRate: Int,
        threshold: Float = 0.15f
    ): Float {
        val size = sampleCount.coerceIn(0, minOf(samples.size, windowCapacity))
        val halfSize = size / 2
        if (halfSize < 2 || sampleRate <= 0) return -1f
        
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

    companion object {
        fun detect(samples: FloatArray, sampleRate: Int, threshold: Float = 0.15f): Float {
            return YinPitchDetector(samples.size).detect(
                samples = samples,
                sampleCount = samples.size,
                sampleRate = sampleRate,
                threshold = threshold
            )
        }
    }
}

/**
 * 二进制 MIDI 标准文件解析器 (Standard MIDI File Parser)
 */
object MidiFileParser {
    /**
     * 解析标准 MIDI 文件，提取 Ticks 分辨率和所有音符数据
     * @return MIDI 时基、音符及完整 Tempo Map
     */
    fun parseMidi(inputStream: java.io.InputStream): ParsedMidiFile {
        val rawNotes = mutableListOf<RawMidiData>()
        val tempoEvents = mutableListOf<MidiTempoEvent>()
        val activeNotes = mutableMapOf<Int, Long>()
        var ppq = 480 // 默认值
        
        try {
            val header = ByteArray(4)
            if (inputStream.read(header) != 4 || String(header) != "MThd") {
                return ParsedMidiFile(ppq, emptyList(), emptyList())
            }
            
            // 读取 header length (4 字节)
            val headerLength = (inputStream.read() shl 24) or (inputStream.read() shl 16) or (inputStream.read() shl 8) or inputStream.read()
            inputStream.read() // format high byte
            inputStream.read() // format low byte
            val numTracks = (inputStream.read() shl 8) or inputStream.read()
            val division = (inputStream.read() shl 8) or inputStream.read()

            if (division and 0x8000 != 0) {
                return ParsedMidiFile(ppq, emptyList(), emptyList())
            }
            ppq = division.coerceAtLeast(1)
            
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
                        if (runningStatus == 0) break
                        status = runningStatus
                        pos-- // 回退
                    } else if (status in 0x80..0xEF) {
                        runningStatus = status
                    }
                    
                    val eventType = status and 0xF0
                    
                    if (status == 0xFF) {
                        // Meta Event
                        if (pos >= trackBytes.size) break
                        val metaType = trackBytes[pos++].toInt() and 0xFF
                        val metaLength = readVarLen().toInt()
                        val metaEnd = (pos + metaLength).coerceAtMost(trackBytes.size)
                        if (metaType == 0x51 && metaLength >= 3 && pos + 2 < trackBytes.size) {
                            val tempo = ((trackBytes[pos].toInt() and 0xFF) shl 16) or
                                ((trackBytes[pos + 1].toInt() and 0xFF) shl 8) or
                                (trackBytes[pos + 2].toInt() and 0xFF)
                            if (tempo > 0) tempoEvents.add(MidiTempoEvent(absoluteTick, tempo))
                        }
                        pos = metaEnd
                    } else if (status == 0xF0 || status == 0xF7) {
                        // SysEx Event
                        val sysexLength = readVarLen().toInt()
                        pos = (pos + sysexLength).coerceAtMost(trackBytes.size)
                    } else {
                        // Voice Event
                        val channel = status and 0x0F
                        when (eventType) {
                            0x90 -> {
                                if (pos + 1 >= trackBytes.size) break
                                val pitch = trackBytes[pos++].toInt() and 0xFF
                                val velocity = trackBytes[pos++].toInt() and 0xFF
                                val noteKey = (t shl 12) or (channel shl 8) or pitch
                                if (velocity > 0) {
                                    activeNotes[noteKey] = absoluteTick
                                } else {
                                    val start = activeNotes.remove(noteKey)
                                    if (start != null) {
                                        rawNotes.add(RawMidiData(start, absoluteTick - start, pitch))
                                    }
                                }
                            }
                            0x80 -> {
                                if (pos + 1 >= trackBytes.size) break
                                val pitch = trackBytes[pos++].toInt() and 0xFF
                                pos++ // velocity
                                val noteKey = (t shl 12) or (channel shl 8) or pitch
                                val start = activeNotes.remove(noteKey)
                                if (start != null) {
                                    rawNotes.add(RawMidiData(start, absoluteTick - start, pitch))
                                }
                            }
                            0xA0, 0xB0, 0xE0 -> {
                                pos = (pos + 2).coerceAtMost(trackBytes.size)
                            }
                            0xC0, 0xD0 -> {
                                pos = (pos + 1).coerceAtMost(trackBytes.size)
                            }
                            else -> break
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
        
        return ParsedMidiFile(
            ppq = ppq,
            notes = rawNotes.sortedWith(compareBy<RawMidiData> { it.startTick }.thenBy { it.pitch }),
            tempoEvents = tempoEvents.sortedBy { it.tick }
        )
    }
}
