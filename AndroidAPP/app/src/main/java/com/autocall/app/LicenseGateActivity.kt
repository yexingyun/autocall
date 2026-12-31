package com.autocall.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LicenseGateActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF285FA8),
                    secondary = Color(0xFF2E8B76),
                    background = Color(0xFFF3F6FB),
                    surface = Color.White,
                ),
            ) {
                LicenseGateScreen(
                    onAuthorized = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    },
                )
            }
        }
    }

    companion object {
        @JvmStatic
        fun checkLicense(context: android.content.Context, callback: java.util.function.Consumer<Boolean>) {
            LicenseAccess.check(context, callback)
        }
    }
}

private enum class GateMode(val title: String) {
    LOGIN("登录"),
    REGISTER("注册并领取试用"),
    REBIND("更换绑定设备"),
}

@Composable
private fun LicenseGateScreen(onAuthorized: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val sessionStore = remember { LicenseSessionStore(context.applicationContext) }
    val api = remember { LicenseApi(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf(GateMode.LOGIN) }
    var loginName by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var licenseKey by rememberSaveable { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var license by remember { mutableStateOf<LicenseStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showDeviceConfirmation by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val savedToken = sessionStore.token()
        token = savedToken
        if (savedToken != null) {
            try {
                val current = api.status(savedToken)
                sessionStore.cacheLicense(current.active, current.licenseType, current.expiresAt, current.serverTime)
                license = current
                if (current.active) {
                    onAuthorized()
                    return@LaunchedEffect
                }
            } catch (failure: IOException) {
                if (failure is LicenseApiException &&
                    (failure.code == "UNAUTHENTICATED" || failure.code == "FORBIDDEN")
                ) {
                    sessionStore.clear()
                    token = null
                    error = "登录状态已失效，请重新登录。"
                    loading = false
                    return@LaunchedEffect
                }
                if (sessionStore.hasUsableOfflineLicense()) {
                    onAuthorized()
                    return@LaunchedEffect
                }
                error = failure.message ?: "无法连接授权服务器，请检查网络后重试。"
            } catch (failure: RuntimeException) {
                error = failure.message ?: "无法读取授权状态，请重新登录。"
            }
        }
        loading = false
    }

    fun submitCredentials() {
        if (loginName.isBlank() || password.isBlank()) {
            error = "请输入账号和密码。"
            return
        }
        if (password.length < 8) {
            error = "密码至少需要 8 个字符。"
            return
        }
        working = true
        error = ""
        scope.launch {
            try {
                val result = when (mode) {
                    GateMode.LOGIN -> api.login(loginName.trim(), password)
                    GateMode.REGISTER -> api.register(loginName.trim(), password)
                    GateMode.REBIND -> api.rebindDevice(loginName.trim(), password)
                }
                sessionStore.saveToken(result.accessToken)
                token = result.accessToken
                val current = api.status(result.accessToken)
                sessionStore.cacheLicense(current.active, current.licenseType, current.expiresAt, current.serverTime)
                license = current
                if (current.active) onAuthorized()
                else error = "当前账号暂无有效授权，请输入代理提供的卡密开通。"
            } catch (failure: Exception) {
                error = errorText(failure)
            } finally {
                working = false
            }
        }
    }

    fun submitDeviceSession() {
        working = true
        error = ""
        scope.launch {
            try {
                val result = api.registerOrLoginDevice()
                sessionStore.saveToken(result.accessToken)
                token = result.accessToken
                val current = api.status(result.accessToken)
                sessionStore.cacheLicense(current.active, current.licenseType, current.expiresAt, current.serverTime)
                license = current
                if (current.active) onAuthorized()
                else error = "当前账号暂无有效授权，请输入代理提供的卡密开通。"
            } catch (failure: Exception) {
                error = errorText(failure)
            } finally {
                working = false
            }
        }
    }

    fun redeemKey() {
        val currentToken = token ?: return
        if (licenseKey.isBlank()) {
            error = "请输入卡密。"
            return
        }
        working = true
        error = ""
        scope.launch {
            try {
                api.redeem(currentToken, licenseKey.trim())
                val current = api.status(currentToken)
                sessionStore.cacheLicense(current.active, current.licenseType, current.expiresAt, current.serverTime)
                license = current
                if (current.active) onAuthorized()
                else error = "兑换完成，但当前授权尚未生效，请刷新后重试。"
            } catch (failure: Exception) {
                error = errorText(failure)
            } finally {
                working = false
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (loading) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(14.dp))
                Text("正在验证账号授权…", color = Color(0xFF777E91), fontSize = 14.sp)
            }
        } else {
            val focus = LocalFocusManager.current
            BoxWithConstraints(
                Modifier.fillMaxSize()
                    .background(Brush.linearGradient(listOf(Color(0xFFD8EAFF), Color(0xFFF6F8FF), Color(0xFFD7F5F0))))
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.Center,
            ) {
                val compact = maxHeight < 630.dp
                val showBrand = maxHeight >= 520.dp
                Column(
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = if (compact) 8.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 16.dp),
                ) {
                    if (showBrand) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Image(
                                painterResource(R.drawable.ic_launcher_foreground), null,
                                Modifier.size(if (compact) 44.dp else 56.dp).background(
                                    Brush.linearGradient(listOf(Color(0xFF427CFA), Color(0xFF1745AA))), RoundedCornerShape(30)
                                ),
                            )
                            Text("AutoCall", fontSize = 29.sp, fontWeight = FontWeight.Bold, color = Color(0xFF153465))
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = Color.White,
                        shadowElevation = 5.dp,
                        border = BorderStroke(1.dp, Color(0xFFE5EAF1)),
                    ) {
                        Column(
                            modifier = Modifier.padding(if (compact) 12.dp else 18.dp),
                            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp),
                        ) {
                            if (license != null && !license!!.active) {
                                Text(
                                    if (license!!.expiresAt == null) "暂无试用授权" else "试用或授权已到期",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF26364C),
                                )
                                Text(
                                    "请向你的代理购买卡密并在下方兑换。卡密价格由代理自行决定。",
                                    fontSize = 13.sp,
                                    color = Color(0xFF6D7B8E),
                                )
                                license!!.expiresAt?.let { expiry ->
                                    Text("到期时间：${formatTime(expiry)}", fontSize = 11.sp, color = Color(0xFF969CAD))
                                }
                                OutlinedTextField(
                                    value = licenseKey,
                                    onValueChange = { licenseKey = it.uppercase() },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("输入授权卡密") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                Button(
                                    onClick = ::redeemKey,
                                    enabled = !working && token != null,
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text(if (working) "正在兑换…" else "兑换卡密")
                                }
                                TextButton(
                                    onClick = {
                                        sessionStore.clear()
                                        token = null
                                        license = null
                                        mode = GateMode.LOGIN
                                        error = ""
                                    },
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                ) { Text("切换账号") }
                            } else {
                                Row(
                                    Modifier.fillMaxWidth().background(Color(0xFFEDF2FC), RoundedCornerShape(16.dp)).padding(4.dp),
                                ) {
                                    listOf(GateMode.LOGIN, GateMode.REGISTER).forEach { option ->
                                        val selected = mode == option
                                        Surface(
                                            selected = selected,
                                            onClick = { mode = option; error = "" },
                                            enabled = !working,
                                            modifier = Modifier.weight(1f).height(48.dp),
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (selected) Color.White else Color.Transparent,
                                            shadowElevation = if (selected) 2.dp else 0.dp,
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(if (option == GateMode.LOGIN) "登录" else "注册",
                                                    color = if (selected) Color(0xFF2156BF) else Color(0xFF637692),
                                                    fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                                if (mode == GateMode.REBIND) {
                                    Text("管理员批准解绑后，可在本机换绑。授权期限不变。", fontSize = 13.sp)
                                }
                                val fieldColors = OutlinedTextFieldDefaults.colors(
                                    unfocusedContainerColor = Color(0xFFF7FAFF),
                                    unfocusedBorderColor = Color(0xFFDCE5F3),
                                    unfocusedLabelColor = Color(0xFF546782),
                                )
                                OutlinedTextField(
                                    value = loginName,
                                    onValueChange = { loginName = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("账号") },
                                    colors = fieldColors,
                                    enabled = !working,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                var visible by remember(mode) { mutableStateOf(false) }
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("密码") },
                                    placeholder = { Text("至少 8 个字符") },
                                    colors = fieldColors,
                                    enabled = !working,
                                    trailingIcon = {
                                        TextButton(onClick = { visible = !visible }) { Text(if (visible) "隐藏" else "显示") }
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = {
                                        focus.clearFocus()
                                        if (!working) submitCredentials()
                                    }),
                                    singleLine = true,
                                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                                    shape = RoundedCornerShape(14.dp),
                                )
                                if (error.isNotBlank()) {
                                    Text(
                                        error,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFFFFF0F2), RoundedCornerShape(12.dp))
                                            .padding(11.dp),
                                        color = Color(0xFFAA4051),
                                        fontSize = 13.sp,
                                    )
                                }
                                Button(
                                    onClick = { focus.clearFocus(); submitCredentials() },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                                    enabled = !working,
                                    modifier = Modifier.fillMaxWidth().height(52.dp).background(
                                        Brush.horizontalGradient(listOf(Color(0xFF2454C7), Color(0xFF1677BD))),
                                        RoundedCornerShape(14.dp),
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text(if (working) "请稍候…" else mode.title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (error.isNotBlank() && license != null && !license!!.active) {
                                Text(error, color = Color(0xFFAA4051), fontSize = 12.sp)
                            }
                        }
                    }
                    if (license == null) {
                        Surface(
                            onClick = { focus.clearFocus(); showDeviceConfirmation = true },
                            enabled = !working,
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, Color.White),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFFE2F0FF), Color(0xFFCBF4ED))))
                                    .padding(horizontal = 18.dp, vertical = if (compact) 10.dp else 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("本机一键注册 / 登录", color = Color(0xFF12496D), fontWeight = FontWeight.Bold)
                                    Text("新设备领取试用，已注册设备直接登录", fontSize = 12.sp, color = Color(0xFF42657B))
                                }
                                Text("›", color = Color(0xFF126869), fontSize = 28.sp)
                            }
                        }
                        if (mode == GateMode.LOGIN) {
                            TextButton(enabled = !working, onClick = { mode = GateMode.REBIND; error = "" }) {
                                Text("更换绑定设备")
                            }
                        } else if (mode == GateMode.REGISTER) {
                            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                                Text("注册后将绑定本机并自动开始试用", fontSize = 13.sp, color = Color(0xFF49647B))
                            }
                        }
                    }
                    if (showDeviceConfirmation) {
                        AlertDialog(
                            onDismissRequest = { showDeviceConfirmation = false },
                            title = { Text("确认使用本机注册？") },
                            text = {
                                Text(
                                    "新设备将使用 Android Keystore 设备密钥创建账号并绑定本机，" +
                                        "自动领取一次平台配置的试用。已注册设备只会登录，不会重复领取；" +
                                        "更换设备需要联系管理员处理。",
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        showDeviceConfirmation = false
                                        submitDeviceSession()
                                    },
                                ) { Text("确认并继续") }
                            },
                            dismissButton = {
                                TextButton(onClick = { showDeviceConfirmation = false }) { Text("取消") }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun errorText(failure: Exception): String = when {
    failure is LicenseApiException && failure.code == "DEVICE_ALREADY_USED" ->
        "此设备已绑定其他账号，请联系管理员处理。"
    failure is LicenseApiException && failure.code == "DEVICE_CHANGE_NOT_APPROVED" ->
        "管理员尚未批准更换设备。"
    failure is LicenseApiException && failure.code == "DEVICE_MISMATCH" ->
        "账号已绑定其他设备，请联系管理员申请解绑。"
    failure is LicenseApiException && failure.code == "ACCOUNT_EXISTS" ->
        "该账号已注册，请切换到登录。"
    failure is LicenseApiException && failure.code == "INVALID_CREDENTIALS" ->
        "账号、密码或设备验证失败，请检查后重试。"
    failure is LicenseApiException && failure.code == "KEY_ALREADY_REDEEMED" ->
        "这张卡密已经兑换过。"
    failure is LicenseApiException && failure.code == "KEY_INVALID" ->
        "卡密无效，请核对后重试。"
    failure is LicenseApiException && failure.code == "KEY_UNAVAILABLE" ->
        "这张卡密已被冻结或不可使用，请联系代理。"
    else -> failure.message ?: "操作失败，请检查网络后重试。"
}

private fun formatTime(epochMillis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(epochMillis))
