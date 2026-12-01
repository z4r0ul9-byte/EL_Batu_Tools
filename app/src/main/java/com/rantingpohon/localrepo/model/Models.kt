package com.rantingpohon.localrepo.model

data class RepoRef(
    val id: String,
    val treeUriString: String,
    val displayName: String,
    val isPersistent: Boolean,
    val addedAt: Long,
    val lastOpenedAt: Long
)

enum class RepoAccessStatus {
    READY,
    TEMP_SESSION_ONLY,
    PERMISSION_LOST,
    UNAVAILABLE
}

data class RepoUiItem(
    val ref: RepoRef,
    val status: RepoAccessStatus,
    val canWrite: Boolean
)

data class FileNode(
    val uriString: String,
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val mimeType: String?,
    val canRead: Boolean,
    val canWrite: Boolean
)

data class BreadcrumbSegment(
    val name: String,
    val folderUriString: String,
    val relativePath: String
)

enum class FileConflictAction {
    OVERWRITE_ALL,
    KEEP_BOTH,
    SKIP_ALL,
    CANCEL
}

enum class FolderConflictAction {
    MERGE,
    OVERWRITE_FOLDER,
    KEEP_BOTH,
    SKIP,
    CANCEL
}

data class TransferSummary(
    val copied: Int,
    val skipped: Int,
    val failed: Int,
    val warnings: List<String>,
    val canceled: Boolean
)

data class FileMeta(
    val lastModified: Long,
    val size: Long
)

sealed class ConflictCheckResult {
    data object Clean : ConflictCheckResult()
    data object DeletedExternally : ConflictCheckResult()
    data class ModifiedExternally(val diskLastModified: Long, val diskSize: Long) : ConflictCheckResult()
}

enum class DiffOp {
    EQUAL,
    DELETE,
    INSERT
}

data class DiffLine(
    val op: DiffOp,
    val oldLineNum: Int?,
    val newLineNum: Int?,
    val text: String
)
