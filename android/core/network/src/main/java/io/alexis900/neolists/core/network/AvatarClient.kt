package io.alexis900.neolists.core.network

import javax.inject.Inject
import javax.inject.Singleton

/** Fetches the profile image the server proxies from NeoID. */
@Singleton
class AvatarClient @Inject constructor(
    private val api: NeoListApi
) {
    /** Image bytes, or null when the account has no profile image. */
    suspend fun load(): ByteArray? =
        try {
            api.avatar().bytes()
        } catch (error: retrofit2.HttpException) {
            if (error.code() == 404) null else throw error
        }
}
