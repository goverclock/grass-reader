package app.myrss

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReadingHeaderFlingTest {
    private class Frames:MonotonicFrameClock {
        var count=0
        override suspend fun <R> withFrameNanos(onFrame:(Long)->R):R {
            check(++count<10000)
            return onFrame(count*16_000_000L)
        }
    }
    @Test fun emptyListStillDecaysHeaderMomentumInBothDirections() {
        val clock=Frames();var offset=-100f;val positions=mutableListOf<Float>()
        val connection=ReadingHeaderConnection(exponentialDecay(),{offset},{240f},{offset=it;positions.add(it)},{false})
        runBlocking(clock) {
            val up=connection.onPreFling(Velocity(0f,-1500f))
            assertEquals(-240f,offset,.01f)
            assertTrue(up.y<0f&&up.y> -1500f)
            val down=connection.onPreFling(Velocity(0f,1500f))
            assertEquals(0f,offset,.01f)
            assertTrue(down.y>0f&&down.y<1500f)
        }
        assertTrue(clock.count>3)
        assertTrue(positions.any { it< -100f&&it> -240f })
        assertTrue(positions.all { it in -240f..0f })
    }
    @Test fun slowReleaseDecaysWithoutForcingTheHeaderToAnEdge() {
        var offset=-100f
        val connection=ReadingHeaderConnection(exponentialDecay(),{offset},{1000f},{offset=it},{false})
        runBlocking(Frames()) { connection.onPreFling(Velocity(0f,-40f)) }
        assertTrue(offset< -100f&&offset> -140f)
    }
    @Test fun boundaryAndHorizontalVelocityAreLeftForTheChild() {
        var offset=-240f
        val connection=ReadingHeaderConnection(exponentialDecay(),{offset},{240f},{offset=it},{false})
        runBlocking(Frames()) {
            assertEquals(Velocity.Zero,connection.onPreFling(Velocity(0f,-5000f)))
            assertEquals(Velocity.Zero,connection.onPreFling(Velocity(1000f,0f)))
        }
        assertEquals(-240f,offset,0f)
    }
    @Test fun activePullRefreshRetainsItsReleaseGesture() {
        var offset=-50f
        val connection=ReadingHeaderConnection(exponentialDecay(),{offset},{240f},{offset=it},{true})
        runBlocking(Frames()) { assertEquals(Velocity.Zero,connection.onPreFling(Velocity(0f,1500f))) }
        assertEquals(-50f,offset,0f)
    }
}
