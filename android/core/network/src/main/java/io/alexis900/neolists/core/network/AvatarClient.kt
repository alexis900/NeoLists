package io.alexis900.neolists.core.network

import android.os.SystemClock
import android.util.LruCache
import okhttp3.ResponseBody
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches the profile images the server proxies from NeoID.
 *
 * The bytes are kept in memory because the avatar composables ask for the same
 * picture every time their row is composed again while scrolling, and the
 * server re-downloads the image from NeoID on every request.
 *
 * Entries expire: NeoID keeps a stable URL per identity and replaces the bytes
 * behind it, so a cached picture would otherwise hide a new photo until the app
 * is restarted.
 */
@Singleton
class AvatarClient @Inject constructor(
    private val api: NeoListApi
) {
    private val cache = object : LruCache<String, Entry>(MAX_CACHED_BYTES) {
        override fun sizeOf(key: String, value: Entry): Int = value.bytes.size
    }

    /** Image bytes of the signed-in account, or null when it has no picture. */
    suspend fun load(): ByteArray? = cached(SELF_KEY) { api.avatar() }

    /** Image bytes of a workspace member, or null when it has no picture. */
    suspend fun loadMember(workspaceId: String, userId: String): ByteArray? =
        cached("$workspaceId/$userId") { api.memberAvatar(workspaceId, userId) }

    /** Drops every cached picture; call it when the session identity changes. */
    fun clear() {
        cache.evictAll()
    }

    private suspend fun cached(key: String, fetch: suspend () -> ResponseBody): ByteArray? {
        val now = SystemClock.elapsedRealtime()
        cache.get(key)?.let { entry ->
            if (now - entry.storedAtMillis < TTL_MILLIS) return entry.bytes
            cache.remove(key)
        }

        val body = try {
            fetch()
        } catch (error: HttpException) {
            if (error.code() == 404) return null
            throw error
        }
        val bytes = body.bytes()
        if (bytes.isNotEmpty()) {
            cache.put(key, Entry(bytes, SystemClock.elapsedRealtime()))
        }
        return bytes
    }

    private class Entry(val bytes: ByteArray, val storedAtMillis: Long)

    private companion object {
        const val SELF_KEY = "self"
        const val MAX_CACHED_BYTES = 8 * 1024 * 1024
        const val TTL_MILLIS = 5 * 60 * 1000L
    }
}
