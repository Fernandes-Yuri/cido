package br.com.cido.core.data.local

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabaseMaintenanceLockTest {
    @Test
    fun `multiple shared readers run concurrently`() = runBlocking {
        val lock = DatabaseMaintenanceLock()
        val bothEntered = CompletableDeferred<Unit>()
        val active = AtomicInteger(0)

        val jobs = (1..2).map {
            async(Dispatchers.Default) {
                lock.withSharedAccess {
                    if (active.incrementAndGet() == 2) {
                        bothEntered.complete(Unit)
                    }
                    bothEntered.await()
                    active.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(0, active.get())
    }

    @Test
    fun `exclusive maintenance waits for active reader and blocks new readers`() = runBlocking {
        val lock = DatabaseMaintenanceLock()
        val readerEntered = CompletableDeferred<Unit>()
        val releaseReader = CompletableDeferred<Unit>()
        val writerEntered = CompletableDeferred<Unit>()
        val releaseWriter = CompletableDeferred<Unit>()
        val writerBodyFinished = AtomicBoolean(false)
        val lateReaderEntered = AtomicBoolean(false)

        val reader1 = launch(start = CoroutineStart.UNDISPATCHED) {
            lock.withSharedAccess {
                readerEntered.complete(Unit)
                releaseReader.await()
            }
        }
        readerEntered.await()
        // UNDISPATCHED runs until lock acquisition suspends: the writer is queued before reader2.
        val writer = launch(start = CoroutineStart.UNDISPATCHED) {
            lock.withExclusiveMaintenance {
                writerEntered.complete(Unit)
                releaseWriter.await()
                writerBodyFinished.set(true)
            }
        }
        assertFalse("Writer must wait for active reader", writerEntered.isCompleted)
        val reader2 = launch(start = CoroutineStart.UNDISPATCHED) {
            lock.withSharedAccess {
                assertTrue("Reader cannot overlap the exclusive body", writerBodyFinished.get())
                lateReaderEntered.set(true)
            }
        }
        assertFalse(lateReaderEntered.get())
        releaseReader.complete(Unit)
        writerEntered.await()
        assertFalse("Reader must wait while the writer owns the lock", lateReaderEntered.get())
        releaseWriter.complete(Unit)
        reader1.join()
        writer.join()
        reader2.join()
        assertTrue(lateReaderEntered.get())
    }

    @Test
    fun `reentrant shared and exclusive calls do not deadlock`() = runBlocking {
        val lock = DatabaseMaintenanceLock()
        val result1 = lock.withSharedAccess {
            lock.withSharedAccess { "shared-ok" }
        }
        assertEquals("shared-ok", result1)

        val result2 = lock.withExclusiveMaintenance {
            lock.withSharedAccess {
                lock.withExclusiveMaintenance { "exclusive-ok" }
            }
        }
        assertEquals("exclusive-ok", result2)
    }

    @Test(expected = IllegalStateException::class)
    fun `upgrading shared to exclusive on same coroutine fails explicitly`() = runBlocking {
        val lock = DatabaseMaintenanceLock()
        lock.withSharedAccess {
            lock.withExclusiveMaintenance { }
        }
    }
}
