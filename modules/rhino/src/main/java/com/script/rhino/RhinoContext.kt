package com.script.rhino

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

class RhinoContext(factory: ContextFactory) : Context(factory) {

    var coroutineContext: CoroutineContext? = null
    var allowScriptRun = false
    var recursiveCount = 0

    private var evalStartNanos: Long = 0L
    private var pausedNanos: Long = 0L
    private var pauseStartNanos: Long = 0L
    private var pauseDepth: Int = 0
    private var cpuBudgetNanos: Long = DEFAULT_CPU_BUDGET_NANOS
    private var instructionBudget: Long = DEFAULT_INSTRUCTION_BUDGET
    private var executedInstructions: Long = 0L

    /**
     * Marks the start of a script evaluation and returns true if this call owns the top-level
     * execution budget (i.e. nested eval calls share the enclosing budget).
     */
    fun beginEvalBudget(
        cpuBudgetMs: Long = DEFAULT_CPU_BUDGET_MS,
        maxInstructions: Long = DEFAULT_INSTRUCTION_BUDGET
    ): Boolean {
        if (evalStartNanos != 0L) return false
        evalStartNanos = System.nanoTime()
        pausedNanos = 0L
        pauseStartNanos = 0L
        pauseDepth = 0
        executedInstructions = 0L
        cpuBudgetNanos = TimeUnit.MILLISECONDS.toNanos(cpuBudgetMs.coerceAtLeast(100L))
        instructionBudget = maxInstructions.coerceAtLeast(10_000L)
        return true
    }

    fun endEvalBudget(ownsBudget: Boolean) {
        if (!ownsBudget) return
        evalStartNanos = 0L
        pausedNanos = 0L
        pauseStartNanos = 0L
        pauseDepth = 0
        executedInstructions = 0L
    }

    /**
     * Pauses CPU time accounting while script execution is legitimately blocked on network I/O,
     * WebView rendering, or user verification dialogs.
     */
    inline fun <T> pauseTimeout(block: () -> T): T {
        enterPause()
        return try {
            block()
        } finally {
            exitPause()
        }
    }

    @PublishedApi
    internal fun enterPause() {
        if (evalStartNanos == 0L) return
        if (pauseDepth == 0) {
            pauseStartNanos = System.nanoTime()
        }
        pauseDepth++
    }

    @PublishedApi
    internal fun exitPause() {
        if (evalStartNanos == 0L || pauseDepth <= 0) return
        pauseDepth--
        if (pauseDepth == 0 && pauseStartNanos != 0L) {
            pausedNanos += (System.nanoTime() - pauseStartNanos).coerceAtLeast(0L)
            pauseStartNanos = 0L
        }
    }

    @Throws(RhinoInterruptError::class)
    fun ensureActive() {
        try {
            coroutineContext?.ensureActive()
        } catch (e: CancellationException) {
            throw RhinoInterruptError(e)
        }
    }

    @Throws(RhinoInterruptError::class, RhinoTimeoutError::class)
    fun onInstructionObserved(instructionCount: Int) {
        ensureActive()
        if (evalStartNanos == 0L) return
        executedInstructions += instructionCount.coerceAtLeast(0)
        if (executedInstructions > instructionBudget) {
            throw RhinoTimeoutError("Script exceeded instruction budget ($instructionBudget).")
        }
        val now = System.nanoTime()
        val currentPause = if (pauseDepth > 0 && pauseStartNanos != 0L) {
            (now - pauseStartNanos).coerceAtLeast(0L)
        } else {
            0L
        }
        val activeNanos = (now - evalStartNanos - pausedNanos - currentPause).coerceAtLeast(0L)
        if (activeNanos > cpuBudgetNanos) {
            throw RhinoTimeoutError(
                "Script CPU execution exceeded ${TimeUnit.NANOSECONDS.toMillis(cpuBudgetNanos)} ms."
            )
        }
    }

    @Throws(RhinoRecursionError::class)
    fun checkRecursive() {
        if (recursiveCount >= 10) {
            throw RhinoRecursionError()
        }
    }

    companion object {
        const val DEFAULT_CPU_BUDGET_MS = 30_000L
        private val DEFAULT_CPU_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(DEFAULT_CPU_BUDGET_MS)
        const val DEFAULT_INSTRUCTION_BUDGET = 50_000_000L
    }

}
