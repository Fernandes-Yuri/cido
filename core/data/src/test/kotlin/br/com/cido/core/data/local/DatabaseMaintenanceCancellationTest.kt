package br.com.cido.core.data.local

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Test

class DatabaseMaintenanceCancellationTest {
    @Test
    fun `cancelled queued readers and writers never retain database ownership`() = runBlocking {
        withTimeout(10_000) {
            repeat(100) {
                val lock = DatabaseMaintenanceLock()
                val releaseReader = CompletableDeferred<Unit>()
                val reader = launch(start = CoroutineStart.UNDISPATCHED) {
                    lock.withSharedAccess { releaseReader.await() }
                }
                val writer = launch(start = CoroutineStart.UNDISPATCHED) {
                    lock.withExclusiveMaintenance { error("Cancelled writer must not enter") }
                }
                writer.cancelAndJoin()
                releaseReader.complete(Unit)
                reader.join()

                val releaseWriter = CompletableDeferred<Unit>()
                val holder = launch(start = CoroutineStart.UNDISPATCHED) {
                    lock.withExclusiveMaintenance { releaseWriter.await() }
                }
                val queuedReader = launch(start = CoroutineStart.UNDISPATCHED) {
                    lock.withSharedAccess { error("Cancelled reader must not enter") }
                }
                queuedReader.cancelAndJoin()
                releaseWriter.complete(Unit)
                holder.join()
                lock.withExclusiveMaintenance { }
                lock.withSharedAccess { }
                assertFalse(lock.inMaintenance.value)
            }
        }
    }
}
