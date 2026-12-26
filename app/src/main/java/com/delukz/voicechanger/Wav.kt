package com.delukz.voicechanger

import java.io.ByteArrayOutputStream

object Wav {
    /** Encode mono float samples (-1..1) as 16-bit PCM WAV bytes. */
    fun encode(samples: FloatArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        fun writeString(s: String) { out.write(s.toByteArray(Charsets.US_ASCII)) }
        fun writeIntLE(v: Int) { for (i in 0..3) out.write((v shr (8 * i)) and 0xFF) }
        fun writeShortLE(v: Int) { for (i in 0..1) out.write((v shr (8 * i)) and 0xFF) }
        writeString("RIFF"); writeIntLE(36 + dataSize); writeString("WAVE")
        writeString("fmt "); writeIntLE(16); writeShortLE(1); writeShortLE(1)
        writeIntLE(sampleRate); writeIntLE(sampleRate * 2); writeShortLE(2); writeShortLE(16)
        writeString("data"); writeIntLE(dataSize)
        for (s in samples) {
            val v = (s.coerceIn(-1f, 1f) * 32767f).toInt()
            writeShortLE(v and 0xFFFF)
        }
        return out.toByteArray()
    }
}
