package com.pocketdigicam.diag

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-app log. Every entry also goes to logcat, but this copy is kept in memory and shown on the
 * debug screen, so problems can be copied out without a computer. Uncaught crashes are written
 * to a file so they survive the app restarting.
 */
object DiagLog {
    private const val MAX_LINES = 400
    private const val CRASH_FILE = "last_crash.txt"

    private val lines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _text = MutableStateFlow("")

    /** The whole log, newest last. Updates on every entry. */
    val text: StateFlow<String> = _text

    fun d(tag: String, msg: String) = write('D', tag, msg, null)

    fun w(tag: String, msg: String, t: Throwable? = null) = write('W', tag, msg, t)

    fun e(tag: String, msg: String, t: Throwable? = null) = write('E', tag, msg, t)

    @Synchronized
    private fun write(level: Char, tag: String, msg: String, t: Throwable?) {
        when (level) {
            'D' -> Log.d(tag, msg)
            'W' -> Log.w(tag, msg, t)
            else -> Log.e(tag, msg, t)
        }
        val trace = t?.let { "\n" + Log.getStackTraceString(it).trimEnd() } ?: ""
        lines.addLast("${stamp.format(Date())} $level/$tag: $msg$trace")
        while (lines.size > MAX_LINES) lines.removeFirst()
        _text.value = lines.joinToString("\n")
    }

    /** Clears the in-memory log. */
    @Synchronized
    fun clear() {
        lines.clear()
        _text.value = ""
    }

    /** Records uncaught exceptions on any thread to a file and to the log, then keeps the default behaviour. */
    fun installCrashHandler(context: Context) {
        val file = File(context.filesDir, CRASH_FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val report = "Crash on thread ${thread.name}\n" + Log.getStackTraceString(error)
                file.writeText(report)
                e("Crash", "Uncaught on ${thread.name}", error)
            } catch (_: Exception) {
                // Writing the report must never hide the original crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The crash report from the previous run, or null if there was none. */
    fun lastCrash(context: Context): String? =
        File(context.filesDir, CRASH_FILE).takeIf { it.exists() }?.readText()

    fun clearCrash(context: Context) {
        File(context.filesDir, CRASH_FILE).delete()
    }
}
