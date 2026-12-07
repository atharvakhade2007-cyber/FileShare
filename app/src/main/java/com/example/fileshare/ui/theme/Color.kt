package com.example.fileshare.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------- brand accents

/** Luminous accent used for transfer waves, shockwaves and progress. */
val ElectricCyan = Color(0xFF38BDF8)

/** Softer companion accent for gradients and edges. */
val SkyBlue = Color(0xFF4EA8DE)

/** Completion accent. */
val MintGreen = Color(0xFF2DD4BF)

// ---------------------------------------------------------------- Obsidian dark

val ObsidianBackground = Color(0xFF090C10)
val SlateSurface = Color(0xFF131922)
val SlateOutline = Color(0xFF232D3D)
val ObsidianOnSurface = Color(0xFFE6EDF5)

// ---------------------------------------------------------------- Frosted ice light

val FrostedIceBackground = Color(0xFFF4F8FB)
val FrostedIceCard = Color(0xFFFFFFFF)
val SkyPrimary = Color(0xFF0284C7)

// ---------------------------------------------------------------- schemes

val ObsidianColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = Color(0xFF00243A),
    primaryContainer = Color(0xFF0B3550),
    onPrimaryContainer = Color(0xFFD6F1FF),
    secondary = SkyBlue,
    onSecondary = Color(0xFF001E2E),
    secondaryContainer = Color(0xFF16364A),
    onSecondaryContainer = Color(0xFFD0EBFF),
    tertiary = MintGreen,
    onTertiary = Color(0xFF00201B),
    tertiaryContainer = Color(0xFF08504A),
    onTertiaryContainer = Color(0xFFB8F5EC),
    background = ObsidianBackground,
    onBackground = ObsidianOnSurface,
    surface = SlateSurface,
    onSurface = ObsidianOnSurface,
    surfaceVariant = Color(0xFF1B2431),
    onSurfaceVariant = Color(0xFFA9B6C6),
    outline = SlateOutline,
    outlineVariant = SlateOutline,
    error = Color(0xFFFF8A80),
    onError = Color(0xFF330000),
    errorContainer = Color(0xFF4A0E0E),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xFF000000)
)

val FrostedIceColorScheme = lightColorScheme(
    primary = SkyPrimary,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6EEFF),
    onPrimaryContainer = Color(0xFF001E2E),
    secondary = SkyBlue,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9EEFF),
    onSecondaryContainer = Color(0xFF001C2B),
    tertiary = MintGreen,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFF7F0),
    onTertiaryContainer = Color(0xFF00201B),
    background = FrostedIceBackground,
    onBackground = Color(0xFF0D1721),
    surface = FrostedIceCard,
    onSurface = Color(0xFF0D1721),
    surfaceVariant = Color(0xFFE3EDF5),
    onSurfaceVariant = Color(0xFF45535F),
    outline = Color(0xFFB7C6D3),
    outlineVariant = Color(0xFFD9E4EC),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color(0xFF000000)
)

// ---------------------------------------------------------------- transfer glow

/**
 * Accents that must stay luminous regardless of the wallpaper-derived dynamic palette,
 * so a transfer always reads as "Electric Cyan energy" on any theme.
 */
data class TransferGlowColors(
    val wave: Color,
    val waveSecondary: Color,
    val success: Color,
    val shockwave: Color,
    val capsuleScrim: Color
)

private val DarkGlow = TransferGlowColors(
    wave = ElectricCyan,
    waveSecondary = SkyBlue,
    success = MintGreen,
    shockwave = ElectricCyan.copy(alpha = 0.55f),
    capsuleScrim = Color(0xF2131922)
)

private val LightGlow = TransferGlowColors(
    wave = SkyPrimary,
    waveSecondary = SkyBlue,
    success = MintGreen,
    shockwave = SkyPrimary.copy(alpha = 0.35f),
    capsuleScrim = Color(0xF7FFFFFF)
)

internal fun transferGlowColors(darkTheme: Boolean): TransferGlowColors =
    if (darkTheme) DarkGlow else LightGlow

val LocalTransferGlowColors = staticCompositionLocalOf { DarkGlow }

// ---------------------------------------------------------------- grouped surfaces

/**
 * iOS grouped-list surfaces on top of the Material colour roles: a tinted page, inset
 * cards, hairline separators and a brand accent. Values follow the active scheme, so
 * wallpaper-derived Material You palettes stay coherent with the grouped look.
 */
data class GroupedColors(
    val page: Color,
    val card: Color,
    val cardSoft: Color,
    val hairline: Color,
    val brand: Color,
    val brandSoft: Color,
    val success: Color,
    val warning: Color,
    val pill: Color,
    val onPill: Color
)

internal fun groupedColors(
    surface: Color,
    outlineVariant: Color,
    primary: Color,
    darkTheme: Boolean
): GroupedColors = if (darkTheme) {
    GroupedColors(
        page = ObsidianBackground,
        card = surface,
        cardSoft = Color(0xFF1B2431),
        hairline = Color(0xFF1E2836),
        brand = primary,
        brandSoft = primary.copy(alpha = 0.16f),
        success = MintGreen,
        warning = Color(0xFFF5C265),
        pill = Color(0xFF1B2431),
        onPill = Color(0xFFA9B6C6)
    )
} else {
    GroupedColors(
        page = Color(0xFFEDF1F7),
        card = surface,
        cardSoft = Color(0xFFF5F8FC),
        hairline = outlineVariant.copy(alpha = 0.8f),
        brand = primary,
        brandSoft = primary.copy(alpha = 0.12f),
        success = Color(0xFF0F766E),
        warning = Color(0xFFB45309),
        pill = Color(0xFFE7EDF5),
        onPill = Color(0xFF45535F)
    )
}

val LocalGroupedColors = staticCompositionLocalOf {
    groupedColors(SlateSurface, SlateOutline, ElectricCyan, true)
}
