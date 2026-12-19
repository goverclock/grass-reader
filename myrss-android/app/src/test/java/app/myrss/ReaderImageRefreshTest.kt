package app.myrss

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ReaderImageRefreshTest {
    private lateinit var repo:Repository
    private var calls=0
    private var failure=false
    private var content="first"
    private val url="https://example.invalid/reader-refresh.png"

    @Before fun setup() {
        repo=(RuntimeEnvironment.getApplication() as MyRssApp).repo
        Repository::class.java.getDeclaredField("session").apply { isAccessible=true }
            .set(repo,Session("https://example.invalid/","refresh-test","test-only"))
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if(failure) 503 else 200).message(if(failure) "Unavailable" else "OK")
                .body(content.toByteArray().toResponseBody()).build()
        }.build()
        Network::class.java.getDeclaredField("normal").apply { isAccessible=true }.set(repo.network,client)
    }

    @Test fun explicitRefreshBypassesAndReplacesCachedImage() {
        assertEquals("first",String(repo.image(url)))
        content="second"
        assertEquals("first",String(repo.image(url)))
        assertEquals(1,calls)
        assertEquals("second",String(repo.image(url,refresh=true)))
        assertEquals("second",String(repo.image(url)))
        assertEquals(2,calls)
    }

    @Test fun failedRefreshKeepsPreviouslyCachedImage() {
        repo.image(url)
        failure=true
        assertThrows(Exception::class.java) { repo.image(url,refresh=true) }
        assertEquals("first",String(repo.image(url)))
    }

    @Test fun failedInitialRequestCanBeRetried() {
        failure=true
        assertThrows(Exception::class.java) { repo.image(url) }
        failure=false
        assertEquals("first",String(repo.image(url,refresh=true)))
        assertEquals(2,calls)
    }
}
