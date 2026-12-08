package io.alexis900.neolists.feature.workspaces

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.alexis900.neolists.core.model.WorkspaceMember

/**
 * Circular avatar from the bytes the server proxies from NeoID. Falls back to
 * the display-name initials when the account has no image.
 */
@Composable
fun ProfileAvatar(
    bytes: ByteArray?,
    displayName: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp
) {
    val image = remember(bytes) {
        bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = modifier.size(size).clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    } else {
        val initials = displayName
            .split(' ')
            .filter { it.isNotBlank() }
            .take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .joinToString("")
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initials,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

/** Small member avatar that loads the server-proxied picture when available. */
@Composable
fun MemberAvatar(
    workspaceId: String,
    member: WorkspaceMember,
    loadAvatar: suspend (String, String) -> ByteArray?,
    size: Dp = 28.dp
) {
    var bytes by remember(workspaceId, member.userId) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(workspaceId, member.userId, member.hasAvatar) {
        if (member.hasAvatar) {
            bytes = loadAvatar(workspaceId, member.userId)
        }
    }
    ProfileAvatar(bytes = bytes, displayName = member.displayName, size = size)
}
