package com.delukz.voicechanger

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Pure-Kotlin DSP: pitch detection, WSOLA time-stretch, pitch shift, autotune, effects. */
object Dsp {

    // ---------- pitch detection (normalized autocorrelation, YIN-lite) ----------

    /** Returns F0 in Hz, or -1 if no confident pitch (silence/noise). */
    fun detectPitch(frame: FloatArray, sampleRate: Int, minHz: Double = 60.0, maxHz: Double = 1000.0): Double {
        val n = frame.size
        if (n < 512) return -1.0
        var energy = 0.0
        for (s in frame) energy += s * s
        val rms = sqrt(energy / n)
        if (rms < 0.01) return -1.0

        val minLag = max(2, (sampleRate / maxHz).toInt())
        val maxLag = min(n / 2, (sampleRate / minHz).toInt())
        if (maxLag <= minLag) return -1.0

        // Normalized autocorrelation
        val corr = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            var sum = 0.0; var e1 = 0.0; var e2 = 0.0
            val limit = n - lag
            for (i in 0 until limit) {
                val a = frame[i].toDouble(); val b = frame[i + lag].toDouble()
                sum += a * b; e1 += a * a; e2 += b * b
            }
            val denom = sqrt(e1 * e2)
            corr[lag] = if (denom > 0) sum / denom else 0.0
        }
        // First strong peak after initial falloff (avoids octave-down errors)
        var bestLag = -1; var bestVal = 0.0
        var lag = minLag
        while (lag < maxLag && corr[lag] > corr[lag + 1]) lag++ // skip descending slope
        while (lag <= maxLag) {
            if (corr[lag] > bestVal) { bestVal = corr[lag]; bestLag = lag }
            if (corr[lag] > 0.9) break // good enough, take earliest strong peak
            lag++
        }
        if (bestLag < 0 || bestVal < 0.55) return -1.0
        // Parabolic interpolation for sub-sample accuracy
        var refined = bestLag.toDouble()
        if (bestLag > minLag && bestLag < maxLag) {
            val a = corr[bestLag - 1]; val b = corr[bestLag]; val c = corr[bestLag + 1]
            val denom = a - 2 * b + c
            if (denom != 0.0) refined = bestLag + 0.5 * (a - c) / denom
        }
        return sampleRate / refined
    }

    // ---------- basic operations ----------

    /** Resample by [ratio]: ratio>1 = shorter + higher pitch. Linear interpolation. */
    fun resample(input: FloatArray, ratio: Double): FloatArray {
        if (input.isEmpty() || ratio <= 0.0) return input.copyOf()
        if (abs(ratio - 1.0) < 1e-6) return input.copyOf()
        val outLen = max(1, (input.size / ratio).roundToInt())
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val a = input[min(idx, input.size - 1)]
            val b = input[min(idx + 1, input.size - 1)]
            out[i] = a + (b - a) * frac
        }
        return out
    }

    /**
     * WSOLA time-stretch. [factor] > 1 = longer (slower), < 1 = shorter (faster). Pitch preserved.
     */
    fun timeStretch(input: FloatArray, factor: Double): FloatArray {
        if (input.isEmpty() || factor <= 0.0) return input.copyOf()
        if (abs(factor - 1.0) < 1e-6) return input.copyOf()
        val window = 1024
        val synthHop = 256
        if (input.size < window * 2) return resample(input, 1.0 / factor) // too short for WSOLA
        val analysisHop = synthHop / factor
        val tolerance = 256
        val outLen = (input.size * factor).roundToInt() + window
        val out = FloatArray(outLen)
        val norm = FloatArray(outLen)
        val hann = FloatArray(window) { i -> (0.5 - 0.5 * cos(2 * PI * i / (window - 1))).toFloat() }

        var synthPos = 0
        var analysisPos = 0.0
        var prevAnalysisEnd = -1 // expected continuation point for WSOLA search
        while (synthPos + window < outLen) {
            var start = analysisPos.roundToInt()
            if (prevAnalysisEnd >= 0 && synthPos > 0) {
                // Search near expected position for best waveform similarity
                val overlap = window - synthHop
                var bestOffset = 0; var bestScore = Double.NEGATIVE_INFINITY
                val searchStart = max(0, start - tolerance)
                val searchEnd = min(input.size - window, start + tolerance)
                var cand = searchStart
                while (cand <= searchEnd) {
                    var score = 0.0
                    var i = 0
                    while (i < overlap) {
                        val refIdx = prevAnalysisEnd - overlap + i
                        if (refIdx in input.indices && cand + i < input.size) {
                            score += input[refIdx].toDouble() * input[cand + i]
                        }
                        i += 4 // subsample for speed
                    }
                    if (score > bestScore) { bestScore = score; bestOffset = cand }
                    cand += 4
                }
                start = bestOffset
            }
            if (start + window > input.size) break
            for (i in 0 until window) {
                val w = hann[i]
                out[synthPos + i] += input[start + i] * w
                norm[synthPos + i] += w
            }
            prevAnalysisEnd = start + window
            synthPos += synthHop
            analysisPos += analysisHop
            if (analysisPos.roundToInt() + window > input.size + tolerance) break
        }
        val resultLen = min(outLen, (input.size * factor).roundToInt())
        val result = FloatArray(max(1, resultLen))
        for (i in result.indices) {
            result[i] = if (norm[i] > 1e-4f) out[i] / norm[i] else 0f
        }
        return result
    }

    /** Pitch shift by [semitones], duration preserved. */
    fun pitchShift(input: FloatArray, semitones: Double): FloatArray {
        if (input.isEmpty() || abs(semitones) < 0.01) return input.copyOf()
        val ratio = Music.semitoneRatio(semitones)
        val resampled = resample(input, ratio)       // pitch changed, length changed
        return timeStretch(resampled, ratio)          // restore length
    }

    /** Speed change with pitch preserved. speed 2.0 = twice as fast, half as long. */
    fun speedChange(input: FloatArray, speed: Double): FloatArray {
        if (input.isEmpty() || speed <= 0.0) return input.copyOf()
        return timeStretch(input, 1.0 / speed)
    }

    // ---------- autotune ----------

    /**
     * Frame-based autotune: detect F0 per frame, snap to key/scale, pitch-shift the frame
     * by the correction. Frames with no detected pitch pass through unshifted.
     * [onNote] (optional) receives detected MIDI note per frame, -1 for none.
     */
    fun autotune(
        input: FloatArray, sampleRate: Int, keyRoot: Int, scale: Scale,
        strength: Double = 1.0, onNote: ((Int) -> Unit)? = null
    ): FloatArray {
        if (input.isEmpty()) return input.copyOf()
        val frameSize = 4096
        val hop = 2048
        if (input.size < frameSize) {
            val f0 = detectPitch(input, sampleRate)
            if (f0 <= 0) { onNote?.invoke(-1); return input.copyOf() }
            val corr = Music.correctionSemitones(f0, keyRoot, scale, strength)
            onNote?.invoke(Music.freqToMidi(f0).roundToInt())
            return pitchShift(input, corr)
        }
        val out = FloatArray(input.size + frameSize)
        val norm = FloatArray(input.size + frameSize)
        val hann = FloatArray(frameSize) { i -> (0.5 - 0.5 * cos(2 * PI * i / (frameSize - 1))).toFloat() }
        var pos = 0
        var lastCorr = 0.0
        while (pos < input.size) {
            val end = min(pos + frameSize, input.size)
            val frame = FloatArray(frameSize)
            System.arraycopy(input, pos, frame, 0, end - pos)
            val f0 = detectPitch(frame, sampleRate)
            val corr: Double
            if (f0 > 0) {
                corr = Music.correctionSemitones(f0, keyRoot, scale, strength)
                lastCorr = corr
                onNote?.invoke(Music.snapMidi(Music.freqToMidi(f0), keyRoot, scale))
            } else {
                corr = lastCorr * 0.5 // decay correction through unvoiced parts
                onNote?.invoke(-1)
            }
            val shifted = if (abs(corr) < 0.03) frame else pitchShift(frame, corr)
            val copyLen = min(frameSize, shifted.size)
            for (i in 0 until copyLen) {
                val w = hann[i]
                out[pos + i] += shifted[i] * w
                norm[pos + i] += w
            }
            pos += hop
        }
        val result = FloatArray(input.size)
        for (i in result.indices) result[i] = if (norm[i] > 1e-4f) out[i] / norm[i] else input[i]
        return result
    }

    // ---------- character effects ----------

    fun ringModulate(input: FloatArray, sampleRate: Int, carrierHz: Double = 60.0): FloatArray {
        val out = FloatArray(input.size)
        for (i in input.indices) {
            out[i] = (input[i] * sin(2 * PI * carrierHz * i / sampleRate)).toFloat()
        }
        return out
    }

    fun distort(input: FloatArray, drive: Double = 2.5): FloatArray {
        val out = FloatArray(input.size)
        for (i in input.indices) out[i] = tanh(input[i] * drive).toFloat() * 0.8f
        return out
    }

    /** Simple feedback-delay thickener (cheap reverb-ish body for Demon). */
    fun thicken(input: FloatArray, sampleRate: Int): FloatArray {
        val delay = (sampleRate * 0.07).toInt().coerceAtLeast(1)
        val out = FloatArray(input.size)
        for (i in input.indices) {
            var v = input[i].toDouble()
            if (i - delay >= 0) v += 0.35 * out[i - delay]
            if (i - delay / 2 >= 0) v += 0.2 * input[i - delay / 2]
            out[i] = v.toFloat()
        }
        return normalize(out)
    }

    fun normalize(input: FloatArray, peak: Float = 0.95f): FloatArray {
        var maxAbs = 0f
        for (s in input) if (abs(s) > maxAbs) maxAbs = abs(s)
        if (maxAbs < 1e-6f) return input.copyOf()
        val gain = peak / maxAbs
        if (gain >= 1f && maxAbs <= peak) return input.copyOf()
        val out = FloatArray(input.size)
        for (i in input.indices) out[i] = (input[i] * gain).coerceIn(-1f, 1f)
        return out
    }
}
