package app.myrss

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

data class OriginalAppAttempt(val packageName: String, val uri: String)
data class OriginalAppLink(val label: String, val attempts: List<OriginalAppAttempt>)

/** Only derive public read routes from the original URL, never trust a feed's platform label or intent URI. */
fun originalAppLink(url: String): OriginalAppLink? {
    val parsed = runCatching { URI(url) }.getOrNull() ?: return null
    if (parsed.scheme?.lowercase(Locale.ROOT) !in listOf("http", "https") || parsed.rawUserInfo != null ||
        parsed.port !in listOf(-1, 80, 443)) return null
    val host = parsed.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
    val path = parsed.path.orEmpty()
    fun domain(name: String) = host == name || host.endsWith(".$name")
    fun result(label: String, packages: List<String>, routes: List<String>) = OriginalAppLink(
        label, packages.flatMap { pkg -> routes.distinct().map { OriginalAppAttempt(pkg, it) } })
    fun query(name: String): String? = parsed.rawQuery.orEmpty().split('&').firstNotNullOfOrNull { pair ->
        val parts = pair.split('=', limit = 2)
        if (parts[0] == name) runCatching { URLDecoder.decode(parts.getOrElse(1) { "" }, "UTF-8") }.getOrNull() else null
    }

    if (domain("bilibili.com") || domain("b23.tv")) {
        val packages = listOf("tv.danmaku.bili", "com.bilibili.app.in", "tv.danmaku.bilibilihd", "com.bilibili.app.blue")
        val video = Regex("^/video/(BV[0-9A-Za-z]+|av[0-9]+)/?$").matchEntire(path)?.groupValues?.get(1)
        val opus = Regex("^/opus/([0-9]+)/?$").matchEntire(path)?.groupValues?.get(1)
            ?: if (host == "t.bilibili.com") Regex("^/([0-9]+)/?$").matchEntire(path)?.groupValues?.get(1) else null
        val article = Regex("^/read/cv([0-9]+)/?$").matchEntire(path)?.groupValues?.get(1)
        val native = when {
            video != null -> "bilibili://video/${video.removePrefix("av")}" +
                (parsed.rawQuery?.let { "?$it" } ?: "")
            opus != null -> "bilibili://opus/detail/$opus"
            article != null -> "bilibili://article/$article"
            else -> null
        }
        // App-scoped HTTPS preserves BV ids, video parts, timestamps and short links.
        // This bypasses the default browser without relying on OS link-association settings.
        return result("哔哩哔哩", packages, listOfNotNull(url, native))
    }
    if (domain("tieba.baidu.com")) {
        val tid = Regex("^/p/([0-9]+)/?$").matchEntire(path)?.groupValues?.get(1)
            ?: query("kz")?.takeIf { it.matches(Regex("[0-9]+")) }
        val pid = query("pid")?.takeIf { it.matches(Regex("[0-9]+")) }
        val native = tid?.let { "com.baidu.tieba://unidispatch/pb?tid=$it" + (pid?.let { "&pid=$it" } ?: "") }
        return result("贴吧", listOf("com.baidu.tieba"), listOfNotNull(native, url))
    }
    if (domain("xiaohongshu.com") || domain("xhslink.com")) {
        val id = Regex("^/(?:explore|discovery/item)/([0-9a-fA-F]{24})/?$").matchEntire(path)?.groupValues?.get(1)
        // Preserve the source's access parameters (e.g. xsec_token); don't construct arbitrary actions.
        val native = id?.let { "xhsdiscover://item/$it" + (parsed.rawQuery?.let { "?$it" } ?: "") }
        return result("小红书", listOf("com.xingin.xhs"), listOfNotNull(native, url))
    }
    return null
}

/** Small dispatch seam: stop at the first handler that actually launches. */
fun launchOriginalApp(link: OriginalAppLink, launch: (OriginalAppAttempt) -> Boolean): Boolean =
    link.attempts.any(launch)
