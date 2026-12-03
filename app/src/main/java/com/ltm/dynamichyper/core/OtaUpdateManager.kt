package com.ltm.dynamichyper.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import com.ltm.dynamichyper.MainActivity
import com.ltm.dynamichyper.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val hasUpdate: Boolean,
    val latestVersion: String,
    val downloadUrl: String,
    val changelog: String
)

sealed class OtaDownloadState {
    data object Idle : OtaDownloadState()
    data class Downloading(
        val version: String,
        val progress: Int,
        val downloadedMb: Float,
        val totalMb: Float
    ) : OtaDownloadState()
    data class ReadyToInstall(val version: String, val apkFile: File) : OtaDownloadState()
    data class Installing(val version: String) : OtaDownloadState()
    data class Error(val message: String) : OtaDownloadState()
}

object OtaUpdateManager {
    private const val TAG = "DynamicHyper:OTA"
    private const val GITHUB_REPO = "tranlocbtr99/DynamicHyper"
    private const val CHANNEL_ID = "ota_update_channel"
    private const val ALERT_CHANNEL_ID = "ota_update_alert_channel"
    private const val NOTIFICATION_ID = 2026
    private const val ALERT_NOTIFICATION_ID = 2027
    private const val PREF_OTA = "dh_ota_prefs"
    private const val KEY_LAST_NOTIFIED_VER = "last_notified_ota_ver"
    private const val KEY_DISMISSED_UNTIL_MS = "dismissed_ota_until_ms"
    const val EXTRA_OPEN_OTA = "extra_open_ota"

    private val _downloadState = MutableStateFlow<OtaDownloadState>(OtaDownloadState.Idle)
    val downloadState: StateFlow<OtaDownloadState> = _downloadState.asStateFlow()

    @Volatile
    var latestCachedUpdate: UpdateInfo? = null
        private set

    /**
     * Rút gọn changelog Markdown thành tối đa 4 ý ngắn gọn, dễ đọc trên thẻ Kính Lỏng.
     */
    fun summarizeChangelog(raw: String, maxLines: Int = 4): List<String> {
        val bullets = raw.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("http") && !it.startsWith("---") }
            .map { line ->
                line.removePrefix("-")
                    .removePrefix("*")
                    .removePrefix("•")
                    .replace("**", "")
                    .replace("`", "")
                    .trim()
            }
            .filter { it.length >= 6 }
            .take(maxLines)
            .map { if (it.length > 92) it.take(89) + "..." else it }
        return if (bullets.isNotEmpty()) bullets else listOf("Cải thiện hiệu năng, độ mượt Kính Lỏng và sửa lỗi.")
    }

    fun markUserDeferred(context: Context, hours: Int = 12) {
        context.applicationContext.getSharedPreferences(PREF_OTA, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_DISMISSED_UNTIL_MS, System.currentTimeMillis() + hours * 3_600_000L)
            .apply()
    }

    fun shouldAutoPromptInApp(context: Context): Boolean {
        val until = context.applicationContext.getSharedPreferences(PREF_OTA, Context.MODE_PRIVATE)
            .getLong(KEY_DISMISSED_UNTIL_MS, 0L)
        return System.currentTimeMillis() >= until
    }

    fun resetDownloadStateIfError() {
        if (_downloadState.value is OtaDownloadState.Error) {
            _downloadState.value = OtaDownloadState.Idle
        }
    }

    suspend fun checkAndNotifyBackgroundUpdate(context: Context) {
        val appCtx = context.applicationContext
        val info = checkUpdate(appCtx) ?: return
        latestCachedUpdate = info
        if (!info.hasUpdate) return

        val sp = appCtx.getSharedPreferences(PREF_OTA, Context.MODE_PRIVATE)
        val lastNotified = sp.getString(KEY_LAST_NOTIFIED_VER, "") ?: ""
        if (lastNotified == info.latestVersion) return

        sp.edit().putString(KEY_LAST_NOTIFIED_VER, info.latestVersion).apply()

        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Thông báo cập nhật DynamicHyper",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Báo tự động khi có bản cập nhật DynamicHyper mới"
            }
            nm.createNotificationChannel(ch)

            val tapIntent = Intent(appCtx, MainActivity::class.java).apply {
                putExtra(EXTRA_OPEN_OTA, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val tapPi = PendingIntent.getActivity(
                appCtx,
                ALERT_NOTIFICATION_ID,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val summary = summarizeChangelog(info.changelog, 1).firstOrNull()
                ?: "Chạm để xem & tải bản cập nhật mới"
            val notif = NotificationCompat.Builder(appCtx, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_dynamic_hyper)
                .setContentTitle("DynamicHyper có bản mới v${info.latestVersion}")
                .setContentText(summary)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(tapPi)
                .build()
            nm.notify(ALERT_NOTIFICATION_ID, notif)
        } catch (_: Throwable) {}
    }

    fun getCurrentVersion(context: Context): String {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.versionName ?: "1.5.3"
        } catch (_: Exception) {
            "1.5.3"
        }
    }

    suspend fun checkUpdate(context: Context? = null): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val curVer = if (context != null) getCurrentVersion(context) else "1.5.4"
            val isBetaChannel = curVer.contains("beta", ignoreCase = true)

            // Nếu đang dùng bản beta -> gọi endpoint danh sách releases để lấy bản beta mới nhất
            // Nếu bản chính thức -> gọi latest release
            val apiUrl = if (isBetaChannel) {
                "https://api.github.com/repos/$GITHUB_REPO/releases"
            } else {
                "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
            }

            val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "DynamicHyper-App")
                connectTimeout = 8000
                readTimeout = 8000
            }

            if (connection.responseCode == 200) {
                val json = connection.inputStream.bufferedReader().use { it.readText() }
                val rootObj = if (isBetaChannel) {
                    val releases = JsonParser.parseString(json).asJsonArray
                    if (releases.size() == 0) return@withContext null
                    var chosen = releases[0].asJsonObject
                    var bestVer = chosen.get("tag_name")?.asString?.removePrefix("v") ?: ""
                    for (rel in releases) {
                        val relObj = rel.asJsonObject
                        val tag = relObj.get("tag_name")?.asString?.removePrefix("v") ?: ""
                        if (tag.isNotBlank() && isNewerVersion(bestVer, tag)) {
                            chosen = relObj
                            bestVer = tag
                        }
                    }
                    chosen
                } else {
                    JsonParser.parseString(json).asJsonObject
                }

                val tagName = rootObj.get("tag_name")?.asString?.removePrefix("v") ?: ""
                val body = rootObj.get("body")?.asString ?: "Cập nhật hiệu năng và sửa lỗi."

                var downloadUrl = ""
                val assets = rootObj.getAsJsonArray("assets")
                if (assets != null && assets.size() > 0) {
                    for (asset in assets) {
                        val assetObj = asset.asJsonObject
                        val name = assetObj.get("name")?.asString ?: ""
                        if (name.endsWith(".apk")) {
                            downloadUrl = assetObj.get("browser_download_url")?.asString ?: ""
                            break
                        }
                    }
                }
                if (downloadUrl.isBlank() && tagName.isNotBlank()) {
                    downloadUrl = "https://raw.githubusercontent.com/$GITHUB_REPO/main/release/DynamicHyper-v${tagName.removePrefix("v")}.apk"
                }

                val hasNewer = isNewerVersion(curVer, tagName)
                UpdateInfo(
                    hasUpdate = hasNewer,
                    latestVersion = tagName,
                    downloadUrl = downloadUrl,
                    changelog = body
                )
            } else {
                checkRawVersionFallback(curVer)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check update: ${e.message}")
            null
        }
    }

    private fun checkRawVersionFallback(curVer: String): UpdateInfo? {
        return try {
            val url = URL("https://raw.githubusercontent.com/$GITHUB_REPO/main/version.json")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
            }
            if (conn.responseCode == 200) {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val obj = JsonParser.parseString(json).asJsonObject
                val latest = obj.get("version")?.asString?.removePrefix("v") ?: return null
                val dl = obj.get("downloadUrl")?.asString
                    ?: "https://raw.githubusercontent.com/$GITHUB_REPO/main/release/DynamicHyper-v$latest.apk"
                val notes = obj.get("changelog")?.asString ?: "Cập nhật hiệu năng và tính năng mới."
                UpdateInfo(
                    hasUpdate = isNewerVersion(curVer, latest),
                    latestVersion = latest,
                    downloadUrl = dl,
                    changelog = notes
                )
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    internal fun isNewerVersion(current: String, latest: String): Boolean {
        if (latest.isBlank()) return false
        if (current == latest) return false

        // Chuẩn hóa dạng số (loại bỏ -beta hoặc v)
        val curClean = current.substringBefore("-").removePrefix("v")
        val latClean = latest.substringBefore("-").removePrefix("v")

        val curParts = curClean.split(".").mapNotNull { it.toIntOrNull() }
        val latParts = latClean.split(".").mapNotNull { it.toIntOrNull() }

        val size = maxOf(curParts.size, latParts.size)
        for (i in 0 until size) {
            val c = curParts.getOrElse(i) { 0 }
            val l = latParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }

        // Nếu phần số bằng nhau (ví dụ 2.6.0 và 2.6.0-beta1): bản chính thức LUÔN mới hơn bản beta!
        val curIsBeta = current.contains("beta", ignoreCase = true)
        val latIsBeta = latest.contains("beta", ignoreCase = true)
        if (curIsBeta && !latIsBeta) return true
        if (!curIsBeta && latIsBeta) return false
        if (curIsBeta && latIsBeta) {
            val curBetaNum = current.lowercase().substringAfter("beta", "").filter { it.isDigit() }.toIntOrNull() ?: 0
            val latBetaNum = latest.lowercase().substringAfter("beta", "").filter { it.isDigit() }.toIntOrNull() ?: 0
            return latBetaNum > curBetaNum
        }

        return false
    }

    /**
     * Mở trình duyệt ngoài để người dùng tải APK trực tiếp làm phương án dự phòng
     */
    fun openInBrowser(context: Context, downloadUrl: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot open browser: ${e.message}")
            Toast.makeText(context, "Không thể mở trình duyệt: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Tải APK trực tiếp vào thư mục app-specific, phát tiến trình % qua `downloadState`.
     * Khi tải xong chuyển sang `ReadyToInstall` để người dùng chọn Cài đặt ngay hoặc Cài đặt sau.
     */
    fun downloadApkOnly(context: Context, version: String, downloadUrl: String) {
        if (_downloadState.value is OtaDownloadState.Downloading) return
        val appContext = context.applicationContext
        _downloadState.value = OtaDownloadState.Downloading(version, 0, 0f, 0f)

        CoroutineScope(Dispatchers.IO).launch {
            val notifManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Dynamic Hyper Cập Nhật",
                    NotificationManager.IMPORTANCE_LOW
                )
                notifManager.createNotificationChannel(channel)
            }

            val notifBuilder = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Dynamic Hyper Đang Tải v$version")
                .setContentText("Đang kết nối máy chủ...")
                .setProgress(100, 0, true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)

            try {
                notifManager.notify(NOTIFICATION_ID, notifBuilder.build())
            } catch (_: Exception) {}

            try {
                var currentUrl = downloadUrl
                var connection: HttpURLConnection
                var redirectCount = 0

                while (true) {
                    val url = URL(currentUrl)
                    connection = (url.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "DynamicHyper-App")
                        connectTimeout = 15000
                        readTimeout = 30000
                    }

                    val code = connection.responseCode
                    if (code == HttpURLConnection.HTTP_MOVED_TEMP ||
                        code == HttpURLConnection.HTTP_MOVED_PERM ||
                        code == HttpURLConnection.HTTP_SEE_OTHER ||
                        code == 307 || code == 308
                    ) {
                        val location = connection.getHeaderField("Location")
                        connection.disconnect()
                        if (location != null && redirectCount < 5) {
                            currentUrl = location
                            redirectCount++
                            continue
                        }
                    }
                    break
                }

                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    notifManager.cancel(NOTIFICATION_ID)
                    _downloadState.value = OtaDownloadState.Error("Máy chủ trả mã lỗi ${connection.responseCode}")
                    return@launch
                }

                val storageDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.cacheDir
                if (!storageDir.exists()) storageDir.mkdirs()

                val apkFile = File(storageDir, "DynamicHyper-Update.apk")
                if (apkFile.exists()) apkFile.delete()

                val contentLength = connection.contentLength
                val totalMb = if (contentLength > 0) contentLength / (1024f * 1024f) else 0f
                var totalBytesRead = 0L
                var lastProgress = -1

                connection.inputStream.use { input ->
                    apkFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var bytesRead: Int
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            totalBytesRead += bytesRead
                            val dlMb = totalBytesRead / (1024f * 1024f)
                            val progress = if (contentLength > 0) ((totalBytesRead * 100) / contentLength).toInt().coerceIn(0, 100) else 0
                            if (progress != lastProgress) {
                                lastProgress = progress
                                _downloadState.value = OtaDownloadState.Downloading(version, progress, dlMb, totalMb)
                                if (progress % 5 == 0) {
                                    notifBuilder.setProgress(100, progress, contentLength <= 0)
                                        .setContentText("Đã tải $progress%")
                                    try {
                                        notifManager.notify(NOTIFICATION_ID, notifBuilder.build())
                                    } catch (_: Exception) {}
                                }
                            }
                        }
                        output.flush()
                    }
                }

                notifManager.cancel(NOTIFICATION_ID)

                if (!apkFile.exists() || apkFile.length() < 1_000_000) {
                    _downloadState.value = OtaDownloadState.Error("Tệp tải về chưa hoàn tất")
                    return@launch
                }

                val archiveInfo = appContext.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
                if (archiveInfo == null) {
                    _downloadState.value = OtaDownloadState.Error("Tệp APK bị hỏng hoặc không tương thích")
                    return@launch
                }

                _downloadState.value = OtaDownloadState.ReadyToInstall(version, apkFile)
            } catch (e: Exception) {
                Log.e(TAG, "Error in OTA download", e)
                notifManager.cancel(NOTIFICATION_ID)
                _downloadState.value = OtaDownloadState.Error(e.message ?: "Lỗi kết nối khi tải")
            }
        }
    }

    fun installDownloadedApk(context: Context, version: String, apkFile: File) {
        val appContext = context.applicationContext
        _downloadState.value = OtaDownloadState.Installing(version)
        CoroutineScope(Dispatchers.IO).launch {
            if (ShizukuEngine.isShizukuAvailable() && ShizukuEngine.hasShizukuPermission()) {
                val size = apkFile.length()
                val (exitCode, output) = ShizukuEngine.execCommand("cat \"${apkFile.absolutePath}\" | pm install -r -S $size")
                if (exitCode == 0) {
                    _downloadState.value = OtaDownloadState.Idle
                    withContext(Dispatchers.Main) {
                        Toast.makeText(appContext, "Đã cập nhật thành công qua Shizuku!", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                } else {
                    Log.w(TAG, "Shizuku install failed: $output, falling back to standard installer")
                }
            }
            _downloadState.value = OtaDownloadState.ReadyToInstall(version, apkFile)
            withContext(Dispatchers.Main) {
                installApkViaIntent(appContext, apkFile)
            }
        }
    }

    fun startDownloadAndInstall(context: Context, downloadUrl: String) {
        downloadApkOnly(context, latestCachedUpdate?.latestVersion ?: "", downloadUrl)
    }

    /**
     * Khởi chạy Intent cài đặt hoặc dùng Shizuku nếu đã cấp quyền
     */
    fun installApk(context: Context, apkFile: File) {
        installApkViaIntent(context, apkFile)
    }

    private fun installApkViaIntent(context: Context, apkFile: File) {
        try {
            // 1. Kiểm tra quyền 'Cài đặt ứng dụng không rõ nguồn' trên Android 8+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                Toast.makeText(context, "Vui lòng cho phép 'Cài đặt ứng dụng không rõ nguồn' cho Dynamic Hyper để cập nhật!", Toast.LENGTH_LONG).show()
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(permIntent)
                return
            }

            // 3. Sử dụng FileProvider an toàn
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            }

            // Cấp quyền đọc rõ ràng cho toàn bộ package installer của Xiaomi/Google
            val resolveInfos = context.packageManager.queryIntentActivities(installIntent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in resolveInfos) {
                context.grantUriPermission(info.activityInfo.packageName, contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            context.startActivity(installIntent)

        } catch (e: Exception) {
            Log.e(TAG, "Cannot launch installer", e)
            Toast.makeText(context, "Không thể mở trình cài đặt: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
