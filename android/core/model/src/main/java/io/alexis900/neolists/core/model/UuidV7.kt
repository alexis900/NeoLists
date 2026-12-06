package io.alexis900.neolists.core.model

import java.security.SecureRandom
import java.util.UUID

/**
 * Generates time-ordered UUIDv7 identifiers locally while offline (RFC 9562).
 */
object UuidV7 {
    private val random = SecureRandom()

    fun generate(timestampMillis: Long = System.currentTimeMillis()): String {
        val msb = (timestampMillis and 0xFFFFFFFFFFFFL shl 16) or
            0x7000L or
            (random.nextInt(0x1000).toLong() and 0x0FFFL)

        val lsbRand = random.nextLong()
        val lsb = (lsbRand and 0x3FFFFFFFFFFFFFFFL) or Long.MIN_VALUE

        return UUID(msb, lsb).toString()
    }
}
