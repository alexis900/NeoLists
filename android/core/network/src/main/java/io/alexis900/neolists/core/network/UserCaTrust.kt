package io.alexis900.neolists.core.network

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Runtime switch for trusting user-installed CA certificates. Release builds
 * only trust the system store by default; the server setup screen can enable
 * user CAs for self-hosted deployments with an internal CA.
 */
@Singleton
class UserCaTrust @Inject constructor(
    @Suppress("UNUSED_PARAMETER") @ApplicationContext context: Context
) {
    @Volatile
    private var enabled = false

    private val systemOnly: X509TrustManager by lazy { buildManager(includeUser = false) }
    private val withUserCas: X509TrustManager by lazy {
        runCatching { buildManager(includeUser = true) }.getOrElse { systemOnly }
    }

    val trustManager: X509TrustManager = object : X509TrustManager {
        private fun current(): X509TrustManager = if (enabled) withUserCas else systemOnly

        override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
            current().checkClientTrusted(chain, authType)
        }

        override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
            current().checkServerTrusted(chain, authType)
        }

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> =
            current().acceptedIssuers
    }

    val socketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), SecureRandom())
    }.socketFactory

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    private fun buildManager(includeUser: Boolean): X509TrustManager {
        // AndroidCAStore holds both "system:*" and "user:*" CAs; copy only the
        // selected anchors into a private KeyStore so the two modes are strict.
        val anchors = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val selected = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        val aliases = anchors.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            if (!includeUser && !alias.startsWith("system:")) continue
            val certificate = anchors.getCertificate(alias) ?: continue
            selected.setCertificateEntry(alias, certificate)
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(selected)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }
}
