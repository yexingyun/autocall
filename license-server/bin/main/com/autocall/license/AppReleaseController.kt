package com.autocall.license

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.*
import java.net.URI

data class AppReleaseRequest(val versionCode: Int, val versionName: String, val downloadUrl: String, val releaseNotes: String = "")
data class AppRelease(val versionCode: Int, val versionName: String, val downloadUrl: String, val releaseNotes: String, val publishedAt: String)

@RestController
@RequestMapping("/api/v1")
class AppReleaseController(private val jdbc: JdbcTemplate) {
    private fun releases() = jdbc.query("SELECT version_code, version_name, download_url, release_notes, published_at FROM app_releases ORDER BY version_code DESC") { row, _ ->
        AppRelease(row.getInt("version_code"), row.getString("version_name"), row.getString("download_url"), row.getString("release_notes"), row.getString("published_at"))
    }

    @GetMapping("/app-release")
    fun latest(): Map<String, AppRelease?> = mapOf("release" to releases().firstOrNull())

    @GetMapping("/admin/app-releases")
    @PreAuthorize("hasRole('ADMIN')")
    fun list() = releases()

    @PostMapping("/admin/app-releases")
    @PreAuthorize("hasRole('ADMIN')")
    fun publish(@RequestBody request: AppReleaseRequest): AppRelease {
        val url = try { URI(request.downloadUrl.trim()) } catch (_: Exception) { null }
        if (request.versionCode <= 0 || request.versionName.isBlank() || request.versionName.length > 80 || request.releaseNotes.length > 5000 || request.downloadUrl.length > 2048 || url?.scheme != "https" || url.host.isNullOrBlank() || url.userInfo != null) {
            throw ApiException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "请填写有效的版本号、版本名称和 HTTPS APK 直链。")
        }
        if (request.versionCode <= (jdbc.queryForObject("SELECT COALESCE(MAX(version_code), 0) FROM app_releases", Int::class.java) ?: 0)) {
            throw ApiException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "版本号必须高于已发布的版本。")
        }
        jdbc.update("INSERT INTO app_releases(version_code, version_name, download_url, release_notes) VALUES (?, ?, ?, ?)", request.versionCode, request.versionName.trim(), request.downloadUrl.trim(), request.releaseNotes.trim())
        return releases().first { it.versionCode == request.versionCode }
    }
}
