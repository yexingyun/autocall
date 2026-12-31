package com.autocall.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

internal object AppUpdater {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private var checking = false
    private var pendingInstall = false

    @JvmStatic fun check(activity: Activity, manual: Boolean) {
        if (checking) return
        checking = true
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val release = withContext(Dispatchers.IO) {
                    val request = Request.Builder().url(BuildConfig.API_BASE_URL.trimEnd('/') + "/api/v1/app-release").build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) error("版本查询失败 (${response.code})")
                        JSONObject(response.body?.string().orEmpty()).optJSONObject("release")
                    }
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (release == null || release.getLong("versionCode") <= BuildConfig.VERSION_CODE) {
                    if (manual) Toast.makeText(activity, "当前已是最新版本", Toast.LENGTH_SHORT).show()
                } else {
                    val url = release.getString("downloadUrl")
                    val name = release.getString("versionName")
                    val notes = release.optString("releaseNotes").ifBlank { "发现新版本，是否下载更新？" }
                    AlertDialog.Builder(activity).setTitle("发现新版本 $name").setMessage(notes)
                        .setNegativeButton("稍后", null).setPositiveButton("下载更新") { _, _ -> download(activity, url, release.getLong("versionCode")) }.show()
                }
            } catch (_: Exception) {
                if (manual && !activity.isFinishing) Toast.makeText(activity, "检查更新失败，请检查网络后重试", Toast.LENGTH_LONG).show()
            } finally { checking = false }
        }
    }

    private fun apk(activity: Activity) = File(activity.cacheDir, "updates/update.apk")

    private fun download(activity: Activity, url: String, expectedVersion: Long) {
        val progress = AlertDialog.Builder(activity).setTitle("正在下载更新").setMessage("请稍候…").setCancelable(false).create()
        progress.show()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                withContext(Dispatchers.IO) {
                    require(Uri.parse(url).scheme == "https")
                    val file = apk(activity)
                    file.parentFile?.mkdirs()
                    val temp = File(file.parentFile, "update.part")
                    try {
                        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                            if (!response.isSuccessful || response.request.url.scheme != "https") error("下载失败")
                            val body = response.body ?: error("下载内容为空")
                            require(body.contentLength() <= 300L * 1024 * 1024)
                            body.byteStream().use { input -> temp.outputStream().use { output ->
                                val buffer = ByteArray(8192); var total = 0L
                                while (true) { val count = input.read(buffer); if (count < 0) break; total += count; require(total <= 300L * 1024 * 1024); output.write(buffer, 0, count) }
                            } }
                        }
                        val info = activity.packageManager.getPackageArchiveInfo(temp.absolutePath, 0) ?: error("APK 无效")
                        require(info.packageName == activity.packageName && PackageInfoCompat.getLongVersionCode(info) == expectedVersion && expectedVersion > BuildConfig.VERSION_CODE)
                        if (!temp.renameTo(file)) error("保存失败")
                    } finally { temp.delete() }
                }
                progress.dismiss()
                if (!activity.isFinishing && !activity.isDestroyed) install(activity)
            } catch (_: Exception) {
                progress.dismiss()
                if (!activity.isFinishing && !activity.isDestroyed) Toast.makeText(activity, "下载失败或 APK 与当前应用不匹配，请重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun install(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(activity).setTitle("允许安装更新").setMessage("请在系统设置中允许此应用安装未知应用，返回后继续安装。")
                .setNegativeButton("取消", null).setPositiveButton("前往设置") { _, _ ->
                    pendingInstall = true
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                }.show()
            return
        }
        pendingInstall = false
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", apk(activity))
        activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    @JvmStatic fun resumeInstall(activity: Activity) {
        if (pendingInstall && (Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()) && apk(activity).exists()) install(activity)
    }
}
