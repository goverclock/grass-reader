package app.myrss

import kotlinx.coroutines.sync.Mutex

/** Network requests never hold the lock protecting short local database edits. */
class RepositoryLocks {
    val network=Mutex()
    private val localMonitor=Any()
    fun <T> local(block:()->T):T=synchronized(localMonitor,block)
}
