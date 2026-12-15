package io.alexis900.neolists.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Centered empty state with a warm inbox-tray illustration, like the Inbox
 * reference: bold title followed by a short, readable explanation.
 */
@Composable
fun NeoEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        NeoEmptyIllustration(Modifier.size(196.dp, 144.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun NeoEmptyIllustration(modifier: Modifier = Modifier) {
    val backdrop = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val leaf = Color(0xFF3F7D5A)
    val trayFront = Color(0xFFF7C95C)
    val trayTop = Color(0xFFF3B445)
    val trayDark = Color(0xFFD9962A)
    val sparkle = Color(0xFFF6B83B)
    val slot = MaterialTheme.colorScheme.background

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Soft pool behind the tray.
        drawOval(
            color = backdrop,
            topLeft = Offset(w * 0.12f, h * 0.08f),
            size = Size(w * 0.76f, h * 0.52f)
        )
        drawOval(
            color = backdrop.copy(alpha = 0.7f),
            topLeft = Offset(w * 0.28f, h * 0.02f),
            size = Size(w * 0.52f, h * 0.42f)
        )

        // Leaves on both sides.
        rotate(degrees = -28f, pivot = Offset(w * 0.17f, h * 0.68f)) {
            drawOval(
                color = leaf.copy(alpha = 0.75f),
                topLeft = Offset(w * 0.05f, h * 0.58f),
                size = Size(w * 0.25f, h * 0.11f)
            )
        }
        rotate(degrees = 24f, pivot = Offset(w * 0.22f, h * 0.82f)) {
            drawOval(
                color = leaf.copy(alpha = 0.55f),
                topLeft = Offset(w * 0.10f, h * 0.77f),
                size = Size(w * 0.21f, h * 0.09f)
            )
        }
        rotate(degrees = 30f, pivot = Offset(w * 0.82f, h * 0.62f)) {
            drawOval(
                color = leaf.copy(alpha = 0.75f),
                topLeft = Offset(w * 0.70f, h * 0.53f),
                size = Size(w * 0.25f, h * 0.11f)
            )
        }
        rotate(degrees = -22f, pivot = Offset(w * 0.78f, h * 0.8f)) {
            drawOval(
                color = leaf.copy(alpha = 0.55f),
                topLeft = Offset(w * 0.68f, h * 0.75f),
                size = Size(w * 0.22f, h * 0.09f)
            )
        }

        // Sparkles around the box.
        drawSparkle(sparkle, Offset(w * 0.80f, h * 0.22f), w * 0.075f)
        drawSparkle(Color(0xFFF9D778), Offset(w * 0.19f, h * 0.40f), w * 0.045f)
        drawSparkle(Color(0xFFF4A83A), Offset(w * 0.78f, h * 0.47f), w * 0.032f)

        // Tray body and its back rim.
        val left = w * 0.20f
        val top = h * 0.44f
        val boxWidth = w * 0.60f
        val boxHeight = h * 0.38f
        val corner = CornerRadius(w * 0.055f, w * 0.055f)

        drawRoundRect(
            color = trayDark,
            topLeft = Offset(left, top + boxHeight * 0.12f),
            size = Size(boxWidth, boxHeight * 0.88f),
            cornerRadius = corner
        )
        drawRoundRect(
            color = trayTop,
            topLeft = Offset(left, top),
            size = Size(boxWidth, boxHeight * 0.62f),
            cornerRadius = corner
        )
        // Dark slot inside the open top.
        drawRoundRect(
            color = slot,
            topLeft = Offset(left + w * 0.10f, top - h * 0.05f),
            size = Size(boxWidth * 0.40f, h * 0.08f),
            cornerRadius = CornerRadius(w * 0.035f, w * 0.035f)
        )
        // Front flap with a centred notch.
        val front = Path().apply {
            moveTo(left, top + boxHeight * 0.42f)
            lineTo(left + w * 0.12f, top + boxHeight * 0.42f)
            cubicTo(
                left + w * 0.17f,
                top + boxHeight * 0.42f,
                left + w * 0.18f,
                top + boxHeight * 0.62f,
                left + w * 0.23f,
                top + boxHeight * 0.62f
            )
            lineTo(left + boxWidth - w * 0.23f, top + boxHeight * 0.62f)
            cubicTo(
                left + boxWidth - w * 0.18f,
                top + boxHeight * 0.62f,
                left + boxWidth - w * 0.17f,
                top + boxHeight * 0.42f,
                left + boxWidth - w * 0.12f,
                top + boxHeight * 0.42f
            )
            lineTo(left + boxWidth, top + boxHeight * 0.42f)
            lineTo(left + boxWidth, top + boxHeight * 0.94f)
            quadraticTo(
                left + boxWidth,
                top + boxHeight,
                left + boxWidth - w * 0.05f,
                top + boxHeight
            )
            lineTo(left + w * 0.05f, top + boxHeight)
            quadraticTo(left, top + boxHeight, left, top + boxHeight * 0.94f)
            close()
        }
        drawPath(front, trayFront)
        drawPath(
            front,
            trayDark.copy(alpha = 0.35f),
            style = Stroke(width = w * 0.006f)
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSparkle(
    color: Color,
    center: Offset,
    radius: Float
) {
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        quadraticTo(center.x + radius * 0.16f, center.y - radius * 0.16f, center.x + radius, center.y)
        quadraticTo(center.x + radius * 0.16f, center.y + radius * 0.16f, center.x, center.y + radius)
        quadraticTo(center.x - radius * 0.16f, center.y + radius * 0.16f, center.x - radius, center.y)
        quadraticTo(center.x - radius * 0.16f, center.y - radius * 0.16f, center.x, center.y - radius)
        close()
    }
    drawPath(path, color)
}
