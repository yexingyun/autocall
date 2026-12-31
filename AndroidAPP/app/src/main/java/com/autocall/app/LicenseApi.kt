package com.autocall.app

import android.content.Context
import android.os.SystemClock
import com.autocall.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

internal data class LicenseStatus(
    val active: Boolean,
    val licenseType: String?,
    val expiresAt: Long?,
    val serverTime: Long,
)

internal data class SessionResult(
    val accessToken: String,
    val expiresAt: String,
)

internal class LicenseApi(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val baseUrl = BuildConfig.API_BASE_URL.trimEnd('/') + "/"

    suspend fun register(loginName: String, password: String): SessionResult {
        val body = JSONObject()
            .put("loginName", loginName)
            .put("trialDeviceId", DeviceIdentity.trialDeviceId(context))
            .put("password", password)
            .put("devicePublicKey", DeviceIdentity.publicKeyBase64())
            .put("deviceLabel", android.os.Build.MODEL ?: "Android device")
        return session(post("api/v1/auth/register", body))
    }

    suspend fun registerOrLoginDevice(): SessionResult {
        val publicKey = DeviceIdentity.publicKeyBase64()
        try {
            val challenge = post(
                "api/v1/auth/device/challenge",
                JSONObject().put("devicePublicKey", publicKey),
            )
            val nonce = challenge.getString("nonce")
            return session(
                post(
                    "api/v1/auth/device/login",
                    JSONObject()
                        .put("challengeId", challenge.getString("challengeId"))
                        .put("nonce", nonce)
                        .put("signature", DeviceIdentity.sign(nonce)),
                ),
            )
        } catch (failure: LicenseApiException) {
            if (failure.code != "DEVICE_NOT_REGISTERED") throw failure
        }

        return session(
            post(
                "api/v1/auth/register/device",
                JSONObject()
                    .put("trialDeviceId", DeviceIdentity.trialDeviceId(context))
                    .put("devicePublicKey", publicKey)
                    .put("deviceLabel", android.os.Build.MODEL ?: "Android device"),
            ),
        )
    }

    suspend fun login(loginName: String, password: String): SessionResult {
        val publicKey = DeviceIdentity.publicKeyBase64()
        try {
            return session(post("api/v1/auth/first-bind", JSONObject()
                .put("loginName", loginName).put("password", password)
                .put("trialDeviceId", DeviceIdentity.trialDeviceId(context))
                .put("devicePublicKey", publicKey).put("deviceLabel", android.os.Build.MODEL ?: "Android device")))
        } catch (failure: LicenseApiException) {
            if (failure.code != "FIRST_BIND_NOT_PENDING") throw failure
        }
        val challenge = post(
            "api/v1/auth/challenge",
            JSONObject().put("loginName", loginName).put("devicePublicKey", publicKey),
        )
        val nonce = challenge.getString("nonce")
        val login = post(
            "api/v1/auth/login",
            JSONObject()
                .put("loginName", loginName)
                .put("password", password)
                .put("challengeId", challenge.getString("challengeId"))
                .put("nonce", nonce)
                .put("signature", DeviceIdentity.sign(nonce)),
        )
        return session(login)
    }

    suspend fun rebindDevice(loginName: String, password: String): SessionResult =
        session(
            post(
                "api/v1/auth/rebind-device",
                JSONObject()
                    .put("loginName", loginName)
                    .put("password", password)
                    .put("devicePublicKey", DeviceIdentity.publicKeyBase64())
                    .put("deviceLabel", android.os.Build.MODEL ?: "Android device"),
            ),
        )

    suspend fun status(token: String): LicenseStatus {
        val json = get("api/v1/license/status", token)
        try {
            post("api/v1/auth/device/trial-identity", JSONObject().put("trialDeviceId", DeviceIdentity.trialDeviceId(context)), token)
        } catch (_: Exception) {
            // Existing accounts remain usable if migration recording temporarily fails.
        }
        return LicenseStatus(
            active = json.getBoolean("active"),
            licenseType = json.optString("licenseType").takeUnless { it == "null" || it.isBlank() },
            expiresAt = json.optString("expiresAt").toEpochMillis(),
            serverTime = json.getString("serverTime").toEpochMillis()
                ?: throw IOException("The server returned an invalid time."),
        )
    }

    suspend fun redeem(token: String, key: String) {
        post("api/v1/license/redeem", JSONObject().put("licenseKey", key), token)
    }

    suspend fun logout(token: String) {
        post("api/v1/auth/logout", JSONObject(), token)
    }

    suspend fun refresh(token: String): SessionResult =
        session(post("api/v1/auth/refresh", JSONObject(), token))

    private suspend fun post(path: String, json: JSONObject, token: String? = null): JSONObject =
        execute(path, json.toString(), token)

    private suspend fun get(path: String, token: String): JSONObject =
        execute(path, null, token)

    private suspend fun execute(path: String, json: String?, token: String?): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(baseUrl + path)
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (json != null) {
                builder.post(json.toRequestBody(JSON_MEDIA_TYPE))
            } else {
                builder.get()
            }
            val request = builder.build()
            client.newCall(request).execute().use { response ->
                val responseText = response.body?.string().orEmpty()
                val responseJson = responseText.takeIf(String::isNotBlank)?.let(::JSONObject)
                if (!response.isSuccessful) {
                    val code = responseJson?.optString("code").orEmpty()
                    val message = responseJson?.optString("message")
                        ?.takeIf(String::isNotBlank)
                        ?: "Request failed (${response.code}) at ${request.url.encodedPath}."
                    throw LicenseApiException(code, message)
                }
                responseJson ?: JSONObject()
            }
        }

    private fun session(json: JSONObject) = SessionResult(
        accessToken = json.getString("accessToken"),
        expiresAt = json.getString("expiresAt"),
    )

    private fun String?.toEpochMillis(): Long? =
        this?.takeIf(String::isNotBlank)?.let { Instant.parse(it).toEpochMilli() }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

internal class LicenseApiException(
    val code: String,
    override val message: String,
) : IOException(message)

internal object LicenseAccess {
    @JvmStatic
    fun cachedLicenseIsUsable(context: Context): Boolean =
        LicenseSessionStore(context.applicationContext).hasUsableOfflineLicense()

    @JvmStatic
    fun cachedLicenseLabel(context: Context): String {
        val cached = LicenseSessionStore(context.applicationContext).cachedLicense()
            ?: return "授权状态：待验证"
        val type = when (cached.licenseType) {
            "TRIAL" -> "试用授权"
            "CARD" -> "卡密授权"
            "ADMIN" -> "管理员授权"
            else -> "授权"
        }
        val elapsed = SystemClock.elapsedRealtime() - cached.checkedAt
        val remaining = cached.expiresAt - cached.serverTime - elapsed
        val timeLeft = when {
            remaining <= 0L -> "已到期"
            remaining >= 24 * 60 * 60 * 1000L -> "剩余 ${remaining / (24 * 60 * 60 * 1000L)} 天"
            else -> "剩余 ${maxOf(1L, remaining / (60 * 60 * 1000L))} 小时"
        }
        return "$type · $timeLeft"
    }

    @JvmStatic
    fun logout(context: Context, callback: Runnable) {
        kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
            val store = LicenseSessionStore(context.applicationContext)
            val token = store.token()
            try {
                if (token != null) LicenseApi(context.applicationContext).logout(token)
            } catch (_: IOException) {
                AppLog.write(context.applicationContext, "服务端注销请求失败，已清除本机授权会话。")
            } finally {
                store.clear()
                callback.run()
            }
        }
    }

    @JvmStatic
    fun check(context: Context, callback: java.util.function.Consumer<Boolean>) {
        kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
            val store = LicenseSessionStore(context.applicationContext)
            val token = store.token()
            if (token == null) {
                callback.accept(false)
                return@launch
            }
            try {
                val status = LicenseApi(context.applicationContext).status(token)
                if (store.token() != token) {
                    callback.accept(false)
                    return@launch
                }
                store.cacheLicense(status.active, status.licenseType, status.expiresAt, status.serverTime)
                callback.accept(status.active)
            } catch (failure: LicenseApiException) {
                if (failure.code == "UNAUTHENTICATED" || failure.code == "FORBIDDEN") {
                    if (store.token() == token) store.clear()
                    callback.accept(false)
                } else {
                    callback.accept(store.hasUsableOfflineLicense())
                }
            } catch (_: IOException) {
                callback.accept(store.hasUsableOfflineLicense())
            } catch (_: RuntimeException) {
                callback.accept(false)
            }
        }
    }
}
