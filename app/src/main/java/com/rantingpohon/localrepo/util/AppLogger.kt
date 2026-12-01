package com.rantingpohon.localrepo.util

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {

    private const val LOG_FILE_NAME = "crash_log.txt"
    private const val MAX_LOG_BYTES = 128 * 1024 // 128 KB batas rotasi otomatis

    @Volatile
    private var logFile: File? = null

    private val lock = Any()

    fun init(context: Context) {
        if (logFile == null) {
            synchronized(lock) {
                if (logFile == null) {
                    logFile = File(context.applicationContext.filesDir, LOG_FILE_NAME)
                }
            }
        }
    }

    fun logCrash(threadName: String, throwable: Throwable) {
        writeEntry(
            level = "CRASH",
            tag = "Thread:$threadName",
            message = throwable.message ?: "Uncaught exception",
            throwable = throwable
        )
    }

    fun logError(tag: String, throwable: Throwable, message: String? = null) {
        writeEntry(
            level = "ERROR",
            tag = tag,
            message = message ?: throwable.message ?: "Handled error",
            throwable = throwable
        )
    }

    fun readLogs(): String {
        val file = logFile ?: return "Logger belum diinisialisasi."
        synchronized(lock) {
            if (!file.exists() || file.length() == 0L) {
                return "Belum ada catatan crash atau error."
            }
            return try {
                file.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                "Gagal membaca file log: ${e.message}"
            }
        }
    }

    fun clearLogs(): Boolean {
        val file = logFile ?: return false
        synchronized(lock) {
            return try {
                if (file.exists()) {
                    file.writeText("", Charsets.UTF_8)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun writeEntry(
        level: String,
        tag: String,
        message: String,
        throwable: Throwable
    ) {
        val file = logFile ?: return
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val stackTrace = extractStackTrace(throwable)
        val entry = buildString {
            append("========================================\n")
            append("[$timestamp] [$level] [$tag]\n")
            append("Message: $message\n")
            append(stackTrace)
            if (!stackTrace.endsWith("\n")) append("\n")
            append("\n")
        }

        synchronized(lock) {
            try {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val existing = file.readText(Charsets.UTF_8)
                    val trimmed = existing.takeLast(MAX_LOG_BYTES / 2)
                    file.writeText("--- [Log lama dipotong otomatis] ---\n$trimmed", Charsets.UTF_8)
                }
                file.appendText(entry, Charsets.UTF_8)
            } catch (_: Exception) {
                // Jangan sampai logger memicu exception baru saat crash
            }
        }
    }

    private fun extractStackTrace(throwable: Throwable): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        pw.flush()
        return sw.toString()
    }
}
