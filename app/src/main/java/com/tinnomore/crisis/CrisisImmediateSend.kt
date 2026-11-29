package com.tinnomore.crisis

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Try the existing durable worker immediately, then wait only for THIS event's acknowledgement.
 * A network connection or HTTP 200 is not proof of receipt. Timeout never cancels the outbox job.
 */
internal class CrisisImmediateSend(
    private val repository: CrisisRepository,
    private val enqueue: (Long) -> Unit,
    private val connected: () -> Boolean,
    private val timeoutMs: Long=10_000
) {
    constructor(context: Context,repository: CrisisRepository): this(repository,
        { pid -> CrisisSyncWorker.enqueue(context,pid,now=true) },
        { context.getSystemService(ConnectivityManager::class.java).activeNetwork!=null })

    suspend fun attempt(pid: Long,eventId: String) {
        enqueue(pid)
        if(!connected()) return
        withTimeoutOrNull(timeoutMs) {
            repository.dao.watchEvent(pid,eventId).first { it!=null && ((it.synced && !it.feedbackPending) || it.error!=null) }
        }
    }
}
