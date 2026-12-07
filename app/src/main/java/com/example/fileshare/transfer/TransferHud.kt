package com.example.fileshare.transfer

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fileshare.ui.theme.AppMotion
import com.example.fileshare.ui.theme.LocalTransferGlowColors
import com.example.fileshare.ui.theme.TransferStatsLargeTextStyle

private val HudShape = RoundedCornerShape(24.dp)

/**
 * The frosted "file capsule" at the centre of a transfer, in Apple's visual language:
 * a squircle glyph with an arc progress ring, a living breathing scale, and a bouncy
 * confirmation badge. The whole thing is one rounded surface with an inner highlight and
 * an outer bloom keyed to the phase colour.
 */
@Composable
fun TransferHud(
    session: TransferSession,
    progress: Float,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val glow = LocalTransferGlowColors.current
    val breath by rememberInfiniteTransition(label = "hud-breath").animateFloat(
        initialValue = 0.996f,
        targetValue = 1.006f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = AppMotion.glide),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )

    val completed = session.phase == TransferSession.Phase.COMPLETED
    val failed = session.phase == TransferSession.Phase.FAILED
    val badgeScale by animateFloatAsState(
        targetValue = if (completed || failed) 1f else 0f,
        animationSpec = AirDropStyle.pop,
        label = "badge"
    )

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = breath
                scaleY = breath
            }
            .shadow(
                elevation = 26.dp,
                shape = HudShape,
                ambientColor = accent,
                spotColor = accent
            )
            .clip(HudShape)
            .background(glow.capsuleScrim)
            .border(0.75.dp, accent.copy(alpha = 0.40f), HudShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(modifier = Modifier.size(66.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(66.dp)) {
                val stroke = 3.dp.toPx()
                val inset = stroke / 2f
                val arcSize = androidx.compose.ui.geometry.Size(
                    size.width - stroke,
                    size.height - stroke
                )
                drawArc(
                    color = accent.copy(alpha = 0.16f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                if (progress > 0.001f) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            listOf(accent, glow.waveSecondary, accent)
                        ),
                        startAngle = -90f,
                        sweepAngle = 360f * progress.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }

            FileGlyph(
                accent = accent,
                progress = progress,
                outgoing = session.outgoing,
                modifier = Modifier.size(50.dp)
            )

            if (completed || failed) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = badgeScale
                            scaleY = badgeScale
                        }
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (failed) MaterialTheme.colorScheme.error else glow.success),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.size(11.dp)) {
                        val path = Path().apply {
                            if (failed) {
                                moveTo(0f, 0f)
                                lineTo(size.width, size.height)
                                moveTo(size.width, 0f)
                                lineTo(0f, size.height)
                            } else {
                                moveTo(size.width * 0.06f, size.height * 0.55f)
                                lineTo(size.width * 0.38f, size.height * 0.88f)
                                lineTo(size.width * 0.96f, size.height * 0.16f)
                            }
                        }
                        drawPath(
                            path = path,
                            color = Color.White,
                            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.widthIn(min = 168.dp, max = 236.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = session.fileName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = statusLine(session),
                style = TransferStatsLargeTextStyle,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (session.total > 0L) {
                Text(
                    text = "${humanSize(session.bytes)} of ${humanSize(session.total)}",
                    style = TransferStatsLargeTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            } else if (session.phase == TransferSession.Phase.HANDSHAKING) {
                Text(
                    text = "Keep the phones close",
                    style = TransferStatsLargeTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun FileGlyph(
    accent: Color,
    progress: Float,
    outgoing: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(15.dp))
            .background(
                Brush.linearGradient(
                    listOf(accent, accent.copy(alpha = 0.62f))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        // Receiver: the glyph fills from the bottom like liquid as bytes land.
        if (!outgoing && progress > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(progress.coerceIn(0f, 1f))
                    .background(Color.White.copy(alpha = 0.22f))
            )
        }
        Canvas(Modifier.size(width = 22.dp, height = 26.dp)) {
            val path = Path().apply {
                moveTo(0f, size.height * 0.08f)
                lineTo(size.width * 0.62f, size.height * 0.08f)
                lineTo(size.width, size.height * 0.40f)
                lineTo(size.width, size.height * 0.92f)
                lineTo(0f, size.height * 0.92f)
                close()
            }
            drawPath(path = path, color = Color.White.copy(alpha = 0.92f))
        }
    }
}

private fun statusLine(session: TransferSession): String {
    val arrow = when (session.direction) {
        TransferFlowDirection.LEFT_TO_RIGHT -> "→"
        TransferFlowDirection.RIGHT_TO_LEFT -> "←"
        TransferFlowDirection.BOTTOM_TO_TOP -> "↑"
        TransferFlowDirection.TOP_TO_BOTTOM -> "↓"
    }
    val device = session.deviceName ?: "nearby phone"
    val text = when (session.phase) {
        TransferSession.Phase.HANDSHAKING -> "Connecting to $device"
        TransferSession.Phase.FLOWING -> if (session.outgoing) "Sending to $device" else "Receiving from $device"
        TransferSession.Phase.COMPLETED -> if (session.outgoing) "Sent" else "Received"
        TransferSession.Phase.FAILED -> "Could not finish"
    }
    return "$arrow  $text"
}

private fun humanSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.0f KB".format(bytes / 1_000.0)
    else -> "$bytes bytes"
}
