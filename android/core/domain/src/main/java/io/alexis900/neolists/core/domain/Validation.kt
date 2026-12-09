package io.alexis900.neolists.core.domain

import java.net.URI

object Validation {
    fun normalizeServerUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Server URL is required"))
        }
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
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
        val host = runCatching { URI(normalized).host }.getOrNull()
        if (host.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Enter a valid server URL"))
        }
        return Result.success(normalized)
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
