package com.panzane.iptv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.panzane.iptv.MainActivity
import com.panzane.iptv.app
import com.panzane.iptv.cast.CastDevice
import com.panzane.iptv.cast.RemoteState
import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.NowNext
import com.panzane.iptv.data.PlaylistRepository
import com.panzane.iptv.data.favoriteChannels
import com.panzane.iptv.data.isFinished
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** [onChannel] gets each channel watched, and its category when another one was chosen here. */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(entryId: Int, fromFavorites: Boolean, onChannel: (Entry, category: String?) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val repo = app.repository
    val hub = app.castHub
    val library = repo.library
    var currentId by rememberSaveable { mutableIntStateOf(entryId) }
    // The one zapping goes through: null for the group of the channel that was opened
    val initialCategory = if (fromFavorites) FAVORITES else null
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    val entry = library.entry(currentId) ?: app.replay.entry(currentId)
    val connected by hub.connected.collectAsState()
    val remote by hub.remote.collectAsState()

    if (entry == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Flux introuvable") }
        return
    }

    LaunchedEffect(entry.id, category) { if (entry.isLive) onChannel(entry, category.takeIf { it != initialCategory }) }

    // For a channel, those to choose from: the favorites if any, then each group
    val categories = remember(entry.id) {
        if (!entry.isLive) return@remember emptyList()
        val favorites = library.favoriteChannels(repo.favorites.value, repo.favoriteOrder.value)
        listOfNotNull(ChannelCategory(FAVORITES, favorites).takeIf { favorites.isNotEmpty() }) +
            library.liveByGroup.map { (group, channels) -> ChannelCategory(group, channels) }
    }
    // Channels of the category (zapping), or episodes of the same series (next episode).
    val siblings = remember(entry.id, category) {
        when (entry.type) {
            ContentType.LIVE -> categories.find { it.key == (category ?: entry.group) }?.channels.orEmpty()
            ContentType.SERIES -> library.series(entry.seriesName ?: entry.name)?.episodes ?: listOf(entry)
            ContentType.MOVIE -> listOf(entry)
        }
    }
    val index = siblings.indexOfFirst { it.id == entry.id }
    val previous = siblings.getOrNull(index - 1)
    val next = siblings.getOrNull(index + 1)

    // ------------------------------------------------------------ local player

    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(app.http).setUserAgent(PlaylistRepository.USER_AGENT)
    }
    val player = remember {
        // Many channels have MP2 sound, which most phones can't decode: FFmpeg takes over when the phone can't.
        val renderers = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            // Some files have MP2 sound announced as MP3, on which the phone's MP3 decoder fails: FFmpeg reads both
            .setMediaCodecSelector { mimeType, secure, tunneling ->
                if (mimeType == MimeTypes.AUDIO_MPEG && FfmpegLibrary.supportsFormat(mimeType)) emptyList()
                else MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            }
        ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(
                DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 60_000, 1_500, 3_000).build()
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
    }
    var error by remember { mutableStateOf<String?>(null) }
    var loadedUrl by remember { mutableStateOf<String?>(null) }

    fun saveProgress() {
        val url = loadedUrl ?: return
        val played = app.entryByUrl(url) ?: return
        if (!played.isLive && player.duration != C.TIME_UNSET) {
            repo.saveProgress(played, player.currentPosition, player.duration)
        }
    }

    val currentEntry by rememberUpdatedState(entry)
    val nextEntry by rememberUpdatedState(next)
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition(); player.prepare(); return
                }
                error = when (e.errorCode) {
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                        when (val code = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode) {
                            401, 403 -> "Accès refusé par le serveur ($code) : abonnement expiré, ou flux déjà ouvert sur un autre appareil ?"
                            404, 400, 410 -> "Ce contenu n'est pas disponible chez le fournisseur (erreur $code)"
                            429, 509, 512 -> "Trop de connexions : ferme la lecture sur tes autres appareils puis réessaie (erreur $code)"
                            else -> "Le serveur a refusé le flux (erreur ${code ?: "HTTP"})"
                        }
                    }
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Connexion au serveur impossible"
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "Format vidéo non supporté par ce téléphone"
                    else -> "Lecture impossible (${e.errorCodeName})"
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) error = null
                val upNext = nextEntry
                if (state == Player.STATE_ENDED && currentEntry.type == ContentType.SERIES) {
                    // A known duration tells a stream that was cut from one that is over: see saveProgress
                    if (player.duration == C.TIME_UNSET) repo.setWatched(listOf(currentEntry), true) else saveProgress()
                    if (upNext != null) currentId = upNext.id
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    DisposableEffect(Unit) {
        onDispose {
            saveProgress()
            player.release()
        }
    }

    // Pause when the app goes to the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { saveProgress(); player.pause() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isCasting = connected != null

    // Start / switch playback, locally or on the TV.
    LaunchedEffect(entry.id, isCasting) {
        if (isCasting) {
            // Hand the current position over to the TV.
            val start = when {
                entry.isLive -> 0L
                loadedUrl == entry.url && player.currentPosition > 0 -> player.currentPosition
                else -> repo.resumePosition(entry.url)
            }
            saveProgress()
            player.stop()
            loadedUrl = null
            if (remote.entryUrl != entry.url) hub.play(entry, start)
            return@LaunchedEffect
        }
        // Local playback (also when coming back from the TV: the TV position was saved as resume point).
        val start = if (entry.isLive) 0L else repo.resumePosition(entry.url)
        saveProgress()
        error = null
        val headers = buildMap { entry.referrer?.let { put("Referer", it) } }
        dataSourceFactory.setUserAgent(entry.userAgent ?: PlaylistRepository.USER_AGENT)
        dataSourceFactory.setDefaultRequestProperties(headers)
        val item = MediaItem.Builder().setUri(entry.url).apply {
            if ("m3u8" in entry.url.lowercase()) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(entry.name).build()).build()
        player.setMediaItem(item, start)
        player.prepare()
        player.playWhenReady = true
        loadedUrl = entry.url
        if (start > 0) Toast.makeText(context, "Reprise à ${formatDuration(start)}", Toast.LENGTH_SHORT).show()
    }

    // For the other devices, which may take over before the player is left here
    LaunchedEffect(entry.id, isCasting) {
        while (!isCasting && !entry.isLive) {
            delay(SAVE_EVERY_MS)
            if (player.isPlaying && !isFinished(player.currentPosition, player.duration)) saveProgress()
        }
    }

    val onAir = rememberNowNext(entry)

    // The playlist only has the name of the show
    val show = entry.seriesName?.takeIf { entry.type == ContentType.SERIES }?.let(library::series)
    val titles by app.titles.titles.collectAsState()
    val episodeName = rememberEpisodeNames(show?.let { titles[app.titles.query(it).key]?.tmdbId }, entry.season ?: 1)[entry.episode]

    FullscreenEffect(enabled = !isCasting)

    if (isCasting) {
        RemoteControl(
            entry = entry, episodeName = episodeName, onAir = onAir,
            device = connected!!,
            remote = remote,
            hasPrevious = previous != null, hasNext = next != null,
            onPrevious = { previous?.let { currentId = it.id } },
            onNext = { next?.let { currentId = it.id } },
            onBack = onBack,
            onReplay = { hub.play(entry, if (entry.isLive) 0 else repo.resumePosition(entry.url)) },
        )
    } else {
        LocalPlayer(
            player = player, entry = entry, episodeName = episodeName, onAir = onAir, error = error,
            categories = categories, category = category ?: entry.group,
            onChannel = { channel, chosen ->
                if (chosen != (category ?: entry.group)) category = chosen
                currentId = channel.id
            },
            hasPrevious = previous != null, hasNext = next != null,
            onPrevious = { previous?.let { currentId = it.id } },
            onNext = { next?.let { currentId = it.id } },
            onRetry = { error = null; player.prepare(); player.play() },
            onBack = onBack,
        )
    }
}

private val ARROWS_AND_OK = setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
)
private val LEFT_AND_RIGHT = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
private const val SAVE_EVERY_MS = 30_000L
private const val CHANNEL_NAME_MS = 4_000L
private const val CHANNEL_LIST_MS = 10_000L
private val MEDIA_KEYS = setOf(
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
)

/** Landscape + hidden system bars while the video plays on the phone. */
@Composable
private fun FullscreenEffect(enabled: Boolean) {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(enabled) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (enabled) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LocalPlayer(
    player: ExoPlayer, entry: Entry, episodeName: String?, onAir: NowNext?, error: String?,
    categories: List<ChannelCategory>, category: String, onChannel: (Entry, category: String) -> Unit,
    hasPrevious: Boolean, hasNext: Boolean,
    onPrevious: () -> Unit, onNext: () -> Unit, onRetry: () -> Unit, onBack: () -> Unit,
) {
    // A channel watched with a remote: up and down change the channel, and the controls only come with OK
    val input = LocalInputModeManager.current
    val zapping = remember { entry.isLive && input.inputMode == InputMode.Keyboard }
    var controlsVisible by remember { mutableStateOf(!zapping) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    // Back hides the controls, then shows the channels if there are any, then leaves
    var choosing by remember { mutableStateOf(false) }
    var shownCategory by remember { mutableIntStateOf(0) }
    var categoryMoved by remember { mutableStateOf(false) } // since the list opened
    // The list closes by itself when nothing is done: counts the keys and touches it gets
    var listActions by remember { mutableIntStateOf(0) }
    if (choosing) LaunchedEffect(listActions) {
        delay(CHANNEL_LIST_MS)
        choosing = false
    }
    val categoryCount by rememberUpdatedState(categories.size)
    fun choose() {
        shownCategory = categories.indexOfFirst { it.key == category }.coerceAtLeast(0)
        categoryMoved = false
        choosing = true
    }
    fun moveCategory(by: Int) {
        shownCategory = (shownCategory + by).mod(categoryCount)
        categoryMoved = true
    }
    val closing = controlsVisible && error == null && !choosing
    BackHandler(closing) {
        playerView?.hideController()
        controlsVisible = false
    }
    BackHandler(categories.isNotEmpty() && !choosing && !closing) { choose() }
    val currentError by rememberUpdatedState(error)
    val isLive by rememberUpdatedState(entry.isLive)
    val goToPrevious by rememberUpdatedState(onPrevious)
    val goToNext by rememberUpdatedState(onNext)
    val activity = LocalContext.current.findActivity() as? MainActivity
    // Once its controls are hidden the video no longer has the selection: get the remote's keys from the activity
    DisposableEffect(activity, playerView) {
        val view = playerView
        activity?.onKey = { event ->
            if (choosing) listActions++
            val zap = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> goToPrevious
                KeyEvent.KEYCODE_DPAD_DOWN -> goToNext
                else -> null
            }
            when {
                view == null -> false
                choosing && event.keyCode in LEFT_AND_RIGHT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) moveCategory(if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                    true
                }
                choosing && event.keyCode in ARROWS_AND_OK -> false // for the list
                // Also when a channel doesn't work, to move on to another one
                isLive && zap != null && !view.isControllerFullyVisible -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) zap()
                    true
                }
                currentError != null -> false
                event.keyCode in MEDIA_KEYS -> view.dispatchMediaKeyEvent(event)
                event.keyCode !in ARROWS_AND_OK || view.isControllerFullyVisible -> false
                isLive && event.keyCode in LEFT_AND_RIGHT -> true
                else -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        view.requestFocus()
                        view.showController()
                    }
                    true
                }
            }
        }
        onDispose { activity?.onKey = null }
    }
    // Give the selection back as soon as the player is left: if the video still had it when removed, at the end of
    // the transition, Android would select the first item of the list instead of the one that was opened
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, playerView) {
        val view = playerView
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                view?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                view?.isFocusable = true
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                view?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                view?.isFocusable = false
                view?.findFocus()?.clearFocus()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    controllerAutoShow = !zapping
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    this.player = player
                    playerView = this
                    defaultFocusHighlightEnabled = false // a grey veil over the video
                    keepScreenOn = true
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowSubtitleButton(true)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                        controlsVisible = v == View.VISIBLE
                    })
                }
            },
            update = { view ->
                view.setShowFastForwardButton(!entry.isLive)
                view.setShowRewindButton(!entry.isLive)
                view.useController = error == null && !choosing // otherwise it takes the selection from "Réessayer" or the list
            },
            modifier = Modifier.fillMaxSize(),
        )
        if ((controlsVisible || error != null) && !choosing) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).systemBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { if (categories.isNotEmpty()) choose() else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(entry.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    if (onAir != null) OnAir(onAir, Color.White, MaterialTheme.typography.bodyMedium)
                    else Text(episodeName ?: entry.group, color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (hasPrevious) IconButton(onClick = onPrevious) {
                    Icon(Icons.Default.SkipPrevious, if (entry.isLive) "Chaîne précédente" else "Épisode précédent", tint = Color.White)
                }
                if (hasNext) IconButton(onClick = onNext) {
                    Icon(Icons.Default.SkipNext, if (entry.isLive) "Chaîne suivante" else "Épisode suivant", tint = Color.White)
                }
                CastButton(tint = Color.White)
            }
        }
        if (zapping) {
            var nameVisible by remember { mutableStateOf(true) }
            LaunchedEffect(entry.id, onAir) { // a little longer once the programme is known, and again when it changes
                nameVisible = true
                delay(CHANNEL_NAME_MS)
                nameVisible = false
            }
            if (nameVisible && !controlsVisible && !choosing && error == null) {
                Column(
                    Modifier.align(Alignment.BottomStart).padding(48.dp).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                ) {
                    Text(entry.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.headlineSmall)
                    if (onAir != null) OnAir(onAir, Color.White, MaterialTheme.typography.titleMedium)
                    else Text(entry.group, color = Color.White.copy(alpha = 0.7f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (choosing) {
            // There may be fewer of them since it opened, if the favorites were emptied from another device
            val shown = categories[shownCategory.coerceAtMost(categories.lastIndex)]
            ChannelList(
                shown, entry.id, fromTop = categoryMoved,
                onMove = if (categories.size > 1) ::moveCategory else null,
                onSelect = { choosing = false; onChannel(it, shown.key) },
                onDismiss = { choosing = false },
                onTouch = { listActions++ },
            )
        } else if (error != null) {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(error, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                val retry = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    // Not when the error comes while leaving the player
                    val shown = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    if (shown && input.inputMode == InputMode.Keyboard) runCatching { retry.requestFocus() }
                }
                Button(onClick = onRetry, Modifier.focusRequester(retry).focusFrame(ButtonDefaults.shape)) { Text("Réessayer") }
            }
        }
    }
}

/** What is on this channel, kept up to date when the programme changes. Null when unknown, or not a channel. */
@Composable
fun rememberNowNext(entry: Entry): NowNext? {
    val replay = LocalContext.current.app.replay
    val onAir by produceState<NowNext?>(null, entry.id) {
        value = null
        while (entry.isLive) {
            value = replay.nowNext(entry)
            val change = value?.let { it.current?.stop ?: it.next?.start } ?: break
            delay((change * 1000 - System.currentTimeMillis()).coerceAtLeast(0) + 1_000)
        }
    }
    return onAir
}

private val HOUR = DateTimeFormatter.ofPattern("HH:mm")

/** The programme being shown, and the next one. */
@Composable
private fun OnAir(onAir: NowNext, color: Color, style: TextStyle) {
    fun hour(seconds: Long) = HOUR.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))
    onAir.current?.let {
        Text("${hour(it.start)} – ${hour(it.stop)}  ${it.title}", color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style)
    }
    onAir.next?.let {
        Text("Ensuite à ${hour(it.start)} : ${it.title}", color = color.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = style)
    }
}

@Composable
private fun RemoteControl(
    entry: Entry, episodeName: String?, onAir: NowNext?, device: CastDevice, remote: RemoteState,
    hasPrevious: Boolean, hasNext: Boolean,
    onPrevious: () -> Unit, onNext: () -> Unit, onBack: () -> Unit, onReplay: () -> Unit,
) {
    val hub = LocalContext.current.app.castHub
    var choosingTracks by remember { mutableStateOf(false) }
    if (choosingTracks) TracksDialog(remote, onSelect = hub::selectTrack, onDismiss = { choosingTracks = false })
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
            Spacer(Modifier.weight(1f))
            CastButton()
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.size(width = 220.dp, height = if (entry.isLive || entry.isReplay) 140.dp else 300.dp)
                    .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.CastConnected, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                if (entry.logo != null) {
                    AsyncImage(entry.logo, null, Modifier.fillMaxSize(),
                        contentScale = if (entry.isLive || entry.isReplay) ContentScale.Fit else ContentScale.Crop)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(entry.name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2)
            if (onAir != null) OnAir(onAir, MaterialTheme.colorScheme.onSurface, MaterialTheme.typography.bodyMedium)
            if (episodeName != null) Text(episodeName, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, maxLines = 2)
            Text("Lecture sur ${device.name}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(24.dp))

            if (remote.entryUrl == entry.url && !remote.isLive && remote.durationMs > 0) {
                var dragging by remember { mutableStateOf(false) }
                var dragValue by remember { mutableFloatStateOf(0f) }
                var lastSeek by remember { mutableLongStateOf(0L) }
                Slider(
                    value = if (dragging) dragValue else remote.positionMs.toFloat().coerceIn(0f, remote.durationMs.toFloat()),
                    onValueChange = { dragging = true; dragValue = it },
                    onValueChangeFinished = { dragging = false; lastSeek = dragValue.toLong(); hub.seekTo(lastSeek) },
                    valueRange = 0f..remote.durationMs.toFloat(),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatDuration(if (dragging) dragValue.toLong() else remote.positionMs), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(formatDuration(remote.durationMs), style = MaterialTheme.typography.labelSmall)
                }
            } else if (remote.isBuffering) {
                CircularProgressIndicator()
            }
            Spacer(Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onPrevious, enabled = hasPrevious) { Icon(Icons.Default.SkipPrevious, "Précédent") }
                if (!entry.isLive) IconButton(onClick = { hub.seekBy(-10_000) }) { Icon(Icons.Default.Replay10, "-10 s") }
                FilledIconButton(onClick = {
                    if (remote.entryUrl == entry.url) hub.togglePause() else onReplay()
                }, modifier = Modifier.size(64.dp)) {
                    Icon(
                        if (remote.entryUrl == entry.url && remote.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        "Lecture/pause", Modifier.size(36.dp),
                    )
                }
                if (!entry.isLive) IconButton(onClick = { hub.seekBy(30_000) }) { Icon(Icons.Default.Forward30, "+30 s") }
                IconButton(onClick = onNext, enabled = hasNext) { Icon(Icons.Default.SkipNext, "Suivant") }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = hub::volumeDown) { Icon(Icons.AutoMirrored.Filled.VolumeDown, "Volume -") }
                IconButton(onClick = hub::stopMedia) { Icon(Icons.Default.Stop, "Arrêter") }
                IconButton(onClick = hub::volumeUp) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Volume +") }
                IconButton(onClick = { choosingTracks = true }, enabled = remote.entryUrl == entry.url) {
                    Icon(Icons.Default.Subtitles, "Langue et sous-titres")
                }
            }
        }
        OutlinedButton(
            onClick = { hub.disconnect() },
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            Icon(Icons.Default.PhoneAndroid, null); Spacer(Modifier.size(8.dp)); Text("Regarder sur le téléphone")
        }
    }
}
