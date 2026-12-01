package com.rantingpohon.localrepo.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.rantingpohon.localrepo.databinding.ActivityEditorBinding
import com.rantingpohon.localrepo.diff.LineDiffEngine
import com.rantingpohon.localrepo.editor.SyntaxHighlighter
import com.rantingpohon.localrepo.fs.SafFileManager
import com.rantingpohon.localrepo.fs.TextInspector
import com.rantingpohon.localrepo.model.ConflictCheckResult
import com.rantingpohon.localrepo.model.DiffOp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_FILE_URI = "extra_file_uri"
        private const val EXTRA_FILE_NAME = "extra_file_name"
        private const val EXTRA_REL_PATH = "extra_rel_path"
        private const val EXTRA_CAN_WRITE = "extra_can_write"
        private const val EXTRA_IS_LARGE = "extra_is_large"

        @Volatile
        private var activeSessionFileUri: String? = null

        fun createIntent(
            context: Context,
            fileUriString: String,
            fileName: String,
            relativePath: String,
            canWrite: Boolean,
            isLarge: Boolean
        ): Intent {
            return Intent(context, EditorActivity::class.java).apply {
                putExtra(EXTRA_FILE_URI, fileUriString)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_REL_PATH, relativePath)
                putExtra(EXTRA_CAN_WRITE, canWrite)
                putExtra(EXTRA_IS_LARGE, isLarge)
            }
        }
    }

    private lateinit var binding: ActivityEditorBinding
    private lateinit var safManager: SafFileManager
    private lateinit var diffAdapter: DiffAdapter

    private lateinit var fileUri: Uri
    private var fileName: String = ""
    private var relativePath: String = ""
    private var canWrite: Boolean = false
    private var isLargeFile: Boolean = false

    private var baseContentLf: String = ""
    private var originalLineEnding: String = "\n"
    private var baseLastModified: Long = 0L
    private var baseSize: Long = 0L
    private var isInDiffMode: Boolean = false
    private var isApplyingInternalText: Boolean = false
    private var highlightJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val uriStr = intent.getStringExtra(EXTRA_FILE_URI)
        if (uriStr.isNullOrBlank()) {
            finish()
            return
        }

        if (activeSessionFileUri == uriStr) {
            Toast.makeText(this, "File ini sudah terbuka di sesi edit aktif", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        activeSessionFileUri = uriStr

        fileUri = Uri.parse(uriStr)
        fileName = intent.getStringExtra(EXTRA_FILE_NAME) ?: "file"
        relativePath = intent.getStringExtra(EXTRA_REL_PATH) ?: fileName
        canWrite = intent.getBooleanExtra(EXTRA_CAN_WRITE, false)
        isLargeFile = intent.getBooleanExtra(EXTRA_IS_LARGE, false)

        safManager = SafFileManager(this)
        diffAdapter = DiffAdapter()

        setupUi()
        loadInitialFile()
    }

    private fun setupUi() {
        binding.tvFileName.text = fileName
        binding.tvRelPath.text = relativePath
        binding.rvDiff.layoutManager = LinearLayoutManager(this)
        binding.rvDiff.adapter = diffAdapter

        if (!canWrite) {
            binding.tvReadOnlyBadge.visibility = View.VISIBLE
            binding.etCode.keyListener = null
            binding.btnSave.isEnabled = false
        }

        if (isLargeFile) {
            binding.tvWarningBanner.visibility = View.VISIBLE
            binding.tvWarningBanner.text = "File besar (>512 KB): syntax highlighting dinonaktifkan agar editor tetap responsif."
        }

        binding.btnBack.setOnClickListener { handleBackNavigation() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        })

        binding.etCode.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isApplyingInternalText) return
                updateSaveButtonState()
                scheduleHighlight(s)
            }
        })

        binding.btnSave.setOnClickListener { onSaveClicked() }
        binding.btnDiffBackEdit.setOnClickListener { switchToEditorMode() }
        binding.btnDiffCancel.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        binding.btnDiffConfirmSave.setOnClickListener { commitSaveToDisk() }
    }

    private fun loadInitialFile() {
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = safManager.readTextFile(fileUri)
            binding.progressBar.visibility = View.GONE
            res.onSuccess { (rawText, meta) ->
                originalLineEnding = TextInspector.detectLineEnding(rawText)
                baseContentLf = TextInspector.normalizeToLf(rawText)
                baseLastModified = meta.lastModified
                baseSize = meta.size

                isApplyingInternalText = true
                binding.etCode.setText(baseContentLf)
                if (!isLargeFile) {
                    binding.etCode.text?.let { SyntaxHighlighter.applyHighlight(it, fileName) }
                }
                isApplyingInternalText = false
                updateSaveButtonState()
            }.onFailure { err ->
                Toast.makeText(this@EditorActivity, err.message ?: "File tidak bisa dibaca", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun scheduleHighlight(editable: Editable?) {
        if (isLargeFile || editable == null) return
        highlightJob?.cancel()
        highlightJob = lifecycleScope.launch {
            delay(180L)
            SyntaxHighlighter.applyHighlight(editable, fileName)
        }
    }

    private fun updateSaveButtonState() {
        val current = binding.etCode.text?.toString() ?: ""
        val isDirty = current != baseContentLf
        binding.btnSave.isEnabled = canWrite && isDirty
    }

    private fun onSaveClicked() {
        val working = binding.etCode.text?.toString() ?: ""
        if (!canWrite || working == baseContentLf) return

        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            when (val conflict = safManager.checkExternalConflict(fileUri, baseLastModified, baseSize)) {
                is ConflictCheckResult.DeletedExternally -> {
                    binding.progressBar.visibility = View.GONE
                    canWrite = false
                    binding.etCode.keyListener = null
                    binding.btnSave.isEnabled = false
                    AlertDialog.Builder(this@EditorActivity)
                        .setTitle("File Hilang")
                        .setMessage("File sudah dihapus secara eksternal dari penyimpanan. Save dibatalkan.")
                        .setPositiveButton("OK", null)
                        .show()
                }
                is ConflictCheckResult.ModifiedExternally -> {
                    binding.progressBar.visibility = View.GONE
                    showExternalConflictDialog()
                }
                is ConflictCheckResult.Clean -> {
                    val diffLines = withContext(Dispatchers.Default) {
                        LineDiffEngine.computeDiff(baseContentLf, working)
                    }
                    binding.progressBar.visibility = View.GONE
                    showDiffPreview(diffLines)
                }
            }
        }
    }

    private fun showExternalConflictDialog() {
        AlertDialog.Builder(this)
            .setTitle("Konflik Perubahan Eksternal")
            .setMessage("File sudah berubah di luar aplikasi sejak dibuka. Reload untuk memuat versi disk terbaru (edit saat ini akan dibuang), atau Batal untuk tetap di editor.")
            .setPositiveButton("Reload") { _, _ ->
                loadInitialFile()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showDiffPreview(diffLines: List<com.rantingpohon.localrepo.model.DiffLine>) {
        isInDiffMode = true
        binding.editorContainer.visibility = View.GONE
        binding.diffContainer.visibility = View.VISIBLE

        val additions = diffLines.count { it.op == DiffOp.INSERT }
        val deletions = diffLines.count { it.op == DiffOp.DELETE }
        binding.tvDiffStats.text = "Preview Diff Inline  •  +$additions  -$deletions"

        if (diffLines.size > 3000) {
            binding.tvDiffWarning.visibility = View.VISIBLE
            binding.tvDiffWarning.text = "Diff sangat besar (${diffLines.size} baris). Scroll mungkin terasa berat."
        } else {
            binding.tvDiffWarning.visibility = View.GONE
        }

        diffAdapter.submitList(diffLines)
    }

    private fun switchToEditorMode() {
        isInDiffMode = false
        binding.diffContainer.visibility = View.GONE
        binding.editorContainer.visibility = View.VISIBLE
    }

    private fun commitSaveToDisk() {
        val workingLf = binding.etCode.text?.toString() ?: ""
        binding.progressBar.visibility = View.VISIBLE
        binding.btnDiffConfirmSave.isEnabled = false

        lifecycleScope.launch {
            when (safManager.checkExternalConflict(fileUri, baseLastModified, baseSize)) {
                is ConflictCheckResult.DeletedExternally -> {
                    binding.progressBar.visibility = View.GONE
                    binding.btnDiffConfirmSave.isEnabled = true
                    switchToEditorMode()
                    Toast.makeText(this@EditorActivity, "Save diblokir: file dihapus eksternal", Toast.LENGTH_LONG).show()
                }
                is ConflictCheckResult.ModifiedExternally -> {
                    binding.progressBar.visibility = View.GONE
                    binding.btnDiffConfirmSave.isEnabled = true
                    switchToEditorMode()
                    showExternalConflictDialog()
                }
                is ConflictCheckResult.Clean -> {
                    val payload = TextInspector.restoreLineEnding(workingLf, originalLineEnding)
                    val writeRes = safManager.writeTextFile(fileUri, payload)
                    binding.progressBar.visibility = View.GONE
                    binding.btnDiffConfirmSave.isEnabled = true

                    writeRes.onSuccess { newMeta ->
                        baseContentLf = workingLf
                        baseLastModified = newMeta.lastModified
                        baseSize = newMeta.size
                        Toast.makeText(this@EditorActivity, "Perubahan tersimpan ke file asli", Toast.LENGTH_SHORT).show()
                        setResult(RESULT_OK)
                        finish()
                    }.onFailure { err ->
                        Toast.makeText(this@EditorActivity, err.message ?: "Gagal menulis file", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun handleBackNavigation() {
        if (isInDiffMode) {
            switchToEditorMode()
            return
        }
        val current = binding.etCode.text?.toString() ?: ""
        if (canWrite && current != baseContentLf) {
            AlertDialog.Builder(this)
                .setTitle("Buang Perubahan?")
                .setMessage("Ada perubahan yang belum disimpan. Keluar tanpa menyimpan?")
                .setPositiveButton("Buang") { _, _ -> finish() }
                .setNegativeButton("Batal", null)
                .show()
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        highlightJob?.cancel()
        if (::fileUri.isInitialized && activeSessionFileUri == fileUri.toString()) {
            activeSessionFileUri = null
        }
        super.onDestroy()
    }
}
