package kirakira.dokidoki.data.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Cloud profiles and credentials never enter the ordinary processing/session export. */
data class CloudProfile(
    val repository: String = "",
    val branch: String = "",
    val directory: String = "scheme",
    val sourceTree: String = "",
    val targetTree: String = "",
    val downloadUrl: String = "",
    val downloadTasks: List<DownloadTask> = emptyList(),
    val legacyDownload: String = "",
    val fileName: String = "",
    val lastTarget: String = "",
    val lastCommit: String = "",
) {
    fun location() = GitHubLocation(repository.trim(), branch.trim(), directory.trim())
    fun targetKey() = listOf(repository.trim().lowercase(java.util.Locale.ROOT), branch.trim(), directory.trim(), sourceTree).joinToString("\n")
}

internal class CloudPreferences(context: Context) {
    // noBackupFilesDir is excluded from Android cloud/device-transfer backup, even with allowBackup=true.
    private val file = AtomicFile(File(context.noBackupFilesDir, "cloud-profile-v1.json"))
    private val alias = "kirakira.cloud.token.v1"

    data class Saved(val profile: CloudProfile, val token: String, val error: String? = null)

    // AtomicFile.openRead may discard .new; all instances must share the read/write lock.
    fun load(): Saved = synchronized(storageLock) { loadLocked() }
    fun save(profile: CloudProfile, token: String) = synchronized(storageLock) { saveLocked(profile, token) }

    private fun loadLocked(): Saved {
        if (!file.baseFile.exists()) return Saved(CloudProfile(), "")
        val json = file.openRead().bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        val download = DownloadProfileMigration.read(json)
        val profile = CloudProfile(
            repository = json.optString("repository"), branch = json.optString("branch"),
            directory = json.optString("directory", "scheme"), sourceTree = json.optString("sourceTree"),
            targetTree = json.optString("targetTree"),
            downloadUrl = download.url, legacyDownload = download.legacy, fileName = download.fileName,
            downloadTasks = DownloadTasks.read(json, download.url, download.fileName),
            lastTarget = json.optString("lastTarget"),
            lastCommit = json.optString("lastCommit"),
        )
        val encrypted = json.optString("token")
        if (encrypted.isEmpty()) return Saved(profile, "")
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(json.getString("iv"), Base64.NO_WRAP)))
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            val token = String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), Charsets.UTF_8)
            return Saved(profile, token)
        } catch (_: Exception) {
            // Keep the profile; do not silently turn an unreadable credential into a valid login.
            return Saved(profile, "", "Token无法解密，请重新输入；原凭据和方案文件已保留")
        }
    }

    private fun saveLocked(profile: CloudProfile, token: String) {
        val json = JSONObject().apply {
            put("repository", profile.repository); put("branch", profile.branch); put("directory", profile.directory)
            put("sourceTree", profile.sourceTree); put("targetTree", profile.targetTree)
            put("downloadUrl", profile.downloadUrl); put("fileName", profile.fileName)
            put("legacyDownload", profile.legacyDownload)
            put("downloadTasks", DownloadTasks.json(profile.downloadTasks))
            put("lastTarget", profile.lastTarget); put("lastCommit", profile.lastCommit)
        }
        if (token.isNotEmpty()) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            json.put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            json.put("token", Base64.encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
        }
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
            // finishWrite logs rename/sync errors instead of throwing; verify publication before acknowledging it.
            if (!file.baseFile.isFile || !file.baseFile.readBytes().contentEquals(bytes)) {
                throw CloudException("自动保存未完成，请检查应用存储后重试")
            }
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
        // Publication and key removal share the same lock, so a newer credential cannot lose its key.
        if (token.isEmpty()) clearTokenKey()
    }

    private fun clearTokenKey() {
        // Called only after an explicit token-clear has safely persisted the profile without a token.
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
    }

    private companion object { val storageLock = Any() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
}
