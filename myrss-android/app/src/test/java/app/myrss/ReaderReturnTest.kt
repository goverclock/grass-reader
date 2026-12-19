package app.myrss

import org.junit.Assert.*
import org.junit.Test

class ReaderReturnTest {
    @Test fun savedBubbleRestoresTheChosenEdgeAndExactHeightOnTheSameScreen() {
        val left=BubblePlacement().movedTo(35,613,400,840,40,40)
        assertEquals(BubblePosition(0,613),left.position(400,840,40,40))
        val right=left.movedTo(340,200,400,840,40,40)
        assertEquals(BubblePosition(360,200),right.position(400,840,40,40))
    }
    @Test fun savedBubbleScalesHeightForRotationAndReturnsWithoutLosingTheOriginalPosition() {
        val saved=BubblePlacement().movedTo(340,600,400,840,40,40)
        assertEquals(BubblePosition(800,270),saved.position(840,400,40,40))
        assertEquals(BubblePosition(360,600),saved.position(400,840,40,40))
    }
    @Test fun unusableDisplayAndInvalidSavedFractionsCannotStrandOrEraseTheBubblePosition() {
        val saved=BubblePlacement(false,.75f)
        assertEquals(BubblePosition(0,0),saved.position(20,20,40,40))
        assertEquals(saved,saved.movedTo(100,100,20,20,40,40))
        assertEquals(BubblePosition(360,440),BubblePlacement(true,Float.NaN).position(400,840,40,40))
        assertEquals(BubblePosition(0,800),BubblePlacement(false,20f).position(400,840,40,40))
    }

    @Test fun bubbleSnapsToTheNearestLeftOrRightEdge() {
        assertEquals(BubblePosition(0,300),snappedBubblePosition(80,300,400,800,40,40))
        assertEquals(BubblePosition(360,300),snappedBubblePosition(280,300,400,800,40,40))
    }
    @Test fun edgeSnapClampsHeightAndHandlesSmallScreens() {
        assertEquals(BubblePosition(0,0),snappedBubblePosition(-100,-100,400,800,40,40))
        assertEquals(BubblePosition(360,760),snappedBubblePosition(999,999,400,800,40,40))
        assertEquals(BubblePosition(0,0),snappedBubblePosition(100,100,20,20,40,40))
    }
    @Test fun snapRetainsVerticalPositionAfterRotation() {
        assertEquals(BubblePosition(760,200),snappedBubblePosition(600,200,800,400,40,40))
        assertEquals(BubblePosition(360,200),snappedBubblePosition(760,200,400,800,40,40))
    }
    private val account=readerAccountKey("https://example.org/feeds/","reader")
    @Test fun returnKeepsTheExactArticleAndReadingPosition() {
        assertEquals(ReaderReturnTarget(account,"article-123",.67f),readerReturnTarget(account,"article-123",.67f))
    }
    @Test fun serverAndUsernameBothSeparateReturnTargets() {
        assertNotEquals(account,readerAccountKey("https://other.example/feeds/","reader"))
        assertNotEquals(account,readerAccountKey("https://example.org/feeds/","other"))
        assertEquals(account,readerAccountKey("https://example.org/feeds/","reader"))
    }
    @Test fun malformedReturnTargetsAreRejected() {
        assertNull(readerReturnTarget(null,"id",0f))
        assertNull(readerReturnTarget("not-an-account","id",0f))
        assertNull(readerReturnTarget(account,null,0f))
        assertNull(readerReturnTarget(account," ",0f))
        assertNull(readerReturnTarget(account,"a\nb",0f))
        assertNull(readerReturnTarget(account,"a".repeat(513),0f))
    }
    @Test fun progressIsAlwaysAUsableFraction() {
        assertEquals(0f,readerReturnTarget(account,"id",-.2f)!!.progress,0f)
        assertEquals(1f,readerReturnTarget(account,"id",1.2f)!!.progress,0f)
        assertEquals(0f,readerReturnTarget(account,"id",Float.NaN)!!.progress,0f)
        assertEquals(0f,readerReturnTarget(account,"id",Float.POSITIVE_INFINITY)!!.progress,0f)
    }
    @Test fun dragIsNotMistakenForATapEvenAfterReturningToTheStart() {
        val gesture=BubbleDrag(8f)
        assertFalse(gesture.move(2f,3f))
        assertTrue(gesture.move(6f,6f))
        assertTrue(gesture.move(0f,0f))
        assertTrue(gesture.dragging)
        assertFalse(BubbleDrag(8f).dragging)
    }
    @Test fun bubbleStaysReachableAfterDraggingPastScreenEdgesOrRotating() {
        assertEquals(BubblePosition(0,0),boundedBubblePosition(-100,-200,400,800,80,72))
        assertEquals(BubblePosition(320,728),boundedBubblePosition(1000,2000,400,800,80,72))
        assertEquals(BubblePosition(320,328),boundedBubblePosition(320,700,800,400,80,72))
        assertEquals(BubblePosition(0,0),boundedBubblePosition(500,500,40,40,80,72))
    }
}
