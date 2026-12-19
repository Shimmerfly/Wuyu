package dev.ujhhgtg.wekit.features.items.chat

import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.features.api.core.WeApi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import android.net.ConnectivityManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import java.security.KeyStore

data class LocalReceiptDeploymentState(
    val busy: Boolean = false, val downloaded: Boolean = false,
    val running: Boolean = false, val message: String = "尚未下载本地组件", val endpoint: String = "", val diagnostics: String = "",
)

/** Download is opt-in. Deployment only succeeds after the tunnel's health check.
 * No scripts are evaluated and no chat message is sent by the deployment workflow. */
object LocalReceiptDeployment {
    const val SOURCE_COMMIT = "254bcc536655b45cc24c617b7689ec74dfec7a92"
    private const val BINARY_SHA = "e07ab2c8a73a8d18813db5ae9c6ab1e228851f14df5e23e69080acfa8135e27e"
    private const val BINARY_SIZE = 29127704L
    private const val URL = "https://raw.githubusercontent.com/gaigebeckmanChristinaJames/read-receipt-tracker/$SOURCE_COMMIT/app-server/app/src/main/assets/cloudflared"
    private val mutable = MutableStateFlow(LocalReceiptDeploymentState())
    val state = mutable.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error ->
        mutable.value = mutable.value.copy(busy = false, running = false, endpoint = "", message = "本地部署失败：${error.javaClass.simpleName}")
        dev.ujhhgtg.wekit.utils.WeLogger.e("LocalReceiptDeployment", "deployment operation failed", error)
    })
    private var job: Job? = null
    @Volatile private var call: okhttp3.Call? = null
    private var process: Process? = null
    private var server: LocalReceiptServer? = null
    private var previousUrl: String? = null
    private var ownedUrl = ""
    private var enabledByDeployment = false
    private val root get() = File(HostInfo.application.filesDir, "wuyu-local-receipts")
    private val binary get() = File(root, "cloudflared.download")
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(5, TimeUnit.MINUTES).build()

    fun inspect() {
        if (job?.isActive == true || mutable.value.running || mutable.value.diagnostics.isNotEmpty()) return
        job = scope.launch {
            val valid = withContext(Dispatchers.IO) { verified() }
            mutable.value = LocalReceiptDeploymentState(downloaded = valid,
                message = if (valid) "组件已校验，可一键部署" else "尚未下载或组件校验失败")
        }
    }

    fun download() {
        if (job?.isActive == true || mutable.value.running) return
        mutable.value = mutable.value.copy(busy = true, message = "开始下载组件（约28 MB）")
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    root.mkdirs()
                    val temp = File(root, "download.part")
                    val request = http.newCall(Request.Builder().url(URL).build())
                    call = request
                    try {
                        request.execute().use { response ->
                            check(response.isSuccessful) { "下载失败：HTTP ${response.code}" }
                            val body = checkNotNull(response.body)
                            var received = 0L
                            var progress = -1
                            body.byteStream().use { input -> temp.outputStream().use { out ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer); if (n < 0) break
                                    received += n; check(received <= BINARY_SIZE) { "组件长度不符" }
                                    out.write(buffer, 0, n)
                                    val percent = (received * 100 / BINARY_SIZE).toInt()
                                    if (percent != progress) {
                                        progress = percent
                                        mutable.value = mutable.value.copy(message = "下载组件 $percent%")
                                    }
                                }
                            } }
                        }
                        check(verified(temp)) { "组件完整性校验失败" }
                        java.nio.file.Files.move(temp.toPath(), binary.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    } finally { call = null; temp.delete() }
                }
                mutable.value = LocalReceiptDeploymentState(downloaded = true, message = "下载和SHA-256校验完成，可一键部署")
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: Exception) { mutable.value = LocalReceiptDeploymentState(message = error.message ?: "下载失败") }
            finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }

    fun deploy() {
        if (job?.isActive == true || mutable.value.running) return
        mutable.value = mutable.value.copy(busy = true, message = "准备本机服务与隧道", diagnostics = "")
        job = scope.launch {
            try {
                val account = WeApi.selfWxId
                check(account.isNotBlank()) { "请先登录微信" }
                val local = withContext(Dispatchers.IO) {
                    check(verified()) { "请先下载并校验本地组件" }
                    val accountDir = File(root, LocalReceiptServer.digest(account).take(24)).apply { mkdirs() }
                    val tokenFile = File(accountDir, "token")
                    val token = if (tokenFile.exists()) tokenFile.readText() else {
                        ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
                            .also { tokenFile.writeText(it) }
                    }
                    LocalReceiptServer(accountDir, token).also { server = it; it.start() }
                }
                mutable.value = mutable.value.copy(message = "检查本机服务")
                val localError = withContext(Dispatchers.IO) { ReceiptHealthProbe.local(local.localBase) }
                check(localError == null) { "本机服务检查失败：$localError" }
                val executable = withContext(Dispatchers.IO) { prepareExecutable() }
                val certificates = withContext(Dispatchers.IO) { prepareCertificates() }
                var verifiedEndpoint: String? = null
                val failures = mutableListOf<String>()
                for ((index, protocol) in listOf("http2", "quic").withIndex()) {
                    val output = ReceiptTunnelOutput()
                    var stage = "分配公网地址"
                    var healthError = "等待首个响应"
                    mutable.value = mutable.value.copy(message = "连接尝试 ${index + 1}/2（$protocol）：$stage")
                    try {
                        val child = withContext(Dispatchers.IO) {
                            ProcessBuilder("/system/bin/linker64", executable.absolutePath,
                                "tunnel", "--no-autoupdate", "--protocol", protocol, "--edge-ip-version", "auto",
                                "--url", "http://127.0.0.1:${local.port}")
                                .redirectErrorStream(true).directory(root).apply {
                                    environment()["GODEBUG"] = "netdns=go"
                                    environment().remove("TUNNEL_DNS_RESOLVER_ADDR")
                                    environment()["SSL_CERT_FILE"] = certificates.absolutePath
                                }.start().also { process = it }
                        }
                        Thread({
                            runCatching {
                                child.inputStream.reader().use { reader ->
                                    val buffer = CharArray(1024)
                                    while (true) {
                                        val count = reader.read(buffer); if (count < 0) break
                                        output.append(String(buffer, 0, count))
                                    }
                                }
                            }
                            output.finish()
                        }, "wuyu-receipt-tunnel").apply { isDaemon = true }.start()
                        val base = withTimeoutOrNull(90_000) {
                            while (output.address == null) {
                                check(child.isAlive) { "隧道进程退出（${child.exitValue()}）" }
                                delay(400)
                            }
                            checkNotNull(output.address)
                        } ?: error("地址分配超时（90秒）")
                        val endpoint = "$base/${local.token}"
                        stage = "检查公网连通"
                        val healthy = withTimeoutOrNull(60_000) {
                            while (true) {
                                check(child.isAlive) { "隧道进程退出（${child.exitValue()}）" }
                                val failure = ReceiptHealthProbe.remote(endpoint)
                                if (failure == null) break
                                healthError = failure
                                mutable.value = mutable.value.copy(message = "连接尝试 ${index + 1}/2：$stage；$failure")
                                delay(1500)
                            }
                            true
                        } ?: false
                        check(healthy) { "公网检查超时（60秒）：$healthError" }
                        verifiedEndpoint = endpoint
                        mutable.value = mutable.value.copy(diagnostics = (failures + "$protocol 公网检查通过\n${output.diagnostic()}").joinToString("\n\n"))
                        break
                    } catch (cancelled: CancellationException) { throw cancelled }
                      catch (error: Exception) {
                        failures += ReceiptTunnelOutput.redact("$protocol / $stage：${error.message}\n${output.diagnostic()}")
                        mutable.value = mutable.value.copy(diagnostics = failures.joinToString("\n\n"))
                        stopTunnel()
                    }
                }
                val endpoint = checkNotNull(verifiedEndpoint) { "两种连接均未通过，未启用地址；点击复制部署诊断查看原因" }
                check(WeApi.selfWxId == account) { "账号已切换，请重新部署" }
                checkNotNull(server).publicBase = endpoint
                previousUrl = ReadReceipts.configuration().thirdPartyUrl
                ownedUrl = endpoint
                ReadReceipts.saveConfiguration(ReadReceipts.configuration().copy(thirdPartyUrl = endpoint))
                enabledByDeployment = !ReadReceipts.isEnabled
                ReadReceipts.isEnabled = true
                mutable.value = LocalReceiptDeploymentState(downloaded = true, running = true,
                    message = if (ReadReceipts.isActive) "本机服务及公网检查通过；已读追踪已启用"
                        else "本机服务已部署；已读追踪尚未加载，请检查功能解析状态", endpoint = endpoint, diagnostics = mutable.value.diagnostics)
                while (true) {
                    delay(2000)
                    check(process?.isAlive == true) { "隧道进程已退出，请重新部署" }
                    check(WeApi.selfWxId == account) { "账号已切换，本机服务已停止" }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: Exception) {
                mutable.value = mutable.value.copy(busy = false, running = false, endpoint = "", message = error.message ?: "部署失败",
                    diagnostics = mutable.value.diagnostics.ifEmpty { ReceiptTunnelOutput.redact(error.toString()) })
            } finally {
                cleanup()
                mutable.value = mutable.value.copy(busy = false, running = false, endpoint = "")
            }
        }
    }

    fun stop() {
        val previousJob = job
        call?.cancel()
        previousJob?.cancel()
        mutable.value = mutable.value.copy(busy = true, message = "正在停止")
        job = scope.launch {
            previousJob?.join()
            cleanup()
            mutable.value = LocalReceiptDeploymentState(downloaded = withContext(Dispatchers.IO) { verified() },
                message = "已停止；组件与本机记录保留")
        }
    }

    private suspend fun cleanup() {
        withContext(NonCancellable + Dispatchers.IO) {
            stopTunnel()
            val local = server; server = null
            runCatching { local?.close() }.onFailure {
                dev.ujhhgtg.wekit.utils.WeLogger.e("LocalReceiptDeployment", "server cleanup failed", it)
            }
        }
        if (ownedUrl.isNotBlank() && ReadReceipts.configuration().thirdPartyUrl == ownedUrl) {
            ReadReceipts.saveConfiguration(ReadReceipts.configuration().copy(thirdPartyUrl = previousUrl.orEmpty()))
            if (enabledByDeployment) ReadReceipts.isEnabled = false
        }
        ownedUrl = ""; previousUrl = null; enabledByDeployment = false
    }

    private suspend fun stopTunnel() = withContext(NonCancellable + Dispatchers.IO) {
        val child = process; process = null
        if (child != null) runCatching {
            child.destroy()
            if (!child.waitFor(2, TimeUnit.SECONDS)) child.destroyForcibly()
            child.inputStream.close()
        }
    }

    private fun prepareCertificates(): File {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val roots = factory.trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }
        check(roots.isNotEmpty()) { "未读取到系统信任证书" }
        return File(root, "system-roots.pem").apply {
            writeText(roots.joinToString("\n") { certificate ->
                "-----BEGIN CERTIFICATE-----\n" + java.util.Base64.getMimeEncoder(64, byteArrayOf(10))
                    .encodeToString(certificate.encoded) + "\n-----END CERTIFICATE-----\n"
            })
        }
    }

    private fun verified(file: File = binary): Boolean = file.isFile && file.length() == BINARY_SIZE &&
        file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == BINARY_SHA
        }

    private fun prepareExecutable(): File {
        val old = "/data/data/com.rrt.tracker/files/xx/resolv.conf".toByteArray()
        val files = HostInfo.application.filesDir.absolutePath
        val suffix = "/rrtdns"
        val padding = old.size - (files + suffix).toByteArray().size
        check(padding >= 0) { "当前微信数据路径过长，DNS组件尚不支持此安装路径" }
        val replacement = (files + "/".repeat(padding) + suffix).toByteArray()
        val manager = HostInfo.application.getSystemService(ConnectivityManager::class.java)
        val dns = runCatching { manager.getLinkProperties(manager.activeNetwork)?.dnsServers.orEmpty()
            .mapNotNull { it.hostAddress?.substringBefore('%') } }.getOrDefault(emptyList())
        val nameservers = (dns + listOf("223.5.5.5", "1.1.1.1")).distinct().take(3)
        File(HostInfo.application.filesDir, "rrtdns").writeText(nameservers.joinToString("\n", postfix = "\noptions timeout:2 attempts:2\n") { "nameserver $it" })
        val bytes = binary.readBytes()
        var replacements = 0
        for (i in 0..bytes.size - old.size) {
            if (bytes[i] == old[0] && old.indices.all { bytes[i + it] == old[it] }) {
                replacement.copyInto(bytes, i); replacements++
            }
        }
        check(replacements > 0) { "组件DNS路径校验失败" }
        return File(root, "cloudflared.runtime").apply { writeBytes(bytes); setReadable(true, true) }
    }
}
