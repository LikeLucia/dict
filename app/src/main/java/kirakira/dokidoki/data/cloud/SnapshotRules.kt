package kirakira.dokidoki.data.cloud

import java.util.Locale

/** Source/configuration snapshots, not live Rime databases or deployment output. */
object SnapshotRules {
    private val excludedDirectories = setOf(
        ".git", ".github", ".gradle", ".idea", "build", "sync", "log", "logs", "cache", ".cache", "tmp", "temp",
    )
    private val compiledSuffixes = listOf(".table.bin", ".prism.bin", ".reverse.bin")

    fun accepts(relativePath: String): Boolean {
        val path = try {
            SafePackage.safeRelativePath(relativePath)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val parts = path.lowercase(Locale.ROOT).split('/')
        if (parts.any { it in excludedDirectories || it.endsWith(".userdb") }) return false
        val name = parts.last()
        if (name in setOf("installation.yaml", "user.yaml", ".ds_store", "thumbs.db")) return false
        if (name.endsWith(".log") || ".log." in name || name.endsWith(".lock") ||
            name.endsWith(".tmp") || name.endsWith(".swp") || name.endsWith(".bak") || compiledSuffixes.any(name::endsWith)) return false
        // Text exports (*.userdb.txt) are portable user dictionaries and MUST remain included.
        if (name.endsWith(".userdb.kct") || name.endsWith(".userdb.rdb") || name.endsWith(".userdb.kct.old")) return false
        return true
    }
}
