package io.alexis900.neolists.core.network

import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources

/**
 * Server-sent events for near-instant sync while the app is open. The shared
 * OkHttp client adds the bearer token and rewrites the placeholder host/path to
 * the configured server, including reverse-proxy subpaths.
 */
@Singleton
class SyncEventsClient @Inject constructor(
    private val client: okhttp3.OkHttpClient
) {
    fun events(): Flow<Unit> = callbackFlow {
        val request = Request.Builder()
            .url("http://10.0.1.10:8080/v1/sync/events")
            .build()
        val source = EventSources.createFactory(client).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    trySend(Unit)
                }

                override fun onFailure(
                    eventSource: EventSource,
                    throwable: Throwable?,
                    response: Response?
                ) {
                    close(throwable ?: IOException("sync events closed"))
                }

                override fun onClosed(eventSource: EventSource) {
                    close()
                }
            }
        )
        awaitClose { source.cancel() }
    }
}
