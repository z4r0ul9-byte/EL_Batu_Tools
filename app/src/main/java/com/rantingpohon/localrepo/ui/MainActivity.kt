package com.rantingpohon.localrepo.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.rantingpohon.localrepo.data.RepoStore
import com.rantingpohon.localrepo.databinding.ActivityMainBinding
import com.rantingpohon.localrepo.fs.SafFileManager
import com.rantingpohon.localrepo.fs.TextInspector
import com.rantingpohon.localrepo.fs.TextSupportResult
import com.rantingpohon.localrepo.model.BreadcrumbSegment
import com.rantingpohon.localrepo.model.FileConflictAction
import com.rantingpohon.localrepo.model.FileNode
import com.rantingpohon.localrepo.model.FolderConflictAction
import com.rantingpohon.localrepo.model.RepoAccessStatus
import com.rantingpohon.localrepo.model.RepoRef
import com.rantingpohon.localrepo.model.RepoUiItem
import com.rantingpohon.localrepo.model.TransferSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repoStore: RepoStore
    private lateinit var safManager: SafFileManager
    private lateinit var repoAdapter: RepoAdapter
    private lateinit var nodeAdapter: NodeAdapter

    private var activeRepo: RepoRef? = null
    private var activeRepoWritable: Boolean = false
    private val navStack = ArrayList<BreadcrumbSegment>()
    private var pendingShareUris: List<Uri> = emptyList()

    private val openRepoTreeLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                handleSelectedRepoUri(uri)
            }
        }

    private val uploadFilesLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (!uris.isNullOrEmpty()) {
                val destFolder = currentFolderUri() ?: return@registerForActivityResult
                executeFileUpload(uris, destFolder)
            }
        }

    private val uploadFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { srcTreeUri ->
            if (srcTreeUri != null) {
                val destFolder = currentFolderUri() ?: return@registerForActivityResult
                executeFolderUpload(srcTreeUri, destFolder)
            }
        }

    private val editorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (activeRepo != null) {
                refreshCurrentFolder()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repoStore = RepoStore(this)
        safManager = SafFileManager(this)

        setupRecyclerViews()
        setupClickListeners()
        handleIncomingShareIntent(intent)
        showRepoListScreen()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun setupRecyclerViews() {
        repoAdapter = RepoAdapter(
            onOpenClick = { item -> openRepository(item) },
            onRemoveRefClick = { item -> confirmRemoveRepoReference(item.ref) }
        )
        binding.rvRepos.layoutManager = LinearLayoutManager(this)
        binding.rvRepos.adapter = repoAdapter

        nodeAdapter = NodeAdapter(
            onNodeClick = { node -> onNodeClicked(node) },
            onRenameClick = { node -> showRenameDialog(node) },
            onDeleteClick = { node -> confirmDeleteNode(node) }
        )
        binding.rvNodes.layoutManager = LinearLayoutManager(this)
        binding.rvNodes.adapter = nodeAdapter
    }

    private fun setupClickListeners() {
        binding.btnOpenFolderHome.setOnClickListener { openRepoTreeLauncher.launch(null) }
        binding.btnEmptyOpenFolder.setOnClickListener { openRepoTreeLauncher.launch(null) }
        binding.btnBackToRepos.setOnClickListener { showRepoListScreen() }
        binding.btnRefreshBrowser.setOnClickListener { refreshCurrentFolder() }
        binding.btnUploadFile.setOnClickListener {
            if (!activeRepoWritable) {
                Toast.makeText(this, "Tidak ada izin tulis di repo ini", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            uploadFilesLauncher.launch(arrayOf("*/*"))
        }
        binding.btnUploadFolder.setOnClickListener {
            if (!activeRepoWritable) {
                Toast.makeText(this, "Tidak ada izin tulis di repo ini", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            uploadFolderLauncher.launch(null)
        }
        binding.btnUnavailableReopen.setOnClickListener { openRepoTreeLauncher.launch(null) }
        binding.btnUnavailableRefresh.setOnClickListener { refreshCurrentFolder() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeRepo != null) {
                    if (navStack.size > 1) {
                        navStack.removeAt(navStack.lastIndex)
                        renderBreadcrumbs()
                        refreshCurrentFolder()
                    } else {
                        showRepoListScreen()
                    }
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming == null) return
        val action = incoming.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return

        val uris = ArrayList<Uri>()
        if (action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            val single = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (single != null) uris.add(single)
        } else {
            @Suppress("DEPRECATION")
            val multi = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            if (!multi.isNullOrEmpty()) uris.addAll(multi)
        }

        if (uris.isEmpty()) {
            Toast.makeText(this, "Share intent tidak berisi file yang dapat dibaca", Toast.LENGTH_SHORT).show()
            return
        }

        pendingShareUris = uris
        promptShareDestination()
    }

    private fun promptShareDestination() {
        if (pendingShareUris.isEmpty()) return
        val currentFolder = currentFolderUri()
        val currentRepo = activeRepo

        if (currentRepo != null && currentFolder != null && activeRepoWritable) {
            val destLabel = navStack.lastOrNull()?.relativePath?.ifEmpty { currentRepo.displayName } ?: currentRepo.displayName
            AlertDialog.Builder(this)
                .setTitle("Upload ${pendingShareUris.size} File ke Repo")
                .setMessage("Simpan file kiriman ke folder aktif: \"$destLabel\"?")
                .setPositiveButton("Upload ke Sini") { _, _ ->
                    val batch = pendingShareUris
                    pendingShareUris = emptyList()
                    executeFileUpload(batch, currentFolder)
                }
                .setNeutralButton("Pilih Repo Lain") { _, _ ->
                    showRepoListScreen()
                    Toast.makeText(this, "Pilih repo tujuan lalu buka folder target", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Batal") { _, _ ->
                    pendingShareUris = emptyList()
                }
                .show()
        } else {
            showRepoListScreen()
            AlertDialog.Builder(this)
                .setTitle("Pilih Tujuan Upload")
                .setMessage("Pilih repository tujuan (atau tekan Open Folder) sebelum mengunggah ${pendingShareUris.size} file kiriman.")
                .setPositiveButton("OK", null)
                .setNegativeButton("Batal Share") { _, _ ->
                    pendingShareUris = emptyList()
                }
                .show()
        }
    }

    private fun handleSelectedRepoUri(uri: Uri) {
        lifecycleScope.launch {
            val isPersistent = safManager.tryTakePersistablePermission(uri)
            val check = safManager.checkRepoAccess(uri)
            if (check.status == RepoAccessStatus.UNAVAILABLE || check.status == RepoAccessStatus.PERMISSION_LOST) {
                Toast.makeText(this@MainActivity, "Folder tidak dapat diakses", Toast.LENGTH_LONG).show()
                return@launch
            }
            val (repoRef, isNew) = repoStore.addOrUpdate(uri, check.displayName, isPersistent)
            if (!isPersistent) {
                Toast.makeText(
                    this@MainActivity,
                    "Akses hanya sementara; repo mungkin perlu dibuka ulang setelah restart.",
                    Toast.LENGTH_LONG
                ).show()
            } else if (!isNew) {
                Toast.makeText(this@MainActivity, "Membuka repo terdaftar", Toast.LENGTH_SHORT).show()
            }
            openRepository(RepoUiItem(repoRef, check.status, check.canWrite))
        }
    }

    private fun showRepoListScreen() {
        activeRepo = null
        activeRepoWritable = false
        navStack.clear()

        binding.browserContainer.visibility = View.GONE
        binding.homeContainer.visibility = View.VISIBLE

        lifecycleScope.launch {
            val saved = repoStore.getAll()
            val uiItems = saved.map { ref ->
                val check = safManager.checkRepoAccess(Uri.parse(ref.treeUriString))
                RepoUiItem(ref, check.status, check.canWrite)
            }
            repoAdapter.submitList(uiItems)
            binding.homeEmptyState.visibility = if (uiItems.isEmpty()) View.VISIBLE else View.GONE
            binding.rvRepos.visibility = if (uiItems.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun openRepository(item: RepoUiItem) {
        if (item.status == RepoAccessStatus.PERMISSION_LOST || item.status == RepoAccessStatus.UNAVAILABLE) {
            AlertDialog.Builder(this)
                .setTitle("Akses Folder Hilang")
                .setMessage("Izin folder \"${item.ref.displayName}\" tidak aktif atau folder sudah dipindah. Pilih ulang folder untuk memulihkan akses.")
                .setPositiveButton("Pilih Ulang Folder") { _, _ ->
                    openRepoTreeLauncher.launch(null)
                }
                .setNegativeButton("Batal", null)
                .show()
            return
        }

        repoStore.touchLastOpened(item.ref.id)
        activeRepo = item.ref
        activeRepoWritable = item.canWrite
        navStack.clear()
        navStack.add(
            BreadcrumbSegment(
                name = item.ref.displayName,
                folderUriString = item.ref.treeUriString,
                relativePath = ""
            )
        )

        binding.homeContainer.visibility = View.GONE
        binding.browserContainer.visibility = View.VISIBLE
        binding.tvBrowserRepoTitle.text = item.ref.displayName
        binding.tvSessionWarning.visibility =
            if (item.status == RepoAccessStatus.TEMP_SESSION_ONLY || !item.canWrite) View.VISIBLE else View.GONE
        binding.tvSessionWarning.text = buildString {
            if (item.status == RepoAccessStatus.TEMP_SESSION_ONLY) {
                append("Akses sesi sementara (mungkin perlu buka ulang setelah restart). ")
            }
            if (!item.canWrite) {
                append("Mode Read-Only (tidak ada izin tulis).")
            }
        }.trim()

        renderBreadcrumbs()
        refreshCurrentFolder()

        if (pendingShareUris.isNotEmpty() && item.canWrite) {
            promptShareDestination()
        }
    }

    private fun confirmRemoveRepoReference(repo: RepoRef) {
        AlertDialog.Builder(this)
            .setTitle("Hapus Referensi Repo?")
            .setMessage("Referensi \"${repo.displayName}\" akan dihapus dari daftar aplikasi. Folder dan file asli di penyimpanan TIDAK akan dihapus.")
            .setPositiveButton("Hapus Referensi") { _, _ ->
                repoStore.removeReference(repo.id)
                safManager.releasePersistablePermissionQuietly(Uri.parse(repo.treeUriString))
                showRepoListScreen()
                Toast.makeText(this, "Referensi dihapus; folder asli tetap aman", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun renderBreadcrumbs() {
        binding.breadcrumbContainer.removeAllViews()
        navStack.forEachIndexed { index, segment ->
            val tv = TextView(this).apply {
                text = if (index == navStack.lastIndex) segment.name else "${segment.name} / "
                textSize = 13f
                setPadding(6, 8, 6, 8)
                setOnClickListener {
                    if (index < navStack.lastIndex) {
                        while (navStack.size - 1 > index) {
                            navStack.removeAt(navStack.lastIndex)
                        }
                        renderBreadcrumbs()
                        refreshCurrentFolder()
                    }
                }
            }
            binding.breadcrumbContainer.addView(tv)
        }
    }

    private fun currentFolderUri(): Uri? {
        val uriStr = navStack.lastOrNull()?.folderUriString ?: return null
        return Uri.parse(uriStr)
    }

    private fun refreshCurrentFolder() {
        val segment = navStack.lastOrNull() ?: return
        val folderUri = Uri.parse(segment.folderUriString)

        binding.browserLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = safManager.listChildren(folderUri, segment.relativePath)
            binding.browserLoading.visibility = View.GONE

            res.onSuccess { nodes ->
                binding.browserUnavailableState.visibility = View.GONE
                nodeAdapter.submitList(nodes, activeRepoWritable)
                if (nodes.isEmpty()) {
                    binding.rvNodes.visibility = View.GONE
                    binding.browserEmptyState.visibility = View.VISIBLE
                } else {
                    binding.browserEmptyState.visibility = View.GONE
                    binding.rvNodes.visibility = View.VISIBLE
                }
            }.onFailure { err ->
                binding.rvNodes.visibility = View.GONE
                binding.browserEmptyState.visibility = View.GONE
                binding.browserUnavailableState.visibility = View.VISIBLE
                binding.tvUnavailableMessage.text = err.message ?: "Folder tidak tersedia atau sudah dihapus eksternal."
            }
        }
    }

    private fun onNodeClicked(node: FileNode) {
        if (node.isDirectory) {
            navStack.add(
                BreadcrumbSegment(
                    name = node.name,
                    folderUriString = node.uriString,
                    relativePath = node.relativePath
                )
            )
            renderBreadcrumbs()
            refreshCurrentFolder()
        } else {
            openFileNode(node)
        }
    }

    private fun openFileNode(node: FileNode) {
        lifecycleScope.launch {
            when (val support = TextInspector.inspectTextSupport(
                this@MainActivity,
                Uri.parse(node.uriString),
                node.name,
                node.size
            )) {
                is TextSupportResult.Supported -> {
                    val intent = EditorActivity.createIntent(
                        context = this@MainActivity,
                        fileUriString = node.uriString,
                        fileName = node.name,
                        relativePath = node.relativePath,
                        canWrite = activeRepoWritable && node.canWrite,
                        isLarge = support.isLarge
                    )
                    editorLauncher.launch(intent)
                }
                is TextSupportResult.Unsupported -> {
                    showBinaryMetadataDialog(node, support.reason)
                }
            }
        }
    }

    private fun showBinaryMetadataDialog(node: FileNode, reason: String) {
        val sizeStr = Formatter.formatFileSize(this, node.size)
        val modStr = if (node.lastModified > 0L) {
            DateFormat.format("dd MMM yyyy HH:mm:ss", Date(node.lastModified)).toString()
        } else "-"

        AlertDialog.Builder(this)
            .setTitle(node.name)
            .setMessage(
                "Preview Metadata (Non-Editable)\n\n" +
                    "Path: ${node.relativePath}\n" +
                    "Ukuran: $sizeStr\n" +
                    "MIME: ${node.mimeType ?: "unknown"}\n" +
                    "Diubah: $modStr\n" +
                    "Catatan: $reason"
            )
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showRenameDialog(node: FileNode) {
        val repo = activeRepo ?: return
        val parentUri = currentFolderUri() ?: return

        val input = EditText(this).apply {
            setText(node.name)
            setSelection(node.name.length)
        }
        val wrapper = LinearLayout(this).apply {
            setPadding(48, 24, 48, 8)
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        AlertDialog.Builder(this)
            .setTitle("Rename ${if (node.isDirectory) "Folder" else "File"}")
            .setView(wrapper)
            .setPositiveButton("Rename") { _, _ ->
                val newName = input.text?.toString() ?: ""
                lifecycleScope.launch {
                    val res = safManager.renameNode(
                        repoRootUri = Uri.parse(repo.treeUriString),
                        parentUri = parentUri,
                        itemUri = Uri.parse(node.uriString),
                        newName = newName
                    )
                    res.onSuccess {
                        Toast.makeText(this@MainActivity, "Berhasil diubah ke \"$newName\"", Toast.LENGTH_SHORT).show()
                        refreshCurrentFolder()
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, err.message ?: "Gagal rename", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDeleteNode(node: FileNode) {
        val repo = activeRepo ?: return
        val typeLabel = if (node.isDirectory) "folder beserta seluruh isinya" else "file"
        AlertDialog.Builder(this)
            .setTitle("Hapus Permanen?")
            .setMessage("Yakin ingin menghapus permanen $typeLabel \"${node.name}\"? Aksi ini langsung menghapus dari penyimpanan dan tidak bisa dibatalkan.")
            .setPositiveButton("Hapus Permanen") { _, _ ->
                lifecycleScope.launch {
                    val res = safManager.deleteNode(
                        repoRootUri = Uri.parse(repo.treeUriString),
                        itemUri = Uri.parse(node.uriString)
                    )
                    res.onSuccess {
                        Toast.makeText(this@MainActivity, "\"${node.name}\" dihapus permanen", Toast.LENGTH_SHORT).show()
                        refreshCurrentFolder()
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, err.message ?: "Gagal menghapus", Toast.LENGTH_LONG).show()
                        refreshCurrentFolder()
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun executeFileUpload(sourceUris: List<Uri>, destFolderUri: Uri) {
        val canceled = AtomicBoolean(false)
        val progressDialog = buildProgressDialog("Mengunggah file...", canceled)
        progressDialog.show()

        lifecycleScope.launch {
            val res = safManager.uploadFiles(
                sourceUris = sourceUris,
                destFolderUri = destFolderUri,
                isCanceled = { canceled.get() },
                onProgress = { currentName ->
                    progressDialog.setMessage("Menyalin: $currentName")
                },
                onConflict = { conflictName ->
                    askFileConflictDecision(conflictName)
                }
            )
            progressDialog.dismiss()
            res.onSuccess { summary ->
                showTransferSummary(summary)
                refreshCurrentFolder()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, err.message ?: "Upload gagal", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun executeFolderUpload(sourceTreeUri: Uri, destFolderUri: Uri) {
        val canceled = AtomicBoolean(false)
        val progressDialog = buildProgressDialog("Mengunggah folder...", canceled)
        progressDialog.show()

        lifecycleScope.launch {
            val res = safManager.uploadFolder(
                sourceTreeUri = sourceTreeUri,
                destFolderUri = destFolderUri,
                isCanceled = { canceled.get() },
                onProgress = { relPath ->
                    progressDialog.setMessage("Menyalin: $relPath")
                },
                onFolderConflict = { folderName ->
                    askFolderConflictDecision(folderName)
                },
                onFileConflict = { fileRelPath ->
                    askFileConflictDecision(fileRelPath)
                }
            )
            progressDialog.dismiss()
            res.onSuccess { summary ->
                showTransferSummary(summary)
                refreshCurrentFolder()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, err.message ?: "Upload folder gagal", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun buildProgressDialog(title: String, canceledFlag: AtomicBoolean): AlertDialog {
        return AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Menyiapkan...")
            .setCancelable(false)
            .setNegativeButton("Batal") { _, _ ->
                canceledFlag.set(true)
            }
            .create()
    }

    private suspend fun askFileConflictDecision(fileName: String): FileConflictAction {
        val deferred = CompletableDeferred<FileConflictAction>()
        val options = arrayOf(
            "Timpa semua",
            "Simpan berdampingan",
            "Lewati semua",
            "Batal"
        )
        AlertDialog.Builder(this)
            .setTitle("Konflik Nama File")
            .setMessage("File \"$fileName\" sudah ada di folder tujuan.")
            .setCancelable(false)
            .setItems(options) { _, which ->
                val action = when (which) {
                    0 -> FileConflictAction.OVERWRITE_ALL
                    1 -> FileConflictAction.KEEP_BOTH
                    2 -> FileConflictAction.SKIP_ALL
                    else -> FileConflictAction.CANCEL
                }
                if (!deferred.isCompleted) deferred.complete(action)
            }
            .show()
        return deferred.await()
    }

    private suspend fun askFolderConflictDecision(folderName: String): FolderConflictAction {
        val deferred = CompletableDeferred<FolderConflictAction>()
        val options = arrayOf(
            "Merge isi",
            "Timpa folder existing",
            "Simpan berdampingan",
            "Lewati",
            "Batal"
        )
        AlertDialog.Builder(this)
            .setTitle("Konflik Nama Folder")
            .setMessage("Folder \"$folderName\" sudah ada di tujuan.")
            .setCancelable(false)
            .setItems(options) { _, which ->
                val action = when (which) {
                    0 -> FolderConflictAction.MERGE
                    1 -> FolderConflictAction.OVERWRITE_FOLDER
                    2 -> FolderConflictAction.KEEP_BOTH
                    3 -> FolderConflictAction.SKIP
                    else -> FolderConflictAction.CANCEL
                }
                if (!deferred.isCompleted) deferred.complete(action)
            }
            .show()
        return deferred.await()
    }

    private fun showTransferSummary(summary: TransferSummary) {
        val statusLabel = when {
            summary.canceled -> "Dibatalkan (Partial — item yang sudah tersalin tetap ada)"
            summary.failed > 0 -> "Selesai Sebagian (Partial Success)"
            else -> "Upload Selesai"
        }
        val msg = buildString {
            append("$statusLabel\n")
            append("Tersalin: ${summary.copied} • Dilewati: ${summary.skipped} • Gagal: ${summary.failed}")
            if (summary.warnings.isNotEmpty()) {
                append("\n\nCatatan:\n")
                summary.warnings.take(5).forEach { append("- $it\n") }
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Ringkasan Upload")
            .setMessage(msg.trim())
            .setPositiveButton("OK", null)
            .show()
    }
}
