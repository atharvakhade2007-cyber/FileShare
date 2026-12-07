package com.example.fileshare.transfer

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import com.example.fileshare.nearby.NearbyTransferManager
import com.example.fileshare.ui.theme.LocalTransferGlowColors

/**
 * The transfer animation, kept deliberately plain.
 *
 * On the sending phone the capsule fades away while shrinking into the middle of the screen;
 * on the receiving phone it fades and grows in from the centre before the bytes start moving.
 * Both phones run the same single frame clock so the HUD phases stay in step.
 */
@Composable
fun DirectionalTransferOverlay(modifier: Modifier = Modifier) {
    val session by NearbyTransferManager.session.collectAsState()
    val current = session ?: return

    val glow = LocalTransferGlowColors.current
    val view = LocalView.current
    val phase = rememberUpdatedState(current.phase)

    var seconds by remember(current.id) { mutableStateOf(0f) }
    var terminalAt by remember(current.id) { mutableStateOf(-1f) }

    LaunchedEffect(current.id) {
        val first = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val elapsed = (now - first) / 1_000_000_000f
            seconds = elapsed
            val target = phase.value
            if (target == TransferSession.Phase.COMPLETED || target == TransferSession.Phase.FAILED) {
                if (terminalAt < 0f) {
                    terminalAt = elapsed
                    confirmHaptic(view)
                }
                if (elapsed - terminalAt >= AirDropStyle.HOLD_SECONDS + AirDropStyle.EXIT_SECONDS) {
                    NearbyTransferManager.dismissSession(current.id)
                    break
                }
            }
        }
    }

    val accent = when (current.phase) {
        TransferSession.Phase.FAILED -> MaterialTheme.colorScheme.error
        TransferSession.Phase.COMPLETED -> glow.success
        else -> glow.wave
    }
    val progress = when (current.phase) {
        TransferSession.Phase.HANDSHAKING -> 0.05f
        TransferSession.Phase.COMPLETED, TransferSession.Phase.FAILED -> 1f
        else -> current.progress.coerceIn(0.02f, 0.99f)
    }
    val dark = isSystemInDarkTheme()
    val scrim = if (dark) Color(0xFF04070A).copy(alpha = 0.68f) else Color(0xFF0A1119).copy(alpha = 0.46f)

    val entry = (seconds / AirDropStyle.ENTER_SECONDS).coerceIn(0f, 1f)
    val eased = AirDropStyle.glide.transform(entry)
    val exit = if (terminalAt < 0f) {
        0f
    } else {
        ((seconds - terminalAt - AirDropStyle.HOLD_SECONDS) / AirDropStyle.EXIT_SECONDS)
            .coerceIn(0f, 1f)
    }

    // Sender: hold steady, then shrink into the screen while fading out.
    // Receiver: grow and fade in from the centre, then simply fade away.
    val alpha: Float
    val scale: Float
    if (current.outgoing) {
        alpha = 1f - exit
        scale = 1f - AirDropStyle.SHRINK_FRACTION * exit
    } else {
        alpha = eased * (1f - exit)
        scale = AirDropStyle.ARRIVE_SCALE + (1f - AirDropStyle.ARRIVE_SCALE) * eased
    }

    AmbientBackdrop(
        seconds = seconds,
        accent = accent,
        secondary = glow.waveSecondary,
        success = glow.success,
        scrim = scrim,
        modifier = Modifier.fillMaxSize()
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
        contentAlignment = Alignment.Center
    ) {
        TransferHud(session = current, progress = progress, accent = accent)
    }
}

private fun confirmHaptic(view: View) {
    view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
    )
}
