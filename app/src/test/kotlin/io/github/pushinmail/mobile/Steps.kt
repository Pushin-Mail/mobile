package io.github.pushinmail.mobile

import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

private const val PATIENCE_MS = 150L

class ProcessStopped : Error("Synthetic process stop")

class Steps(private val chosen: Int) {
    private var seen = 0
    private var onChosen: (() -> Unit)? = null
    private var isStopping = false
    @Volatile
    private var other: Thread? = null
    @Volatile
    private var otherError: Throwable? = null

    @get:Synchronized
    var wasReached = false
        private set

    fun overlapWith(work: suspend () -> Unit) = arm {
        other = thread {
            otherError = runCatching { runBlocking { work() } }.exceptionOrNull()
        }.also { it.join(PATIENCE_MS) }
    }

    fun stopProcess() {
        isStopping = true
        arm { throw ProcessStopped() }
    }

    fun reach() {
        val action = synchronized(this) {
            val armed = onChosen ?: return
            val step = seen++
            if (step < chosen) return
            wasReached = true
            if (!isStopping) onChosen = null
            armed
        }
        action()
    }

    fun finish() {
        synchronized(this) { onChosen = null }
        other?.join()
        otherError?.let { throw AssertionError("The overlapping work failed", it) }
    }

    @Synchronized
    private fun arm(action: () -> Unit) {
        seen = 0
        onChosen = action
    }
}

suspend fun atEveryStep(atLeast: Int, scenario: suspend (Steps) -> Unit) {
    var step = 0
    while (true) {
        val steps = Steps(step)
        try {
            scenario(steps)
        } catch (error: Throwable) {
            throw AssertionError("At step $step: ${error.message}", error)
        }
        if (!steps.wasReached) break
        step++
    }
    check(step >= atLeast) { "Only $step steps were reached" }
}
