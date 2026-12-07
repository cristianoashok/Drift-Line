package com.steadfast.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.WearSyncContract
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe persistent ring-buffer logger on Galaxy Watch 7.
 * Supports on-demand pull and clear from the Phone Logs tab over Wear Data Layer.
 */
object WatchLogger {

    private const val LOG_FILE_NAME = "steadfast_watch_logs.txt"
    private const val MAX_LINES = 200
    private const val MAX_SYNC_CHARS = 32_000
    private val lock = Any()
    private val dateFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            if (logFile == null) {
                logFile = File(appCtx.filesDir, LOG_FILE_NAME)
            }
        }
    }

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        append("I", tag, message)
    }

    fun w(tag: String, message: String) {
        Log.w(tag, message)
        append("W", tag, message)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val detail = if (throwable != null) {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            message
        }
        Log.e(tag, detail)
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

    fun readFullText(context: Context): String {
        init(context)
        val file = logFile ?: return ""
        return synchronized(lock) {
            if (!file.exists()) return@synchronized ""
            val text = file.readText()
            if (text.length <= MAX_SYNC_CHARS) text else text.takeLast(MAX_SYNC_CHARS)
        }
    }

    fun clear(context: Context) {
        init(context)
        val file = logFile ?: return
        synchronized(lock) {
            runCatching { file.writeText("") }
        }
    }

    fun pushToPhone(context: Context) {
        val text = readFullText(context)
        val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_LOGS).apply {
            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
            dataMap.putString(WearSyncContract.KEY_WATCH_LOGS_TEXT, text)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context.applicationContext).putDataItem(req)
    }
}
