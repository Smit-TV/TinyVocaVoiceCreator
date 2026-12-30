package org.tinyvoca.voicecreator

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 16-bit mono sound files. */
object Wav {
    const val RATE = 48000
    const val HEADER = 44

    fun header(bytes: Int): ByteArray = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
        .putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        .put("data".toByteArray()).putInt(bytes).array()

    /** Writes the sizes into a file whose first [HEADER] bytes were left free. */
    fun finish(file: File) = RandomAccessFile(file, "rw").use { it.write(header((it.length() - HEADER).toInt())) }

    fun samples(file: File): ShortArray {
        val bytes = file.readBytes()
        val samples = ShortArray((bytes.size - HEADER).coerceAtLeast(0) / 2)
        ByteBuffer.wrap(bytes, minOf(HEADER, bytes.size), samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        return samples
    }

    /** A whole file. */
    fun bytes(samples: ShortArray): ByteArray = ByteBuffer.allocate(HEADER + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        .put(header(samples.size * 2)).also { it.asShortBuffer().put(samples) }.array()

    fun seconds(file: File): Float = (file.length() - HEADER).coerceAtLeast(0) / (RATE * 2f)
}
