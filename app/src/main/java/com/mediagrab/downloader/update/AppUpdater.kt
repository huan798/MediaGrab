package com.mediagrab.downloader.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val versionName: String,
    val tagName: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
)

sealed interface UpdateCheckResult {
    data class HasUpdate(val info: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

sealed interface ApkDownloadState {
    data object Idle : ApkDownloadState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long,
    ) : ApkDownloadState
    data class ReadyToInstall(val apkFile: File, val info: ReleaseInfo) : ApkDownloadState
    data class NeedInstallPermission(val apkFile: File, val info: ReleaseInfo) : ApkDownloadState
    data class Failed(val message: String) : ApkDownloadState
}

object AppUpdater {
    const val GITHUB_OWNER = "huan798"
    const val GITHUB_REPO = "MediaGrab"
    private const val LATEST_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    private const val LATEST_WEB_URL =
        "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    private const val PREFS_NAME = "mediagrab_updater"
    private const val KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
    private const val KEY_IGNORED_VERSION = "ignored_version"
    private const val AUTO_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000 // 6 小时

    /** 国内直连 GitHub Release 资源受阻时的自动容灾镜像前缀 */
    private val MIRROR_PREFIXES = listOf(
        "", // 优先官方直连
        "https://ghfast.top/",
        "https://gh-proxy.com/",
    )

    private val checkClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** 读取当前已安装的 versionName（兜底 "1.0.0"） */
    fun currentVersionName(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { "1.0.0" }

    /** 规范化版本号，例如 "v1.0.2-release" -> "1.0.2" */
    fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        val core = trimmed.substringBefore('-').substringBefore('+').trim()
        return core.ifBlank { "0.0.0" }
    }

    /**
     * 语义化版本号对比：当且仅当 [remote] 严格大于 [current] 时返回 true。
     */
    fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = parseVersionParts(remote)
        val cParts = parseVersionParts(current)
        if (rParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    internal fun parseVersionParts(raw: String): List<Int> {
        val clean = normalizeVersion(raw)
        val parts = clean.split('.')
        val nums = parts.mapNotNull { seg ->
            val digits = seg.takeWhile { it.isDigit() }
            digits.toIntOrNull()
        }
        return nums
    }

    /** 从 GitHub Latest Release JSON 中解析出 ReleaseInfo */
    internal fun parseLatestReleaseJson(jsonText: String): ReleaseInfo? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
            return null
        }
        val tagName = root.optString("tag_name").trim()
        if (tagName.isBlank()) return null
        val version = normalizeVersion(tagName)
        val notes = root.optString("body").trim()
        val htmlUrl = root.optString("html_url")
            .ifBlank { "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/tag/$tagName" }

        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val name = item.optString("name")
                val url = item.optString("browser_download_url")
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    apkUrl = url
                    apkName = name
                    apkSize = item.optLong("size", 0L)
                    break
                }
            }
        }
        if (apkUrl.isBlank()) {
            val fallbackName = "MediaGrab-$tagName.apk"
            apkName = fallbackName
            apkUrl = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/download/$tagName/$fallbackName"
        }

        return ReleaseInfo(
            versionName = version,
            tagName = tagName,
            notes = notes,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = apkSize,
            htmlUrl = htmlUrl,
        )
    }

    /** 是否满足启动自动静默检查冷却条件 */
    fun shouldAutoCheckNow(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L)
        return System.currentTimeMillis() - last >= AUTO_CHECK_INTERVAL_MS
    }

    fun markAutoChecked(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis())
            .apply()
    }

    fun isVersionIgnored(context: Context, versionName: String): Boolean {
        val ignored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_IGNORED_VERSION, null)
        return !ignored.isNullOrBlank() && normalizeVersion(ignored) == normalizeVersion(versionName)
    }

    fun ignoreVersion(context: Context, versionName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_IGNORED_VERSION, normalizeVersion(versionName))
            .apply()
    }

    /** 启动时清理残留 .part 或版本号不高于当前已安装版本的历史安装包缓存 */
    suspend fun cleanupOldUpdateFiles(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val dir = updateDir(context)
            if (!dir.exists()) return@runCatching
            val curVer = currentVersionName(context)
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".part")) {
                    f.delete()
                } else if (f.name.endsWith(".apk", ignoreCase = true)) {
                    val verInName = Regex("""(\d+\.\d+\.\d+)""").find(f.name)?.value
                    if (verInName == null || !isNewerVersion(verInName, curVer)) {
                        f.delete()
                    }
                }
            }
        }
    }

    /** 检查 GitHub 最新正式版 Release */
    suspend fun checkForUpdate(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        val current = currentVersionName(context)
        val infoFromApi = fetchViaGithubApi() ?: fetchViaLatestRedirect()
        if (infoFromApi == null) {
            return@withContext UpdateCheckResult.Error("无法连接 GitHub 获取版本信息，请稍后重试")
        }
        if (isNewerVersion(infoFromApi.versionName, current)) {
            UpdateCheckResult.HasUpdate(infoFromApi)
        } else {
            UpdateCheckResult.UpToDate(current)
        }
    }

    private fun fetchViaGithubApi(): ReleaseInfo? = runCatching {
        val req = Request.Builder()
            .url(LATEST_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MediaGrab-Android")
            .build()
        checkClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            parseLatestReleaseJson(body)
        }
    }.getOrNull()

    /** 当 api.github.com 偶发不可达时，通过 releases/latest 重定向提取最新 tag 兜底 */
    private fun fetchViaLatestRedirect(): ReleaseInfo? = runCatching {
        for (prefix in MIRROR_PREFIXES) {
            val targetUrl = if (prefix.isEmpty()) LATEST_WEB_URL else "$prefix$LATEST_WEB_URL"
            val req = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", "MediaGrab-Android")
                .build()
            val info = runCatching {
                checkClient.newCall(req).execute().use { resp ->
                    val finalUrl = resp.request.url.toString()
                    val marker = "/releases/tag/"
                    val idx = finalUrl.indexOf(marker)
                    if (idx < 0) return@use null
                    val tag = finalUrl.substring(idx + marker.length)
                        .substringBefore('?')
                        .substringBefore('/')
                        .trim()
                    if (tag.isBlank()) return@use null
                    val ver = normalizeVersion(tag)
                    val apkName = "MediaGrab-$tag.apk"
                    val apkUrl =
                        "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/download/$tag/$apkName"
                    ReleaseInfo(
                        versionName = ver,
                        tagName = tag,
                        notes = "优化体验与问题修复，欢迎更新至最新版本。",
                        apkUrl = apkUrl,
                        apkName = apkName,
                        apkSizeBytes = 0L,
                        htmlUrl = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/tag/$tag",
                    )
                }
            }.getOrNull()
            if (info != null) return info
        }
        null
    }.getOrNull()

    /**
     * 下载最新 APK 到本应用外部缓存 updates/ 目录，并在校验完整后返回待安装文件。
     * 自动支持官方直连与国内加速镜像回退，若本地已缓存合法完整包则秒级直接复用。
     */
    suspend fun downloadUpdateApk(
        context: Context,
        info: ReleaseInfo,
        onProgress: (ApkDownloadState.Downloading) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = updateDir(context).apply { mkdirs() }
        val safeFileName = "MediaGrab-v${info.versionName}.apk"
        val targetFile = File(dir, safeFileName)
        val partFile = File(dir, "$safeFileName.part")

        // 本地已有完整且校验合法的同版本 APK，直接秒级复用
        if (isValidDownloadedApk(context, targetFile, info.apkSizeBytes)) {
            return@withContext Result.success(targetFile)
        }

        var lastError = "下载失败，请检查网络连接"
        for (prefix in MIRROR_PREFIXES) {
            currentCoroutineContext().ensureActive()
            val candidateUrl = if (prefix.isEmpty()) info.apkUrl else "$prefix${info.apkUrl}"
            try {
                partFile.delete()
                val req = Request.Builder()
                    .url(candidateUrl)
                    .header("User-Agent", "MediaGrab-Android")
                    .build()
                downloadClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastError = "下载源响应异常 (HTTP ${resp.code})"
                        return@use
                    }
                    val body = resp.body ?: run {
                        lastError = "下载内容为空"
                        return@use
                    }
                    val contentLen = body.contentLength()
                    val expectedTotal = when {
                        info.apkSizeBytes > 0L -> info.apkSizeBytes
                        contentLen > 0L -> contentLen
                        else -> 0L
                    }

                    var downloaded = 0L
                    var lastEmitTime = System.currentTimeMillis()
                    var lastEmitBytes = 0L
                    var currentSpeed = 0L

                    onProgress(
                        ApkDownloadState.Downloading(
                            downloadedBytes = 0L,
                            totalBytes = expectedTotal,
                            speedBytesPerSec = 0L,
                        ),
                    )

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                val elapsed = now - lastEmitTime
                                if (elapsed >= 220L) {
                                    val deltaBytes = downloaded - lastEmitBytes
                                    currentSpeed = (deltaBytes * 1000L) / elapsed
                                    lastEmitTime = now
                                    lastEmitBytes = downloaded
                                    onProgress(
                                        ApkDownloadState.Downloading(
                                            downloadedBytes = downloaded,
                                            totalBytes = expectedTotal,
                                            speedBytesPerSec = currentSpeed,
                                        ),
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    onProgress(
                        ApkDownloadState.Downloading(
                            downloadedBytes = downloaded,
                            totalBytes = expectedTotal.coerceAtLeast(downloaded),
                            speedBytesPerSec = currentSpeed,
                        ),
                    )
                }

                if (isValidDownloadedApk(context, partFile, info.apkSizeBytes)) {
                    targetFile.delete()
                    if (partFile.renameTo(targetFile)) {
                        return@withContext Result.success(targetFile)
                    } else {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                        return@withContext Result.success(targetFile)
                    }
                } else {
                    partFile.delete()
                    lastError = "安装包校验未通过，正在尝试备用线路"
                }
            } catch (ce: CancellationException) {
                partFile.delete()
                throw ce
            } catch (e: Exception) {
                partFile.delete()
                lastError = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "网络连接中断"
            }
        }
        Result.failure( IllegalStateException(lastError) )
    }

    /** 双重校验：字节长度匹配 + PackageManager 解析合法且包名与当前应用完全一致 */
    private fun isValidDownloadedApk(context: Context, file: File, expectedSize: Long): Boolean {
        if (!file.isFile || file.length() < 100_000L) return false
        if (expectedSize > 0L && file.length() != expectedSize) return false
        val archiveInfo = runCatching {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
        }.getOrNull() ?: return false
        return archiveInfo.packageName == context.packageName
    }

    private fun updateDir(context: Context): File {
        val base = context.externalCacheDir ?: context.cacheDir
        return File(base, "updates")
    }

    /** 当前系统是否已允许本应用发起未知来源 APK 安装 */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /** 跳转到本应用专属「允许安装未知应用」系统设置开关页 */
    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val specific = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(specific) }.onFailure {
                val fallback = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(fallback) }
            }
        }
    }

    /** 通过 FileProvider 安全拉起系统安装器覆盖安装新版本 */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
