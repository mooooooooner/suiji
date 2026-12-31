package cn.suiji.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

@Composable fun SpendingDays(b:Book,summary:JSONObject,meta:JSONObject) {
    val first=LocalDate.parse(meta.getString("start_date"))
    val last=LocalDate.parse(meta.getString("end_date"))
    val daily=summary.optJSONObject("daily")?:obj()
    val days=List(ChronoUnit.DAYS.between(first,last).toInt()+1){first.plusDays(it.toLong())}
    val peak=days.maxOf {abs(daily.optLong(it.toString()))}.coerceAtLeast(1)
    val primary=MaterialTheme.colorScheme.primary
    val base=MaterialTheme.colorScheme.surfaceContainerHighest
    Panel {
        Text(if(b.annual)"年度消费热力图" else "每日净支出",style=titleStyle)
        if(b.annual) {
            val monday=first.minusDays(first.dayOfWeek.value-1L)
            val weeks=ChronoUnit.DAYS.between(monday,last).toInt()/7+1
            Row {
                Column {
                    listOf("","一","","三","","五","","日").forEach {
                        Text(it,Modifier.size(23.dp),color=muted,fontSize=11.sp)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    repeat(weeks){ week->
                        val start=monday.plusWeeks(week.toLong())
                        Column {
                            Text(if(start.dayOfMonth<=7)start.monthValue.toString() else "",
                                Modifier.size(23.dp),color=muted,fontSize=11.sp)
                            repeat(7) { index->
                                val date=start.plusDays(index.toLong())
                                if(date<first || date>last)Spacer(Modifier.size(23.dp))
                                else {
                                    val day=date.toString()
                                    val amount=daily.optLong(day)
                                    val fill=if(amount==0L)base else (if(amount<0)Red else primary)
                                        .copy(alpha=0.28f+0.72f*kotlin.math.sqrt(abs(amount).toFloat()/peak))
                                    Box(Modifier.size(23.dp).padding(1.dp).background(fill,MaterialTheme.shapes.extraSmall)
                                        .semantics {contentDescription=day+" 净支出 "+yuan(amount)}
                                        .clickable {b.drill("day",day)})
                                }
                            }
                        }
                    }
                }
            }
            Text("左右滑动查看全年。颜色越深，净支出越高。橙色表示净退款。",color=muted)
        } else {
            val budget=b.data("get_budget_status").rows("items").firstOrNull()?.optLong("limit")?:0
            if(!b.amortized && !b.exclude && budget>0) {
                val cumulative=days.runningFold(0L){ acc,d -> acc+daily.optLong(d.toString()) }
                val high=maxOf(budget,cumulative.max())
                val low=cumulative.min()
                Canvas(Modifier.fillMaxWidth().height(94.dp)) {
                    fun y(n:Long)=size.height*(high-n).toFloat()/(high-low)
                    drawLine(Color(0xffdc8b28),Offset(0f,y(0)),Offset(size.width,y(budget)),2.dp.toPx())
                    val dx=size.width/days.size
                    days.indices.forEach { i->
                        drawLine(primary,Offset(i*dx,y(cumulative[i])),Offset((i+1)*dx,y(cumulative[i+1])),2.dp.toPx())
                    }
                }
                Text("绿色为累计净支出，橙色为总预算平均进度。",color=muted)
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                days.forEach { d->
                    val day=d.toString()
                    val amount=daily.optLong(day)
                    Column(Modifier.width(40.dp).clickable { b.drill("day",day) }
                        .semantics { contentDescription=day+" 净支出 "+yuan(amount) },
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.height(72.dp),contentAlignment=Alignment.BottomCenter) {
                            Box(Modifier.width(19.dp).height((3+68f*abs(amount)/peak).dp)
                                .background(if(amount==0L)base else if(amount<0)Red else primary,MaterialTheme.shapes.small))
                        }
                        Text(day.takeLast(2),fontFamily=numeric,color=if(d.dayOfWeek.value>5)Red else muted)
                    }
                }
            }
            Text("橙色柱表示净退款，橙色日期为周末。",color=muted)
        }
        Text("点日期查明细。跨期均摊与回溯冲减按归属期首日展示。",style=MaterialTheme.typography.bodySmall,color=muted)
    }
}

@Composable fun BatchDialog(b:Book,ids:Set<String>,close:()->Unit,done:()->Unit) {
    var category by remember {mutableStateOf("")}
    var tags by remember {mutableStateOf("")}
    var replace by remember {mutableStateOf(false)}
    var delete by remember {mutableStateOf(false)}
    AlertDialog(onDismissRequest={if(!b.busy)close()},title={Text("批量处理 ${ids.size} 笔")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("对原始账单生效，均摊的各期会一起变化。")
                if(delete)Text("将全部移至回收站，30 天内可恢复。",color=Red)
                else {
                    Pick("分类",listOf(obj("id" to "","name" to "保持不变"))+b.config.rows("categories"),category){category=it}
                    SwitchRow("替换原有标签",replace){replace=it}
                    if(replace)Field(tags,"空格分隔，留空将清除"){tags=it}
                    TextButton({delete=true},enabled=!b.busy){Text("批量删除…",color=Red)}
                }
            }
        },confirmButton={
            TextButton({
                val changes=obj()
                if(category.isNotEmpty())changes.put("category_id",category)
                if(replace)changes.put("tags",JSONArray(tags.split(" ",",","，").filter{it.isNotBlank()}.distinct()))
                val data=obj("action" to if(delete)"delete" else "edit","ids" to JSONArray(ids),"changes" to changes)
                b.change({done();b.message="已处理 ${ids.size} 笔"}){it.request("batch",data)}
            },enabled=!b.busy&&(replace||category.isNotEmpty()||delete)){Text(if(delete)"确认删除" else "应用修改")}
        },dismissButton={TextButton(close,enabled=!b.busy){Text("取消")}})
}

@Composable fun Filters(b:Book) {
    val old=b.constraints
    var account by remember {mutableStateOf(old.text("account_id"))}
    var category by remember {mutableStateOf(old.optJSONArray("categories")?.optString(0).orEmpty())}
    var platform by remember {mutableStateOf(old.text("platform"))}
    var source by remember {mutableStateOf(old.text("source"))}
    var tags by remember {mutableStateOf(old.optJSONArray("tags")?.let { a->List(a.length()){a.optString(it)}.joinToString(" ") }.orEmpty())}
    var from by remember {mutableStateOf(old.text("start_date"))}
    var to by remember {mutableStateOf(old.text("end_date"))}
    var min by remember {mutableStateOf(if(old.has("min_amount"))decimal(old.optLong("min_amount")) else "")}
    var max by remember {mutableStateOf(if(old.has("max_amount"))decimal(old.optLong("max_amount")) else "")}
    val all=obj("id" to "","name" to "不限")
    val sources=linkedMapOf("" to "全部来源","manual" to "手工","ai_screenshot" to "截图","recurring" to "定期")
    Text(b.key+" · 已确认账单",style=titleStyle)
    Pick("账户",listOf(all)+b.config.rows("accounts"),account){account=it}
    Pick("分类",listOf(all)+b.config.rows("categories"),category){category=it}
    Chips(sources.values.toList(),sources[source].orEmpty()){name->source=sources.entries.first{it.value==name}.key}
    Field(platform,"平台"){platform=it}
    Field(tags,"同时含有这些标签，以空格分隔"){tags=it}
    Field(from,"发生日期从 YYYY-MM-DD"){from=it}
    Field(to,"发生日期至 YYYY-MM-DD"){to=it}
    Field(min,"最低金额（元）",KeyboardType.Decimal){min=it}
    Field(max,"最高金额（元）",KeyboardType.Decimal){max=it}
    Button({
        val v=obj()
        for((key,value) in mapOf("account_id" to account,"platform" to platform,"source" to source,
            "start_date" to from,"end_date" to to))if(value.isNotBlank())v.put(key,value.trim())
        if(category.isNotBlank())v.put("categories",JSONArray(listOf(category)))
        if(tags.isNotBlank())v.put("tags",JSONArray(tags.split(" ").filter{it.isNotBlank()}))
        if(min.isNotBlank())v.put("min_amount",fen(min)?:0)
        if(max.isNotBlank())v.put("max_amount",fen(max)?:0)
        if(listOf(min,max).any {it.isNotBlank()&&(fen(it)?:0)<=0} ||
            v.optLong("min_amount")>v.optLong("max_amount",Long.MAX_VALUE) ||
            listOf(from,to).any{it.isNotBlank() && runCatching{LocalDate.parse(it)}.isFailure} ||
            from.isNotBlank() && to.isNotBlank() && from>to || platform.length>64 ||
            tags.split(" ").any{it.length>64}) {
            b.message="请核对日期、金额范围和文字长度";return@Button
        }
        b.filter="";b.constraints=v;b.offset=0;b.close();b.refresh()
    },Modifier.fillMaxWidth()){Text("应用筛选")}
}
