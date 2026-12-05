package io.github.lumine.melux.source.script

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

/**
 * One QuickJS runtime per operation. No host objects, timers, modules or network bindings are
 * defined, so a plugin can only reach the host through the JSON request protocol.
 */
internal class SourceIsolate private constructor() : AutoCloseable {
    companion object {
        private val slots = Semaphore(4)

        suspend fun <T> withIsolate(block: suspend (SourceIsolate) -> T): T =
            slots.withPermit { SourceIsolate().use { block(it) } }
    }

    private val quickJs = QuickJs.create(Dispatchers.IO).apply {
        memoryLimit = ScriptRuntime.MAX_HEAP_BYTES
        maxStackSize = ScriptRuntime.MAX_STACK_BYTES
        evaluationTimeoutMillis = ScriptRuntime.EVALUATION_TIMEOUT_MS
    }

    suspend fun evaluate(code: String, filename: String, resultLimitBytes: Int): String {
        val result = try {
            withTimeout(ScriptRuntime.EVALUATION_TIMEOUT_MS) {
                quickJs.evaluate<String>(code, filename)
            }
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            quickJs.interruptEvaluation()
            throw SourceEvaluationTimeoutException()
        } catch (error: QuickJsInterruptedException) {
            throw SourceEvaluationTimeoutException()
        } catch (error: QuickJsException) {
            if (error.message?.contains("InternalError: out of memory") == true) {
                throw SourceException(SourceErrorCode.PLUGIN, "Source heap limit exceeded")
            }
            throw SourceEvaluationFailedException(error)
        }
        if (result.toByteArray(Charsets.UTF_8).size > resultLimitBytes) throw SourceResultTooLargeException()
        return result
    }

    override fun close() {
        quickJs.close()
    }
}

internal class SourceEvaluationFailedException(cause: Throwable) : Exception("Source evaluation failed", cause)

internal class SourceEvaluationTimeoutException : Exception("Source evaluation timed out")

internal class SourceResultTooLargeException : Exception("Source result exceeded its limit")
