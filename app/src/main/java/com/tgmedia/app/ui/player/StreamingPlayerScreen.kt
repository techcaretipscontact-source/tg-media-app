package com.tgmedia.app.ui.player

import android.os.Build
import com.tgmedia.app.ui.components.liquidGlass
import com.tgmedia.app.ui.components.liquidGlassActive
import com.tgmedia.app.ui.components.LocalLiquidBackdrop
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.media3.common.C
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.activity.ComponentActivity
import com.tgmedia.app.ui.nameLines
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.layout.width
import com.tgmedia.app.downloads.absoluteFromTitle
import com.tgmedia.app.downloads.numberFromTitle
import com.tgmedia.app.ui.components.glassSurface
import com.tgmedia.app.ui.components.glassGloss
import com.tgmedia.app.ui.components.glassChip
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import com.tgmedia.app.downloads.DownloadManager
import com.tgmedia.app.player.DownloadController
import kotlinx.coroutines.launch
import android.app.Activity
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import java.io.File as JFile
import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.tgmedia.app.config.ConfigRepository
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import com.tgmedia.app.player.PlaybackPositionStore
import com.tgmedia.app.player.TelegramDataSource
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.MediaItem
import com.tgmedia.app.ui.components.PosterImage
import com.tgmedia.app.ui.components.TouchKind
import com.tgmedia.app.ui.components.glassPressable
import com.tgmedia.app.ui.components.plainClickable
import com.tgmedia.app.ui.components.pressableTile
import com.tgmedia.app.ui.components.rubberBand
import com.tgmedia.app.ui.home.SectionTitle
import com.tgmedia.app.ui.home.rememberCover
import com.tgmedia.app.ui.theme.LocalAppLook
import kotlinx.coroutines.delay

/** Height of the mini player bar. */
val MINI_HEIGHT = 64.dp

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private fun formatTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}

/** One episode's chip: its item, its position in [items] (= group/episode order), its badge season and its chip label. */
private data class EpisodeChipInfo(
    val mediaItem: MediaItem,
    val itemIndex: Int,
    val season: Int?,
    val label: String
)

@Composable
fun StreamingPlayerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // The group these episodes belong to (null for a plain single-video stream with no group,
    // e.g. played from Search or the admin video list - that case keeps only the player, no
    // group page below it).
    groupId: String? = null,
    groupTitle: String? = null,
    // true when these items came from Downloads (offline): suggestions are hidden in that case.
    offline: Boolean = false,
    onOpenGroup: (String) -> Unit = {},
    // Whether to show the season dropdown/episode chips/suggestions block below the player at
    // all. Defaults to false: a plain single-video stream (e.g. from Search or the admin video
    // list) has no group, so this stays false and only the player itself is shown.
    showGroupUi: Boolean = false,
    // Shows a "Continue Play?" confirmation over the player before the very first episode this
    // screen was opened with starts playing - only for online streaming ([offline] = false).
    // Switching episodes afterwards (Next / a chip / a suggestion) never shows it again.
    useContinuePlayOverlay: Boolean = false,
    // Renders the admin "⋮" menu for the current episode in the top bar, when not null.
    adminMenuSlot: (@Composable (MediaItem) -> Unit)? = null,
    // Renders the Download entry point near the group title, when not null.
    downloadSlot: (@Composable () -> Unit)? = null,
    // When not null it takes the place of the group page below the player (the download list).
    panelSlot: (@Composable (Modifier) -> Unit)? = null,
    // Mini player: the same composable (and the same ExoPlayer) is only laid out differently.
    minimized: Boolean = false,
    onMinimize: () -> Unit = {},
    onExpand: () -> Unit = {},
    onClose: () -> Unit = {},
    // Floating screen: a small box that can be moved. minimized is also true while floating.
    floating: Boolean = false,
    onFloat: (Offset) -> Unit = {},
    onFloatDrag: (Offset) -> Unit = {},
    onFloatDragEnd: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as? Activity

    var currentId by remember {
        mutableStateOf(items.getOrNull(startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))?.messageId ?: 0L)
    }
    val index = items.indexOfFirst { it.messageId == currentId }.coerceAtLeast(0)
    val latestItems by rememberUpdatedState(items)
    val current = items.getOrNull(index)
    val overrides by ConfigRepository.overrides.collectAsState()
    val badges by SeriesRepository.badges.collectAsState()
    val allGroups by SeriesRepository.series.collectAsState()

    var playerError by remember { mutableStateOf<String?>(null) }
    var isBuffering by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isFullscreen by remember { mutableStateOf(false) }
    var isLocked by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(1f) }
    var settingsOpen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var brightnessHint by remember { mutableStateOf<Float?>(null) }
    var volumeHint by remember { mutableStateOf<Int?>(null) }
    var volumeAccum by remember { mutableStateOf(0f) }
    var showRewindPulse by remember { mutableStateOf(false) }
    var showForwardPulse by remember { mutableStateOf(false) }
    var isFastForward by remember { mutableStateOf(false) }

    // "Continue Play?" gate: armed only for the very first episode this screen opened with, and
    // only for online streaming. Once confirmed it stays confirmed for the rest of this screen's
    // lifetime (episode switches never reset it back to false).
    val showContinueOverlay = useContinuePlayOverlay && !offline
    var continueConfirmed by remember { mutableStateOf(!showContinueOverlay) }

    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var bufferedMs by remember { mutableStateOf(0L) }
    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableStateOf(0L) }

    // Pressing Back while fullscreen exits fullscreen first, instead of leaving this whole screen
    // (which would strand the activity's orientation lock - see the DisposableEffect below too).
    BackHandler(enabled = isFullscreen) {
        isFullscreen = false
    }

    PlaybackPositionStore.init(context)

    // Where the video is on the screen, to open the floating screen where the finger is.
    val videoOrigin = remember { mutableStateOf(Offset.Zero) }

    DisposableEffect(isFullscreen, activity) {
        val win = activity?.window
        if (win != null) {
            val controller = WindowCompat.getInsetsController(win, win.decorView)
            if (isFullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        activity?.requestedOrientation = if (isFullscreen) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (!isFullscreen) isLocked = false
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
            // fix3: always leave orientation sane when this screen goes away, even if it is
            // disposed while still fullscreen (e.g. a Back that skipped straight past this screen).
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    if (current == null) {
        Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("No video to play.")
        }
        return
    }

    // fix: clear the previous episode's error/buffering state as soon as we switch to a new one
    // (by chip, by season, by Next or by auto-advance at the end) - whatever it is replaced with
    // starts clean instead of showing the old error.
    LaunchedEffect(current.messageId) {
        playerError = null
        isBuffering = true
        settingsOpen = false
    }

    // Qualities of this video. Saved files play as they are, so none are offered for them.
    val variants = if (offline || current.localPath != null) emptyList()
        else com.tgmedia.app.series.QualityStore.sets[current.messageId].orEmpty()
    var preferred by remember { mutableStateOf(com.tgmedia.app.series.QualityStore.preferredHeight(context)) }
    var variantItems by remember { mutableStateOf<Map<Long, MediaItem>>(emptyMap()) }
    // The player now on screen and its episode. A new player for the same episode takes over its place.
    val lastPlayer = remember { arrayOfNulls<Pair<Long, ExoPlayer>>(1) }
    // The episode for which waiting on the other qualities was given up.
    var gaveUpFor by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(variants) {
        if (variants.isNotEmpty()) {
            val episode = current.messageId
            com.tgmedia.app.telegram.ChannelRepository.fetchByIds(variants.map { it.messageId }) { found ->
                variantItems = variantItems + found.associateBy { it.messageId }
                if (found.isEmpty()) gaveUpFor = episode
            }
            delay(4000)
            gaveUpFor = episode
        }
    }
    // The chosen quality, or the closest one this video has.
    val available = variants.filter { (variantItems[it.messageId]?.videoFileId ?: 0) != 0 }
    val chosen = com.tgmedia.app.series.QualityStore.closest(available, preferred)
    val playing = chosen?.let { variantItems[it.messageId] } ?: current

    val fileId = playing.videoFileId
    // fix2: play straight from the saved file when we have one on disk, no TDLib round trip (works offline)
    val localFile = current.localPath?.let { p -> JFile(p).takeIf { it.exists() } }

    // Do not stream the main video while the preferred quality is still being looked up.
    val waiting = localFile == null && gaveUpFor != current.messageId &&
        variants.isNotEmpty() && variants.none { it.messageId in variantItems }

    val exoPlayer = remember(fileId, localFile?.path, waiting) {
        // The old player is not released yet here, so its place is exact.
        val before = lastPlayer[0]?.takeIf { it.first == current.messageId }?.second
        val carriedPosition = before?.currentPosition
        val carriedPlay = before?.playWhenReady
        // Start after 1.5 s of video is buffered (default is 2.5 s). The other values are the defaults.
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(50_000, 50_000, 1_500, 5_000)
            .build()
        ExoPlayer.Builder(context).setLoadControl(loadControl).build().apply {
            // Pause for calls and other apps' sound, and when headphones are pulled out.
            setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
            AudioChoice.apply(context, this)
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    isBuffering = state == Player.STATE_BUFFERING
                    val at = latestItems.indexOfFirst { it.messageId == currentId }
                    if (state == Player.STATE_ENDED) PlaybackPositionStore.markDone(currentId, fileId)
                    if (state == Player.STATE_ENDED && at >= 0 && at < latestItems.size - 1) {
                        // Next-episode auto-play follows the same order as items, which is the
                        // same order the episode chips are built from.
                        currentId = latestItems[at + 1].messageId
                    }
                }
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
                override fun onPlayerError(error: PlaybackException) {
                    playerError = (error.message ?: "Playback error") + " [" + error.errorCodeName + "]"
                }
            })
            if (waiting) {
                // Nothing to load yet. The spinner stays until the player is rebuilt.
            } else if (localFile != null) {
                setMediaItem(Media3Item.fromUri(Uri.fromFile(localFile)))
            } else {
                val dataSourceFactory = TelegramDataSource.Factory(fileId, playing.sizeBytes)
                val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory, DefaultExtractorsFactory())
                    .createMediaSource(Media3Item.fromUri(Uri.parse("tdlib://file/" + fileId)))
                setMediaSource(mediaSource)
            }
            // fix: while the Continue-Play gate is still waiting on this (the very first) episode,
            // start from 0:00 instead of resuming, and don't auto-play until the user confirms.
            val resumeAt = carriedPosition
                ?: if (continueConfirmed) PlaybackPositionStore.get(current.messageId, fileId) else 0L
            if (resumeAt > 0) seekTo(resumeAt)
            if (!waiting) prepare()
            playWhenReady = carriedPlay ?: continueConfirmed
            // An empty player has no position to hand on.
            if (!waiting) lastPlayer[0] = Pair(current.messageId, this)
        }
    }

    // Once the gate is confirmed (or was never armed), make sure playback actually starts - this
    // covers the moment the user taps "Play" on the overlay, after the player was already built
    // with playWhenReady = false.
    LaunchedEffect(continueConfirmed) {
        if (continueConfirmed) exoPlayer.playWhenReady = true
    }

    // Leaving this video (back, or another episode) clears the data kept from watching it.
    DisposableEffect(fileId) {
        com.tgmedia.app.player.WatchCache.opened(fileId)
        onDispose { com.tgmedia.app.player.WatchCache.closed(fileId) }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            // Saving from an empty player would erase the resume position.
            if (!waiting) PlaybackPositionStore.save(current.messageId, fileId, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
            exoPlayer.release()
            // Stop fetching a streamed file nobody is watching. Only a download that is running now
            // keeps going: a waiting or paused one must not download on the side.
            if (!waiting && localFile == null && DownloadManager.entries.value.none {
                    it.fileId == fileId && it.state == com.tgmedia.app.downloads.DownloadState.Running
                }) {
                DownloadController.cancel(fileId)
            }
        }
    }

    // Pause when the app leaves the screen (Home button, screen off).
    DisposableEffect(exoPlayer) {
        val lifecycle = (activity as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) exoPlayer.pause()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // A brightness set by swiping lasts only while the big player is open.
    fun restoreBrightness() {
        val win = activity?.window ?: return
        val lp = win.attributes
        lp.screenBrightness = -1f
        win.attributes = lp
    }
    LaunchedEffect(minimized) { if (minimized) restoreBrightness() }
    DisposableEffect(Unit) { onDispose { restoreBrightness() } }

    val floatingNow by rememberUpdatedState(floating)
    LaunchedEffect(exoPlayer) {
        while (true) {
            delay(500)
            // Nothing shows the time while the controls are hidden, so do not redraw for it.
            if (!controlsVisible && !floatingNow) continue
            if (!isDraggingSeek) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                durationMs = exoPlayer.duration.coerceAtLeast(0L)
            }
            bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
        }
    }

    LaunchedEffect(exoPlayer) {
        var lastSaved = -1L
        while (true) {
            delay(5000)
            val position = exoPlayer.currentPosition
            // A paused video stays at the same place, so there is nothing new to write.
            if (!waiting && position != lastSaved) {
                PlaybackPositionStore.save(current.messageId, fileId, position, exoPlayer.duration.coerceAtLeast(0L))
                lastSaved = position
            }
        }
    }

    LaunchedEffect(speed, exoPlayer) {
        if (!isFastForward) exoPlayer.setPlaybackSpeed(speed)
    }

    LaunchedEffect(showRewindPulse) {
        if (showRewindPulse) { delay(500); showRewindPulse = false }
    }
    LaunchedEffect(showForwardPulse) {
        if (showForwardPulse) { delay(500); showForwardPulse = false }
    }

    fun seekBy(deltaMs: Long) {
        if (exoPlayer.duration <= 0L) return
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L))
        exoPlayer.seekTo(target)
        positionMs = target
    }

    fun playEpisode(newIndex: Int) {
        if (newIndex in items.indices) {
            currentId = items[newIndex].messageId
        }
    }

    // --- Episode chips + season filter, built straight from `items` and the admin's badges. ---
    val episodeInfos = remember(items, badges) {
        items.mapIndexed { idx, item ->
            val badge = badges[item.messageId] ?: item.number
            // Offline there are no badges, so the number saved in the title is used.
            val saved = if (offline) numberFromTitle(item.caption) else null
            val number = (badge?.episode ?: saved?.second ?: (idx + 1)).let { n -> if (n < 10) "0" + n else n.toString() }
            val total = badge?.absolute ?: if (offline) absoluteFromTitle(item.caption) else null
            val label = if (total != null) number + " (" + total + ")" else number
            EpisodeChipInfo(item, idx, badge?.season ?: saved?.first, label)
        }
    }
    val seasons = remember(episodeInfos) { episodeInfos.mapNotNull { it.season }.distinct().sorted() }
    val showSeasonDropdown = seasons.size >= 2
    var selectedSeason by remember(items) {
        mutableStateOf(episodeInfos.getOrNull(startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))?.season)
    }
    // Next and auto-play can cross into another season; the list follows. "All" stays "All".
    LaunchedEffect(current.messageId) {
        if (selectedSeason != null) {
            selectedSeason = episodeInfos.firstOrNull { it.mediaItem.messageId == current.messageId }?.season
        }
    }
    // The "All" page: every episode number in a grid below the player.
    var allOpen by remember { mutableStateOf(false) }
    val visibleChips = if (selectedSeason == null) episodeInfos else episodeInfos.filter { it.season == selectedSeason }

    // --- Suggestions: other groups of the same kind, current group excluded, hidden offline. ---
    val currentGroup = remember(groupId, allGroups) { allGroups.firstOrNull { it.id == groupId } }
    val suggestions = remember(currentGroup, allGroups, offline) {
        if (offline || currentGroup == null) {
            emptyList()
        } else {
            allGroups.filter { it.kind == currentGroup.kind && it.id != currentGroup.id }
        }
    }

    // Portrait gestures differ from landscape ones. Fullscreen always means landscape here.
    val portrait = !isFullscreen &&
        LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val dragY = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()
    val groupListState = rememberLazyListState()
    val look = LocalAppLook.current
    // Set only while the mini player can show the real lens.
    val miniLens = if (minimized && !floating && liquidGlassActive()) LocalLiquidBackdrop.current else null
    val latestOnMinimize by rememberUpdatedState(onMinimize)
    val latestOnClose by rememberUpdatedState(onClose)
    val latestOnExpand by rememberUpdatedState(onExpand)
    LaunchedEffect(minimized) {
        if (minimized) settingsOpen = false
        dragY.snapTo(0f)
    }
    val title = (overrides[current.messageId]?.title?.takeIf { it.isNotBlank() } ?: current.caption).ifBlank { "Video" }

    Column(
        modifier = modifier
            .then(
                when {
                    floating -> Modifier.width(FLOAT_WIDTH).clip(RoundedCornerShape(FLOAT_CORNER))
                    minimized -> Modifier.fillMaxWidth()
                    else -> Modifier.fillMaxSize()
                }
            )
            // Outside graphicsLayer, so the finger position is not affected by the movement.
            .pointerInput(minimized, portrait, floating, settingsOpen) {
                if (floating || settingsOpen || (!minimized && !portrait)) return@pointerInput
                val videoHeight = 240.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // In the full player only a swipe that starts on the video minimizes.
                    if (!minimized && down.position.y > videoHeight) return@awaitEachGesture
                    var total = 0f
                    val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        total = over
                    } ?: return@awaitEachGesture
                    val finished = verticalDrag(start.id) { change ->
                        total += change.positionChange().y
                        change.consume()
                        // The player follows the finger downwards only.
                        val y = total.coerceAtLeast(0f)
                        dragScope.launch { dragY.snapTo(y) }
                    }
                    // Mini player: it must travel its whole height, down past the top of the tab bar.
                    val needed = if (minimized) MINI_HEIGHT.toPx() else 110.dp.toPx()
                    if (finished && total >= needed) {
                        if (minimized) latestOnClose() else latestOnMinimize()
                    } else if (finished && total <= -60.dp.toPx()) {
                        // Up: mini player opens, the portrait player goes full screen.
                        dragScope.launch { dragY.snapTo(0f) }
                        if (minimized) latestOnExpand() else isFullscreen = true
                    } else {
                        dragScope.launch { dragY.animateTo(0f) }
                    }
                }
            }
            .graphicsLayer { translationY = dragY.value }
            // Mini player: the real lens where the phone can run it, otherwise a glass rim.
            .then(
                if (miniLens != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Modifier.liquidGlass(miniLens, LocalAppLook.current.scaled(14.dp))
                } else if (minimized && !floating && !look.solid) {
                    Modifier.glassSurface(LocalAppLook.current.scaled(14.dp), elevated = true)
                } else Modifier
            )
            .background(
                when {
                    floating -> Color.Black
                    minimized -> when {
                        miniLens != null -> Color.Transparent
                        look.solid -> look.solidCard
                        else -> look.solidCard.copy(alpha = 0.90f)
                    }
                    showGroupUi || offline -> look.bg
                    else -> Color.Black
                }
            )
    ) {
        Row(
            modifier = if (isFullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(
            modifier = when {
                floating -> Modifier.size(width = FLOAT_WIDTH, height = FLOAT_HEIGHT)
                minimized -> Modifier.size(width = MINI_HEIGHT * 16 / 9, height = MINI_HEIGHT)
                isFullscreen -> Modifier.fillMaxSize()
                else -> Modifier.fillMaxWidth().height(240.dp)
            }.background(Color.Black)
        ) {
            if (playerError != null && !minimized) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(playerError ?: "", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        playerError = null
                        isBuffering = true
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White)
                        Text(" Retry", color = Color.White)
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { if (isFullscreen) isFullscreen = false else onBack() }) {
                            Text("Back", color = Color.White)
                        }
                        available.filter { it != chosen }.forEach { v ->
                            TextButton(onClick = {
                                preferred = v.height
                                playerError = null
                            }) { Text(v.label, color = Color.White) }
                        }
                        if (index < items.size - 1) {
                            TextButton(onClick = { playEpisode(index + 1) }) { Text("Next", color = Color.White) }
                        }
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize()
                        // fix2: keyed on exoPlayer too, so a stale closure from the previous
                        // (already released) player can never handle a gesture after a switch.
                        .onGloballyPositioned { videoOrigin.value = it.positionInWindow() }
                        .pointerInput(isLocked, exoPlayer, portrait, continueConfirmed, minimized) {
                            detectTapGestures(
                                onPress = {
                                    tryAwaitRelease()
                                    if (isFastForward) {
                                        isFastForward = false
                                        exoPlayer.setPlaybackSpeed(speed)
                                    }
                                },
                                onLongPress = { offset ->
                                    if (portrait && !minimized) {
                                        // Portrait: floating screen. Landscape keeps 2x.
                                        if (continueConfirmed) onFloat(videoOrigin.value + offset)
                                    } else if (!isLocked) {
                                        isFastForward = true
                                        exoPlayer.setPlaybackSpeed(2f)
                                    }
                                },
                                onTap = { controlsVisible = !controlsVisible },
                                onDoubleTap = { offset ->
                                    if (!isLocked) {
                                        if (offset.x < size.width / 2) {
                                            seekBy(-10_000)
                                            showRewindPulse = true
                                        } else {
                                            seekBy(10_000)
                                            showForwardPulse = true
                                        }
                                    }
                                }
                            )
                        }
                        .pointerInput(isLocked, portrait, isFullscreen, settingsOpen) {
                            // Landscape only: left third brightness, right third volume,
                            // middle swipe down leaves full screen.
                            if (!isLocked && !portrait && !settingsOpen) {
                                // Swipes from the top or bottom edge belong to the system bars.
                                val edge = 56.dp.toPx()
                                var zone = 0
                                var downBy = 0f
                                fun finishDrag() {
                                    brightnessHint = null
                                    volumeHint = null
                                    volumeAccum = 0f
                                }
                                detectVerticalDragGestures(
                                    onDragStart = { start ->
                                        downBy = 0f
                                        zone = when {
                                            start.y < edge || start.y > size.height - edge -> 0
                                            start.x < size.width / 3 -> 1
                                            start.x > size.width * 2 / 3 -> 2
                                            else -> 3
                                        }
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        if (zone == 1) {
                                            val win = activity?.window ?: return@detectVerticalDragGestures
                                            val lp = win.attributes
                                            var b = lp.screenBrightness
                                            if (b < 0f) b = 0.5f
                                            b = (b - dragAmount / 600f).coerceIn(0.02f, 1f)
                                            lp.screenBrightness = b
                                            win.attributes = lp
                                            brightnessHint = b
                                        } else if (zone == 2) {
                                            val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
                                            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                            volumeAccum += (-dragAmount / 15f)
                                            val step = volumeAccum.toInt()
                                            if (step != 0) {
                                                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                                                val next = (cur + step).coerceIn(0, max)
                                                am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                                volumeHint = next
                                                volumeAccum -= step
                                            }
                                        } else if (zone == 3) {
                                            downBy += dragAmount
                                        }
                                    },
                                    onDragEnd = {
                                        if (zone == 3 && isFullscreen && downBy >= 80.dp.toPx()) isFullscreen = false
                                        finishDrag()
                                    },
                                    onDragCancel = { finishDrag() }
                                )
                            }
                        },
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
                        }
                    },
                    update = { view ->
                        view.player = exoPlayer
                        view.keepScreenOn = isPlaying && continueConfirmed
                    }
                )

                if (isBuffering) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }

                brightnessHint?.let {
                    Text("Brightness " + (it * 100).toInt() + "%", color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(12.dp))
                }
                volumeHint?.let {
                    Text("Volume " + it, color = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp))
                }
                if (isFastForward) {
                    Text(
                        "2x speed",
                        color = Color.White,
                        modifier = Modifier.align(Alignment.TopCenter).padding(12.dp)
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showRewindPulse,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 32.dp),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    Icon(Icons.Filled.Replay10, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showForwardPulse,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 32.dp),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    Icon(Icons.Filled.Forward10, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = controlsVisible && !isLocked && !minimized,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f))) {
                        Row(
                            modifier = Modifier.align(Alignment.TopStart).fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { if (isFullscreen) isFullscreen = false else onBack() }) {
                                Icon(Icons.Filled.ExpandMore, contentDescription = "Back", tint = Color.White)
                            }
                            if (portrait) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                Text(
                                    title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = nameLines(1),
                                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                                )
                            }
                            if (adminMenuSlot != null) {
                                adminMenuSlot(current)
                            }
                            IconButton(onClick = { settingsOpen = true }) {
                                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = Color.White)
                            }
                        }

                        if (isFullscreen) {
                            Row(
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { isLocked = true }) {
                                    Icon(Icons.Filled.LockOpen, contentDescription = "Lock", tint = Color.White)
                                }
                                Text("Tap to Lock", color = Color.White, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(32.dp)
                        ) {
                            if (isFullscreen) {
                                IconButton(onClick = { seekBy(-10_000); showRewindPulse = true }) {
                                    Icon(Icons.Filled.Replay10, contentDescription = "Rewind 10s", tint = Color.White, modifier = Modifier.size(36.dp))
                                }
                            }
                            IconButton(
                                onClick = { if (isPlaying) exoPlayer.pause() else exoPlayer.play() },
                                modifier = Modifier.size(56.dp)
                            ) {
                                Icon(
                                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(48.dp)
                                )
                            }
                            if (isFullscreen) {
                                IconButton(onClick = { seekBy(10_000); showForwardPulse = true }) {
                                    Icon(Icons.Filled.Forward10, contentDescription = "Forward 10s", tint = Color.White, modifier = Modifier.size(36.dp))
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            val shownPos = if (isDraggingSeek) dragPositionMs else positionMs
                            val durSafe = durationMs.coerceAtLeast(1L)
                            IconButton(
                                onClick = { isFullscreen = !isFullscreen },
                                modifier = Modifier.align(Alignment.End).size(40.dp)
                            ) {
                                Icon(
                                    if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                    contentDescription = "Fullscreen",
                                    tint = Color.White
                                )
                            }
                            SeekBar(
                                playedFraction = (shownPos.toFloat() / durSafe.toFloat()).coerceIn(0f, 1f),
                                // A saved video has nothing to load, so no loaded line is shown offline.
                                bufferedFraction = if (offline) 0f else (bufferedMs.toFloat() / durSafe.toFloat()).coerceIn(0f, 1f),
                                onSeekStart = { isDraggingSeek = true },
                                onSeekChange = { f -> dragPositionMs = (f * durSafe).toLong() },
                                onSeekFinished = { f ->
                                    if (exoPlayer.duration > 0L) {
                                        val target = (f * exoPlayer.duration).toLong()
                                        exoPlayer.seekTo(target)
                                        positionMs = target
                                    }
                                    isDraggingSeek = false
                                },
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(formatTime(shownPos), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                if (isFullscreen) {
                                    TextButton(onClick = { settingsOpen = true }) {
                                        Text(speed.toString() + "x", color = Color.White)
                                    }
                                }
                                Text(formatTime(durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = isLocked,
                    modifier = Modifier.align(Alignment.CenterStart).padding(20.dp),
                    enter = fadeIn(), exit = fadeOut()
                ) {
                    IconButton(onClick = { isLocked = false }) {
                        Icon(Icons.Filled.Lock, contentDescription = "Unlock", tint = Color.White)
                    }
                }

                if (settingsOpen) {
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.2f))
                            .clickable { settingsOpen = false }
                    ) {
                        Column(
                            // A small card at the right side, only as wide as its text needs.
                            modifier = Modifier.align(Alignment.CenterEnd)
                                .padding(8.dp)
                                .width(168.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1C1C1E).copy(alpha = 0.72f))
                                .clickable(enabled = true) { }
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            if (available.size > 1) {
                                Text("Quality", color = Color.White, style = MaterialTheme.typography.titleSmall)
                                Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                    available.sortedByDescending { it.height }.forEach { v ->
                                        TextButton(onClick = {
                                            preferred = v.height
                                            playerError = null
                                            com.tgmedia.app.series.QualityStore.setPreferredHeight(context, v.height)
                                            settingsOpen = false
                                        }) {
                                            Text(if (v == chosen) "✓ " + v.label else v.label, color = Color.White)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            AudioSection(exoPlayer)
                            Text("Speed", color = Color.White, style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Column {
                                SPEEDS.forEach { sp ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth()
                                            .clickable { speed = sp; isFastForward = false; exoPlayer.setPlaybackSpeed(sp) }
                                            .padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(sp.toString() + "x", color = Color.White)
                                        if (sp == speed) Text("✓", color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }

                // "Continue Play?" gate for the very first (online) episode - drawn on top of
                // everything else in the player box, including the controls overlay, so nothing
                // underneath it is tappable until it is dismissed.
                if (showContinueOverlay && !continueConfirmed && !minimized) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Play Now?", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(16.dp))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .clickable { continueConfirmed = true }
                                    .padding(horizontal = 24.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.Black)
                                Spacer(Modifier.size(6.dp))
                                Text("Play", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            // Covers the video in the mini player so a tap expands it instead of reaching the player.
            if (floating) {
                FloatingControls(
                    playing = isPlaying && continueConfirmed,
                    progress = if (durationMs > 0L) positionMs.toFloat() / durationMs.toFloat() else 0f,
                    onPlayPause = {
                        if (!continueConfirmed) {
                            continueConfirmed = true
                        } else if (isPlaying) {
                            exoPlayer.pause()
                        } else {
                            exoPlayer.play()
                        }
                    },
                    onClose = onClose,
                    onExpand = onExpand,
                    onDrag = onFloatDrag,
                    onDragEnd = onFloatDragEnd,
                    modifier = Modifier.matchParentSize()
                )
            } else if (minimized) {
                Box(Modifier.matchParentSize().tapOrHold(onExpand, onFloat))
            }
        }
        if (minimized && !floating) {
            Column(
                modifier = Modifier.weight(1f).height(MINI_HEIGHT).tapOrHold(onExpand, onFloat).padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(title, color = look.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = if (playerError != null) "Playback error. Tap to open." else groupTitle
                if (!sub.isNullOrBlank()) {
                    Text(sub, color = look.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = {
                if (!continueConfirmed) {
                    continueConfirmed = true
                } else if (isPlaying) {
                    exoPlayer.pause()
                } else {
                    exoPlayer.play()
                }
            }) {
                Icon(
                    if (isPlaying && continueConfirmed) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = look.text
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Close player", tint = look.text)
            }
        }
        }

        if (!minimized && !isFullscreen && panelSlot != null) {
            panelSlot(Modifier.fillMaxWidth().weight(1f))
        } else if (!minimized && !isFullscreen && showGroupUi && allOpen) {
            AllEpisodesPanel(
                episodes = episodeInfos,
                currentId = current.messageId,
                onPlay = { playEpisode(it) },
                onClose = { allOpen = false },
                downloadSlot = downloadSlot,
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        } else if (!minimized && !isFullscreen && showGroupUi) {
            LazyColumn(
                state = groupListState,
                modifier = Modifier.fillMaxWidth().weight(1f).rubberBand(),
                contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!groupTitle.isNullOrBlank() || downloadSlot != null) {
                    item(key = "groupTitle") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!groupTitle.isNullOrBlank()) {
                                Text(
                                    text = groupTitle,
                                    color = look.text,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = nameLines(2),
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            downloadSlot?.let { slot ->
                                Spacer(Modifier.size(12.dp))
                                slot()
                            }
                        }
                    }
                }
                if (showSeasonDropdown) {
                    item(key = "seasonDropdown") {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            SeasonDropdown(
                                seasons = seasons,
                                selected = selectedSeason,
                                onSelect = { selectedSeason = it }
                            )
                        }
                    }
                }
                item(key = "episodeChips") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "chip_all") {
                            EpisodeChip(label = "All", selected = false) {
                                allOpen = true
                            }
                        }
                        items(visibleChips, key = { it.mediaItem.messageId }) { info ->
                            EpisodeChip(
                                label = info.label,
                                selected = info.mediaItem.messageId == current.messageId
                            ) {
                                playEpisode(info.itemIndex)
                            }
                        }
                    }
                }
                if (suggestions.isNotEmpty()) {
                    item(key = "suggestionsTitle") { SectionTitle("You may also like") }
                    itemsIndexed(suggestions.chunked(3), key = { rowIndex, _ -> "sugRow" + rowIndex }) { _, rowGroups ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowGroups.forEach { g ->
                                SuggestionPosterCard(
                                    group = g,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenGroup(g.id) }
                                )
                            }
                            repeat(3 - rowGroups.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Every episode number, season by season, scrolling up and down. Closed by X, "All" or Back. */
@Composable
private fun AllEpisodesPanel(
    episodes: List<EpisodeChipInfo>,
    currentId: Long,
    onPlay: (Int) -> Unit,
    onClose: () -> Unit,
    downloadSlot: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier
) {
    val look = LocalAppLook.current
    BackHandler { onClose() }
    // Episodes without a season number go last.
    val bySeason = episodes.groupBy { it.season }.entries.sortedBy { it.key ?: Int.MAX_VALUE }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            EpisodeChip(label = "All", selected = true, onClick = onClose)
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = look.text)
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(88.dp),
            modifier = Modifier.fillMaxWidth().weight(1f).rubberBand(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            bySeason.forEach { (season, list) ->
                if (bySeason.size > 1) {
                    item(key = "season_" + season, span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = season?.let { "Season " + it } ?: "Other",
                            color = look.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                items(list, key = { it.mediaItem.messageId }) { info ->
                    EpisodeChip(
                        label = info.label,
                        selected = info.mediaItem.messageId == currentId,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        onPlay(info.itemIndex)
                    }
                }
            }
        }
        // Online only: offline there is no download slot.
        downloadSlot?.let { slot ->
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                slot()
            }
        }
    }
}

@Composable
private fun SeasonDropdown(seasons: List<Int>, selected: Int?, onSelect: (Int) -> Unit) {
    val look = LocalAppLook.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .glassPressable(look.radius, TouchKind.Row, onClick = { expanded = true })
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = selected?.let { "Season " + it } ?: "All seasons",
                color = look.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.size(6.dp))
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Choose season", tint = look.text)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            seasons.forEach { s ->
                DropdownMenuItem(
                    text = { Text("Season " + s) },
                    onClick = {
                        expanded = false
                        onSelect(s)
                    }
                )
            }
        }
    }
}

@Composable
private fun EpisodeChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val look = LocalAppLook.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .then(
                if (selected) Modifier.background(look.accent).glassGloss(999.dp)
                else Modifier.glassChip(999.dp, look.text.copy(alpha = 0.08f))
            )
            .plainClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) look.onAccent else look.text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

/** Poster + title only, used for the "same kind" suggestions grid below the episode chips. */
@Composable
private fun SuggestionPosterCard(group: SeriesGroup, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val look = LocalAppLook.current
    val cover = rememberCover(group)
    Column(modifier = modifier.pressableTile(onClick = onClick)) {
        PosterImage(
            miniThumbnail = cover.mini,
            fileId = cover.fileId,
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            targetPx = 400,
            corner = LocalAppLook.current.scaled(14.dp)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = group.title,
            color = look.text,
            fontSize = 12.sp,
            maxLines = nameLines(2),
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SeekBar(
    playedFraction: Float,
    bufferedFraction: Float,
    onSeekStart: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = LocalAppLook.current.accent
    // fix1: pointerInput(Unit) below is only ever created once, so without this its gesture
    // handlers would keep calling the very first onSeekStart/onSeekChange/onSeekFinished lambdas
    // forever - closed over whatever duration/player existed at that first composition. That is
    // why the first touch could seek to 0:00 (duration not loaded yet) and why, after switching
    // episodes, a drag could still call seekTo on the old, released player. rememberUpdatedState
    // keeps these pointing at the latest lambdas (latest duration, latest player) on every touch.
    val currentOnSeekStart by rememberUpdatedState(onSeekStart)
    val currentOnSeekChange by rememberUpdatedState(onSeekChange)
    val currentOnSeekFinished by rememberUpdatedState(onSeekFinished)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(Unit) {
                var lastFrac = 0f
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        lastFrac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        currentOnSeekStart()
                        currentOnSeekChange(lastFrac)
                    },
                    onDragEnd = { currentOnSeekFinished(lastFrac) },
                    // A drag cut off by the system must also end, or the bar stays stuck.
                    onDragCancel = { currentOnSeekFinished(lastFrac) },
                    onHorizontalDrag = { change, _ ->
                        lastFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        currentOnSeekChange(lastFrac)
                    }
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { offset ->
                    val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    currentOnSeekStart()
                    currentOnSeekChange(f)
                    currentOnSeekFinished(f)
                })
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.25f))
        )
        Box(
            Modifier.fillMaxWidth(bufferedFraction.coerceIn(0f, 1f)).height(3.dp).clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.5f))
        )
        Box(
            Modifier.fillMaxWidth(playedFraction.coerceIn(0.0001f, 1f)),
            // Centred like the track behind it, so only one line shows.
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                    .background(accent)
            )
            Box(
                Modifier.align(Alignment.CenterEnd).size(12.dp).clip(CircleShape).background(accent)
            )
        }
    }
}
