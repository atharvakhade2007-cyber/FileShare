package com.example.fileshare.transfer

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring

/**
 * Timings for the deliberately simple transfer animation: the sender's capsule shrinks into
 * the screen while fading out, the receiver's grows and fades in from the centre. Motion is
 * still Apple-smooth (decelerating glide, no linear sweeps), just without the flight path.
 */
object AirDropStyle {

    /** Time for the receiver's capsule to fade and grow into place. */
    const val ENTER_SECONDS = 0.42f

    /** How long the finished capsule stays before it leaves. */
    const val HOLD_SECONDS = 0.9f

    /** Fade (and, on the sender, shrink) duration after the hold. */
    const val EXIT_SECONDS = 0.46f

    /** Breathing period while connecting or transferring. */
    const val BREATH_SECONDS = 1.6f

    /** How far the sender's capsule shrinks as it fades into the screen. */
    const val SHRINK_FRACTION = 0.88f

    /** Starting scale for the receiver's capsule before it grows in. */
    const val ARRIVE_SCALE = 0.82f

    /** Decelerating glide (Apple's implicit curve). */
    val glide = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** Landing settle: slight overshoot, then rest. */
    val settle = spring<Float>(dampingRatio = 0.72f, stiffness = 380f)

    /** Checkmark / badge pop. */
    val pop = spring<Float>(dampingRatio = 0.5f, stiffness = 620f)
}
