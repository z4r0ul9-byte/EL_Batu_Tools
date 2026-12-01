package com.rantingpohon.localrepo.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.rantingpohon.localrepo.databinding.ItemDiffLineBinding
import com.rantingpohon.localrepo.model.DiffLine
import com.rantingpohon.localrepo.model.DiffOp

class DiffAdapter : RecyclerView.Adapter<DiffAdapter.DiffViewHolder>() {

    private val lines = mutableListOf<DiffLine>()

    fun submitList(newLines: List<DiffLine>) {
        lines.clear()
        lines.addAll(newLines)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DiffViewHolder {
        val binding = ItemDiffLineBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return DiffViewHolder(binding)
    }

    override fun onBindViewHolder(holder: DiffViewHolder, position: Int) {
        holder.bind(lines[position])
    }

    override fun getItemCount(): Int = lines.size

    class DiffViewHolder(private val binding: ItemDiffLineBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(line: DiffLine) {
            val oldStr = line.oldLineNum?.toString()?.padStart(4, ' ') ?: "    "
            val newStr = line.newLineNum?.toString()?.padStart(4, ' ') ?: "    "
            val marker = when (line.op) {
                DiffOp.DELETE -> "-"
                DiffOp.INSERT -> "+"
                DiffOp.EQUAL -> " "
            }
            binding.tvGutter.text = "$oldStr $newStr $marker"
            binding.tvCodeLine.text = line.text

            when (line.op) {
                DiffOp.DELETE -> {
                    binding.root.setBackgroundColor(Color.parseColor("#3D1F24"))
                    binding.tvCodeLine.setTextColor(Color.parseColor("#FFA198"))
                }
                DiffOp.INSERT -> {
                    binding.root.setBackgroundColor(Color.parseColor("#1B3826"))
                    binding.tvCodeLine.setTextColor(Color.parseColor("#7EE787"))
                }
                DiffOp.EQUAL -> {
                    binding.root.setBackgroundColor(Color.TRANSPARENT)
                    binding.tvCodeLine.setTextColor(Color.parseColor("#C9D1D9"))
                }
            }
        }
    }
}
