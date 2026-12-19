package app.myrss

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ArticleShortcutTest {
    @Test fun allListReadItemsHavePhysicalLeftSwipeToUnread() {
        assertEquals(ArticleShortcut.MarkUnread,shortcutForSwipe(false,false,allMode=true))
        assertEquals(ArticleShortcut.MarkUnread,shortcutForSwipe(true,true,allMode=true))
        assertEquals(ArticleShortcut.MarkRead,shortcutForSwipe(true,false,allMode=true))
        assertEquals(ArticleShortcut.Favorite,shortcutForSwipe(false,false,allMode=false))
    }
    @Test fun markUnreadPreservesFavoriteAndReadingPosition() {
        val patch=shortcutChange(article(read=true,starred=true),ArticleShortcut.MarkUnread)!!.patch
        val changed=merged(JSONObject().put("read",true).put("starred",true).put("progress",.7),patch)
        assertFalse(changed.getBoolean("read"));assertTrue(changed.getBoolean("starred"))
        assertEquals(.7,changed.getDouble("progress"),.0001)
        assertEquals(1,patch.length())
    }
    @Test fun markingAnUnreadItemUnreadDoesNotQueueAnotherChange() {
        assertNull(shortcutChange(article(read=false),ArticleShortcut.MarkUnread))
    }
    private fun article(read:Boolean=false,starred:Boolean=false)=Article("same-id",JSONObject().put("title","文章"),false,read,starred,.5f)

    @Test fun physicalSwipeDirectionsAreConsistentInLtrAndRtl() {
        assertEquals(ArticleShortcut.MarkRead,shortcutForSwipe(startToEnd=true,rtl=false))
        assertEquals(ArticleShortcut.Favorite,shortcutForSwipe(startToEnd=false,rtl=false))
        assertEquals(ArticleShortcut.Favorite,shortcutForSwipe(startToEnd=true,rtl=true))
        assertEquals(ArticleShortcut.MarkRead,shortcutForSwipe(startToEnd=false,rtl=true))
    }
    @Test fun markReadPreservesFavoritesAndReadingPosition() {
        val change=shortcutChange(article(),ArticleShortcut.MarkRead)!!
        val after=merged(JSONObject().put("starred",true).put("progress",.8),change.patch)
        assertTrue(after.getBoolean("read"))
        assertTrue(after.getBoolean("starred"))
        assertEquals(.8,after.getDouble("progress"),.0001)
        assertFalse(after.has("deleted"))
    }
    @Test fun leftSwipeTogglesOnlyFavoriteState() {
        val change=shortcutChange(article(read=true),ArticleShortcut.Favorite)!!
        val after=merged(JSONObject().put("read",true).put("progress",.9),change.patch)
        assertTrue(after.getBoolean("starred"))
        val unstar=shortcutChange(article(read=true,starred=true),ArticleShortcut.Favorite)!!
        val changed=merged(after,unstar.patch)
        assertFalse(changed.getBoolean("starred"))
        assertTrue(changed.getBoolean("read"))
        assertEquals(.9,changed.getDouble("progress"),.0001)
    }
    @Test fun alreadyReadStaysReadButFavoritesCanBeToggled() {
        assertNull(shortcutChange(article(read=true),ArticleShortcut.MarkRead))
        assertFalse(shortcutChange(article(starred=true),ArticleShortcut.Favorite)!!.patch.getBoolean("starred"))
    }
    @Test fun shortFastFlingCannotCommitEitherAction() {
        // Both signs are checked by the same guard after Material's velocity target selection.
        for(offset in listOf(-63f,-35f,0f,35f,63f))
            assertFalse(swipeDistanceReached(offset,360f,64f))
        assertEquals(64f,requiredSwipeDistance(360f,64f),.001f)
        assertTrue(swipeDistanceReached(-64f,360f,64f))
        assertEquals(162f,requiredReadSwipeDistance(360f,96f),.001f)
    }
    @Test fun returningTowardOriginDisarmsPreviouslyLongSwipe() {
        assertTrue(swipeDistanceReached(190f,360f,96f))
        assertFalse(swipeDistanceReached(50f,360f,64f))
        assertTrue(swipeDistanceReached(-190f,360f,96f))
        assertFalse(swipeDistanceReached(-50f,360f,64f))
    }
    @Test fun narrowLayoutsStayReachableAndUnmeasuredRowsCannotTrigger() {
        assertEquals(63f,requiredSwipeDistance(180f,96f),.001f)
        assertEquals(35f,requiredSwipeDistance(100f,96f),.001f)
        assertFalse(swipeDistanceReached(100f,0f,96f))
        assertFalse(swipeDistanceReached(Float.NaN,360f,96f))
        assertFalse(swipeDistanceReached(Float.POSITIVE_INFINITY,360f,96f))
    }
}
