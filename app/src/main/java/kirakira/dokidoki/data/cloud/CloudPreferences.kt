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
    val downloadRepository: String = "",
    val downloadRef: String = "main",
    val downloadPath: String = "scheme",
    val releaseTag: String = "scheme-latest",
    val customUrl: String = "",
    val fileName: String = "download.zip",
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

    fun load(): Saved {
        if (!file.baseFile.exists()) return Saved(CloudProfile(), "")
        val json = file.openRead().bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
        val profile = CloudProfile(
            repository = json.optString("repository"), branch = json.optString("branch"),
            directory = json.optString("directory", "scheme"), sourceTree = json.optString("sourceTree"),
            targetTree = json.optString("targetTree"), downloadRepository = json.optString("downloadRepository"),
            downloadRef = json.optString("downloadRef", "main"), downloadPath = json.optString("downloadPath", "scheme"),
            releaseTag = json.optString("releaseTag", "scheme-latest"), customUrl = json.optString("customUrl"),
            fileName = json.optString("fileName", "download.zip"), lastTarget = json.optString("lastTarget"),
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
            return Saved(profile, "", "Token无法解密，请清除并重新设置；连接配置和方案文件已保留")
        }
    }

    fun save(profile: CloudProfile, token: String) {
        val json = JSONObject().apply {
            put("repository", profile.repository); put("branch", profile.branch); put("directory", profile.directory)
            put("sourceTree", profile.sourceTree); put("targetTree", profile.targetTree)
            put("downloadRepository", profile.downloadRepository); put("downloadRef", profile.downloadRef)
            put("downloadPath", profile.downloadPath); put("releaseTag", profile.releaseTag)
            put("customUrl", profile.customUrl); put("fileName", profile.fileName)
            put("lastTarget", profile.lastTarget); put("lastCommit", profile.lastCommit)
        }
        if (token.isNotEmpty()) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            json.put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            json.put("token", Base64.encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
        }
        val output = file.startWrite()
        try {
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    fun clearTokenKey() {
        // Called only after an explicit token-clear has safely persisted the profile without a token.
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
    }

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
