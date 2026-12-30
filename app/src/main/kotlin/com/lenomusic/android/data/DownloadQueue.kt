package com.lenomusic.android.data

import com.lenomusic.engine.model.DownloadStatus
import com.lenomusic.engine.model.DownloadTaskItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** FIFO scheduling. A paused worker owns its slot until it has closed its output file. */
internal class DownloadQueue(
    private val scope: CoroutineScope,
    private val tasks: () -> List<DownloadTaskItem>,
    private val save: (DownloadTaskItem) -> Unit,
    private val remove: (String) -> Unit,
    private val discard: (DownloadTaskItem) -> Unit,
    private val execute: suspend (DownloadTaskItem, () -> Boolean, (DownloadTaskItem) -> Unit) -> DownloadTaskItem,
    private val onResult: (DownloadTaskItem) -> Unit
) {
    private class Attempt {
        @Volatile var stopped = false
        var discardOnExit: DownloadTaskItem? = null
    }

    private val pending = linkedMapOf<String, DownloadTaskItem>()
    private val running = mutableMapOf<String, Attempt>()
    private var limit = 0 // Wait for the persisted setting before starting any transfer.

    @Synchronized
    fun resize(workers: Int) {
        limit = workers.coerceIn(1, 16)
        pump()
    }

    @Synchronized
    fun submit(item: DownloadTaskItem) {
        if (pending.containsKey(item.taskId) || running[item.taskId]?.stopped == false) return
        save(item)
        pending[item.taskId] = item
        pump()
    }

    @Synchronized
    fun resume(id: String) {
        val item = tasks().firstOrNull { it.taskId == id } ?: return
        if (item.status != DownloadStatus.PAUSED && item.status != DownloadStatus.FAILED) return
        submit(item.copy(status = DownloadStatus.QUEUED, errorMessage = "", speedBytesPerSec = 0,
            updatedAtMs = System.currentTimeMillis()))
    }

    @Synchronized
    fun stop(id: String, cancel: Boolean, deletePartial: Boolean = false) {
        val item = tasks().firstOrNull { it.taskId == id } ?: return
        if (item.status == DownloadStatus.TAGGING || item.status == DownloadStatus.COMPLETED) return
        if (!cancel && item.status !in pausable) return
        pending.remove(id)
        val attempt = running[id]
        attempt?.stopped = true
        if (cancel) {
            remove(id)
            if (deletePartial) {
                if (attempt == null) discard(item) else attempt.discardOnExit = item
            }
        } else {
            save(item.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0, updatedAtMs = System.currentTimeMillis()))
        }
    }

    @Synchronized
    fun pauseAll() {
        tasks().filter { it.status in pausable }.forEach { stop(it.taskId, cancel = false) }
    }

    @Synchronized
    fun resumeAll() {
        tasks().sortedBy { it.createdAtMs }.forEach { resume(it.taskId) }
    }

    // Only called while holding this queue's monitor. Network and tag work run outside it.
    private fun pump() {
        while (running.size < limit) {
            val item = pending.values.firstOrNull { it.taskId !in running } ?: break
            val id = item.taskId
            pending.remove(id)
            val attempt = Attempt()
            running[id] = attempt
            scope.launch {
                var latest = item
                try {
                    if (attempt.stopped) return@launch
                    val result = try {
                        execute(item, { attempt.stopped }) { update ->
                            synchronized(this@DownloadQueue) {
                                if (attempt.stopped) throw CancellationException("Stopped download")
                                latest = update
                                if (update.status != DownloadStatus.COMPLETED && update.status != DownloadStatus.FAILED) {
                                    save(update)
                                }
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        latest.copy(status = DownloadStatus.FAILED, speedBytesPerSec = 0,
                            errorMessage = error.message ?: "下载中断，请重试", updatedAtMs = System.currentTimeMillis())
                    }
                    synchronized(this@DownloadQueue) {
                        if (!attempt.stopped) {
                            if (result.status == DownloadStatus.FAILED) save(result)
                            onResult(result)
                        }
                    }
                } finally {
                    synchronized(this@DownloadQueue) {
                        running.remove(id)
                        attempt.discardOnExit?.let(discard)
                        pump()
                    }
                }
            }
        }
    }

    companion object {
        private val pausable = setOf(DownloadStatus.QUEUED, DownloadStatus.RESOLVING, DownloadStatus.DOWNLOADING)
        fun restoredStatus(status: DownloadStatus) =
            if (status in pausable || status == DownloadStatus.TAGGING) DownloadStatus.PAUSED else status
    }
}
