package app.myrss

import org.json.JSONArray
import org.json.JSONObject

/** Prepare a durable snapshot without changing the source article or subscription. */
fun favoriteArchiveDraft(article: Article): JSONObject = article.data.copy().apply {
    put("title", article.title.ifBlank { "未命名文章" })
    put("original_url", article.link)
    put("platform", optString("platform").ifBlank { "rss" })
    put("body_html", article.html)
    if(!has("collected_at")) put("collected_at", java.time.Instant.now().toString())
    put("images", optJSONArray("images") ?: JSONArray())
    put("author", optJSONObject("author") ?: JSONObject())
}

/** Archived copies remain available even if a feed is removed or no longer publishes the entry. */
fun restoredArticles(ordinary: List<Article>, archives: List<Article>): List<Article> {
    val result=ordinary.associateBy { it.id }.toMutableMap()
    for(archive in archives) if(archive.starred || archive.id !in result) result[archive.id]=archive
    return result.values.sortedByDescending { it.time.ifBlank { it.data.optString("collected_at") } }
}

fun archivedFavoriteBody(raw: String, media: Map<String,String>): String = imagePattern.replace(raw) { match ->
    val source=match.groupValues.drop(1).firstOrNull(String::isNotBlank).orEmpty().replace("&amp;","&")
    val hash=media[source] ?: source.removePrefix("media:").takeIf { source.startsWith("media:")&&it.matches(Regex("[a-f0-9]{64}")) }
    if(hash!=null) "<img src=\"media:$hash\">" else "<p>[图片未能存档]</p>"
}
