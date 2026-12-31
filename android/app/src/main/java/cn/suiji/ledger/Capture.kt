package cn.suiji.ledger

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.work.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalTime
import java.time.ZoneId
import java.util.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

fun Context.tip(message: String) {
    Handler(Looper.getMainLooper()).post { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
}
private fun quiet():Boolean {
    val time=LocalTime.now(zone)
    return quietAt(time)
}
fun Context.notifyLedger(text: String, id: Int = 10, alert:JSONObject?=null,origin:String=""): Boolean {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
    val nm = getSystemService(NotificationManager::class.java)
    if (!nm.areNotificationsEnabled()) return false
    val channel=if(quiet())"sync" else "ledger"
    nm.createNotificationChannel(NotificationChannel("ledger","记账提醒",NotificationManager.IMPORTANCE_DEFAULT))
    nm.createNotificationChannel(NotificationChannel("sync","静音时段同步",NotificationManager.IMPORTANCE_LOW))
    val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).setAction("cn.suiji.INBOX"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    if(nm.getNotificationChannel(channel).importance==NotificationManager.IMPORTANCE_NONE)return false
    val hidden=getSharedPreferences("ui",0).getBoolean("lock",false)
    val content=if(hidden)"有新的记账消息，请解锁查看" else text
    val builder=Notification.Builder(this, channel).setSmallIcon(R.drawable.capture)
        .setContentTitle("随记").setContentText(content).setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
    val key=alert?.text("transaction_id").orEmpty()
    if(key.isNotEmpty()) {
        fun action(suffix:String):PendingIntent {
            val intent=Intent(this, MainActivity::class.java).setAction("cn.suiji."+suffix)
                .putExtra("id",key).putExtra("revision",alert?.text("revision")).putExtra("origin",origin)
                .setData(Uri.parse("suiji://transaction/$key"))
            return PendingIntent.getActivity(this,id,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val edit=action("EDIT")
        builder.setContentIntent(edit)
        builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,"修改",edit).build())
        builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,"撤销",action("UNDO")).build())
    }
    nm.notify(id,builder.build())
    return true
}

object Queue {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private fun dir(c: Context) = File(c.noBackupFilesDir, "outbox").apply { mkdirs() }
    fun count(c: Context) = dir(c).listFiles()?.count { it.extension == "enc" } ?: 0
    fun resume(c: Context) {
        val manager = WorkManager.getInstance(c)
        manager.enqueueUniquePeriodicWork("alerts", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<Alerts>(15, TimeUnit.MINUTES).setConstraints(online).build())
        if (count(c) > 0) manager.enqueueUniqueWork("screens", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<Sync>().setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }
    fun watch(c:Context,api:Api,key:String) {
        WorkManager.getInstance(c).enqueueUniqueWork("result-$key",ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<CaptureResult>().setInputData(workDataOf("id" to key,"origin" to api.origin))
                .setConstraints(online).build())
    }
    private fun deliver(c:Context,api:Api,key:String?=null) {
        if(quiet() || Api.load(c)?.origin!=api.origin)return
        val sent=api.list(if(key==null)"alerts" else "alerts?capture_id=$key").filter { item ->
            c.notifyLedger(item.text("message"),item.text("key").hashCode(),item,api.origin)
        }
        if(sent.isNotEmpty())api.request("alerts/ack",obj("keys" to JSONArray(sent.map {it.text("key")})))
    }
    class CaptureResult(c:Context,params:WorkerParameters): CoroutineWorker(c,params) {
        override suspend fun doWork():Result=withContext(Dispatchers.IO) {
            val c=applicationContext
            val key=inputData.getString("id")?:return@withContext Result.success()
            val api=Api.load(c)?:return@withContext Result.success()
            if(inputData.getString("origin")!=api.origin || quiet())return@withContext Result.success()
            try {
                repeat(16) {
                    delay(if(it<6)1500L else 3000L)
                    val status=api.request("captures/$key")
                    if(status.text("state") in listOf("done","failed")) {
                        deliver(c,api,key)
                        return@withContext Result.success()
                    }
                    if(!status.optBoolean("ai_enabled"))return@withContext Result.success()
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){ /* 定期轮询继续处理未读提醒 */ }
            Result.success()
        }
    }
    fun ingest(c: Context, uri: Uri) {
        require(uri.scheme == "content") { "仅支持系统分享的图片" }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        require(opts.outWidth > 0 && opts.outHeight > 0 && opts.outWidth.toLong()*opts.outHeight <= 48000000) { "图片过大或无法读取" }
        val bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: error("无法读取截图")
        save(c, bmp)
    }
    fun save(c: Context, bitmap: Bitmap) {
        val origin = Api.load(c)?.origin ?: error("请先登录随记，再分享截图")
        val (w,h) = bitmap.width to bitmap.height
        val scale = if (h > w * 2.5) 1.0 else minOf(1.0, 1600.0/maxOf(w,h))
        val scaled = Bitmap.createScaledBitmap(bitmap, maxOf(1,(w*scale).toInt()), maxOf(1,(h*scale).toInt()), true)
        val data = ByteArrayOutputStream().apply {
            write((origin+"\n").toByteArray())
            check(scaled.compress(Bitmap.CompressFormat.JPEG, 82, this))
        }
        scaled.recycle()
        if (bitmap !== scaled) bitmap.recycle()
        val id = UUID.randomUUID().toString()
        val file = File(dir(c), "$id.tmp")
        file.writeBytes(Vault.seal(data.toByteArray()))
        check(file.renameTo(File(dir(c), "$id.enc")))
        resume(c)
        if (!c.notifyLedger("截图已加密保存，等待同步 · ${count(c)} 张")) c.tip("截图已加入同步队列")
    }
    class Sync(c: Context, params: WorkerParameters) : CoroutineWorker(c, params) {
        override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
            val c = applicationContext
            val api = Api.load(c) ?: return@withContext Result.success()
            var retry = false
            for (file in dir(c).listFiles().orEmpty().filter { it.extension=="enc" }.sortedBy { it.lastModified() }) {
                try {
                    val bytes = Vault.open(file.readBytes())
                    val split = bytes.indexOf(10.toByte())
                    if (String(bytes,0,split) != api.origin) continue
                    val result = api.upload(file.nameWithoutExtension, bytes.copyOfRange(split+1, bytes.size))
                    if(result.text("state")=="queued") watch(c,api,result.text("capture_id"))
                    file.delete()
                    c.notifyLedger(if (result.text("state")=="duplicate_image") "这张截图已提交" else "已同步，点此查看识别进度")
                } catch (e:CancellationException) {throw e}
                catch (e: ApiError) {
                    c.notifyLedger("截图保留在本机 · ${e.message}")
                    retry = true
                } catch (_: Exception) { return@withContext Result.retry() }
            }
            if (retry) Result.retry() else Result.success()
        }
    }
    class Alerts(c: Context, params: WorkerParameters) : CoroutineWorker(c, params) {
        override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
            val c = applicationContext
            val time = LocalTime.now(ZoneId.of("Asia/Shanghai"))
            if (quietAt(time)) return@withContext Result.success()
            val api = Api.load(c) ?: return@withContext Result.success()
            try {
                deliver(c,api)
                Result.success()
            } catch (_: Exception) { Result.retry() }
        }
    }
}

class CaptureTile : TileService() {
    override fun onClick() {
        super.onClick()
        val service = ScreenService.active
        if (Build.VERSION.SDK_INT < 30 || service == null) {
            val open = Intent(this, MainActivity::class.java).setAction("cn.suiji.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this,2,open,PendingIntent.FLAG_IMMUTABLE))
            else @Suppress("DEPRECATION") startActivityAndCollapse(open)
        } else if (!isLocked) service.capture()
        else tip("请解锁后再截屏")
    }
}
class ScreenService : AccessibilityService() {
    companion object { internal var active: ScreenService? = null }
    override fun onServiceConnected() { active = this }
    override fun onDestroy() { active = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    @androidx.annotation.RequiresApi(30)
    fun capture() {
        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        Handler(mainLooper).postDelayed({
            if (active !== this) return@postDelayed
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bmp = result.hardwareBuffer.use {
                        Bitmap.wrapHardwareBuffer(it, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    } ?: return onFailure(-1)
                    if ((1..8).all { i -> (1..10).all { j -> bmp.getPixel(i*bmp.width/9, j*bmp.height/11) and 0xffffff == 0 } }) {
                        bmp.recycle()
                        return onFailure(-1)
                    }
                    Queue.scope.launch {
                        runCatching { Queue.save(applicationContext, bmp) }.onFailure { tip(it.message ?: "截屏未保存") }
                    }
                }
                override fun onFailure(errorCode: Int) { tip("页面可能受系统防截屏保护，请切换至账单详情页或手动记账") }
            })
        }, 550)
    }
}
