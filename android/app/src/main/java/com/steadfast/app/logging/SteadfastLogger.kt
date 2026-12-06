package com.steadfast.app.logging

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe persistent ring-buffer bug & sync logger stored in app-private filesDir.
 * Captures Health Connect diagnostics, Wear OS Data Layer events, VPN status, and uncaught crashes.
 */
object SteadfastLogger {

    private const val LOG_FILE_NAME = "steadfast_logs.txt"
    private const val MAX_LINES = 300
    private val lock = Any()
    private val dateFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            if (logFile == null) {
                logFile = File(appCtx.filesDir, LOG_FILE_NAME)
            }
        }
        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                e("CRASH", "Uncaught on thread ${thread.name}: ${throwable.stackTraceToString()}")
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun i(tag: String, message: String) = append("I", tag, message)

    fun w(tag: String, message: String) = append("W", tag, message)

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val detail = if (throwable != null) {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            message
        }
        append("E", tag, detail)
    }

    private fun append(level: String, tag: String, message: String) {
        val file = logFile ?: return
        val ts = synchronized(dateFmt) { dateFmt.format(Date()) }
        val line = "$ts [$level/$tag] ${message.replace('\n', ' ')}"
        synchronized(lock) {
            runCatching {
                val existing = if (file.exists()) file.readLines() else emptyList()
                val trimmed = (existing + line).takeLast(MAX_LINES)
                file.writeText(trimmed.joinToString("\n") + "\n")
            }
        }
    }

    fun readLines(context: Context): List<String> {
        init(context)
        val file = logFile ?: return emptyList()
        return synchronized(lock) {
            if (file.exists()) file.readLines().asReversed() else emptyList()
        }
    }

    fun readFullText(context: Context): String {
        init(context)
        val file = logFile ?: return ""
        return synchronized(lock) {
            if (file.exists()) file.readText() else ""
        }
    }

    fun clear(context: Context) {
        init(context)
        val file = logFile ?: return
        synchronized(lock) {
            if (file.exists()) file.writeText("")
        }
    }
}
