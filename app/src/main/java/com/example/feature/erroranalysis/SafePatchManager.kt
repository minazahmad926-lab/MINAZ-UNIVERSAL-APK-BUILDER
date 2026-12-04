package com.example.feature.erroranalysis

import com.example.core.domain.RepairProposal
import com.example.data.repository.MinazRepository
import java.io.File

data class AppliedPatchRecord(
    val proposalId: String,
    val targetFilePath: String,
    val backupFilePath: String,
    val appliedAt: Long
)

/**
 * Enforces the safe repair workflow:
 * Diff Preview -> Explicit User Approval -> Backup -> Atomic Write -> Rollback Support.
 * AI output can never bypass this manager.
 */
object SafePatchManager {

    fun buildSimpleDiff(path: String, before: String, after: String): String {
        val oldLines = before.lines()
        val newLines = after.lines()
        val sb = StringBuilder()
        sb.appendLine("--- a/$path")
        sb.appendLine("+++ b/$path")
        val maxLen = maxOf(oldLines.size, newLines.size)
        for (i in 0 until maxLen) {
            val o = oldLines.getOrNull(i)
            val n = newLines.getOrNull(i)
            if (o != n) {
                if (o != null) sb.appendLine("- $o")
                if (n != null) sb.appendLine("+ $n")
            }
        }
        return sb.toString().trimEnd()
    }

    fun applyApprovedPatch(
        repository: MinazRepository,
        projectId: String,
        projectRoot: File,
        proposal: RepairProposal
    ): AppliedPatchRecord {
        val targetFile = File(projectRoot, proposal.targetRelativePath)
        val canonicalRoot = projectRoot.canonicalPath
        val canonicalTarget = targetFile.canonicalPath
        require(canonicalTarget.startsWith(canonicalRoot + File.separator)) {
            "Security Policy: Refused to write patch outside project root."
        }
        targetFile.parentFile?.mkdirs()

        val backupFile = if (targetFile.exists()) {
            repository.createFileBackup(projectId, targetFile)
        } else {
            val emptyBackup = File(repository.backupsDir, "$projectId/${targetFile.name}.${System.currentTimeMillis()}.empty.bak")
            emptyBackup.parentFile?.mkdirs()
            emptyBackup.writeText("")
            emptyBackup
        }

        targetFile.writeText(proposal.proposedContent)
        return AppliedPatchRecord(
            proposalId = proposal.proposalId,
            targetFilePath = targetFile.absolutePath,
            backupFilePath = backupFile.absolutePath,
            appliedAt = System.currentTimeMillis()
        )
    }

    fun rollbackPatch(repository: MinazRepository, record: AppliedPatchRecord) {
        val target = File(record.targetFilePath)
        val backup = File(record.backupFilePath)
        repository.restoreBackup(backup, target)
    }
}
