package com.rantingpohon.localrepo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.rantingpohon.localrepo.util.AppLogger

object LogViewerDialog {

    fun show(context: Context) {
        val currentLogs = AppLogger.readLogs()

        val tvLog = TextView(context).apply {
            text = currentLogs
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(Color.parseColor("#E6EDF3"))
            setTextIsSelectable(true)
            setPadding(36, 24, 36, 24)
        }

        val scrollView = ScrollView(context).apply {
            addView(tvLog)
            post { fullScroll(ScrollView.FOCUS_DOWN) }
        }

        AlertDialog.Builder(context)
            .setTitle("Crash & Error Log")
            .setView(scrollView)
            .setPositiveButton("Copy Log") { _, _ ->
                copyToClipboard(context, AppLogger.readLogs())
            }
            .setNeutralButton("Hapus Log") { _, _ ->
                if (AppLogger.clearLogs()) {
                    Toast.makeText(context, "Log berhasil dihapus", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Gagal menghapus log", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun copyToClipboard(context: Context, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            Toast.makeText(context, "Clipboard tidak tersedia", Toast.LENGTH_SHORT).show()
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("LocalRepoManager Log", text))
        Toast.makeText(context, "Log disalin ke clipboard", Toast.LENGTH_SHORT).show()
    }
}
