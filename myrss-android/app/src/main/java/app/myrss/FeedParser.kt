package app.myrss

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import java.io.StringWriter

fun sha256(text: String) = sha256(text.toByteArray(Charsets.UTF_8))
fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
data class FeedEntry(val guid: String, val title: String, val link: String, val author: String,
                     val published: String, val html: String, val images: List<String>)
data class ParsedFeed(val title: String, val entries: List<FeedEntry>)

object FeedParser {
    private fun xml(bytes: ByteArray): org.w3c.dom.Document {
        // Android's DOM factory does not implement Xerces' security feature flags.
        // Reject DTDs before parsing, including UTF-16/32 encodings with zero bytes.
        val scan = bytes.filter { it != 0.toByte() }.toByteArray().toString(Charsets.ISO_8859_1)
        require(scan.take(200).contains('<') && !scan.contains("<!DOCTYPE", true) && !scan.contains("<!ENTITY", true)) { "不支持含 DTD 或实体声明的 XML" }
        val builder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw org.xml.sax.SAXException("External entities disabled") }
        return builder.parse(ByteArrayInputStream(bytes))
    }
    private fun Element.children(name: String? = null): List<Element> = (0 until childNodes.length)
        .mapNotNull { childNodes.item(it) as? Element }.filter { name == null || (it.localName ?: it.tagName) == name }
    private fun Element.child(name: String) = children(name).firstOrNull()
    private fun Element.value(name: String) = child(name)?.textContent?.trim().orEmpty()

    private fun resolve(node: Element, value: String, fallback: String): String {
        if (value.isBlank()) return ""
        return runCatching {
            val lineage = generateSequence(node as org.w3c.dom.Node?) { it.parentNode }.toList().asReversed()
            var base = URI(fallback)
            for (element in lineage.filterIsInstance<Element>()) {
                val own = element.getAttributeNS(XMLConstants.XML_NS_URI, "base")
                if (own.isNotBlank()) base = base.resolve(own)
            }
            base.resolve(value.trim()).toString().takeIf { URI(it).scheme in listOf("http", "https") }.orEmpty()
        }.getOrDefault("")
    }

    fun date(raw: String): String {
        if (raw.isBlank()) return ""
        runCatching { return Instant.parse(raw).toString() }
        runCatching { return OffsetDateTime.parse(raw).toInstant().toString() }
        val formats = listOf(DateTimeFormatter.RFC_1123_DATE_TIME,
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.US),
            DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", Locale.US))
        for (format in formats) runCatching { return ZonedDateTime.parse(raw, format).toInstant().toString() }
        return ""
    }

    private fun innerXml(element: Element): String {
        val transformer = TransformerFactory.newInstance().newTransformer().apply { setOutputProperty("omit-xml-declaration", "yes") }
        return StringWriter().also { writer ->
            for (i in 0 until element.childNodes.length) transformer.transform(DOMSource(element.childNodes.item(i)), StreamResult(writer))
        }.toString()
    }

    fun parse(bytes: ByteArray, url: String): ParsedFeed {
        require(bytes.size <= 4 * 1024 * 1024) { "订阅文件超过 4 MB" }
        val root = xml(bytes).documentElement
        val atom = root.localName == "feed"
        val channel = if (atom) root else root.child("channel") ?: root
        val nodes = if (atom) root.children("entry") else if (root.localName == "RDF") root.children("item") else channel.children("item")
        require(atom || channel !== root || root.localName == "RDF") { "地址没有返回有效的 RSS / Atom" }
        val entries = nodes.take(300).map { node ->
            val link = if (atom) node.children("link").firstOrNull { it.getAttribute("rel") in listOf("", "alternate") }
                ?.let { resolve(it, it.getAttribute("href"), url) }.orEmpty() else resolve(node, node.value("link"), url)
            val title = node.value("title").take(1000).ifBlank { "未命名文章" }
            val stamp = node.value(if (atom) "published" else "pubDate").ifBlank { node.value(if (atom) "updated" else "date") }
            val content = node.child(if (atom) "content" else "encoded") ?: node.child(if (atom) "summary" else "description")
            val body = when {
                content == null -> ""
                content.getAttribute("type") == "xhtml" -> innerXml(content)
                atom && content.getAttribute("type") in listOf("", "text") -> escape(content.textContent).replace("\n", "<br>")
                else -> content.textContent
            }.take(200000)
            val images = imageSources(body).map { resolve(content ?: node, it, url) }.filter(String::isNotBlank).toMutableList()
            node.children().filter { it.localName in listOf("thumbnail", "content", "enclosure") }.forEach { im ->
                if (im.localName == "thumbnail" || im.getAttribute("type").startsWith("image/") || im.getAttribute("medium") == "image") {
                    resolve(im, im.getAttribute("url"), url).takeIf(String::isNotBlank)?.let(images::add)
                }
            }
            val guid = node.value(if (atom) "id" else "guid").ifBlank { link }.ifBlank { sha256(title + "\n" + stamp) }
            val author = if (atom) (node.child("author") ?: root.child("author"))?.value("name").orEmpty()
                else node.value("creator").ifBlank { node.value("author") }
            val normalizedBody = imagePattern.replace(body) { match ->
                val raw = match.groupValues.drop(1).firstOrNull(String::isNotBlank).orEmpty().replace("&amp;", "&")
                "<img src=\"${escape(resolve(content ?: node, raw, url))}\">"
            }
            FeedEntry(guid, title, link, author.take(500), date(stamp), normalizedBody, images.distinct().take(100))
        }.distinctBy { it.guid }
        return ParsedFeed(channel.value("title").ifBlank { URI(url).host.orEmpty() }, entries)
    }

    fun opml(bytes: ByteArray): List<Triple<String, String, String>> {
        require(bytes.size <= 1024 * 1024) { "OPML 超过 1 MB" }
        val root = xml(bytes).documentElement
        require(root.localName == "opml") { "文件不是 OPML" }
        val result = mutableListOf<Triple<String, String, String>>()
        fun visit(node: Element, group: String) {
            for (outline in node.children("outline")) {
                val title = outline.getAttribute("title").ifBlank { outline.getAttribute("text") }
                val url = outline.getAttribute("xmlUrl")
                if (url.isNotBlank()) result.add(Triple(url, title, group)) else visit(outline, title)
                require(result.size <= 1000) { "OPML 订阅超过 1000 条" }
            }
        }
        root.child("body")?.let { visit(it, "") }
        return result.distinctBy { it.first }
    }
}

fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
val imagePattern = Regex("""<img\b[^>]*?\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>""", RegexOption.IGNORE_CASE)
fun imageSources(html: String) = imagePattern.findAll(html).map { m -> m.groupValues.drop(1).firstOrNull(String::isNotBlank).orEmpty().replace("&amp;", "&") }.toList()
