package cn.suiji.ledger

import android.app.KeyguardManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.LocalDate

data class Notice(val id:String,val revision:String?)

@Composable fun NoticeHandler(b:Book) {
    val post=b.notice?:return
    var row by remember(post) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(post,b.busy) {
        if (b.busy || row!=null) return@LaunchedEffect
        val client=b.api?:return@LaunchedEffect
        try {
            val t=withContext(Dispatchers.IO) { client.request("transactions/"+post.id) }
            if(post.revision==null) {
                b.notice=null
                b.entry(t)
            } else row=t
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { b.message="无法打开账单，请刷新核对";b.notice=null }
    }
    row?.let { t ->
        AlertDialog(onDismissRequest={b.notice=null},title={Text("撤销这笔记账？")},
            text={Text(t.text("merchant")+" "+t.money("amount")+"\n将移到回收站，30 天内可恢复。")},
            confirmButton={TextButton({b.notice=null;b.undoPosting(post)},enabled=!b.busy){Text("撤销记账")}},
            dismissButton={TextButton({b.notice=null}){Text("取消")}})
    }
}

@Composable fun Locked(b:Book) {
    val activity=LocalContext.current as MainActivity
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(32.dp),verticalArrangement=Arrangement.Center) {
            Text("随记 · 账本已锁定",style=MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(28.dp))
            if(Build.VERSION.SDK_INT>=28) Button({activity.authenticate(true)},Modifier.fillMaxWidth()) {Text("指纹或面容解锁")}
            OutlinedButton({activity.authenticate(false)},Modifier.fillMaxWidth()) {Text("用手机锁屏密码解锁")}
            TextButton({b.signOut()}) {Text("清除本机登录，重新输入账本密码")}
        }
    }
}

@Composable fun RetrySubmission(b:Book) {
    var ask by remember {mutableStateOf(false)}
    Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text("上一笔提交结果未知。重试会发送同一笔内容，可先到账单核对。")
            Row {
                TextButton({b.submit()},enabled=!b.busy){Text("重试原提交")}
                TextButton({ask=true},enabled=!b.busy){Text("清除本机重试记录")}
            }
        }
    }
    if(ask) AlertDialog(onDismissRequest={ask=false},title={Text("已核对这笔账单？")},
        text={Text("清除后无法再按原请求重试。服务器已入账的记录会保留。")},
        confirmButton={TextButton({b.forgetSubmission();ask=false;b.close();b.refresh()}){Text("确认清除")}},
        dismissButton={TextButton({ask=false}){Text("取消")}})
}

// 文件选择器可能使应用进入后台。解锁后才允许写出数据。
@Composable fun ExportLauncher(b:Book) {
    var destination by remember {mutableStateOf<Pair<Uri,String>?>(null)}
    val json=rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if(uri!=null) destination=uri to "json"
    }
    val csv=rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        if(uri!=null) destination=uri to "csv"
    }
    LaunchedEffect(b.exportFormat) {
        val format=b.exportFormat
        if(format.isNotEmpty()) {
            b.exportFormat=""
            try {
                (if(format=="csv")csv else json).launch("suiji-"+LocalDate.now(zone)+"."+format)
            } catch(_:android.content.ActivityNotFoundException){b.message="未找到系统文件选择器"}
        }
    }
    LaunchedEffect(destination,b.locked) {
        if(!b.locked) destination?.let { (uri,format)->destination=null;b.export(uri,format) }
    }
}

@Composable fun Privacy(b:Book) {
    val c=LocalContext.current
    SwitchRow("回到应用时验证身份",b.lockEnabled) {
        if(it && !c.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            b.message="请先设置手机锁屏密码"
        } else {
            b.lockEnabled=it
            b.prefs().edit().putBoolean("lock",it).apply()
            if(it)c.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        }
    }
    Text("应用锁保护前台账本，锁定后仍会同步截图。开启后通知隐藏金额和商户。",color=muted)
    Text("导出账本",style=titleStyle)
    Text("JSON 含完整账本、回收站和审计记录，CSV 含未删除的交易，金额为分。两种文件均未加密，请保存在可信位置。",color=muted)
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        OutlinedButton({b.exportFormat="json"}){Text("导出 JSON")}
        OutlinedButton({b.exportFormat="csv"}){Text("导出 CSV")}
    }
    val active=b.config.getJSONObject("settings").optInt("image_retention_days")>0
    var ask by remember {mutableStateOf(false)}
    fun retention(days:Int) {
        b.change({b.message="已更新截图保留策略";b.refresh()}) {
            it.request("settings",obj("image_retention_days" to days),"PUT")
        }
    }
    SwitchRow("确认满 180 天后仅留缩略图",active){if(it)ask=true else retention(0)}
    Text("默认永久保留。只处理已核对的截图，已有备份不变。",color=muted)
    if(ask) AlertDialog(onDismissRequest={ask=false},title={Text("启用自动清理原图？")},
        text={Text("符合条件的原图将被永久删除，账单、识别记录和缩略图保留。关闭此设置无法恢复已删除的原图。")},
        confirmButton={TextButton({ask=false;retention(180)}){Text("启用清理")}},
        dismissButton={TextButton({ask=false}){Text("取消")}})
}

@Composable fun Screenshot(b:Book) {
    val id=b.screenshot
    var result by remember(id) {mutableStateOf<Pair<android.graphics.Bitmap,Boolean>?>(null)}
    var label by remember(id) {mutableStateOf("正在读取截图…")}
    LaunchedEffect(id) {
        try {
            result=withContext(Dispatchers.IO) {b.api?.screenshot(id)}
            label=if(result?.second==true)"缩略图 · 原图已清理" else "上传原图 · 双指缩放"
        } catch(e:CancellationException){throw e}
        catch(e:Exception){label=if(e is ApiError)e.message.orEmpty() else "无法读取截图"}
    }
    Dialog(onDismissRequest={b.screenshot=""},properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f))
                    TextButton({b.screenshot=""}) {Text("关闭")}
                }
                result?.let { (image,_) ->
                    var scale by remember {mutableFloatStateOf(1f)}
                    var pan by remember {mutableStateOf(Offset.Zero)}
                    val state=rememberTransformableState { zoom,offset,_ ->
                        scale=(scale*zoom).coerceIn(1f,24f)
                        pan=if(scale==1f)Offset.Zero else pan+offset
                    }
                    Box(Modifier.fillMaxSize().graphicsLayer {clip=true}.transformable(state)) {
                        Image(image.asImageBitmap(),"账单截图",Modifier.fillMaxSize().graphicsLayer {
                            scaleX=scale;scaleY=scale;translationX=pan.x;translationY=pan.y
                        })
                    }
                }
            }
        }
    }
}
