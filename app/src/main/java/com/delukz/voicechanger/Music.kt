package com.delukz.voicechanger

import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Scale(val label: String, val degrees: IntArray) {
    MAJOR("Major", intArrayOf(0, 2, 4, 5, 7, 9, 11)),
    MINOR("Minor", intArrayOf(0, 2, 3, 5, 7, 8, 10)),
    CHROMATIC("Chromatic (any note)", intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)),
    SINGLE("One note only (robot)", intArrayOf(0))
}

object Music {
    val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val KEY_NAMES = NOTE_NAMES

    fun freqToMidi(freq: Double): Double = 69.0 + 12.0 * log2(freq / 440.0)
    fun midiToFreq(midi: Double): Double = 440.0 * 2.0.pow((midi - 69.0) / 12.0)
    fun semitoneRatio(semitones: Double): Double = 2.0.pow(semitones / 12.0)

    fun noteName(midi: Int): String {
        val pc = ((midi % 12) + 12) % 12
        val octave = midi / 12 - 1
        return "${NOTE_NAMES[pc]}$octave"
    }

    /** Snap a (fractional) MIDI pitch to the nearest allowed note in key/scale. */
    fun snapMidi(midi: Double, keyRoot: Int, scale: Scale): Int {
        val center = midi.roundToInt()
        var best = center
        var bestDist = Double.MAX_VALUE
        for (candidate in center - 12..center + 12) {
            val pc = ((candidate - keyRoot) % 12 + 12) % 12
            if (pc !in scale.degrees) continue
            val dist = kotlin.math.abs(candidate - midi)
            if (dist < bestDist) { bestDist = dist; best = candidate }
        }
        return best
    }

    /** Correction in semitones to move [freq] onto the nearest note in key/scale. */
    fun correctionSemitones(freq: Double, keyRoot: Int, scale: Scale, strength: Double = 1.0): Double {
        if (freq <= 0.0) return 0.0
        val midi = freqToMidi(freq)
        val target = snapMidi(midi, keyRoot, scale)
        return (target - midi) * strength.coerceIn(0.0, 1.0)
    }
}
