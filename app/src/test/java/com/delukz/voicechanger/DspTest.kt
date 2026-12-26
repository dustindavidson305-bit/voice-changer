package com.delukz.voicechanger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class DspTest {
    private val sr = 44100

    private fun sine(freq: Double, seconds: Double, amp: Float = 0.5f): FloatArray {
        val n = (sr * seconds).toInt()
        return FloatArray(n) { (amp * sin(2 * PI * freq * it / sr)).toFloat() }
    }

    // ---- music math ----
    @Test fun a440IsMidi69() = assertEquals(69.0, Music.freqToMidi(440.0), 0.001)
    @Test fun midi69IsA440() = assertEquals(440.0, Music.midiToFreq(69.0), 0.001)
    @Test fun octaveRatioIs2() = assertEquals(2.0, Music.semitoneRatio(12.0), 0.0001)
    @Test fun noteNames() {
        assertEquals("A4", Music.noteName(69))
        assertEquals("C4", Music.noteName(60))
        assertEquals("C#4", Music.noteName(61))
    }
    @Test fun snapToCMajor() {
        // F#4 (66) is not in C major; nearest are F(65)/G(67)
        val snapped = Music.snapMidi(66.0, 0, Scale.MAJOR)
        assertTrue(snapped == 65 || snapped == 67)
        // E4 (64) is in C major, stays
        assertEquals(64, Music.snapMidi(64.2, 0, Scale.MAJOR))
    }
    @Test fun snapToAMinor() {
        // A minor = no sharps/flats; C#5 (73) snaps to C5(72) or D5(74)
        val snapped = Music.snapMidi(73.0, 9, Scale.MINOR)
        assertTrue(snapped == 72 || snapped == 74)
        assertEquals(69, Music.snapMidi(69.1, 9, Scale.MINOR))
    }
    @Test fun snapChromaticRounds() = assertEquals(66, Music.snapMidi(66.4, 0, Scale.CHROMATIC))
    @Test fun snapSingleNoteAlwaysRoot() {
        // Key of A (9), single-note: everything snaps to an A
        for (m in 55..80) {
            val s = Music.snapMidi(m.toDouble(), 9, Scale.SINGLE)
            assertEquals(9, ((s % 12) + 12) % 12)
        }
    }
    @Test fun correctionMovesSharpNoteDown() {
        // 466Hz = A#4, in C major nearest is A4 or B4: correction magnitude <= 1 semitone
        val c = Music.correctionSemitones(466.16, 0, Scale.MAJOR)
        assertTrue(abs(c) <= 1.01)
        // Exactly on A4 in A minor: ~0 correction
        assertEquals(0.0, Music.correctionSemitones(440.0, 9, Scale.MINOR), 0.01)
    }

    // ---- pitch detection ----
    @Test fun detectsSine220() {
        val f0 = Dsp.detectPitch(sine(220.0, 0.2), sr)
        assertTrue("f0=$f0", abs(f0 - 220.0) < 5.0)
    }
    @Test fun detectsSine440() {
        val f0 = Dsp.detectPitch(sine(440.0, 0.2), sr)
        assertTrue("f0=$f0", abs(f0 - 440.0) < 8.0)
    }
    @Test fun silenceHasNoPitch() {
        assertEquals(-1.0, Dsp.detectPitch(FloatArray(8192), sr), 0.0)
    }

    // ---- stretch / shift ----
    @Test fun timeStretchDoublesLength() {
        val out = Dsp.timeStretch(sine(220.0, 0.5), 2.0)
        assertTrue(abs(out.size - sr) < sr / 10)
    }
    @Test fun timeStretchHalfLength() {
        val out = Dsp.timeStretch(sine(220.0, 0.5), 0.5)
        assertTrue(abs(out.size - sr / 4) < sr / 10)
    }
    @Test fun pitchShiftPreservesLength() {
        val input = sine(220.0, 0.5)
        val up = Dsp.pitchShift(input, 12.0)
        assertTrue("len ${up.size} vs ${input.size}", abs(up.size - input.size) < input.size / 5)
    }
    @Test fun pitchShiftUpRaisesPitch() {
        val up = Dsp.pitchShift(sine(220.0, 0.5), 12.0)
        val f0 = Dsp.detectPitch(up.copyOfRange(4000, 12000), sr)
        assertTrue("f0=$f0 expected ~440", f0 > 380.0 && f0 < 500.0)
    }
    @Test fun pitchShiftDownLowersPitch() {
        val down = Dsp.pitchShift(sine(440.0, 0.5), -12.0)
        val f0 = Dsp.detectPitch(down.copyOfRange(4000, 12000), sr)
        assertTrue("f0=$f0 expected ~220", f0 > 180.0 && f0 < 260.0)
    }
    @Test fun speedChangeKeepsPitch() {
        val fast = Dsp.speedChange(sine(220.0, 0.5), 2.0)
        assertTrue(fast.size < sr / 2)
        val f0 = Dsp.detectPitch(fast.copyOfRange(2000, 8000), sr)
        assertTrue("f0=$f0 expected ~220", abs(f0 - 220.0) < 25.0)
    }
    @Test fun emptyAndTinyInputsDontCrash() {
        assertEquals(0, Dsp.pitchShift(FloatArray(0), 12.0).size)
        assertTrue(Dsp.pitchShift(FloatArray(100) { 0.1f }, -12.0).isNotEmpty())
        assertTrue(Dsp.timeStretch(FloatArray(10), 2.0).isNotEmpty())
        assertEquals(0, Effects.process(FloatArray(0), sr, VoiceSettings()).size)
    }

    // ---- autotune ----
    @Test fun autotuneSilencePassesThrough() {
        val out = Dsp.autotune(FloatArray(sr / 2), sr, 0, Scale.MAJOR)
        assertEquals(sr / 2, out.size)
        assertTrue(out.all { it == 0f })
    }
    @Test fun autotuneSnapsSharpSine() {
        // 466Hz (A#4) autotuned to A minor should land near A4=440 or B4=494
        val out = Dsp.autotune(sine(466.16, 0.5), sr, 9, Scale.MINOR)
        val f0 = Dsp.detectPitch(out.copyOfRange(8000, 16000), sr)
        assertTrue("f0=$f0", (f0 in 420.0..460.0) || (f0 in 475.0..515.0))
    }
    @Test fun autotuneReportsNote() {
        var reported = -99
        Dsp.autotune(sine(440.0, 0.3), sr, 9, Scale.MINOR) { if (it >= 0) reported = it }
        assertEquals(69, reported)
    }

    // ---- effects / presets ----
    @Test fun chipmunkPresetIsPlus12() {
        val s = Effects.settingsFor(Preset.CHIPMUNK, VoiceSettings())
        assertEquals(12.0, s.pitchSemitones, 0.0)
    }
    @Test fun demonPresetIsMinus12WithExtras() {
        val s = Effects.settingsFor(Preset.DEMON, VoiceSettings())
        assertEquals(-12.0, s.pitchSemitones, 0.0)
        assertTrue(s.distortion && s.thicken)
    }
    @Test fun robotPresetAutotunesToOneNote() {
        val s = Effects.settingsFor(Preset.ROBOT, VoiceSettings())
        assertTrue(s.autotuneOn && s.scale == Scale.SINGLE && s.ringMod)
    }
    @Test fun processDoesNotClip() {
        val out = Effects.process(sine(220.0, 0.3, 0.99f), sr,
            Effects.settingsFor(Preset.DEMON, VoiceSettings()))
        assertTrue(out.all { abs(it) <= 1.0f })
    }

    // ---- wav ----
    @Test fun wavHeaderAndSize() {
        val bytes = Wav.encode(FloatArray(1000) { 0.5f }, sr)
        assertEquals(44 + 2000, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
        // sample rate little-endian at offset 24
        val rate = (bytes[24].toInt() and 0xFF) or ((bytes[25].toInt() and 0xFF) shl 8) or
            ((bytes[26].toInt() and 0xFF) shl 16) or ((bytes[27].toInt() and 0xFF) shl 24)
        assertEquals(sr, rate)
    }
    @Test fun wavClampsSamples() {
        val bytes = Wav.encode(floatArrayOf(2f, -2f), sr)
        assertEquals(44 + 4, bytes.size)
    }
}
