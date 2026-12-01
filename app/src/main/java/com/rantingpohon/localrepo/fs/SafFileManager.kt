package com.rantingpohon.localrepo.fs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.rantingpohon.localrepo.model.ConflictCheckResult
import com.rantingpohon.localrepo.model.FileConflictAction
import com.rantingpohon.localrepo.model.FileMeta
import com.rantingpohon.localrepo.model.FileNode
import com.rantingpohon.localrepo.model.FolderConflictAction
import com.rantingpohon.localrepo.model.RepoAccessStatus
import com.rantingpohon.localrepo.model.TransferSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

class SafFileManager(private val context: Context) {

    data class RepoCheck(
        val status: RepoAccessStatus,
        val displayName: String,
        val canWrite: Boolean
    )

    fun tryTakePersistablePermission(uri: Uri): Boolean {
        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            true
        } catch (_: SecurityException) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (_: SecurityException) {
                false
            }
        }
    }

    fun releasePersistablePermissionQuietly(uri: Uri) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(uri, flags)
        } catch (_: Exception) {
        }
    }

    suspend fun checkRepoAccess(treeUri: Uri): RepoCheck = withContext(Dispatchers.IO) {
        val doc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext RepoCheck(RepoAccessStatus.UNAVAILABLE, "Unavailable", false)

        val hasPersisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission
        }

        return@withContext try {
            if (!doc.exists() || !doc.isDirectory) {
                RepoCheck(RepoAccessStatus.UNAVAILABLE, doc.name ?: "Unavailable", false)
            } else if (!doc.canRead()) {
                RepoCheck(RepoAccessStatus.PERMISSION_LOST, doc.name ?: "Restricted", false)
            } else {
                val status = if (hasPersisted) RepoAccessStatus.READY else RepoAccessStatus.TEMP_SESSION_ONLY
                RepoCheck(status, doc.name ?: "repository", doc.canWrite())
            }
        } catch (_: SecurityException) {
            RepoCheck(RepoAccessStatus.PERMISSION_LOST, "Permission Lost", false)
        } catch (_: Exception) {
            RepoCheck(RepoAccessStatus.UNAVAILABLE, "Unavailable", false)
        }
    }

    suspend fun listChildren(
        folderUri: Uri,
        currentRelPath: String
    ): Result<List<FileNode>> = withContext(Dispatchers.IO) {
        try {
            val folder = DocumentFile.fromTreeUri(context, folderUri)
                ?: return@withContext Result.failure(IOException("Path tidak ditemukan"))

            if (!folder.exists() || !folder.isDirectory || !folder.canRead()) {
                return@withContext Result.failure(IOException("Folder tidak dapat diakses"))
            }

            val children = folder.listFiles()
            val nodes = children.mapNotNull { doc ->
                val name = doc.name ?: return@mapNotNull null
                val rel = if (currentRelPath.isEmpty()) name else "$currentRelPath/$name"
                FileNode(
                    uriString = doc.uri.toString(),
                    name = name,
                    relativePath = rel,
                    isDirectory = doc.isDirectory,
                    size = if (doc.isDirectory) 0L else doc.length(),
                    lastModified = doc.lastModified(),
                    mimeType = doc.type,
                    canRead = doc.canRead(),
                    canWrite = doc.canWrite()
                )
            }.sortedWith(
                compareByDescending<FileNode> { it.isDirectory }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
                    .thenBy { it.name }
            )
            Result.success(nodes)
        } catch (e: Exception) {
            Result.failure(IOException(e.message ?: "Gagal memuat isi folder"))
        }
    }

    suspend fun uploadFiles(
        sourceUris: List<Uri>,
        destFolderUri: Uri,
        isCanceled: () -> Boolean,
        onProgress: suspend (String) -> Unit,
        onConflict: suspend (String) -> FileConflictAction
    ): Result<TransferSummary> = withContext(Dispatchers.IO) {
        val destFolder = DocumentFile.fromTreeUri(context, destFolderUri)
            ?: return@withContext Result.failure(IOException("Folder tujuan tidak ditemukan"))
        if (!destFolder.exists() || !destFolder.isDirectory || !destFolder.canWrite()) {
            return@withContext Result.failure(IOException("Tidak ada izin tulis di folder tujuan"))
        }

        var copied = 0
        var skipped = 0
        var failed = 0
        val warnings = mutableListOf<String>()
        var batchPolicy: FileConflictAction? = null

        for (srcUri in sourceUris) {
            if (isCanceled()) {
                return@withContext Result.success(
                    TransferSummary(copied, skipped, failed, warnings, canceled = true)
                )
            }

            val rawName = queryDisplayName(srcUri)
            if (rawName.isBlank()) {
                failed++
                warnings.add("Sumber tanpa nama dilewati")
                continue
            }

            onProgress(rawName)
            val existingChildren = destFolder.listFiles()
            val existingMatch = existingChildren.firstOrNull { it.name == rawName }

            var targetName = rawName
            var overwriteTarget: DocumentFile? = null

            if (existingMatch != null) {
                val decision = batchPolicy ?: onConflict(rawName)
                when (decision) {
                    FileConflictAction.CANCEL -> {
                        return@withContext Result.success(
                            TransferSummary(copied, skipped, failed, warnings, canceled = true)
                        )
                    }
                    FileConflictAction.SKIP_ALL -> {
                        batchPolicy = FileConflictAction.SKIP_ALL
                        skipped++
                        continue
                    }
                    FileConflictAction.OVERWRITE_ALL -> {
                        batchPolicy = FileConflictAction.OVERWRITE_ALL
                        if (existingMatch.isDirectory) {
                            failed++
                            warnings.add("$rawName bentrok dengan folder existing")
                            continue
                        }
                        overwriteTarget = existingMatch
                    }
                    FileConflictAction.KEEP_BOTH -> {
                        batchPolicy = FileConflictAction.KEEP_BOTH
                        val existingNames = existingChildren.mapNotNull { it.name }.toSet()
                        targetName = generateUniqueName(existingNames, rawName, isDirectory = false)
                    }
                }
            }

            try {
                val mime = context.contentResolver.getType(srcUri) ?: "application/octet-stream"
                val destFile = overwriteTarget ?: destFolder.createFile(mime, targetName)
                if (destFile == null) {
                    failed++
                    warnings.add("Gagal membuat file tujuan: $targetName")
                    continue
                }
                copyUriStream(srcUri, destFile.uri)
                copied++
            } catch (e: Exception) {
                failed++
                warnings.add("$rawName: ${e.message ?: "Gagal menyalin"}")
            }
        }

        Result.success(TransferSummary(copied, skipped, failed, warnings, canceled = false))
    }

    suspend fun uploadFolder(
        sourceTreeUri: Uri,
        destFolderUri: Uri,
        isCanceled: () -> Boolean,
        onProgress: suspend (String) -> Unit,
        onFolderConflict: suspend (String) -> FolderConflictAction,
        onFileConflict: suspend (String) -> FileConflictAction
    ): Result<TransferSummary> = withContext(Dispatchers.IO) {
        if (sourceTreeUri == destFolderUri) {
            return@withContext Result.failure(IOException("Tidak bisa menyalin folder ke dirinya sendiri"))
        }

        val sourceRoot = DocumentFile.fromTreeUri(context, sourceTreeUri)
            ?: return@withContext Result.failure(IOException("Folder sumber tidak dapat dibaca"))
        if (!sourceRoot.exists() || !sourceRoot.isDirectory || !sourceRoot.canRead()) {
            return@withContext Result.failure(IOException("Folder sumber tidak dapat dibaca"))
        }

        val destParent = DocumentFile.fromTreeUri(context, destFolderUri)
            ?: return@withContext Result.failure(IOException("Folder tujuan tidak ditemukan"))
        if (!destParent.exists() || !destParent.isDirectory || !destParent.canWrite()) {
            return@withContext Result.failure(IOException("Tidak ada izin tulis di folder tujuan"))
        }

        val sourceName = sourceRoot.name?.takeIf { it.isNotBlank() } ?: "uploaded_folder"
        val existingChildren = destParent.listFiles()
        val existingMatch = existingChildren.firstOrNull { it.name == sourceName }

        val targetRoot: DocumentFile
        if (existingMatch != null) {
            when (onFolderConflict(sourceName)) {
                FolderConflictAction.CANCEL -> {
                    return@withContext Result.success(
                        TransferSummary(0, 0, 0, emptyList(), canceled = true)
                    )
                }
                FolderConflictAction.SKIP -> {
                    return@withContext Result.success(
                        TransferSummary(0, 1, 0, emptyList(), canceled = false)
                    )
                }
                FolderConflictAction.OVERWRITE_FOLDER -> {
                    if (!deleteDocumentRecursive(existingMatch)) {
                        return@withContext Result.failure(IOException("Gagal menghapus folder lama untuk ditimpa"))
                    }
                    targetRoot = destParent.createDirectory(sourceName)
                        ?: return@withContext Result.failure(IOException("Gagal membuat folder tujuan"))
                }
                FolderConflictAction.KEEP_BOTH -> {
                    val existingNames = existingChildren.mapNotNull { it.name }.toSet()
                    val uniqueName = generateUniqueName(existingNames, sourceName, isDirectory = true)
                    targetRoot = destParent.createDirectory(uniqueName)
                        ?: return@withContext Result.failure(IOException("Gagal membuat folder tujuan"))
                }
                FolderConflictAction.MERGE -> {
                    if (!existingMatch.isDirectory) {
                        return@withContext Result.failure(IOException("Target bernama sama adalah file, tidak bisa di-merge"))
                    }
                    targetRoot = existingMatch
                }
            }
        } else {
            targetRoot = destParent.createDirectory(sourceName)
                ?: return@withContext Result.failure(IOException("Gagal membuat folder tujuan"))
        }

        val stats = MutableTransferStats()
        copyFolderRecursive(
            srcDir = sourceRoot,
            dstDir = targetRoot,
            relPrefix = sourceName,
            stats = stats,
            isCanceled = isCanceled,
            onProgress = onProgress,
            onFileConflict = onFileConflict
        )

        Result.success(
            TransferSummary(
                copied = stats.copied,
                skipped = stats.skipped,
                failed = stats.failed,
                warnings = stats.warnings,
                canceled = stats.canceled
            )
        )
    }

    private class MutableTransferStats {
        var copied = 0
        var skipped = 0
        var failed = 0
        var canceled = false
        var fileConflictPolicy: FileConflictAction? = null
        val warnings = mutableListOf<String>()
    }

    private suspend fun copyFolderRecursive(
        srcDir: DocumentFile,
        dstDir: DocumentFile,
        relPrefix: String,
        stats: MutableTransferStats,
        isCanceled: () -> Boolean,
        onProgress: suspend (String) -> Unit,
        onFileConflict: suspend (String) -> FileConflictAction
    ) {
        if (isCanceled()) {
            stats.canceled = true
            return
        }

        val srcChildren = try {
            srcDir.listFiles()
        } catch (e: Exception) {
            stats.failed++
            stats.warnings.add("$relPrefix: gagal membaca isi folder")
            return
        }

        val dstChildren = dstDir.listFiles()

        for (child in srcChildren) {
            if (isCanceled()) {
                stats.canceled = true
                return
            }

            val name = child.name ?: continue
            val childRel = "$relPrefix/$name"

            if (isVirtualDocument(child.uri)) {
                stats.skipped++
                stats.warnings.add("Virtual/link dilewati: $childRel")
                continue
            }

            if (child.isDirectory) {
                val existingSub = dstChildren.firstOrNull { it.name == name && it.isDirectory }
                val targetSub = existingSub ?: dstDir.createDirectory(name)
                if (targetSub == null) {
                    stats.failed++
                    stats.warnings.add("Gagal membuat subfolder: $childRel")
                    continue
                }
                copyFolderRecursive(
                    srcDir = child,
                    dstDir = targetSub,
                    relPrefix = childRel,
                    stats = stats,
                    isCanceled = isCanceled,
                    onProgress = onProgress,
                    onFileConflict = onFileConflict
                )
            } else {
                onProgress(childRel)
                val existingFile = dstChildren.firstOrNull { it.name == name }
                var targetName = name
                var overwriteFile: DocumentFile? = null

                if (existingFile != null) {
                    val decision = stats.fileConflictPolicy ?: onFileConflict(childRel)
                    when (decision) {
                        FileConflictAction.CANCEL -> {
                            stats.canceled = true
                            return
                        }
                        FileConflictAction.SKIP_ALL -> {
                            stats.fileConflictPolicy = FileConflictAction.SKIP_ALL
                            stats.skipped++
                            continue
                        }
                        FileConflictAction.OVERWRITE_ALL -> {
                            stats.fileConflictPolicy = FileConflictAction.OVERWRITE_ALL
                            if (existingFile.isDirectory) {
                                stats.failed++
                                stats.warnings.add("$childRel bentrok dengan folder")
                                continue
                            }
                            overwriteFile = existingFile
                        }
                        FileConflictAction.KEEP_BOTH -> {
                            stats.fileConflictPolicy = FileConflictAction.KEEP_BOTH
                            val names = dstDir.listFiles().mapNotNull { it.name }.toSet()
                            targetName = generateUniqueName(names, name, isDirectory = false)
                        }
                    }
                }

                try {
                    val mime = child.type ?: "application/octet-stream"
                    val outDoc = overwriteFile ?: dstDir.createFile(mime, targetName)
                    if (outDoc == null) {
                        stats.failed++
                        stats.warnings.add("Gagal membuat file: $childRel")
                        continue
                    }
                    copyUriStream(child.uri, outDoc.uri)
                    stats.copied++
                } catch (e: Exception) {
                    stats.failed++
                    stats.warnings.add("$childRel: ${e.message ?: "gagal salin"}")
                }
            }
        }
    }

    suspend fun renameNode(
        repoRootUri: Uri,
        parentUri: Uri,
        itemUri: Uri,
        newName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (itemUri == repoRootUri) {
            return@withContext Result.failure(IllegalArgumentException("Repo root tidak boleh di-rename"))
        }
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." || trimmed.contains('/')) {
            return@withContext Result.failure(IllegalArgumentException("Nama tidak valid"))
        }

        val parent = DocumentFile.fromTreeUri(context, parentUri)
            ?: return@withContext Result.failure(IOException("Parent folder tidak ditemukan"))
        if (!parent.canWrite()) {
            return@withContext Result.failure(IOException("Tidak ada izin rename"))
        }

        val item = DocumentFile.fromTreeUri(context, itemUri)
            ?: DocumentFile.fromSingleUri(context, itemUri)
            ?: return@withContext Result.failure(IOException("Item sudah tidak ada"))
        if (!item.exists()) {
            return@withContext Result.failure(IOException("Item sudah hilang, silakan refresh"))
        }
        if (item.name == trimmed) {
            return@withContext Result.failure(IllegalArgumentException("Nama baru sama dengan nama lama"))
        }

        val duplicate = parent.listFiles().any { it.name == trimmed }
        if (duplicate) {
            return@withContext Result.failure(IllegalArgumentException("Nama sudah ada di folder ini"))
        }

        return@withContext try {
            val newUri = DocumentsContract.renameDocument(context.contentResolver, item.uri, trimmed)
            if (newUri != null) Result.success(Unit)
            else Result.failure(IOException("Sistem menolak rename (nama tidak valid atau konflik)"))
        } catch (e: Exception) {
            Result.failure(IOException(e.message ?: "Gagal melakukan rename"))
        }
    }

    suspend fun deleteNode(
        repoRootUri: Uri,
        itemUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (itemUri == repoRootUri) {
            return@withContext Result.failure(IllegalArgumentException("Repo root tidak boleh dihapus"))
        }
        val item = DocumentFile.fromTreeUri(context, itemUri)
            ?: DocumentFile.fromSingleUri(context, itemUri)
            ?: return@withContext Result.failure(IOException("Item tidak ditemukan"))

        if (!item.exists()) {
            return@withContext Result.failure(IOException("Item sudah tidak ada"))
        }

        val allDeleted = deleteDocumentRecursive(item)
        return@withContext if (allDeleted) {
            Result.success(Unit)
        } else {
            Result.failure(IOException("Sebagian atau seluruh item gagal dihapus"))
        }
    }

    private fun deleteDocumentRecursive(doc: DocumentFile): Boolean {
        var success = true
        if (doc.isDirectory) {
            for (child in doc.listFiles()) {
                if (!deleteDocumentRecursive(child)) {
                    success = false
                }
            }
        }
        if (!doc.delete()) {
            success = false
        }
        return success
    }

    suspend fun readTextFile(fileUri: Uri): Result<Pair<String, FileMeta>> = withContext(Dispatchers.IO) {
        try {
            val doc = DocumentFile.fromSingleUri(context, fileUri)
                ?: return@withContext Result.failure(IOException("File tidak ditemukan"))
            if (!doc.exists() || !doc.canRead()) {
                return@withContext Result.failure(IOException("File tidak bisa dibaca"))
            }
            val meta = FileMeta(lastModified = doc.lastModified(), size = doc.length())
            val content = context.contentResolver.openInputStream(fileUri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: return@withContext Result.failure(IOException("File tidak bisa dibaca"))
            Result.success(content to meta)
        } catch (e: Exception) {
            Result.failure(IOException(e.message ?: "Gagal membaca file"))
        }
    }

    suspend fun checkExternalConflict(
        fileUri: Uri,
        baseLastModified: Long,
        baseSize: Long
    ): ConflictCheckResult = withContext(Dispatchers.IO) {
        val doc = DocumentFile.fromSingleUri(context, fileUri)
            ?: return@withContext ConflictCheckResult.DeletedExternally
        if (!doc.exists()) {
            return@withContext ConflictCheckResult.DeletedExternally
        }
        val currentMod = doc.lastModified()
        val currentSize = doc.length()
        if (currentMod != baseLastModified || currentSize != baseSize) {
            ConflictCheckResult.ModifiedExternally(currentMod, currentSize)
        } else {
            ConflictCheckResult.Clean
        }
    }

    suspend fun writeTextFile(fileUri: Uri, content: String): Result<FileMeta> = withContext(Dispatchers.IO) {
        try {
            val bytes = content.toByteArray(Charsets.UTF_8)
            context.contentResolver.openOutputStream(fileUri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext Result.failure(IOException("Gagal membuka stream tulis"))

            val refreshed = DocumentFile.fromSingleUri(context, fileUri)
            val meta = FileMeta(
                lastModified = refreshed?.lastModified() ?: System.currentTimeMillis(),
                size = refreshed?.length() ?: bytes.size.toLong()
            )
            Result.success(meta)
        } catch (e: Exception) {
            Result.failure(IOException(e.message ?: "Gagal menulis file"))
        }
    }

    private fun copyUriStream(src: Uri, dst: Uri) {
        context.contentResolver.openInputStream(src)?.use { input ->
            context.contentResolver.openOutputStream(dst, "wt")?.use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            } ?: throw IOException("Tidak dapat membuka file tujuan")
        } ?: throw IOException("File sumber tidak bisa dibaca")
    }

    private fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: ""
    }

    private fun generateUniqueName(existingNames: Set<String>, original: String, isDirectory: Boolean): String {
        if (original !in existingNames) return original
        val dotIdx = if (!isDirectory) original.lastIndexOf('.') else -1
        val base = if (dotIdx > 0) original.substring(0, dotIdx) else original
        val ext = if (dotIdx > 0) original.substring(dotIdx) else ""
        var counter = 1
        while (true) {
            val candidate = "$base ($counter)$ext"
            if (candidate !in existingNames) return candidate
            counter++
        }
    }

    private fun isVirtualDocument(uri: Uri): Boolean {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_FLAGS),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val flags = cursor.getInt(0)
                    (flags and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT) != 0
                } else false
            } ?: false
        } catch (_: Exception) {
            false
        }
    }
}
