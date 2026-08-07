package com.example.kore.midi

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class MidiDataTest {
    @Test
    fun tempoMapConvertsNotesAcrossTempoChange() {
        val notes = listOf(
            RawMidiData(startTick = 0, durationTick = 480, pitch = 60),
            RawMidiData(startTick = 480, durationTick = 480, pitch = 62)
        )

        val converted = MidiTimeConverter.convertTicksToMs(
            rawNotes = notes,
            tempoEvents = listOf(
                MidiTempoEvent(0, 500_000),
                MidiTempoEvent(480, 1_000_000)
            ),
            ppq = 480
        )

        assertEquals(StandardMidiNote(0, 500, 60), converted[0])
        assertEquals(StandardMidiNote(500, 1_500, 62), converted[1])
    }

    @Test
    fun parserExtractsTempoAndChannelNote() {
        val midiBytes = byteArrayOf(
            0x4D, 0x54, 0x68, 0x64, // MThd
            0x00, 0x00, 0x00, 0x06,
            0x00, 0x00, // format 0
            0x00, 0x01, // one track
            0x01, 0xE0.toByte(), // PPQ 480
            0x4D, 0x54, 0x72, 0x6B, // MTrk
            0x00, 0x00, 0x00, 0x14, // 20 track bytes
            0x00, 0xFF.toByte(), 0x51, 0x03, 0x07, 0xA1.toByte(), 0x20,
            0x00, 0x90.toByte(), 0x3C, 0x64,
            0x83.toByte(), 0x60, 0x80.toByte(), 0x3C, 0x00,
            0x00, 0xFF.toByte(), 0x2F, 0x00
        )

        val parsed = MidiFileParser.parseMidi(ByteArrayInputStream(midiBytes))

        assertEquals(480, parsed.ppq)
        assertEquals(listOf(RawMidiData(0, 480, 60)), parsed.notes)
        assertEquals(listOf(MidiTempoEvent(0, 500_000)), parsed.tempoEvents)
    }

    @Test
    fun yinDetectsSyntheticConcertA() {
        val sampleRate = 44_100
        val samples = FloatArray(2_048) { index ->
            (0.7 * sin(2.0 * PI * 440.0 * index / sampleRate)).toFloat()
        }

        val detected = YinPitchDetector(samples.size).detect(samples, samples.size, sampleRate)

        assertEquals(440.0, detected.toDouble(), 1.5)
    }

    @Test
    fun scoreIsIndependentOfAudioCallbackChunkSize() {
        val timeline = listOf(StandardMidiNote(0, 1_000, 69))

        val scoreWith20MsChunks = perfectScoreForChunks(timeline, 20)
        val scoreWith80MsChunks = perfectScoreForChunks(timeline, 80)

        assertEquals(200, scoreWith20MsChunks)
        assertEquals(scoreWith20MsChunks, scoreWith80MsChunks)
    }

    @Test
    fun latencyCompensationSelectsTheNoteAtVoiceTime() {
        val engine = MidiScoreEngine(
            midiTimeline = listOf(
                StandardMidiNote(0, 500, 60),
                StandardMidiNote(500, 1_000, 62)
            ),
            latencyMs = 100
        )

        val result = engine.evaluatePitchRealTime(
            currentPlayTimeMs = 550,
            userHz = midiFrequency(60.0),
            analyzedFrameDurationMs = 20.0
        )

        assertEquals(ScoreState.PERFECT, result.scoreState)
        assertEquals(60, result.expectedPitch)
    }

    @Test
    fun silenceDoesNotCreateDeferredCredit() {
        val engine = MidiScoreEngine(
            midiTimeline = listOf(StandardMidiNote(0, 1_000, 69)),
            latencyMs = 0
        )

        val firstScore = engine.evaluatePitchRealTime(25, 440f, 50.0).scoreDelta
        engine.evaluatePitchRealTime(475, -1f, 50.0)
        val scoreAfterSilence = engine.evaluatePitchRealTime(900, 440f, 50.0).scoreDelta

        assertEquals(10, firstScore)
        assertEquals(10, scoreAfterSilence)
    }

    @Test
    fun backwardTimestampDoesNotDoubleScoreAnAnalyzedWindow() {
        val engine = MidiScoreEngine(
            midiTimeline = listOf(StandardMidiNote(0, 1_000, 69)),
            latencyMs = 0
        )

        val firstScore = engine.evaluatePitchRealTime(100, 440f, 50.0).scoreDelta
        val repeatedEarlierScore = engine.evaluatePitchRealTime(90, 440f, 50.0).scoreDelta

        assertEquals(10, firstScore)
        assertEquals(0, repeatedEarlierScore)
    }

    @Test
    fun pitchRulesUseThreeDiscreteOctavePointsAndThirtySixtyCentThresholds() {
        // A2, A3 and A4 are independent valid centers for an A3 target.
        assertEquals(ScoreState.PERFECT, scoreStateForPitch(45.0))
        assertEquals(ScoreState.PERFECT, scoreStateForPitch(57.0))
        assertEquals(ScoreState.PERFECT, scoreStateForPitch(69.0))
        assertEquals(ScoreState.PERFECT, scoreStateForPitch(69.299))
        assertEquals(ScoreState.PERFECT, scoreStateForPitch(44.701))

        assertEquals(ScoreState.PERFECT, scoreStateForPitch(57.299))
        assertEquals(ScoreState.PERFECT, scoreStateForPitch(56.701))

        assertEquals(ScoreState.GOOD, scoreStateForPitch(57.301))
        assertEquals(ScoreState.GOOD, scoreStateForPitch(56.699))
        assertEquals(ScoreState.GOOD, scoreStateForPitch(57.599))
        assertEquals(ScoreState.GOOD, scoreStateForPitch(56.401))

        assertEquals(ScoreState.MISS, scoreStateForPitch(57.601))
        assertEquals(ScoreState.MISS, scoreStateForPitch(56.399))
        assertEquals(ScoreState.MISS, scoreStateForPitch(63.0)) // A3-A4 midpoint is not a range match.
        assertEquals(ScoreState.MISS, scoreStateForPitch(81.0)) // A5 is outside the supported octave points.
    }

    @Test
    fun maxScoreUsesMergedScorableDuration() {
        val engine = MidiScoreEngine(
            midiTimeline = listOf(
                StandardMidiNote(0, 500, 60),
                StandardMidiNote(400, 1_000, 64)
            ),
            latencyMs = 0
        )

        assertEquals(200, engine.calculateMaxPerfectScore())
    }

    private fun perfectScoreForChunks(
        timeline: List<StandardMidiNote>,
        chunkDurationMs: Int
    ): Int {
        val engine = MidiScoreEngine(timeline, latencyMs = 0)
        var chunkStart = 0
        var score = 0
        while (chunkStart < 1_000) {
            val chunkEnd = (chunkStart + chunkDurationMs).coerceAtMost(1_000)
            val duration = chunkEnd - chunkStart
            val center = chunkStart + duration / 2L
            score += engine.evaluatePitchRealTime(
                currentPlayTimeMs = center,
                userHz = 440f,
                analyzedFrameDurationMs = duration.toDouble()
            ).scoreDelta
            chunkStart = chunkEnd
        }
        return score
    }

    private fun midiFrequency(midiPitch: Double): Float {
        return (440.0 * 2.0.pow((midiPitch - 69.0) / 12.0)).toFloat()
    }

    private fun scoreStateForPitch(userMidiPitch: Double): ScoreState {
        val engine = MidiScoreEngine(listOf(StandardMidiNote(0, 100, 57)), latencyMs = 0)
        return engine.evaluatePitchRealTime(
            currentPlayTimeMs = 25,
            userHz = midiFrequency(userMidiPitch),
            analyzedFrameDurationMs = 50.0
        ).scoreState
    }
}
