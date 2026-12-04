package app.echo.source.javguru

import app.echo.core.html.rawText
import app.echo.core.text.JsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import java.util.Base64

/** A post found for a DVD ID. */
@Serializable
public data class FoundPost(val url: String, val title: String)

/** One stream button on a post: its label and the gateway address it opens (as its `href`). */
@Serializable
public data class ServerButton(val label: String, val gateway: String) {
    public val gatewayUrl: HttpUrl get() = gateway.toHttpUrl()
}

/** Stream addresses an embed page offers, best first. */
@Serializable
public data class EmbedLinks(val masters: List<String>)

/** jav.guru pages (`extension/javguru/parsers.ts`). */
public object JavguruParsers {
    public const val SITE: String = "https://jav.guru"
    private val SITE_URL = SITE.toHttpUrl()

    /** A post's address on the site: `/{id}/{slug}/`. */
    public val POST_PATH: Regex = Regex("^/[0-9]{1,9}/[a-z0-9%-]{1,400}/$", RegexOption.IGNORE_CASE)

    private fun decode(html: String): String = Jsoup.parseBodyFragment("<p>$html</p>").select("p").rawText()

    internal fun isSite(url: HttpUrl): Boolean = url.scheme == SITE_URL.scheme && url.host == SITE_URL.host && url.port == SITE_URL.port

    /** `new URL(text)`: an absolute address, after trimming what WHATWG trims. */
    private fun absolute(text: String): HttpUrl? = text.trim { it <= ' ' }.toHttpUrlOrNull()

    /**
     * The post for a DVD ID, from the REST search answer: the first post whose title starts with `[DVD-ID]`. Null when
     * none does.
     */
    public fun postFor(json: JsonElement, dvdId: String): FoundPost? {
        if (json !is JsonArray) return null
        val prefix = "[${dvdId.uppercase()}]"
        for (post in json) {
            if (post !is JsonObject) continue
            val link = (post["link"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            val rendered = ((post["title"] as? JsonObject)?.get("rendered") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            val text = JsText.trim(decode(rendered))
            if (!text.uppercase().startsWith(prefix)) continue
            val url = absolute(link) ?: continue
            if (isSite(url) && POST_PATH.matches(url.encodedPath)) return FoundPost(url.toString(), text)
        }
        return null
    }

    private val CONFIG = Regex(
        "var${JsText.SPACE}+([A-Za-z0-9_]+)${JsText.SPACE}*=${JsText.SPACE}*(\\{\"btn_class\".*?\\});${JsText.SPACE}*$",
        RegexOption.MULTILINE,
    )
    private val LAX = Json { isLenient = false }

    /**
     * The stream buttons on a post. Each `a.wp-btn-iframe__shortcode` names, in `data-localize`, an inline
     * `var {name} = {…}` whose `iframe_url` is the gateway address in base64.
     */
    public fun serverButtons(html: String): List<ServerButton> {
        val configs = HashMap<String, String>()
        for (match in CONFIG.findAll(html)) {
            val config = runCatching { LAX.parseToJsonElement(match.groupValues[2]) }.getOrNull() as? JsonObject ?: continue
            val url = (config["iframe_url"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            configs[match.groupValues[1]] = url
        }
        return Jsoup.parse(html).select("a.wp-btn-iframe__shortcode[data-localize]").mapNotNull { el ->
            val encoded = configs[el.attr("data-localize")] ?: return@mapNotNull null
            val decoded = runCatching { String(Base64.getMimeDecoder().decode(encoded), Charsets.UTF_8) }.getOrNull() ?: return@mapNotNull null
            val gateway = absolute(decoded)?.takeIf(::isSite) ?: return@mapNotNull null
            ServerButton(JsText.collapse(el.rawText()).uppercase(), gateway.toString())
        }
    }

    private val LINKS = Regex("var${JsText.SPACE}+links${JsText.SPACE}*=${JsText.SPACE}*(\\{[^;]*?\\})${JsText.SPACE}*;")

    /**
     * The HLS master playlists in an embed page's packed player setup: `var links = {hls4, hls3, hls2}`. `hls4` is on
     * the embed host itself. `hls2` is next, and `hls3` (a `.txt` playlist) last. Null when the page has no packed
     * player, which is what the host answers without the right Referer.
     */
    public fun embedLinks(html: String, embedUrl: String): EmbedLinks? {
        val source = Packer.unpack(html) ?: return null
        val raw = LINKS.find(source)?.groupValues?.get(1) ?: return null
        val links = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
        val base = embedUrl.toHttpUrl()
        val masters = listOf("hls4", "hls2", "hls3").mapNotNull { key ->
            val value = (links[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (value.isNullOrEmpty()) return@mapNotNull null
            base.resolve(value)?.takeIf { it.scheme == "https" }?.toString()
        }
        return if (masters.isEmpty()) null else EmbedLinks(masters)
    }
}
