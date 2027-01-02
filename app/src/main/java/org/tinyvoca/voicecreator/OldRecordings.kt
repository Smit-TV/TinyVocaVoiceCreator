package org.tinyvoca.voicecreator

import android.app.Application
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The user's own sound and video files that a voice is cloned from. The app keeps a copy, of a video only the sound. */
class OldRecordings(app: Application) : AndroidViewModel(app) {
    /** [name]: how the user knows the file. [seconds] is 0 when the phone cannot tell. */
    data class Item(val file: File, val name: String, val seconds: Int)

    /** Files that could not be added, and why. */
    data class Refused(val names: List<String>, @StringRes val why: Int)

    /** Goes up when files were added or taken away. */
    var changes by mutableIntStateOf(0); private set
    var adding by mutableStateOf(false); private set
    var refused by mutableStateOf<List<Refused>>(emptyList()); private set

    // Next to the voice's other recordings, so it is deleted together with them
    private fun folder(voice: Voice) = File(getApplication<Application>().filesDir, "recordings/${voice.id}/$FOLDER")
    private fun index(voice: Voice) = File(folder(voice), "index.json")

    fun list(voice: Voice): List<Item> = runCatching {
        val array = JSONArray(index(voice).readText())
        List(array.length()) { array.getJSONObject(it) }.map { Item(File(folder(voice), it.getString("file")), it.getString("name"), it.getInt("seconds")) }.filter { it.file.exists() }
    }.getOrDefault(emptyList())

    fun add(voice: Voice, files: List<Uri>) {
        if (adding || files.isEmpty()) return
        adding = true
        refused = emptyList()
        viewModelScope.launch {
            val bad = LinkedHashMap<Int, MutableList<String>>()
            try {
                withContext(Dispatchers.IO) {
                    folder(voice).mkdirs()
                    for (uri in files) {
                        val name = name(uri)
                        val now = list(voice)
                        val number = (now.maxOfOrNull { it.file.nameWithoutExtension.toInt() } ?: 0) + 1
                        val target = File(folder(voice), "%03d.".format(java.util.Locale.ROOT, number) + ending(name))
                        val left = MOST_BYTES - now.sumOf { it.file.length() }
                        val why = if (now.size >= MOST_FILES) R.string.old_too_many else try {
                            take(uri, target, left)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Logs.add("old recording not added", e)
                            R.string.old_unreadable
                        }
                        if (why == null) store(voice, now + Item(target, name, seconds(target)))
                        else { target.delete(); bad.getOrPut(why) { ArrayList() } += name }
                    }
                }
            } finally {
                refused = bad.map { Refused(it.value, it.key) }
                adding = false
                changes++
            }
            Logs.add("old recordings: ${list(voice).size}")
        }
    }

    fun remove(voice: Voice, item: Item) {
        store(voice, list(voice) - item)
        item.file.delete()
        refused = emptyList()
        changes++
    }

    private fun store(voice: Voice, items: List<Item>) = index(voice).writeText(
        JSONArray(items.map { JSONObject().put("file", it.file.name).put("name", it.name).put("seconds", it.seconds) }).toString(),
    )

    /** Puts the sound of [uri] into [target]; what is wrong, or null. */
    private fun take(uri: Uri, target: File, left: Long): Int? {
        val app = getApplication<Application>()
        val kinds = tracks(uri)
        val video = kinds?.any { it.startsWith("video/") } ?: (app.contentResolver.getType(uri)?.startsWith("video/") == true)
        if (video) {
            if (kinds == null) return R.string.old_unreadable
            if (kinds.none { it.startsWith("audio/") }) return R.string.old_no_sound
            sound(uri, target, left)
            return null
        }
        if (kinds?.isEmpty() == true) return R.string.old_no_sound
        val usable = target.parentFile?.usableSpace ?: Long.MAX_VALUE
        val cap = minOf(left, (usable - (16L shl 20)).coerceAtLeast(0L))
        if (cap <= 0L) return R.string.old_too_large
        app.contentResolver.openInputStream(uri)!!.use { from ->
            target.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                var size = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    size += n
                    if (size > cap) return R.string.old_too_large
                    out.write(buffer, 0, n)
                }
                if (size == 0L) return R.string.old_unreadable
            }
        }
        return null
    }

    /** The track MIME types in a file; null when the phone cannot inspect it. Video files still require on-device extraction so the picture never leaves the phone. */
    private fun tracks(uri: Uri): List<String>? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(getApplication<Application>(), uri, null)
            List(extractor.trackCount) { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
        } catch (_: IOException) {
            null
        } finally {
            extractor.release()
        }
    }

    /** Only the sound of a video, as it is: the picture never leaves the phone, and the file gets small. */
    private fun sound(uri: Uri, target: File, left: Long) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(getApplication<Application>(), uri, null)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            extractor.selectTrack(track)
            val usable = target.parentFile?.usableSpace ?: Long.MAX_VALUE
            val cap = minOf(left, (usable - (16L shl 20)).coerceAtLeast(0L))
            if (cap <= 0L) throw IOException("not enough space")
            val web = mime in listOf("audio/opus", "audio/vorbis")
            muxer = MediaMuxer(target.path, if (web) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val to = try {
                muxer.addTrack(format)
            } catch (e: Exception) {
                throw IOException("unsupported audio codec: $mime", e)
            }
            muxer.start()
            val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(1 shl 16, 1 shl 23) else 1 shl 20
            val buffer = ByteBuffer.allocate(size)
            val info = MediaCodec.BufferInfo()
            var written = 0L
            while (true) {
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) break
                info.set(0, n, extractor.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(to, buffer, info)
                written += n
                if (written > cap) throw IOException("too large")
                extractor.advance()
            }
            if (written == 0L) throw IOException("no sound in the track")
            muxer.stop()
        } finally {
            muxer?.release()
            extractor.release()
        }
    }

    private fun name(uri: Uri): String = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
    }.getOrNull()?.trim()?.take(100)?.ifEmpty { null } ?: getApplication<Application>().getString(R.string.old_no_name)

    /** The name goes to Kaggle, so nothing of the user's own name for the file is in it. */
    private fun ending(name: String) = name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "bin"

    private fun seconds(file: File): Int = runCatching {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.path)
            ((reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() + 500) / 1000).toInt()
        } finally {
            reader.release()
        }
    }.getOrDefault(0)

    companion object {
        const val FOLDER = "old"
        const val MOST_FILES = 50
        const val MOST_BYTES = 500L shl 20

        /** For Kaggle, which unpacks it. */
        fun write(zip: File, items: List<Item>) = ZipOutputStream(zip.outputStream().buffered()).use { out ->
            out.setLevel(Deflater.NO_COMPRESSION)
            for (item in items) { out.putNextEntry(ZipEntry("$FOLDER/${item.file.name}")); item.file.inputStream().use { it.copyTo(out) }; out.closeEntry() }
        }
    }
}
