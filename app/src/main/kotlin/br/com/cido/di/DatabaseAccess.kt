package br.com.cido.di

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** Acquire the shared lifetime lock before obtaining any database/repository reference. */
suspend fun <T> withDatabaseAccess(container: AppContainer, block: suspend () -> T): T =
    withContext(Dispatchers.IO) {
        container.maintenanceLock.withSharedAccess {
            check(container.maintenanceLock.recoveryFailure.value == null) { "Recuperação do banco pendente." }
            block()
        }
    }

/**
 * Room observers are cancelled during maintenance and rebuilt against the reopened generation.
 * Observations must not hold a shared lock for their whole lifetime (that would starve restore).
 * A close racing with cancellation is ignored only while that generation is being replaced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T, R> Flow<T>.flatMapDatabaseLatest(
    container: AppContainer,
    transform: suspend (T) -> Flow<R>,
): Flow<R> = flatMapLatest { input ->
    combine(container.databaseGeneration, container.maintenanceLock.inMaintenance,
        container.maintenanceLock.recoveryFailure) { generation, busy, failure ->
        Triple(generation, busy, failure)
    }.flatMapLatest { (generation, busy, failure) ->
        if (busy || failure != null) emptyFlow() else flow {
            val observation = container.maintenanceLock.withSharedAccess { transform(input) }
            emitAll(observation)
        }.catch { error ->
            if (!container.maintenanceLock.inMaintenance.value &&
                container.maintenanceLock.recoveryFailure.value == null &&
                generation == container.databaseGeneration.value
            ) throw error
        }
    }
}
