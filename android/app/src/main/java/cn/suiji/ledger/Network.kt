package cn.suiji.ledger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
    pairs.forEach { (k, v) -> put(k, v) }
}
fun JSONArray.rows() = List(length()) { getJSONObject(it) }
fun JSONObject.rows(key: String) = optJSONArray(key)?.rows() ?: emptyList()
fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

object Vault {
    private const val alias = "suiji-private"
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun seal(bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(bytes)
    }
    fun open(bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }
}

class ApiError(val code: Int, message: String) : IOException(message)
class Api(val origin: String, private val token: String) {
    private fun <T> execute(path: String, method: String, body: RequestBody?, read: (okhttp3.Response)->T): T {
        val request = Request.Builder().url(origin + "/api/v1/" + path).method(method, body)
        if (token.isNotEmpty()) request.header("Authorization", "Bearer $token")
        client.newCall(request.build()).execute().use { res ->
            if (!res.isSuccessful) throw ApiError(res.code, runCatching {
                JSONObject(res.body?.string().orEmpty()).getString("error")
            }.getOrDefault("服务暂不可用（${res.code}）"))
            return read(res)
        }
    }
    private fun call(path: String, method: String, body: RequestBody?) =
        execute(path, method, body) { it.body?.string().orEmpty() }

    fun export(format: String, out: java.io.OutputStream) {
        require(format=="json" || format=="csv")
        execute("export.$format","GET",null) { res ->
            val body=requireNotNull(res.body)
            val size=body.byteStream().copyTo(out)
            if (size==0L || body.contentLength()>=0 && size!=body.contentLength()) throw IOException()
        }
    }
    fun screenshot(id:String) = execute("captures/$id/image","GET",null) { res ->
        val data=requireNotNull(res.body).bytes()
        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
        android.graphics.BitmapFactory.decodeByteArray(data,0,data.size,opts)
        while (opts.outWidth/opts.inSampleSize.coerceAtLeast(1)>3072 || opts.outHeight/opts.inSampleSize.coerceAtLeast(1)>6144 ||
            opts.outWidth.toLong()*opts.outHeight/opts.inSampleSize.coerceAtLeast(1)/opts.inSampleSize.coerceAtLeast(1)>6000000)
            opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
        opts.inJustDecodeBounds=false
        val image=requireNotNull(android.graphics.BitmapFactory.decodeByteArray(data,0,data.size,opts)) { "图片读取失败" }
        image to (res.header("X-Image-Variant")=="thumbnail")
    }
    fun request(path: String, data: JSONObject? = null, method: String = if (data == null) "GET" else "POST"): JSONObject =
        JSONObject(call(path, method, data?.toString()?.toRequestBody("application/json".toMediaType())))
    fun list(path: String) = JSONArray(call(path, "GET", null)).rows()
    fun report(name: String, args: JSONObject = obj()) = request("reports/$name", args)
    fun upload(id: String, data: ByteArray): JSONObject {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("client_req_id", id)
            .addFormDataPart("image", "capture.jpg", data.toRequestBody("image/jpeg".toMediaType())).build()
        return JSONObject(call("captures", "POST", body))
    }
    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(45, TimeUnit.SECONDS).build()
        private fun file(c: Context) = File(c.noBackupFilesDir, "session")
        fun login(c: Context, address: String, password: String): Api {
            val url = address.trim().trimEnd('/').toHttpUrl()
            require(url.isHttps && url.encodedPath == "/" && url.username.isEmpty() &&
                url.password.isEmpty() && url.query == null && url.fragment == null) { "请填写 HTTPS 域名" }
            val base = url.toString().trimEnd('/')
            val data = Api(base, "").request("login", obj("password" to password))
            file(c).writeBytes(Vault.seal(data.put("origin", base).toString().toByteArray()))
            return Api(base, data.getString("token"))
        }
        fun load(c: Context): Api? = runCatching {
            val session = JSONObject(String(Vault.open(file(c).readBytes())))
            Api(session.getString("origin"), session.getString("token"))
        }.getOrNull()
        fun clear(c: Context) { file(c).delete() }
    }
}
