package se.familjekalender.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** Share concurrent reads of the same family/table, never reuse a stale response after completion. */
internal class FamilyReadCoordinator<K, V> {
    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = mutableMapOf<K, Deferred<V>>()

    suspend fun read(key: K, fetch: suspend () -> V): V {
        val request = synchronized(inFlight) {
            inFlight[key]?.takeUnless { it.isCompleted } ?: workerScope
                .async(start = CoroutineStart.LAZY) { fetch() }
                .also { next ->
                    inFlight[key] = next
                    next.invokeOnCompletion {
                        synchronized(inFlight) {
                            if (inFlight[key] === next) inFlight.remove(key)
                        }
                    }
                }
        }
        // An Activity closing doesn't cancel the request another consumer is awaiting.
        return request.await()
    }
}
