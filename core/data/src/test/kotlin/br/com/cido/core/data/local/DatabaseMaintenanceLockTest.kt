package br.com.cido.core.data.local

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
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
        val writerEntered = AtomicBoolean(false)
        val writerDone = CompletableDeferred<Unit>()
        val lateReaderEnteredBeforeWriterDone = AtomicBoolean(false)

        val reader1 = launch(Dispatchers.Default) {
            lock.withSharedAccess {
                readerEntered.complete(Unit)
                releaseReader.await()
            }
        }
        readerEntered.await()

        val writer = launch(Dispatchers.Default) {
            lock.withExclusiveMaintenance {
                writerEntered.set(true)
                delay(40)
            }
            writerDone.complete(Unit)
        }
        delay(20)
        assertFalse("Writer must wait for active reader", writerEntered.get())

        val reader2 = launch(Dispatchers.Default) {
            lock.withSharedAccess {
                if (!writerDone.isCompleted) {
                    lateReaderEnteredBeforeWriterDone.set(true)
                }
            }
        }
        delay(20)
        releaseReader.complete(Unit)

        reader1.join()
        writer.join()
        reader2.join()

        assertTrue(writerEntered.get())
        assertFalse("New reader must not bypass queued/active writer", lateReaderEnteredBeforeWriterDone.get())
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
