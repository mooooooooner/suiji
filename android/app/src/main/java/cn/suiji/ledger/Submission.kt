package cn.suiji.ledger

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

// 首次发出前落盘。只重放已保存的完整请求，避免重试时混入新的编辑或时间戳。
class Submission(context: Context, origin: String) {
    private val suffix = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val file = AtomicFile(File(context.noBackupFilesDir, "pending-$suffix"))

    fun pending() = file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()
    fun discard() = file.delete()
    fun prepare(path: String, body: JSONObject, method: String) {
        require(!pending()) { "请先核对上一笔提交" }
        val data = obj("path" to path, "method" to method,
            "body" to body.put("client_req_id", UUID.randomUUID().toString()))
        val bytes = Vault.seal(data.toString().toByteArray())
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
    fun send(client: Api): JSONObject {
        val data = JSONObject(String(Vault.open(file.readFully())))
        return try {
            val result = client.request(data.getString("path"), data.getJSONObject("body"), data.getString("method"))
            discard()
            result
        } catch (e: ApiError) {
            if (canDismissSubmission(e.code)) discard()
            throw e
        }
    }
}
