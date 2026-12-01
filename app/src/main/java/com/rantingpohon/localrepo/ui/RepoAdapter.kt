package com.rantingpohon.localrepo.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.rantingpohon.localrepo.databinding.ItemRepoBinding
import com.rantingpohon.localrepo.model.RepoAccessStatus
import com.rantingpohon.localrepo.model.RepoUiItem

class RepoAdapter(
    private val onOpenClick: (RepoUiItem) -> Unit,
    private val onRemoveRefClick: (RepoUiItem) -> Unit
) : RecyclerView.Adapter<RepoAdapter.RepoViewHolder>() {

    private val items = mutableListOf<RepoUiItem>()

    fun submitList(newItems: List<RepoUiItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RepoViewHolder {
        val binding = ItemRepoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RepoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RepoViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class RepoViewHolder(private val binding: ItemRepoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: RepoUiItem) {
            binding.tvRepoName.text = item.ref.displayName
            binding.tvRepoStatus.text = when (item.status) {
                RepoAccessStatus.READY -> if (item.canWrite) "Local Repo • Read/Write" else "Local Repo • Read-Only"
                RepoAccessStatus.TEMP_SESSION_ONLY -> "Akses Sementara (Buka ulang jika restart)"
                RepoAccessStatus.PERMISSION_LOST -> "Izin Hilang • Tap untuk buka ulang"
                RepoAccessStatus.UNAVAILABLE -> "Folder Tidak Ditemukan • Tap untuk buka ulang"
            }
            binding.root.setOnClickListener { onOpenClick(item) }
            binding.btnRemoveRef.setOnClickListener { onRemoveRefClick(item) }
        }
    }
}
