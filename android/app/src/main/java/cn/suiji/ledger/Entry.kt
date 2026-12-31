package cn.suiji.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable fun Pick(title:String,items:List<JSONObject>,id:String,choose:(String)->Unit) {
    var expanded by remember {mutableStateOf(false)}
    Box {
        OutlinedButton({expanded=true},Modifier.fillMaxWidth()) {
            Text(title+"  ·  "+(items.find {it.text("id")==id}?.text("name")?:"请选择"))
        }
        DropdownMenu(expanded,{expanded=false},Modifier.heightIn(max=360.dp)) {
            items.forEach { r ->
                DropdownMenuItem(text={Text(r.text("name"))},onClick={choose(r.text("id"));expanded=false})
            }
        }
    }
}
@Composable fun EntryForm(b:Book) {
    val t=b.editing?:obj()
    val key=t.text("id")
    val pending=t.text("status")=="pending_review"
    val accounts=b.config.rows("accounts")
    val cats=b.config.rows("categories")
    val prefs=b.prefs()
    var type by remember {mutableStateOf(t.text("type").ifEmpty {"EXPENSE"})}
    var amount by remember {mutableStateOf(if(t.has("amount"))decimal(t.getLong("amount")) else "")}
    var category by remember {mutableStateOf(t.text("category_id").ifEmpty {
        val last=prefs.getString("category","")
        cats.find {it.text("id")==last && it.text("group_name") !in listOf("收入","往来")}?.text("id")?:"餐饮"
    })}
    var account by remember {mutableStateOf(t.text("account_id").ifEmpty {
        accounts.find { it.text("id")==prefs.getString("account","bank") && it.text("kind")!="fund" }?.text("id")?:"bank"
    })}
    var target by remember {mutableStateOf(t.text("target_account_id"))}
    var merchant by remember {mutableStateOf(t.text("merchant"))}
    var note by remember {mutableStateOf(t.text("note"))}
    var tags by remember {mutableStateOf(t.optJSONArray("tags")?.let { a -> List(a.length()){a.getString(it)}.joinToString(" ") }?:"")}
    var billing by remember {mutableStateOf(if(t.optBoolean("period_override"))t.text("billing_period") else "")}
    var extra by remember {mutableStateOf(false)}
    var once by remember {mutableStateOf(t.optBoolean("is_non_recurring"))}
    var skipBudget by remember {mutableStateOf(t.optBoolean("is_exclude_from_budget"))}
    var months by remember {mutableStateOf(t.optInt("amortize_months",1).toString())}
    var platform by remember {mutableStateOf(t.text("platform").ifEmpty {"其他"})}
    var followOrigin by remember {mutableStateOf(t.optBoolean("refund_to_origin"))}
    var related by remember {mutableStateOf(t.text("related_transaction_id"))}
    var template by remember {mutableStateOf("")}
    var confirmDelete by remember {mutableStateOf(false)}
    val fmt=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT)
    var date by remember { mutableStateOf(if(key.isBlank())LocalDateTime.now(zone).format(fmt) else t.dateTime().format(fmt)) }
    val transfer=type=="TRANSFER"||type=="REPAYMENT"
    var rememberMerchant by remember { mutableStateOf(false) }
    var refundMonth by remember {mutableStateOf(b.period)}
    var refundOptions by remember {mutableStateOf<List<JSONObject>>(emptyList())}
    var refundPage by remember {mutableIntStateOf(0)}
    var more by remember {mutableStateOf(false)}
    var search by remember {mutableStateOf("")}
    var original by remember {mutableStateOf<JSONObject?>(null)}
    LaunchedEffect(type,refundMonth,refundPage,search) {
        if(type!="REFUND")return@LaunchedEffect
        refundOptions=emptyList()
        more=false
        delay(260)
        try {
            val page=withContext(Dispatchers.IO) {
                b.api?.report("query_transactions",obj("period_key" to refundMonth,"types" to JSONArray(listOf("EXPENSE")),
                    "merchant_keyword" to search.trim().takeIf {it.isNotEmpty()},"offset" to refundPage*50))
            }?:return@LaunchedEffect
            refundOptions=page.rows("items")
            more=page.optInt("total")>(refundPage+1)*50
        } catch(e:CancellationException){throw e}
        catch(_:Exception){b.message="无法获取原消费，请检查网络"}
    }
    LaunchedEffect(type,related) {
        original=null
        if(type=="REFUND" && related.isNotEmpty()) {
            try { original=withContext(Dispatchers.IO) { b.api?.request("transactions/$related") } }
            catch(e:CancellationException){throw e}
            catch(_:Exception){b.message="无法读取关联消费"}
        }
    }
    val total=fen(amount)
    val path="transactions/$key"
    Text(if(pending)"核对账单" else if(key.isBlank())"记一笔" else "账单详情",style=titleStyle)
    t.optJSONArray("attachment_ids")?.let { ids ->
        Row { repeat(ids.length()) { i->
            TextButton({b.screenshot=ids.getString(i)}){Text("查看截图 "+(i+1))}
        } }
    }
    if (pending) {
        Text(t.text("reason"),color=Red)
        if(t.has("foreign_currency")) Text("原币 "+t.text("foreign_amount")+" "+t.text("foreign_currency")+"，下方请输入人民币实付。")
        b.origin?.let { old ->
            Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.medium) {
                Column(Modifier.padding(12.dp)) {
                    listOf("原单" to old,"新单" to t).forEach { (name,r) ->
                        Text(name+" · "+r.text("merchant")+"  "+r.money("amount"),fontWeight=FontWeight.Bold)
                        Text(r.dateTime().format(fmt)+" · "+r.text("platform"),style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Row {
            TextButton({b.change {it.request("$path/review",obj("action" to "skip"))}}){Text("跳过，保留旧单")}
            if(b.origin!=null) TextButton({b.change({r -> b.close();b.message="已合并，可在设置中撤销";b.prefs().edit().putString("undo",r.text("undo_id")).apply()}) {
                it.request("$path/review",obj("action" to "merge"))
            }}){Text("合并补全")}
        }
    }
    if(key.isBlank()) {
        val templates=b.config.rows("templates")
        if(templates.isNotEmpty()) Chips(templates.map{it.text("name")},"") { name ->
            val v=JSONObject(templates.first {it.text("name")==name}.getJSONObject("payload").toString())
            v.remove("billing_period");v.put("occurred_at",java.time.Instant.now().toString())
            b.submit("transactions",v)
        }
    }
    Chips(types.values.toList(),types.getValue(type)) { name ->
        type=types.entries.first {it.value==name}.key
        category=mapOf("INCOME" to "工资","EXPENSE" to "餐饮","TRANSFER" to "内部转账","REPAYMENT" to "信用还款","RECEIVABLE" to "垫付","REFUND" to "退款").getValue(type)
        related=""
    }
    Text("¥ "+amount.ifEmpty {"0.00"},fontFamily=numeric,fontSize=30.sp,fontWeight=FontWeight.Bold)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)){Pick("分类",cats.sortedByDescending {it.text("id")==prefs.getString("category","")},category){category=it}}
        Box(Modifier.weight(1f)){Pick("账户",accounts,account){account=it}}
    }
    if(transfer)Pick("转入账户",accounts.filter {it.text("id")!=account},target){target=it}
    if(type=="RECEIVABLE"||type=="REFUND") {
        val valid=if(type=="REFUND")"EXPENSE" else "RECEIVABLE"
        if(type=="REFUND") {
            fun move(n:Long) {refundPage=0;refundMonth=java.time.YearMonth.parse(refundMonth).plusMonths(n).toString()}
            Row(verticalAlignment=Alignment.CenterVertically) {
                TextButton({move(-1)}){Text("上期")}
                Text(refundMonth)
                TextButton({move(1)}){Text("下期")}
                if(refundPage>0)TextButton({refundPage--}){Text("上页")}
                if(more)TextButton({refundPage++}){Text("下页")}
            }
            Field(search,"在此账期查找商户"){search=it;refundPage=0}
            original?.let { o ->
                Text("关联 "+o.text("merchant")+" "+o.money("amount")+" · "+o.text("billing_period"))
                SwitchRow("冲减原消费月（跟随原单）",followOrigin) {
                    followOrigin=it;billing=""
                }
            }
        }
        val choices=(if(type=="RECEIVABLE") b.advances else (listOfNotNull(original)+refundOptions).distinctBy {it.text("id")}).filter {it.text("type")==valid&&it.text("id")!=key&&it.text("related_transaction_id")==""}.map {
            obj("id" to it.text("id"),"name" to (it.text("merchant")+" "+it.money(if(it.has("remaining"))"remaining" else "amount")+" "+it.dateTime().toLocalDate()))
        }
        val default=if(type=="RECEIVABLE")"新增垫付或押金" else "不关联"
        Pick(if(type=="RECEIVABLE")"收回原垫付" else "原消费",listOf(obj("id" to "","name" to default))+choices,related){related=it}
    }
    listOf("123+","456-","789⌫",".0清").forEach { row ->
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            row.forEach { ch ->
                FilledTonalButton({
                    amount=when(ch) { '清' -> ""; '⌫' -> amount.dropLast(1)
                        else -> if(amount.length<24)amount+ch else amount }
                },Modifier.weight(1f).height(48.dp),shape=MaterialTheme.shapes.medium,contentPadding=PaddingValues(0.dp)) {
                    Text(ch.toString(),fontSize=20.sp)
                }
            }
        }
    }
    fun post() {
        val at=runCatching { LocalDateTime.parse(date,fmt).atZone(zone).toInstant().toString() }.getOrNull()
        if(at==null){b.message="请按年-月-日 时:分:秒填写";return}
        val v=obj("type" to type,"account_id" to account,"amount" to total,"category_id" to category,
            "merchant" to merchant,"platform" to platform,"note" to note,"occurred_at" to at,
            "tags" to JSONArray(tags.split(" ","，",",").filter {it.isNotBlank()}),
            "amortize_months" to if(type=="EXPENSE")months.toIntOrNull()?:0 else 1,
            "is_non_recurring" to once,"is_exclude_from_budget" to skipBudget,"remember_merchant" to rememberMerchant)
        v.put("refund_to_origin",type=="REFUND" && related.isNotBlank() && followOrigin)
        if(billing.isNotBlank())v.put("billing_period",billing) else if(t.optBoolean("period_override"))v.put("billing_period",JSONObject.NULL)
        if(transfer) v.put("target_account_id",target) else if(t.has("target_account_id"))v.put("target_account_id",JSONObject.NULL)
        if(related.isNotEmpty()) v.put("related_transaction_id",related) else if(t.has("related_transaction_id"))v.put("related_transaction_id",JSONObject.NULL)
        if(template.isNotBlank() && !transfer && related.isBlank()) v.put("template_name",template)
        when {
            pending -> b.submit("$path/review",obj("action" to "keep","changes" to v))
            key.isNotBlank() -> b.submit(path,v,"PATCH")
            else -> b.submit("transactions",v)
        }
    }
    Button(::post,Modifier.fillMaxWidth().height(52.dp),enabled=(total?:0)>0&&!b.busy&&(!transfer||target.isNotBlank())) {
        Text((if(pending&&b.origin!=null)"保留为独立一笔" else if(pending)"确认入账" else "保存")+"  "+(total?.let(::yuan)?:""))
    }
    TextButton({extra=!extra}) {Text(if(extra)"收起详情" else "商户、日期、标签与均摊")}
    if(extra) {
        Field(merchant,"商户"){merchant=it}
        if(t.text("merchant_raw").isNotBlank() && merchant.isNotBlank()) {
            Text("截图原文 · "+t.text("merchant_raw"),color=muted)
            SwitchRow("记住此类交易的商户名和分类",rememberMerchant){rememberMerchant=it}
        }
        Field(date,"北京时间"){date=it}
        if(type!="REFUND" || related.isBlank() || !followOrigin)Field(billing,"手动归属月 YYYY-MM（留空自动）"){billing=it}
        Field(platform,"支付平台"){platform=it}
        Field(note,"备注"){note=it}
        Field(tags,"标签，以空格分隔"){tags=it}
        if(type=="EXPENSE")Field(months,"均摊月数",KeyboardType.Number){months=it}
        SwitchRow("一次性收支",once){once=it}
        SwitchRow("排除预算",skipBudget){skipBudget=it}
        if(key.isBlank()&&!transfer&&related.isBlank())Field(template,"同时存为模板（可选）"){template=it}
        if(key.isNotBlank()) TextButton({ if(confirmDelete)b.change {it.request(path,null,"DELETE")} else confirmDelete=true }) {
            Text(if(confirmDelete)"再次点击确认删除" else "移入回收站",color=Red)
        }
        Button(::post,Modifier.fillMaxWidth(),enabled=(total?:0)>0&&!b.busy){Text("保存详情")}
    }
}
