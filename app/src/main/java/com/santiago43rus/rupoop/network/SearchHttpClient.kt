package com.santiago43rus.rupoop.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class HttpTextResponse(
    val isSuccessful: Boolean,
    val code: Int,
    val finalHost: String,
    val finalUrl: String,
    val body: String
)

/**
 * Shared tuned OkHttp infrastructure so all search engines, API clients, and video parsers
 * share a single ConnectionPool and Dispatcher (HTTP/2 multiplexing, TLS session reuse,
 * zero duplicate thread pools) and support instant coroutine cancellation via Call.cancel().
 */
object SearchHttpClient {

    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private val sharedConnectionPool = ConnectionPool(16, 5, TimeUnit.MINUTES)

    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 16
    }

    /** Base client shared across search engines and API clients. */
    val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedConnectionPool)
        .dispatcher(sharedDispatcher)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /** Slightly tighter timeouts for multi-mirror Lordfilm requests to fail fast on dead mirrors. */
    val mirrorClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    /** Thread-safe cookie-aware client shared by VK search and VK video parser. */
    val vkClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .cookieJar(object : CookieJar {
            private val cookieStore = ConcurrentHashMap<String, List<Cookie>>()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (cookies.isNotEmpty()) {
                    cookieStore[url.host] = cookies
                }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                return cookieStore[url.host] ?: emptyList()
            }
        })
        .build()

    /** Thread-safe cookie-aware client shared by OK.ru search and channel paging. */
    val okClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .cookieJar(object : CookieJar {
            private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (cookies.isEmpty()) return
                val list = cookieStore[url.host] ?: run {
                    val created = mutableListOf<Cookie>()
                    cookieStore.putIfAbsent(url.host, created) ?: created
                }
                synchronized(list) {
                    cookies.forEach { incoming ->
                        list.removeAll { it.name == incoming.name && it.path == incoming.path }
                        list.add(incoming)
                    }
                }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val list = cookieStore[url.host] ?: return emptyList()
                return synchronized(list) { list.toList() }
            }
        })
        .build()

    /** Parser client with slightly more headroom for slow streaming embeds. */
    val parserClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
}

data class HttpTextResponseWithHeaders(
    val isSuccessful: Boolean,
    val code: Int,
    val finalHost: String,
    val finalUrl: String,
    val body: String,
    val headers: Map<String, String>
)

suspend fun OkHttpClient.fetchTextWithHeadersCancellable(request: Request): HttpTextResponseWithHeaders =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    response.close()
                    return
                }
                try {
                    response.use { resp ->
                        val url = resp.request.url
                        val finalHost = "${url.scheme}://${url.host}"
                        val body = if (resp.isSuccessful) resp.body.string() else ""
                        val headerMap = HashMap<String, String>(resp.headers.size)
                        for (i in 0 until resp.headers.size) {
                            headerMap[resp.headers.name(i).lowercase()] = resp.headers.value(i)
                        }
                        if (cont.isActive) {
                            cont.resume(
                                HttpTextResponseWithHeaders(
                                    isSuccessful = resp.isSuccessful,
                                    code = resp.code,
                                    finalHost = finalHost,
                                    finalUrl = url.toString(),
                                    body = body,
                                    headers = headerMap
                                )
                            )
                        }
                    }
                } catch (e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }
            }
        })
    }

/**
 * Executes an OkHttp [Request] asynchronously with instant cancellation propagation:
 * when the calling coroutine is cancelled (e.g. user switches search source), [Call.cancel]
 * aborts the underlying socket immediately. Always closes the response body cleanly.
 */
suspend fun OkHttpClient.fetchTextCancellable(request: Request): HttpTextResponse =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    response.close()
                    return
                }
                try {
                    response.use { resp ->
                        val url = resp.request.url
                        val finalHost = "${url.scheme}://${url.host}"
                        val body = if (resp.isSuccessful) resp.body.string() else ""
                        if (cont.isActive) {
                            cont.resume(
                                HttpTextResponse(
                                    isSuccessful = resp.isSuccessful,
                                    code = resp.code,
                                    finalHost = finalHost,
                                    finalUrl = url.toString(),
                                    body = body
                                )
                            )
                        }
                    }
                } catch (e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }
            }
        })
    }

/**
 * Cancellable HEAD request returning the final resolved URL after redirects.
 */
suspend fun OkHttpClient.resolveRedirectUrlCancellable(request: Request): String =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val finalUrl = response.use { it.request.url.toString() }
                if (cont.isActive) {
                    cont.resume(finalUrl)
                }
            }
        })
    }
