package app.myrss

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FavoriteArchiveTest {
    private fun article(id:String="one",title:String="旧正文",starred:Boolean=true,local:Boolean=true)=Article(id,
        JSONObject().put("title",title).put("platform","rss").put("body_html","<p>正文</p>")
            .put("original_url","https://example.org/item").put("collected_at","2026-11-06T00:00:00Z"),local,false,starred,0f)

    @Test fun snapshotIncludesFullBodyWithoutMutatingTheFeedEntry() {
        val source=article()
        source.data.put("external_images",JSONArray().put("https://example.org/picture.png"))
        val draft=favoriteArchiveDraft(source)
        draft.put("body_html","changed")
        assertEquals("<p>正文</p>",source.data.getString("body_html"))
        assertEquals("https://example.org/picture.png",draft.getJSONArray("external_images").getString(0))
        assertEquals(source.link,draft.getString("original_url"))
    }
    @Test fun newDeviceCanReadArchiveWhenSourceAndSubscriptionAreGone() {
        val saved=article(local=false)
        val restored=restoredArticles(emptyList(),listOf(saved))
        assertEquals(listOf(saved),restored)
        assertTrue(restored.single().starred)
    }
    @Test fun starredSnapshotIsStableAndUnstarringDoesNotDiscardArchive() {
        val source=article(title="来源后来修改")
        val saved=article(title="收藏时正文",local=false)
        assertEquals("收藏时正文",restoredArticles(listOf(source),listOf(saved)).single().title)
        assertEquals("来源后来修改",restoredArticles(listOf(source.copy(starred=false)),listOf(saved.copy(starred=false))).single().title)
        assertEquals("收藏时正文",restoredArticles(emptyList(),listOf(saved.copy(starred=false))).single().title)
    }
    @Test fun imageReferencesBecomeDurableServerHashesAndFailuresAreVisible() {
        val hash="a".repeat(64)
        val body=archivedFavoriteBody("<img src='https://example.org/a'><img src='https://example.org/missing'><img src='media:$hash'>",mapOf("https://example.org/a" to hash))
        assertEquals(2,Regex("media:$hash").findAll(body).count())
        assertFalse(body.contains("src='https://"))
        assertTrue(body.contains("图片未能存档"))
    }
}
