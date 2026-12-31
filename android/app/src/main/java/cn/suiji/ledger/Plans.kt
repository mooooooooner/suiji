package cn.suiji.ledger

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject

@Composable fun Plans(b:Book) {
    val data=b.data("get_recurring_items")
    Page {
        item { Text("定期收支",style=titleStyle) }
        item { Button({b.modal="rule"},Modifier.fillMaxWidth()) {Text("添加房租、工资或其他计划")} }
        items(data.rows("items")) { r->
            Panel {
                Line(r.text("name"),r.money("amount"),true)
                Text("从 "+r.text("start_date")+" 开始 · 每 "+r.optInt("interval")+
                    (if(r.text("unit")=="day")" 天" else " 个月")+" · "+
                    (if(r.text("mode")=="auto_post")"自动入账" else "到期待确认"),color=muted)
                Line("折算每月",r.money("monthly_cost"))
                Row {
                    TextButton({b.editing=r;b.modal="rule"}){Text("调价或调薪")}
                    var ask by remember(r){mutableStateOf(false)}
                    TextButton({if(ask)b.change {it.request("rules/"+r.text("id"),null,"DELETE")} else ask=true}){
                        Text(if(ask)"确认停止" else "停止计划",color=Red)
                    }
                }
            }
        }
        item { Panel {
            Text("未来 30 天",style=titleStyle)
            if (data.rows("upcoming").isEmpty()) Text("暂无待发生计划",color=muted)
            data.rows("upcoming").forEach { Line(it.text("due")+" "+it.text("name"),it.money("amount")) }
        } }
        item { Text(b.period+" 预算",style=titleStyle) }
        item { Budget(b) }
    }
}
private val kinds=linkedMapOf("房租" to "expense","工资" to "salary","押金" to "deposit","订阅会员" to "subscription",
    "其他支出" to "expense","其他收入" to "income","公积金" to "housing_fund","信用还款" to "repayment")
@Composable fun RuleForm(b:Book) {
    val r=b.editing?:obj()
    val profile=r.optJSONObject("salary")?:obj()
    val editing=r.has("id")
    var category by remember {mutableStateOf(r.text("category_id").ifBlank {"房租"})}
    var name by remember {mutableStateOf(r.text("name"))}
    var account by remember {mutableStateOf(r.text("account_id").ifBlank {"bank"})}
    var amount by remember {mutableStateOf(if(editing)decimal(r.optLong("amount"))else "")}
    val payday=b.config.getJSONObject("settings").getInt("payday")
    var date by remember {mutableStateOf(LocalDate.now(zone).toString())}
    var every by remember {mutableStateOf(r.optInt("interval",1).toString())}
    var auto by remember {mutableStateOf(r.text("mode")=="auto_post")}
    var spread by remember {mutableStateOf(r.optInt("amortize_months")>1)}
    var shift by remember {mutableStateOf(r.text("shift").ifBlank {"none"})}
    val shifts=linkedMapOf("none" to "不调整","earlier" to "提前至工作日","later" to "顺延至工作日")
    val components=remember {mutableStateMapOf<String,String>().apply {
        listOf("基本工资","绩效及津贴","养老保险","医疗保险","失业保险","个税","其他扣款","个人公积金","单位公积金").forEachIndexed { i,k->
            val value=when(i){
                7 -> profile.optLong("personal_fund")
                8 -> profile.optLong("employer_fund")
                else -> profile.optJSONObject(if(i<2)"earnings" else "deductions")?.optLong(k)?:0L
            }
            put(k,if(value>0)decimal(value) else "")
        }
    }}
    Text(if(editing)"新版本 · 已入账记录不变" else "新建定期计划",style=titleStyle)
    if(!editing)Chips(kinds.keys.toList(),category) {
        category=it;account=if(it=="公积金")"fund" else "bank"
        if(it=="工资") {
            val m=YearMonth.now(zone)
            date=m.atDay(minOf(m.lengthOfMonth(),payday)).toString()
            shift="earlier"
        } else shift="none"
    }
    Field(name,"计划名（默认使用分类）"){name=it}
    Field(date,"首次发生或生效日期 YYYY-MM-DD"){date=it}
    val oneTime=category=="押金"
    if(!oneTime)Field(every,"每隔几个月发生",KeyboardType.Number){every=it}
    Pick("账户",b.config.rows("accounts"),account){account=it}
    if(category=="工资") {
        Text("应发与代扣 · 单位元",style=titleStyle)
        listOf("基本工资","绩效及津贴","养老保险","医疗保险","失业保险","个税","其他扣款","个人公积金","单位公积金").forEach { k->
            Field(components[k].orEmpty(),k,KeyboardType.Decimal){components[k]=it}
        }
    } else Field(amount,if(oneTime)"可退押金（元）" else "每次总额（元）",KeyboardType.Decimal){amount=it}
    if(kinds[category]=="expense"||category=="订阅会员")SwitchRow("分摊到整个付款周期",spread){spread=it}
    Chips(shifts.values.toList(),shifts.getValue(shift)) { n->shift=shifts.entries.first{it.value==n}.key }
    if(category!="信用还款")SwitchRow("到期自动确认",auto){auto=it}
    else Text("仅提醒，不会计为消费。")
    Button({
        fun value(k:String)=fen(components[k].orEmpty().ifBlank {"0"})
        val interval=if(oneTime)1 else every.toIntOrNull()?:0
        if(category=="工资"&&components.keys.any{value(it)==null}) { b.message="检查工资条金额";return@Button }
        val salary=if(category=="工资") obj(
            "earnings" to obj("基本工资" to value("基本工资"),"绩效及津贴" to value("绩效及津贴")),
            "deductions" to obj(*listOf("养老保险","医疗保险","失业保险","个税","其他扣款").map {it to value(it)}.toTypedArray()),
            "personal_fund" to value("个人公积金"),"employer_fund" to value("单位公积金")
        ) else null
        val data=obj("name" to name.ifBlank {category},"kind" to kinds[category],"category_id" to category,
            "account_id" to account,"interval" to interval,"start_date" to date,"end_date" to if(oneTime)date else null,
            "amount" to if(salary==null)fen(amount) else null,"salary" to salary,"shift" to shift,
            "mode" to if(auto)"auto_post" else "require_confirm","amortize_months" to if(spread)interval else 1)
        b.change {it.request(if(editing)"rules/"+r.text("id")+"/versions" else "rules",data)}
    },Modifier.fillMaxWidth(),enabled=!b.busy){Text("保存计划")}
}
@Composable fun BudgetForm(b:Book) {
    val status=b.data("get_budget_status")
    var total by remember {mutableStateOf(status.rows("items").firstOrNull()?.let {decimal(it.optLong("limit"))}?:"")}
    var target by remember {mutableStateOf(decimal(status.optLong("target")))}
    val names=listOf("刚需固定","日常弹性","悦己升级","人情与特殊")
    val carry=remember {mutableStateListOf<String>().apply{
        addAll(status.rows("items").filter{it.optBoolean("carry")}.map{it.text("name")})
    }}
    val limits=remember {mutableStateMapOf<String,String>().apply {
        status.rows("items").drop(1).forEach { put(it.text("name"),decimal(it.optLong("base_limit",it.optLong("limit")))) }
    }}
    Text(b.period+" · 分配预算",style=titleStyle)
    Field(total,"总支出上限（元）",KeyboardType.Decimal){total=it}
    Field(target,"储蓄目标（元）",KeyboardType.Decimal){target=it}
    Text("结转只增加下期同名分项的可用额度，总预算保持不变。下期需继续设置该分项。",color=muted)
    (names+limits.keys).distinct().forEach { n->
        Field(limits[n].orEmpty(),n+"（可选）",KeyboardType.Decimal){limits[n]=it}
        if(!limits[n].isNullOrBlank()) SwitchRow("剩余额度结转到下期",n in carry){
            if(it)carry.add(n) else carry.remove(n)
        }
    }
    Pick("添加分类预算",b.config.rows("categories").filter{it.text("name") !in limits},""){id->
        val name=b.config.rows("categories").first{it.text("id")==id}.text("name")
        limits[name]=""
    }
    Button({
        val parts=obj()
        limits.forEach { (n,v)-> if(v.isNotBlank())parts.put(n,fen(v)?:0) }
        val data=obj("total" to (fen(total)?:0),"target" to (fen(target)?:-1),"limits" to parts,"carry" to org.json.JSONArray(carry.filter{parts.has(it)}))
        b.change {it.request("budgets/"+b.period,data,"PUT")}
    },Modifier.fillMaxWidth(),enabled=!b.busy){Text("保存本期预算")}
}
@Composable fun Settings(b:Book) {
    val c=LocalContext.current
    val s=b.config.getJSONObject("settings")
    var payday by remember {mutableStateOf(s.text("payday"))}
    var salary by remember {mutableStateOf(s.text("period_mode")=="salary")}
    var threshold by remember {mutableStateOf(decimal(s.optLong("large_amount")))}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { c.tip(if(it)"已允许通知" else "可在系统设置中开启") }
    Text("账本设置",style=titleStyle)
    Text(b.api?.origin.orEmpty(),color=muted)
    SwitchRow("按发薪日划分账期",salary){salary=it}
    Field(payday,"每月发薪日（1–31）",KeyboardType.Number){payday=it}
    Field(threshold,"单笔大额预警（元）",KeyboardType.Decimal){threshold=it}
    Button({
        val data=obj("period_mode" to if(salary)"salary" else "calendar","payday" to (payday.toIntOrNull()?:0),"large_amount" to (fen(threshold)?:0))
        b.change({b.period="";b.clearFilter();b.close()}) { it.request("settings",data,"PUT") }
    },Modifier.fillMaxWidth()){Text("应用账期与预警设置")}
    HorizontalDivider()
    OutlinedButton({b.modal="accounts"}) {Text("账户与期初余额")}
    OutlinedButton({b.modal="manage"}) {Text("分类、标签和商户规则")}
    OutlinedButton({b.modal="ops"}) {Text("服务器运行记录")}
    Privacy(b)
    HorizontalDivider()
    Text("截图与通知",style=titleStyle)
    Text("仅在你点击磁贴时截屏一次，不监听屏幕内容，不读取其他应用输入。图片加密暂存在本机，联网后上传至你的服务器。配置模型后，服务器会把排队截图发给所选模型。")
    if(Build.VERSION.SDK_INT>=30) {
        OutlinedButton({c.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS))}){Text("管理截屏记账权限")}
        if(ScreenService.active!=null) TextButton({ScreenService.active?.disableSelf();b.close()}) {Text("关闭截屏服务")}
    }
    if(Build.VERSION.SDK_INT>=33) TextButton({permission.launch(Manifest.permission.POST_NOTIFICATIONS)}){Text("允许记账和预算通知")}
    Text("在下拉面板编辑磁贴，添加「截屏记账」。若系统限制后台同步，可允许自启动并解除电池限制。也可直接用相册分享。",color=muted)
    val last=b.prefs().getString("undo","").orEmpty()
    if(last.isNotEmpty()) TextButton({b.change({b.prefs().edit().remove("undo").apply();b.close()}){it.request("merges/$last/undo",obj())}}){Text("撤销最近一次手动合并")}
    HorizontalDivider()
    Text("MCP · 只读令牌",style=titleStyle)
    var name by remember {mutableStateOf("")}
    var days by remember {mutableStateOf("90")}
    Field(name,"令牌名称"){name=it}
    Field(days,"有效天数（1–3650）",KeyboardType.Number){days=it}
    Button({val data=obj("name" to name,"days" to (days.toIntOrNull()?:0));b.change({b.token=it.text("token");name=""}) {it.request("tokens",data)}},
        enabled=name.isNotBlank()&&!b.busy){Text("创建只读令牌")}
    if(b.token.isNotEmpty()){
        Text("仅显示一次，长按复制后妥善保管。")
        SelectionContainer {Text(b.token,fontFamily=numeric)}
    }
    b.tokens.forEach { t ->
        Line(t.text("name"),t.text("expires_at").take(10)+" 到期")
        Text("最近调用 "+t.text("last_used_at").ifEmpty {"暂无"},color=muted)
        TextButton({b.change({b.token=""}) {it.request("tokens/"+t.text("id"),null,"DELETE")}}){Text("吊销 "+t.text("name"),color=Red)}
    }
    HorizontalDivider()
    OutlinedButton({b.change({b.signOut()}) { it.request("logout",obj()) }}){Text("退出登录")}
}

@Composable fun Accounts(b:Book) {
    val rows=b.config.rows("accounts")
    var active by remember {mutableStateOf("")}
    var name by remember {mutableStateOf("")}
    var opening by remember {mutableStateOf("0")}
    var kind by remember {mutableStateOf("cash")}
    val kinds=linkedMapOf("cash" to "现金及储蓄","fund" to "公积金","credit" to "信用账户")
    Text("账户与期初余额",style=titleStyle)
    Pick("编辑",listOf(obj("name" to "新增账户","id" to ""))+rows,active) { key ->
        active=key
        val item=rows.find {it.text("id")==key}
        kind=item?.text("kind")?:"cash"
        name=item?.text("name").orEmpty()
        opening=decimal(item?.optLong("opening")?:0L)
    }
    Field(name,"账户名称"){name=it}
    if(active.isEmpty()) Chips(kinds.values.toList(),kinds.getValue(kind)) { value -> kind=kinds.entries.first {it.value==value}.key }
    Field(opening,"期初余额（元，欠款填负数）",KeyboardType.Text){opening=it}
    Text("修改期初余额会重新计算当前余额，不影响收支。",color=muted)
    Button({
        val n=fen(opening.removePrefix("-"))
        if(n==null){b.message="请检查余额";return@Button}
        val data=obj("name" to name,"kind" to kind,"opening" to if(opening.startsWith("-"))-n else n)
        b.change {if(active.isEmpty())it.request("accounts",data) else it.request("accounts/$active",data,"PUT")}
    },enabled=name.isNotBlank()&&!b.busy){Text("保存账户")}
    if(active.isNotEmpty()&&active!="bank"&&active!="fund") RemoveItem(b,"accounts/$active","账户")
}
