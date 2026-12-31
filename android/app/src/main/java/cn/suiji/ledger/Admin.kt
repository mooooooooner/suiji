package cn.suiji.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable fun RemoveItem(b:Book,path:String,title:String) {
    ConfirmAction("删除$title", "删除后无法恢复，请确认已不再使用。", !b.busy) {
        b.change { it.request(path, null, "DELETE") }
    }
}

@Composable fun Pools(b:Book) {
    var pools by remember {mutableStateOf<List<JSONObject>>(emptyList())}
    LaunchedEffect(Unit) {
        try {pools=withContext(Dispatchers.IO){b.api?.list("pools").orEmpty()}}
        catch(e:CancellationException){throw e}
        catch(_:Exception){b.message="专项预算读取失败"}
    }
    var name by remember {mutableStateOf("")}
    var tag by remember {mutableStateOf("")}
    var start by remember {mutableStateOf(b.period)}
    var end by remember {mutableStateOf(b.period.take(4)+"-12")}
    var limit by remember {mutableStateOf("")}
    Text("年度与专项预算",style=titleStyle)
    Text("给账单添加对应标签，关联退款会一并冲减。勾选账单的「排除预算」后，仍计入专项，月预算不再计入。",color=muted)
    pools.forEach { p->
        Line(p.text("name")+" · #"+p.text("tag"),p.money("amount"))
        Text(p.text("start_month")+" 至 "+p.text("end_month"))
        RemoveItem(b,"pools/"+p.text("id"),"专项")
    }
    HorizontalDivider()
    Field(name,"新专项名称"){name=it}
    Field(tag,"关联单个标签（无需 #）"){tag=it}
    Field(start,"起始账期 YYYY-MM"){start=it}
    Field(end,"结束账期 YYYY-MM"){end=it}
    Field(limit,"专项总额（元）",KeyboardType.Decimal){limit=it}
    val valid = name.isNotBlank() && tag.isNotBlank() && tag.none { it.isWhitespace() || it in ",，" } &&
        (fen(limit) ?: 0) > 0 && start <= end &&
        listOf(start, end).all { runCatching { java.time.YearMonth.parse(it) }.isSuccess }
    PrimaryAction("新建专项", enabled = valid, busy = b.busy) {
        val data=obj("name" to name,"tag" to tag.trim(),"start_month" to start,"end_month" to end,"amount" to fen(limit))
        b.change { it.request("pools",data) }
    }
}

@Composable fun Manage(b:Book) {
    Heading("分类与规则")
    val tables=linkedMapOf("categories" to "分类","tags" to "标签","templates" to "模板","merchant-rules" to "商户记忆")
    var table by remember {mutableStateOf("categories")}
    Chips(tables.values.toList(),tables.getValue(table)) { title->table=tables.entries.first{it.value==title}.key }
    key(table) {
        if(table=="merchant-rules") {
            var rules by remember {mutableStateOf<List<JSONObject>?>(null)}
            LaunchedEffect(Unit) {
                try{rules=withContext(Dispatchers.IO){b.api?.list(table).orEmpty()}}
                catch(e:CancellationException){throw e}
                catch(_:Exception){b.message="规则读取失败"}
            }
            Text("核对截图时可在账单详情中保存规则。仅匹配同一原文和交易类型。",color=muted)
            if(rules?.isEmpty()==true)Text("尚未记住商户")
            rules?.forEach { r->
                HorizontalDivider()
                Text(r.text("raw")+" · "+types[r.text("type")])
                val cat=b.config.rows("categories").find {it.text("id")==r.text("category_id")}?.text("name")
                Text("套用 "+r.text("merchant")+" · "+cat)
                ConfirmAction("忘记此规则", "今后将不再自动套用这个商户的名称和分类。", !b.busy) { b.change { it.request("merchant-rules/forget",r) } }
            }
        } else {
            val label=tables.getValue(table)
            val items=b.config.rows(table)
            val editing=table!="templates"
            var id by remember {mutableStateOf("")}
            var name by remember {mutableStateOf("")}
            var group by remember {mutableStateOf("日常弹性")}
            Pick("选择"+label,(if(editing)listOf(obj("id" to "","name" to "新增"+label)) else emptyList())+items,id) { key->
                id=key
                val row=items.find {it.text("id")==key}
                name=row?.text("name").orEmpty()
                group=row?.text("group_name")?:"日常弹性"
            }
            if(editing) {
                Field(name,label+"名称"){name=it}
                if(table=="categories")Chips(b.config.rows(table).map{it.text("group_name")}.distinct(),group){group=it}
                PrimaryAction("保存"+label, enabled=name.isNotBlank(), busy=b.busy) {
                    val data=obj("name" to name,"group_name" to group)
                    b.change {if(id.isBlank())it.request(table,data) else it.request("$table/$id",data,"PUT")}
                }
            }
            if(id.isNotEmpty())RemoveItem(b,"$table/$id",label)
        }
    }
}

private fun localTime(iso:String) = if(iso.isBlank())"暂无" else
    Instant.parse(iso).atZone(zone).format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm"))

@Composable fun Operations(b:Book) {
    var data by remember {mutableStateOf<JSONObject?>(null)}
    var error by remember {mutableStateOf(false)}
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        try{data=withContext(Dispatchers.IO){ b.api?.request("operations") }}
        catch(e:CancellationException){throw e}
        catch(_:Exception){error=true}
    }
    Text("服务器运行记录 · 北京时间",style=titleStyle)
    val v=data
    if (v == null) {
        if (error) EmptyState(Symbol.Alert, "读取失败") { TextButton({ error = false; retry++ }) { Text("重试") } }
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    Line("最近备份",localTime(v.optJSONObject("backup")?.text("at").orEmpty()))
    Text("截图任务",style=titleStyle)
    val state=mapOf("queued" to "待识别","parsing" to "识别中","done" to "完成","failed" to "失败")
    v.rows("queue").forEach {Line(state[it.text("state")].orEmpty(),it.optInt("count").toString())}
    var tab by remember {mutableStateOf("识别用量")}
    Chips(listOf("识别用量","模型请求","定期执行","MCP 审计"),tab){tab=it}
    val rows=v.rows(when(tab){"识别用量"->"ai";"模型请求"->"recent_calls";"定期执行"->"instances";else->"audit"})
    if(rows.isEmpty())Text("暂无记录",color=muted)
    rows.forEach { row ->
        when(tab){
            "识别用量" -> {
                Line(row.text("month")+" · "+row.optInt("requests")+" 次",row.text("tokens")+" Tokens")
                if(!row.isNull("estimated_cost"))Line("估算费用",row.money("estimated_cost"))
            }
            "模型请求" -> {
                Text(localTime(row.text("at"))+" · "+row.text("model"))
                Line(row.text("tokens")+" Tokens",row.optLong("elapsed_ms").toString()+" ms")
            }
            "定期执行" -> {
                val rule=b.data("get_recurring_items").rows("items").find{it.text("id")==row.text("rule_id")}
                Line(rule?.text("name")?:"已停用计划",row.text("due"))
                Text("执行于 "+localTime(row.text("created_at")),color=muted)
            }
            else -> {
                val detail=JSONObject(row.text("detail"))
                Text(row.text("actor")+" · "+row.text("action"))
                Text(localTime(row.text("at"))+" · HTTP "+detail.optInt("status")+" · "+detail.optInt("elapsed_ms")+" ms",color=muted)
            }
        }
        HorizontalDivider()
    }
}
