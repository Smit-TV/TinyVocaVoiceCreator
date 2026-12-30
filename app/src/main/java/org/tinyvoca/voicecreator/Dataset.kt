package org.tinyvoca.voicecreator

import java.io.File
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The ZIP file a voice is trained from: wavs/00001.wav and so on, metadata.csv with "00001|its sentence" on each line, and info.txt. */
object Dataset {
    /** [processed]: a changed copy goes into the ZIP file instead of the recording itself. */
    class Item(val file: File, val text: String, val processed: Boolean = false)

    fun write(out: OutputStream, items: List<Item>, info: Map<String, String>, progress: (Int) -> Unit = {}) {
        ZipOutputStream(out.buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            fun text(name: String, content: String) { zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray()); zip.closeEntry() }
            text("info.txt", info.entries.joinToString("") { "${it.key}=${it.value}\n" })
            text("metadata.csv", items.joinToString("") { "${it.file.nameWithoutExtension}|${it.text}\n" })
            items.forEachIndexed { i, item ->
                zip.putNextEntry(ZipEntry("wavs/${item.file.name}"))
                zip.write(if (item.processed) Processor.process(item.file) else item.file.readBytes())
                zip.closeEntry()
                progress(i + 1)
            }
        }
    }
}
