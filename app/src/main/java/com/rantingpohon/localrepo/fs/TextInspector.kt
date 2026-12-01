package com.rantingpohon.localrepo.fs

import android.content.Context
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

sealed class TextSupportResult {
    data class Supported(val isLarge: Boolean) : TextSupportResult()
    data class Unsupported(val reason: String) : TextSupportResult()
}

object TextInspector {

    const val MAX_EDITABLE_BYTES: Long = 2L * 1024L * 1024L // 2 MB batas aman editor
    const val LARGE_FILE_WARN_BYTES: Long = 512L * 1024L   // 512 KB batas highlight & diff warning

    private val BINARY_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico",
        "mp3", "wav", "ogg", "flac", "mp4", "mkv", "avi", "mov",
        "zip", "tar", "gz", "7z", "rar", "jar", "apk", "aab",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "so", "dex", "class", "o", "a", "exe", "dll", "bin",
        "db", "sqlite", "sqlite3", "ttf", "otf", "woff", "woff2"
    )

    fun inspectTextSupport(
        context: Context,
        uri: Uri,
        fileName: String,
        size: Long
    ): TextSupportResult {
        if (size > MAX_EDITABLE_BYTES) {
            return TextSupportResult.Unsupported("Ukuran file melebihi batas aman editor (2 MB).")
        }

        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in BINARY_EXTENSIONS) {
            return TextSupportResult.Unsupported("Format file binary tidak didukung untuk edit teks.")
        }

        if (size == 0L) {
            return TextSupportResult.Supported(isLarge = false)
        }

        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val sample = ByteArray(8192)
                val read = input.read(sample)
                if (read <= 0) {
                    return TextSupportResult.Supported(isLarge = false)
                }
                for (i in 0 until read) {
                    if (sample[i] == 0.toByte()) {
                        return TextSupportResult.Unsupported("Terdeteksi byte binary (NUL).")
                    }
                }
                // Validasi UTF-8 pada chunk penuh (hindari potong multi-byte di ujung buffer)
                var validLen = read
                while (validLen > 0 && (sample[validLen - 1].toInt() and 0xC0) == 0x80) {
                    validLen--
                }
                if (validLen > 0 && (sample[validLen - 1].toInt() and 0x80) != 0) {
                    validLen--
                }
                if (validLen > 0) {
                    val decoder = Charsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                    decoder.decode(ByteBuffer.wrap(sample, 0, validLen))
                }
                TextSupportResult.Supported(isLarge = size > LARGE_FILE_WARN_BYTES)
            } ?: TextSupportResult.Unsupported("File tidak dapat dibaca.")
        } catch (_: Exception) {
            TextSupportResult.Unsupported("Encoding tidak kompatibel dengan UTF-8.")
        }
    }

    fun detectLineEnding(raw: String): String {
        val crlf = raw.indexOf("\r\n")
        return if (crlf >= 0) "\r\n" else "\n"
    }

    fun normalizeToLf(raw: String): String {
        return raw.replace("\r\n", "\n").replace("\r", "\n")
    }

    fun restoreLineEnding(lfText: String, targetEnding: String): String {
        val normalized = normalizeToLf(lfText)
        return if (targetEnding == "\r\n") normalized.replace("\n", "\r\n") else normalized
    }
}
