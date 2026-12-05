package app.echo.core.html

import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.Elements
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

// cheerio behaviour on top of Jsoup, for the parsers ported from Node.

/**
 * cheerio's `.text()`: every text node's text, as written (no whitespace collapsing, `<br>` adds nothing), script
 * and style contents included. Jsoup's `text()` collapses whitespace, which would change titles and lines.
 */
public fun Node.rawText(): String {
    val out = StringBuilder()
    NodeTraversor.traverse(
        object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when (node) {
                    is TextNode -> out.append(node.wholeText)
                    is DataNode -> out.append(node.wholeData)
                }
            }
        },
        this,
    )
    return out.toString()
}

/** cheerio's `.text()` on a selection: the elements' texts joined with nothing between them. */
public fun Elements.rawText(): String = joinToString("") { it.rawText() }

/** cheerio's `.attr(name)`: null when the attribute is missing (Jsoup gives ""). */
public fun Element.attrOrNull(name: String): String? = if (hasAttr(name)) attr(name) else null

/** JavaScript's `Number(text)` for attribute values: missing is NaN, blank is 0. */
public fun jsNumber(text: String?): Double = when {
    text == null -> Double.NaN
    text.isBlank() -> 0.0
    else -> text.trim().toDoubleOrNull() ?: Double.NaN
}
