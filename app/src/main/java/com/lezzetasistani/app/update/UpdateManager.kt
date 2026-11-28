package com.lezzetasistani.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lezzetasistani.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("name") val releaseName: String = "",
    @SerialName("body") val body: String = "",
    @SerialName("prerelease") val prerelease: Boolean = false,
    @SerialName("draft") val draft: Boolean = false,
    @SerialName("assets") val assets: List<GitHubAsset> = emptyList()
)

@Serializable
data class GitHubAsset(
    @SerialName("name") val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    @SerialName("size") val size: Long = 0L
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpdateAvailable(
        val newVersion: String,
        val releaseNotes: String,
        val downloadUrl: String,
        val assetSizeBytes: Long = 0L
    ) : UpdateState

    data class Downloading(
        val progress: Float?,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState

    data class InstallPermissionRequired(val apkFile: File) : UpdateState
    data class ReadyToInstall(val apkFile: File) : UpdateState
    data class Error(
        val message: String,
        val retryDownloadUrl: String? = null
    ) : UpdateState
}

class UpdateManager(
    private val repoOwner: String = "mczarali",
    private val repoName: String = "LezzetAsistan"
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    suspend fun checkForUpdates(skippedVersion: String? = null) = withContext(Dispatchers.IO) {
        if (_updateState.value is UpdateState.Downloading ||
            _updateState.value is UpdateState.ReadyToInstall ||
            _updateState.value is UpdateState.InstallPermissionRequired
        ) {
            return@withContext
        }
        _updateState.value = UpdateState.Checking
        try {
            val url = "https://api.github.com/repos/$repoOwner/$repoName/releases/latest"
            val request = Request.Builder()
                .url(url)
                .addHeader("Accept", "application/vnd.github.v3+json")
                .addHeader("User-Agent", "LezzetAsistan/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    _updateState.value = UpdateState.Idle
                    return@withContext
                }

                val body = response.body.string()
                if (body.isBlank()) {
                    _updateState.value = UpdateState.Idle
                    return@withContext
                }

                val release = json.decodeFromString<GitHubRelease>(body)
                if (release.draft || release.prerelease) {
                    _updateState.value = UpdateState.Idle
                    return@withContext
                }

                val cleanTag = release.tagName.removePrefix("v").removePrefix("V").trim()
                if (!skippedVersion.isNullOrBlank() && cleanTag == skippedVersion.trim()) {
                    _updateState.value = UpdateState.Idle
                    return@withContext
                }

                val currentVersion = BuildConfig.VERSION_NAME.trim()
                if (isNewerVersion(currentVersion = currentVersion, latestVersion = cleanTag)) {
                    val apkAsset = release.assets.find { it.name.endsWith(".apk", ignoreCase = true) }
                    val downloadUrl = apkAsset?.downloadUrl
                    if (!downloadUrl.isNullOrBlank()) {
                        _updateState.value = UpdateState.UpdateAvailable(
                            newVersion = cleanTag,
                            releaseNotes = release.body.ifBlank { release.releaseName },
                            downloadUrl = downloadUrl,
                            assetSizeBytes = apkAsset.size
                        )
                    } else {
                        _updateState.value = UpdateState.Idle
                    }
                } else {
                    _updateState.value = UpdateState.Idle
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _updateState.value = UpdateState.Idle
        }
    }

    suspend fun startDownloadAndInstall(
        context: Context,
        downloadUrl: String,
        expectedSizeBytes: Long = 0L
    ) = withContext(Dispatchers.IO) {
        val updateDir = File(context.cacheDir, "updates")
        if (!updateDir.exists()) {
            updateDir.mkdirs()
        }

        val tempFile = File(updateDir, "LezzetAsistan_update.apk.tmp")
        val destinationFile = File(updateDir, "LezzetAsistan_update.apk")

        try {
            if (tempFile.exists()) tempFile.delete()
            if (destinationFile.exists()) destinationFile.delete()

            _updateState.value = UpdateState.Downloading(
                progress = if (expectedSizeBytes > 0L) 0f else null,
                downloadedBytes = 0L,
                totalBytes = expectedSizeBytes
            )

            val request = Request.Builder()
                .url(downloadUrl)
                .addHeader("Accept", "application/octet-stream")
                .addHeader("User-Agent", "LezzetAsistan/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    _updateState.value = UpdateState.Error(
                        message = "İndirme başarısız oldu (HTTP ${response.code}).",
                        retryDownloadUrl = downloadUrl
                    )
                    return@withContext
                }

                val responseBody = response.body
                val headerLength = responseBody.contentLength()
                val totalBytes = if (headerLength > 0L) headerLength else expectedSizeBytes

                responseBody.byteStream().use { inputStream ->
                    FileOutputStream(tempFile).use { outputStream ->
                        val buffer = ByteArray(16 * 1024)
                        var bytesRead: Int
                        var totalBytesRead = 0L
                        var lastEmitTime = 0L

                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            outputStream.write(buffer, 0, bytesRead)
                            totalBytesRead += bytesRead

                            val now = System.currentTimeMillis()
                            if (now - lastEmitTime >= 80L || (totalBytes > 0L && totalBytesRead >= totalBytes)) {
                                lastEmitTime = now
                                val progress = if (totalBytes > 0L) {
                                    (totalBytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    null
                                }
                                _updateState.value = UpdateState.Downloading(
                                    progress = progress,
                                    downloadedBytes = totalBytesRead,
                                    totalBytes = totalBytes
                                )
                            }
                        }
                        outputStream.flush()
                    }
                }

                if (!isValidApkFile(tempFile)) {
                    tempFile.delete()
                    _updateState.value = UpdateState.Error(
                        message = "İndirilen dosya geçerli bir APK paketi değil.",
                        retryDownloadUrl = downloadUrl
                    )
                    return@withContext
                }

                if (!tempFile.renameTo(destinationFile)) {
                    tempFile.copyTo(destinationFile, overwrite = true)
                    tempFile.delete()
                }

                withContext(Dispatchers.Main) {
                    installApk(context, destinationFile)
                }
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            _updateState.value = UpdateState.Error(
                message = "Güncelleme indirilemedi: ${e.message ?: "Bilinmeyen hata"}",
                retryDownloadUrl = downloadUrl
            )
        }
    }

    fun installApk(context: Context, apkFile: File) {
        if (!apkFile.exists() || !isValidApkFile(apkFile)) {
            _updateState.value = UpdateState.Error("Güncelleme dosyası bulunamadı veya bozuk.")
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            _updateState.value = UpdateState.InstallPermissionRequired(apkFile)
            return
        }

        _updateState.value = UpdateState.ReadyToInstall(apkFile)
        try {
            val authority = "${context.packageName}.fileprovider"
            val apkUri: Uri = FileProvider.getUriForFile(context, authority, apkFile)

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            _updateState.value = UpdateState.Error("Paket yükleyici başlatılamadı: ${e.message}")
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                _updateState.value = UpdateState.Error(
                    "Kurulum izni ayarları açılamadı. Lütfen cihaz ayarlarından uygulama yükleme iznini etkinleştirin."
                )
            }
        }
    }

    fun retryInstallIfPermitted(context: Context) {
        val current = _updateState.value
        if (current is UpdateState.InstallPermissionRequired &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls())
        ) {
            installApk(context, current.apkFile)
        }
    }

    fun dismissUpdate() {
        _updateState.value = UpdateState.Idle
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return try {
            FileInputStream(file).use { stream ->
                val header = ByteArray(2)
                stream.read(header) == 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    internal fun isNewerVersion(currentVersion: String, latestVersion: String): Boolean {
        val currentParsed = parseSemver(currentVersion) ?: return latestVersion.trim() != currentVersion.trim()
        val latestParsed = parseSemver(latestVersion) ?: return latestVersion.trim() != currentVersion.trim()

        val maxLen = maxOf(currentParsed.numbers.size, latestParsed.numbers.size)
        for (i in 0 until maxLen) {
            val c = currentParsed.numbers.getOrElse(i) { 0 }
            val l = latestParsed.numbers.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }

        // Aynı ana sürümde kararlı sürüm, ön sürümden (beta/rc) daha yenidir
        if (currentParsed.preRelease != null && latestParsed.preRelease == null) return true
        if (currentParsed.preRelease == null && latestParsed.preRelease != null) return false
        if (currentParsed.preRelease != null && latestParsed.preRelease != null) {
            return latestParsed.preRelease > currentParsed.preRelease
        }
        return false
    }

    private data class ParsedVersion(
        val numbers: List<Int>,
        val preRelease: String?
    )

    private fun parseSemver(raw: String): ParsedVersion? {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split("-", limit = 2)
        val numbers = parts[0].split(".").map { it.toIntOrNull() ?: return null }
        val preRelease = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return ParsedVersion(numbers = numbers, preRelease = preRelease)
    }
}
