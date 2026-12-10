package io.alexis900.neolists.core.network

import okhttp3.Cache
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the on-disk HTTP cache. Avatar responses are cached per URL with
 * `Cache-Control: private`, so the cache must be dropped when the session
 * identity changes or another account could see the previous user's picture.
 */
@Singleton
class HttpCache @Inject constructor(
    private val cache: Cache
) {
    fun clear() {
        cache.evictAll()
    }
}
