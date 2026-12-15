package io.alexis900.neolists.core.network

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.alexis900.neolists.core.auth.SessionStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class DynamicBaseUrlInterceptor @Inject constructor() : Interceptor {
    @Volatile
    private var overrideBaseUrl: String? = null

    fun setBaseUrl(url: String?) {
        overrideBaseUrl = url
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val targetBase = overrideBaseUrl?.toHttpUrlOrNull()
        if (targetBase == null) {
            return chain.proceed(original)
        }
        // Keep reverse-proxy subpaths such as https://host/neolist/.
        val basePath = targetBase.encodedPath.trimEnd('/')
        val rebuilt = original.url.newBuilder()
            .scheme(targetBase.scheme)
            .host(targetBase.host)
            .port(targetBase.port)
            .encodedPath(
                if (basePath.isEmpty()) {
                    original.url.encodedPath
                } else {
                    "$basePath${original.url.encodedPath}"
                }
            )
            .build()
        return chain.proceed(original.newBuilder().url(rebuilt).build())
    }
}

@Singleton
class AuthHeaderInterceptor @Inject constructor(
    private val sessionStore: SessionStore,
    private val dynamicBaseUrl: DynamicBaseUrlInterceptor,
    private val userCaTrust: UserCaTrust
) : Interceptor {
    private fun isPublicPath(path: String): Boolean =
        path.endsWith("/v1/auth/login") ||
            path.endsWith("/v1/auth/register") ||
            path.endsWith("/v1/auth/refresh") ||
            path.endsWith("/v1/meta") ||
            path.endsWith("/v1/auth/neoid/config") ||
            path.endsWith("/v1/auth/neoid/exchange")

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val path = req.url.encodedPath
        // Apply the persisted user-CA preference on every request (including
        // public ones) so an app restart/update does not leave it at false.
        userCaTrust.setEnabled(runBlocking { sessionStore.getTrustUserCAs() })
        if (isPublicPath(path)) {
            // Public calls (server discovery, login, OIDC) must not inherit the
            // previous session's URL or credentials.
            return chain.proceed(req)
        }

        val session = runBlocking { sessionStore.getStoredSession() }
        if (session != null && !session.isExpired) {
            dynamicBaseUrl.setBaseUrl(session.serverUrl)
            val authed = req.newBuilder()
                .header("Authorization", "Bearer ${session.accessToken}")
                .build()
            return chain.proceed(authed)
        }
        return chain.proceed(req)
    }
}

@Singleton
class TokenAuthenticator @Inject constructor(
    private val sessionStore: SessionStore,
    private val apiProvider: Provider<NeoListApi>,
    private val dynamicBaseUrl: DynamicBaseUrlInterceptor
) : Authenticator {
    private val refreshMutex = Mutex()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null
        val failedAuth = response.request.header("Authorization") ?: return null

        return runBlocking {
            refreshMutex.withLock {
                val current = sessionStore.getStoredSession() ?: return@withLock null
                val currentHeader = "Bearer ${current.accessToken}"
                if (currentHeader != failedAuth && !current.isExpired) {
                    return@withLock response.request.newBuilder()
                        .header("Authorization", currentHeader)
                        .build()
                }
                dynamicBaseUrl.setBaseUrl(current.serverUrl)
                val refreshed = runCatching {
                    apiProvider.get().refresh(
                        RefreshRequestDto(
                            refreshToken = current.refreshToken,
                            deviceId = current.deviceId
                        )
                    )
                }
                refreshed.fold(
                    onSuccess = { tokens ->
                        sessionStore.updateTokens(tokens.accessToken, tokens.refreshToken)
                        response.request.newBuilder()
                            .header("Authorization", "Bearer ${tokens.accessToken}")
                            .build()
                    },
                    onFailure = {
                        sessionStore.markSessionExpired()
                        null
                    }
                )
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideHttpCache(@ApplicationContext context: Context): Cache =
        Cache(File(context.cacheDir, "http"), 16L * 1024 * 1024)

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        dynamicBaseUrl: DynamicBaseUrlInterceptor,
        authInterceptor: AuthHeaderInterceptor,
        authenticator: TokenAuthenticator,
        cache: Cache,
        userCaTrust: UserCaTrust
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .cache(cache)
            .sslSocketFactory(userCaTrust.socketFactory, userCaTrust.trustManager)
            .addInterceptor(authInterceptor)
            .addInterceptor(dynamicBaseUrl)
            .authenticator(authenticator)
        if (BuildConfig.DEBUG) {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("Authorization")
            }
            builder.addInterceptor(logging)
        }
        return builder.build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient, json: Json): Retrofit =
        Retrofit.Builder()
            .baseUrl("https://localhost/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

    @Provides
    @Singleton
    fun provideNeoListApi(retrofit: Retrofit): NeoListApi =
        retrofit.create(NeoListApi::class.java)
}
