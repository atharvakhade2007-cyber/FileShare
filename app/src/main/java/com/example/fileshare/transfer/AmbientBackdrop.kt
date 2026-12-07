package com.example.fileshare.transfer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * The "room" the AirDrop-style HUD sits in: a soft scrim, three slowly drifting blurred
 * colour clouds, a vignette and a fine grain layer that hides gradient banding.
 *
 * Everything is vector work on one Canvas, so it costs a single draw pass and looks the
 * same on API 24 and API 36 (no platform-specific blur or shader).
 */
@Composable
fun AmbientBackdrop(
    seconds: Float,
    accent: Color,
    secondary: Color,
    success: Color,
    scrim: Color,
    modifier: Modifier = Modifier
) {
    val grain = remember {
        val random = Random(41)
        List(200) { Offset(random.nextFloat(), random.nextFloat()) }
    }

    Canvas(modifier.fillMaxSize()) {
        drawRect(scrim)

        val reach = max(size.width, size.height)
        drift(reach, seconds, accent, 0.20f, 0.26f, 0.03f, 0.5f)
        drift(reach, seconds + 9f, secondary, 0.82f, 0.18f, 0.025f, 0.37f)
        drift(reach, seconds + 21f, success, 0.52f, 0.88f, 0.02f, 0.29f)

        // Vignette pulls the eye to the capsule in the middle.
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f)),
                center = Offset(size.width / 2f, size.height / 2f),
                radius = reach * 0.72f
            )
        )

        grain.forEach { point ->
            drawCircle(
                color = Color.White.copy(alpha = 0.018f),
                radius = 1.1f,
                center = Offset(point.x * size.width, point.y * size.height)
            )
        }
    }
}

private fun DrawScope.drift(
    reach: Float,
    seconds: Float,
    color: Color,
    baseX: Float,
    baseY: Float,
    amplitude: Float,
    speed: Float
) {
    val x = size.width * (baseX + amplitude * sin(seconds * speed))
    val y = size.height * (baseY + amplitude * cos(seconds * speed * 0.83f))
    val radius = reach * 0.48f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = 0.30f), color.copy(alpha = 0.06f), Color.Transparent),
            center = Offset(x, y),
            radius = radius
        ),
        radius = radius,
        center = Offset(x, y)
    )
}
