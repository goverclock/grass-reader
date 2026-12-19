package app.myrss

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ArticleSwipeGestureTest {
    @Test fun lightLeftSwipeCommitsAt40ButStillRejectsShortMovement() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true)
        swipe.drag(-39f,360f)
        assertFalse(swipe.ready(360f,40f,96f))
        swipe.drag(-1f,360f)
        assertTrue(swipe.ready(360f,40f,96f))
        assertEquals(ArticleShortcut.MarkUnread,swipe.release(360f,40f,96f)!!.action)
        assertNull(swipe.release(360f,40f,96f))
        swipe.begin(article(read=false),true);swipe.drag(60f,360f)
        assertNull(swipe.release(360f,40f,96f))
    }
    @Test fun lightSwipeCanStillBeCanceledByDraggingBack() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true)
        swipe.drag(-55f,360f);swipe.drag(30f,360f)
        assertNull(swipe.release(360f,40f,96f))
        swipe.begin(article(),true,initialOffset=-100f);swipe.drag(-15f,360f)
        assertNull(swipe.release(360f,40f,96f))
    }
    @Test fun compactLeftSwipeCommitsAt64ButRightStillRequiresItsGuard() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true);swipe.drag(-63f,360f)
        assertFalse(swipe.ready(360f,64f,96f))
        swipe.drag(-1f,360f)
        assertTrue(swipe.ready(360f,64f,96f))
        assertEquals(ArticleShortcut.MarkUnread,swipe.release(360f,64f,96f)!!.action)
        swipe.begin(article(read=false),true);swipe.drag(64f,360f)
        assertNull(swipe.release(360f,64f,96f))
    }
    @Test fun touchingAReturningRowCannotReuseThePreviousDragDistance() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true,initialOffset=-180f)
        swipe.drag(-20f,360f)
        assertFalse(swipe.ready(360f,96f))
        assertNull(swipe.release(360f,96f))
    }
    private fun article(read:Boolean=true,starred:Boolean=false)=Article("same",JSONObject().put("title","Article"),false,read,starred,.6f)
    @Test fun leftReleaseJustBeyondDisplayedThresholdMarksReadItemUnread() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true)
        swipe.drag(-170f,360f)
        assertEquals(ArticleShortcut.MarkUnread,swipe.preview())
        val commit=swipe.release(360f,96f)!!
        val patch=shortcutChange(commit.article,commit.action)!!.patch
        assertFalse(patch.getBoolean("read"))
        assertEquals(1,patch.length())
    }
    @Test fun longDragCommitsOnlyOnceAtRelease() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true)
        swipe.drag(-200f,360f)
        repeat(5) { assertEquals(ArticleShortcut.MarkUnread,swipe.preview()) }
        swipe.drag(-100f,360f)
        assertEquals(ArticleShortcut.MarkUnread,swipe.release(360f,96f)!!.action)
        assertNull(swipe.release(360f,96f))
    }
    @Test fun originalActionDoesNotTurnIntoFavoriteAfterReadStateChanges() {
        val original=article(read=true,starred=true)
        val swipe=ArticleSwipeGesture();swipe.begin(original,true);swipe.drag(-200f,360f)
        val changed=original.copy(read=false)
        assertFalse(changed.read)
        val commit=swipe.release(360f,96f)!!
        assertEquals(ArticleShortcut.MarkUnread,commit.action)
        assertTrue(commit.article.starred)
    }
    @Test fun shortDragOrReturningUnderThresholdDoesNotCommit() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true);swipe.drag(-200f,360f);swipe.drag(150f,360f)
        assertNull(swipe.release(360f,96f))
        swipe.begin(article(),true);swipe.drag(-30f,360f)
        assertNull(swipe.release(360f,96f))
    }
    @Test fun canceledGestureAndUnmeasuredRowsNeverCommit() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),true);swipe.drag(-250f,360f);swipe.cancel()
        assertNull(swipe.release(360f,96f))
        swipe.begin(article(),true);swipe.drag(-250f,0f)
        assertNull(swipe.release(0f,96f))
    }
    @Test fun otherContextsRetainFavoriteAndPhysicalRightMarksRead() {
        val swipe=ArticleSwipeGesture();swipe.begin(article(),false);swipe.drag(-170f,360f)
        assertEquals(ArticleShortcut.Favorite,swipe.release(360f,96f)!!.action)
        swipe.begin(article(read=false),true);swipe.drag(-170f,360f)
        assertEquals(ArticleShortcut.MarkUnread,swipe.release(360f,96f)!!.action)
        swipe.begin(article(read=false),true);swipe.drag(170f,360f)
        assertEquals(ArticleShortcut.MarkRead,swipe.release(360f,96f)!!.action)
    }
}
