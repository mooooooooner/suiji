package cn.suiji.ledger

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    private val vm by viewModels<Book>()
    private val credential = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) vm.unlock()
    }
    @Suppress("DEPRECATION")
    fun authenticate(biometric:Boolean) {
        val manager=getSystemService(android.app.KeyguardManager::class.java)
        if (!manager.isDeviceSecure) { tip("请先设置手机锁屏密码");return }
        if (biometric && android.os.Build.VERSION.SDK_INT>=28) {
            val prompt=android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("解锁随记")
                .setNegativeButton("取消",mainExecutor) { _,_-> }
                .build()
            prompt.authenticate(android.os.CancellationSignal(),mainExecutor,
                object:android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result:android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                        if(!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) vm.unlock()
                    }
                    override fun onAuthenticationError(code:Int,error:CharSequence) {tip(error.toString())}
                })
        } else manager.createConfirmDeviceCredentialIntent("解锁随记","请验证手机锁屏密码")?.let { credential.launch(it) }
    }
    override fun onStop() {
        if(!isChangingConfigurations && vm.lockEnabled && vm.api!=null) vm.locked=true
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState == null) handle(intent)
        setContent { Suiji(vm) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onResume() { super.onResume(); if (vm.api != null && !vm.locked) vm.refresh() }
    @Suppress("DEPRECATION")
    private fun handle(i: Intent) {
        when (i.action) {
            "cn.suiji.NEW" -> vm.entry()
            "cn.suiji.INBOX" -> vm.tab = 2
            "cn.suiji.EDIT", "cn.suiji.UNDO" -> {
                val id=i.getStringExtra("id").orEmpty()
                if (i.getStringExtra("origin")==vm.api?.origin && id.matches(Regex("[0-9a-f-]{36}"))) {
                    vm.notice=Notice(id,if(i.action=="cn.suiji.UNDO") i.getStringExtra("revision") else null)
                }
            }
            "cn.suiji.SETTINGS" -> vm.modal = "settings"
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (i.action == Intent.ACTION_SEND) listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                    else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                vm.shared = list
                vm.tab = 2
                vm.importShared()
            }
        }
    }
}

class Book(private val app: Application) : AndroidViewModel(app) {
    var api by mutableStateOf(Api.load(app))
    var lockEnabled by mutableStateOf(prefs().getBoolean("lock",false))
    var locked by mutableStateOf(lockEnabled && api!=null)
    var notice by mutableStateOf<Notice?>(null)
    var undo by mutableStateOf<Notice?>(null)
    var pendingSubmit by mutableStateOf(api?.let { Submission(app,it.origin).pending() }==true)
    var exportFormat by mutableStateOf("")
    var screenshot by mutableStateOf("")
    var shared = emptyList<Uri>()
    var advances by mutableStateOf<List<JSONObject>>(emptyList())
    var tab by mutableIntStateOf(0)
    var modal by mutableStateOf("")
    var editing by mutableStateOf<JSONObject?>(null)
    var origin by mutableStateOf<JSONObject?>(null)
    var period by mutableStateOf("")
    var home by mutableStateOf(prefs().getStringSet("home",null)?.toSet() ?: homeSections.keys.toSet())
    var annual by mutableStateOf(false)
    var amortized by mutableStateOf(prefs().getBoolean("amortized",false))
    var exclude by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var loginError by mutableStateOf("")
    var refreshError by mutableStateOf("")
    var message by mutableStateOf("")
    var config by mutableStateOf(obj())
    var reports by mutableStateOf<Map<String,JSONObject>>(emptyMap())
    var captures by mutableStateOf<List<JSONObject>>(emptyList())
    var tokens by mutableStateOf<List<JSONObject>>(emptyList())
    var trash by mutableStateOf<List<JSONObject>>(emptyList())
    var token by mutableStateOf("")
    var filter by mutableStateOf("")
    var dimension by mutableStateOf("category")
    var filterType by mutableStateOf("category")
    var search by mutableStateOf("")
    var constraints by mutableStateOf(obj())
    fun clearFilter() {
        offset=0;filter="";search="";constraints=obj()
    }
    fun drill(type:String,value:String) {
        clearFilter();filterType=type;filter=value;tab=1;refresh()
    }
    fun historyArgs(args:JSONObject):JSONObject {
        val query=JSONObject(args.toString()).put("limit",100).put("offset",offset)
        if(filter.isNotEmpty()) {
            when(filterType) {
                "category" -> query.put("categories",org.json.JSONArray(listOf(filter)))
                "group" -> query.put("spend_group",filter)
                "platform" -> query.put("platform",filter)
                "merchant" -> query.put("spend_merchant",filter)
                "day" -> query.put("accounting_date",filter)
            }
            query.put("net_only",true)
        }
        if(search.isNotBlank())query.put("search",search.trim())
        constraints.keys().forEach {query.put(it,constraints.get(it))}
        return query
    }
    var offset by mutableIntStateOf(0)
    private var fetch: Job? = null
    private var loadedView by mutableStateOf<String?>(null)
    private val viewKey get() = listOf(key, amortized, exclude, dimension, historyArgs(obj())).toString()
    val matchesReport get() = loadedView == null || loadedView == viewKey
    val key get() = if (annual) period.take(4) else period
    fun prefs() = app.getSharedPreferences("ui",0)
    fun data(name: String) = reports[name] ?: obj()
    fun importShared() {
        if (shared.isEmpty() || api == null || locked) return
        val files = shared
        shared = emptyList()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                files.forEach { uri ->
                    runCatching { Queue.ingest(app,uri) }.onFailure { app.tip(it.message ?: "导入失败") }
                }
            }
            refresh()
        }
    }
    private fun fail(e: Throwable) {
        if (e is CancellationException) throw e
        if (e is ApiError && e.code == 401) signOut()
        message = when (e) {
            is ApiError, is IllegalArgumentException -> e.message ?: "请检查输入"
            else -> "无法连接服务器，请检查网络和 HTTPS 地址"
        }
    }
    fun signOut() {
        fetch?.cancel()
        Api.clear(app)
        notice=null;undo=null;locked=false;pendingSubmit=false;screenshot=""
        app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        api=null; loadedView=null; advances=emptyList(); reports=emptyMap(); captures=emptyList(); tokens=emptyList(); trash=emptyList()
        refreshError="";loginError="";message=""
        clearFilter();token=""; period=""; config=obj(); editing=null; origin=null; modal=""; tab=0; loading=false
    }
    fun login(server: String, password: String) {
        if (busy) return
        loginError=""
        busy=true
        viewModelScope.launch {
            try {
                api=withContext(Dispatchers.IO) { Api.login(app,server,password) }
                prefs().edit().putString("server",server).apply()
                pendingSubmit=Submission(app,api!!.origin).pending()
                Queue.resume(app)
                importShared()
                refresh()
            } catch(e: Exception) {
                fail(e)
                loginError=message
                message=""
            } finally { busy=false }
        }
    }
    fun unlock() {
        locked=false
        importShared()
        refresh()
    }
    fun export(uri:Uri,format:String) {
        val client=api ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(app.contentResolver.openOutputStream(uri,"wt")) { "无法写入所选文件" }.use {
                        client.export(format,it)
                    }
                }
                message="已导出 "+format.uppercase()
            } catch(e:Exception) {
                if(e is ApiError) fail(e) else message="导出未完成，请检查网络和存储空间，删除不完整文件"
            }
        }
    }
    fun forgetSubmission() {
        if (busy) return
        api?.let { Submission(app,it.origin).discard() }
        pendingSubmit=false
    }
    fun submit(path:String?=null,body:JSONObject=obj(),method:String="POST") {
        val client=api ?: return
        if (busy) return
        val file=Submission(app,client.origin)
        busy=true
        viewModelScope.launch {
            try {
                val res=withContext(Dispatchers.IO) {
                    if (path!=null) file.prepare(path,body,method)
                    file.send(client)
                }
                if (client!==api) return@launch
                val t=res.optJSONObject("transaction")?:res
                prefs().edit().putString("account",t.text("account_id")).putString("category",t.text("category_id")).apply()
                when {
                    res.has("undo_revision") -> undo=Notice(t.text("id"),res.text("undo_revision"))
                    res.text("action")=="pending_review" -> message="疑似重复，请到待确认箱核对"
                    res.text("action")=="merged" -> {
                        prefs().edit().putString("undo",res.text("undo_id")).apply()
                        message="已补全原单，可在设置中撤销"
                    }
                    else -> message="账单已更新"
                }
                close()
                refresh()
            } catch(e:Exception) {
                fail(e)
            } finally {
                if(client===api) pendingSubmit=file.pending()
                busy=false
            }
        }
    }
    fun undoPosting(post:Notice) {
        change({close();message="已撤销，30 天内可在回收站恢复"}) {
            it.request("transactions/"+post.id+"/undo",obj("revision" to post.revision))
        }
    }
    fun change(done: (JSONObject)->Unit = { close() }, action: (Api)->JSONObject) {
        val client=api ?: return
        if (busy) return
        busy=true
        viewModelScope.launch {
            try {
                val response=withContext(Dispatchers.IO) { action(client) }
                if (client === api) { busy=false; done(response); refresh() }
            } catch(e: Exception) { fail(e) } finally { busy=false }
        }
    }
    fun close() { screenshot="";modal=""; editing=null; origin=null; token="" }
    fun entry(t: JSONObject? = null) {
        if (busy) return
        editing=t; modal="new"; origin=null
        if (t != null && t.text("duplicate_of").isNotEmpty()) {
            change({ origin=it }) { it.request("transactions/"+t.text("duplicate_of")) }
        }
    }
    fun refresh() {
        val client=api ?: return
        fetch?.cancel()
        refreshError=""
        loading=true
        fetch=viewModelScope.launch {
            try {
                val settings=withContext(Dispatchers.IO) { client.request("bootstrap") }
                config=settings
                if (period.isEmpty()) period=settings.text("current_period")
                val requestView=viewKey
                val args=obj("period_key" to key,"amortized" to amortized,"exclude_non_recurring" to exclude)
                val month=obj("month" to period)
                val requests=mapOf(
                    "get_surplus_summary" to args, "get_category_breakdown" to JSONObject(args.toString()).put("group_by",dimension).put("top_n",100),
                    "get_budget_status" to month, "get_surplus_forecast" to month,
                    "get_account_balances" to obj(), "get_pending_and_anomalies" to month,
                    "get_recurring_items" to obj(), "get_monthly_trend" to obj(
                        "month" to if (annual) key+"-12" else period, "months" to if (annual) 12 else 6,
                        "amortized" to amortized,"exclude_non_recurring" to exclude),
                    "query_transactions" to historyArgs(args)
                )
                supervisorScope {
                val next=requests.map { (name,body) -> async(Dispatchers.IO) { name to client.report(name,body) } }
                val files=async(Dispatchers.IO) { client.list("captures") }
                val keys=async(Dispatchers.IO) { client.list("tokens") }
                val outstanding=async(Dispatchers.IO) { client.request("advances").rows("items") }
                val deleted=async(Dispatchers.IO) { client.list("trash") }
                val results = next.awaitAll().toMap()
                val images = files.await()
                val access = keys.await()
                val removed = deleted.await()
                val unpaid = outstanding.await()
                loadedView=requestView
                reports=results
                captures=images;tokens=access;trash=removed;advances=unpaid
                }
            } catch(e: Exception) {
                fail(e)
                if(api!=null) { refreshError=message;message="" }
            } finally { if (isActive) loading=false }
        }
    }
    fun move(delta: Long) {
        if (period.isEmpty()) return
        period=YearMonth.parse(period).plusMonths(if (annual) delta*12 else delta).toString()
        if(filterType=="day")filter=""
        offset=0;refresh()
    }
}
