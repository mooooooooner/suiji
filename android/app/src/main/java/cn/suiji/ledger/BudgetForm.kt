package cn.suiji.ledger

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType

@Composable fun BudgetForm(b:Book) {
    val status=b.data("get_budget_status")
    var total by remember {mutableStateOf(status.rows("items").firstOrNull()?.let {decimal(it.optLong("limit"))}?:"")}
    var target by remember {mutableStateOf(status.optLong("target").takeIf { it > 0 }?.let(::decimal).orEmpty())}
    val names=listOf("刚需固定","日常弹性","悦己升级","人情与特殊")
    val carry=remember {mutableStateListOf<String>().apply{
        addAll(status.rows("items").filter{it.optBoolean("carry")}.map{it.text("name")})
    }}
    val limits=remember {mutableStateMapOf<String,String>().apply {
        status.rows("items").drop(1).forEach { put(it.text("name"),decimal(it.optLong("base_limit",it.optLong("limit")))) }
    }}
    var details by remember { mutableStateOf(false) }
    Text(b.period+" · 分配预算",style=titleStyle)
    Field(total,"总支出上限（元）",KeyboardType.Decimal){total=it}
    Field(target,"储蓄目标（元，可选）",KeyboardType.Decimal){target=it}
    val active = limits.count { it.value.isNotBlank() }
    Disclosure(if (active == 0) "分项预算与结转" else "分项预算与结转 · 已设 $active 项", details) { details = !details }
    if (details) {
        Text("结转只增加下期同名分项的额度，不改变总预算。", color = muted, style = fonts.bodyMedium)
        (names + limits.keys).distinct().forEach { n ->
            Field(limits[n].orEmpty(), n+"（元，可选）", KeyboardType.Decimal) { limits[n] = it }
            if (!limits[n].isNullOrBlank()) SwitchRow("剩余额度结转到下期", n in carry) {
                if (it) carry.add(n) else carry.remove(n)
            }
        }
        val available = b.config.rows("categories").filter { it.text("name") !in limits }
        Pick("添加分类预算", available, "") { id ->
            limits[available.first { it.text("id") == id }.text("name")] = ""
        }
    }
    val invalid = when {
        total.isNotBlank() && (fen(total) ?: 0) <= 0 -> "总支出上限须大于零"
        target.isNotBlank() && fen(target) == null -> "请核对储蓄目标"
        limits.any { it.value.isNotBlank() && (fen(it.value) ?: 0) <= 0 } -> "分项额度须大于零，留空可移除"
        else -> null
    }
    if (invalid != null) Text(invalid, color = palette.error, style = fonts.bodyMedium)
    PrimaryAction("保存本期预算", enabled = total.isNotBlank() && invalid == null, busy = b.busy) {
        val parts=obj()
        limits.forEach { (n,v)-> if(v.isNotBlank())parts.put(n,fen(v)?:0) }
        val data=obj("total" to (fen(total)?:0),"target" to (fen(target)?:0),"limits" to parts,"carry" to org.json.JSONArray(carry.filter{parts.has(it)}))
        b.change {it.request("budgets/"+b.period,data,"PUT")}
    }
}
