package com.panzane.iptv.cast

import android.content.Context
import android.net.Uri
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.PlaylistRepository
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.CastStatusCodes
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.URI

enum class DeviceKind { CHROMECAST, DLNA }

/** A device the user can pick in the cast dialog. */
data class CastDevice(val id: String, val name: String, val kind: DeviceKind, val detail: String?)

data class RemoteState(
    val title: String? = null,
    val entryUrl: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isLive: Boolean = false,
    val audio: TrackMenu = TrackMenu(),
    val text: TrackMenu = TrackMenu(),
    /** The stream has subtitles, but this device has no way to show them. */
    val textUnsupported: Boolean = false,
)

/** Tracks of one kind; [selected] is null when there is none, or when it isn't known. */
data class TrackMenu(val tracks: List<StreamTrack> = emptyList(), val selected: Long? = null)

/**
 * One entry point for both casting technologies:
 *  - Google Cast (Chromecast, Google TV, Android TV) through the Cast SDK and its Default Media Receiver;
 *  - DLNA/UPnP renderers (Samsung, LG, Sony... TVs) through SSDP + SOAP.
 */
class CastHub(private val context: Context, http: OkHttpClient) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dlnaDiscovery = DlnaDiscovery(context, http)
    private val dlna = DlnaController(http)
    private val relay = StreamRelay(http)

    private val castContext: CastContext? = try {
        @Suppress("DEPRECATION")
        CastContext.getSharedInstance(context)
    } catch (e: Exception) {
        CastLog.w("Google Cast unavailable (no Play Services?)", e)
        null
    }
    private val router = MediaRouter.getInstance(context)
    private val castSelector = MediaRouteSelector.Builder()
        .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
        .build()

    private val castRoutes = MutableStateFlow<List<CastDevice>>(emptyList())
    private val dlnaDevices = MutableStateFlow<Map<String, DlnaDevice>>(emptyMap())
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _connected = MutableStateFlow<CastDevice?>(null)
    /** The device currently driven, or null when playing on the phone. */
    val connected: StateFlow<CastDevice?> = _connected.asStateFlow()

    private val _connecting = MutableStateFlow<CastDevice?>(null)
    val connecting: StateFlow<CastDevice?> = _connecting.asStateFlow()

    private val _remote = MutableStateFlow(RemoteState())
    val remote: StateFlow<RemoteState> = _remote.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors

    private var discoveryJob: Job? = null
    private var discoveryClients = 0
    private var pollJob: Job? = null
    private var loadJob: Job? = null
    /** Relay address last given to the Chromecast. */
    private var castUrl: String? = null
    private var currentEntry: Entry? = null
    /** Incremented for each stream: tells apart the late answers of the previous one. */
    private var relayGeneration = 0
    private var relayTracks: FoundTracks? = null
    private var trackChoice = TrackChoice()
    private var currentDlna: DlnaDevice? = null
    private var reportedIdleError = false
    private var lastLoggedState: String? = null

    /** Show [message] to the user and keep a trace of it in the logs. */
    private fun reportError(message: String) {
        CastLog.w("error shown to user: ${CastLog.redactAll(message)}")
        _errors.tryEmit(message)
    }

    /** Status updates arrive every second: only log the changes. */
    private fun logState(state: String) {
        if (state == lastLoggedState) return
        lastLoggedState = state
        CastLog.d(state)
    }

    // ---------------------------------------------------------------- discovery

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshCastRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshCastRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshCastRoutes()
    }

    private fun refreshCastRoutes() {
        castRoutes.value = router.routes
            .filter { !it.isDefaultOrBluetooth && it.isEnabled && it.matchesSelector(castSelector) }
            .map { CastDevice(it.id, it.name, DeviceKind.CHROMECAST, it.description) }
        publishDevices()
    }

    private fun publishDevices() {
        _devices.value = castRoutes.value + dlnaDevices.value.values
            .sortedBy { it.name.lowercase() }
            .map { CastDevice(it.location, it.name, DeviceKind.DLNA, "DLNA") }
    }

    /** Call when the device picker is shown; balanced by [stopDiscovery]. */
    fun startDiscovery() {
        if (discoveryClients++ > 0) return
        CastLog.d("---- cast dialog opened (Google Cast available=${castContext != null})")
        if (castContext != null) {
            router.addCallback(castSelector, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
            refreshCastRoutes()
        }
        discoveryJob = scope.launch {
            dlnaDiscovery.discover().collect { device ->
                CastLog.d("DLNA device found: ${device.name} avTransport=${device.avTransportUrl}")
                dlnaDevices.update { it + (device.location to device) }
                publishDevices()
            }
        }
    }

    fun stopDiscovery() {
        if (--discoveryClients > 0) return
        discoveryClients = 0
        CastLog.d("cast dialog closed, devices: ${_devices.value.joinToString { "${it.name} (${it.kind})" }.ifEmpty { "none" }}")
        router.removeCallback(routerCallback)
        discoveryJob?.cancel()
        discoveryJob = null
    }

    // ---------------------------------------------------------------- connection

    fun connect(device: CastDevice) {
        CastLog.d("connect: ${device.name} (${device.kind})")
        disconnect()
        when (device.kind) {
            DeviceKind.CHROMECAST -> {
                val route = router.routes.firstOrNull { it.id == device.id }
                if (route == null) {
                    reportError("${device.name} n'est plus disponible"); return
                }
                _connecting.value = device
                router.selectRoute(route) // the Cast SDK opens the session; see sessionListener
            }
            DeviceKind.DLNA -> {
                currentDlna = dlnaDevices.value[device.id] ?: run {
                    CastLog.w("connect: DLNA device no longer known"); return
                }
                _connected.value = device
            }
        }
    }

    fun disconnect() {
        CastLog.d("disconnect: was connected to ${_connected.value?.name}")
        pollJob?.cancel()
        stopRelay()
        val dev = currentDlna
        if (dev != null) {
            scope.launch { runCatching { dlna.stop(dev) } }
            currentDlna = null
        }
        castContext?.sessionManager?.endCurrentSession(true)
        _connected.value = null
        _connecting.value = null
        _remote.value = RemoteState()
    }

    private val castSession: CastSession? get() = castContext?.sessionManager?.currentCastSession
    private val castClient: RemoteMediaClient? get() = castSession?.remoteMediaClient

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            CastLog.d("session started")
            onCastConnected(session)
        }
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            CastLog.d("session resumed (wasSuspended=$wasSuspended)")
            onCastConnected(session)
        }
        override fun onSessionEnded(session: CastSession, error: Int) {
            CastLog.d("session ended: ${codeName(error)}")
            onCastDisconnected()
        }
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            CastLog.w("session start failed: ${codeName(error)}")
            _connecting.value = null
            reportError("Connexion au Chromecast impossible (code $error)")
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            CastLog.w("session resume failed: ${codeName(error)}")
            onCastDisconnected()
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) = CastLog.w("session suspended: reason=$reason")
        override fun onSessionStarting(session: CastSession) = CastLog.d("session starting")
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
    }

    private val mediaCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = updateCastState()
        override fun onMetadataUpdated() = updateCastState()
        override fun onMediaError(error: MediaError) = CastLog.w("receiver media error: ${describe(error)}")
    }

    private val progressListener = RemoteMediaClient.ProgressListener { _, _ -> updateCastState() }

    init {
        castContext?.sessionManager?.addSessionManagerListener(sessionListener, CastSession::class.java)
        castSession?.let { onCastConnected(it) }
    }

    private fun onCastConnected(session: CastSession) {
        val name = session.castDevice?.friendlyName ?: "Chromecast"
        CastLog.d("connected to $name model=${session.castDevice?.modelName} client=${session.remoteMediaClient != null}")
        _connecting.value = null
        _connected.value = CastDevice(session.castDevice?.deviceId ?: name, name, DeviceKind.CHROMECAST, null)
        session.remoteMediaClient?.apply {
            unregisterCallback(mediaCallback)
            registerCallback(mediaCallback)
            removeProgressListener(progressListener)
            addProgressListener(progressListener, 1000)
        }
        updateCastState()
    }

    private fun onCastDisconnected() {
        if (_connected.value?.kind == DeviceKind.CHROMECAST) {
            stopRelay()
            _connected.value = null
            _remote.value = RemoteState()
        }
        _connecting.value = null
    }

    private fun updateCastState() {
        val client = castClient ?: return
        val info = client.mediaInfo
        logState("receiver state: ${playerStateName(client.playerState)} idleReason=${idleReasonName(client.idleReason)}")
        _remote.update {
            it.copy(
                title = info?.metadata?.getString(MediaMetadata.KEY_TITLE) ?: it.title,
                isPlaying = client.isPlaying,
                isBuffering = client.isBuffering || client.isLoadingNextItem,
                positionMs = client.approximateStreamPosition,
                durationMs = client.streamDuration.coerceAtLeast(0),
                isLive = info?.streamType == MediaInfo.STREAM_TYPE_LIVE,
            )
        }
        updateTracks()
        // Over, stopped from the TV or failed. Statuses of the previous stream may still arrive: check the address.
        val ended = client.playerState == MediaStatus.PLAYER_STATE_IDLE && client.idleReason in listOf(
            MediaStatus.IDLE_REASON_FINISHED, MediaStatus.IDLE_REASON_CANCELED, MediaStatus.IDLE_REASON_ERROR,
        )
        if (ended && castUrl != null && info?.contentUrl == castUrl) stopRelay()
        val failed = client.playerState == MediaStatus.PLAYER_STATE_IDLE &&
            client.idleReason == MediaStatus.IDLE_REASON_ERROR
        if (failed && !reportedIdleError) {
            reportError("Le Chromecast n'arrive pas à lire ce flux (format non supporté ?)")
        }
        reportedIdleError = failed
    }

    // ---------------------------------------------------------------- playback

    /** Send [entry] to the connected device, starting at [startMs]. */
    fun play(entry: Entry, startMs: Long = 0) = play(entry, startMs, TrackChoice(), null)

    private fun play(entry: Entry, startMs: Long, choice: TrackChoice, known: FoundTracks?) {
        val device = _connected.value ?: run { CastLog.w("play ignored: no device connected"); return }
        val mime = guessMimeType(entry.url, entry.isLive)
        CastLog.d(
            "play: \"${entry.name}\" on ${device.name} (${device.kind}) url=${CastLog.redact(entry.url)} mime=$mime " +
                "live=${entry.isLive} startMs=$startMs customUserAgent=${entry.userAgent != null} referrer=${entry.referrer != null}"
        )
        _remote.value = RemoteState(
            title = entry.name, entryUrl = entry.url, isBuffering = true, isLive = entry.isLive, positionMs = startMs,
        )
        stopRelay()
        currentEntry = entry
        trackChoice = choice
        relayTracks = known
        updateTracks()
        when (device.kind) {
            DeviceKind.CHROMECAST -> {
                val client = castClient ?: run { CastLog.w("play ignored: no RemoteMediaClient"); return }
                val metadata = MediaMetadata(
                    if (entry.isLive) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE
                ).apply {
                    putString(MediaMetadata.KEY_TITLE, entry.name)
                    putString(MediaMetadata.KEY_SUBTITLE, entry.group)
                    entry.logo?.let { addImage(WebImage(Uri.parse(it))) }
                }
                // The Default Media Receiver can't play raw MPEG-TS: ask Xtream servers for HLS instead.
                val url = if (entry.isLive) xtreamHlsUrl(entry.url) ?: entry.url else entry.url
                val castMime = guessMimeType(url, entry.isLive)
                loadJob = scope.launch {
                    try {
                        val relayed = startRelay(entry, url, castMime, castSession?.castDevice?.inetAddress?.hostAddress)
                        castUrl = relayed
                        loadOnCast(client, entry, relayed, castMime, metadata, startMs)
                    } catch (e: IOException) {
                        CastLog.w("relay failed", e)
                        stopRelay()
                        _remote.update { it.copy(isBuffering = false) }
                        reportError(e.message ?: "Diffusion impossible")
                    }
                }
            }
            DeviceKind.DLNA -> {
                val dev = currentDlna ?: run { CastLog.w("play ignored: no current DLNA device"); return }
                pollJob?.cancel()
                loadJob = scope.launch {
                    try {
                        loadOnDlna(dev, entry, mime, if (entry.isLive) 0 else startMs)
                        startDlnaPolling(dev)
                    } catch (e: CancellationException) {
                        throw e // replaced by another stream, or disconnected
                    } catch (e: Exception) {
                        stopRelay()
                        CastLog.w("DLNA load failed", e)
                        _remote.update { it.copy(isBuffering = false) }
                        reportError(e.message ?: "La TV a refusé le flux")
                    }
                }
            }
        }
    }

    private suspend fun loadOnDlna(dev: DlnaDevice, entry: Entry, mime: String, startMs: Long) {
        val url = startRelay(entry, entry.url, DlnaController.dlnaMime(mime), URI(dev.avTransportUrl).host)
        dlna.load(dev, url, entry.name, mime, startMs, StreamRelay.dlnaFeatures(entry.isLive))
    }

    /** Make [url] available to the TV through this phone; returns the address to give to the TV. */
    private suspend fun startRelay(entry: Entry, url: String, mime: String, tvHost: String?): String {
        val source = StreamRelay.Source(
            url = url, mime = mime, isLive = entry.isLive,
            userAgent = entry.userAgent ?: PlaylistRepository.USER_AGENT, referrer = entry.referrer,
        )
        RelayService.start(context, entry.name)
        val generation = relayGeneration
        val choice = trackChoice
        val header = relayTracks?.header
        return withContext(Dispatchers.IO) {
            relay.start(source, tvHost, choice, header) { found ->
                scope.launch {
                    if (generation != relayGeneration) return@launch
                    if (found.tracks != relayTracks?.tracks) {
                        CastLog.d("tracks: ${found.tracks.joinToString { "${it.kind} ${it.id} ${it.language}" }}")
                    }
                    relayTracks = found
                    updateTracks()
                }
            }
        }
    }

    private fun stopRelay() {
        castUrl = null
        relayGeneration++
        relayTracks = null
        loadJob?.cancel()
        loadJob = null
        relay.stop()
        RelayService.stop(context)
    }

    private fun loadOnCast(
        client: RemoteMediaClient, entry: Entry, url: String, mime: String, metadata: MediaMetadata, startMs: Long,
    ) {
        CastLog.d("load: url=${CastLog.redact(url)} mime=$mime fallbackAvailable=${url != entry.url}")
        val info = MediaInfo.Builder(url)
            .setContentUrl(url)
            .setContentType(mime)
            .setStreamType(if (entry.isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(metadata)
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(if (entry.isLive) 0 else startMs)
            .build()
        client.load(request).setResultCallback { result ->
            if (result.status.isSuccess) {
                CastLog.d("load accepted by the receiver")
                return@setResultCallback
            }
            CastLog.w(
                "load failed: ${codeName(result.status.statusCode)} message=${result.status.statusMessage} " +
                    "mediaError=${result.mediaError?.let(::describe)}"
            )
            if (url != entry.url) {
                if (url != castUrl) return@setResultCallback // replaced by another stream in the meantime
                // It didn't work through the phone: let the Chromecast try the original stream by itself.
                stopRelay()
                loadOnCast(client, entry, entry.url, guessMimeType(entry.url, entry.isLive), metadata, startMs)
            } else {
                reportError("Le Chromecast n'arrive pas à lire ce flux (code ${result.status.statusCode})")
            }
        }
    }

    // ---------------------------------------------------------------- audio and subtitle tracks

    /** Tracks the Chromecast can switch by itself: only the alternative tracks of HLS streams. */
    private fun receiverTracks(kind: TrackKind): List<StreamTrack> {
        if (_connected.value?.kind != DeviceKind.CHROMECAST) return emptyList()
        val info = castClient?.mediaInfo ?: return emptyList()
        if (castUrl != null && info.contentUrl != castUrl) return emptyList() // still the previous stream
        val type = if (kind == TrackKind.AUDIO) MediaTrack.TYPE_AUDIO else MediaTrack.TYPE_TEXT
        return info.mediaTracks.orEmpty().filter { it.type == type }.map { StreamTrack(it.id, kind, it.language, it.name) }
    }

    private fun receiverHandles(kind: TrackKind) = receiverTracks(kind).size >= if (kind == TrackKind.AUDIO) 2 else 1

    private fun updateTracks() {
        val active = castClient?.mediaStatus?.activeTrackIds?.toList().orEmpty()
        val found = relayTracks
        fun menu(kind: TrackKind): TrackMenu {
            if (receiverHandles(kind)) {
                val tracks = receiverTracks(kind)
                return TrackMenu(tracks, tracks.firstOrNull { it.id in active }?.id)
            }
            val selected = if (kind == TrackKind.AUDIO) trackChoice.audio ?: found?.defaultAudio else trackChoice.text ?: found?.defaultText
            return TrackMenu(found?.tracks.orEmpty().filter { it.kind == kind }, selected.takeIf { it != TrackChoice.NO_TEXT })
        }
        val text = menu(TrackKind.TEXT)
        // The Chromecast ignores the subtitles inside MKV and MP4 files.
        val unsupported = text.tracks.isNotEmpty() && _connected.value?.kind == DeviceKind.CHROMECAST && !receiverHandles(TrackKind.TEXT)
        _remote.update {
            it.copy(audio = menu(TrackKind.AUDIO), text = if (unsupported) TrackMenu() else text, textUnsupported = unsupported)
        }
    }

    /** Play another audio or subtitle track; a null [id] switches the subtitles off. */
    fun selectTrack(kind: TrackKind, id: Long?) {
        CastLog.d("select track: $kind $id byReceiver=${receiverHandles(kind)}")
        if (receiverHandles(kind)) {
            val client = castClient ?: return
            val sameKind = receiverTracks(kind).map { it.id }
            val others = client.mediaStatus?.activeTrackIds?.filter { it !in sameKind }.orEmpty()
            client.setActiveMediaTracks((others + listOfNotNull(id)).toLongArray()).setResultCallback { result ->
                if (!result.status.isSuccess) reportError("Le Chromecast a refusé de changer de piste (code ${result.status.statusCode})")
            }
            return
        }
        // Otherwise the relay changes the stream itself, which the TV only notices by opening it again.
        val entry = currentEntry ?: return
        val known = relayTracks ?: return
        val choice = when (kind) {
            TrackKind.AUDIO -> trackChoice.copy(audio = id)
            TrackKind.TEXT -> trackChoice.copy(text = id ?: TrackChoice.NO_TEXT)
        }
        play(entry, if (entry.isLive) 0 else _remote.value.positionMs, choice, known)
    }

    fun togglePause() {
        val playing = _remote.value.isPlaying
        when (_connected.value?.kind) {
            DeviceKind.CHROMECAST -> castClient?.let { if (playing) it.pause() else it.play() }
            DeviceKind.DLNA -> currentDlna?.let { dev ->
                _remote.update { it.copy(isPlaying = !playing) }
                scope.launch { runCatching { if (playing) dlna.pause(dev) else dlna.play(dev) } }
            }
            null -> Unit
        }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0)
        _remote.update { it.copy(positionMs = target) }
        when (_connected.value?.kind) {
            DeviceKind.CHROMECAST -> castClient?.seek(MediaSeekOptions.Builder().setPosition(target).build())
            DeviceKind.DLNA -> currentDlna?.let { dev -> scope.launch { runCatching { dlna.seek(dev, target) } } }
            null -> Unit
        }
    }

    fun seekBy(deltaMs: Long) = seekTo(_remote.value.positionMs + deltaMs)

    /** Stop playback on the TV but stay connected. */
    fun stopMedia() {
        pollJob?.cancel()
        stopRelay()
        when (_connected.value?.kind) {
            DeviceKind.CHROMECAST -> castClient?.stop()
            DeviceKind.DLNA -> currentDlna?.let { dev -> scope.launch { runCatching { dlna.stop(dev) } } }
            null -> Unit
        }
        _remote.value = RemoteState()
    }

    fun volumeUp() = changeVolume(+1)
    fun volumeDown() = changeVolume(-1)

    private fun changeVolume(direction: Int) {
        when (_connected.value?.kind) {
            DeviceKind.CHROMECAST -> castSession?.let { s ->
                runCatching { s.volume = (s.volume + 0.05 * direction).coerceIn(0.0, 1.0) }
            }
            DeviceKind.DLNA -> currentDlna?.let { dev ->
                scope.launch {
                    runCatching {
                        val v = dlna.volume(dev) ?: return@runCatching
                        dlna.setVolume(dev, (v + 2 * direction).coerceIn(0, 100))
                    }
                }
            }
            null -> Unit
        }
    }

    private fun startDlnaPolling(dev: DlnaDevice) {
        pollJob?.cancel()
        pollJob = scope.launch {
            var failures = 0
            var stoppedPolls = 0
            while (isActive && currentDlna == dev) {
                try {
                    val state = dlna.transportState(dev)
                    logState("DLNA state: $state")
                    val pos = runCatching { dlna.position(dev) }.getOrNull()
                    _remote.update {
                        it.copy(
                            isPlaying = state == "PLAYING",
                            isBuffering = state == "TRANSITIONING",
                            positionMs = pos?.positionMs ?: it.positionMs,
                            durationMs = pos?.durationMs ?: it.durationMs,
                        )
                    }
                    failures = 0
                    // Stopped with the TV's own remote, or finished: don't keep the phone awake for nothing.
                    stoppedPolls = if (state == "STOPPED" || state == "NO_MEDIA_PRESENT") stoppedPolls + 1 else 0
                    if (stoppedPolls >= 30) {
                        CastLog.d("DLNA playback is over")
                        stopRelay()
                        _remote.value = RemoteState()
                        return@launch
                    }
                } catch (e: Exception) {
                    CastLog.w("DLNA polling failed (${failures + 1}/5): $e")
                    if (++failures >= 5) {
                        reportError("La TV ne répond plus")
                        disconnect()
                        return@launch
                    }
                }
                delay(1000)
            }
        }
    }

    companion object {
        private fun codeName(code: Int) = "$code (${CastStatusCodes.getStatusCodeString(code)})"

        private fun describe(e: MediaError) =
            "type=${e.type} reason=${e.reason} detailedCode=${e.detailedErrorCode} customData=${e.customData?.let { CastLog.redactAll(it.toString()) }}"

        private fun playerStateName(state: Int) = when (state) {
            MediaStatus.PLAYER_STATE_IDLE -> "IDLE"
            MediaStatus.PLAYER_STATE_PLAYING -> "PLAYING"
            MediaStatus.PLAYER_STATE_PAUSED -> "PAUSED"
            MediaStatus.PLAYER_STATE_BUFFERING -> "BUFFERING"
            MediaStatus.PLAYER_STATE_LOADING -> "LOADING"
            else -> "UNKNOWN($state)"
        }

        private fun idleReasonName(reason: Int) = when (reason) {
            MediaStatus.IDLE_REASON_NONE -> "NONE"
            MediaStatus.IDLE_REASON_FINISHED -> "FINISHED"
            MediaStatus.IDLE_REASON_CANCELED -> "CANCELED"
            MediaStatus.IDLE_REASON_INTERRUPTED -> "INTERRUPTED"
            MediaStatus.IDLE_REASON_ERROR -> "ERROR"
            else -> "UNKNOWN($reason)"
        }

        private val xtreamId = Regex("""^(\d+)(\.ts)?$""")

        /**
         * Xtream-Codes live URL (`http://host/[live/]user/pass/123[.ts]`) -> its HLS variant
         * (`http://host/live/user/pass/123.m3u8`), or null if the URL doesn't look like one.
         */
        fun xtreamHlsUrl(url: String): String? {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
            val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
            val match = xtreamId.matchEntire(segments.lastOrNull() ?: return null) ?: return null
            val prefix = segments.dropLast(1)
            val path = when {
                prefix.size == 3 && prefix.first() == "live" -> prefix
                prefix.size == 2 -> listOf("live") + prefix
                else -> return null
            } + "${match.groupValues[1]}.m3u8"
            val authority = uri.rawAuthority ?: return null
            return "${uri.scheme}://$authority/" + path.joinToString("/") + (uri.rawQuery?.let { "?$it" } ?: "")
        }
    }
}
