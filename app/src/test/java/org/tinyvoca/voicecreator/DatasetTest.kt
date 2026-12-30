package org.tinyvoca.voicecreator

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DatasetTest {
    @Test
    fun theZipHasEverySoundWithItsSentence() {
        val sound = File.createTempFile("0000", ".wav").apply { writeBytes(Wav.header(4) + byteArrayOf(1, 2, 3, 4)); deleteOnExit() }
        val out = ByteArrayOutputStream()
        Dataset.write(out, listOf(Dataset.Item(sound, "Привет, мир.")), mapOf("language" to "ru-RU"))
        val found = HashMap<String, ByteArray>()
        ZipInputStream(out.toByteArray().inputStream()).use { zip -> while (true) { val e = zip.nextEntry ?: break; found[e.name] = zip.readBytes() } }
        assertEquals(setOf("info.txt", "metadata.csv", "wavs/${sound.name}"), found.keys)
        assertEquals("${sound.nameWithoutExtension}|Привет, мир.\n", found["metadata.csv"]!!.toString(Charsets.UTF_8))
        assertArrayEquals(sound.readBytes(), found["wavs/${sound.name}"])
        assertEquals(1f, Wav.seconds(File(sound.path).apply { writeBytes(Wav.header(96000) + ByteArray(96000)) }))
    }
}
