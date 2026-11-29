package com.cartdash.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class LogLevel { INFO, WARN, ERROR }

data class LogEntry(val time: Long, val level: LogLevel, val tag: String, val message: String) {
    fun format(): String =
        "${SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(time))} ${level.name.first()} [$tag] $message"
}

/**
 * In-memory ring buffer for the Diagnostics screen. Warnings and errors are also appended to
 * a small rotating file so they survive an ignition power cut.
 */
object AppLog {
    private const val MAX_ENTRIES = 400
    private const val MAX_FILE_BYTES = 256 * 1024L

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null

    fun init(context: Context) {
        file = File(context.filesDir, "cartdash-log.txt")
        io.execute {
            val f = file ?: return@execute
            if (f.exists()) {
                val restored = f.readLines().takeLast(100).map {
                    LogEntry(0L, LogLevel.INFO, "previous", it)
                }
                _entries.value = restored + _entries.value
            }
        }
    }

    fun i(tag: String, msg: String) = add(LogLevel.INFO, tag, msg)
    fun w(tag: String, msg: String) = add(LogLevel.WARN, tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        add(LogLevel.ERROR, tag, if (t != null) "$msg: ${t.javaClass.simpleName} ${t.message ?: ""}" else msg)

    private fun add(level: LogLevel, tag: String, msg: String) {
        when (level) {
            LogLevel.INFO -> Log.i("CartDash/$tag", msg)
            LogLevel.WARN -> Log.w("CartDash/$tag", msg)
            LogLevel.ERROR -> Log.e("CartDash/$tag", msg)
        }
        val entry = LogEntry(System.currentTimeMillis(), level, tag, msg)
        val list = _entries.value
        _entries.value = (if (list.size >= MAX_ENTRIES) list.drop(list.size - MAX_ENTRIES + 1) else list) + entry
        if (level != LogLevel.INFO) {
            io.execute {
                val f = file ?: return@execute
                try {
                    if (f.exists() && f.length() > MAX_FILE_BYTES) {
                        val keep = f.readLines().takeLast(200)
                        f.writeText(keep.joinToString("\n", postfix = "\n"))
                    }
                    f.appendText(entry.format() + "\n")
                } catch (_: Exception) {
                }
            }
        }
    }

    fun clear() {
        _entries.value = emptyList()
        io.execute { file?.delete() }
    }
}
