package com.tgmedia.app.ui.home

import com.tgmedia.app.network.NetworkStatus
import com.tgmedia.app.config.ConfigRepository
import com.tgmedia.app.series.EpisodeBadge
import com.tgmedia.app.series.HomeConfig
import com.tgmedia.app.series.SeriesGroup
import com.tgmedia.app.series.SeriesRepository
import com.tgmedia.app.telegram.ChannelRepository
import com.tgmedia.app.telegram.ChannelState
import com.tgmedia.app.telegram.MediaItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the live Home is drawn from, held still while a new load is running. */
data class HomeData(
    val state: ChannelState,
    val series: List<SeriesGroup>,
    val home: HomeConfig,
    val badges: Map<Long, EpisodeBadge>,
    val latest: List<MediaItem>?
)

/**
 * Loads Home in four steps (channel, edited titles, groups, latest episodes) and counts 0..100%.
 * It lives outside the screen, so changing tabs does not stop a running load.
 */
object HomeLoader {
    private const val TIMEOUT_MS = 45_000L
    private const val STEP = 25

    private val scope = MainScope()
    private var job: Job? = null

    /** null when nothing is loading. */
    private val _percent = MutableStateFlow<Int?>(null)
    val percent: StateFlow<Int?> = _percent.asStateFlow()

    /** The old Home, shown until the new one is complete. null on the very first load. */
    private val _frozen = MutableStateFlow<HomeData?>(null)
    val frozen: StateFlow<HomeData?> = _frozen.asStateFlow()

    private val _latest = MutableStateFlow<List<MediaItem>?>(null)
    val latest: StateFlow<List<MediaItem>?> = _latest.asStateFlow()

    /** True after one complete load in this session. */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    // Set when the internet drops, so Home reloads once it is back.
    private var wasOffline = false
    private var latestIds: List<Long>? = null

    init {
        scope.launch {
            NetworkStatus.online.collect { if (!it) wasOffline = true }
        }
    }

    fun takeWasOffline(): Boolean {
        val result = wasOffline
        wasOffline = false
        return result
    }

    fun fetchLatest() {
        val ids = SeriesRepository.home.value.latest
        if (ids == null) {
            latestIds = null
            _latest.value = null
        } else if (ids != latestIds || _latest.value == null) {
            latestIds = ids
            ChannelRepository.fetchByIds(ids) { _latest.value = it }
        }
    }

    fun load(old: HomeData?, onFailed: () -> Unit) {
        if (_percent.value != null) return
        _frozen.value = old
        _percent.value = 0
        job = scope.launch {
            var done = 0
            var shown = 0

            // Counts up one by one. Between two steps it creeps forward slowly.
            val counter = launch {
                var waited = 0
                while (true) {
                    val floor = done * STEP
                    if (shown < floor) {
                        // Catch up quickly with real progress instead of one by one.
                        shown += (floor - shown + 3) / 4
                        waited = 0
                    } else if (done < 4 && shown < floor + STEP - 1) {
                        waited += 20
                        if (waited >= 300) {
                            shown++
                            waited = 0
                        }
                    }
                    _percent.value = shown
                    delay(16)
                }
            }

            val ok = withTimeoutOrNull(TIMEOUT_MS) {
                val channel = CompletableDeferred<Boolean>()
                val titles = CompletableDeferred<Boolean>()
                val groups = CompletableDeferred<Boolean>()

                launch {
                    val result = if (ChannelRepository.state.value is ChannelState.Ready) {
                        val refreshed = CompletableDeferred<Boolean>()
                        ChannelRepository.refresh { refreshed.complete(it) }
                        refreshed.await()
                    } else {
                        ChannelRepository.connect()
                        val end = ChannelRepository.state.first { s ->
                            s !is ChannelState.Loading && !(s is ChannelState.Ready &&
                                s.items.isEmpty() && !s.endReached && s.error == null)
                        }
                        end is ChannelState.Ready && end.error == null
                    }
                    done++
                    channel.complete(result)
                }
                ConfigRepository.refresh { done++; titles.complete(it) }
                SeriesRepository.refresh { done++; groups.complete(it) }

                val channelOk = channel.await()
                val titlesOk = titles.await()
                val groupsOk = groups.await()
                if (!channelOk || !titlesOk || !groupsOk) return@withTimeoutOrNull false

                val ids = SeriesRepository.home.value.latest
                if (ids == null) {
                    _latest.value = null
                } else {
                    val items = CompletableDeferred<List<MediaItem>>()
                    ChannelRepository.fetchByIds(ids) { items.complete(it) }
                    _latest.value = items.await()
                }
                done++
                true
            } ?: false

            if (ok) {
                done = 4
                while (shown < 100) delay(20)
                delay(100)
                _loaded.value = true
            }
            counter.cancel()
            _percent.value = null
            _frozen.value = null
            if (!ok) onFailed()
        }
    }

    fun reset() {
        job?.cancel()
        job = null
        _percent.value = null
        _frozen.value = null
        _latest.value = null
        latestIds = null
        _loaded.value = false
    }
}
