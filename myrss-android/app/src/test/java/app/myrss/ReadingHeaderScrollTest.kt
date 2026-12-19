package app.myrss

import org.junit.Assert.*
import org.junit.Test

class ReadingHeaderScrollTest {
    @Test fun shortDragMovesByExactlyTheFingerDistance() {
        val first=ReadingHeaderScroll.move(0f,240f,-12f)
        assertEquals(-12f,first.offset,0f)
        assertEquals(-12f,first.consumed,0f)
        val next=ReadingHeaderScroll.move(first.offset,240f,-13f)
        assertEquals(-25f,next.offset,0f)
        assertEquals(-13f,next.consumed,0f)
    }
    @Test fun reversingImmediatelyRevealsTheSameDistance() {
        val result=ReadingHeaderScroll.move(-100f,240f,7f)
        assertEquals(-93f,result.offset,0f)
        assertEquals(7f,result.consumed,0f)
    }
    @Test fun collapseOnlyConsumesRemainingHeaderDistance() {
        val result=ReadingHeaderScroll.move(-230f,240f,-50f)
        assertEquals(-240f,result.offset,0f)
        assertEquals(-10f,result.consumed,0f)
        assertEquals(-40f,-50f-result.consumed,0f)
        assertEquals(0f,ReadingHeaderScroll.move(result.offset,240f,-50f).consumed,0f)
    }
    @Test fun expansionPassesRemainingMovementToTheList() {
        val result=ReadingHeaderScroll.move(-10f,240f,50f)
        assertEquals(0f,result.offset,0f)
        assertEquals(10f,result.consumed,0f)
        assertEquals(40f,50f-result.consumed,0f)
        assertEquals(0f,ReadingHeaderScroll.move(0f,240f,50f).consumed,0f)
    }
    @Test fun horizontalAndInvalidMovementDoNotMoveTheHeader() {
        listOf(0f,Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY).forEach {
            assertEquals(ReadingHeaderMovement(-50f,0f),ReadingHeaderScroll.move(-50f,240f,it))
        }
    }
    @Test fun remeasurementClampsSavedOffsetWithoutConsumingExtraScroll() {
        assertEquals(ReadingHeaderMovement(-115f,5f),ReadingHeaderScroll.move(-240f,120f,5f))
        assertEquals(ReadingHeaderMovement(0f,0f),ReadingHeaderScroll.move(-50f,0f,-20f))
    }
    @Test fun manySmallDragsMatchOneLargeDragWithoutThresholdOrSnap() {
        var offset=0f
        repeat(100) { offset=ReadingHeaderScroll.move(offset,240f,-1f).offset }
        assertEquals(-100f,offset,0f)
        repeat(35) { offset=ReadingHeaderScroll.move(offset,240f,1f).offset }
        assertEquals(-65f,offset,0f)
        assertEquals(ReadingHeaderMovement(-65f,0f),ReadingHeaderScroll.move(offset,240f,0f))
    }
}
