package com.pocketdigicam.render

import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch

/** A single thread that owns the EGL context. All GL work is posted here. */
class GlThread(name: String) {
    private val thread = HandlerThread(name).apply { start() }
    val handler = Handler(thread.looper)

    fun post(block: () -> Unit) {
        handler.post(block)
    }

    /** Runs [block] on the GL thread and waits for its result. Rethrows any exception. */
    fun <T> runSync(block: () -> T): T {
        if (Thread.currentThread() === thread.looper.thread) return block()
        check(thread.isAlive) { "GL thread has stopped" }
        val latch = CountDownLatch(1)
        var result: T? = null
        var error: Throwable? = null
        handler.post {
            try {
                result = block()
            } catch (t: Throwable) {
                error = t
            } finally {
                latch.countDown()
            }
        }
        latch.await()
        error?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    fun quit() {
        thread.quitSafely()
    }
}
