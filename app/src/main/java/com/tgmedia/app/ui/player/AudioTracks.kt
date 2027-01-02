package com.tgmedia.app.ui.player

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import java.util.Locale

/** Remembers the audio language the viewer picked, for the next video and the next app start. */
object AudioChoice {
    private const val PREFS = "audio_choice"
    private const val KEY = "language"

    /** Call on a new player. A video without this language plays its own default audio. */
    fun apply(context: Context, player: Player) {
        val language = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(language)
            .build()
    }

    fun save(context: Context, language: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language).apply()
    }
}

private class AudioOption(
    val group: Tracks.Group,
    val index: Int,
    val name: String,
    val language: String?
)

private fun optionsOf(tracks: Tracks): List<AudioOption> {
    val found = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        .flatMap { group -> (0 until group.length).map { group to it } }
    val options = found.mapIndexed { n, (group, index) ->
        val format = group.getTrackFormat(index)
        val language = format.language?.takeIf { it.isNotBlank() && it != "und" }
        val name = language?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
            ?.takeIf { it.isNotBlank() }
            ?: format.label?.takeIf { it.isNotBlank() }
            ?: ("Audio " + (n + 1))
        AudioOption(group, index, name, language)
    }
    // Two tracks of one language are numbered, so they can be told apart.
    val count = options.groupingBy { it.name }.eachCount()
    val seen = HashMap<String, Int>()
    return options.map { o ->
        if (count.getValue(o.name) == 1) return@map o
        val number = (seen[o.name] ?: 0) + 1
        seen[o.name] = number
        AudioOption(o.group, o.index, o.name + " " + number, o.language)
    }
}

/** The "Audio" part of the player settings. Nothing is shown for a video with one audio track. */
@Composable
internal fun AudioSection(player: Player) {
    val context = LocalContext.current
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(changed: Tracks) {
                tracks = changed
            }
        }
        player.addListener(listener)
        tracks = player.currentTracks
        onDispose { player.removeListener(listener) }
    }

    val options = optionsOf(tracks)
    if (options.size < 2) return

    Text("Audio", color = Color.White, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Column {
        options.forEach { option ->
            val supported = option.group.isTrackSupported(option.index)
            val selected = option.group.isTrackSelected(option.index)
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable(enabled = supported) {
                        var parameters = player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
                        option.language?.let {
                            parameters = parameters.setPreferredAudioLanguage(it)
                            AudioChoice.save(context.applicationContext, it)
                        }
                        player.trackSelectionParameters = parameters.build()
                    }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(option.name, color = Color.White.copy(alpha = if (supported) 1f else 0.4f))
                if (!supported) {
                    Text("Not supported", color = Color.White.copy(alpha = 0.4f))
                } else if (selected) {
                    Text("✓", color = Color.White)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}
