package com.example.fileshare.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fileshare.model.QueuedItem
import com.example.fileshare.ui.theme.LocalGroupedColors

/** Tile-sized preview of a queued file: type glyph, name and size. */
@Composable
fun FileChip(item: QueuedItem, modifier: Modifier = Modifier) {
    val grouped = LocalGroupedColors.current
    Column(
        modifier = modifier
            .width(124.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(grouped.cardSoft)
            .border(0.75.dp, grouped.hairline, RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlyphTile(mimeType = item.mimeType, modifier = Modifier.size(38.dp))
        Text(
            text = item.fileName,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = humanSize(item.sizeBytes),
            style = MaterialTheme.typography.labelSmall,
            color = grouped.onPill
        )
    }
}

/** "Add" tile that opens the system picker, sized like a file chip. */
@Composable
fun AddFileTile(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val grouped = LocalGroupedColors.current
    Column(
        modifier = modifier
            .width(96.dp)
            .height(126.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, grouped.hairline, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(grouped.brandSoft),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "+",
                style = MaterialTheme.typography.titleLarge,
                color = grouped.brand
            )
        }
        Text(
            text = "Add",
            style = MaterialTheme.typography.labelSmall,
            color = grouped.onPill,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** Rounded gradient tile with a document mark, tinted by file type. */
@Composable
fun GlyphTile(mimeType: String, modifier: Modifier = Modifier) {
    val (from, to) = glyphColors(mimeType)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(from, to))),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(width = 14.dp, height = 17.dp)) {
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

private fun glyphColors(mimeType: String): Pair<Color, Color> = when {
    mimeType.startsWith("image/") -> Color(0xFF38BDF8) to Color(0xFF2563EB)
    mimeType.startsWith("video/") -> Color(0xFF2DD4BF) to Color(0xFF0E7490)
    mimeType.startsWith("audio/") -> Color(0xFFF5C265) to Color(0xFFB45309)
    mimeType.contains("pdf") -> Color(0xFFF87171) to Color(0xFFB91C1C)
    else -> Color(0xFF94A3B8) to Color(0xFF475569)
}

private fun humanSize(bytes: Long): String = when {
    bytes <= 0L -> "—"
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.0f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
