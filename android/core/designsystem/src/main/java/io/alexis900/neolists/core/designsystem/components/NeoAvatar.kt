package io.alexis900.neolists.core.designsystem.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.alexis900.neolists.core.model.WorkspaceMember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colour keys shared with the backend; the same palette labels use. */
val AVATAR_COLOR_KEYS = listOf(
    "emerald", "blue", "violet", "amber", "rose", "slate", "teal", "orange"
)

/** Colour the backend writes when nobody has picked one yet. */
private const val DEFAULT_COLOR_KEY = "emerald"

/**
 * Solid palette colour for an avatar. Text on top is always white, so every
 * entry stays above 4.5:1 contrast.
 */
fun avatarColor(key: String): Color = when (key) {
    "blue" -> Color(0xFF2563EB)
    "violet" -> Color(0xFF7C3AED)
    "amber" -> Color(0xFFB45309)
    "rose" -> Color(0xFFBE123C)
    "slate" -> Color(0xFF475569)
    "teal" -> Color(0xFF0F766E)
    "orange" -> Color(0xFFC2410C)
    else -> Color(0xFF176B58)
}

/**
 * Honours the colour stored on the account once it is a real choice, and
 * otherwise derives a stable colour from the user id so two members never look
 * the same by accident.
 */
fun avatarColorKey(preferred: String?, seed: String): String {
    val normalized = preferred?.trim()?.lowercase()
    if (normalized != null && normalized != DEFAULT_COLOR_KEY && normalized in AVATAR_COLOR_KEYS) {
        return normalized
    }
    return AVATAR_COLOR_KEYS[seed.hashCode().mod(AVATAR_COLOR_KEYS.size)]
}

/** First letter of the first two words, keeping surrogate pairs (emoji) intact. */
fun avatarInitials(displayName: String): String {
    val words = displayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return "?"
    val picked = if (words.size == 1) words else words.take(2)
    return picked.mapNotNull(::firstCodePoint).joinToString("").uppercase().ifEmpty { "?" }
}

private fun firstCodePoint(word: String): String? {
    if (word.isEmpty()) return null
    return word.substring(0, word.offsetByCodePoints(0, 1))
}

/**
 * Circular avatar: the NeoID picture the server proxies, or coloured initials
 * while it loads and when the account has no image. Pass the member name as
 * [contentDescription] only when the name is not already visible next to it.
 */
@Composable
fun NeoAvatar(
    displayName: String,
    modifier: Modifier = Modifier,
    image: ImageBitmap? = null,
    seed: String = displayName,
    colorKey: String? = null,
    size: Dp = 32.dp,
    ringColor: Color? = null,
    contentDescription: String? = null
) {
    val background = avatarColor(avatarColorKey(colorKey, seed))
    val initials = remember(displayName) { avatarInitials(displayName) }
    val fontSize = (size.value * 0.36f).coerceIn(10f, 26f).sp
    val shape = CircleShape
    val description = contentDescription

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(background)
            .then(if (ringColor != null) Modifier.border(2.dp, ringColor, shape) else Modifier)
            .then(
                if (description != null) {
                    Modifier.semantics { this.contentDescription = description }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            color = Color.White,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        if (image != null) {
            // Fade the picture in so the avatar does not pop from initials to photo.
            var visible by remember(image) { mutableStateOf(false) }
            LaunchedEffect(image) { visible = true }
            val alpha by animateFloatAsState(
                targetValue = if (visible) 1f else 0f,
                animationSpec = tween(durationMillis = 160),
                label = "avatarImage"
            )
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .alpha(alpha)
            )
        }
    }
}

/** Avatar of the signed-in account, decoded from the bytes the server proxies. */
@Composable
fun ProfileAvatar(
    bytes: ByteArray?,
    displayName: String,
    seed: String,
    colorKey: String? = null,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier
) {
    NeoAvatar(
        displayName = displayName,
        modifier = modifier,
        image = rememberAvatarImage(bytes, size),
        seed = seed,
        colorKey = colorKey,
        size = size
    )
}

/**
 * Member avatar that loads the server-proxied picture once per member and falls
 * back to initials. [ringColor] separates overlapping avatars in a stack.
 */
@Composable
fun MemberAvatar(
    workspaceId: String,
    member: WorkspaceMember,
    loadAvatar: suspend (String, String) -> ByteArray?,
    size: Dp = 28.dp,
    ringColor: Color? = null,
    contentDescription: String? = null
) {
    var bytes by remember(workspaceId, member.userId) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(workspaceId, member.userId, member.hasAvatar) {
        bytes = if (member.hasAvatar) loadAvatar(workspaceId, member.userId) else null
    }
    NeoAvatar(
        displayName = member.displayName,
        image = rememberAvatarImage(bytes, size),
        seed = member.userId,
        colorKey = member.avatarColor,
        size = size,
        ringColor = ringColor,
        contentDescription = contentDescription
    )
}

/**
 * Decodes the picture at roughly the size it is painted, off the main thread,
 * and keeps decoded frames in a small process-wide cache so scrolling does not
 * decode the same member again.
 */
@Composable
fun rememberAvatarImage(bytes: ByteArray?, size: Dp): ImageBitmap? {
    val density = LocalDensity.current
    val targetPx = remember(density, size) { with(density) { size.roundToPx() } }
    val key = remember(bytes, targetPx) {
        bytes?.let { "${it.contentHashCode()}:$targetPx" }
    }

    return produceState(
        initialValue = key?.let(AvatarImageCache::get),
        key1 = key,
        key2 = bytes,
        key3 = targetPx
    ) {
        if (bytes == null || key == null) {
            value = null
            return@produceState
        }
        AvatarImageCache.get(key)?.let {
            value = it
            return@produceState
        }
        val decoded = withContext(Dispatchers.Default) { decodeAvatar(bytes, targetPx) }
        if (decoded != null) AvatarImageCache.put(key, decoded)
        value = decoded
    }.value
}

private object AvatarImageCache {
    private val cache = LruCache<String, ImageBitmap>(64)

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, value: ImageBitmap) {
        cache.put(key, value)
    }
}

private fun decodeAvatar(bytes: ByteArray, targetPx: Int): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        null
    } else {
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }
} catch (error: RuntimeException) {
    // Malformed image or out of memory: fall back to the initials.
    null
}

private fun sampleSize(width: Int, height: Int, targetPx: Int): Int {
    if (targetPx <= 0) return 1
    val shortestSide = minOf(width, height)
    var sample = 1
    while (shortestSide / (sample * 2) >= targetPx) {
        sample *= 2
    }
    return sample
}
