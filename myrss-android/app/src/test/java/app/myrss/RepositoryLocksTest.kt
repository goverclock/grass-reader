package app.myrss

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RepositoryLocksTest {
    @Test fun localUnreadSaveCompletesWhileNetworkLockRemainsHeld()=runBlocking {
        val locks=RepositoryLocks();val executor=Executors.newSingleThreadExecutor()
        locks.network.lock()
        try {
            val saved=executor.submit<Boolean> { locks.local { false } }
            assertFalse(saved.get(2,TimeUnit.SECONDS))
            assertTrue(locks.network.isLocked)
        } finally { locks.network.unlock();executor.shutdownNow() }
    }
    @Test fun switchingStoresCannotInterleaveWithALocalEdit() {
        val locks=RepositoryLocks();val executor=Executors.newFixedThreadPool(2)
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val order=mutableListOf<String>()
        try {
            val edit=executor.submit { locks.local { entered.countDown();check(release.await(2,TimeUnit.SECONDS));order.add("saved") } }
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            val switch=executor.submit { locks.local { order.add("switched") } }
            assertFalse(switch.isDone)
            release.countDown();edit.get(2,TimeUnit.SECONDS);switch.get(2,TimeUnit.SECONDS)
            assertEquals(listOf("saved","switched"),order)
        } finally { release.countDown();executor.shutdownNow() }
    }
}
