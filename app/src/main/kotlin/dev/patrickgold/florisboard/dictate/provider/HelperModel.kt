package dev.patrickgold.florisboard.dictate.provider

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * One model beside the recognizer that is loaded when it is first needed and goes again when nobody has used it
 * for a while, like the recognizer itself. One caller at a time; freeing it waits for that one to finish.
 */
internal class HelperModel<T : Closeable>(private val load: () -> T) {
    private var model: T? = null
    private var idle: ScheduledFuture<*>? = null

    init {
        all += this
    }

    @Synchronized
    fun <R> use(block: (T) -> R): R {
        idle?.cancel(false)
        val loaded = model ?: load().also { model = it }
        try {
            return block(loaded)
        } finally {
            if (idleUnloadMillis > 0) idle = scheduler.schedule(::unload, idleUnloadMillis, TimeUnit.MILLISECONDS)
        }
    }

    @Synchronized
    fun unload() {
        idle?.cancel(false)
        model?.close()
        model = null
    }

    companion object {
        @Volatile
        var idleUnloadMillis = 0L
        private val all = java.util.concurrent.CopyOnWriteArrayList<HelperModel<*>>()
        private val scheduler = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "helper-model-unload").apply { isDaemon = true }
        }

        /** Off the caller's thread, which is the main one when memory runs low. */
        fun unloadAll() = all.forEach { scheduler.execute(it::unload) }
    }
}
