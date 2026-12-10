package com.paradox.smartcallrouter.data.log

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(val time: Long, val message: String) {
    val clock: String get() = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(time))
}

/**
 * Recent routing events. Always kept in memory (last 100) for the dashboard; written to a private file
 * only while the user has "Diagnostics logging" on. Messages never contain phone numbers or names:
 * callers' details are simply never passed in.
 */
class RoutingEventLogger(
    context: Context,
    private val scope: CoroutineScope,
    private val persist: () -> Boolean,
) {
    private val file = File(context.filesDir, "diagnostics.log")
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    init {
        scope.launch(Dispatchers.IO) {
            if (file.exists()) {
                val loaded = file.readLines().takeLast(100).mapNotNull { line ->
                    val i = line.indexOf('\t')
                    if (i <= 0) null else line.substring(0, i).toLongOrNull()?.let { LogEntry(it, line.substring(i + 1)) }
                }
                _entries.value = (loaded + _entries.value).takeLast(100)
            }
        }
    }

    fun log(message: String) {
        val e = LogEntry(System.currentTimeMillis(), redact(message))
        _entries.value = (_entries.value + e).takeLast(100)
        if (persist()) scope.launch(Dispatchers.IO) {
            runCatching {
                file.appendText("${e.time}\t${e.message.replace('\n', ' ')}\n")
                if (file.length() > 64_000) file.writeText(file.readLines().takeLast(200).joinToString("\n", postfix = "\n"))
            }
        }
    }

    fun clear() {
        _entries.value = emptyList()
        scope.launch(Dispatchers.IO) { runCatching { file.delete() } }
    }

    /** Belt and braces: strip anything that looks like a phone number. */
    private fun redact(s: String): String = s.replace(Regex("\\+?\\d[\\d \\-]{6,}\\d"), "[number]")
}
