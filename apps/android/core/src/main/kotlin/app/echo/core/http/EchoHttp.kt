package app.echo.core.http

import app.echo.core.SourceError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The one HTTP stack every source shares (`lib/http-client.ts`): a single [OkHttpClient] (one
 * connection pool, one disk cache), and per-source copies with that source's timeouts and redirect rule.
 *
 * - User-Agent: [APP_USER_AGENT] unless the request sets its own (japaneseasmr keeps its Chrome UA,
 *   as in Node). The honest UA is the rule everywhere else.
 * - gzip: OkHttp asks for it and unzips transparently, like undici.
 * - Redirects: followed, as in Node; jav.guru turns them off ([source] with `followRedirects = false`).
 */
public object EchoHttp {
    public const val APP_USER_AGENT: String = "EchoASMR/1.0"

    /** Adds [APP_USER_AGENT] to requests that don't set a User-Agent. */
    public val userAgentInterceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.header("User-Agent") != null) {
            chain.proceed(request)
        } else {
            chain.proceed(request.newBuilder().header("User-Agent", APP_USER_AGENT).build())
        }
    }

    /** The shared client. [cache] is the app's disk cache (null in tests and on the JVM). */
    public fun shared(cache: Cache? = null): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(userAgentInterceptor)
        .apply { if (cache != null) cache(cache) }
        .build()

    /**
     * A copy of [base] for one source: connect timeout, response timeout (Node's header and body
     * timeouts, which OkHttp calls the read timeout) and redirect rule. Shares [base]'s pool and cache.
     */
    public fun source(
        base: OkHttpClient,
        connectTimeoutMs: Long,
        responseTimeoutMs: Long,
        followRedirects: Boolean = true,
    ): OkHttpClient = base.newBuilder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(responseTimeoutMs, TimeUnit.MILLISECONDS)
        .followRedirects(followRedirects)
        .followSslRedirects(followRedirects)
        .build()
}

/** One answer, read whole: status, headers, body text and the address it finally came from. */
public class HttpResponse(
    public val status: Int,
    public val headers: Headers,
    public val body: String,
    public val url: HttpUrl,
) {
    public fun header(name: String): String? = headers[name]
}

/**
 * Performs one call and reads the body as text (`httpCall`). HTTP error statuses are returned for the
 * caller to judge; network failures (connect, reset, timeout) throw [SourceError.Offline].
 *
 * [allowed] is the source's allow-list: an address it refuses throws [SourceError.BadRequest] before
 * anything is sent.
 */
public suspend fun OkHttpClient.fetch(
    request: Request,
    allowed: (HttpUrl) -> Boolean = { true },
    refusal: String = "This address is not part of the catalogue.",
): HttpResponse {
    if (!allowed(request.url)) throw SourceError.BadRequest(refusal)
    val call = newCall(request)
    val response = try {
        call.await()
    } catch (e: IOException) {
        throw SourceError.Offline(e)
    }
    return withContext(Dispatchers.IO) {
        response.use {
            val body = try {
                it.body.string()
            } catch (e: IOException) {
                throw SourceError.Offline(e)
            }
            HttpResponse(it.code, it.headers, body, it.request.url)
        }
    }
}

/** GET [url] with [headers]; see [fetch]. */
public suspend fun OkHttpClient.get(
    url: HttpUrl,
    headers: Map<String, String> = emptyMap(),
    allowed: (HttpUrl) -> Boolean = { true },
): HttpResponse = fetch(
    Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build(),
    allowed,
)

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, value, _ -> value.close() }
            }

            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }
        },
    )
}
