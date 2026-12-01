package com.rantingpohon.localrepo.data

import android.content.Context
import android.net.Uri
import com.rantingpohon.localrepo.model.RepoRef
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class RepoStore(context: Context) {

    private val storeFile = File(context.filesDir, "repos_v1.json")

    @Synchronized
    fun getAll(): List<RepoRef> {
        if (!storeFile.exists()) return emptyList()
        return try {
            val raw = storeFile.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            val list = ArrayList<RepoRef>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    RepoRef(
                        id = obj.getString("id"),
                        treeUriString = obj.getString("treeUriString"),
                        displayName = obj.getString("displayName"),
                        isPersistent = obj.optBoolean("isPersistent", true),
                        addedAt = obj.optLong("addedAt", 0L),
                        lastOpenedAt = obj.optLong("lastOpenedAt", 0L)
                    )
                )
            }
            list.sortedByDescending { it.lastOpenedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun addOrUpdate(treeUri: Uri, displayName: String, isPersistent: Boolean): Pair<RepoRef, Boolean> {
        val normalized = treeUri.toString()
        val current = getAll().toMutableList()
        val now = System.currentTimeMillis()
        val existingIdx = current.indexOfFirst { it.treeUriString == normalized }
        return if (existingIdx >= 0) {
            val existing = current[existingIdx]
            val updated = existing.copy(
                displayName = displayName.ifBlank { existing.displayName },
                isPersistent = isPersistent,
                lastOpenedAt = now
            )
            current[existingIdx] = updated
            saveAll(current)
            updated to false
        } else {
            val created = RepoRef(
                id = UUID.randomUUID().toString(),
                treeUriString = normalized,
                displayName = displayName.ifBlank { "repository" },
                isPersistent = isPersistent,
                addedAt = now,
                lastOpenedAt = now
            )
            current.add(0, created)
            saveAll(current)
            created to true
        }
    }

    @Synchronized
    fun touchLastOpened(id: String) {
        val current = getAll().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) {
            current[idx] = current[idx].copy(lastOpenedAt = System.currentTimeMillis())
            saveAll(current)
        }
    }

    @Synchronized
    fun removeReference(id: String): RepoRef? {
        val current = getAll().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val removed = current.removeAt(idx)
        saveAll(current)
        return removed
    }

    private fun saveAll(repos: List<RepoRef>) {
        val arr = JSONArray()
        repos.forEach { repo ->
            val obj = JSONObject().apply {
                put("id", repo.id)
                put("treeUriString", repo.treeUriString)
                put("displayName", repo.displayName)
                put("isPersistent", repo.isPersistent)
                put("addedAt", repo.addedAt)
                put("lastOpenedAt", repo.lastOpenedAt)
            }
            arr.put(obj)
        }
        storeFile.writeText(arr.toString(2), Charsets.UTF_8)
    }
}
