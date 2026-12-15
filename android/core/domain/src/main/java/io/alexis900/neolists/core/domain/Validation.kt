package io.alexis900.neolists.core.domain

import java.net.URI

object Validation {
    fun normalizeServerUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            return Result.failure(IllegalArgumentException("Enter a valid server URL"))
        }
        val lower = trimmed.lowercase()
        if (lower.contains("://") && !lower.startsWith("http://") && !lower.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("Only http and https URLs are supported"))
        }
        val withScheme = if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else {
            val host = trimmed.substringBefore('/').substringBefore(':')
            val scheme = if (isLocalHost(host)) "http" else "https"
            "$scheme://$trimmed"
        }
        // The app appends v1/... to every call; accept a pasted version suffix.
        val base = withScheme
            .trimEnd('/')
            .removeSuffix("/v1")
            .removeSuffix("/api/v1")
        val normalized = "${base.trimEnd('/')}/"
        val uri = runCatching { java.net.URI(normalized) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid server URL"))
        val scheme = uri.scheme?.lowercase()
        val host = uri.host
        if ((scheme != "http" && scheme != "https") ||
            host.isNullOrBlank() ||
            !uri.userInfo.isNullOrEmpty() ||
            uri.rawQuery != null ||
            uri.rawFragment != null
        ) {
            return Result.failure(IllegalArgumentException("Enter a valid server URL"))
        }
        if (scheme == "http" && !isLocalHost(host)) {
            return Result.failure(IllegalArgumentException("HTTPS is required for non-local servers"))
        }
        return Result.success(normalized)
    }

    /** Checks that `/v1/meta` really comes from a compatible NeoList server. */
    fun isValidServerMeta(service: String, version: String, maxSyncBatchSize: Int): Boolean =
        service == "neolist-server" &&
            version.isNotBlank() &&
            maxSyncBatchSize in 1..1000

    fun validateTaskLocation(raw: String): Result<String?> {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty()) {
            Result.success(null)
        } else if (trimmed.length > 200 || trimmed.any { it.isISOControl() }) {
            Result.failure(IllegalArgumentException("Location must be at most 200 characters"))
        } else {
            Result.success(trimmed)
        }
    }

    fun validateTaskAttachment(raw: String): Result<String?> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.success(null)
        val validScheme = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        if (!validScheme || trimmed.length > 2048 ||
            trimmed.any { it.isISOControl() || it.isWhitespace() }
        ) {
            return Result.failure(IllegalArgumentException("Attachment must be an http(s) URL"))
        }
        return Result.success(trimmed)
    }

    /** NeoID issuer must be an absolute HTTPS URL without credentials or query tricks. */
    fun normalizeNeoIdIssuer(raw: String): Result<String> {
        val trimmed = raw.trim()
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid NeoID issuer"))
        if (uri.scheme?.lowercase() != "https" ||
            uri.host.isNullOrBlank() ||
            !uri.userInfo.isNullOrEmpty() ||
            uri.rawQuery != null ||
            uri.rawFragment != null
        ) {
            return Result.failure(IllegalArgumentException("Invalid NeoID issuer"))
        }
        return Result.success(trimmed.trimEnd('/'))
    }

    /** The Android OIDC callback must be a loopback HTTP URI that we can bind locally. */
    fun validateNeoIdRedirectUri(raw: String): Result<java.net.URI> {
        val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid NeoID redirect URI"))
        val host = uri.host?.removePrefix("[")?.removeSuffix("]")
        val loopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
        if (uri.scheme?.lowercase() != "http" ||
            !loopback ||
            !uri.userInfo.isNullOrEmpty() ||
            uri.rawQuery != null ||
            uri.rawFragment != null ||
            uri.port <= 0 ||
            uri.path.isNullOrBlank() ||
            !uri.path.startsWith("/")
        ) {
            return Result.failure(IllegalArgumentException("Invalid NeoID redirect URI"))
        }
        return Result.success(uri)
    }

    /** Self-hosted LAN addresses default to http://; anything else requires https://. */
    private fun isLocalHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        if (host.startsWith("10.") || host.startsWith("192.168.")) return true
        return Regex("""^172\.(1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}$""").matches(host)
    }

    fun validateTaskTitle(raw: String): Result<String> {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.length > 300) {
            Result.failure(IllegalArgumentException("Task title must be 1–300 characters"))
        } else {
            Result.success(trimmed)
        }
    }

    fun validateListTitle(raw: String): Result<String> {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.length > 120) {
            Result.failure(IllegalArgumentException("List title must be 1–120 characters"))
        } else {
            Result.success(trimmed)
        }
    }

    fun validateListItemLabel(raw: String): Result<String> {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.length > 240) {
            Result.failure(IllegalArgumentException("Item label must be 1–240 characters"))
        } else {
            Result.success(trimmed)
        }
    }

    fun validateWorkspaceName(raw: String): Result<String> {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.length > 80) {
            Result.failure(IllegalArgumentException("Space name must be 1–80 characters"))
        } else {
            Result.success(trimmed)
        }
    }
}
