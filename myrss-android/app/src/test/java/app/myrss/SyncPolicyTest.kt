package app.myrss

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SyncPolicyTest {
    private fun change(kind:String,patch:String)=JSONObject().put("kind",kind).put("patch",JSONObject(patch))
    @Test fun favoriteFlagsAndContentStayLocalUntilManualRefresh() {
        val star=change("read_state","{\"starred\":true}")
        val archive=change("favorite_article","{\"title\":\"Saved\"}")
        assertNull(nextPendingSync(listOf(star,archive),false))
        assertSame(star,nextPendingSync(listOf(archive,star),true))
        assertSame(archive,nextPendingSync(listOf(archive),true))
    }
    @Test fun readAndProgressWaitWhileSubscriptionChangesCanStillSync() {
        val star=change("read_state","{\"starred\":true}")
        val read=change("read_state","{\"read\":false,\"progress\":0.4}")
        val subscription=change("subscription","{\"title\":\"Feed\"}")
        assertNull(nextPendingSync(listOf(star,read),false))
        assertSame(subscription,nextPendingSync(listOf(star,read,subscription),false))
        assertSame(read,nextPendingSync(listOf(read),true))
    }
    @Test fun UnfavoriteAndMixedFavoritePatchesAlsoWait() {
        val unstar=change("read_state","{\"starred\":false}")
        val mixed=change("read_state","{\"starred\":true,\"read\":false}")
        assertNull(nextPendingSync(listOf(unstar,mixed),false))
        assertSame(unstar,nextPendingSync(listOf(unstar,mixed),true))
    }
    @Test fun storedRetryRequestsCannotBypassFavoriteDeferral() {
        val queued=change("read_state","{\"starred\":true}").put("request","previously-prepared-request")
        val original=queued.toString()
        assertNull(nextPendingSync(listOf(queued),false))
        assertSame(queued,nextPendingSync(listOf(queued),true))
        assertEquals(original,queued.toString())
    }
}
