package com.mohnish.island

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.roundToInt

/**
 * Artwork bounds (v446 P1-2): no art source may hand the
 * island an unbounded bitmap. URI art is bounds-decoded
 * and sampled; metadata/bridge bitmaps are downscaled to
 * [MAX_DIM] on the long edge before caching/rendering
 * (pill + card render far below this, so no visible loss).
 */
internal object MediaArtBounds {
    const val MAX_DIM = 512

    /** Power-of-two sample keeping the decoded long edge
     *  within ~2x [maxDim]; exact cap is [scaledSize]. */
    fun sampleSize(
        width: Int, height: Int, maxDim: Int = MAX_DIM
    ): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        val longEdge = maxOf(width, height)
        var sample = 1
        while (longEdge / (sample * 2) > maxDim) sample *= 2
        return sample
    }

    /** Exact downscale target; identity when already bounded. */
    fun scaledSize(
        width: Int, height: Int, maxDim: Int = MAX_DIM
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxDim <= 0) {
            return width.coerceAtLeast(1) to
                height.coerceAtLeast(1)
        }
        val longEdge = maxOf(width, height)
        if (longEdge <= maxDim) return width to height
        val scale = maxDim.toFloat() / longEdge
        return (width * scale).roundToInt().coerceAtLeast(1) to
            (height * scale).roundToInt().coerceAtLeast(1)
    }
}

/** Media-session source (spec §2.1). Polls + callbacks.
 *  v4.2.19 locked rule: live pill NEVER auto-hides. Paused media
 *  stays until dismiss / session end (the old inactive timeout
 *  removed a paused Spotify pill after seconds — removed). */
object MediaSource {
    private var controller: MediaController? = null
    private var callback: MediaController.Callback? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastLaunchAt: Long = 0
    private var started = false
    private var lastLoggedSession: String? = null
    private var lastSecurityLogMs = 0L

    @Volatile var currentPackage: String = ""; private set
    private var appContext: Context? = null
    // v4.2.3 optimistic seek hold (FIX423-SEEK §3.2).
    private var pendingSeek: SeekScrubLogic.State = SeekScrubLogic.Idle
    private var pendingTrackKey: String = ""
    // v4.2.41 seek: generation cancels stale verify/stepping;
    // scrub state gates poll overwrite + dedupe.
    @Volatile private var seekGeneration: Int = 0
    @Volatile private var scrubFraction: Float? = null
    // v4.2.43 SeekEngine state: single display truth. The card
    // renders seekState; it never confirms pending by comparing
    // the optimistic position to itself (the v4.2.42 lie).
    private var seekEngine: SeekEngine? = null
    @Volatile private var seekOutcome: String = "idle"
    @Volatile private var seekHoldExpired: Boolean = false
    // Position shown at seek release: display glides from here
    // to the target (== target when scrubbed, finger already
    // there) instead of crawling stepwise behind stepping.
    @Volatile private var seekDisplayStartMs: Long = 0L
    @Volatile private var seekDeadKey: String = ""
    @Volatile private var openGeneration: Int = 0
    @Volatile private var lastSeekAtMs: Long = 0L

    /** UI scrub state. Clearing scrub after onSeek must NOT clear
     *  the pending hold set by that seek (atomic scrub->pending). */
    fun setScrubbing(fraction: Float?) { scrubFraction = fraction }
    fun isScrubbingOrPending(): Boolean =
        scrubFraction != null ||
            pendingSeek is SeekScrubLogic.PendingSeek
    private var artCacheKey: String = ""
    private var artCache: Bitmap? = null
    // v4.2.42 stale-art guard: same art hash on a new title is
    // held briefly (player lagging metadata), then accepted
    // (same-album tracks legitimately share art).
    private var lastArtHash: Int = 0
    private var lastArtTitle: String = ""
    private var staleArtSinceMs: Long = 0L
    // v4.2.26 opt Fix 4: adaptive cadence + publish dedupe +
    // negative art cache + willRender cache.
    @Volatile private var optimisticPlaying: Boolean? = null
    @Volatile private var optimisticUntilMs: Long = 0L
    @Volatile private var lastPlaying: Boolean = false
    @Volatile private var lastHasSession: Boolean = false
    private var lastPublishKey: String = ""
    private var artMissKey: String = ""
    private var artMissAtMs: Long = 0L
    private var willRenderCachePkg: String = ""
    private var willRenderCacheAtMs: Long = 0L
    private var willRenderCacheValue: Boolean = false
    // v4.2.76 media redesign: last-8 history (in-memory only,
    // 128px thumbs) + the session's real custom action / rating
    // surface. Null custom = slot absent, never a fake Save.
    @Volatile private var historyTracks: List<MediaTrackRef> =
        emptyList()
    private var lastHistoryKey: String = ""
    @Volatile private var customActionState: MediaCustomAction? =
        null

    fun history(): List<MediaTrackRef> = historyTracks

    /** Real session custom action for the card, or null. */
    fun customAction(): MediaCustomAction? = customActionState

    /** Screen-on: refresh immediately so unlock never shows a
     *  stale track (adaptive cadence safety net). */
    fun refreshNow(context: Context) {
        if (!started) return
        try { refresh(context.applicationContext) } catch (t: Throwable) { }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        if (started) return
        val app = context.applicationContext
        val tick = object : Runnable {
            override fun run() {
              try {
                refresh(app)
                // 1s only while playing with the gate open;
                // 5s paused / no session / screen off. Callbacks
                // cover metadata/playback changes between polls.
                val gateOpen = !IslandState.state.value.gateHidden
                val delay = if (lastPlaying && lastHasSession &&
                    gateOpen
                ) 1000L else 5000L
                handler.postDelayed(this, delay)
              } catch (t: Throwable) {
                // Poll must never kill the process (v4.2.45):
                // log class only, keep polling at slow rate.
                try {
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "media tick FAILED ${t.javaClass.simpleName}"
                    )
                } catch (ignored: Throwable) { }
                handler.postDelayed(this, 5000L)
              }
            }
        }
        // Latch only once the poll is actually posted (v4.2.1).
        if (handler.post(tick)) {
            started = true
            DiagLog.log(DiagLog.SOURCE, "media poll started")
        }
    }

    private fun activeSessions(context: Context): List<MediaController> {
        val msm = context.getSystemService(
            MediaSessionManager::class.java
        ) ?: return emptyList()
        return try {
            msm.getActiveSessions(
                ComponentName(
                    context,
                    GravlNotificationListenerService::class.java
                )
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
    }

    /** The one session refresh() renders: playing first, then
     *  buffering/connecting, else first with metadata
     *  (MediaSessionPickLogic). Shared with willRender so the
     *  twin suppression can never drift from what is rendered. */
    private fun chosenSession(context: Context): MediaController? {
        val sessions = activeSessions(context)
        val index = MediaSessionPickLogic.pickIndex(
            sessions.map { it.playbackState?.state },
            sessions.map { it.metadata != null }
        )
        return sessions.getOrNull(index)
    }

    private fun titleOf(meta: MediaMetadata?): String =
        SeekScrubLogic.titleOf(
            meta?.getString(MediaMetadata.METADATA_KEY_TITLE),
            meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))

    private fun artistOf(meta: MediaMetadata?): String =
        // YouTube: artist/author carries the channel name.
        SeekScrubLogic.artistOf(
            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            meta?.getString(MediaMetadata.METADATA_KEY_AUTHOR),
            meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            meta?.getString(MediaMetadata.METADATA_KEY_ALBUM))

    /** THE track key, everywhere (v4.2.41). */
    private fun trackKeyOf(meta: MediaMetadata?): String =
        SeekScrubLogic.trackKey(
            meta?.getString(MediaMetadata.METADATA_KEY_TITLE),
            meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            meta?.getString(MediaMetadata.METADATA_KEY_AUTHOR),
            meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            meta?.getString(MediaMetadata.METADATA_KEY_ALBUM),
            meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)

    /** Seek identity: mediaId preferred, no duration (metadata
     *  resolving mid-seek must not cancel a seek). */
    private fun identityKeyOf(meta: MediaMetadata?): String {
        val title = titleOf(meta)
        // Title+artist is stable while metadata resolves; a
        // late-arriving mediaId must not change identity mid-seek.
        return if (title.isNotBlank()) {
            title + "|" + artistOf(meta)
        } else {
            (meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
                ?: "") + "|" + artistOf(meta)
        }
    }

    /**
     * QA v4.2.19: will this source actually render [pkg]'s media
     * session as the media card? The listener suppresses the
     * generic transport-notification twin only when this is true
     * (Music integration on + this package is the chosen session
     * + renderable metadata + not live-hide suppressed);
     * otherwise the notification must show.
     */
    fun willRender(context: Context, pkg: String): Boolean {
        // Opt Fix 4: answer from the last poll within 1s instead
        // of a full getActiveSessions IPC per transport repost.
        val nowMs = SystemClock.elapsedRealtime()
        if (pkg == willRenderCachePkg &&
            nowMs - willRenderCacheAtMs < 1000L
        ) {
            return willRenderCacheValue
        }
        val result = willRenderLive(context, pkg)
        willRenderCachePkg = pkg
        willRenderCacheAtMs = nowMs
        willRenderCacheValue = result
        return result
    }

    private fun willRenderLive(context: Context, pkg: String): Boolean {
        Prefs.init(context)
        val master = Prefs.masterEnabled
        val music = Prefs.integrationEnabled("media")
        if (!master || !music) return false
        // Ensure the poll that renders it is running.
        start(context)
        val chosen = chosenSession(context)
        val meta = chosen?.metadata
        val title = titleOf(meta)
        val artist = artistOf(meta)
        val renderable = title.isNotBlank() || artist.isNotBlank()
        val liveHideSuppressing = if (chosen != null && renderable) {
            LiveHide.init(context)
            val duration =
                meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val playing = chosen.playbackState?.state ==
                PlaybackState.STATE_PLAYING ||
                chosen.playbackState?.state ==
                PlaybackState.STATE_BUFFERING
            val session = LiveHideLogic.sessionHash(
                "media:${chosen.packageName}|$title|$artist|$duration"
            )
            // Pure decision read: publish() applies side effects.
            LiveHideLogic.mediaDecision(
                SuppressionStore.liveRecord("media"), session, playing
            ).decision == LiveHideLogic.OwnDecision.SUPPRESS
        } else false
        return MediaTwinLogic.shouldSuppress(
            masterEnabled = master,
            musicIntegrationEnabled = music,
            chosenSessionPackage = chosen?.packageName,
            notificationPackage = pkg,
            hasRenderableMetadata = renderable,
            liveHideSuppressing = liveHideSuppressing
        )
    }

    private fun refresh(context: Context) {
        // A media preview must survive the 1s tick with no live session
        // (v4.0.1: preview died in ~0.6s).
        if (IslandState.hasPreview(CardType.MEDIA)) return
        if (!Prefs.integrationEnabled("media") || !Prefs.masterEnabled) {
            IslandState.removeType(CardType.MEDIA); return
        }
        val chosen = chosenSession(context)

        if (chosen == null) {
            lastHasSession = false
            lastPlaying = false
            lastPublishKey = ""
            if (lastLoggedSession != "none") {
                lastLoggedSession = "none"
                DiagLog.log(DiagLog.SOURCE, "media session none -> removeCard")
            }
            if (currentPackage.isNotBlank()) {
                MediaControlBridge.clear(currentPackage)
                MediaArtBridge.clear(currentPackage)
            }
            controller = null
            currentPackage = ""
            customActionState = null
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
        if (currentPackage.isNotBlank() &&
            chosen.packageName != currentPackage
        ) {
            // Package switch: the old app's token/actions/intent
            // must never serve the new card.
            MediaControlBridge.clear(currentPackage)
            MediaArtBridge.clear(currentPackage)
        }
        // Always render/control through the freshest
        // controller object; a cached one can go stale
        // (pause accepted, nothing happens).
        if (controller?.sessionToken == chosen.sessionToken) {
            controller = chosen
        }
        if (controller?.sessionToken != chosen.sessionToken) {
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
                    if (currentPackage.isNotBlank()) {
                        MediaControlBridge.clear(currentPackage)
                        MediaArtBridge.clear(currentPackage)
                    }
                    controller = null
                    currentPackage = ""
                    customActionState = null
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
        val title = titleOf(meta)
        val artist = artistOf(meta)
        if (title.isBlank() && artist.isBlank()) return
        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        // Buffering/connecting counts as playing for the icon,
        // live-hide gate and poll cadence, but the position
        // timeline does NOT advance while buffering (v4.2.45):
        // extrapolating through a YT Music buffer ran the bar
        // ahead, then it snapped back to the real position.
        val buffering =
            state?.state == PlaybackState.STATE_BUFFERING ||
            state?.state == PlaybackState.STATE_CONNECTING
        val advancing = state?.state == PlaybackState.STATE_PLAYING
        val realPlaying = advancing || buffering
        val speed = state?.playbackSpeed ?: 1f
        val optimistic = optimisticPlaying
        val playing = if (optimistic != null &&
            SystemClock.elapsedRealtime() < optimisticUntilMs
        ) optimistic else realPlaying
        val nowElapsed0 = SystemClock.elapsedRealtime()
        val positionKnown = (state?.position ?: -1L) >= 0L
        var position = SeekScrubLogic.extrapolatedPositionMs(
            state?.position ?: -1L,
            state?.lastPositionUpdateTime ?: nowElapsed0, nowElapsed0,
            speed, duration, advancing)
        // Single display truth (v4.2.43): optimistic target only
        // inside the SeekEngine 3s hold budget, then the real
        // session position. The engine owns pending lifecycle;
        // publish never confirms or times it out by itself.
        val trackKey = identityKeyOf(meta)
        val scrub = scrubFraction
        if (scrub != null && duration > 0) {
            // Poll must not overwrite the finger (v4.2.41).
            position = (scrub.coerceIn(0f, 1f) * duration).toLong()
        }
        val pending0 = pendingSeek
        // Buffering at the seek target extends the display
        // hold (cap PENDING_MAX_MS): reverting to the pre-seek
        // position mid-buffer, then jumping to the target on
        // confirm, was the visible inconsistency. The engine
        // still owns confirm/failure from raw samples.
        var holdExpired = seekHoldExpired
        if (pending0 is SeekScrubLogic.PendingSeek) {
            if (pendingTrackKey.isNotEmpty() &&
                pendingTrackKey != trackKey
            ) {
                pendingSeek = SeekScrubLogic.Idle
                seekGeneration++ // cancel engine callbacks
                seekEngine?.cancel(); seekEngine = null
                seekOutcome = "failed"
                DiagLog.log(
                    DiagLog.SOURCE,
                    "seekDiag event=track-change result=cancelled")
            } else if (scrub == null) {
                if (buffering && nowElapsed0 -
                    pending0.wallSinceMs <
                    SeekScrubLogic.PENDING_MAX_MS
                ) {
                    holdExpired = false
                }
                // Smooth glide to target, then honest pending
                // hold; never the stepwise real position.
                // Frozen while buffering, speed-scaled while
                // actually playing.
                position = if (holdExpired) position
                else SeekLogic.displayPositionMs(
                    seekDisplayStartMs, pending0.targetMs,
                    pending0.wallSinceMs,
                    nowElapsed0, position,
                    playing = playing && advancing,
                    speed = speed,
                    holdMaxMs = if (buffering) {
                        SeekScrubLogic.PENDING_MAX_MS
                    } else {
                        SeekLogic.DISPLAY_HOLD_MAX_MS
                    })
            }
        }
        // Pending display can overshoot duration near the end
        // (target + advance); the card must never see >100%.
        position = if (duration > 0L) {
            position.coerceIn(0L, duration)
        } else position.coerceAtLeast(0L)
        val seekState = if (pendingSeek is
            SeekScrubLogic.PendingSeek
        ) {
            if (holdExpired) "reverting" else "pending"
        } else seekOutcome
        val seekDead = isSeekDead(context, c)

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

        // No inactive timeout: paused stays (locked rule above).
        lastHasSession = true
        lastPlaying = playing

        currentPackage = c.packageName ?: ""
        val cacheKey = "${c.packageName}|$title|$artist"
        // Real art cached forever per track; a miss is negative-
        // cached for 3s (thumbnail late-arrival still lands,
        // without a main-thread URI decode every second).
        val nowElapsed = SystemClock.elapsedRealtime()
        val art = when {
            cacheKey == artCacheKey && artCache != null -> artCache
            cacheKey == artMissKey &&
                nowElapsed - artMissAtMs < 3000L -> null
            else -> loadArt(context, meta, c).also {
                if (it != null) {
                    artCacheKey = cacheKey
                    artCache = it
                    artMissKey = ""
                } else {
                    artMissKey = cacheKey
                    artMissAtMs = nowElapsed
                }
            }
        }
        val artShown = staleArtGuard(art, title, nowElapsed)
        // Custom action / rating truth from THIS session state;
        // refreshed every publish so like/save flips land.
        customActionState = resolveCustomAction(c, state, meta)
        // History feed: push on track change (and once more
        // when late art lands for a thumb-less entry).
        pushHistory(c, title, artist, duration, artShown)
        val mediaIsNew = IslandState.cardOf(CardType.MEDIA) == null
        // Opt Fix 4 dedupe: unchanged state does not republish.
        // Position only buckets while expanded (collapsed pill
        // shows art + EQ, no position); seek-pending always
        // publishes; playing flip is in the key so the LiveHide
        // gate above is never skipped on pause->play.
        // v4.2.41: media visible anywhere in expanded stack (not
        // only current) buckets position; scrub/pending bypasses.
        val expandedMedia = IslandState.state.value.expanded &&
            IslandState.state.value.cards.any {
                it.type == CardType.MEDIA }
        val publishKey = listOf(
            c.packageName ?: "", title, artist, playing.toString(),
            duration.toString(),
            artShown?.let { System.identityHashCode(it).toString() }
                ?: "noart",
            SeekScrubLogic.positionBucket(
                position, IslandState.state.value.expanded,
                expandedMedia, isScrubbingOrPending()),
            expandedMedia.toString(), mediaSession,
            isSpokenAudio(c).toString(), seekState,
            seekDead.toString(), buffering.toString(),
            speed.toString(), positionKnown.toString(),
            customActionState?.let {
                it.kind.name + ":" + it.active
            } ?: "nocustom"
        ).joinToString("|")
        if (!mediaIsNew && SeekScrubLogic.dedupeMaySkip(
                isScrubbingOrPending(), publishKey == lastPublishKey)
        ) {
            return
        }
        lastPublishKey = publishKey
        IslandState.upsertCard(
            CardData(
                type = CardType.MEDIA,
                title = title,
                subtitle = artist,
                packageName = c.packageName ?: "",
                artBitmap = artShown,
                isPlaying = playing,
                positionMs = position,
                durationMs = duration,
                // Unknown duration (live) or unknown position
                // is indeterminate, never a fake 0% bar.
                progress = if (duration > 0 &&
                    (positionKnown || scrub != null ||
                        pendingSeek is SeekScrubLogic.PendingSeek)
                ) {
                    position.toFloat() / duration
                } else -1f,
                extra = mapOf(
                    "spoken" to isSpokenAudio(c).toString(),
                    "liveSession" to mediaSession,
                    "liveState" to if (playing) "playing" else "paused",
                    "seekState" to seekState,
                    "seekDead" to seekDead.toString(),
                    "buffering" to buffering.toString(),
                    "speed" to speed.toString(),
                    // Absent keys = no real custom action;
                    // the card renders no slot (honest).
                    "customKind" to
                        (customActionState?.kind?.name ?: ""),
                    "customActive" to
                        (customActionState?.active?.toString()
                            ?: "")
                )
            )
        )
        // Music starting is user-initiated: show its pill. (Recording/
        // stopwatch starting does NOT steal from charging — 2026-12-14.)
        if (mediaIsNew && playing) IslandState.bringToTopId(CardType.MEDIA.key)
    }

    /** Push the current track into last-8 history on change. */
    private fun pushHistory(
        c: MediaController, title: String, artist: String,
        duration: Long, art: Bitmap?
    ) {
        if (title.isBlank()) return
        val key = MediaHistoryLogic.keyOf(
            title, artist, c.packageName ?: "")
        val existing = historyTracks.firstOrNull { it.key == key }
        val artArrived = art != null &&
            existing != null && existing.artBitmap == null
        if (key == lastHistoryKey && !artArrived) return
        lastHistoryKey = key
        val thumb = art?.let { bmp ->
            try {
                val (w, h) = MediaArtBounds.scaledSize(
                    bmp.width, bmp.height, 128)
                if (w == bmp.width && h == bmp.height) bmp
                else Bitmap.createScaledBitmap(bmp, w, h, true)
            } catch (t: Throwable) { null }
        }
        val ref = MediaHistoryLogic.fromCard(
            CardData(
                type = CardType.MEDIA, title = title,
                subtitle = artist,
                packageName = c.packageName ?: "",
                durationMs = duration
            ),
            thumb = thumb ?: existing?.artBitmap
        ) ?: return
        historyTracks = MediaHistoryLogic.push(historyTracks, ref)
    }

    /**
     * The session's real secondary action, or null.
     * Priority: a PlaybackState custom action whose id/name
     * plainly means like/favourite or save/library; else a
     * heart/thumb rating the session accepts via
     * ACTION_SET_RATING. Anything else (queue, radio, share,
     * percentage/range rating) is NOT squeezed into the
     * Save/Like slot — null renders nothing.
     */
    private fun resolveCustomAction(
        c: MediaController, state: PlaybackState?,
        meta: MediaMetadata?
    ): MediaCustomAction? {
        try {
            val customs = state?.customActions ?: emptyList()
            for (ca in customs) {
                val hay = ((ca.action ?: "") + " " +
                    (ca.name?.toString() ?: "")).lowercase()
                val like = listOf(
                    "like", "favourite", "favorite", "heart"
                ).any { hay.contains(it) }
                val save = listOf(
                    "save", "library", "bookmark", "collection"
                ).any { hay.contains(it) }
                if (!like && !save) continue
                // Toggle-style names carry the state: an
                // "Unlike"/"Remove from library" action only
                // exists while the track IS liked/saved.
                val active = listOf(
                    "unlike", "unfavourite", "unfavorite",
                    "remove", "saved", "liked", "in library",
                    "in your library"
                ).any { hay.contains(it) }
                return MediaCustomAction(
                    kind = if (like) {
                        MediaCustomActionKind.LIKE
                    } else MediaCustomActionKind.SAVE,
                    active = active
                )
            }
            val actions = state?.actions ?: 0L
            if (actions and PlaybackState.ACTION_SET_RATING == 0L) {
                return null
            }
            val rating = meta?.getRating(
                MediaMetadata.METADATA_KEY_USER_RATING)
                ?: meta?.getRating(
                    MediaMetadata.METADATA_KEY_RATING)
            return when (c.ratingType) {
                Rating.RATING_HEART -> MediaCustomAction(
                    MediaCustomActionKind.LIKE,
                    active = rating?.isRated == true &&
                        rating.hasHeart()
                )
                Rating.RATING_THUMB_UP_DOWN -> MediaCustomAction(
                    MediaCustomActionKind.LIKE,
                    active = rating?.isRated == true &&
                        rating.isThumbUp
                )
                else -> null
            }
        } catch (t: Throwable) {
            return null
        }
    }

    /**
     * Fire the real custom action / rating toggle for the
     * current session. Re-resolves against the fresh
     * controller (never a stale id), then republishes so the
     * slot's active state reflects the session's answer.
     */
    fun performCustomAction(context: Context? = null) {
        val ctx = context?.applicationContext ?: appContext
            ?: return
        appContext = ctx
        val c = freshController(ctx) ?: return
        val state = c.playbackState
        val resolved = resolveCustomAction(c, state, c.metadata)
            ?: return
        var sent = false
        var route = "none"
        try {
            val customs = state?.customActions ?: emptyList()
            val match = customs.firstOrNull { ca ->
                val hay = ((ca.action ?: "") + " " +
                    (ca.name?.toString() ?: "")).lowercase()
                when (resolved.kind) {
                    MediaCustomActionKind.LIKE -> listOf(
                        "like", "favourite", "favorite", "heart"
                    ).any { hay.contains(it) }
                    MediaCustomActionKind.SAVE -> listOf(
                        "save", "library", "bookmark",
                        "collection"
                    ).any { hay.contains(it) }
                }
            }
            if (match != null) {
                c.transportControls.sendCustomAction(
                    match.action, null)
                sent = true; route = "custom"
            } else if (state != null &&
                state.actions and
                    PlaybackState.ACTION_SET_RATING != 0L
            ) {
                val rating = when (c.ratingType) {
                    Rating.RATING_HEART ->
                        Rating.newHeartRating(!resolved.active)
                    Rating.RATING_THUMB_UP_DOWN ->
                        Rating.newThumbRating(!resolved.active)
                    else -> null
                }
                if (rating != null) {
                    c.transportControls.setRating(rating)
                    sent = true; route = "rating"
                }
            }
        } catch (t: Throwable) { sent = false }
        DiagLog.log(
            DiagLog.SOURCE,
            "mediaDiag custom kind=${resolved.kind} " +
                "active=${resolved.active} route=$route " +
                "sent=$sent pkg=${c.packageName}")
        if (sent) {
            handler.postDelayed({ refreshNow(ctx) }, 400L)
            handler.postDelayed({ refreshNow(ctx) }, 1200L)
        }
    }

    /** Any session actually playing/buffering (privacy gate). */
    fun isAnyPlaying(context: Context): Boolean = try {
        activeSessions(context).any {
            it.playbackState?.state ==
                PlaybackState.STATE_PLAYING ||
                it.playbackState?.state ==
                    PlaybackState.STATE_BUFFERING
        } || isPlaying()
    } catch (t: Throwable) { isPlaying() }

    /**
     * Privacy Pause: pause the playing session through the
     * verified multi-route control chain. Works even when
     * the media card is hidden (integration off / live-hide):
     * the playing session is re-resolved, not assumed.
     */
    fun pauseForPrivacy(context: Context): Boolean {
        val ctx = context.applicationContext
        appContext = ctx
        val playing = try {
            activeSessions(ctx).firstOrNull {
                it.playbackState?.state ==
                    PlaybackState.STATE_PLAYING ||
                    it.playbackState?.state ==
                        PlaybackState.STATE_BUFFERING
            }
        } catch (t: Throwable) { null }
        val pkg = playing?.packageName ?: currentPackage
        if (pkg.isBlank()) return false
        if (playing == null && !isPlaying()) return false
        currentPackage = pkg
        DiagLog.log(
            DiagLog.SOURCE,
            "mediaDiag privacyPause pkg=$pkg")
        control(ctx, "pause")
        return true
    }

    /** Seekbar disabled for a proven-dead session / cache-none. */
    private fun isSeekDead(
        context: Context, c: MediaController
    ): Boolean {
        val key = "${c.packageName}|${c.sessionToken.hashCode()}"
        if (key == seekDeadKey) return true
        val entry = seekCacheEntry(context, c.packageName ?: "")
        return entry != null &&
            entry.routeName == SeekLogic.CacheEntry.NONE_ROUTE &&
            !entry.isExpired(SystemClock.elapsedRealtime())
    }

    private fun artHash(b: Bitmap): Int {
        var h = b.width * 31 + b.height
        try {
            val pts = listOf(
                0 to 0, b.width / 2 to b.height / 2,
                b.width - 1 to b.height - 1,
                b.width / 4 to b.height / 4,
                3 * b.width / 4 to 3 * b.height / 4)
            for ((x, y) in pts) {
                h = h * 31 + b.getPixel(
                    x.coerceIn(0, b.width - 1),
                    y.coerceIn(0, b.height - 1))
            }
        } catch (e: Exception) { }
        return h
    }

    private fun staleArtGuard(
        art: Bitmap?, title: String, nowMs: Long
    ): Bitmap? {
        if (art == null) return null
        val h = artHash(art)
        if (h == lastArtHash && title != lastArtTitle &&
            lastArtTitle.isNotEmpty()
        ) {
            if (staleArtSinceMs == 0L) staleArtSinceMs = nowMs
            if (nowMs - staleArtSinceMs < 1500L) {
                DiagLog.log(DiagLog.SOURCE,
                    "mediaDiag art stale-held titleChanged=true")
                return null
            }
        }
        lastArtHash = h
        lastArtTitle = title
        staleArtSinceMs = 0L
        return art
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
        val trackTitle = titleOf(meta)
        if (meta == null) {
            return boundedArtOrNull(
                bridgeArt(c.packageName ?: "", trackTitle)
            )
        }
        bitmapArt(meta, MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?.let { return it }
        bitmapArt(meta, MediaMetadata.METADATA_KEY_ART)
            ?.let { return it }
        // Notification large icon = the real video thumbnail for
        // YouTube when metadata art is absent (bridge from listener).
        boundedArtOrNull(
            bridgeArt(c.packageName ?: "", trackTitle)
        )?.let { return it }
        bitmapArt(
            meta, MediaMetadata.METADATA_KEY_DISPLAY_ICON,
            minDim = 64
        )?.let { return it }
        val uriString = try {
            meta.getString(
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI
            ) ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI)
        } catch (t: Throwable) { null }
        if (!uriString.isNullOrBlank()) {
            decodeSampledArt(context, uriString)
                ?.let { return it }
        }
        return null
    }

    private fun bridgeArt(pkg: String, title: String): Bitmap? =
        try {
            MediaArtBridge.artFor(pkg, title)
        } catch (t: Throwable) { null }

    /** Metadata bitmap, placeholder-filtered and bounded.
     *  Throwable-guarded: a huge/hostile bitmap degrades to
     *  the next art source, never a lost publish. */
    private fun bitmapArt(
        meta: MediaMetadata, key: String, minDim: Int = 0
    ): Bitmap? = try {
        meta.getBitmap(key)
            ?.takeIf { it.width >= minDim && it.height >= minDim }
            ?.let { boundedArtOrNull(it) }
    } catch (t: Throwable) { null }

    /** Placeholder filter + long-edge cap (MediaArtBounds). */
    private fun boundedArtOrNull(bitmap: Bitmap?): Bitmap? {
        val art = bitmap?.takeUnless { isPlaceholderArt(it) }
            ?: return null
        val (w, h) = MediaArtBounds.scaledSize(
            art.width, art.height
        )
        if (w == art.width && h == art.height) return art
        return try {
            Bitmap.createScaledBitmap(art, w, h, true)
        } catch (t: Throwable) {
            // Scaling failed (memory pressure): dropping art
            // beats retaining an unbounded bitmap in cache.
            null
        }
    }

    /**
     * URI art (v446 P1-2): bounds decode first, then a
     * sampled decode — a 4000x4000 provider image can no
     * longer allocate ~64MB on the main thread. Throwable
     * (incl. OOM) degrades to no art, pill still publishes.
     */
    private fun decodeSampledArt(
        context: Context, uriString: String
    ): Bitmap? {
        val uri = try {
            Uri.parse(uriString)
        } catch (t: Throwable) { return null }
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        try {
            context.contentResolver.openInputStream(uri)
                ?.use { input ->
                    BitmapFactory.decodeStream(
                        input, null, bounds
                    )
                } ?: return null
        } catch (t: Throwable) { return null }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = MediaArtBounds.sampleSize(
                bounds.outWidth, bounds.outHeight
            )
        }
        val decoded = try {
            context.contentResolver.openInputStream(uri)
                ?.use { input ->
                    BitmapFactory.decodeStream(input, null, opts)
                }
        } catch (t: Throwable) { null }
        return boundedArtOrNull(decoded)
    }

    private fun isPlaceholderArt(bitmap: Bitmap): Boolean {
        // A wide bitmap is a real video thumbnail even when dark /
        // low-chroma (title cards); placeholder discs are square.
        if (bitmap.width >= 320 && bitmap.width > bitmap.height) {
            return false
        }
        return try {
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
    }

    fun isPlaying(): Boolean =
        controller?.playbackState?.state ==
            PlaybackState.STATE_PLAYING

    fun hasSession(): Boolean = controller != null

    /**
     * Transport control with max compatibility
     * (v4.2.38): fresh session controller first
     * (never the stale cached one), verify the state
     * actually flips, then notification action, then
     * media key event. Diag: mediaDiag route/result.
     */
    private val toggleGuard = MediaToggleGuard()

    fun playPause(context: Context? = null) {
        val ctx = context?.applicationContext
            ?: appContext
        if (ctx == null) {
            DiagLog.log(
                DiagLog.SOURCE,
                "mediaDiag tap=playPause pkg=$currentPackage " +
                    "route=none result=no-context")
            return
        }
        appContext = ctx
        val fresh = freshController(ctx)
        DiagLog.log(
            DiagLog.SOURCE,
            "mediaDiag tap=playPause pkg=$currentPackage " +
                "session=${fresh != null} " +
                "state=${fresh?.playbackState?.state} " +
                "token=${MediaControlBridge
                    .tokenFor(currentPackage) != null}")
        // Double-fire guard: one tap delivered twice must not
        // toggle twice (v4.2.60).
        if (!toggleGuard.accept(
                currentPackage,
                android.os.SystemClock.elapsedRealtime())
        ) {
            DiagLog.log(
                DiagLog.SOURCE,
                "mediaDiag tap=playPause pkg=$currentPackage " +
                    "result=double-fire-suppressed")
            return
        }
        control(
            ctx,
            MediaToggleLogic.toggleAction(
                fresh?.playbackState?.state))
    }

    fun next(context: Context? = null) {
        val ctx = context?.applicationContext
            ?: appContext
        DiagLog.log(
            DiagLog.SOURCE,
            "mediaDiag tap=next pkg=$currentPackage " +
                "ctx=${ctx != null}")
        if (ctx != null) {
            appContext = ctx
            control(ctx, "next")
        }
    }

    fun previous(context: Context? = null) {
        val ctx = context?.applicationContext
            ?: appContext
        DiagLog.log(
            DiagLog.SOURCE,
            "mediaDiag tap=previous pkg=$currentPackage " +
                "ctx=${ctx != null}")
        if (ctx != null) {
            appContext = ctx
            control(ctx, "previous")
        }
    }

    /** Fresh controller for [pkg]: active sessions matching the
     *  package only (never any playing app), notification token
     *  bridge second, cached controller last if it matches. */
    private fun freshController(
        context: Context
    ): MediaController? = freshControllerFor(context, currentPackage)

    private fun freshControllerFor(
        context: Context, pkg: String
    ): MediaController? {
        val sessions = activeSessions(context)
        val fromSessions = if (pkg.isBlank()) {
            sessions.firstOrNull {
                it.playbackState?.state ==
                    PlaybackState.STATE_PLAYING
            } ?: sessions.firstOrNull { it.metadata != null }
        } else {
            val mine = sessions.filter { it.packageName == pkg }
            mine.firstOrNull {
                it.playbackState?.state ==
                    PlaybackState.STATE_PLAYING
            } ?: mine.firstOrNull()
        }
        if (fromSessions != null) {
            if (controller?.sessionToken !=
                fromSessions.sessionToken &&
                (pkg.isBlank() || pkg == currentPackage)
            ) {
                controller = fromSessions
            }
            return fromSessions
        }
        if (pkg.isNotBlank()) {
            val token = MediaControlBridge.tokenFor(pkg)
            if (token != null) {
                try {
                    return MediaController(context, token)
                } catch (e: Exception) { /* stale token */ }
            }
        }
        return controller?.takeIf {
            pkg.isBlank() || it.packageName == pkg
        }
    }

    // v4.2.39 per-app learned route: route that actually
    // flipped state is cached and tried FIRST next time
    // (BitChord: session dead, notif-action works — no
    // more 650ms dead wait on every tap).
    private fun routePrefs(context: Context) =
        context.getSharedPreferences(
            "media_routes", Context.MODE_PRIVATE)

    private fun learnedRoute(
        context: Context, pkg: String
    ): String? = routePrefs(context).all[pkg] as? String

    /**
     * Seek route cache v3 (seek3:pkg: direction steps +
     * burstOk); v2/legacy values decode as untrusted hints.
     */
    private fun seekCacheEntry(
        context: Context, pkg: String
    ): SeekLogic.CacheEntry? {
        if (pkg.isBlank()) return null
        val prefs = routePrefs(context)
        // Type-safe reads: a legacy non-String value must
        // decode as absent, never ClassCastException.
        val all = prefs.all
        return SeekLogic.CacheEntry.decode(
            (all["seek3:$pkg"] as? String)
                ?: (all["seek2:$pkg"] as? String)
                ?: (all["seek:$pkg"] as? String))
    }

    private fun learnSeekCache(
        context: Context, pkg: String,
        entry: SeekLogic.CacheEntry
    ) {
        if (pkg.isBlank()) return
        routePrefs(context).edit()
            .putString("seek3:$pkg", entry.encode())
            .remove("seek2:$pkg").remove("seek:$pkg").apply()
    }

    private fun learnRoute(
        context: Context, pkg: String, route: String
    ) {
        if (pkg.isBlank()) return
        routePrefs(context).edit().putString(pkg, route).apply()
        DiagLog.log(DiagLog.SOURCE,
            "mediaDiag pkg=$pkg learnedRoute=$route")
    }

    private fun trackKey(c: MediaController?): String =
        if (c?.metadata == null) "" else trackKeyOf(c.metadata)

    private fun sendRoute(
        context: Context, pkg: String,
        action: String, route: String
    ): Boolean {
        val c = freshController(context)
        return try {
            when (route) {
                "session" -> {
                    val tc = c?.transportControls
                        ?: return false
                    when (action) {
                        "play" -> tc.play()
                        "pause" -> tc.pause()
                        "next" -> tc.skipToNext()
                        else -> tc.skipToPrevious()
                    }
                    true
                }
                "notif" -> {
                    val labels = when (action) {
                        "play" -> listOf("play", "resume")
                        "pause" -> listOf("pause")
                        "next" -> listOf("next", "skip_next",
                            "skipnext", "forward")
                        else -> listOf("previous", "prev",
                            "skip_previous", "skipprevious",
                            "rewind")
                    }
                    val pi = MediaControlBridge
                        .actionFor(pkg, labels) ?: return false
                    BalLaunch.send(context, pi)
                }
                "media-button" -> {
                    val ctrl = c ?: return false
                    val code = keyCodeFor(action)
                    ctrl.dispatchMediaButtonEvent(
                        android.view.KeyEvent(
                            android.view.KeyEvent.ACTION_DOWN,
                            code))
                    ctrl.dispatchMediaButtonEvent(
                        android.view.KeyEvent(
                            android.view.KeyEvent.ACTION_UP,
                            code))
                    true
                }
                else -> { // key-event
                    val am = context.getSystemService(
                        android.media.AudioManager::class.java)
                        ?: return false
                    val code = keyCodeFor(action)
                    am.dispatchMediaKeyEvent(
                        android.view.KeyEvent(
                            android.view.KeyEvent.ACTION_DOWN,
                            code))
                    am.dispatchMediaKeyEvent(
                        android.view.KeyEvent(
                            android.view.KeyEvent.ACTION_UP,
                            code))
                    true
                }
            }
        } catch (e: Exception) { false }
    }

    private fun keyCodeFor(action: String): Int = when (action) {
        "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
        "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
        "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
        else -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
    }

    private fun control(context: Context, action: String) {
        val pkg = currentPackage
        val c0 = freshController(context)
        val beforeState = c0?.playbackState?.state
        val beforeTrack = trackKey(c0)
        val beforePos = c0?.playbackState?.position ?: 0L
        // Optimistic UI: flip icon instantly, refresh soon.
        optimisticPlaying = when (action) {
            "play" -> true; "pause" -> false; else -> null
        }
        optimisticUntilMs =
            SystemClock.elapsedRealtime() + 1200L
        publish(context)
        val all = listOf(
            "session", "notif", "media-button", "key-event")
        val learned = learnedRoute(context, pkg)
        val chain = if (learned != null && learned in all) {
            listOf(learned) + all.filter { it != learned }
        } else all
        DiagLog.log(DiagLog.SOURCE,
            "mediaDiag pkg=$pkg action=$action " +
                "chain=${chain.joinToString(">")} " +
                "learned=$learned")
        fun attempt(index: Int) {
            if (index >= chain.size) {
                optimisticPlaying = null
                DiagLog.log(DiagLog.SOURCE,
                    "mediaDiag pkg=$pkg action=$action " +
                        "route=none result=all-fail")
                refreshNow(context); return
            }
            val route = chain[index]
            val sent = sendRoute(context, pkg, action, route)
            DiagLog.log(DiagLog.SOURCE,
                "mediaDiag pkg=$pkg action=$action " +
                    "route=$route sent=$sent")
            if (!sent) { attempt(index + 1); return }
            // Short verify: 320ms (was 650). Learned route
            // is first, so known apps feel instant.
            handler.postDelayed({
                refreshNow(context)
                val c = freshController(context)
                // Buffering-aware verify (v4.2.60): play that
                // lands in BUFFERING has landed; pause from
                // BUFFERING must leave buffering. The old
                // STATE_PLAYING-only check retried into the
                // next route and could toggle back.
                val ok = when (action) {
                    "pause", "play" -> MediaToggleLogic.verified(
                        action, beforeState,
                        c?.playbackState?.state)
                    "next" -> trackKey(c) != beforeTrack &&
                        trackKey(c).isNotBlank()
                    else -> (trackKey(c) != beforeTrack &&
                        trackKey(c).isNotBlank()) ||
                        (c?.playbackState?.position ?: 0L) <
                        beforePos - 3000L
                }
                if (ok) {
                    learnRoute(context, pkg, route)
                    DiagLog.log(DiagLog.SOURCE,
                        "mediaDiag pkg=$pkg action=$action " +
                            "route=$route result=ok")
                    handler.postDelayed(
                        { refreshNow(context) }, 250L)
                } else {
                    attempt(index + 1)
                }
            }, 320L)
        }
        attempt(0)
    }

    private val notifForwardLabels = listOf(
        "fast forward", "fast_forward", "seek forward",
        "forward 10", "10 seconds forward")
    private val notifRewindLabels = listOf(
        "rewind", "seek back", "seek backward",
        "back 10", "10 seconds back")

    /**
     * Seek via SeekEngine (v4.2.43). Identity snapshot pinned by
     * card package + session token + track; every phase
     * re-resolves fresh for that identity. No pending display
     * without a dispatched seek: early failure publishes
     * seekState=failed so the card reverts immediately.
     */
    fun seekFraction(fraction: Float, pkgOverride: String = "") {
        val ctx = appContext
        val pkg = pkgOverride.ifBlank { currentPackage }
        val gen = ++seekGeneration
        seekEngine?.cancel(); seekEngine = null
        seekHoldExpired = false
        lastSeekAtMs = SystemClock.elapsedRealtime()
        val c = if (ctx != null && pkg.isNotBlank()) {
            freshControllerFor(ctx, pkg)
        } else controller?.takeIf { it.packageName == pkg }
        val duration = c?.metadata?.getLong(
            MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (ctx == null || c == null || duration <= 0L) {
            pendingSeek = SeekScrubLogic.Idle
            seekOutcome = "failed"
            DiagLog.log(
                DiagLog.SOURCE,
                "seekDiag gen=$gen pkg=$pkg event=start " +
                    "result=no-session")
            ctx?.let { publish(it) }
            return
        }
        val target = (fraction.coerceIn(0f, 1f) * duration)
            .toLong().coerceIn(0L, duration)
        val identity = identityKeyOf(c.metadata)
        var pinnedToken = c.sessionToken
        // Glide origin: scrubbed = finger already at target;
        // tap/seekBy = real position shown at release.
        seekDisplayStartMs = if (scrubFraction != null) target
        else extrapolatedNow(c, duration)
        pendingTrackKey = identity
        pendingSeek = SeekScrubLogic.PendingSeek(
            target, lastSeekAtMs, gen, identity)
        seekOutcome = "pending"

        fun resolveSession(): MediaController? {
            val mine = activeSessions(ctx)
                .filter { it.packageName == pkg }
            mine.firstOrNull { it.sessionToken == pinnedToken }
                ?.let { return it }
            // Adopt a replacement token only for the same track.
            val adopted = mine.firstOrNull {
                identityKeyOf(it.metadata) == identity
            }
            if (adopted != null) {
                pinnedToken = adopted.sessionToken
                DiagLog.log(
                    DiagLog.SOURCE,
                    "seekDiag gen=$gen pkg=$pkg " +
                        "event=token-adopted")
            }
            return adopted
        }
        fun tokenController(): MediaController? {
            val token = MediaControlBridge.tokenFor(pkg)
                ?: return null
            return try {
                MediaController(ctx, token).takeIf {
                    identityKeyOf(it.metadata) == identity
                }
            } catch (e: Exception) { null }
        }
        fun sampleOf(ctrl: MediaController?): SeekLogic.RawSample? {
            val st = ctrl?.playbackState ?: return null
            return SeekLogic.RawSample(
                positionMs = st.position,
                updateTimeMs = st.lastPositionUpdateTime,
                playing = st.state == PlaybackState.STATE_PLAYING,
                buffering = st.state == PlaybackState.STATE_BUFFERING ||
                    st.state == PlaybackState.STATE_CONNECTING,
                speed = st.playbackSpeed)
        }

        val port = object : SeekEngine.Port {
            override fun sample(): SeekLogic.RawSample? =
                sampleOf(resolveSession() ?: tokenController())

            override fun seekTo(
                route: SeekLogic.Route, targetMs: Long
            ): Boolean {
                val ctrl = if (route ==
                    SeekLogic.Route.TOKEN_SESSION
                ) tokenController() else resolveSession()
                if (ctrl == null ||
                    identityKeyOf(ctrl.metadata) != identity
                ) return false
                return try {
                    ctrl.transportControls.seekTo(targetMs); true
                } catch (e: Exception) { false }
            }

            override fun step(
                route: SeekLogic.Route, forward: Boolean
            ): Boolean = try {
                when (route) {
                    SeekLogic.Route.STEP_TRANSPORT -> {
                        val ctrl = resolveSession()
                            ?: return false
                        val acts = ctrl.playbackState?.actions
                            ?: 0L
                        when {
                            forward && acts and
                                PlaybackState
                                    .ACTION_FAST_FORWARD != 0L -> {
                                ctrl.transportControls
                                    .fastForward(); true
                            }
                            !forward && acts and
                                PlaybackState
                                    .ACTION_REWIND != 0L -> {
                                ctrl.transportControls
                                    .rewind(); true
                            }
                            else -> false
                        }
                    }
                    SeekLogic.Route.STEP_BUTTON -> {
                        val ctrl = resolveSession()
                            ?: return false
                        val code = if (forward) {
                            android.view.KeyEvent
                                .KEYCODE_MEDIA_FAST_FORWARD
                        } else {
                            android.view.KeyEvent
                                .KEYCODE_MEDIA_REWIND
                        }
                        ctrl.dispatchMediaButtonEvent(
                            android.view.KeyEvent(
                                android.view.KeyEvent
                                    .ACTION_DOWN, code))
                        ctrl.dispatchMediaButtonEvent(
                            android.view.KeyEvent(
                                android.view.KeyEvent
                                    .ACTION_UP, code))
                        true
                    }
                    SeekLogic.Route.STEP_NOTIF -> {
                        val labels = if (forward) {
                            notifForwardLabels
                        } else notifRewindLabels
                        val pi = MediaControlBridge
                            .actionFor(pkg, labels)
                            ?: return false
                        BalLaunch.send(ctx, pi)
                    }
                    SeekLogic.Route.STEP_KEY -> {
                        val am = ctx.getSystemService(
                            android.media.AudioManager::class.java)
                            ?: return false
                        val code = if (forward) {
                            android.view.KeyEvent
                                .KEYCODE_MEDIA_FAST_FORWARD
                        } else {
                            android.view.KeyEvent
                                .KEYCODE_MEDIA_REWIND
                        }
                        am.dispatchMediaKeyEvent(
                            android.view.KeyEvent(
                                android.view.KeyEvent
                                    .ACTION_DOWN, code))
                        am.dispatchMediaKeyEvent(
                            android.view.KeyEvent(
                                android.view.KeyEvent
                                    .ACTION_UP, code))
                        true
                    }
                    else -> false
                }
            } catch (e: Exception) { false }

            /**
             * Batch presses on the pinned controller, resolved
             * ONCE for the whole batch (no per-press session
             * re-resolution, no controller switch mid-batch).
             * Transport/button only; notif/key never batch.
             */
            override fun stepBatch(
                route: SeekLogic.Route, forward: Boolean,
                count: Int
            ): Int {
                if (!route.batchable || count <= 0) return 0
                val ctrl = resolveSession() ?: return 0
                if (identityKeyOf(ctrl.metadata) != identity) {
                    return 0
                }
                var sent = 0
                try {
                    when (route) {
                        SeekLogic.Route.STEP_TRANSPORT -> {
                            val acts =
                                ctrl.playbackState?.actions ?: 0L
                            val supported = if (forward) {
                                acts and PlaybackState
                                    .ACTION_FAST_FORWARD != 0L
                            } else {
                                acts and PlaybackState
                                    .ACTION_REWIND != 0L
                            }
                            if (!supported) return 0
                            repeat(count) {
                                if (forward) {
                                    ctrl.transportControls
                                        .fastForward()
                                } else {
                                    ctrl.transportControls.rewind()
                                }
                                sent++
                            }
                        }
                        SeekLogic.Route.STEP_BUTTON -> {
                            val code = if (forward) {
                                android.view.KeyEvent
                                    .KEYCODE_MEDIA_FAST_FORWARD
                            } else {
                                android.view.KeyEvent
                                    .KEYCODE_MEDIA_REWIND
                            }
                            repeat(count) {
                                ctrl.dispatchMediaButtonEvent(
                                    android.view.KeyEvent(
                                        android.view.KeyEvent
                                            .ACTION_DOWN, code))
                                ctrl.dispatchMediaButtonEvent(
                                    android.view.KeyEvent(
                                        android.view.KeyEvent
                                            .ACTION_UP, code))
                                sent++
                            }
                        }
                        else -> return 0
                    }
                } catch (e: Exception) {
                    // Return presses actually dispatched; the
                    // engine acks movement for exactly those.
                }
                return sent
            }
        }

        val seekSupported = (c.playbackState?.actions ?: 0L) and
            PlaybackState.ACTION_SEEK_TO != 0L
        val bridgeToken = MediaControlBridge.tokenFor(pkg)
        val engine = SeekEngine(
            generation = gen, pkg = pkg, targetMs = target,
            durationMs = duration, seekSupported = seekSupported,
            hasTokenRoute = bridgeToken != null &&
                bridgeToken != pinnedToken,
            hasNotifStep = MediaControlBridge.actionFor(
                pkg, notifForwardLabels + notifRewindLabels) != null,
            learned = seekCacheEntry(ctx, pkg),
            port = port,
            clock = SeekEngine.Clock {
                SystemClock.elapsedRealtime()
            },
            scheduler = SeekEngine.Scheduler { delay, block ->
                handler.postDelayed({ block() }, delay)
            },
            store = object : SeekEngine.RouteStore {
                override fun learn(
                    pkg: String, entry: SeekLogic.CacheEntry
                ) = learnSeekCache(ctx, pkg, entry)

                override fun clear(pkg: String) {
                    routePrefs(ctx).edit()
                        .remove("seek3:$pkg")
                        .remove("seek2:$pkg")
                        .remove("seek:$pkg").apply()
                }
            },
            diag = { DiagLog.log(DiagLog.SOURCE, it) },
            listener = object : SeekEngine.Listener {
                override fun onHoldExpired(generation: Int) {
                    if (generation != seekGeneration) return
                    seekHoldExpired = true
                    seekOutcome = "reverting"
                    publish(ctx)
                }

                override fun onFinished(
                    generation: Int,
                    outcome: SeekEngine.Outcome,
                    route: SeekLogic.Route?
                ) {
                    if (generation != seekGeneration) return
                    seekEngine = null
                    pendingSeek = SeekScrubLogic.Idle
                    seekOutcome = when (outcome) {
                        SeekEngine.Outcome.CONFIRMED -> "confirmed"
                        SeekEngine.Outcome.APPROX -> "approx"
                        SeekEngine.Outcome.FAILED -> "failed"
                        SeekEngine.Outcome.FAILED_DEAD -> "dead"
                    }
                    if (outcome ==
                        SeekEngine.Outcome.FAILED_DEAD
                    ) {
                        seekDeadKey =
                            "$pkg|${pinnedToken.hashCode()}"
                    }
                    publish(ctx)
                }
            })
        seekEngine = engine
        publish(ctx)
        engine.start()
    }

    private fun extrapolatedNow(
        c: MediaController, duration: Long
    ): Long {
        val st = c.playbackState
        // Timeline advances only in STATE_PLAYING; buffering
        // freezes at the sample (same rule as publish()).
        val playing = st?.state == PlaybackState.STATE_PLAYING
        return SeekScrubLogic.extrapolatedPositionMs(
            st?.position ?: -1L, st?.lastPositionUpdateTime ?: 0L,
            SystemClock.elapsedRealtime(), st?.playbackSpeed ?: 1f,
            duration, playing)
    }

    fun seekBy(deltaMs: Long) {
        val c = controller
            ?: appContext?.let { freshController(it) } ?: return
        val duration = c.metadata?.getLong(
            MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (duration <= 0L) return
        val pos = extrapolatedNow(c, duration)
        val target = (pos + deltaMs).coerceIn(0, duration)
        seekFraction(
            target.toFloat() / duration.toFloat(),
            c.packageName ?: "")
    }

    // Cached value only: rootInActiveWindow on main can
    // self-deadlock against our own overlay (GitHub #6 ANR).
    private fun foregroundPackage(): String? =
        OverlayController.foregroundPackage()

    /** SessionActivity via the notification-token bridge, for
     *  when the session is absent from active sessions (the
     *  seek path already had this route; open did not). */
    private fun tokenSessionActivity(
        context: Context, pkg: String
    ): android.app.PendingIntent? {
        val token = MediaControlBridge.tokenFor(pkg) ?: return null
        return try {
            MediaController(context, token).sessionActivity
        } catch (e: Exception) { null }
    }

    /**
     * Open the card's app with confirmation (audit 2026-12-21):
     * sent is not opened. sessionActivity (active session, then
     * notification-token bridge) -> contentIntent -> launch
     * intent, each checked against the foreground package
     * after 800ms; the card is never removed on sent.
     *
     * v4.2.45: collapse the island on open, like every other
     * card. Media was the only card that stayed expanded over
     * the opened app — the user saw the island, not the app
     * (tap "didn't open"), and the foreground check saw our
     * own overlay window, so the chain kept firing routes.
     * Suppressed taps (debounce / after-seek / no package)
     * never collapse.
     */
    fun openApp(context: Context, pkgOverride: String = "") {
        val now = System.currentTimeMillis()
        if (now - lastLaunchAt < 750) return
        // A slider tap that also reaches the card-body click must
        // not open the app on top of the seek. Same-gesture
        // double-fire lands within a frame; 300ms covers it
        // without eating a genuine fast tap on the card.
        if (SystemClock.elapsedRealtime() - lastSeekAtMs < 300L) {
            DiagLog.log(
                DiagLog.SOURCE,
                "mediaDiag open suppressed after-seek")
            return
        }
        val pkg = pkgOverride.ifBlank { currentPackage }
        if (pkg.isBlank()) {
            DiagLog.log(
                DiagLog.SOURCE,
                "mediaDiag open pkg= route=none result=no-pkg")
            return
        }
        lastLaunchAt = now
        IslandState.setExpanded(false)
        val gen = ++openGeneration
        val routes = listOf(
            "session-activity", "content-intent", "launch")
        fun attempt(index: Int) {
            if (gen != openGeneration) return
            if (index >= routes.size) return
            val route = routes[index]
            val sent = when (route) {
                "session-activity" -> try {
                    val pending = freshControllerFor(context, pkg)
                        ?.sessionActivity
                        ?: tokenSessionActivity(context, pkg)
                    pending?.let { BalLaunch.send(context, it) }
                        ?: false
                } catch (e: Exception) { false }
                "content-intent" ->
                    MediaControlBridge.contentIntentFor(pkg)
                        ?.let { BalLaunch.send(context, it) }
                        ?: false
                else -> BalLaunch.launchPackage(context, pkg)
            }
            DiagLog.log(
                DiagLog.SOURCE,
                "mediaDiag pkg=$pkg open route=$route " +
                    "sent=$sent confirm=pending")
            if (!sent) { attempt(index + 1); return }
            fun confirm(rechecksLeft: Int) {
                handler.postDelayed({
                    if (gen != openGeneration) return@postDelayed
                    val foreground = foregroundPackage()
                    when (MediaOpenLogic.decide(
                        index, routes.size, foreground, pkg)) {
                        MediaOpenLogic.Decision.CONFIRMED ->
                            DiagLog.log(
                                DiagLog.SOURCE,
                                "mediaDiag pkg=$pkg open " +
                                    "route=$route result=confirmed")
                        MediaOpenLogic.Decision.NEXT_ROUTE -> {
                            if (MediaOpenLogic.shouldRecheck(
                                    foreground, context.packageName,
                                    rechecksLeft)
                            ) {
                                // No signal yet (a11y off / own
                                // window / cold start): one more
                                // check before duplicating the
                                // open via the next route.
                                DiagLog.log(
                                    DiagLog.SOURCE,
                                    "mediaDiag pkg=$pkg open " +
                                        "route=$route " +
                                        "result=no-signal-recheck")
                                confirm(rechecksLeft - 1)
                            } else {
                                DiagLog.log(
                                    DiagLog.SOURCE,
                                    "mediaDiag pkg=$pkg open " +
                                        "route=$route " +
                                        "result=unconfirmed-next " +
                                        "signal=${foreground != null}")
                                attempt(index + 1)
                            }
                        }
                        MediaOpenLogic.Decision.UNCONFIRMED_FINAL ->
                            DiagLog.log(
                                DiagLog.SOURCE,
                                "mediaDiag pkg=$pkg open " +
                                    "route=$route " +
                                    "result=sent-unconfirmed " +
                                    "signal=${foreground != null}")
                    }
                }, MediaOpenLogic.CONFIRM_DELAY_MS)
            }
            confirm(MediaOpenLogic.NO_SIGNAL_RECHECKS)
        }
        attempt(0)
    }

}


/**
 * Notification-thumbnail bridge (v4.2.19): the listener stashes the
 * media notification's large icon per package; MediaSource uses it
 * when session metadata carries no artwork (YouTube). One bitmap,
 * replaced on each post, cleared on removal. No titles stored.
 */
object MediaArtBridge {
    @Volatile private var pkg: String = ""
    @Volatile private var art: Bitmap? = null
    @Volatile private var title: String = ""

    fun offer(packageName: String, bitmap: Bitmap?, notifTitle: String = "") {
        if (bitmap == null) return
        pkg = packageName
        art = bitmap
        title = notifTitle
    }

    /** Only when the notification title matches the track:
     *  previous-track / other-notification art never shows. */
    fun artFor(packageName: String, trackTitle: String = ""): Bitmap? =
        if (packageName.isNotBlank() && packageName == pkg &&
            (trackTitle.isBlank() ||
                MediaArtMatchLogic.matches(title, trackTitle))
        ) art else null

    fun clear(packageName: String) {
        if (packageName == pkg) {
            pkg = ""
            art = null
            title = ""
        }
    }
}

/**
 * Media control bridge (v4.2.38): listener stashes the
 * transport notification's session token, actions and
 * contentIntent per package. Control fallback when
 * the session is stale or absent from active sessions.
 * No titles/content stored.
 *
 * v4.2.45: bounded per-package store. The old single slot
 * lost the card app's token/actions/contentIntent as soon
 * as another app's transport notification posted (paused
 * YT Music overwriting playing Poweramp), so the open and
 * control fallbacks silently vanished for the card shown.
 */
object MediaControlBridge {
    private data class Entry(
        val token: android.media.session.MediaSession.Token?,
        val actions: List<Pair<String,
            android.app.PendingIntent>>,
        val contentIntent: android.app.PendingIntent?
    )

    private val store = BoundedPackageStore<Entry>(maxEntries = 4)

    fun offer(
        packageName: String,
        token: android.media.session.MediaSession.Token?,
        actions: List<Pair<String,
            android.app.PendingIntent>>,
        contentIntent: android.app.PendingIntent?
    ) {
        if (packageName.isBlank()) return
        // Latest transport notification wins wholesale per
        // package: a stale same-package token/action/intent
        // must not survive a repost that no longer carries it.
        synchronized(store) {
            store.offer(
                packageName, Entry(token, actions, contentIntent))
        }
    }

    fun tokenFor(packageName: String):
        android.media.session.MediaSession.Token? =
        synchronized(store) { store.get(packageName)?.token }

    fun contentIntentFor(packageName: String):
        android.app.PendingIntent? =
        synchronized(store) {
            store.get(packageName)?.contentIntent
        }

    fun actionFor(
        packageName: String, labels: List<String>
    ): android.app.PendingIntent? {
        val actions = synchronized(store) {
            store.get(packageName)?.actions
        } ?: return null
        return actions.firstOrNull { (label, _) ->
            labels.any {
                label.contains(it, ignoreCase = true)
            }
        }?.second
    }

    fun clear(packageName: String) {
        synchronized(store) { store.clear(packageName) }
    }
}
