package com.openpod.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object EpisodeProgressUi {
    const val TINT_ALPHA = 0.07f
    const val TRACK_ALPHA = 0.14f
    const val FINISHED_RING_ALPHA = 0.45f
    const val EDGE_WIDTH_DP = 4
    const val RING_STROKE_DP = 3.5f
    const val RING_DIAMETER_DP = 38
    const val LAST_PLAYED_LABEL = "LAST PLAYED"
}

/** Teal (theme accent) for the last-played row, the secondary tone for other rows. */
@Composable
fun episodeProgressColor(isLastPlayed: Boolean): Color =
    if (isLastPlayed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary

/** Light accent wash plus a 4dp accent edge on the left of the last-played row. */
@Composable
fun Modifier.lastPlayedHighlight(isLastPlayed: Boolean): Modifier {
    if (!isLastPlayed) return this
    val accent = MaterialTheme.colorScheme.primary
    return this.drawBehind {
        drawRect(accent.copy(alpha = EpisodeProgressUi.TINT_ALPHA))
        val edge = EpisodeProgressUi.EDGE_WIDTH_DP.dp.toPx()
        val inset = 10.dp.toPx()
        drawRoundRect(
            color = accent,
            topLeft = Offset(0f, inset),
            size = Size(edge, (size.height - inset * 2).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(edge * 0.75f, edge * 0.75f)
        )
    }
}

@Composable
fun LastPlayedLabel() {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.History, null, Modifier.size(13.dp), tint = accent)
        Spacer(Modifier.width(4.dp))
        Text(
            EpisodeProgressUi.LAST_PLAYED_LABEL,
            color = accent,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
    }
}

/** Play button with the progress ring. Untouched rows render the plain Play icon. */
@Composable
fun EpisodePlayRingButton(
    progress: EpisodeProgress.Progress,
    isLastPlayed: Boolean,
    playing: Boolean,
    onPlay: () -> Unit
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.secondary
    val ringColor = episodeProgressColor(isLastPlayed)
    val description = when {
        playing -> "Pause"
        progress.state == EpisodeProgress.State.STARTED ->
            "Resume, " + (EpisodeProgress.startedLabel(progress) ?: "in progress")
        progress.state == EpisodeProgress.State.FINISHED -> "Play again, played"
        else -> "Play"
    }
    IconButton(onPlay, Modifier.semantics { contentDescription = description }) {
        Box(Modifier.size(EpisodeProgressUi.RING_DIAMETER_DP.dp), contentAlignment = Alignment.Center) {
            if (progress.state == EpisodeProgress.State.STARTED && isLastPlayed) {
                Box(
                    Modifier
                        .size(EpisodeProgressUi.RING_DIAMETER_DP.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                )
            }
            if (progress.state != EpisodeProgress.State.UNTOUCHED) {
                Canvas(Modifier.size(EpisodeProgressUi.RING_DIAMETER_DP.dp)) {
                    val stroke = EpisodeProgressUi.RING_STROKE_DP.dp.toPx()
                    val d = size.minDimension - stroke
                    val topLeft = Offset(stroke / 2f, stroke / 2f)
                    val arcSize = Size(d, d)
                    if (progress.state == EpisodeProgress.State.FINISHED) {
                        drawArc(
                            secondary.copy(alpha = EpisodeProgressUi.FINISHED_RING_ALPHA),
                            0f, 360f, false, topLeft, arcSize, style = Stroke(stroke)
                        )
                    } else {
                        drawArc(
                            onSurface.copy(alpha = EpisodeProgressUi.TRACK_ALPHA),
                            0f, 360f, false, topLeft, arcSize, style = Stroke(stroke)
                        )
                        val sweep = 360f * (progress.fraction ?: 0f)
                        if (sweep > 0f) {
                            drawArc(
                                ringColor, -90f, sweep, false, topLeft, arcSize,
                                style = Stroke(stroke, cap = StrokeCap.Round)
                            )
                        }
                    }
                }
            }
            when {
                playing -> Icon(Icons.Default.Pause, null, Modifier.size(22.dp), tint = if (isLastPlayed) ringColor else onSurface)
                progress.state == EpisodeProgress.State.FINISHED ->
                    Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = secondary)
                progress.state == EpisodeProgress.State.STARTED ->
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp), tint = if (isLastPlayed) ringColor else onSurface)
                else -> Icon(Icons.Default.PlayArrow, null)
            }
        }
    }
}
