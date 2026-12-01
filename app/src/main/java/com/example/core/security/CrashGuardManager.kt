package com.example.core.security

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

data class RedactedCrashEntry(
    val timestampMillis: Long,
    val threadName: String,
    val exceptionType: String,
    val redactedMessage: String,
    val redactedStackPreview: String,
)

/**
 * Local-only crash & secure error logger that strictly redacts SIP credentials,
 * Authorization headers, Bearer/API tokens, and passphrases before writing to
 * app-private storage. Never uploads reports without explicit user consent.
 */
class CrashGuardManager(private val context: Context) {

    companion object {
        private const val FILE_NAME = "redacted_crash_logs.json"
        private const val MAX_ENTRIES = 12

        fun sanitizeThrowable(threadName: String, throwable: Throwable, timestampMillis: Long = System.currentTimeMillis()): RedactedCrashEntry {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val rawStack = sw.toString()
            val redactedStack = LogRedactor.redactErrorReport(rawStack)
                .lineSequence()
                .take(14)
                .joinToString("\n")
            val redactedMsg = LogRedactor.redactErrorReport(throwable.message ?: "No detail")
            return RedactedCrashEntry(
                timestampMillis = timestampMillis,
                threadName = threadName,
                exceptionType = throwable.javaClass.name,
                redactedMessage = redactedMsg,
                redactedStackPreview = redactedStack,
            )
        }
    }

    private val storageFile: File get() = File(context.filesDir, FILE_NAME)
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private var installed = false

    private val _entries = MutableStateFlow<List<RedactedCrashEntry>>(emptyList())
    val entries: StateFlow<List<RedactedCrashEntry>> = _entries.asStateFlow()

    fun install() {
        if (installed) return
        installed = true
        refreshFromDisk()
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                recordCrash(sanitizeThrowable(thread.name, throwable))
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun recordHandledError(source: String, message: String, throwable: Throwable? = null) {
        val redactedMsg = LogRedactor.redactErrorReport(message)
        val stack = if (throwable != null) {
            sanitizeThrowable(source, throwable).redactedStackPreview
        } else {
            ""
        }
        recordCrash(
            RedactedCrashEntry(
                timestampMillis = System.currentTimeMillis(),
                threadName = source,
                exceptionType = throwable?.javaClass?.simpleName ?: "HandledError",
                redactedMessage = redactedMsg,
                redactedStackPreview = stack,
            )
        )
    }

    fun refreshFromDisk() {
        val loaded = runCatching {
            if (!storageFile.exists()) return@runCatching emptyList()
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        RedactedCrashEntry(
                            timestampMillis = obj.optLong("ts", 0L),
                            threadName = obj.optString("thread", "unknown"),
                            exceptionType = obj.optString("type", "Error"),
                            redactedMessage = obj.optString("msg", ""),
                            redactedStackPreview = obj.optString("stack", ""),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        _entries.value = loaded
    }

    fun clearLogs() {
        runCatching { if (storageFile.exists()) storageFile.delete() }
        _entries.value = emptyList()
    }

    @Synchronized
    private fun recordCrash(entry: RedactedCrashEntry) {
        val updated = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        _entries.value = updated
        runCatching {
            val arr = JSONArray()
            updated.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("ts", item.timestampMillis)
                        put("thread", item.threadName)
                        put("type", item.exceptionType)
                        put("msg", item.redactedMessage)
                        put("stack", item.redactedStackPreview)
                    }
                )
            }
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
        }
    }
}
