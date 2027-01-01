// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import app.reelseam.engine.AudioTrack
import app.reelseam.engine.EngineException
import app.reelseam.engine.VideoInfo
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * What happened in the app, for the user to read and, if they want, to share. Never holds names, paths or
 * addresses of files. Messages for the user have names between “ and ”, which [error] leaves out; of any
 * other error only the kind is written down.
 */
class DiagnosticLog(private val context: Context) {
    private val file = File(context.filesDir, "events.txt")

    init {
        // That of older versions can hold names of pictures.
        File(context.filesDir, "log.txt").delete()
    }

    @Synchronized
    fun add(event: String) {
        try {
            val lines = if (file.exists()) file.readLines() else emptyList()
            val time = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)
            file.writeText((lines + "$time $event").takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
        } catch (_: IOException) {
            // A full phone must not stop anything else.
        }
    }

    fun error(what: String, e: Throwable) =
        add("$what: " + if (e is EngineException) e.message.orEmpty().withoutNames() else e.javaClass.simpleName)

    /** From the first “ to the last ”, as a name can hold these and line breaks too. */
    private fun String.withoutNames(): String {
        val (from, to) = indexOf('“') to lastIndexOf('”')
        return if (from < 0) this else substring(0, from) + "“…”" + if (to > from) substring(to + 1) else ""
    }

    /** Notes a crash, then lets Android handle it as usual. */
    fun watchForCrashes() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            val causes = generateSequence(e) { it.cause }.take(4)
            add("Crash: " + causes.joinToString(", caused by ") { c ->
                c.javaClass.name + c.stackTrace.take(12).joinToString("") { "\n    at $it" }
            })
            before?.uncaughtException(thread, e)
        }
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    /** The whole log with a description of the app and the phone. Asks for the list of codecs, so not for the main thread. */
    @Synchronized
    fun text(): String {
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .flatMap { c -> c.supportedTypes.filter { it.startsWith("video/") }.map { "${it.removePrefix("video/")} ${if (c.isEncoder) "encoder" else "decoder"} ${c.name}" } }
            .sorted()
        return buildString {
            appendLine("${context.getString(R.string.app_name)} ${app.versionName}")
            appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            appendLine("Video codecs:")
            codecs.forEach { appendLine("  $it") }
            appendLine("Events:")
            append(if (file.exists()) file.readText() else "none\n")
        }
    }

    private companion object {
        const val MAX_LINES = 400
    }
}

/** The technical side of a video, for the log. */
val VideoInfo.summary: String
    get() = "${container.substringBefore(',')}, $codec $width×$height, $bitDepth-bit $transfer, rotation $rotation, sound " +
        audio.joinToString { it.summary }.ifEmpty { "none" }

val AudioTrack.summary: String get() = "$codec $sampleRate Hz $channels ch"
