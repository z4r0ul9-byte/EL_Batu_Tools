package com.rantingpohon.localrepo.diff

import com.rantingpohon.localrepo.model.DiffLine
import com.rantingpohon.localrepo.model.DiffOp

object LineDiffEngine {

    private const val MAX_DP_CELLS = 2_500_000

    fun computeDiff(baseText: String, workingText: String): List<DiffLine> {
        val oldLines = if (baseText.isEmpty()) emptyList() else baseText.split('\n')
        val newLines = if (workingText.isEmpty()) emptyList() else workingText.split('\n')

        var prefix = 0
        while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) {
            prefix++
        }

        var oldEnd = oldLines.size - 1
        var newEnd = newLines.size - 1
        while (oldEnd >= prefix && newEnd >= prefix && oldLines[oldEnd] == newLines[newEnd]) {
            oldEnd--
            newEnd--
        }

        val result = ArrayList<DiffLine>(maxOf(oldLines.size, newLines.size) + 16)

        for (i in 0 until prefix) {
            result.add(DiffLine(DiffOp.EQUAL, i + 1, i + 1, oldLines[i]))
        }

        val midOld = oldLines.subList(prefix, oldEnd + 1)
        val midNew = newLines.subList(prefix, newEnd + 1)

        if (midOld.isEmpty()) {
            for (j in midNew.indices) {
                result.add(DiffLine(DiffOp.INSERT, null, prefix + j + 1, midNew[j]))
            }
        } else if (midNew.isEmpty()) {
            for (i in midOld.indices) {
                result.add(DiffLine(DiffOp.DELETE, prefix + i + 1, null, midOld[i]))
            }
        } else if (midOld.size.toLong() * midNew.size.toLong() <= MAX_DP_CELLS) {
            computeLcsMid(midOld, midNew, prefix, result)
        } else {
            for (i in midOld.indices) {
                result.add(DiffLine(DiffOp.DELETE, prefix + i + 1, null, midOld[i]))
            }
            for (j in midNew.indices) {
                result.add(DiffLine(DiffOp.INSERT, null, prefix + j + 1, midNew[j]))
            }
        }

        val suffixCount = oldLines.size - 1 - oldEnd
        for (k in 0 until suffixCount) {
            val oldIdx = oldEnd + 1 + k
            val newIdx = newEnd + 1 + k
            result.add(DiffLine(DiffOp.EQUAL, oldIdx + 1, newIdx + 1, oldLines[oldIdx]))
        }

        return result
    }

    private fun computeLcsMid(
        oldMid: List<String>,
        newMid: List<String>,
        offset: Int,
        out: MutableList<DiffLine>
    ) {
        val n = oldMid.size
        val m = newMid.size
        val dp = Array(n + 1) { IntArray(m + 1) }

        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (oldMid[i] == newMid[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        var i = 0
        var j = 0
        while (i < n && j < m) {
            if (oldMid[i] == newMid[j]) {
                out.add(DiffLine(DiffOp.EQUAL, offset + i + 1, offset + j + 1, oldMid[i]))
                i++
                j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                out.add(DiffLine(DiffOp.DELETE, offset + i + 1, null, oldMid[i]))
                i++
            } else {
                out.add(DiffLine(DiffOp.INSERT, null, offset + j + 1, newMid[j]))
                j++
            }
        }
        while (i < n) {
            out.add(DiffLine(DiffOp.DELETE, offset + i + 1, null, oldMid[i]))
            i++
        }
        while (j < m) {
            out.add(DiffLine(DiffOp.INSERT, null, offset + j + 1, newMid[j]))
            j++
        }
    }
}
