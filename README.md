# Voice Changer + Autotune

Android app (minSdk 29, targetSdk 35 / Android 15) that transforms your voice:

- **Presets:** Chipmunk (+12 semitones), Demon (-12 + distortion + thickening), Robot
  (monotone autotune to one note + ring modulation), Deep, High, Slow-Mo, Fast
- **Autotune:** pick any of the 12 keys and major / minor / chromatic / one-note scale;
  your pitch is detected per frame (autocorrelation) and snapped to the nearest note in key.
  Detected note is shown on screen.
- **Manual:** pitch slider -12..+12 semitones, speed slider 0.5x..2x with pitch preserved
  (WSOLA time-stretch). All DSP is pure Kotlin, no native libraries.
- **Record → transform → play**, save as WAV to Downloads, share WAV.
- **Live mode:** mic → process → speaker in near-real-time. Use headphones, or the speaker
  feeds back into the mic.

Build: `./gradlew assembleRelease` (CI builds + runs unit tests on every push; tags publish
a GitHub release with `voicechanger.apk`).
