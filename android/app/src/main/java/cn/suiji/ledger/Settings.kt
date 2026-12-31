package cn.suiji.ledger

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType

internal val homeSections =
    linkedMapOf(
        "budget" to "本期预算",
        "groups" to "净支出分布",
        "trend" to "节余趋势",
        "days" to "每日支出与年度热力图",
        "accounts" to "账户余额",
    )

@Composable
fun Settings(b: Book) {
    Heading("账本设置")
    Text(b.api?.origin.orEmpty(), color = muted, style = fonts.bodyMedium)
    Column {
        MenuRow("首页显示", Symbol.Overview) { b.modal = "appearance" }
        MenuRow("账期与大额预警", Symbol.Calendar) { b.modal = "period" }
        MenuRow("账户与期初余额", Symbol.Wallet) { b.modal = "accounts" }
        MenuRow("分类、标签、模板与商户", Symbol.Tag) { b.modal = "manage" }
        HorizontalDivider()
        MenuRow("隐私与导出", Symbol.Shield) { b.modal = "privacy" }
        MenuRow("截图与通知", Symbol.Camera) { b.modal = "capture" }
        var advanced by remember { mutableStateOf(false) }
        Disclosure("高级设置 · 运行记录与 MCP", advanced) { advanced = !advanced }
        if (advanced) {
            MenuRow("服务器运行记录", Symbol.Server) { b.modal = "ops" }
            MenuRow("MCP 只读令牌", Symbol.Key) { b.modal = "tokens" }
        }
    }
    val last = b.prefs().getString("undo", "").orEmpty()
    if (last.isNotEmpty())
        TextButton({
            b.change({
                b.prefs().edit().remove("undo").apply()
                b.close()
            }) {
                it.request("merges/$last/undo", obj())
            }
        }) {
            Text("撤销最近一次手动合并")
        }
    ConfirmAction("退出登录", "下次打开账本时需要重新登录。", !b.busy) {
        b.change({ b.signOut() }) { it.request("logout", obj()) }
    }
}

@Composable
fun HomeSettings(b: Book) {
    Heading("首页显示")
    Text("只保留你关心的内容。隐藏模块不影响账单、预算或提醒。", color = muted, style = fonts.bodyMedium)
    homeSections.forEach { (id, title) ->
        SwitchRow(title, id in b.home) { show ->
            b.home = if (show) b.home + id else b.home - id
            b.prefs().edit().putStringSet("home", b.home).apply()
        }
    }
}

@Composable
fun PeriodSettings(b: Book) {
    val s = b.config.getJSONObject("settings")
    var payday by remember { mutableStateOf(s.text("payday")) }
    var salary by remember { mutableStateOf(s.text("period_mode") == "salary") }
    var threshold by remember { mutableStateOf(decimal(s.optLong("large_amount"))) }
    Heading("账期与大额预警")
    SwitchRow("按发薪日划分账期", salary) { salary = it }
    Field(payday, "每月发薪日（1–31）", KeyboardType.Number) { payday = it }
    Field(threshold, "单笔大额预警（元）", KeyboardType.Decimal) { threshold = it }
    PrimaryAction(
        "保存设置",
        enabled = payday.toIntOrNull() in 1..31 && (fen(threshold) ?: 0) > 0,
        busy = b.busy,
    ) {
        val data =
            obj(
                "period_mode" to if (salary) "salary" else "calendar",
                "payday" to (payday.toIntOrNull() ?: 0),
                "large_amount" to (fen(threshold) ?: 0),
            )
        b.change({
            b.period = ""
            b.clearFilter()
            b.close()
        }) {
            it.request("settings", data, "PUT")
        }
    }
}

@Composable
fun CaptureSettings(b: Book) {
    val c = LocalContext.current
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            c.tip(if (it) "已允许通知" else "可在系统设置中开启")
        }
    Text("截图与通知", style = titleStyle)
    Text("仅在你点击磁贴时截屏一次，不监听屏幕内容，不读取其他应用输入。图片加密暂存在本机，联网后上传至你的服务器。配置模型后，服务器会把排队截图发给所选模型。")
    if (Build.VERSION.SDK_INT >= 30) {
        OutlinedButton({ c.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
            Text("管理截屏记账权限")
        }
        if (ScreenService.active != null)
            TextButton({
                ScreenService.active?.disableSelf()
                b.close()
            }) {
                Text("关闭截屏服务")
            }
    }
    if (Build.VERSION.SDK_INT >= 33)
        TextButton({ permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text("允许记账和预算通知")
        }
    Text("在下拉面板编辑磁贴，添加「截屏记账」。若系统限制后台同步，可允许自启动并解除电池限制。也可直接用相册分享。", color = muted)
}

@Composable
fun TokenSettings(b: Book) {
    Text("MCP · 只读令牌", style = titleStyle)
    var name by remember { mutableStateOf("") }
    var days by remember { mutableStateOf("90") }
    Field(name, "令牌名称") { name = it }
    Field(days, "有效天数（1–3650）", KeyboardType.Number) { days = it }
    PrimaryAction(
        "创建只读令牌",
        enabled = name.isNotBlank() && days.toIntOrNull() in 1..3650,
        busy = b.busy,
    ) {
        val data = obj("name" to name, "days" to (days.toIntOrNull() ?: 0))
        b.change({
            b.token = it.text("token")
            name = ""
        }) {
            it.request("tokens", data)
        }
    }
    if (b.token.isNotEmpty()) {
        Text("仅显示一次，长按复制后妥善保管。")
        SelectionContainer {
            Text(b.token, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
    }
    b.tokens.forEach { t ->
        Line(t.text("name"), t.text("expires_at").take(10) + " 到期")
        Text("最近调用 " + t.text("last_used_at").ifEmpty { "暂无" }, color = muted)
        ConfirmAction("吊销 " + t.text("name"), "使用此令牌的客户端将立即失去访问权限。", !b.busy) {
            b.change({ b.token = "" }) { it.request("tokens/" + t.text("id"), null, "DELETE") }
        }
    }
}

@Composable
fun Accounts(b: Book) {
    val rows = b.config.rows("accounts")
    var active by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var opening by remember { mutableStateOf("0") }
    var kind by remember { mutableStateOf("cash") }
    val kinds = linkedMapOf("cash" to "现金及储蓄", "fund" to "公积金", "credit" to "信用账户")
    Text("账户与期初余额", style = titleStyle)
    Pick("编辑", listOf(obj("name" to "新增账户", "id" to "")) + rows, active) { key ->
        active = key
        val item = rows.find { it.text("id") == key }
        kind = item?.text("kind") ?: "cash"
        name = item?.text("name").orEmpty()
        opening = decimal(item?.optLong("opening") ?: 0L)
    }
    Field(name, "账户名称") { name = it }
    if (active.isEmpty())
        Chips(kinds.values.toList(), kinds.getValue(kind)) { value ->
            kind = kinds.entries.first { it.value == value }.key
        }
    Field(opening, "期初余额（元，欠款填负数）", KeyboardType.Text) { opening = it }
    Text("修改期初余额会重新计算当前余额，不影响收支。", color = muted)
    PrimaryAction("保存账户", enabled = name.isNotBlank(), busy = b.busy) {
        val n = fen(opening.removePrefix("-"))
        if (n == null) {
            b.message = "请检查余额"
            return@PrimaryAction
        }
        val data =
            obj("name" to name, "kind" to kind, "opening" to if (opening.startsWith("-")) -n else n)
        b.change {
            if (active.isEmpty()) it.request("accounts", data)
            else it.request("accounts/$active", data, "PUT")
        }
    }
    if (active.isNotEmpty() && active != "bank" && active != "fund")
        RemoveItem(b, "accounts/$active", "账户")
}
