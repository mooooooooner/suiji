package cn.suiji.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import org.json.JSONObject

@Composable
fun Period(b: Book) {
    val title =
        if (b.annual) b.key + "年"
        else b.key.take(4) + "年" + b.period.takeLast(2).trimStart('0') + "月"
    @Composable
    fun arrows(modifier: Modifier) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Tool(Symbol.Back, if (b.annual) "上一年" else "上个月") { b.move(-1) }
            Text(title, Modifier.weight(1f, fill = false), style = fonts.titleMedium)
            Tool(Symbol.Next, if (b.annual) "下一年" else "下个月") { b.move(1) }
        }
    }
    @Composable
    fun modes() {
        Row(
            Modifier.selectableGroup().background(palette.surfaceContainerHighest, cornersUi.medium)
        ) {
            listOf("月", "年").forEachIndexed { i, name ->
                val active = b.annual == (i == 1)
                Box(
                    Modifier.size(Size.tap)
                        .selectable(active, role = Role.Tab) {
                            if (!active) {
                                b.annual = !b.annual
                                b.clearFilter()
                                b.refresh()
                            }
                        }
                        .padding(Space.s4)
                        .background(
                            if (active) palette.surface else Color.Transparent,
                            cornersUi.small,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name,
                        style = fonts.titleSmall,
                        color = if (active) palette.primary else muted,
                    )
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width =
            rememberTextMeasurer().measure(title, fonts.titleMedium, softWrap = false).size.width
        if (
            width + with(LocalDensity.current) { Size.tap.roundToPx() * 4 } > constraints.maxWidth
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                arrows(Modifier)
                modes()
            }
        } else
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                arrows(Modifier.weight(1f))
                modes()
            }
    }
}

@Composable
fun FittedValue(value: String, large: Boolean = false, color: Color = LocalContentColor.current) {
    val measurer = rememberTextMeasurer()
    val styles =
        if (large)
            listOf(
                fonts.displayLarge,
                fonts.displayMedium,
                fonts.displaySmall,
                fonts.headlineLarge,
                fonts.headlineMedium,
                fonts.headlineSmall,
                fonts.titleLarge,
                fonts.titleMedium,
                fonts.titleSmall,
                fonts.labelSmall,
            )
        else listOf(fonts.titleLarge, fonts.titleMedium, fonts.titleSmall, fonts.labelSmall)
    BoxWithConstraints {
        val style =
            styles.firstOrNull {
                measurer.measure(value, it, softWrap = false).size.width <= constraints.maxWidth
            }
        if (style != null) Text(value, style = style, color = color)
        else
            Text(
                value,
                Modifier.horizontalScroll(rememberScrollState()),
                softWrap = false,
                style = styles.last(),
                color = color,
            )
    }
}

@Composable
fun Dashboard(b: Book) {
    var details by rememberSaveable(b.key) { mutableStateOf(false) }
    val summary = b.data("get_surplus_summary")
    val meta = summary.optJSONObject("meta") ?: obj()
    val accounts = b.data("get_account_balances")
    Page {
        item { Period(b) }
        if (!b.matchesReport) {
            item { ReportWait(b) }
            return@Page
        }
        item { Surplus(b, summary, meta, details) { details = !details } }
        if (!b.annual && "budget" in b.home) item { Budget(b) }
        if ("groups" in b.home) item { Breakdown(b) }
        if ("trend" in b.home) item { Trend(b) }
        if ("days" in b.home && meta.has("start_date")) item { SpendingDays(b, summary, meta) }
        if ("accounts" in b.home)
            item {
                Panel {
                    Heading("当前账户") { Tool(Symbol.Settings, "管理账户") { b.modal = "accounts" } }
                    accounts.rows("accounts").forEach { Line(it.text("name"), it.money("balance")) }
                    if (accounts.optLong("receivable") != 0L)
                        Line("待收回垫付及押金", accounts.money("receivable"))
                    HorizontalDivider()
                    Line("净资产", accounts.money("net_assets"), true)
                }
            }
    }
}

@Composable
fun ReportWait(b: Book) {
    if (b.loading) Text("正在更新…", Modifier.padding(Space.s16), color = muted)
    else
        EmptyState(Symbol.Refresh, "未能更新账期", b.refreshError) {
            TextButton(b::refresh) { Text("重试") }
        }
}

@Composable
private fun AmountPair(
    first: String,
    second: String,
    content: @Composable (Int, Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = fonts.titleSmall
        val required =
            listOf(first, second).maxOf { measurer.measure(it, style, softWrap = false).size.width }
        if (
            required * 2 + with(LocalDensity.current) { Space.s12.roundToPx() } >
                constraints.maxWidth
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s12)) {
                repeat(2) { content(it, Modifier.fillMaxWidth()) }
            }
        } else
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s12)) {
                repeat(2) { content(it, Modifier.weight(1f)) }
            }
    }
}

@Composable
private fun Surplus(
    b: Book,
    s: JSONObject,
    meta: JSONObject,
    details: Boolean,
    toggle: () -> Unit,
) {
    val current = !b.annual && b.config.text("current_period") == b.period
    val forecast = b.data("get_surplus_forecast")
    val period = if (meta.text("period_mode") == "salary") "发薪日账期" else "自然账期"
    val basis = if (b.amortized) "均摊后节余" else "现金可用节余"
    Surface(shape = cornersUi.extraLarge, color = palette.surface) {
        Column {
            Surface(shape = cornersUi.extraLarge, color = Hero.base, contentColor = Hero.ink) {
                Column {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val amount = s.money("cash_surplus")
                        val width =
                            rememberTextMeasurer()
                                .measure(amount, fonts.titleMedium, softWrap = false)
                                .size
                                .width
                        val wide =
                            width + with(LocalDensity.current) { Space.s24.roundToPx() } >
                                constraints.maxWidth * .72f
                        Landscape(Modifier.matchParentSize(), onCard = true, wideText = wide)
                        Column(
                            Modifier.fillMaxWidth(if (wide) 1f else .72f)
                                .padding(end = if (wide) Space.s16 else 0.dp)
                                .padding(start = Space.s24, top = Space.s24, bottom = Space.s16),
                            verticalArrangement = Arrangement.spacedBy(Space.s4),
                        ) {
                            Text(
                                basis + if (b.exclude) " · 已剔除一次性" else "",
                                style = fonts.labelMedium,
                                color = Hero.soft,
                            )
                            FittedValue(amount, large = true)
                            if (!s.isNull("surplus_rate"))
                                Text(
                                    "节余率  " + s.rate("surplus_rate"),
                                    style = fonts.titleSmall,
                                    color = Hero.accent,
                                )
                        }
                    }
                    Column(
                        Modifier.padding(start = Space.s24, end = Space.s24, bottom = Space.s24),
                        verticalArrangement = Arrangement.spacedBy(Space.s16),
                    ) {
                        val amounts = listOf(s.money("cash_income"), s.money("net_expense"))
                        AmountPair(amounts[0], amounts[1]) { index, modifier ->
                            Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s4)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Space.s4),
                                ) {
                                    Glyph(
                                        if (index == 0) Symbol.Income else Symbol.Expense,
                                        tint = Hero.soft,
                                        size = 16.dp,
                                    )
                                    Text(
                                        if (index == 0) "到手收入" else "净支出",
                                        style = fonts.bodyMedium,
                                        color = Hero.soft,
                                    )
                                }
                                FittedValue(amounts[index])
                            }
                        }
                        HorizontalDivider(color = Hero.ink.copy(alpha = .24f))
                        Text(
                            period +
                                "  ·  " +
                                meta.text("start_date") +
                                " 至 " +
                                meta.text("end_date"),
                            style = fonts.bodySmall,
                            color = Hero.soft,
                        )
                    }
                }
            }
            Column(Modifier.padding(horizontal = Space.s16)) {
                Column(
                    Modifier.fillMaxWidth()
                        .semantics { stateDescription = if (details) "已展开" else "已收起" }
                        .clickable(role = Role.Button, onClick = toggle)
                        .padding(vertical = Space.s16),
                    verticalArrangement = Arrangement.spacedBy(Space.s12),
                ) {
                    val amounts = listOf(s.money("fund_income"), s.money("comprehensive_surplus"))
                    AmountPair(amounts[0], amounts[1]) { index, modifier ->
                        Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s4)) {
                            Text(
                                if (index == 0) "公积金入账" else "综合节余",
                                color = muted,
                                style = fonts.bodyMedium,
                            )
                            FittedValue(amounts[index])
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "统计选项与节余明细",
                            Modifier.weight(1f),
                            style = fonts.labelMedium,
                            color = palette.primary,
                        )
                        Glyph(
                            if (details) Symbol.Up else Symbol.Down,
                            tint = palette.primary,
                            size = Size.smallIcon,
                        )
                    }
                }
                if (details)
                    Column(
                        Modifier.padding(bottom = Space.s16),
                        verticalArrangement = Arrangement.spacedBy(Space.s12),
                    ) {
                        HorizontalDivider()
                        SwitchRow("按月均摊房租等支出", b.amortized) {
                            b.amortized = it
                            b.prefs().edit().putBoolean("amortized", it).apply()
                            b.refresh()
                        }
                        SwitchRow("剔除一次性收支", b.exclude) {
                            b.exclude = it
                            b.refresh()
                        }
                        Line("退款冲抵", s.money("refunds"))
                        Line("公积金专户支出", s.money("fund_payment"))
                        if (current) {
                            Line("预计月底节余 · 现金制", forecast.money("forecast"), true)
                            if (forecast.optLong("pending_income") != 0L)
                                Line("含待确认固定收入", forecast.money("pending_income"))
                            if (forecast.optLong("pending_expense") != 0L)
                                Line("含待确认固定支出", forecast.money("pending_expense"))
                        }
                        if (b.annual) Line("常态化月均节余", s.money("normal_monthly_average"))
                        else
                            Line(
                                "上年同期节余",
                                s.optJSONObject("last_year")?.money("cash_surplus") ?: "—",
                            )
                        Line("上期节余", s.optJSONObject("previous")?.money("cash_surplus") ?: "—")
                        Text(
                            "到手收入减去净支出得到节余。综合节余再加上公积金入账，减去专户支出。",
                            style = fonts.bodySmall,
                            color = muted,
                        )
                    }
            }
        }
    }
}

@Composable
private fun Meter(progress: Float, ink: Color) {
    val fraction = progress.coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth()
            .height(Space.s8)
            .background(palette.surfaceContainerHighest, cornersUi.extraSmall)
            .progressSemantics(fraction)
    ) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(ink, cornersUi.extraSmall))
    }
}

@Composable
fun Budget(b: Book, showPeriod: Boolean = false) {
    val status = b.data("get_budget_status")
    val reportedMonth = status.optJSONObject("meta")?.text("period_key")
    if (reportedMonth != b.period || b.period.isBlank()) {
        Panel {
            Heading(if (b.period.isBlank()) "月度预算" else b.period + " 月度预算")
            ReportWait(b)
        }
        return
    }
    val entries = status.rows("items")
    val pools = status.rows("pools")
    val first = entries.firstOrNull()
    var expanded by rememberSaveable(b.period) { mutableStateOf(false) }
    Panel {
        Heading(if (showPeriod) b.period + " 月度预算" else "本期预算") {
            TextButton({ b.modal = "budget" }, enabled = !b.loading) {
                Text(if (first == null) "设置预算" else "调整", style = fonts.labelMedium)
            }
        }
        if (first == null) Text("设置支出上限，查看每天还能花多少。", style = fonts.bodyMedium, color = muted)
        else {
            BudgetUse(first, true)
            val remaining = first.optLong("remaining")
            Line(
                if (remaining < 0) "超支金额" else "剩余额度",
                yuan(abs(remaining)),
                true,
                danger = remaining < 0,
            )
            if (remaining >= 0 && status.optInt("days_left") > 0)
                Line("日均可用", first.money("daily_available"))
            if (status.optLong("target") > 0) Line("储蓄目标", status.money("target"))
        }
        if (entries.size > 1 || pools.isNotEmpty()) {
            Disclosure("分项与专项预算", expanded) { expanded = !expanded }
            if (expanded) {
                entries.drop(1).forEach { BudgetUse(it, false) }
                pools.forEach { pool ->
                    Line(
                        pool.text("name") + " · #" + pool.text("tag"),
                        pool.money("used") + " / " + pool.money("amount"),
                    )
                    Text(
                        pool.text("start_month") + " 至 " + pool.text("end_month") + " · 截至本期",
                        color = muted,
                        style = fonts.bodySmall,
                    )
                }
            }
        }
        if (showPeriod) MenuRow("管理年度与专项预算", Symbol.Tag) { b.modal = "pools" }
    }
}

@Composable
private fun BudgetUse(row: JSONObject, total: Boolean) {
    val pct = row.optDouble("pct", 0.0).toFloat()
    val fast = row.optJSONArray("warnings")?.toString()?.contains("支出过快") == true
    val ink =
        when {
            pct >= 1 -> palette.error
            pct >= .7f || fast -> palette.tertiary
            else -> palette.primary
        }
    val state =
        when {
            row.optLong("remaining") < 0 -> "已超支"
            pct >= 1 -> "已用完"
            fast -> "支出过快"
            else -> "已用"
        }
    Line(if (total) "现金支出" else row.text("name"), row.money("used") + " / " + row.money("limit"))
    Meter(pct, ink)
    Text(state + " " + row.rate("pct"), color = ink, style = fonts.labelMedium)
    if (row.optLong("carried") > 0) Line("含上期结转", row.money("carried"))
}

@Composable
private fun Breakdown(b: Book) {
    val groups = b.data("get_category_breakdown").rows("items")
    val dims =
        linkedMapOf("category" to "分类", "group" to "大组", "platform" to "平台", "merchant" to "商户")
    var all by rememberSaveable(b.dimension, b.key) { mutableStateOf(false) }
    Panel {
        Heading("净支出分布")
        Chips(dims.values.toList(), dims.getValue(b.dimension)) { name ->
            b.dimension = dims.entries.first { it.value == name }.key
            b.refresh()
        }
        if (groups.isEmpty()) Text("本期还没有支出。", color = muted, style = fonts.bodyMedium)
        (if (all) groups else groups.take(5)).forEach { group ->
            Column(
                Modifier.fillMaxWidth().clickable(
                    enabled = !b.loading,
                    role = Role.Button,
                    onClickLabel = "查看账单",
                ) {
                    b.drill(b.dimension, group.text("name"))
                },
                verticalArrangement = Arrangement.spacedBy(Space.s8),
            ) {
                Line(
                    group.text("name") + " · " + group.optInt("count") + " 笔",
                    group.money("amount"),
                )
                Meter(group.optDouble("share", 0.0).toFloat(), palette.primary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (b.annual) "同比 " else "环比 ") + group.money("change"),
                        Modifier.weight(1f),
                        color = muted,
                        style = fonts.bodySmall,
                    )
                    Glyph(Symbol.Next, tint = muted, size = 16.dp)
                }
            }
        }
        if (groups.size > 5)
            Disclosure(if (all) "收起" else "全部 ${groups.size} 项", all) { all = !all }
    }
}

@Composable
private fun Trend(b: Book) {
    val trend = b.data("get_monthly_trend").rows("items")
    val high = trend.maxOfOrNull { abs(it.optLong("cash_surplus")) }?.coerceAtLeast(1) ?: 1
    Panel {
        Heading("节余趋势")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            trend.forEach { r ->
                val n = r.optLong("cash_surplus")
                val month = r.text("month")
                Column(
                    Modifier.width(Size.tap)
                        .semantics { contentDescription = month + " 节余 " + yuan(n) }
                        .clickable(role = Role.Button, onClickLabel = "查看月度概览") {
                            b.period = month
                            b.annual = false
                            b.clearFilter()
                            b.refresh()
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.height(96.dp), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            Modifier.width(Space.s16)
                                .height((4 + 92f * abs(n) / high).dp)
                                .background(
                                    when {
                                        n < 0 -> palette.error
                                        n == 0L -> palette.surfaceContainerHighest
                                        else -> palette.primary
                                    },
                                    cornersUi.small,
                                )
                        )
                    }
                    Text(
                        (if (n < 0) "−" else "") + month.takeLast(2) + "月",
                        color = if (n < 0) palette.error else muted,
                        style = fonts.labelSmall,
                    )
                }
            }
        }
        Text("负号表示赤字。点按月份查看详情。", color = muted, style = fonts.bodySmall)
    }
}
