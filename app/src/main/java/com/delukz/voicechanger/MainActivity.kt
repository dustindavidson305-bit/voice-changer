package com.delukz.voicechanger

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val sampleRate = 44100
    private val settings = VoiceSettings()
    private var preset = Preset.CHIPMUNK

    private var recorded: FloatArray? = null
    private var processed: FloatArray? = null
    @Volatile private var recording = false
    @Volatile private var liveRunning = false
    @Volatile private var playing = false
    private var recordThread: Thread? = null
    private var liveThread: Thread? = null

    private lateinit var statusText: TextView
    private lateinit var noteText: TextView
    private lateinit var recordBtn: Button
    private lateinit var playBtn: Button
    private lateinit var liveBtn: Button
    private lateinit var pitchLabel: TextView
    private lateinit var speedLabel: TextView

    private val accent = Color.parseColor("#00E5A0")
    private val panel = Color.parseColor("#1E1E1E")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.parseColor("#121212"))
        }
        // Safe-area: keep controls clear of status/nav bars
        root.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(48, 48 + insets.systemWindowInsetTop, 48, 48 + insets.systemWindowInsetBottom)
            insets
        }

        root.addView(title("🎙 Voice Changer"))
        root.addView(subtitle("Chipmunk, demon, robot, autotune — record, transform, play, save."))

        statusText = label("Pick a voice, then hit Record.")
        root.addView(statusText)
        noteText = label("").apply { setTextColor(accent); textSize = 22f }
        root.addView(noteText)

        root.addView(section("VOICE PRESET"))
        root.addView(dropdown(Preset.values().map { it.label }, preset.ordinal) { idx ->
            preset = Preset.values()[idx]
            processed = null
            status("Preset: ${preset.label}. Record or press Play to hear it.")
        })

        root.addView(section("AUTOTUNE KEY"))
        root.addView(dropdown(Music.KEY_NAMES.map { "Key of $it" }, settings.keyRoot) { idx ->
            settings.keyRoot = idx; processed = null
        })
        root.addView(section("AUTOTUNE SCALE"))
        root.addView(dropdown(Scale.values().map { it.label }, settings.scale.ordinal) { idx ->
            settings.scale = Scale.values()[idx]; processed = null
        })

        root.addView(section("MANUAL CONTROLS (Custom preset)"))
        pitchLabel = label("Pitch: 0 semitones")
        root.addView(pitchLabel)
        root.addView(slider(48, 24) { v ->
            settings.pitchSemitones = (v - 24) / 2.0
            pitchLabel.text = "Pitch: ${settings.pitchSemitones} semitones"
            processed = null
        })
        speedLabel = label("Speed: 1.00x (pitch stays put)")
        root.addView(speedLabel)
        root.addView(slider(150, 50) { v ->
            settings.speed = (v + 50) / 100.0
            speedLabel.text = "Speed: ${"%.2f".format(settings.speed)}x (pitch stays put)"
            processed = null
        })

        recordBtn = bigButton("●  RECORD") { toggleRecord() }
        root.addView(recordBtn)
        playBtn = bigButton("▶  PLAY TRANSFORMED") { playProcessed() }
        root.addView(playBtn)
        liveBtn = bigButton("🎧  LIVE MODE (headphones!)") { toggleLive() }
        root.addView(liveBtn)
        root.addView(bigButton("💾  SAVE WAV TO DOWNLOADS") { saveWav() })
        root.addView(bigButton("↗  SHARE WAV") { shareWav() })

        root.addView(subtitle(
            "Live mode: use headphones or the speaker will feed back into the mic and squeal. " +
            "Autotune snaps your voice to the chosen key — sing near the notes for the classic effect."
        ))

        setContentView(ScrollView(this).apply { addView(root) })
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    // ---------------- UI helpers ----------------

    private fun title(t: String) = TextView(this).apply {
        text = t; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(0, 8, 0, 8)
    }
    private fun subtitle(t: String) = TextView(this).apply {
        text = t; textSize = 15f; setTextColor(Color.parseColor("#AAAAAA")); gravity = Gravity.CENTER
        setPadding(0, 8, 0, 16)
    }
    private fun section(t: String) = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(accent); setPadding(0, 28, 0, 8)
    }
    private fun label(t: String) = TextView(this).apply {
        text = t; textSize = 17f; setTextColor(Color.WHITE); setPadding(0, 8, 0, 8)
    }
    private fun dropdown(items: List<String>, initial: Int, onPick: (Int) -> Unit): Spinner {
        val spinner = Spinner(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
        spinner.setSelection(initial)
        spinner.setBackgroundColor(panel)
        spinner.minimumHeight = 140
        spinner.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 6, 0, 6) }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onPick(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        return spinner
    }
    private fun slider(max: Int, initial: Int, onChange: (Int) -> Unit): SeekBar {
        return SeekBar(this).apply {
            this.max = max; progress = initial; minimumHeight = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) = onChange(p)
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
    }
    private fun bigButton(t: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = t; textSize = 20f; setTextColor(Color.BLACK)
            setBackgroundColor(accent); minimumHeight = 160
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 12, 0, 12) }
            setOnClickListener { onClick() }
        }
    }
    private fun status(t: String) { runOnUiThread { statusText.text = t } }
    private fun toast(t: String) { runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_LONG).show() } }

    // ---------------- audio ----------------

    private fun hasMicPermission(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        toast("Microphone permission needed — allow it, then try again.")
        return false
    }

    private fun newRecorder(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        @Suppress("MissingPermission")
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, sampleRate)
        )
        return if (rec.state == AudioRecord.STATE_INITIALIZED) rec else { rec.release(); null }
    }

    private fun toggleRecord() {
        if (recording) { recording = false; return }
        if (!hasMicPermission()) return
        stopLive()
        recording = true
        recordBtn.text = "■  STOP RECORDING"
        status("Recording… speak or sing, then tap Stop.")
        recordThread = Thread {
            val rec = newRecorder()
            if (rec == null) {
                recording = false
                runOnUiThread { recordBtn.text = "●  RECORD" }
                status("Could not open the microphone.")
                return@Thread
            }
            val chunks = ArrayList<FloatArray>()
            val buf = ShortArray(4096)
            try {
                rec.startRecording()
                while (recording) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) chunks.add(FloatArray(n) { buf[it] / 32768f })
                }
            } catch (e: Exception) {
                status("Recording error: ${e.message}")
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
            }
            val total = chunks.sumOf { it.size }
            val all = FloatArray(total)
            var offset = 0
            for (c in chunks) { System.arraycopy(c, 0, all, offset, c.size); offset += c.size }
            recorded = all
            processed = null
            runOnUiThread { recordBtn.text = "●  RECORD" }
            val secs = total.toDouble() / sampleRate
            status("Recorded ${"%.1f".format(secs)}s. Press Play to hear the ${preset.label} voice.")
        }.apply { start() }
    }

    private fun ensureProcessed(): FloatArray? {
        processed?.let { return it }
        val src = recorded
        if (src == null || src.isEmpty()) { toast("Record something first."); return null }
        status("Transforming…")
        val s = Effects.settingsFor(preset, settings)
        val out = Effects.process(src, sampleRate, s) { midi ->
            if (midi >= 0) runOnUiThread { noteText.text = "♪ ${Music.noteName(midi)}" }
        }
        processed = out
        return out
    }

    private fun playProcessed() {
        if (playing) return
        Thread {
            val audio = ensureProcessed() ?: return@Thread
            playing = true
            runOnUiThread { playBtn.text = "▶  PLAYING…" }
            playFloats(audio)
            playing = false
            runOnUiThread { playBtn.text = "▶  PLAY TRANSFORMED" }
            status("Done. Change the preset/key and press Play again, or save it.")
        }.start()
    }

    private fun playFloats(audio: FloatArray) {
        val pcm = ShortArray(audio.size) { (audio[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, pcm.size * 2))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((audio.size.toLong() * 1000 / sampleRate) + 200)
        } catch (_: Exception) {
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
        }
    }

    private fun toggleLive() {
        if (liveRunning) { stopLive(); return }
        if (!hasMicPermission()) return
        if (recording) recording = false
        liveRunning = true
        liveBtn.text = "■  STOP LIVE MODE"
        status("LIVE: ${preset.label}. Headphones on — speaker feedback will squeal otherwise.")
        liveThread = Thread {
            val rec = newRecorder()
            if (rec == null) { stopLive(); status("Could not open the microphone."); return@Thread }
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            val buf = ShortArray(4096)
            try {
                rec.startRecording(); track.play()
                while (liveRunning) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val chunk = FloatArray(n) { buf[it] / 32768f }
                    val s = Effects.settingsFor(preset, settings)
                    // Live speed change would drift buffer timing; skip it live.
                    s.speed = 1.0
                    val out = Effects.process(chunk, sampleRate, s) { midi ->
                        if (midi >= 0) runOnUiThread { noteText.text = "♪ ${Music.noteName(midi)}" }
                    }
                    val pcm = ShortArray(out.size) {
                        (out[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    }
                    track.write(pcm, 0, pcm.size)
                }
            } catch (e: Exception) {
                status("Live mode error: ${e.message}")
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
                try { track.stop() } catch (_: Exception) {}
                track.release()
            }
        }.apply { start() }
    }

    private fun stopLive() {
        if (!liveRunning) return
        liveRunning = false
        runOnUiThread { liveBtn.text = "🎧  LIVE MODE (headphones!)" }
        status("Live mode stopped.")
    }

    // ---------------- save / share ----------------

    private fun saveWav() {
        Thread {
            val audio = ensureProcessed() ?: return@Thread
            val name = "voicechanger-${System.currentTimeMillis()}.wav"
            val bytes = Wav.encode(audio, sampleRate)
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore insert failed")
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                status("Saved to Downloads: $name")
                toast("Saved: $name")
            } catch (e: Exception) {
                status("Save failed: ${e.message}")
            }
        }.start()
    }

    private fun shareWav() {
        Thread {
            val audio = ensureProcessed() ?: return@Thread
            try {
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val file = File(dir, "voicechanger.wav")
                FileOutputStream(file).use { it.write(Wav.encode(audio, sampleRate)) }
                val uri: Uri = androidx.core.content.FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/wav"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread { startActivity(Intent.createChooser(intent, "Share voice clip")) }
            } catch (e: Exception) {
                status("Share failed: ${e.message}")
            }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        if (liveRunning) stopLive()
        if (recording) recording = false
    }
}
