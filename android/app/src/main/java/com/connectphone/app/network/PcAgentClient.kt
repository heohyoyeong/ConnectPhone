package com.connectphone.app.network

import com.connectphone.app.data.*
import com.connectphone.app.vpn.ConnectPhoneVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class PcAgentClient(private val tokenProvider: () -> String) {

    private val json = Json { ignoreUnknownKeys = true }

    // Because ConnectPhone app is excluded from Android TUN (to prevent routing loops),
    // all API & WebSocket traffic to the PC agent goes explicitly through sing-box's local HTTP proxy
    // into the encrypted VLESS+Reality tunnel -> 10.254.0.1:18443 -> PC loopback 127.0.0.1:18443.
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", ConnectPhoneVpnService.LOCAL_PROXY_PORT)))
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val wsClient: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    // Fresh connections test the current network, not a pooled connection from the previous Wi-Fi.
    private val probeClient = httpClient.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    internal suspend fun verifyPc() = withContext(Dispatchers.IO) {
        val request = baseRequest("/api/ping").build()
        val response = try {
            probeClient.newCall(request).execute()
        } catch (e: InterruptedIOException) {
            throw IOException("PC 응답 시간 초과 (12초)", e)
        } catch (e: java.net.ConnectException) {
            throw IOException("휴대폰의 VPN 프록시에 연결할 수 없습니다.", e)
        } catch (e: IOException) {
            throw IOException("PC 응답을 받기 전에 터널 연결이 끊겼습니다.", e)
        }
        response.use {
            if (it.code == 401 || it.code == 403) throw IOException("PC 인증 실패 · 페어링 정보를 확인하세요.")
            if (it.code in 502..504) throw IOException("터널에서 PC 연결 실패 (HTTP ${it.code})")
            if (!it.isSuccessful || !runCatching {
                    json.decodeFromString<PingResponse>(it.body?.string().orEmpty()).ok
                }.getOrDefault(false)) throw IOException("PC 응답 확인 실패 (HTTP ${it.code})")
        }
    }

    // No PC credentials on public requests. HTTP CONNECT delegates DNS to the tunnel.
    internal suspend fun verifyWeb(): Boolean = withContext(Dispatchers.IO) {
        listOf("connectivitycheck.gstatic.com", "cp.cloudflare.com").any { host ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val request = Request.Builder().url("https://$host/generate_204").build()
            try {
                probeClient.newCall(request).apply {
                    timeout().timeout(6, TimeUnit.SECONDS)
                }.execute().use { it.code == 204 }
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun baseRequest(path: String): Request.Builder =
        Request.Builder()
            .url("$BASE_URL$path")
            .header("X-Auth-Token", tokenProvider())

    private suspend inline fun <reified T> getJson(path: String): T = withContext(Dispatchers.IO) {
        val req = baseRequest(path).get().build()
        httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code}: $bodyStr")
            }
            json.decodeFromString<T>(bodyStr)
        }
    }

    private suspend fun postJson(path: String, payload: JSONObject = JSONObject()): String =
        withContext(Dispatchers.IO) {
            val body = payload.toString().toRequestBody(JSON_MEDIA)
            val req = baseRequest(path).post(body).build()
            httpClient.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}: $bodyStr")
                }
                bodyStr
            }
        }

    suspend fun ping(): PingResponse = getJson("/api/ping")

    suspend fun getMetrics(): SystemMetrics = getJson("/api/metrics")

    suspend fun getDrives(): List<DriveEntry> = getJson("/api/files/drives")

    suspend fun listFiles(path: String?): DirectoryListing {
        val query = if (path.isNullOrBlank()) "" else "?path=${enc(path)}"
        return getJson("/api/files/list$query")
    }

    suspend fun downloadFile(remotePath: String, destFile: File): File = withContext(Dispatchers.IO) {
        val req = baseRequest("/api/files/download?path=${enc(remotePath)}").get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("다운로드 실패 (${resp.code})")
            }
            val body = resp.body ?: throw IOException("빈 파일 응답")
            destFile.parentFile?.mkdirs()
            body.byteStream().use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
        destFile
    }

    suspend fun uploadFile(remoteDir: String, fileName: String, bytes: ByteArray) =
        withContext(Dispatchers.IO) {
            val mp = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    fileName,
                    bytes.toRequestBody("application/octet-stream".toMediaType())
                )
                .build()
            val req = baseRequest("/api/files/upload?dir=${enc(remoteDir)}").post(mp).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("업로드 실패 (${resp.code}): ${resp.body?.string().orEmpty()}")
                }
            }
        }

    suspend fun createFolder(parentDir: String, folderName: String) {
        postJson(
            "/api/files/mkdir",
            JSONObject().put("parentDir", parentDir).put("folderName", folderName)
        )
    }

    suspend fun deleteEntry(path: String) = withContext(Dispatchers.IO) {
        val req = baseRequest("/api/files/delete?path=${enc(path)}").delete().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("삭제 실패 (${resp.code}): ${resp.body?.string().orEmpty()}")
            }
        }
    }

    suspend fun powerAction(action: String) {
        postJson("/api/power/$action")
    }

    suspend fun sendWol(macAddress: String) {
        postJson("/api/power/wol", JSONObject().put("macAddress", macAddress))
    }

    suspend fun runCommand(command: String): CommandResult = withContext(Dispatchers.IO) {
        val respStr = postJson(
            "/api/command",
            JSONObject().put("command", command).put("timeoutSeconds", 30)
        )
        json.decodeFromString(respStr)
    }

    suspend fun getDisplays(): List<DisplayInfo> = getJson("/api/desktop/displays")

    fun openDesktopWebSocket(
        port: Int,
        display: Int = 0,
        width: Int = 1280,
        quality: Int = 55,
        fps: Int = 12,
        listener: WebSocketListener
    ): WebSocket {
        val token = enc(tokenProvider())
        val url = "ws://127.0.0.1:$port/ws/desktop?display=$display&width=$width&quality=$quality&fps=$fps&token=$token"
        val req = Request.Builder().url(url).build()
        return wsClient.newWebSocket(req, listener)
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    companion object {
        private const val BASE_URL = "http://10.254.0.1:18443"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
