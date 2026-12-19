package app.myrss

import org.junit.Assert.*
import org.junit.Test

class OriginalAppLinksTest {
    @Test fun bilibiliBvKeepsFullUrlAndAvoidsBrowserPackages() {
        val url="https://www.bilibili.com/video/BV1djxf6dEGs/?p=2&t=31"
        val link=originalAppLink(url)!!
        assertEquals("哔哩哔哩",link.label)
        assertEquals(OriginalAppAttempt("tv.danmaku.bili",url),link.attempts.first())
        assertTrue(link.attempts.any { it.uri=="bilibili://video/BV1djxf6dEGs?p=2&t=31" })
        assertTrue(link.attempts.all { it.packageName in setOf("tv.danmaku.bili","com.bilibili.app.in","tv.danmaku.bilibilihd","com.bilibili.app.blue") })
    }
    @Test fun bilibiliDynamicArticleAndShortLinks() {
        for(url in listOf("https://t.bilibili.com/12345","https://www.bilibili.com/opus/12345")) {
            assertTrue(originalAppLink(url)!!.attempts.any { it.uri=="bilibili://opus/detail/12345" })
        }
        assertTrue(originalAppLink("https://www.bilibili.com/read/cv123")!!.attempts.any { it.uri=="bilibili://article/123" })
        assertEquals("https://b23.tv/AbCd",originalAppLink("https://b23.tv/AbCd")!!.attempts.first().uri)
    }
    @Test fun tiebaKeepsThreadAndReplyIdentifiers() {
        val link=originalAppLink("https://tieba.baidu.com/p/123?pid=456#456")!!
        assertEquals("贴吧",link.label)
        assertEquals(OriginalAppAttempt("com.baidu.tieba","com.baidu.tieba://unidispatch/pb?tid=123&pid=456"),link.attempts.first())
        assertTrue(originalAppLink("https://tieba.baidu.com/mo/q/m?kz=123")!!.attempts.first().uri.endsWith("tid=123"))
    }
    @Test fun xiaohongshuKeepsAccessParametersAndSupportsShortUrls() {
        val id="65a123456789abcdef012345"
        val query="xsec_token=test%2Btoken&xsec_source=pc_feed"
        for(path in listOf("explore","discovery/item")) {
            val link=originalAppLink("https://www.xiaohongshu.com/$path/$id?$query")!!
            assertEquals(OriginalAppAttempt("com.xingin.xhs","xhsdiscover://item/$id?$query"),link.attempts.first())
        }
        assertEquals("https://xhslink.com/a/abc",originalAppLink("https://xhslink.com/a/abc")!!.attempts.single().uri)
    }
    @Test fun untrustedSchemesLookalikeDomainsAndOtherFeedsHaveNoNativeRoute() {
        for(url in listOf("intent://video/123#Intent;package=evil;end","javascript:alert(1)","file:///private",
            "https://www.bilibili.com.evil.example/video/BV123","https://bilibili.com@evil.example/a",
            "https://evil.example/?next=https://www.bilibili.com/video/BV123","https://bilibili.com:8443/a",
            "https://www.ruanyifeng.com/blog/weekly/417.html","not a url")) {
            assertNull(url,originalAppLink(url))
        }
    }
    @Test fun unsupportedAppAttemptsFallbackButSuccessfulLaunchStopsDispatch() {
        val link=originalAppLink("https://www.bilibili.com/video/av123")!!
        val visited=mutableListOf<OriginalAppAttempt>()
        assertTrue(launchOriginalApp(link) { visited.add(it);visited.size==2 })
        assertEquals(2,visited.size)
        assertEquals(link.attempts.take(2),visited)
        assertFalse(launchOriginalApp(link) { false })
    }
}
