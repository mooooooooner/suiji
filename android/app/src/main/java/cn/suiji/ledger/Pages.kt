package cn.suiji.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import org.json.JSONObject

val zone = ZoneId.of("Asia/Shanghai")
val types =
    linkedMapOf(
        "EXPENSE" to "支出",
        "INCOME" to "收入",
        "REFUND" to "退款",
        "RECEIVABLE" to "垫付",
        "TRANSFER" to "转账",
        "REPAYMENT" to "还款",
    )

fun JSONObject.dateTime() = Instant.parse(getString("occurred_at")).atZone(zone)

fun JSONObject.money(key: String) = yuan(optLong(key))

fun JSONObject.rate(key: String) =
    if (isNull(key)) "—" else String.format(Locale.CHINA, "%.1f%%", optDouble(key) * 100)

@Composable
fun Receipt(t: JSONObject, checked: Boolean? = null, click: () -> Unit) {
    val type = t.text("type")
    val recovery = type == "RECEIVABLE" && t.text("related_transaction_id").isNotEmpty()
    val plus = type == "INCOME" || type == "REFUND" || recovery
    val category = t.text("category").ifBlank { t.text("category_id") }
    val fund = t.text("category_id") == "公积金" && type == "INCOME"
    val label = if (fund) "专户收入" else if (recovery) "回款" else types[type].orEmpty()
    val merchant = if (fund) "公积金" else t.text("merchant").ifEmpty { category.ifEmpty { label } }
    val value =
        (if (plus) "+" else if (type == "EXPENSE") "−" else "") +
            t.money(if (t.has("value")) "value" else "amount")
    val symbol =
        when {
            fund -> Symbol.Wallet
            type == "REFUND" || recovery -> Symbol.Refund
            plus -> Symbol.Income
            type == "EXPENSE" -> Symbol.Expense
            else -> Symbol.Transfer
        }
    Surface(
        onClick = click,
        shape = cornersUi.large,
        color = palette.surface,
        modifier =
            Modifier.fillMaxWidth().semantics {
                if (checked != null) {
                    role = Role.Checkbox
                    selected = checked
                }
            },
        border = if (checked == true) BorderStroke(StrokeWidth.emphasis, palette.primary) else null,
    ) {
        Column(Modifier.padding(Space.s16), verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s12),
            ) {
                if (checked != null) Checkbox(checked, null)
                else
                    Surface(
                        shape = cornersUi.medium,
                        color = if (plus) palette.secondaryContainer else palette.surfaceContainer,
                    ) {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            Glyph(
                                symbol,
                                tint = if (plus) palette.primary else muted,
                                size = Size.smallIcon,
                            )
                        }
                    }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s4)) {
                    val amountColor = if (plus) palette.primary else palette.onSurface
                    val stack =
                        value.length > 13 ||
                            androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s8)) {
                        Text(
                            merchant,
                            Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = fonts.titleMedium,
                        )
                        if (!stack) Text(value, style = fonts.titleMedium, color = amountColor)
                    }
                    if (stack) FittedValue(value, color = amountColor)
                    val parts =
                        listOf(
                            t.dateTime().format(DateTimeFormatter.ofPattern("MM.dd HH:mm")),
                            label,
                            t.text("platform").takeUnless { it == "其他" }.orEmpty(),
                        )
                    Text(
                        parts.filter(String::isNotBlank).joinToString(" · "),
                        color = muted,
                        style = fonts.bodySmall,
                    )
                }
            }
            if (t.text("status") == "pending_review" && t.text("reason").isNotBlank())
                Text(t.text("reason"), color = palette.tertiary, style = fonts.bodyMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun History(b: Book) {
    val data = b.data("query_transactions")
    val total = data.optInt("total")
    var search by remember(b.search) { mutableStateOf(b.search) }
    val focus = LocalFocusManager.current
    fun applySearch() {
        focus.clearFocus()
        b.search = search.trim()
        b.offset = 0
        b.refresh()
    }
    val filtered = b.search.isNotEmpty() || b.constraints.length() > 0 || b.filter.isNotEmpty()
    var selecting by
        remember(b.key, b.filter, b.search, b.constraints, b.amortized, b.exclude) {
            mutableStateOf(false)
        }
    var selected by remember(selecting) { mutableStateOf(setOf<String>()) }
    var batch by remember { mutableStateOf(false) }
    if (batch)
        BatchDialog(b, selected, { batch = false }) {
            batch = false
            selecting = false
            b.offset = 0
            b.refresh()
        }
    key(b.offset, b.key, b.filter) {
        Page {
            item { Period(b) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        search,
                        { search = it.take(160) },
                        Modifier.weight(1f),
                        placeholder = {
                            Text("商户、分类、备注或标签", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        shape = cornersUi.medium,
                        singleLine = true,
                        leadingIcon = { Tool(Symbol.Search, "搜索", onClick = ::applySearch) },
                        trailingIcon =
                            if (search.isBlank()) null
                            else
                                ({
                                    Tool(Symbol.Close, "清除搜索") {
                                        search = ""
                                        if (b.search.isNotEmpty()) applySearch()
                                    }
                                }),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { applySearch() }),
                        colors =
                            OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = palette.surface,
                                unfocusedBorderColor = palette.outline,
                            ),
                    )
                    TextButton({ b.modal = "filters" }) {
                        Glyph(Symbol.Filter, size = Size.smallIcon)
                        Spacer(Modifier.width(Space.s4))
                        Text("筛选")
                    }
                }
                if (filtered) {
                    val filters =
                        listOf(
                            b.filter,
                            b.search,
                            if (b.constraints.length() > 0)
                                b.constraints.length().toString() + " 项条件"
                            else "",
                        )
                    TextButton({
                        b.clearFilter()
                        search = ""
                        b.refresh()
                    }) {
                        Text(
                            "清除 " + filters.filter { it.isNotBlank() }.joinToString(" · "),
                            Modifier.weight(1f, fill = false),
                            style = fonts.labelMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Glyph(Symbol.Close, size = Size.smallIcon)
                    }
                }
                if (selecting && b.matchesReport)
                    FlowRow {
                        TextButton(
                            {
                                val ids = selected + data.rows("items").map { it.text("id") }
                                if (ids.size > 500) b.message = "每次最多选择 500 笔" else selected = ids
                            },
                            enabled = !b.loading,
                        ) {
                            Text("全选本页")
                        }
                        TextButton({ selected = emptySet() }) { Text("清空") }
                        Button(
                            { batch = true },
                            shape = cornersUi.medium,
                            enabled = selected.isNotEmpty() && !b.loading,
                        ) {
                            Text("处理 ${selected.size} 笔")
                        }
                    }
            }
            if (!b.matchesReport) {
                item { ReportWait(b) }
                return@Page
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (b.amortized) "均摊" else "现金") +
                            (if (b.exclude) " · 已剔除一次性" else "") +
                            " · 共 $total 笔",
                        Modifier.weight(1f),
                        style = fonts.bodyMedium,
                        color = muted,
                    )
                    if (total > 0)
                        TextButton({ selecting = !selecting }, enabled = !b.loading) {
                            Text(if (selecting) "取消" else "批量")
                        }
                    TextButton({ b.modal = "trash" }) { Text("回收站") }
                }
            }
            if (total == 0)
                item {
                    if (filtered) EmptyState(Symbol.Search, "没有匹配的账单", "试试其他关键词或清除筛选。")
                    else EmptyState(Symbol.Receipt, "本期还没有账单", "点下方「记一笔」记录第一笔收支。")
                }
            items(data.rows("items")) { t ->
                val id = t.text("id")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Receipt(t, if (selecting) id in selected else null) {
                        if (b.loading) b.message = "正在刷新账单"
                        else if (!selecting) b.entry(t)
                        else if (id in selected) selected = selected - id
                        else if (selected.size < 500) selected = selected + id
                        else b.message = "每次最多选择 500 笔"
                    }
                }
            }
            item {
                Row {
                    if (b.offset > 0)
                        TextButton({
                            b.offset -= 100
                            b.refresh()
                        }) {
                            Text("上一页")
                        }
                    if (b.offset + 100 < total)
                        TextButton({
                            b.offset += 100
                            b.refresh()
                        }) {
                            Text("下一页")
                        }
                }
            }
        }
    }
}

@Composable
fun Trash(b: Book) {
    Text("回收站 · 30 天内可恢复", style = titleStyle)
    if (b.trash.isEmpty()) EmptyState(Symbol.Archive, "回收站为空")
    b.trash.forEach { t ->
        OutlinedButton({
            b.change { it.request("transactions/" + t.text("id") + "/restore", obj()) }
        }) {
            Text("恢复 " + t.text("merchant") + " " + t.money("amount"))
        }
    }
}

@Composable
fun Inbox(b: Book) {
    val c = LocalContext.current
    val pending = b.data("get_pending_and_anomalies").rows("pending")
    val enabled = b.config.optBoolean("ai_enabled")
    var queued by remember { mutableIntStateOf(Queue.count(c)) }
    LaunchedEffect(enabled) {
        while (true) {
            delay(5000)
            val count = Queue.count(c)
            if (
                queued != count ||
                    enabled && b.captures.any { it.text("state") in listOf("queued", "parsing") }
            )
                b.refresh()
            queued = count
        }
    }
    Page {
        if (queued > 0)
            item {
                Panel {
                    Heading("本机待同步 $queued 张") {
                        TextButton(
                            {
                                Queue.resume(c)
                                b.refresh()
                            },
                            enabled = !b.loading,
                        ) {
                            Text("重试同步")
                        }
                    }
                }
            }
        if (pending.isEmpty()) item { EmptyState(Symbol.Inbox, "没有待确认账单", "从相册分享账单截图，或使用「截屏记账」。") }
        else {
            item {
                Text(
                    "待核对 " + pending.size + " 笔 · 确认后计入账本",
                    color = muted,
                    style = fonts.bodyMedium,
                )
            }
            items(pending) { t -> Receipt(t) { b.entry(t) } }
        }
        if (!enabled) item { NoticeLine("识别模型未配置。截图仍会上传至你的服务器，配置后开始识别。") }
        if (b.captures.isNotEmpty()) item { Heading("识别进度") }
        items(b.captures) { file ->
            Panel {
                val state = file.text("state")
                val msg =
                    mapOf(
                        "queued" to "待识别",
                        "parsing" to "识别中",
                        "done" to "已处理",
                        "failed" to "未成功",
                    )[state]
                Text(file.text("created_at").take(10) + " · " + msg)
                TextButton({ b.screenshot = file.text("id") }) {
                    Text(if (file.isNull("thumbnail_at")) "查看原图" else "查看缩略图")
                }
                if (file.text("error").isNotEmpty()) Text(file.text("error"), color = palette.error)
                if (state == "failed")
                    TextButton({
                        b.change({ b.api?.let { api -> Queue.watch(c, api, file.text("id")) } }) {
                            it.request("captures/" + file.text("id") + "/retry", obj())
                        }
                    }) {
                        Text("重试识别")
                    }
                if (state == "done")
                    org.json.JSONArray(file.text("result")).rows().forEach { r ->
                        if (r.has("error")) {
                            Text(r.text("error"), color = palette.error)
                            return@forEach
                        }
                        Row {
                            TextButton({
                                b.change({ b.entry(it) }) {
                                    it.request("transactions/" + r.text("id"))
                                }
                            }) {
                                Text("查看账单")
                            }
                            if (r.has("undo_id"))
                                TextButton({
                                    b.change {
                                        it.request("merges/" + r.text("undo_id") + "/undo", obj())
                                    }
                                }) {
                                    Text("撤销合并")
                                }
                        }
                    }
            }
        }
    }
}
