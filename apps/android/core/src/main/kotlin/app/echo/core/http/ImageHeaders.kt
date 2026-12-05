package app.echo.core.http

import okhttp3.HttpUrl
import okhttp3.Interceptor
import java.util.concurrent.ConcurrentHashMap

/**
 * Headers an image host needs (a Referer, say). Node sends them from its proxy, per issued URL
 * (`stores/issued-urls.ts`); on the phone the image loader fetches directly, so each source registers its image
 * hosts here and [interceptor] adds the headers to every image request for them.
 *
 * A host matches itself and its subdomains (`cdn.example.com` matches `img.cdn.example.com`). Headers the request
 * already sets are left alone.
 */
public class ImageHeaders {
    private val byHost = ConcurrentHashMap<String, Map<String, String>>()

    public fun register(host: String, headers: Map<String, String>) {
        byHost[host.lowercase()] = headers
    }

    public fun headersFor(url: HttpUrl): Map<String, String> {
        var host = url.host.lowercase()
        while (true) {
            byHost[host]?.let { return it }
            val dot = host.indexOf('.')
            if (dot < 0) return emptyMap()
            host = host.substring(dot + 1)
        }
    }

    public val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        val extra = headersFor(request.url).filterKeys { request.header(it) == null }
        if (extra.isEmpty()) {
            chain.proceed(request)
        } else {
            chain.proceed(request.newBuilder().apply { extra.forEach { (k, v) -> header(k, v) } }.build())
        }
    }
}
