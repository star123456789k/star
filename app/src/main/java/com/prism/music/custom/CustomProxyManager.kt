package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * 한국 사용자 및 무료 티어 환경을 위한 내장 검색·탐색 전용 프록시 관리자.
 *
 * - 사용자가 직접 입력한 HTTP / SOCKS5 프록시 서버(예: Proton VPN 로컬 프록시, 개인/공용 프록시 등)를
 *   YouTube Music의 검색(search)·탐색(browse)·추천(next) 요청에만 선택적으로 적용합니다.
 * - 오디오/영상 스트리밍(`StreamResolver`, `streamHttp`, `googlevideo`)과 다운로드·가사·AI 요청은
 *   직접 연결을 유지해 재생 지연이나 버퍼링에 영향을 주지 않습니다.
 */
object CustomProxyManager {

    const val PREFS_NAME = "star_proxy_prefs"

    private const val KEY_ENABLED = "proxy_enabled"
    private const val KEY_PROTOCOL = "proxy_protocol"
    private const val KEY_HOST = "proxy_host"
    private const val KEY_PORT = "proxy_port"
    private const val KEY_USERNAME = "proxy_username"
    private const val KEY_PASSWORD = "proxy_password"

    private const val TEST_URL = "https://music.youtube.com/generate_204"
    private const val TEST_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    enum class ProxyProtocol(val label: String, val defaultPort: Int) {
        HTTP("HTTP", 8080),
        SOCKS5("SOCKS5", 1080);

        companion object {
            fun fromName(raw: String?): ProxyProtocol =
                entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: HTTP
        }
    }

    data class ProxyConfig(
        val enabled: Boolean = false,
        val protocol: ProxyProtocol = ProxyProtocol.HTTP,
        val host: String = "",
        val port: Int = ProxyProtocol.HTTP.defaultPort,
        val username: String = "",
        val password: String = "",
    ) {
        val trimmedHost: String get() = host.trim()
        val trimmedUser: String get() = username.trim()

        /** 호스트와 포트 형식이 유효한지 검사합니다. */
        fun isAddressValid(): Boolean =
            trimmedHost.isNotBlank() &&
                port in 1..65535 &&
                trimmedHost.none { it.isWhitespace() || it == '/' || it == '@' }

        /** 프록시가 켜져 있고 주소도 유효해 실제 라우팅에 적용될 상태인지 여부입니다. */
        fun isActive(): Boolean = enabled && isAddressValid()

        /** 현재 설정을 Java [Proxy] 객체로 변환합니다. 비활성이거나 유효하지 않으면 [Proxy.NO_PROXY]를 반환합니다. */
        fun toJavaProxy(forceEnable: Boolean = false): Proxy {
            if ((!enabled && !forceEnable) || !isAddressValid()) return Proxy.NO_PROXY
            val javaType = when (protocol) {
                ProxyProtocol.HTTP -> Proxy.Type.HTTP
                ProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
            }
            return Proxy(javaType, InetSocketAddress.createUnresolved(trimmedHost, port))
        }

        fun summaryText(): String = when {
            !enabled && !isAddressValid() -> "사용 안 함"
            !enabled -> "꺼짐 · ${protocol.label} $trimmedHost:$port"
            !isAddressValid() -> "켜짐 · 서버 주소 입력 필요"
            else -> "${protocol.label} · $trimmedHost:$port (검색·탐색 전용)"
        }
    }

    sealed interface ProxyTestResult {
        data class Success(val latencyMs: Long, val statusCode: Int, val message: String) : ProxyTestResult
        data class Failure(val reason: String) : ProxyTestResult
    }

    @Volatile
    private var _flow: MutableStateFlow<ProxyConfig>? = null

    private val changeListeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var socksAuthInstalled = false

    fun addOnChangeListener(listener: () -> Unit) {
        changeListeners.addIfAbsent(listener)
    }

    private fun getOrCreateFlow(context: Context): MutableStateFlow<ProxyConfig> {
        return _flow ?: synchronized(this) {
            _flow ?: MutableStateFlow(loadFromPrefs(context.applicationContext)).also {
                _flow = it
                syncSocksAuthenticator(it.value)
            }
        }
    }

    private fun loadFromPrefs(context: Context): ProxyConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val protocol = ProxyProtocol.fromName(prefs.getString(KEY_PROTOCOL, ProxyProtocol.HTTP.name))
        return ProxyConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            protocol = protocol,
            host = prefs.getString(KEY_HOST, "").orEmpty(),
            port = prefs.getInt(KEY_PORT, protocol.defaultPort).coerceIn(1, 65535),
            username = prefs.getString(KEY_USERNAME, "").orEmpty(),
            password = prefs.getString(KEY_PASSWORD, "").orEmpty(),
        )
    }

    fun currentConfig(context: Context): ProxyConfig = getOrCreateFlow(context).value

    fun flow(context: Context): StateFlow<ProxyConfig> = getOrCreateFlow(context).asStateFlow()

    @Composable
    fun rememberProxyConfig(): ProxyConfig {
        val context = LocalContext.current
        val state by flow(context).collectAsState()
        return state
    }

    fun updateConfig(context: Context, config: ProxyConfig) {
        val sanitized = config.copy(
            host = config.host.trim(),
            port = config.port.coerceIn(1, 65535),
            username = config.username.trim(),
        )
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, sanitized.enabled)
            .putString(KEY_PROTOCOL, sanitized.protocol.name)
            .putString(KEY_HOST, sanitized.host)
            .putInt(KEY_PORT, sanitized.port)
            .putString(KEY_USERNAME, sanitized.username)
            .putString(KEY_PASSWORD, sanitized.password)
            .apply()
        getOrCreateFlow(appCtx).value = sanitized
        syncSocksAuthenticator(sanitized)
        changeListeners.forEach { runCatching { it() } }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        updateConfig(context, currentConfig(context).copy(enabled = enabled))
    }

    fun reload(context: Context) {
        val appCtx = context.applicationContext
        val fresh = loadFromPrefs(appCtx)
        getOrCreateFlow(appCtx).value = fresh
        syncSocksAuthenticator(fresh)
        changeListeners.forEach { runCatching { it() } }
    }

    /**
     * 검색·탐색(InnerTube browse/search/suggestions/next) 요청 전용 OkHttpClient를 생성합니다.
     * 동적 [ProxySelector]를 사용해 앱 재시작 없이 프록시 ON/OFF 및 주소 변경을 즉시 반영합니다.
     */
    fun buildBrowseHttpClient(base: OkHttpClient, context: Context): OkHttpClient {
        val appCtx = context.applicationContext
        val selector = object : ProxySelector() {
            override fun select(uri: URI?): MutableList<Proxy> {
                val cfg = currentConfig(appCtx)
                return mutableListOf(cfg.toJavaProxy())
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                // 연결 실패는 호출부(InnerTube / UI)에서 자연스럽게 에러 처리합니다.
            }
        }
        val httpProxyAuth = Authenticator { _, response ->
            val cfg = currentConfig(appCtx)
            if (!cfg.isActive() || cfg.protocol != ProxyProtocol.HTTP || cfg.trimmedUser.isBlank()) {
                return@Authenticator null
            }
            if (response.request.header("Proxy-Authorization") != null) {
                return@Authenticator null
            }
            val credential = Credentials.basic(cfg.trimmedUser, cfg.password)
            response.request.newBuilder()
                .header("Proxy-Authorization", credential)
                .build()
        }
        val client = base.newBuilder()
            .proxySelector(selector)
            .proxyAuthenticator(httpProxyAuth)
            .build()
        addOnChangeListener {
            runCatching { client.connectionPool.evictAll() }
        }
        return client
    }

    /**
     * 입력된 후보 프록시 설정으로 실제 YouTube Music 엔드포인트(`generate_204`) 연결 테스트를 수행합니다.
     * 프록시를 켜지 않은 상태에서도 저장 전/후에 바로 테스트할 수 있습니다.
     */
    suspend fun testConnection(config: ProxyConfig): ProxyTestResult = withContext(Dispatchers.IO) {
        if (!config.isAddressValid()) {
            return@withContext ProxyTestResult.Failure("호스트 주소와 포트(1~65535)를 올바르게 입력해 주세요.")
        }
        val proxy = config.toJavaProxy(forceEnable = true)
        val prevSocksAuth = tempSocksTestConfig
        if (config.protocol == ProxyProtocol.SOCKS5 && config.trimmedUser.isNotBlank()) {
            tempSocksTestConfig = config
            ensureSocksAuthenticatorInstalled()
        }
        try {
            val builder = OkHttpClient.Builder()
                .proxy(proxy)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .followRedirects(false)
            if (config.protocol == ProxyProtocol.HTTP && config.trimmedUser.isNotBlank()) {
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) null
                    else response.request.newBuilder()
                        .header("Proxy-Authorization", Credentials.basic(config.trimmedUser, config.password))
                        .build()
                }
            }
            val client = builder.build()
            val req = Request.Builder()
                .url(TEST_URL)
                .get()
                .header("User-Agent", TEST_USER_AGENT)
                .build()
            val startNs = System.nanoTime()
            client.newCall(req).execute().use { resp ->
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                when {
                    resp.code in 200..399 -> ProxyTestResult.Success(
                        latencyMs = elapsedMs,
                        statusCode = resp.code,
                        message = "연결 성공 · ${elapsedMs}ms (HTTP ${resp.code})",
                    )
                    resp.code == 407 -> ProxyTestResult.Failure(
                        "프록시 인증 실패 (HTTP 407) — 사용자 이름과 비밀번호를 확인해 주세요.",
                    )
                    else -> ProxyTestResult.Failure(
                        "프록시 응답 오류 (HTTP ${resp.code}) — 서버 설정을 확인해 주세요.",
                    )
                }
            }
        } catch (e: SocketTimeoutException) {
            ProxyTestResult.Failure("연결 시간 초과 — 주소·포트 또는 HTTP/SOCKS5 프로토콜을 확인해 주세요.")
        } catch (e: UnknownHostException) {
            ProxyTestResult.Failure("프록시 서버 주소를 찾을 수 없어요 — 호스트 이름을 확인해 주세요.")
        } catch (e: ConnectException) {
            ProxyTestResult.Failure("프록시 서버에 연결할 수 없어요 — VPN/프록시 실행 상태와 포트를 확인해 주세요.")
        } catch (e: IOException) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            ProxyTestResult.Failure("연결 실패: $detail")
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            ProxyTestResult.Failure("테스트 오류: $detail")
        } finally {
            tempSocksTestConfig = prevSocksAuth
        }
    }

    @Volatile
    private var tempSocksTestConfig: ProxyConfig? = null

    private fun syncSocksAuthenticator(config: ProxyConfig) {
        if (config.isActive() && config.protocol == ProxyProtocol.SOCKS5 && config.trimmedUser.isNotBlank()) {
            ensureSocksAuthenticatorInstalled()
        }
    }

    private fun ensureSocksAuthenticatorInstalled() {
        if (socksAuthInstalled) return
        synchronized(this) {
            if (socksAuthInstalled) return
            java.net.Authenticator.setDefault(object : java.net.Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? {
                    val proto = requestingProtocol.orEmpty()
                    if (!proto.startsWith("SOCKS", ignoreCase = true)) return null
                    val cfg = tempSocksTestConfig ?: _flow?.value?.takeIf { it.isActive() } ?: return null
                    if (cfg.protocol != ProxyProtocol.SOCKS5 || cfg.trimmedUser.isBlank()) return null
                    return PasswordAuthentication(cfg.trimmedUser, cfg.password.toCharArray())
                }
            })
            socksAuthInstalled = true
        }
    }

    /**
     * InnerTube 엔드포인트 중 검색·탐색 계열인지 판별합니다.
     * 오디오/영상 스트림(`player`) 및 계정 변경 요청은 프록시 대상에서 제외됩니다.
     */
    fun isBrowseOrSearchEndpoint(endpoint: String): Boolean {
        val clean = endpoint.trim().lowercase()
        return clean == "browse" ||
            clean == "search" ||
            clean == "next" ||
            clean == "music/get_search_suggestions"
    }
}
