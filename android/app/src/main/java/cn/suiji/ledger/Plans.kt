package cn.suiji.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import java.time.LocalDate
import org.json.JSONObject

private val kinds =
    linkedMapOf(
        "工资" to "salary",
        "房租" to "expense",
        "押金" to "deposit",
        "订阅会员" to "subscription",
        "其他支出" to "expense",
        "其他收入" to "income",
        "公积金" to "housing_fund",
        "信用还款" to "repayment",
    )

private fun JSONObject.fundTotal() =
    optLong("fund_total", optLong("personal_fund") + optLong("employer_fund"))

@Composable
fun Plans(b: Book) {
    val data = b.data("get_recurring_items")
    val rules = data.rows("items")
    Page {
        item {
            Heading("定期收支") {
                Button(
                    {
                        b.editing = null
                        b.modal = "rule"
                    },
                    shape = cornersUi.medium,
                ) {
                    Glyph(Symbol.Plus, size = Size.smallIcon)
                    Spacer(Modifier.width(Space.s4))
                    Text("新建计划")
                }
            }
        }
        if (rules.isEmpty())
            item { Panel { EmptyState(Symbol.Calendar, "还没有定期计划", "添加工资或房租，到期时提醒你核对。") } }
        items(rules, key = { it.text("id") }) { r ->
            Panel {
                val salary = r.optJSONObject("salary")
                val interval = r.optInt("interval")
                val period =
                    if (r.text("kind") == "deposit") "一次性"
                    else if (r.text("unit") == "day") "每 $interval 天"
                    else if (interval == 1) "每月" else "每 $interval 个月"
                Heading(r.text("name"))
                Line(if (salary != null) "实际到手" else "每次金额", r.money("amount"), true)
                if (salary != null) Line("公积金入账", yuan(salary.fundTotal()))
                else if (interval > 1) Line("折算每月", r.money("monthly_cost"))
                val mode =
                    when {
                        r.text("kind") == "repayment" -> "仅提醒"
                        r.text("mode") == "auto_post" -> "自动入账"
                        else -> "到期待确认"
                    }
                Text(
                    r.text("start_date") + " 起 · $period · $mode",
                    color = muted,
                    style = fonts.bodyMedium,
                )
                Row {
                    TextButton({
                        b.editing = r
                        b.modal = "rule"
                    }) {
                        Text(if (salary != null) "调整工资" else "调整计划")
                    }
                    ConfirmAction("停止计划", "停止后将不再生成「${r.text("name")}」的账单。已入账记录会保留。", !b.busy) {
                        b.change { it.request("rules/" + r.text("id"), null, "DELETE") }
                    }
                }
            }
        }
        val upcoming = data.rows("upcoming")
        if (upcoming.isNotEmpty())
            item {
                Panel {
                    Heading("未来 30 天")
                    upcoming.forEach {
                        Line(
                            it.text("due").takeLast(5) + "  " + it.text("name"),
                            it.money("amount"),
                        )
                    }
                }
            }
        item { Budget(b, showPeriod = true) }
    }
}

internal class PayDraft(private val original: JSONObject, private val cash: Long) {
    private val fund = original.fundTotal()
    var takeHome by mutableStateOf(if (cash > 0) decimal(cash) else "")
    var deposits by mutableStateOf(if (fund > 0) decimal(fund) else "")
    var detailed by mutableStateOf(false)
    val hasPayslip = original.has("earnings")
    val unchanged
        get() = fen(takeHome) == cash && fen(deposits.ifBlank { "0" }) == fund

    val income = entries("earnings", listOf("基本工资", "绩效及津贴"))
    val costs = entries("deductions", listOf("养老保险", "医疗保险", "失业保险", "个税", "其他扣款"))
    var personal by mutableStateOf(amount(original.optLong("personal_fund")))
    var employer by mutableStateOf(amount(original.optLong("employer_fund")))

    private fun amount(n: Long) = if (n > 0) decimal(n) else ""

    private fun entries(key: String, defaults: List<String>): MutableMap<String, String> {
        val data = original.optJSONObject(key) ?: obj()
        return mutableStateMapOf<String, String>().apply {
            (defaults + data.keys().asSequence()).distinct().forEach {
                put(it, if (data.has(it)) decimal(data.getLong(it)) else "")
            }
        }
    }

    fun payload(): JSONObject? {
        val account = original.text("fund_account_id").ifBlank { "fund" }
        if (!detailed) {
            if (hasPayslip && unchanged) return original
            val net = fen(takeHome)?.takeIf { it > 0 } ?: return null
            val total = fen(deposits.ifBlank { "0" }) ?: return null
            return obj("take_home" to net, "fund_total" to total, "fund_account_id" to account)
        }
        fun parse(values: Map<String, String>): JSONObject? {
            val rows = obj()
            for ((name, value) in values) if (value.isNotBlank())
                rows.put(name, fen(value) ?: return null)
            return rows
        }
        val earnings = parse(income) ?: return null
        val deductions = parse(costs) ?: return null
        val own = fen(personal.ifBlank { "0" }) ?: return null
        val company = fen(employer.ifBlank { "0" }) ?: return null
        val net = income.values.sumOf { fen(it) ?: 0L } - costs.values.sumOf { fen(it) ?: 0L } - own
        if (net !in 1L..1_000_000_000_000L || own + company > 1_000_000_000_000L) return null
        return obj(
            "earnings" to earnings,
            "deductions" to deductions,
            "personal_fund" to own,
            "employer_fund" to company,
            "fund_account_id" to account,
        )
    }
}

@Composable
private fun PayFields(draft: PayDraft, onModeChange: () -> Unit) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun switchMode() {
        focus.clearFocus()
        draft.detailed = !draft.detailed
        onModeChange()
    }
    if (draft.detailed) {
        TextButton(::switchMode) { Text("返回到手金额简记") }
        Text(
            "应发减去代扣和个人公积金即为到手金额，空项按 0 元。简记与明细分别暂存，只保存当前模式。",
            style = fonts.bodyMedium,
            color = muted,
        )
        listOf("应发" to draft.income, "代扣" to draft.costs).forEach { (title, values) ->
            Text("$title（元）", style = fonts.titleMedium)
            values.keys.forEach { name ->
                Field(values.getValue(name), name, KeyboardType.Decimal) { values[name] = it }
            }
        }
        Field(draft.personal, "个人公积金（元）", KeyboardType.Decimal) { draft.personal = it }
        Field(draft.employer, "单位公积金（元）", KeyboardType.Decimal) { draft.employer = it }
        draft.payload()?.let { data ->
            val net =
                draft.income.values.sumOf { fen(it) ?: 0L } -
                    draft.costs.values.sumOf { fen(it) ?: 0L } -
                    data.optLong("personal_fund")
            Line("实际到手", yuan(net), true)
            Line("公积金入账", yuan(data.fundTotal()))
        }
    } else {
        Field(draft.takeHome, "实际到手（元）", KeyboardType.Decimal) { draft.takeHome = it }
        Field(draft.deposits, "公积金入账合计（元，可选）", KeyboardType.Decimal) { draft.deposits = it }
        Text("到手金额无需再扣税。公积金填个人和单位合计，留空不记。", style = fonts.bodyMedium, color = muted)
        TextButton(::switchMode) { Text("改用工资条明细计算", style = fonts.labelMedium) }
        if (draft.hasPayslip && !draft.unchanged) NoticeLine("新版本只保存这两项金额，历史工资条保留。")
        else if (draft.hasPayslip) Text("金额未变，保留原工资条。", style = fonts.bodyMedium, color = muted)
    }
}

@Composable
fun RuleForm(b: Book, onModeChange: () -> Unit = {}) {
    val r = b.editing ?: obj()
    val editing = r.has("id")
    val today = LocalDate.now(zone)
    val payday = b.config.getJSONObject("settings").getInt("payday")
    val salaryDay = today.withDayOfMonth(minOf(today.lengthOfMonth(), payday))
    var category by remember { mutableStateOf(r.text("category_id").ifBlank { "工资" }) }
    val kind = if (editing) r.text("kind") else kinds.getValue(category)
    val salary = kind == "salary"
    val deposit = kind == "deposit"
    val expense = kind in listOf("expense", "subscription")
    val oldDate = r.text("start_date")
    val unit = r.text("unit").ifBlank { "month" }
    val start =
        when {
            !editing -> if (salary) salaryDay else today
            salary && unit == "month" -> {
                val previous = LocalDate.parse(oldDate)
                val next = previous.plusMonths(r.optLong("interval", 1))
                val month = maxOf(next.withDayOfMonth(1), today.withDayOfMonth(1))
                month.withDayOfMonth(
                    minOf(month.lengthOfMonth(), r.optInt("day_of_month", previous.dayOfMonth))
                )
            }
            else -> maxOf(today, LocalDate.parse(oldDate).plusDays(1))
        }
    var date by remember { mutableStateOf(start.toString()) }
    var name by remember { mutableStateOf(r.text("name")) }
    var account by remember { mutableStateOf(r.text("account_id").ifBlank { "bank" }) }
    var amount by remember { mutableStateOf(if (editing) decimal(r.optLong("amount")) else "") }
    val draft = remember { PayDraft(r.optJSONObject("salary") ?: obj(), r.optLong("amount")) }
    var every by remember { mutableStateOf(r.optInt("interval", 1).toString()) }
    var auto by remember { mutableStateOf(r.text("mode") == "auto_post") }
    var spread by remember { mutableStateOf(r.optInt("amortize_months") > 1) }
    var shift by remember { mutableStateOf(r.text("shift").ifBlank { "earlier" }) }
    val shifts = linkedMapOf("none" to "不调整", "earlier" to "提前至工作日", "later" to "顺延至工作日")
    var more by remember { mutableStateOf(false) }
    val accounts =
        b.config.rows("accounts").filter {
            when (kind) {
                "salary" -> it.text("kind") == "cash"
                "housing_fund" -> it.text("kind") == "fund"
                else -> true
            }
        }
    Heading(if (editing) "调整${r.text("name")}" else "新建定期计划")
    if (editing) Text("从生效日开始执行，已入账记录不变。", color = muted, style = fonts.bodyMedium)
    else
        Pick("计划类型", kinds.keys.map { obj("id" to it, "name" to it) }, category) {
            category = it
            account = if (it == "公积金") "fund" else "bank"
            date = (if (it == "工资") salaryDay else today).toString()
            shift = if (it == "工资") "earlier" else "none"
            spread = false
            auto = false
            every = "1"
        }
    if (salary) PayFields(draft, onModeChange)
    else Field(amount, if (deposit) "可退押金（元）" else "每次金额（元）", KeyboardType.Decimal) { amount = it }
    val pay = if (salary) draft.payload() else null
    val rules = b.data("get_recurring_items").rows("items")
    if (pay != null && pay.fundTotal() > 0 && rules.any { it.text("kind") == "housing_fund" })
        NoticeLine("已有独立公积金计划。若是同一笔入账，请只保留一种记录方式，避免重复。")
    if (kind == "housing_fund" && rules.any { (it.optJSONObject("salary")?.fundTotal() ?: 0) > 0 })
        NoticeLine("工资计划已包含公积金，请核对是否为同一笔入账。")
    DateField(if (editing) "生效日期" else if (salary) "首次发薪日" else "首次发生日期", date) { date = it }
    if (!deposit && !salary)
        Field(every, if (unit == "day") "每隔几天" else "每隔几个月", KeyboardType.Number) { every = it }
    if (expense && (every.toIntOrNull() ?: 0) > 1) SwitchRow("分摊到整个付款周期", spread) { spread = it }
    if (kind != "repayment") SwitchRow("到期自动入账", auto) { auto = it }
    else Text("仅提醒，不计入消费。", color = muted)
    val accountName = accounts.find { it.text("id") == account }?.text("name") ?: "选择账户"
    Disclosure("更多设置 · " + accountName + " · " + shifts.getValue(shift), more) { more = !more }
    if (more) {
        Field(name, "计划名（默认使用分类）") { name = it }
        Pick("账户", accounts, account) { account = it }
        if (salary)
            Field(every, if (unit == "day") "每隔几天" else "每隔几个月", KeyboardType.Number) { every = it }
        Text("遇到非工作日", style = fonts.titleMedium)
        Chips(shifts.values.toList(), shifts.getValue(shift)) { n ->
            shift = shifts.entries.first { it.value == n }.key
        }
    }
    val interval = if (deposit) 1 else every.toIntOrNull() ?: 0
    val invalid =
        when {
            name.trim().length > 64 -> "计划名称最多 64 个字符"
            !deposit && r.text("end_date").isNotEmpty() && date > r.text("end_date") ->
                "生效日期已超过原计划结束日期"
            editing && date <= oldDate -> "新生效日须晚于 $oldDate"
            interval !in 1..365 || expense && spread && interval > 120 ->
                "请检查间隔，最多 365 期，均摊最多 120 个月"
            salary && draft.detailed && pay == null -> "请核对工资条，扣款后到手金额须大于零"
            salary && pay == null -> "请填写有效的到手金额和公积金"
            !salary && (fen(amount) ?: 0) <= 0 -> "请填写大于零的金额"
            else -> null
        }
    if (
        invalid != null &&
            (editing ||
                amount.isNotEmpty() ||
                draft.takeHome.isNotEmpty() ||
                draft.detailed ||
                interval !in 1..365)
    )
        Text(invalid, color = palette.error, style = fonts.bodyMedium)
    PrimaryAction("保存计划", enabled = invalid == null, busy = b.busy) {
        val data =
            obj(
                "name" to name.ifBlank { category },
                "kind" to kind,
                "category_id" to category,
                "account_id" to account,
                "interval" to interval,
                "unit" to unit,
                "start_date" to date,
                "end_date" to if (deposit) date else r.opt("end_date"),
                "amount" to if (salary) null else fen(amount),
                "salary" to pay,
                "shift" to shift,
                "mode" to if (auto) "auto_post" else "require_confirm",
                "amortize_months" to if (expense && spread) interval else 1,
            )
        // Keep options set by the API that have no controls in the simplified form.
        for (key in listOf("day_of_month", "tags", "is_non_recurring")) {
            if (!r.isNull(key)) data.put(key, r.get(key))
        }
        b.change {
            it.request(if (editing) "rules/" + r.text("id") + "/versions" else "rules", data)
        }
    }
}
