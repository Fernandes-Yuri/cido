package br.com.cido.core.data.local

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reentrant, fair coroutine reader-writer lock protecting SQLCipher database lifetime.
 *
 * - Normal operations (NLS ingestion, scheduled/manual backup exports) call [withSharedAccess],
 *   allowing concurrent execution while no exclusive maintenance is active or queued.
 * - Destructive file swaps (vault restore + database reopen) call [withExclusiveMaintenance],
 *   waiting for in-flight shared readers to finish and blocking new readers until reopened.
 * - Writer-preference avoids writer starvation under continuous notification bursts.
 */
class DatabaseMaintenanceLock {
    private val _inMaintenance = MutableStateFlow(false)
    val inMaintenance = _inMaintenance.asStateFlow()
    private val _recoveryFailure = MutableStateFlow<String?>(null)
    val recoveryFailure = _recoveryFailure.asStateFlow()
    fun reportRecoveryFailure(message: String?) { _recoveryFailure.value = message }
    private enum class Mode { SHARED, EXCLUSIVE }

    private class LockContextElement(
        val lock: DatabaseMaintenanceLock,
        val mode: Mode,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<LockContextElement>
    }

    private val stateMonitor = Any()
    private var activeReaders = 0
    private var activeWriter = false
    private val waitQueue = ArrayDeque<Waiter>()

    private class Waiter(
        val mode: Mode,
        val gate: CompletableDeferred<Unit> = CompletableDeferred(),
    ) {
        var granted = false // Guarded by stateMonitor, including the gap before gate.complete().
    }

    suspend fun <T> withSharedAccess(block: suspend () -> T): T {
        val held = coroutineContext[LockContextElement]
        if (held != null && held.lock === this) {
            // Reentrant (SHARED -> SHARED or EXCLUSIVE -> SHARED)
            return block()
        }
        acquireShared()
        return try {
            withContext(LockContextElement(this, Mode.SHARED)) {
                block()
            }
        } finally {
            releaseShared()
        }
    }

    suspend fun <T> withExclusiveMaintenance(block: suspend () -> T): T {
        val held = coroutineContext[LockContextElement]
        if (held != null && held.lock === this) {
            if (held.mode == Mode.EXCLUSIVE) {
                return block()
            }
            error("Cannot upgrade SHARED database access to EXCLUSIVE maintenance on the same coroutine.")
        }
        acquireExclusive()
        _inMaintenance.value = true
        return try {
            withContext(LockContextElement(this, Mode.EXCLUSIVE)) {
                block()
            }
        } finally {
            _inMaintenance.value = false
            releaseExclusive()
        }
    }

    private suspend fun acquireShared() {
        val waiter: Waiter? = synchronized(stateMonitor) {
            val hasWaitingWriter = waitQueue.any { it.mode == Mode.EXCLUSIVE }
            if (!activeWriter && !hasWaitingWriter) {
                activeReaders++
                null
            } else {
                Waiter(Mode.SHARED).also { waitQueue.addLast(it) }
            }
        }
        if (waiter != null) {
            try {
                waiter.gate.await()
            } catch (cancelled: Throwable) {
                cancelWaiter(waiter)
                throw cancelled
            }
        }
    }

    private fun releaseShared() {
        val toResume = mutableListOf<CompletableDeferred<Unit>>()
        synchronized(stateMonitor) {
            check(activeReaders > 0) { "releaseShared called with activeReaders=$activeReaders" }
            activeReaders--
            drainWaitersLocked(toResume)
        }
        toResume.forEach { it.complete(Unit) }
    }

    private suspend fun acquireExclusive() {
        val waiter: Waiter? = synchronized(stateMonitor) {
            if (!activeWriter && activeReaders == 0 && waitQueue.isEmpty()) {
                activeWriter = true
                null
            } else {
                Waiter(Mode.EXCLUSIVE).also { waitQueue.addLast(it) }
            }
        }
        if (waiter != null) {
            try {
                waiter.gate.await()
            } catch (cancelled: Throwable) {
                cancelWaiter(waiter)
                throw cancelled
            }
        }
    }

    private fun releaseExclusive() {
        val toResume = mutableListOf<CompletableDeferred<Unit>>()
        synchronized(stateMonitor) {
            check(activeWriter) { "releaseExclusive called without active writer" }
            activeWriter = false
            drainWaitersLocked(toResume)
        }
        toResume.forEach { it.complete(Unit) }
    }

    private fun cancelWaiter(waiter: Waiter) {
        val toResume = mutableListOf<CompletableDeferred<Unit>>()
        synchronized(stateMonitor) {
            val removed = waitQueue.remove(waiter)
            if (!removed && waiter.granted) {
                waiter.granted = false
                if (waiter.mode == Mode.SHARED) {
                    activeReaders--
                } else {
                    activeWriter = false
                }
            }
            drainWaitersLocked(toResume)
        }
        toResume.forEach { it.complete(Unit) }
    }

    private fun drainWaitersLocked(toResume: MutableList<CompletableDeferred<Unit>>) {
        if (activeWriter) return
        val first = waitQueue.firstOrNull() ?: return
        if (first.mode == Mode.EXCLUSIVE) {
            if (activeReaders == 0) {
                waitQueue.removeFirst()
                first.granted = true
                activeWriter = true
                toResume.add(first.gate)
            }
        } else {
            while (waitQueue.firstOrNull()?.mode == Mode.SHARED) {
                val next = waitQueue.removeFirst()
                next.granted = true
                activeReaders++
                toResume.add(next.gate)
            }
        }
    }
}
