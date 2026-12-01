package com.rantingpohon.localrepo.editor

import android.graphics.Color
import android.text.Editable
import android.text.Spannable
import android.text.style.ForegroundColorSpan
import java.util.Locale
import java.util.regex.Pattern

object SyntaxHighlighter {

    private const val MAX_HIGHLIGHT_CHARS = 150_000

    private val COLOR_KEYWORD = Color.parseColor("#FF7B72")
    private val COLOR_STRING = Color.parseColor("#A5D6FF")
    private val COLOR_NUMBER = Color.parseColor("#79C0FF")
    private val COLOR_COMMENT = Color.parseColor("#8B949E")
    private val COLOR_TAG_OR_KEY = Color.parseColor("#7EE787")

    private val STRING_PATTERN = Pattern.compile("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
    private val NUMBER_PATTERN = Pattern.compile("\\b\\d+(\\.\\d+)?\\b")
    private val SLASH_COMMENT_PATTERN = Pattern.compile("//.*|/\\*[\\s\\S]*?\\*/", Pattern.MULTILINE)
    private val HASH_COMMENT_PATTERN = Pattern.compile("#.*", Pattern.MULTILINE)
    private val XML_TAG_PATTERN = Pattern.compile("</?[a-zA-Z0-9:_-]+|/?>")
    private val JSON_KEY_PATTERN = Pattern.compile("\"([^\"\\\\]|\\\\.)*\"(?=\\s*:)")

    private val C_LIKE_KEYWORDS = Pattern.compile(
        "\\b(package|import|class|interface|object|enum|fun|val|var|if|else|when|for|while|do|return|break|continue|try|catch|finally|throw|public|private|protected|internal|open|abstract|override|final|static|void|int|long|float|double|boolean|true|false|null|new|this|super|suspend|data|sealed|const|let|async|await|function|export|default)\\b"
    )

    private val PYTHON_KEYWORDS = Pattern.compile(
        "\\b(def|class|if|elif|else|for|while|in|is|not|and|or|return|yield|import|from|as|try|except|finally|raise|with|pass|break|continue|True|False|None|lambda|async|await)\\b"
    )

    private val SHELL_KEYWORDS = Pattern.compile(
        "\\b(if|then|else|elif|fi|for|while|do|done|case|esac|function|return|exit|export|local|echo|cd|mkdir|rm|cp|mv|grep|sed|awk|chmod)\\b"
    )

    fun isSupportedExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in setOf(
            "kt", "kts", "java", "js", "jsx", "ts", "tsx", "mjs",
            "py", "html", "htm", "xml", "svg", "css", "scss",
            "json", "yml", "yaml", "md", "markdown", "sh", "bash", "zsh"
        )
    }

    fun applyHighlight(editable: Editable, fileName: String) {
        val oldSpans = editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
        for (span in oldSpans) {
            editable.removeSpan(span)
        }

        if (editable.isEmpty() || editable.length > MAX_HIGHLIGHT_CHARS) return
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (!isSupportedExtension(fileName)) return

        val text = editable.subSequence(0, editable.length)

        when (ext) {
            "kt", "kts", "java", "js", "jsx", "ts", "tsx", "mjs" -> {
                applyPattern(editable, text, C_LIKE_KEYWORDS, COLOR_KEYWORD)
                applyPattern(editable, text, NUMBER_PATTERN, COLOR_NUMBER)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
                applyPattern(editable, text, SLASH_COMMENT_PATTERN, COLOR_COMMENT)
            }
            "py" -> {
                applyPattern(editable, text, PYTHON_KEYWORDS, COLOR_KEYWORD)
                applyPattern(editable, text, NUMBER_PATTERN, COLOR_NUMBER)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
                applyPattern(editable, text, HASH_COMMENT_PATTERN, COLOR_COMMENT)
            }
            "sh", "bash", "zsh" -> {
                applyPattern(editable, text, SHELL_KEYWORDS, COLOR_KEYWORD)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
                applyPattern(editable, text, HASH_COMMENT_PATTERN, COLOR_COMMENT)
            }
            "json" -> {
                applyPattern(editable, text, NUMBER_PATTERN, COLOR_NUMBER)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
                applyPattern(editable, text, JSON_KEY_PATTERN, COLOR_TAG_OR_KEY)
            }
            "html", "htm", "xml", "svg" -> {
                applyPattern(editable, text, XML_TAG_PATTERN, COLOR_TAG_OR_KEY)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
            }
            "css", "scss" -> {
                applyPattern(editable, text, NUMBER_PATTERN, COLOR_NUMBER)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
                applyPattern(editable, text, SLASH_COMMENT_PATTERN, COLOR_COMMENT)
            }
            "yml", "yaml" -> {
                applyPattern(editable, text, Pattern.compile("^[\\w.-]+(?=\\s*:)", Pattern.MULTILINE), COLOR_TAG_OR_KEY)
                applyPattern(editable, text, STRING_PATTERN, COLOR_STRING)
                applyPattern(editable, text, HASH_COMMENT_PATTERN, COLOR_COMMENT)
            }
            "md", "markdown" -> {
                applyPattern(editable, text, Pattern.compile("^#{1,6}\\s.*$", Pattern.MULTILINE), COLOR_TAG_OR_KEY)
                applyPattern(editable, text, Pattern.compile("`[^`]+`"), COLOR_STRING)
            }
        }
    }

    private fun applyPattern(editable: Editable, text: CharSequence, pattern: Pattern, color: Int) {
        val matcher = pattern.matcher(text)
        while (matcher.find()) {
            editable.setSpan(
                ForegroundColorSpan(color),
                matcher.start(),
                matcher.end(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }
}
