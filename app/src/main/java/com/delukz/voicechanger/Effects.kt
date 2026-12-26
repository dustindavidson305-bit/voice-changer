package com.delukz.voicechanger

data class VoiceSettings(
    var pitchSemitones: Double = 0.0,
    var speed: Double = 1.0,
    var autotuneOn: Boolean = false,
    var keyRoot: Int = 0,               // 0 = C
    var scale: Scale = Scale.MAJOR,
    var autotuneStrength: Double = 1.0,
    var ringMod: Boolean = false,
    var distortion: Boolean = false,
    var thicken: Boolean = false
)

enum class Preset(val label: String) {
    NORMAL("Normal (no effect)"),
    CHIPMUNK("Chipmunk"),
    DEMON("Demon"),
    ROBOT("Robot"),
    DEEP("Deep voice"),
    HIGH("High voice"),
    SLOW_MO("Slow-Mo"),
    FAST("Fast / squeaky-fast"),
    AUTOTUNE("Autotune (pick key below)"),
    CUSTOM("Custom (sliders)")
}

object Effects {
    fun settingsFor(preset: Preset, base: VoiceSettings): VoiceSettings {
        val s = base.copy(
            pitchSemitones = 0.0, speed = 1.0, autotuneOn = false,
            ringMod = false, distortion = false, thicken = false
        )
        when (preset) {
            Preset.NORMAL -> {}
            Preset.CHIPMUNK -> s.pitchSemitones = 12.0
            Preset.DEMON -> { s.pitchSemitones = -12.0; s.distortion = true; s.thicken = true }
            Preset.ROBOT -> { s.autotuneOn = true; s.scale = Scale.SINGLE; s.ringMod = true }
            Preset.DEEP -> s.pitchSemitones = -6.0
            Preset.HIGH -> s.pitchSemitones = 6.0
            Preset.SLOW_MO -> { s.speed = 0.6; s.pitchSemitones = -4.0 }
            Preset.FAST -> { s.speed = 1.6; s.pitchSemitones = 4.0 }
            Preset.AUTOTUNE -> s.autotuneOn = true
            Preset.CUSTOM -> {
                s.pitchSemitones = base.pitchSemitones
                s.speed = base.speed
                s.autotuneOn = base.autotuneOn
            }
        }
        return s
    }

    fun process(input: FloatArray, sampleRate: Int, s: VoiceSettings, onNote: ((Int) -> Unit)? = null): FloatArray {
        if (input.isEmpty()) return input.copyOf()
        var audio = input
        if (s.autotuneOn) audio = Dsp.autotune(audio, sampleRate, s.keyRoot, s.scale, s.autotuneStrength, onNote)
        if (kotlin.math.abs(s.pitchSemitones) >= 0.01) audio = Dsp.pitchShift(audio, s.pitchSemitones)
        if (kotlin.math.abs(s.speed - 1.0) >= 0.01) audio = Dsp.speedChange(audio, s.speed)
        if (s.ringMod) audio = Dsp.ringModulate(audio, sampleRate)
        if (s.distortion) audio = Dsp.distort(audio)
        if (s.thicken) audio = Dsp.thicken(audio, sampleRate)
        return Dsp.normalize(audio)
    }
}
