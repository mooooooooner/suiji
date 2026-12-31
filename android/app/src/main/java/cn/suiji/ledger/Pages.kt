package cn.suiji.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject
import kotlinx.coroutines.delay
import kotlin.math.abs

val zone=ZoneId.of("Asia/Shanghai")
val types=linkedMapOf("EXPENSE" to "支出","INCOME" to "收入","REFUND" to "退款","RECEIVABLE" to "垫付","TRANSFER" to "转账","REPAYMENT" to "还款")
fun JSONObject.dateTime()=Instant.parse(getString("occurred_at")).atZone(zone)
fun JSONObject.money(key:String) = yuan(optLong(key))
fun JSONObject.rate(key:String) = if(isNull(key)) "—" else String.format(Locale.CHINA,"%.1f%%",optDouble(key)*100)
@Composable fun Panel(content:@Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    }
}
@Composable fun Page(content:LazyListScope.()->Unit) {
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=16.dp,end=16.dp,bottom=96.dp,top=6.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
}
@Composable fun Line(name:String,value:String,emphasis:Boolean=false) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),color=if(emphasis) MaterialTheme.colorScheme.primary else muted)
        Text(value,fontFamily=numeric,fontWeight=if(emphasis)FontWeight.Bold else FontWeight.Normal)
    }
}
@Composable fun Period(b:Book) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        OutlinedButton({ b.move(-1) },contentPadding=PaddingValues(2.dp),modifier=Modifier.width(42.dp)) {Text("‹",fontSize=24.sp)}
        Text(b.key,Modifier.padding(horizontal=12.dp),style=titleStyle,fontFamily=numeric)
        OutlinedButton({ b.move(1) },contentPadding=PaddingValues(2.dp),modifier=Modifier.width(42.dp)) {Text("›",fontSize=24.sp)}
        Spacer(Modifier.weight(1f))
        TextButton({b.annual=!b.annual;b.clearFilter();b.refresh()}) { Text(if(b.annual) "看月度" else "看全年") }
    }
}
@Composable fun Dashboard(b:Book) {
    val s=b.data("get_surplus_summary")
    val meta=s.optJSONObject("meta")?:obj()
    val trend=b.data("get_monthly_trend").rows("items")
    val groups=b.data("get_category_breakdown").rows("items")
    val accounts=b.data("get_account_balances")
    val current=b.config.text("current_period")==b.period
    Page {
        item { Period(b) }
        item {
            Surface(color=Green,contentColor=Color.White,shape=RoundedCornerShape(26.dp)) {
                Column(Modifier.fillMaxWidth().padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text((if(b.amortized)"均摊后节余" else "现金可用节余")+"  ·  "+s.rate("surplus_rate"),color=Lime)
                    Text(if (s.length()>0) s.money("cash_surplus") else "—",fontSize=34.sp,fontFamily=numeric,
                        fontWeight=FontWeight.Bold,letterSpacing=(-1.5).sp)
                    Row(Modifier.fillMaxWidth()) {
                        listOf("到手收入" to "cash_income","净支出" to "net_expense").forEach { (title,key) ->
                            Column(Modifier.weight(1f)) {
                                Text(title,style=MaterialTheme.typography.labelLarge,color=Color.White.copy(alpha=.75f))
                                Text(s.money(key),fontFamily=numeric,fontWeight=FontWeight.Bold,fontSize=16.sp)
                            }
                        }
                    }
                    HorizontalDivider(color=Color.White.copy(alpha=.22f))
                    Text((if(meta.text("period_mode")=="salary") "薪资月" else "自然月")+"  "+meta.text("start_date")+" — "+meta.text("end_date"),
                        style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { Panel {
            SwitchRow("按月均摊房租等支出",b.amortized) {
                b.amortized=it;b.prefs().edit().putBoolean("amortized",it).apply();b.refresh()
            }
            SwitchRow("剔除一次性收支",b.exclude) { b.exclude=it;b.refresh() }
            Line("退款冲抵",s.money("refunds"))
            Line("公积金入账",s.money("fund_income"))
            Line("综合节余",s.money("comprehensive_surplus"),true)
            if (!b.annual && current) Line("预计月底节余 · 现金制",b.data("get_surplus_forecast").money("forecast"))
            if (b.annual) Line("常态化月均节余",s.money("normal_monthly_average"))
            if(!b.annual && current) {
                val forecast=b.data("get_surplus_forecast")
                Line("其中待确认固定收入",forecast.money("pending_income"))
                Line("其中待确认固定支出",forecast.money("pending_expense"))
            }
            if(!b.annual)Line("上年同期节余",s.optJSONObject("last_year")?.money("cash_surplus")?:"—")
            Line("上期节余",s.optJSONObject("previous")?.money("cash_surplus")?:"—")
            Text("现金节余 = 到手收入 − 净支出。综合节余另计公积金入账和专户直接支出。",style=MaterialTheme.typography.bodySmall,color=muted)
        } }
        if (!b.annual) item { Budget(b) }
        if(meta.has("start_date") && !b.loading) item { SpendingDays(b,s,meta) }
        item { Panel {
            Text("节余趋势",style=titleStyle)
            val max=trend.maxOfOrNull { abs(it.optLong("cash_surplus")) }?.coerceAtLeast(1)?:1
            Row(Modifier.fillMaxWidth().height(136.dp),verticalAlignment=Alignment.Bottom) {
                trend.forEach { r ->
                    val n=r.optLong("cash_surplus")
                    Column(Modifier.weight(1f).clickable { b.period=r.text("month");b.annual=false;b.clearFilter();b.refresh() },
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.width(14.dp).height((4+100f*abs(n)/max).dp)
                            .background(if(n<0)Red else MaterialTheme.colorScheme.primary,RoundedCornerShape(5.dp)))
                        Text(r.text("month").takeLast(2),fontFamily=numeric,style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Text("绿色为结余，橙色为赤字。点按月份查看详情。",color=muted,style=MaterialTheme.typography.bodySmall)
        } }
        item { Panel {
            Text("净支出分布",style=titleStyle)
            val dims=linkedMapOf("category" to "分类","group" to "大组","platform" to "平台","merchant" to "商户")
            Chips(dims.values.toList(),dims.getValue(b.dimension)) { n->
                b.dimension=dims.entries.first{it.value==n}.key;b.refresh()
            }
            if(groups.isEmpty()) Text("这个账期还没有支出，点「记一笔」开始。",color=muted)
            groups.forEach { g ->
                Column(Modifier.fillMaxWidth().clickable { if(!b.loading)b.drill(b.dimension,g.text("name")) }) {
                    Line(g.text("name")+" · "+g.optInt("count")+" 笔",g.money("amount"))
                    Text((if(b.annual)"同比 " else "环比 ")+g.money("change"),color=muted,style=MaterialTheme.typography.bodySmall)
                    val share=g.optDouble("share",0.0).toFloat().coerceIn(0f,1f)
                    LinearProgressIndicator(progress={share},modifier=Modifier.fillMaxWidth().padding(top=8.dp))
                }
            }
        } }
        item { Panel {
            Text("当前账户",style=titleStyle)
            accounts.rows("accounts").forEach { Line(it.text("name"),it.money("balance")) }
            Line("待收回垫付及押金",accounts.money("receivable"))
            Line("净资产",accounts.money("net_assets"),true)
        } }
    }
}
@Composable fun Budget(b:Book) {
    val status=b.data("get_budget_status")
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("本期预算 · 现金制",Modifier.weight(1f),style=titleStyle)
            TextButton({b.modal="budget"},enabled=!b.loading&&status.optJSONObject("meta")?.text("period_key")==b.period) {Text("设置")}
        }
        if (status.rows("items").isEmpty()) Text("为本期设置消费上限和储蓄目标。",color=muted)
        status.rows("items").forEachIndexed { i,item ->
            val pct=item.optDouble("pct",0.0).toFloat()
            Line(item.text("name")+" "+item.rate("pct"),item.money("used")+" / "+item.money("limit"))
            LinearProgressIndicator(progress={pct.coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),
                color=if(pct>=1)Red else if(pct>=.7f) Color(0xffdc8b28) else MaterialTheme.colorScheme.primary)
            if(item.optLong("carried")>0)Line("含上期结转",item.money("carried"))
            if (i==0) { Line("日均可用",item.money("daily_available"));Line("储蓄目标",status.money("target")) }
        }
        status.rows("pools").forEach { pool ->
            Line("专项 · "+pool.text("name"),pool.money("used")+" / "+pool.money("amount"))
            Text("#"+pool.text("tag")+"  "+pool.text("start_month")+" 至 "+pool.text("end_month")+" · 截至本期",color=muted)
        }
        TextButton({b.modal="pools"}){Text("管理年度与专项预算")}
    }
}
@Composable fun Receipt(t:JSONObject,click:()->Unit) {
    Surface(onClick=click,shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            val type=t.text("type")
            val plus=type in listOf("INCOME","REFUND")||type=="RECEIVABLE"&&t.text("related_transaction_id").isNotEmpty()
            Row {
                Text(t.text("merchant").ifEmpty { t.text("category").ifEmpty { t.text("category_id") } },
                    Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                Text((if(plus)"+" else if(type=="EXPENSE")"−" else "")+t.money(if(t.has("value"))"value" else "amount"),
                    fontFamily=numeric,fontWeight=FontWeight.Bold,color=if(plus)MaterialTheme.colorScheme.primary else LocalContentColor.current)
            }
            Text("${t.dateTime().format(DateTimeFormatter.ofPattern("MM.dd HH:mm"))}  ·  ${if(type=="RECEIVABLE"&&plus)"回款" else types[type]}  ·  ${t.text("platform")}",color=muted,style=MaterialTheme.typography.bodySmall)
            if(t.text("status")=="pending_review") Text(t.text("reason"),color=Red)
        }
    }
}
@Composable fun History(b:Book) {
    val data=b.data("query_transactions")
    val total=data.optInt("total")
    var search by remember(b.search) {mutableStateOf(b.search)}
    var selecting by remember(b.key,b.filter,b.search,b.constraints,b.amortized) {mutableStateOf(false)}
    var selected by remember(selecting) {mutableStateOf(setOf<String>())}
    var batch by remember {mutableStateOf(false)}
    if (batch) BatchDialog(b,selected,{batch=false}){batch=false;selecting=false;b.offset=0;b.refresh()}
    Page {
        item { Period(b) }
        item {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)){ Field(search,"本期商户、分类、备注或标签"){search=it.take(160)} }
                TextButton({b.search=search;b.offset=0;b.refresh()}){Text("搜索")}
                TextButton({b.modal="filters"}){Text("筛选")}
            }
            if(b.search.isNotEmpty()||b.constraints.length()>0||b.filter.isNotEmpty())
                TextButton({b.clearFilter();search="";b.refresh()}){Text("清除筛选 "+b.filter+" "+b.search+" ×")}
            if(selecting) Row {
                TextButton({selected=(selected+data.rows("items").map{it.text("id")}).take(500).toSet()},enabled=!b.loading){Text("全选本页")}
                TextButton({selected=emptySet()}){Text("清空")}
                Button({batch=true},enabled=selected.isNotEmpty()&&!b.loading){Text("处理 ${selected.size} 笔")}
            }
        }
        item {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text((if(b.amortized)"均摊口径" else "现金口径")+" · 共 $total 笔",Modifier.weight(1f))
                TextButton({selecting=!selecting},enabled=!b.loading){Text(if(selecting)"取消" else "批量")}
                TextButton({b.modal="trash"}){Text("回收站")}
            }
        }
        items(data.rows("items")) { t ->
            val id=t.text("id")
            Row(verticalAlignment=Alignment.CenterVertically) {
                if(selecting)Checkbox(id in selected,null)
                Receipt(t) {
                    if(b.loading) b.message="正在刷新账单"
                    else if(!selecting)b.entry(t)
                    else if(id in selected)selected=selected-id
                    else if(selected.size<500)selected=selected+id
                    else b.message="每次最多选择 500 笔"
                }
            }
        }
        item { Row {
            if(b.offset>0) TextButton({b.offset-=100;b.refresh()}){Text("上一页")}
            if(b.offset+100<total)TextButton({b.offset+=100;b.refresh()}){Text("下一页")}
        } }
    }
}
@Composable fun Trash(b:Book) {
    Text("回收站 · 30 天内可恢复",style=titleStyle)
    if (b.trash.isEmpty()) Text("回收站为空")
    b.trash.forEach { t -> OutlinedButton({b.change {it.request("transactions/"+t.text("id")+"/restore",obj())}}) {
        Text("恢复 "+t.text("merchant")+" "+t.money("amount"))
    } }
}
@Composable fun Inbox(b:Book) {
    val c=LocalContext.current
    val pending=b.data("get_pending_and_anomalies").rows("pending")
    val enabled=b.config.optBoolean("ai_enabled")
    var queued by remember {mutableIntStateOf(Queue.count(c))}
    LaunchedEffect(enabled) {
        while(true) {
            delay(5000)
            val count=Queue.count(c)
            if (queued!=count || enabled&&b.captures.any {it.text("state") in listOf("queued","parsing")}) b.refresh()
            queued=count
        }
    }
    Page {
        item { Panel {
            Text("待核对 · ${pending.size} 笔",style=titleStyle)
            Text("确认前不影响节余与预算。系统分享截图，或使用下拉面板的「截屏记账」。",color=muted)
            if(!enabled)Text("服务端尚未配置识别模型，已上传的截图会留在队列中。",color=Red)
            TextButton({ Queue.resume(c);b.refresh() }) {Text("本机待同步 ${queued} 张  ·  重试同步")}
        } }
        items(pending){ t-> Receipt(t){b.entry(t)} }
        item { Text("识别进度",style=titleStyle) }
        items(b.captures) { file -> Panel {
            val state=file.text("state")
            val msg=mapOf("queued" to "待识别","parsing" to "识别中","done" to "已处理","failed" to "未成功")[state]
            Text(file.text("created_at").take(10)+" · "+msg)
            TextButton({b.screenshot=file.text("id")}) {Text(if(file.isNull("thumbnail_at"))"查看原图" else "查看缩略图")}
            if(file.text("error").isNotEmpty()) Text(file.text("error"),color=Red)
            if(state=="failed") TextButton({b.change({b.api?.let {api->Queue.watch(c,api,file.text("id"))}}) {it.request("captures/"+file.text("id")+"/retry",obj())}}){Text("重试识别")}
            if(state=="done") org.json.JSONArray(file.text("result")).rows().forEach { r ->
                if (r.has("error")) { Text(r.text("error"),color=Red);return@forEach }
                Row {
                    TextButton({b.change({b.entry(it)}){it.request("transactions/"+r.text("id"))}}) {Text("查看账单")}
                    if(r.has("undo_id"))TextButton({b.change {it.request("merges/"+r.text("undo_id")+"/undo",obj())}}){Text("撤销合并")}
                }
            }
        } }
    }
}
