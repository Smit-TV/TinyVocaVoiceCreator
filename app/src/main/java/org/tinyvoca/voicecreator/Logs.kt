package org.tinyvoca.voicecreator

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** What the app did and what went wrong, on this phone only until the user saves or shares it. Never write names, descriptions, sentences or the token here. */
object Logs {
    private const val LARGEST = 200_000L
    private val secrets = Regex("KGAT_\\w+|Bearer \\S+")
    private var file: File? = null

    @Synchronized fun start(context: Context) {
        file = File(context.filesDir, "log.txt")
        add("started, version ${BuildConfig.VERSION_NAME}")
    }

    @Synchronized fun add(event: String, error: Throwable? = null) {
        val file = file ?: return
        val line = "${LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)} $event" + (error?.let { "\n" + it.stackTraceToString() } ?: "")
        runCatching {
            if (file.length() > LARGEST) file.writeText(file.readText().takeLast(LARGEST.toInt() / 2).substringAfter('\n'))
            file.appendText(line.replace(secrets, "(removed)") + "\n")
        }
    }

    @Synchronized fun clear() {
        runCatching { file?.writeText("") }
        add("logs cleared, version ${BuildConfig.VERSION_NAME}")
    }

    @Synchronized fun text(): String =
        "Tiny Voca Voice Creator ${BuildConfig.VERSION_NAME}\n${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n\n" + (file?.takeIf { it.exists() }?.readText() ?: "")
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Logs.start(this)
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            Logs.add("crashed", error)
            before?.uncaughtException(thread, error)
        }
    }
}
