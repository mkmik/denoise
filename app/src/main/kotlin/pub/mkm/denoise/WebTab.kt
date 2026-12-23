package pub.mkm.denoise

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.time.Duration
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Whether [host] means the machine that asks. */
fun isLocal(host: String?) = host != null && (host == "localhost" || host.endsWith(".localhost") || host == "[::1]" || host == "::1" || host.startsWith("127."))

/**
 * Gets what a web tab needs from the machine it belongs to: pages from its localhost, and files
 * below the directory of the tab's own.
 *
 * ponytail: only GET, because Android doesn't show an app the body of a page's requests, and no
 * WebSockets. A page that needs those works only in dense. Opening a port on the phone would
 * give them, but other apps on the phone could use it too.
 */
private class Tunnel(private val mac: Mac, private val via: String?, page: Uri) : AutoCloseable {
    private val directory = if (page.scheme == "file") page.path.orEmpty().substringBeforeLast('/') + "/" else null

    /** Where the page is, as far as the phone knows: Android won't let us answer for file:// addresses. */
    val start: String = if (directory == null) page.toString() else Uri.Builder().scheme("http").authority(FILES).path(page.path).encodedFragment(page.encodedFragment).build().toString()

    /** Whether the page on screen is the Mac's own. One from the internet has no business there. */
    @Volatile private var home = true

    /** Each connection is an SSH session, and those are few. */
    private val room = Semaphore(3)
    private val http = OkHttpClient.Builder()
        .socketFactory(SshSockets { port -> mac.tcp("localhost", port, via) })
        .proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (isLocal(hostname)) listOf(InetAddress.getLoopbackAddress()) else throw IOException("$hostname is not on the Mac")
        })
        .connectionPool(ConnectionPool(2, 30, TimeUnit.SECONDS))
        .callTimeout(Duration.ofSeconds(30))
        .build()

    /** The answer to [request], or null if the phone can get it by itself. */
    fun answer(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val local = (url.scheme == "http" || url.scheme == "https") && isLocal(url.host)
        if (request.isForMainFrame) home = local
        if (!local) return null
        if (!home) return text(403, "Only a page on the Mac may ask for this")
        return try {
            room.acquire()
            try {
                if (directory == null) page(request) else file(url)
            } finally {
                room.release()
            }
        } catch (e: Exception) {
            text(502, "Can't get it from the Mac: ${e.message}")
        }
    }

    private fun file(url: Uri): WebResourceResponse {
        val path = java.io.File(url.path.orEmpty()).toPath().normalize().toString()
        if (url.authority != FILES || !path.startsWith(directory!!)) return text(403, "Not below the page's directory")
        val bytes = runBlocking { mac.read("cat < ${Mac.quote(path)}", via) } ?: return text(404, "Can't read $path")
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(path.substringAfterLast('.').lowercase()) ?: "text/plain"
        return WebResourceResponse(type, "utf-8", bytes.inputStream())
    }

    private fun page(request: WebResourceRequest): WebResourceResponse {
        if (request.method != "GET" && request.method != "HEAD") return text(501, "denoise can only read pages on the Mac, not send to them")
        val url = request.url.toString()
        val cookies = CookieManager.getInstance()
        val ask = Request.Builder().url(url).method(request.method, null)
        for ((k, v) in request.requestHeaders) ask.header(k, v)
        cookies.getCookie(url)?.let { ask.header("Cookie", it) }
        // The page itself has to know its new address, or its links go wrong.
        val client = if (request.isForMainFrame) http.newBuilder().followRedirects(false).build() else http
        client.newCall(ask.build()).execute().use { r ->
            r.headers("Set-Cookie").forEach { cookies.setCookie(url, it) }
            r.header("Location")?.takeIf { r.isRedirect }?.let { to ->
                val next = r.request.url.resolve(to)?.toString()?.replace("&", "&amp;")?.replace("\"", "&quot;")
                return WebResourceResponse("text/html", "utf-8", "<meta http-equiv=refresh content=\"0;url=$next\">".byteInputStream())
            }
            val type = r.body.contentType()
            // OkHttp unpacked and joined the body already.
            val headers = r.headers.toMap().filterKeys { it.lowercase() !in setOf("content-encoding", "content-length", "transfer-encoding", "set-cookie") }
            val reason = r.message.ifEmpty { "Status ${r.code}" }
            return WebResourceResponse(type?.let { "${it.type}/${it.subtype}" }, type?.charset()?.name(), r.code.takeIf { it !in 300..399 } ?: 502, reason, headers, r.body.bytes().inputStream())
        }
    }

    private fun text(code: Int, message: String) = WebResourceResponse("text/plain", "utf-8", code, "denoise", emptyMap(), message.byteInputStream())

    override fun close() {
        http.dispatcher.executorService.shutdown()
        // Closes sockets, which Android forbids on the main thread.
        Thread { http.connectionPool.evictAll() }.start()
    }

    private companion object {
        const val FILES = "files.localhost"
    }
}

/** A tab with a web page. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebTab(on: Model.Link.On?, world: World, tab: Tab) {
    val web = tab.web ?: return
    val page = Uri.parse(web.url)
    val local = web.html.isEmpty() && (page.scheme == "file" || isLocal(page.host))
    if (local && on == null) return Box(Modifier.fillMaxSize()) { Text("This page is on the Mac. Waiting for the connection…", Modifier.align(Alignment.Center).padding(16.dp)) }
    if (web.html.isEmpty() && !local && page.scheme != "http" && page.scheme != "https") {
        return Box(Modifier.fillMaxSize()) { Text("denoise can't open ${web.url}", Modifier.align(Alignment.Center).padding(16.dp)) }
    }
    val tunnel = remember(on?.mac.takeIf { local }, web) { if (local) Tunnel(on!!.mac, world.ssh(tab.ns), page) else null }
    DisposableEffect(tunnel) { onDispose { tunnel?.close() } }
    var view by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    BackHandler(canGoBack) { view?.goBack() }
    // A page that changes, or a new connection, starts again.
    key(web, tunnel) {
        AndroidView(
            { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = tunnel?.answer(request)

                        // Only web pages: other links would start other apps.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "http" && request.url.scheme != "https"
                        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                            canGoBack = view.canGoBack()
                        }
                    }
                    if (web.html.isNotEmpty()) loadDataWithBaseURL(null, web.html, "text/html", "utf-8", null)
                    else loadUrl(tunnel?.start ?: web.url)
                    view = this
                }
            },
            Modifier.fillMaxSize(),
            onRelease = {
                view = null
                it.destroy()
            },
        )
    }
}
