package cn.suiji.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
private fun TypePicker(type: String, select: (String) -> Unit) {
    var more by remember { mutableStateOf(false) }
    val common = types.keys.take(3)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns =
            if (maxWidth.value < 232 * androidx.compose.ui.platform.LocalDensity.current.fontScale)
                2
            else 4
        Column(verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            (common + "more").chunked(columns).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Space.s8),
                ) {
                    row.forEach { id ->
                        val menu = id == "more"
                        val active = if (menu) type !in common else type == id
                        Box(Modifier.weight(1f)) {
                            Surface(
                                onClick = { if (menu) more = true else if (!active) select(id) },
                                modifier =
                                    Modifier.fillMaxWidth().heightIn(min = Size.tap).semantics {
                                        selected = active
                                    },
                                shape = cornersUi.medium,
                                color = if (active) palette.primary else palette.surfaceContainer,
                                contentColor = if (active) palette.onPrimary else muted,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        if (menu && !active) "更多"
                                        else types.getValue(if (menu) type else id),
                                        style = fonts.titleSmall,
                                    )
                                    if (menu) Glyph(Symbol.Down, size = 16.dp)
                                }
                            }
                            if (menu)
                                DropdownMenu(
                                    more,
                                    { more = false },
                                    shadowElevation = Elevation.popup,
                                ) {
                                    types.keys.drop(3).forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(types.getValue(option)) },
                                            onClick = {
                                                if (type != option) select(option)
                                                more = false
                                            },
                                        )
                                    }
                                }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AmountPad(onKey: (Char) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s8)) {
        listOf("123+", "456-", "789⌫", ".0清").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s8)) {
                row.forEach { ch ->
                    val op = ch in "+-⌫清"
                    Surface(
                        onClick = { onKey(ch) },
                        shape = cornersUi.medium,
                        color = if (op) palette.secondaryContainer else palette.surfaceContainer,
                        contentColor = if (op) palette.onSecondaryContainer else palette.onSurface,
                        modifier =
                            Modifier.weight(if (ch == '0') 2f else 1f)
                                .heightIn(min = Size.tap)
                                .semantics { role = Role.Button },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            when (ch) {
                                '⌫' -> Glyph(Symbol.DeleteKey, "退格")
                                '清' -> Text("清空", style = fonts.labelMedium)
                                else -> Text(ch.toString(), style = fonts.headlineSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryForm(b: Book) {
    val t = b.editing ?: obj()
    val key = t.text("id")
    val pending = t.text("status") == "pending_review"
    val accounts = b.config.rows("accounts")
    val cats = b.config.rows("categories")
    val prefs = b.prefs()
    var type by remember { mutableStateOf(t.text("type").ifEmpty { "EXPENSE" }) }
    var amount by remember {
        mutableStateOf(if (t.has("amount")) decimal(t.getLong("amount")) else "")
    }
    var category by remember {
        mutableStateOf(
            t.text("category_id").ifEmpty {
                val last = prefs.getString("category", "")
                cats
                    .find { it.text("id") == last && it.text("group_name") !in listOf("收入", "往来") }
                    ?.text("id") ?: "餐饮"
            }
        )
    }
    var account by remember {
        mutableStateOf(
            t.text("account_id").ifEmpty {
                accounts
                    .find {
                        it.text("id") == prefs.getString("account", "bank") &&
                            it.text("kind") != "fund"
                    }
                    ?.text("id") ?: "bank"
            }
        )
    }
    var target by remember { mutableStateOf(t.text("target_account_id")) }
    var merchant by remember { mutableStateOf(t.text("merchant")) }
    var note by remember { mutableStateOf(t.text("note")) }
    var tags by remember {
        mutableStateOf(
            t.optJSONArray("tags")?.let { a ->
                List(a.length()) { a.getString(it) }.joinToString(" ")
            } ?: ""
        )
    }
    var billing by remember {
        mutableStateOf(if (t.optBoolean("period_override")) t.text("billing_period") else "")
    }
    var extra by remember { mutableStateOf(false) }
    var once by remember { mutableStateOf(t.optBoolean("is_non_recurring")) }
    var skipBudget by remember { mutableStateOf(t.optBoolean("is_exclude_from_budget")) }
    var months by remember { mutableStateOf(t.optInt("amortize_months", 1).toString()) }
    var basis by remember {
        mutableStateOf(once || skipBudget || months != "1" || billing.isNotBlank())
    }
    var platform by remember { mutableStateOf(t.text("platform").ifEmpty { "其他" }) }
    var followOrigin by remember { mutableStateOf(t.optBoolean("refund_to_origin")) }
    var related by remember { mutableStateOf(t.text("related_transaction_id")) }
    var template by remember { mutableStateOf("") }
    val context = LocalContext.current
    val fmt =
        DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    var date by remember {
        mutableStateOf(
            if (key.isBlank()) LocalDateTime.now(zone).format(fmt) else t.dateTime().format(fmt)
        )
    }
    val transfer = type == "TRANSFER" || type == "REPAYMENT"
    var rememberMerchant by remember { mutableStateOf(false) }
    var refundMonth by remember { mutableStateOf(b.period) }
    var refundOptions by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var refundPage by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var original by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(type, refundMonth, refundPage, search) {
        if (type != "REFUND") return@LaunchedEffect
        refundOptions = emptyList()
        more = false
        delay(260)
        try {
            val page =
                withContext(Dispatchers.IO) {
                    b.api?.report(
                        "query_transactions",
                        obj(
                            "period_key" to refundMonth,
                            "types" to JSONArray(listOf("EXPENSE")),
                            "merchant_keyword" to search.trim().takeIf { it.isNotEmpty() },
                            "offset" to refundPage * 50,
                        ),
                    )
                } ?: return@LaunchedEffect
            refundOptions = page.rows("items")
            more = page.optInt("total") > (refundPage + 1) * 50
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            b.message = "无法获取原消费，请检查网络"
        }
    }
    LaunchedEffect(type, related) {
        original = null
        if (type == "REFUND" && related.isNotEmpty()) {
            try {
                original = withContext(Dispatchers.IO) { b.api?.request("transactions/$related") }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                b.message = "无法读取关联消费"
            }
        }
    }
    val total = fen(amount)
    val path = "transactions/$key"
    Text(if (pending) "核对账单" else if (key.isBlank()) "记一笔" else "账单详情", style = titleStyle)
    t.optJSONArray("attachment_ids")?.let { ids ->
        FlowRow {
            repeat(ids.length()) { i ->
                TextButton({ b.screenshot = ids.getString(i) }) { Text("查看截图 " + (i + 1)) }
            }
        }
    }
    if (pending) {
        NoticeLine(t.text("reason").ifBlank { "请核对这笔账单" })
        if (t.has("foreign_currency"))
            Text(
                "原币 " + t.text("foreign_amount") + " " + t.text("foreign_currency") + "，下方请输入人民币实付。"
            )
        b.origin?.let { old ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(Space.s12)) {
                    listOf("原单" to old, "新单" to t).forEach { (name, r) ->
                        Text(
                            name + " · " + r.text("merchant") + "  " + r.money("amount"),
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            r.dateTime().format(fmt) + " · " + r.text("platform"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        FlowRow {
            ConfirmAction(if (b.origin == null) "跳过此笔" else "跳过，保留旧单", "这笔待确认账单将被忽略。", !b.busy) {
                b.change { it.request("$path/review", obj("action" to "skip")) }
            }
            if (b.origin != null)
                TextButton({
                    b.change({ r ->
                        b.close()
                        b.message = "已合并，可在设置中撤销"
                        b.prefs().edit().putString("undo", r.text("undo_id")).apply()
                    }) {
                        it.request("$path/review", obj("action" to "merge"))
                    }
                }) {
                    Text("合并补全")
                }
        }
    }
    if (key.isBlank()) {
        val templates = b.config.rows("templates")
        if (templates.isNotEmpty()) {
            var chosen by remember { mutableStateOf<JSONObject?>(null) }
            Pick("快捷记账模板", templates, "") { id -> chosen = templates.first { it.text("id") == id } }
            chosen?.let { item ->
                val v = JSONObject(item.getJSONObject("payload").toString())
                AlertDialog(
                    onDismissRequest = { chosen = null },
                    title = { Text("使用模板记账？") },
                    text = { Text(item.text("name") + " · " + v.money("amount") + "，使用当前时间入账。") },
                    confirmButton = {
                        TextButton(
                            {
                                chosen = null
                                v.remove("billing_period")
                                v.put("occurred_at", java.time.Instant.now().toString())
                                b.submit("transactions", v)
                            },
                            enabled = !b.busy,
                        ) {
                            Text("确认记账")
                        }
                    },
                    dismissButton = { TextButton({ chosen = null }) { Text("取消") } },
                )
            }
        }
    }
    TypePicker(type) {
        type = it
        followOrigin = false
        target = ""
        category =
            mapOf(
                    "INCOME" to "工资",
                    "EXPENSE" to "餐饮",
                    "TRANSFER" to "内部转账",
                    "REPAYMENT" to "信用还款",
                    "RECEIVABLE" to "垫付",
                    "REFUND" to "退款",
                )
                .getValue(type)
        related = ""
    }
    Column(Modifier.fillMaxWidth().padding(vertical = Space.s8)) {
        FittedValue(
            "¥ " + amount.ifEmpty { "0.00" },
            large = true,
            color = if (amount.isEmpty()) muted else palette.onSurface,
        )
        if (amount.any { it == '+' || it == '-' } && total != null)
            Text("合计 " + yuan(total), color = palette.primary)
        if (amount.isNotEmpty() && total == null && amount.last() !in ".+-")
            Text("合计不能为负数或超出限额", style = fonts.bodyMedium, color = palette.error)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s8)) {
        Box(Modifier.weight(1f)) {
            Pick(
                "分类",
                cats.sortedByDescending { it.text("id") == prefs.getString("category", "") },
                category,
            ) {
                category = it
            }
        }
        Box(Modifier.weight(1f)) {
            Pick(if (transfer) "转出账户" else "账户", accounts, account) {
                account = it
                if (target == it) target = ""
            }
        }
    }
    if (transfer) Pick("转入账户", accounts.filter { it.text("id") != account }, target) { target = it }
    if (type == "RECEIVABLE" || type == "REFUND") {
        val valid = if (type == "REFUND") "EXPENSE" else "RECEIVABLE"
        if (type == "REFUND") {
            fun move(n: Long) {
                refundPage = 0
                refundMonth = java.time.YearMonth.parse(refundMonth).plusMonths(n).toString()
            }
            FlowRow {
                TextButton({ move(-1) }) { Text("上期") }
                Text(refundMonth)
                TextButton({ move(1) }) { Text("下期") }
                if (refundPage > 0) TextButton({ refundPage-- }) { Text("上页") }
                if (more) TextButton({ refundPage++ }) { Text("下页") }
            }
            Field(search, "在此账期查找商户") {
                search = it
                refundPage = 0
            }
            original?.let { o ->
                Text(
                    "关联 " +
                        o.text("merchant") +
                        " " +
                        o.money("amount") +
                        " · " +
                        o.text("billing_period")
                )
                SwitchRow("冲减原消费月（跟随原单）", followOrigin) {
                    followOrigin = it
                    billing = ""
                }
            }
        }
        val choices =
            (if (type == "RECEIVABLE") b.advances
                else (listOfNotNull(original) + refundOptions).distinctBy { it.text("id") })
                .filter {
                    it.text("type") == valid &&
                        it.text("id") != key &&
                        it.text("related_transaction_id") == ""
                }
                .map {
                    obj(
                        "id" to it.text("id"),
                        "name" to
                            (it.text("merchant") +
                                " " +
                                it.money(if (it.has("remaining")) "remaining" else "amount") +
                                " " +
                                it.dateTime().toLocalDate()),
                    )
                }
        val default = if (type == "RECEIVABLE") "新增垫付或押金" else "不关联"
        Pick(
            if (type == "RECEIVABLE") "收回原垫付" else "原消费",
            listOf(obj("id" to "", "name" to default)) + choices,
            related,
        ) {
            related = it
        }
    }
    AmountPad { amount = amountKey(amount, it) }
    fun post() {
        val at =
            runCatching { LocalDateTime.parse(date, fmt).atZone(zone).toInstant().toString() }
                .getOrNull()
        if (at == null) {
            b.message = "请按年-月-日 时:分:秒填写"
            return
        }
        val v =
            obj(
                "type" to type,
                "account_id" to account,
                "amount" to total,
                "category_id" to category,
                "merchant" to merchant,
                "platform" to platform,
                "note" to note,
                "occurred_at" to at,
                "tags" to JSONArray(tags.split(" ", "，", ",").filter { it.isNotBlank() }),
                "amortize_months" to if (type == "EXPENSE") months.toIntOrNull() ?: 0 else 1,
                "is_non_recurring" to once,
                "is_exclude_from_budget" to skipBudget,
                "remember_merchant" to rememberMerchant,
            )
        v.put("refund_to_origin", type == "REFUND" && related.isNotBlank() && followOrigin)
        if (billing.isNotBlank()) v.put("billing_period", billing)
        else if (t.optBoolean("period_override")) v.put("billing_period", JSONObject.NULL)
        if (transfer) v.put("target_account_id", target)
        else if (t.has("target_account_id")) v.put("target_account_id", JSONObject.NULL)
        if (related.isNotEmpty()) v.put("related_transaction_id", related)
        else if (t.has("related_transaction_id")) v.put("related_transaction_id", JSONObject.NULL)
        if (template.isNotBlank() && !transfer && related.isBlank())
            v.put("template_name", template)
        when {
            pending -> b.submit("$path/review", obj("action" to "keep", "changes" to v))
            key.isNotBlank() -> b.submit(path, v, "PATCH")
            else -> b.submit("transactions", v)
        }
    }
    Disclosure(if (extra) "收起详情" else "商户、日期与更多选项", extra) { extra = !extra }
    if (extra) {
        Field(merchant, "商户") { merchant = it }
        if (t.text("merchant_raw").isNotBlank() && merchant.isNotBlank()) {
            Text("截图原文 · " + t.text("merchant_raw"), color = muted)
            SwitchRow("记住此类交易的商户名和分类", rememberMerchant) { rememberMerchant = it }
        }
        DateField("发生日期", date.take(10)) { date = it + date.drop(10) }
        Selector("北京时间", date.takeLast(8), Symbol.Calendar) {
            val time = LocalDateTime.parse(date, fmt)
            android.app
                .TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        date = time.withHour(hour).withMinute(minute).withSecond(0).format(fmt)
                    },
                    time.hour,
                    time.minute,
                    true,
                )
                .show()
        }
        Field(platform, "支付平台") { platform = it }
        Field(note, "备注") { note = it }
        Field(tags, "标签，以空格分隔") { tags = it }
        val options =
            listOfNotNull(
                billing.ifBlank { null },
                if (type == "EXPENSE" && months != "1") "均摊 $months 个月" else null,
                if (once) "一次性" else null,
                if (skipBudget) "排除预算" else null,
            )
        Disclosure((listOf("记账口径") + options).joinToString(" · "), basis) { basis = !basis }
        if (basis) {
            if (type != "REFUND" || related.isBlank() || !followOrigin)
                Field(billing, "手动归属月 YYYY-MM（留空自动）") { billing = it }
            if (type == "EXPENSE") Field(months, "均摊月数", KeyboardType.Number) { months = it }
            SwitchRow("一次性收支", once) { once = it }
            SwitchRow("排除预算", skipBudget) { skipBudget = it }
        }
        if (key.isBlank() && !transfer && related.isBlank())
            Field(template, "同时存为模板（可选）") { template = it }
    }
    val invalid =
        when {
            transfer && (target.isBlank() || account == target) -> "请选择不同的转入账户"
            type == "EXPENSE" && months.toIntOrNull() !in 1..120 -> "均摊月数须为 1 至 120"
            billing.isNotBlank() && runCatching { java.time.YearMonth.parse(billing) }.isFailure ->
                "归属月格式应为 YYYY-MM"
            else -> null
        }
    if (invalid != null) Text(invalid, color = palette.error, style = fonts.bodyMedium)
    val label =
        when {
            pending && b.origin != null -> "保留为独立一笔"
            pending -> "确认入账"
            key.isNotBlank() -> "保存修改"
            else -> "保存账单"
        }
    PrimaryAction(
        label,
        enabled = (total ?: 0) > 0 && invalid == null,
        busy = b.busy,
        action = ::post,
    )
    if (extra && key.isNotBlank())
        ConfirmAction("移入回收站", "删除后 30 天内可以恢复。", !b.busy) {
            b.change { it.request(path, null, "DELETE") }
        }
}
