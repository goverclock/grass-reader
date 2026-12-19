package app.myrss

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ProtocolTest {
    @Test fun rssKeepsFullBodyAndStableGuid() {
        val xml="""<rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/" xmlns:dc="http://purl.org/dc/elements/1.1/"><channel><title>测试源</title><item><guid isPermaLink="false">same-item</guid><title>文章</title><link>https://example.org/one</link><pubDate>Thu, 05 Nov 2026 06:00:00 +0800</pubDate><description>摘要</description><content:encoded><![CDATA[<p>完整正文</p><img src="/one.jpg">]]></content:encoded><dc:creator>作者</dc:creator></item></channel></rss>"""
        val entry=FeedParser.parse(xml.toByteArray(),"https://example.org/rss").entries.single()
        assertEquals("same-item",entry.guid)
        assertEquals("作者",entry.author)
        assertTrue(entry.html.contains("完整正文"))
        assertEquals(listOf("https://example.org/one.jpg"),entry.images)
        assertEquals("2026-11-04T22:00:00Z",entry.published)
    }
    @Test fun atomResolvesInheritedBaseAndXhtml() {
        val xml="""<feed xmlns="http://www.w3.org/2005/Atom" xml:base="https://example.org/blog/"><title>Atom</title><author><name>A</name></author><entry xml:base="2026/"><id>urn:item:one</id><title>One</title><link href="one"/><published>2026-11-05T02:00:00Z</published><content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>正文</p><img src="image.png"/></div></content></entry></feed>"""
        val entry=FeedParser.parse(xml.toByteArray(),"https://example.org/rss").entries.single()
        assertEquals("https://example.org/blog/2026/one",entry.link)
        assertEquals("A",entry.author)
        assertTrue(entry.html.contains("https://example.org/blog/2026/image.png"))
    }
    @Test fun fallbackIdentityDoesNotChangeWhenBodyChanges() {
        fun feed(body:String)="<rss><channel><title>F</title><item><title>T</title><description>$body</description><pubDate>invalid</pubDate></item></channel></rss>"
        val a=FeedParser.parse(feed("old").toByteArray(),"https://example.org/rss").entries.single()
        val b=FeedParser.parse(feed("new").toByteArray(),"https://example.org/rss").entries.single()
        assertEquals(a.guid,b.guid)
        assertEquals("",a.published)
    }
    @Test fun atomPlainTextCannotBecomeActiveMarkup() {
        val xml="""<feed xmlns="http://www.w3.org/2005/Atom"><entry><id>1</id><content type="text">&lt;img src=x&gt;</content></entry></feed>"""
        assertTrue(FeedParser.parse(xml.toByteArray(),"https://example.org/rss").entries.single().html.contains("&lt;img"))
    }
    @Test fun dtdIsRejectedInUtf8AndUtf16() {
        val xml="""<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY x SYSTEM "file:///etc/passwd">]><rss><channel><title>&x;</title></channel></rss>"""
        for(charset in listOf(Charsets.UTF_8,Charsets.UTF_16)) {
            assertThrows(IllegalArgumentException::class.java) { FeedParser.parse(xml.toByteArray(charset),"https://example.org/rss") }
        }
    }
    @Test fun opmlKeepsFoldersAndDeduplicatesUrls() {
        val xml="""<opml version="2.0"><body><outline text="艺术"><outline text="A" xmlUrl="https://example.org/rss?a=1&amp;b=2"/><outline text="same" xmlUrl="https://example.org/rss?a=1&amp;b=2"/></outline></body></opml>"""
        val result=FeedParser.opml(xml.toByteArray())
        assertEquals(listOf(Triple("https://example.org/rss?a=1&b=2","A","艺术")),result)
    }
    @Test fun readConflictOnlyChangesIntendedFields() {
        val remote=JSONObject("""{"read":false,"starred":true,"progress":0.8}""")
        val merged=merged(remote,JSONObject().put("read",true))
        assertTrue(merged.getBoolean("read"))
        assertTrue(merged.getBoolean("starred"))
        assertEquals(0.8,merged.getDouble("progress"),0.00001)
        assertFalse(remote.getBoolean("read"))
    }
    @Test fun readerOnlyRequestsMappedImages() {
        val data=JSONObject("""{"title":"T","body_html":"<p>body</p><img src='https://example.org/image.png'><img src='http://untrusted/image'>","external_images":["https://example.org/image.png"],"published_at":"","published_precision":"unknown"}""")
        val article=Article("id",data,true,false,false,0f)
        val (html,assets)=readerHtml(article,true,18f)
        assertEquals(1,assets.size)
        assertTrue(html.contains("default-src 'none'"))
        assertFalse(html.contains("src='http://untrusted/image'"))
        assertTrue(assets.keys.single().startsWith("https://myrss.local/image/"))
    }
}
