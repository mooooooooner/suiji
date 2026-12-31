package cn.suiji.ledger

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun validServer(value: String): Boolean {
    val url = value.trim().trimEnd('/').toHttpUrlOrNull() ?: return false
    return url.isHttps &&
        url.username.isEmpty() &&
        url.password.isEmpty() &&
        url.encodedPath == "/" &&
        url.query == null &&
        url.fragment == null
}

@Composable
private fun AccessPage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .background(palette.background)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().heightIn(max = 320.dp).aspectRatio(1.8f)) {
            Landscape(Modifier.matchParentSize())
            Box(
                Modifier.align(Alignment.TopCenter)
                    .widthIn(max = Size.form)
                    .fillMaxWidth()
                    .safeDrawingPadding()
                    .padding(horizontal = Space.s24, vertical = Space.s16)
            ) {
                Brand(large = true)
            }
        }
        Column(
            Modifier.widthIn(max = Size.form)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = Space.s24, vertical = Space.s24),
            verticalArrangement = Arrangement.spacedBy(Space.s24),
            content = content,
        )
    }
}

@Composable
fun Login(b: Book) {
    var url by rememberSaveable { mutableStateOf(b.prefs().getString("server", "").orEmpty()) }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var badUrl by remember { mutableStateOf(false) }
    var missingPassword by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun connect() {
        if (b.busy) return
        badUrl = !validServer(url)
        missingPassword = password.isEmpty()
        if (badUrl || missingPassword) return
        focus.clearFocus()
        show = false
        b.login(url.trim(), password)
    }
    AccessPage {
        Column(verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            Text("连接你的账本", style = fonts.headlineLarge)
            Text(
                if (b.shared.isEmpty()) "使用自托管服务器的地址和密码登录" else "登录后将导入分享的 ${b.shared.size} 张截图",
                color = muted,
                style = fonts.bodyMedium,
            )
        }
        val fields =
            OutlinedTextFieldDefaults.colors(
                focusedContainerColor = palette.surface,
                unfocusedContainerColor = palette.surface,
                errorContainerColor = palette.surface,
                unfocusedBorderColor = palette.outline,
                unfocusedLeadingIconColor = muted,
                focusedLeadingIconColor = palette.primary,
            )
        Column(verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            Text("服务器地址", style = fonts.titleMedium)
            OutlinedTextField(
                url,
                {
                    url = it
                    badUrl = false
                    b.loginError = ""
                },
                Modifier.fillMaxWidth().semantics { contentDescription = "服务器地址" },
                enabled = !b.busy,
                singleLine = true,
                placeholder = { Text("https://ledger.example.com") },
                leadingIcon = { Glyph(Symbol.Server, size = Size.smallIcon) },
                trailingIcon =
                    if (url.isEmpty()) null
                    else
                        ({
                            Tool(Symbol.Close, "清除地址", !b.busy) {
                                url = ""
                                badUrl = false
                                b.loginError = ""
                            }
                        }),
                isError = badUrl,
                shape = cornersUi.medium,
                colors = fields,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            )
            if (badUrl)
                Text(
                    "请填写以 https:// 开头的服务器地址，去掉路径和参数。",
                    color = palette.error,
                    style = fonts.bodyMedium,
                )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            Text("登录密码", style = fonts.titleMedium)
            OutlinedTextField(
                password,
                {
                    password = it
                    missingPassword = false
                    b.loginError = ""
                },
                Modifier.fillMaxWidth().semantics { contentDescription = "登录密码" },
                enabled = !b.busy,
                singleLine = true,
                placeholder = { Text("请输入账本密码") },
                leadingIcon = { Glyph(Symbol.Lock, size = Size.smallIcon) },
                trailingIcon = {
                    Tool(
                        if (show) Symbol.Hide else Symbol.Show,
                        if (show) "隐藏密码" else "显示密码",
                        !b.busy,
                    ) {
                        show = !show
                    }
                },
                isError = missingPassword,
                visualTransformation =
                    if (show) VisualTransformation.None else PasswordVisualTransformation(),
                shape = cornersUi.medium,
                colors = fields,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { connect() }),
            )
            if (missingPassword) Text("请填写登录密码", color = palette.error, style = fonts.bodyMedium)
        }
        if (b.loginError.isNotBlank()) NoticeLine(b.loginError, error = true)
        Column(verticalArrangement = Arrangement.spacedBy(Space.s16)) {
            PrimaryAction(
                if (b.busy) "正在连接…" else "打开账本",
                busy = b.busy,
                icon = Symbol.Arrow,
                action = ::connect,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement =
                    Arrangement.spacedBy(Space.s4, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(Symbol.Shield, tint = muted, size = 16.dp)
                Text("仅通过 HTTPS 加密连接", color = muted, style = fonts.bodySmall)
            }
        }
    }
}

@Composable
fun Locked(b: Book) {
    val activity = LocalContext.current as MainActivity
    AccessPage {
        Text("账本已锁定", style = fonts.headlineLarge)
        Column(verticalArrangement = Arrangement.spacedBy(Space.s12)) {
            if (Build.VERSION.SDK_INT >= 28)
                PrimaryAction("指纹或面容解锁") { activity.authenticate(true) }
            OutlinedButton(
                { activity.authenticate(false) },
                Modifier.fillMaxWidth().heightIn(min = Size.field),
                shape = cornersUi.medium,
            ) {
                Text("用手机锁屏密码解锁")
            }
            ConfirmAction("清除本机登录", "需要重新输入账本密码才能继续使用。", action = b::signOut)
        }
    }
}
