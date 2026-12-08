package com.pencilsdown.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.net.URL
import java.net.HttpURLConnection
import java.security.MessageDigest

internal data class AppUpdate(val version: String, val apkUrl: String, val checksumUrl: String)

internal object AppUpdates {
    private const val RELEASES = "https://api.github.com/repos/mrjohndowe/pencilsDown/releases?per_page=30"
    private const val ASSETS = "https://github.com/mrjohndowe/pencilsDown/releases/download/"
    private const val MAX_APK = 100L * 1024 * 1024

    internal fun versionParts(version: String): List<Int>? {
        val match = Regex("^v?(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})$").matchEntire(version) ?: return null
        return match.groupValues.drop(1).map { it.toInt() }
    }

    internal fun newer(candidate: String, current: String): Boolean {
        val a = versionParts(candidate) ?: return false
        val b = versionParts(current) ?: return false
        return a.zip(b).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: false
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        setRequestProperty("User-Agent", "pencilsDown/${BuildConfig.VERSION_NAME}")
    }

    private fun readText(url: String, limit: Int): String {
        val connection = open(url)
        try {
            check(connection.responseCode == 200) { "Update server returned HTTP ${connection.responseCode}." }
            return connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= limit) { "Update response is too large." }
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
        } finally { connection.disconnect() }
    }

    fun check(): AppUpdate? {
        val releases = JSONArray(readText(RELEASES, 2 * 1024 * 1024))
        var best: AppUpdate? = null
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft")) continue
            val tag = release.optString("tag_name")
            if (!newer(tag, BuildConfig.VERSION_NAME)) continue
            val version = tag.removePrefix("v")
            val assets = release.optJSONArray("assets") ?: continue
            val apkName = "pencilsDown-v$version-release.apk"
            val prefix = "${ASSETS}v$version/"
            fun asset(name: String): String? {
                for (j in 0 until assets.length()) {
                    val obj = assets.getJSONObject(j)
                    if (obj.optString("name") == name && obj.optString("browser_download_url") == prefix + name)
                        return prefix + name
                }
                return null
            }
            val apk = asset(apkName) ?: continue
            val checksum = asset("SHA256SUMS.txt") ?: continue
            if (best == null || newer(version, best.version)) best = AppUpdate(version, apk, checksum)
        }
        return best
    }

    @Suppress("DEPRECATION")
    fun download(context: Context, update: AppUpdate): File {
        val apkName = "pencilsDown-v${update.version}-release.apk"
        val checksum = readText(update.checksumUrl, 64 * 1024).lineSequence().map { it.trim() }
            .map { it.split(Regex("\\s+"), limit = 2) }.firstOrNull {
                it.size == 2 && it[1].removePrefix("*") == apkName && it[0].matches(Regex("[a-fA-F0-9]{64}"))
            }?.first()?.lowercase() ?: error("The release has no valid APK checksum.")
        val folder = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(folder, apkName)
        val connection = open(update.apkUrl)
        try {
            check(connection.responseCode == 200) { "APK download failed: HTTP ${connection.responseCode}." }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= MAX_APK) { "APK download is too large." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(actual == checksum) { "APK checksum verification failed." }
            val manager = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val installed = manager.getPackageInfo(context.packageName, flags)
            val downloaded = manager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("Invalid APK.")
            check(downloaded.packageName == context.packageName && downloaded.versionName == update.version) { "Unexpected APK package or version." }
            val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            val downloadedCode = if (Build.VERSION.SDK_INT >= 28) downloaded.longVersionCode else downloaded.versionCode.toLong()
            check(downloadedCode > installedCode) { "The APK is not a newer build." }
            val old = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo?.apkContentsSigners else installed.signatures
            val next = if (Build.VERSION.SDK_INT >= 28) downloaded.signingInfo?.apkContentsSigners else downloaded.signatures
            check(!old.isNullOrEmpty() && !next.isNullOrEmpty() && old.toSet() == next.toSet()) {
                "Signing key mismatch. Android cannot update this installation without replacing it. Do not uninstall until your drafts are backed up."
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        } finally { connection.disconnect() }
    }

    fun install(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            error("Allow installs from pencilsDown, then check for updates again.")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
