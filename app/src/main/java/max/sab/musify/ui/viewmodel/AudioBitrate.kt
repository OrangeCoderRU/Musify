package max.sab.musify.ui.viewmodel

import androidx.media3.common.C
import androidx.media3.common.Player
import max.sab.musify.data.model.Track
import kotlin.math.roundToInt

internal fun currentAudioBitrate(player: Player, track: Track?): Int? {
    val formatBitrate = player.currentTracks.groups.firstOrNull { group ->
        group.type == C.TRACK_TYPE_AUDIO && group.isSelected && group.length > 0
    }?.getTrackFormat(0)?.bitrate?.takeIf { it > 0 }
    val durationMs = player.duration.takeIf { it > 0 } ?: track?.durationMs ?: 0
    return formatBitrate ?: track?.let { averageBitrate(it.size, durationMs) }
}

internal fun averageBitrate(sizeBytes: Long, durationMs: Long): Int? {
    if (sizeBytes <= 0 || durationMs <= 0) return null
    return (sizeBytes.toDouble() * 8_000 / durationMs).roundToInt().takeIf { it > 0 }
}

internal fun formatBitrate(bitsPerSecond: Int): String =
    "${(bitsPerSecond / 1_000.0).roundToInt()} кбит/с"
