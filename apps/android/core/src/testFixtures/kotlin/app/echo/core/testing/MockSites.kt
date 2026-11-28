package app.echo.core.testing

import app.echo.core.http.EchoHttp
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/**
 * The Kotlin counterpart of undici's `MockAgent` in the Node tests: every request, whatever its host
 * (`https://www.jasmr.net/…`), goes to [server] instead, with the original host kept in `X-Original-Host`. Sources
 * keep their real addresses in tests.
 */
public fun mockSitesClient(server: MockWebServer, base: OkHttpClient = EchoHttp.shared()): OkHttpClient =
    base.newBuilder().addInterceptor(redirectTo(server)).build()

public fun redirectTo(server: MockWebServer): Interceptor = Interceptor { chain ->
    val original = chain.request()
    val target = server.url("/")
    val url = original.url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
    chain.proceed(original.newBuilder().url(url).header("X-Original-Host", original.url.host).build())
}

/** A 200 JSON answer. */
public fun jsonResponse(body: String, code: Int = 200): MockResponse =
    MockResponse(code = code, headers = headersOf("Content-Type", "application/json"), body = body)

/** A 200 HTML answer. */
public fun htmlResponse(body: String, code: Int = 200): MockResponse =
    MockResponse(code = code, headers = headersOf("Content-Type", "text/html; charset=UTF-8"), body = body)
