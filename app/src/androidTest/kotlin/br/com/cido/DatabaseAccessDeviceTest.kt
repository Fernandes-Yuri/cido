package br.com.cido

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cido.core.data.local.CidoDatabase
import br.com.cido.core.data.local.CidoDatabaseFactory
import br.com.cido.core.data.local.CidoInitialSeeder
import br.com.cido.core.data.local.DatabaseMaintenanceLock
import br.com.cido.core.data.repository.CidoRepository
import br.com.cido.di.AppContainer
import br.com.cido.di.flatMapDatabaseLatest
import br.com.cido.di.withDatabaseAccess
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseAccessDeviceTest {
    @Test
    fun writesWaitForReopenAndObserversFollowNewGeneration() = runBlocking {
        withTimeout(20_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val real = (context.applicationContext as CidoApplication).container
            val name = "maintenance-${java.util.UUID.randomUUID()}.db"
            val key = java.util.UUID.randomUUID().toString().toByteArray()
            val lock = DatabaseMaintenanceLock()
            val generation = MutableStateFlow(0)
            var active = CidoDatabaseFactory.open(context, key.copyOf(), name)
            CidoInitialSeeder.seedIfNeeded(active)
            val container = object : AppContainer by real {
                override val database: CidoDatabase get() = active
                override val repository get() = CidoRepository(active)
                override val maintenanceLock = lock
                override val databaseGeneration = generation
            }
            val observed = CompletableDeferred<Unit>()
            val observedAfter = CompletableDeferred<Unit>()
            val observer = launch(Dispatchers.Default) {
                generation.flatMapDatabaseLatest(container) { container.database.localProfileDao().observe() }
                    .collect {
                        observed.complete(Unit)
                        if (it?.displayName == "After maintenance") observedAfter.complete(Unit)
                    }
            }
            try {
                observed.await()
                val readerEntered = CompletableDeferred<Unit>()
                val releaseReader = CompletableDeferred<Unit>()
                val reader = async {
                    withDatabaseAccess(container) {
                        readerEntered.complete(Unit)
                        releaseReader.await()
                        requireNotNull(container.database.localProfileDao().get())
                    }
                }
                readerEntered.await()
                val closed = CompletableDeferred<Unit>()
                val finishMaintenance = CompletableDeferred<Unit>()
                val maintenance = async(start = CoroutineStart.UNDISPATCHED) {
                    lock.withExclusiveMaintenance {
                        active.close()
                        closed.complete(Unit)
                        finishMaintenance.await()
                        active = CidoDatabaseFactory.open(context, key.copyOf(), name)
                        generation.value += 1
                    }
                }
                assertFalse(closed.isCompleted)
                releaseReader.complete(Unit)
                reader.await()
                closed.await()
                val write = async {
                    withDatabaseAccess(container) {
                        val profile = requireNotNull(container.database.localProfileDao().get())
                        container.database.localProfileDao().upsert(profile.copy(displayName = "After maintenance"))
                    }
                }
                assertTrue(lock.inMaintenance.value)
                assertFalse(write.isCompleted)
                finishMaintenance.complete(Unit)
                maintenance.await()
                write.await()
                observedAfter.await()
                assertFalse(lock.inMaintenance.value)
            } finally {
                withContext(NonCancellable) {
                    observer.cancelAndJoin()
                    active.close()
                    key.fill(0)
                    context.deleteDatabase(name)
                }
            }
        }
    }
}
