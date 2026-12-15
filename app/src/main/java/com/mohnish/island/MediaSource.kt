package com.mohnish.island

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Media-session source (spec §2.1). Polls + callbacks; inactive pill timeout. */
object MediaSource {
    private var controller: MediaController? = null
    private var callback: MediaController.Callback? = null
    private val handler = Handler(Looper.getMainLooper())
    private var inactiveSince: Long = 0
    private var lastLaunchAt: Long = 0
    private var started = false
    private var lastLoggedSession: String? = null
    private var lastSecurityLogMs = 0L

    @Volatile var currentPackage: String = ""; private set
    private var appContext: Context? = null
    // v4.2.3 optimistic seek hold (FIX423-SEEK §3.2).
    private var pendingSeek: SeekScrubLogic.State = SeekScrubLogic.Idle
    private var pendingTrackKey: String = ""
    private var artCacheKey: String = ""
    private var artCache: Bitmap? = null

    fun start(context: Context) {
        if (!ProcessGuard.isCoreProcess()) return
        appContext = context.applicationContext
        if (started) return
        val app = context.applicationContext
        val tick = object : Runnable {
            override fun run() {
                refresh(app)
                handler.postDelayed(this, 1000)
            }
        }
        // Latch only once the poll is actually posted (v4.2.1).
        if (handler.post(tick)) {
            started = true
            DiagLog.log(DiagLog.SOURCE, "media poll started")
        }
    }

    private fun refresh(context: Context) {
        // A media preview must survive the 1s tick with no live session
        // (v4.0.1: preview died in ~0.6s).
        if (IslandState.hasPreview(CardType.MEDIA)) return
        if (!Prefs.integrationEnabled("media") || !Prefs.masterEnabled) {
            IslandState.removeType(CardType.MEDIA); return
        }
        val msm = context.getSystemService(MediaSessionManager::class.java) ?: return
        val sessions = try {
            msm.getActiveSessions(
                ComponentName(context, GravlNotificationListenerService::class.java)
            )
        } catch (e: SecurityException) {
            val now = System.currentTimeMillis()
            if (now - lastSecurityLogMs > 60_000) {
                lastSecurityLogMs = now
                DiagLog.log(
                    DiagLog.SOURCE,
                    "media getActiveSessions SecurityException " +
                        "(notification access not granted)"
                )
            }
            emptyList()
        }
        // Prefer playing session, else first with metadata.
        val chosen = sessions.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: sessions.firstOrNull { it.metadata != null }

        if (chosen == null) {
            if (lastLoggedSession != "none") {
                lastLoggedSession = "none"
                DiagLog.log(DiagLog.SOURCE, "media session none -> removeCard")
            }
            controller = null
            LiveHide.clear("media", "sessionGone")
            IslandState.removeType(CardType.MEDIA)
            return
        }
        val sessionKey = "${chosen.packageName}|" +
            "${chosen.playbackState?.state == PlaybackState.STATE_PLAYING}"
        if (sessionKey != lastLoggedSession) {
            lastLoggedSession = sessionKey
            DiagLog.log(
                DiagLog.SOURCE,
                "media session pkg=${chosen.packageName} playing=" +
                    "${chosen.playbackState?.state == PlaybackState.STATE_PLAYING}"
            )
        }
        if (controller?.sessionToken != chosen.sessionToken) {
            inactiveSince = 0 // new session: reset inactive timer
            callback?.let { try { controller?.unregisterCallback(it) } catch (e: Exception) {} }
            controller = chosen
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) =
                    safeCallback("mediaMetadata") { publish(context) }
                override fun onPlaybackStateChanged(state: PlaybackState?) =
                    safeCallback("mediaPlayback") { publish(context) }
                override fun onSessionDestroyed() =
                    safeCallback("mediaDestroyed") { onSessionDestroyedInner() }
                private fun onSessionDestroyedInner() {
                    controller = null
                    inactiveSince = 0
                    LiveHide.clear("media", "sessionDestroyed")
                    if (!IslandState.hasPreview(CardType.MEDIA)) {
                        IslandState.removeType(CardType.MEDIA)
                    }
                }
            }
            callback = cb
            try { chosen.registerCallback(cb, handler) } catch (e: Exception) { /* ignore */ }
        }
        publish(context)
    }

    private fun publish(context: Context) {
        val c = controller ?: return
        val meta = c.metadata
        val state = c.playbackState
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        if (title.isBlank() && artist.isBlank()) return
        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val playing = state?.state == PlaybackState.STATE_PLAYING ||
            state?.state == PlaybackState.STATE_BUFFERING
        var position = state?.position ?: 0L
        if (playing && state != null) {
            val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            position += (elapsed * state.playbackSpeed).toLong()
        }
        if (duration > 0) position = position.coerceIn(0, duration)
        // Optimistic hold: never regress to the stale pre-seek
        // session position while the player confirms (or times out).
        val trackKey = "$title|$artist"
        val pending = pendingSeek
        if (pending is SeekScrubLogic.PendingSeek) {
            if (pendingTrackKey.isNotEmpty() && pendingTrackKey != trackKey) {
                pendingSeek = SeekScrubLogic.onTrackChanged(pending)
                DiagLog.log(DiagLog.SOURCE, "seek pending cleared track-change")
            } else {
                val now = SystemClock.elapsedRealtime()
                position = SeekScrubLogic.displayedPositionMs(
                    pending, position, duration, now, playing
                )
                // Confirm/timeout is judged on the raw session
                // position, not the optimistic displayed one:
                val rawSession = state?.position?.let { raw ->
                    var r = raw
                    if (playing && state != null) {
                        r += ((SystemClock.elapsedRealtime() -
                            state.lastPositionUpdateTime) *
                            state.playbackSpeed).toLong()
                    }
                    if (duration > 0) r.coerceIn(0, duration) else r
                } ?: position
                val transitioned = SeekScrubLogic.onSessionPosition(
                    pending, rawSession, now
                )
                if (transitioned is SeekScrubLogic.Idle) {
                    val confirmed = kotlin.math.abs(
                        rawSession - pending.targetMs
                    ) <= SeekScrubLogic.CONFIRM_TOLERANCE_MS
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "seek ${if (confirmed) "confirm" else "timeout"} " +
                            "target=${pending.targetMs} after=${now - pending.sinceMs}ms"
                    )
                }
                pendingSeek = transitioned
            }
        }

        // Live-hide gate before the inactive timeout: seek/buffer/
        // art never resurrect; track change / pause->play does.
        LiveHide.init(context)
        val mediaSession = LiveHideLogic.sessionHash(
            "media:${c.packageName}|$title|$artist|$duration"
        )
        if (!LiveHide.mediaGate(mediaSession, playing)) {
            IslandState.removeType(CardType.MEDIA)
            return
        }

        // Inactive pill timeout (collapse delay)
        if (!playing) {
            if (inactiveSince == 0L) inactiveSince = SystemClock.elapsedRealtime()
            val delaySec = Prefs.collapseDelaySeconds
            val inactiveFor = SystemClock.elapsedRealtime() - inactiveSince
            if (delaySec == 0 || (delaySec > 0 && inactiveFor > delaySec * 1000L)) {
                IslandState.removeType(CardType.MEDIA)
                return
            }
        } else {
            inactiveSince = 0
        }

        currentPackage = c.packageName ?: ""
        val cacheKey = "${c.packageName}|$title|$artist"
        val art = if (cacheKey == artCacheKey && artCache != null) artCache
        else loadArt(context, meta, c).also {
            artCacheKey = cacheKey
            artCache = it
        }
        val mediaIsNew = IslandState.cardOf(CardType.MEDIA) == null
        IslandState.upsertCard(
            CardData(
                type = CardType.MEDIA,
                title = title,
                subtitle = artist,
                packageName = c.packageName ?: "",
                artBitmap = art,
                isPlaying = playing,
                positionMs = position,
                durationMs = duration,
                progress = if (duration > 0) position.toFloat() / duration else -1f,
                extra = mapOf(
                    "spoken" to isSpokenAudio(c).toString(),
                    "liveSession" to mediaSession,
                    "liveState" to if (playing) "playing" else "paused"
                )
            )
        )
        // Music starting is user-initiated: show its pill. (Recording/
        // stopwatch starting does NOT steal from charging — 2026-12-14.)
        if (mediaIsNew && playing) IslandState.bringToTopId(CardType.MEDIA.key)
    }

    private fun isSpokenAudio(c: MediaController): Boolean {
        val pkg = (c.packageName ?: "").lowercase()
        return listOf("audible", "podcast", "pocketcasts", "spotify").any { pkg.contains(it) } &&
            (c.metadata?.getString(MediaMetadata.METADATA_KEY_GENRE)
                ?.contains("podcast", true) == true || pkg.contains("audible"))
    }

    /**
     * Artwork (v4.2.2): album art first; DISPLAY_ICON only when large
     * (>=128px — it is the usual placeholder-disc source); placeholder
     * art (near-monochrome disc) and app-icon fallback are treated as
     * NO art, so the card shows slate gradient + glyph instead of a
     * giant disc. See FIX422-MEDIA-CARDS §3.2.
     */
    private fun loadArt(context: Context, meta: MediaMetadata?, c: MediaController): Bitmap? {
        if (meta == null) return null
        meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?.takeUnless { isPlaceholderArt(it) }?.let { return it }
        meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?.takeUnless { isPlaceholderArt(it) }?.let { return it }
        meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?.takeIf { it.width >= 128 && it.height >= 128 }
            ?.takeUnless { isPlaceholderArt(it) }?.let { return it }
        val uriString = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI)
        if (!uriString.isNullOrBlank()) {
            try {
                context.contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                    android.graphics.BitmapFactory.decodeStream(input)
                        ?.takeUnless { isPlaceholderArt(it) }?.let { return it }
                }
            } catch (e: Exception) { /* no art */ }
        }
        return null
    }

    private fun isPlaceholderArt(bitmap: Bitmap): Boolean = try {
        val small = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
        val pixels = IntArray(16 * 16)
        small.getPixels(pixels, 0, 16, 0, 0, 16, 16)
        MediaArtLogic.isPlaceholder(pixels).also {
            if (it) DiagLog.log(
                DiagLog.SOURCE,
                "art placeholder rejected ${bitmap.width}x${bitmap.height}"
            )
        }
    } catch (e: Exception) {
        false
    }

    fun playPause() {
        val c = controller ?: return
        val state = c.playbackState
        if (state?.state == PlaybackState.STATE_PLAYING) {
            c.transportControls.pause()
        } else {
            c.transportControls.play()
        }
    }

    fun next() { controller?.transportControls?.skipToNext() }
    fun previous() { controller?.transportControls?.skipToPrevious() }

    fun seekFraction(fraction: Float) {
        val c = controller ?: return
        val duration = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (duration <= 0) return
        val target = (fraction.coerceIn(0f, 1f) * duration).toLong()
            .coerceIn(0L, duration)
        val meta = c.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        pendingTrackKey = "$title|$artist"
        pendingSeek = SeekScrubLogic.PendingSeek(
            target, SystemClock.elapsedRealtime()
        )
        DiagLog.log(
            DiagLog.SOURCE,
            "seek target=$target duration=$duration frac=${fraction.coerceIn(0f, 1f)}"
        )
        c.transportControls.seekTo(target)
        // Publish the optimistic position immediately so the thumb
        // stays where it was dropped (no snap-back frame).
        appContext?.let { publish(it) }
    }

    fun seekBy(deltaMs: Long) {
        val c = controller ?: return
        val pos = c.playbackState?.position ?: 0L
        val duration = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: Long.MAX_VALUE
        c.transportControls.seekTo((pos + deltaMs).coerceIn(0, duration))
    }

    fun openApp(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastLaunchAt < 750) return // 750ms throttle (spec)
        lastLaunchAt = now
        val pkg = currentPackage
        if (pkg.isNotBlank()) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                try { context.startActivity(intent); return } catch (e: Exception) { /* fall */ }
            }
        }
        try { controller?.sessionActivity?.send() } catch (e: Exception) { /* ignore */ }
    }
}
