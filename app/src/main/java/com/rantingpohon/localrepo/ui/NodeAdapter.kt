package com.rantingpohon.localrepo.ui

import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.RecyclerView
import com.rantingpohon.localrepo.R
import com.rantingpohon.localrepo.databinding.ItemNodeBinding
import com.rantingpohon.localrepo.model.FileNode
import java.util.Date

class NodeAdapter(
    private val onNodeClick: (FileNode) -> Unit,
    private val onRenameClick: (FileNode) -> Unit,
    private val onDeleteClick: (FileNode) -> Unit
) : RecyclerView.Adapter<NodeAdapter.NodeViewHolder>() {

    private val items = mutableListOf<FileNode>()
    private var parentWritable: Boolean = false

    fun submitList(newItems: List<FileNode>, canWriteInFolder: Boolean) {
        items.clear()
        items.addAll(newItems)
        parentWritable = canWriteInFolder
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NodeViewHolder {
        val binding = ItemNodeBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return NodeViewHolder(binding)
    }

    override fun onBindViewHolder(holder: NodeViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class NodeViewHolder(private val binding: ItemNodeBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(node: FileNode) {
            val ctx = binding.root.context
            binding.ivIcon.setImageResource(
                if (node.isDirectory) R.drawable.ic_folder else R.drawable.ic_file
            )
            binding.tvNodeName.text = node.name

            val dateStr = if (node.lastModified > 0L) {
                DateFormat.format("dd MMM yyyy HH:mm", Date(node.lastModified)).toString()
            } else "-"

            binding.tvNodeMeta.text = if (node.isDirectory) {
                "Folder • $dateStr"
            } else {
                val sizeStr = Formatter.formatShortFileSize(ctx, node.size)
                val roBadge = if (!node.canWrite) " • Read-Only" else ""
                "$sizeStr • $dateStr$roBadge"
            }

            binding.root.setOnClickListener { onNodeClick(node) }

            if (parentWritable) {
                binding.btnMore.visibility = View.VISIBLE
                binding.btnMore.setOnClickListener { anchor ->
                    val popup = PopupMenu(ctx, anchor)
                    popup.menu.add(0, 1, 0, "Rename")
                    popup.menu.add(0, 2, 1, "Delete")
                    popup.setOnMenuItemClickListener { menuItem ->
                        when (menuItem.itemId) {
                            1 -> {
                                onRenameClick(node)
                                true
                            }
                            2 -> {
                                onDeleteClick(node)
                                true
                            }
                            else -> false
                        }
                    }
                    popup.show()
                }
            } else {
                binding.btnMore.visibility = View.GONE
            }
        }
    }
}
