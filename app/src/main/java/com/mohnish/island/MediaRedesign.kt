package com.mohnish.island

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.exp

/**
 * Media redesign (v4.2.76, additive — not wired yet).
 *
 * Research basis, translated to measured choices:
 * - Apple Dynamic Island Now Playing: compact = artwork left +
 *   waveform right, centre left empty for the camera; expanded =
 *   artwork/title row, seek bar, then prev/play/next plus ONE
 *   extra slot (AirPlay). This file keeps that grammar exactly:
 *   the extra slot becomes Save/Like, and only when the session
 *   actually offers it (no dead button, no fake state).
 * - iOS Now Playing glass: artwork drives a dark tinted surface,
 *   controls sit on glass, text stays white. Here the tint is
 *   extracted on-device from [CardData.artBitmap] pixels and
 *   luminance-capped (<= 0.08) so white text keeps contrast;
 *   "glass" is layered gradient + 1dp specular edge, NOT a
 *   backdrop blur (the overlay has no backdrop source; claiming
 *   blur would be a lie and a per-frame cost).
 * - Spotify / YouTube Music: Like/Save is the one secondary
 *   action users reach for mid-track; everything else (queue,
 *   share, radio) stays in the app. One slot, 44dp, in the
 *   header — reachable without covering transport.
 * - Droidtools/Droidbubble: spinning vinyl cover + artwork-blur
 *   background is the recognised Android-island media look.
 *   Vinyl here spins only for square music art (never a 16:9
 *   video thumbnail, never spoken audio), 30deg/s (12s/rev),
 *   with spin-up/down inertia instead of a hard start/stop.
 * - Minimal friction: expanded card exposes 6 targets max
 *   (custom, seek, prev, play, next, history) vs a carousel of
 *   6+ secondary actions; play is the largest target (52dp,
 *   centre), prev/next 44dp with 16dp gaps, history is
 *   progressive disclosure (one 40dp toggle, replaces the
 *   seek+transport zone, zero height change), condensed drops
 *   history + EQ + time labels entirely.
 *
 * Height contract: fits the EXISTING CardType.MEDIA heights
 * (196dp expanded / 140dp condensed, Models.kt) — no shell
 * change needed. Budgets are locked in [MediaRedesignTokens]
 * and unit-tested.
 *
 * Integration (coordinator): keep MediaCard's existing seek
 * state block (scrubFraction / pendingFraction /
 * displayFraction / DisposableEffect) untouched and replace
 * only its CardShell body with [MediaRedesignCard], passing
 * displayFraction as [MediaRedesignCard]'s fractionState and
 * the same onScrubChange/onSeek lambdas. Pill: replace the
 * CardType.MEDIA branch body in PillContentInner with
 * [MediaRedesignPillContent], passing iconMod/textMod through.
 * No INTERNET, no new permissions, no session access here:
 * every effect leaves through a callback.
 */

/** Measured layout budget. Sums are tested against 196/140. */
object MediaRedesignTokens {
    // Expanded (196dp shell).
    const val PAD_TOP_DP = 10
    const val PAD_BOTTOM_DP = 10
    const val PAD_H_DP = 20
    const val HEADER_DP = 56          // vinyl 56 / YT art 96x54
    const val HEADER_GAP_DP = 6
    const val SEEK_ZONE_DP = 40       // 28 slider + 12 labels
    const val SEEK_SLIDER_DP = 28
    const val SEEK_LABELS_DP = 12
    const val TRANSPORT_GAP_DP = 4
    const val TRANSPORT_DP = 52       // play 52, prev/next 44
    const val EXPANDED_FIXED_DP = PAD_TOP_DP + HEADER_DP +
        HEADER_GAP_DP + SEEK_ZONE_DP + TRANSPORT_GAP_DP +
        TRANSPORT_DP + PAD_BOTTOM_DP  // 178, slack 18 = spacer

    // Condensed (140dp shell): no labels, no history, no EQ.
    const val C_PAD_TOP_DP = 8
    const val C_PAD_BOTTOM_DP = 8
    const val C_PAD_H_DP = 18
    const val C_HEADER_DP = 44        // vinyl 44 / YT art 76x43
    const val C_HEADER_GAP_DP = 2
    const val C_SEEK_DP = 28
    const val C_TRANSPORT_GAP_DP = 2
    const val C_TRANSPORT_DP = 44     // play 44, prev/next 40
    const val CONDENSED_FIXED_DP = C_PAD_TOP_DP + C_HEADER_DP +
        C_HEADER_GAP_DP + C_SEEK_DP + C_TRANSPORT_GAP_DP +
        C_TRANSPORT_DP + C_PAD_BOTTOM_DP // 136, slack 4

    const val PLAY_DP = 52
    const val PLAY_CONDENSED_DP = 44
    const val SKIP_DP = 44
    const val SKIP_CONDENSED_DP = 40
    const val SKIP_GAP_DP = 16
    const val CUSTOM_DP = 44
    const val CUSTOM_CONDENSED_DP = 40
    const val SIDE_SLOT_DP = 40       // history toggle / EQ
    const val VINYL_DP = 56
    const val VINYL_CONDENSED_DP = 44
    const val VINYL_PILL_DP = 28
    const val TITLE_SP = 17f
    const val TITLE_CONDENSED_SP = 15f
    const val ARTIST_SP = 13.5f
    const val ARTIST_CONDENSED_SP = 12.5f
    const val TIME_SP = 11.5f

    /** 30deg/s = 12s/rev: readable art, visible motion. */
    const val VINYL_DEG_PER_SEC = 30f
    /** Spin-up/down time constants (inertia, never a snap). */
    const val VINYL_SPIN_UP_TAU_MS = 450f
    const val VINYL_SPIN_DOWN_TAU_MS = 700f
}

// ----------------------------------------------------------------
// Last-8 tracks model (pure; coordinator owns persistence)
// ----------------------------------------------------------------

/**
 * One remembered track. [artBitmap] should be a small thumb
 * (<=128px: 8 x 128x128x4B = 512KB worst case); the full
 * bounded art (512px) x8 would retain ~8MB. Coordinator
 * downscales before storing; this model never scales.
 */
data class MediaTrackRef(
    val key: String,
    val title: String,
    val artist: String,
    val packageName: String,
    val artBitmap: Bitmap? = null,
    val durationMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L
)

object MediaHistoryLogic {
    const val MAX_TRACKS = 8

    /** Identity: same song in two apps is two entries. */
    fun keyOf(
        title: String, artist: String, packageName: String
    ): String = packageName.trim().lowercase() + "|" +
        title.trim().lowercase() + "|" +
        artist.trim().lowercase()

    fun fromCard(
        card: CardData,
        thumb: Bitmap? = null,
        nowMs: Long = System.currentTimeMillis()
    ): MediaTrackRef? {
        if (card.title.isBlank()) return null
        return MediaTrackRef(
            key = keyOf(card.title, card.subtitle, card.packageName),
            title = card.title,
            artist = card.subtitle,
            packageName = card.packageName,
            artBitmap = thumb,
            durationMs = card.durationMs,
            lastPlayedAtMs = nowMs
        )
    }

    /**
     * Most-recent-first, deduped by key (replay moves to front
     * and refreshes art/time), capped at [MAX_TRACKS]. Blank
     * titles are ignored — a history of "" helps nobody.
     */
    fun push(
        history: List<MediaTrackRef>,
        track: MediaTrackRef
    ): List<MediaTrackRef> {
        if (track.title.isBlank()) return history.take(MAX_TRACKS)
        val rest = history.filter { it.key != track.key }
        return (listOf(track) + rest).take(MAX_TRACKS)
    }

    /** History minus the currently playing track (strip view). */
    fun previous(
        history: List<MediaTrackRef>,
        currentKey: String
    ): List<MediaTrackRef> =
        history.filter { it.key != currentKey }.take(MAX_TRACKS)
}

// ----------------------------------------------------------------
// Custom action slot (Save / Like)
// ----------------------------------------------------------------

enum class MediaCustomActionKind { SAVE, LIKE }

/**
 * The one secondary slot. Null (the default) renders NOTHING
 * and the title column takes the space — MediaSource does not
 * publish session custom actions / rating today, so until the
 * coordinator surfaces a real one this slot stays absent
 * rather than showing a Save button that saves nothing.
 * [active] = already saved/liked (filled), [enabled] false =
 * visible but inert (e.g. while the session confirms).
 */
data class MediaCustomAction(
    val kind: MediaCustomActionKind,
    val active: Boolean = false,
    val enabled: Boolean = true
) {
    val contentDescription: String
        get() = when (kind) {
            MediaCustomActionKind.SAVE ->
                if (active) "Saved" else "Save"
            MediaCustomActionKind.LIKE ->
                if (active) "Liked" else "Like"
        }
}

object MediaRedesignLogic {
    /** Source label shown ONLY beside a custom action, so the
     *  user knows which library Save/Like lands in. Unknown
     *  packages return null (hide, never guess a brand). */
    fun sourceLabel(packageName: String): String? =
        when (packageName) {
            "com.spotify.music" -> "Spotify"
            "com.google.android.apps.youtube.music" -> "YT Music"
            "com.google.android.youtube" -> "YouTube"
            "app.revanced.android.youtube" -> "YouTube"
            "com.apple.android.music" -> "Apple Music"
            "com.amazon.mp3" -> "Amazon Music"
            "deezer.android.app" -> "Deezer"
            "com.soundcloud.android" -> "SoundCloud"
            else -> null
        }

    /** Vinyl only for square music art: video thumbnails and
     *  spoken audio keep their honest rectangular/square art. */
    fun vinylFor(
        packageName: String,
        spoken: Boolean,
        artWidth: Int,
        artHeight: Int
    ): Boolean {
        if (MediaCardLogic.isYouTube(packageName)) return false
        if (spoken) return false
        if (artWidth > 0 && artHeight > 0 &&
            ArtworkBoxLogic.isWide(artWidth, artHeight)
        ) return false
        return true
    }

    /** Seek is offered only with a real duration and a live
     *  (non-preview, non-dead) session — same gate as today. */
    fun seekEnabled(card: CardData): Boolean =
        !card.isPreview && card.durationMs > 0L &&
            card.extra["seekDead"] != "true"
}

// ----------------------------------------------------------------
// Album-art tint extraction (pure)
// ----------------------------------------------------------------

/**
 * Extracted surface colours. [gradientArgb] is 3 dark bands
 * (top/mid/bottom, luminance <= ~0.08) for the card surface;
 * [accentArgb] is the vivid dominant for EQ / active states;
 * [dominantArgb] is the raw weighted dominant. [isFallback]
 * means the art carried no usable colour (transparent /
 * monochrome) and the slate family was substituted.
 */
data class MediaTint(
    val dominantArgb: Int,
    val accentArgb: Int,
    val gradientArgb: List<Int>,
    val isFallback: Boolean
) {
    val accent: Color get() = Color(accentArgb)
    val gradient: List<Color> get() = gradientArgb.map { Color(it) }

    companion object {
        val FALLBACK = MediaTint(
            dominantArgb = 0xFF232E3D.toInt(),
            accentArgb = 0xFF7FA6C9.toInt(),
            gradientArgb = MediaArtLogic.slateGradient,
            isFallback = true
        )
    }
}

object MediaTintLogic {
    /** Mean chroma below this = monochrome art, no tint. */
    const val MONOCHROME_CHROMA = 0.03

    /**
     * Pure extraction from ARGB [pixels] ([width]x[height],
     * row-major). Dominant = 4-bit-per-channel histogram
     * weighted by chroma, with near-black/near-white pixels
     * downweighted to 0.25 so cover backgrounds and text do
     * not become the accent. Gradient bands reuse the row-
     * third averaging of the existing card, darkened to the
     * alert-colour luminance cap. Paused desaturates 40%
     * toward grey, matching the existing paused treatment.
     */
    fun extract(
        pixels: IntArray,
        width: Int,
        height: Int,
        playing: Boolean
    ): MediaTint {
        if (width <= 0 || height <= 0 ||
            pixels.size < width * height
        ) return MediaTint.FALLBACK

        var opaque = 0
        var chromaSum = 0.0
        // Histogram over 12-bit colour (16^3 buckets).
        val weights = DoubleArray(4096)
        val rSum = LongArray(4096)
        val gSum = LongArray(4096)
        val bSum = LongArray(4096)
        val counts = IntArray(4096)
        for (i in 0 until width * height) {
            val px = pixels[i]
            if (((px ushr 24) and 0xFF) < 128) continue
            opaque++
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val chroma = (maxOf(r, g, b) - minOf(r, g, b)) / 255.0
            chromaSum += chroma
            val lum = AlertColours.luminance(px)
            val weight = (1.0 + 3.0 * chroma) *
                if (lum < 0.02 || lum > 0.72) 0.25 else 1.0
            val bucket = ((r shr 4) shl 8) or
                ((g shr 4) shl 4) or (b shr 4)
            weights[bucket] += weight
            rSum[bucket] += r; gSum[bucket] += g; bSum[bucket] += b
            counts[bucket]++
        }
        if (opaque == 0) return MediaTint.FALLBACK
        if (chromaSum / opaque < MONOCHROME_CHROMA) {
            return MediaTint.FALLBACK
        }

        var best = 0
        for (i in weights.indices) {
            if (weights[i] > weights[best]) best = i
        }
        val n = counts[best].coerceAtLeast(1)
        var dominant = argb(
            (rSum[best] / n).toInt(),
            (gSum[best] / n).toInt(),
            (bSum[best] / n).toInt()
        )
        if (!playing) dominant = desaturate(dominant, 0.40f)
        val accent = vividAccent(dominant)

        val gradient = (0..2).map { band ->
            val y0 = height * band / 3
            val y1 = (height * (band + 1) / 3).coerceAtLeast(y0 + 1)
            var r = 0L; var g = 0L; var b = 0L; var c = 0
            for (y in y0 until minOf(y1, height)) {
                for (x in 0 until width) {
                    val px = pixels[y * width + x]
                    if (((px ushr 24) and 0xFF) < 128) continue
                    r += (px shr 16) and 0xFF
                    g += (px shr 8) and 0xFF
                    b += px and 0xFF
                    c++
                }
            }
            if (c == 0) {
                MediaArtLogic.slateGradient[band]
            } else {
                var bandColour = argb(
                    (r / c).toInt(), (g / c).toInt(), (b / c).toInt()
                )
                if (!playing) {
                    bandColour = desaturate(bandColour, 0.40f)
                }
                // Deep glow, never a pastel slab: keep 34% of
                // the band colour, then cap luminance for
                // white-text contrast (same cap as alert bg).
                AlertColours.capBackground(
                    AlertColours.blend(
                        AlertColours.BLACK_ARGB, bandColour, 0.34f
                    )
                )
            }
        }
        return MediaTint(dominant, accent, gradient, false)
    }

    /** Saturation x1.25 around grey; luminance lifted into
     *  [0.10, 0.65] so the accent reads on a black surface
     *  without glaring. */
    fun vividAccent(argbIn: Int): Int {
        var r = ((argbIn shr 16) and 0xFF).toDouble()
        var g = ((argbIn shr 8) and 0xFF).toDouble()
        var b = (argbIn and 0xFF).toDouble()
        val grey = 0.299 * r + 0.587 * g + 0.114 * b
        r = grey + (r - grey) * 1.25
        g = grey + (g - grey) * 1.25
        b = grey + (b - grey) * 1.25
        var out = argb(
            r.toInt().coerceIn(0, 255),
            g.toInt().coerceIn(0, 255),
            b.toInt().coerceIn(0, 255)
        )
        var guard = 0
        while (AlertColours.luminance(out) < 0.10 && guard < 24) {
            out = AlertColours.blend(out, 0xFFFFFFFF.toInt(), 0.16f)
            guard++
        }
        guard = 0
        while (AlertColours.luminance(out) > 0.65 && guard < 24) {
            out = AlertColours.blend(
                out, AlertColours.BLACK_ARGB, 0.16f
            )
            guard++
        }
        return out
    }

    /** Mix toward its own grey by [fraction] (0..1). */
    fun desaturate(argbIn: Int, fraction: Float): Int {
        val r = (argbIn shr 16) and 0xFF
        val g = (argbIn shr 8) and 0xFF
        val b = argbIn and 0xFF
        val grey = (0.299 * r + 0.587 * g + 0.114 * b).toInt()
        val f = fraction.coerceIn(0f, 1f)
        fun ch(c: Int) = (c + (grey - c) * f).toInt()
            .coerceIn(0, 255)
        return argb(ch(r), ch(g), ch(b))
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or
            (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
}

/** Bitmap -> tint: 24x24 sample (576px), remembered by the
 *  caller. Throwable-guarded like the existing art path: a
 *  recycled bitmap degrades to slate, never a crash. */
fun mediaTintForBitmap(art: Bitmap?, playing: Boolean): MediaTint {
    if (art == null) return MediaTint.FALLBACK
    return try {
        val small = Bitmap.createScaledBitmap(art, 24, 24, true)
        val pixels = IntArray(24 * 24)
        small.getPixels(pixels, 0, 24, 0, 0, 24, 24)
        MediaTintLogic.extract(pixels, 24, 24, playing)
    } catch (t: Throwable) {
        MediaTint.FALLBACK
    }
}

// ----------------------------------------------------------------
// Spinning vinyl (pause-aware)
// ----------------------------------------------------------------

/**
 * Circular artwork on a grooved disc. Rotation velocity eases
 * toward 30deg/s while playing and toward 0 while paused or
 * buffering (tau 450ms up / 700ms down), so pause reads as a
 * turntable spinning down and the angle never snaps back.
 * Angle/velocity live in snapshot state read only inside
 * graphicsLayer: rotation frames recompose nothing. The frame
 * loop exists only while velocity is non-trivial or playback
 * wants motion; a settled paused disc costs zero frames.
 * Reduce-motion (animator scale 0) pins the disc still.
 */
@Composable
fun SpinningVinyl(
    artBitmap: Bitmap?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = MediaRedesignTokens.VINYL_DP.dp,
    buffering: Boolean = false,
    spinEnabled: Boolean = true,
    accent: Color = Color.White,
    fallbackGlyph: Glyph = Glyph.MUSIC
) {
    val reduceMotion = rememberReduceMotion()
    val angle = remember { mutableFloatStateOf(0f) }
    val velocity = remember { mutableFloatStateOf(0f) }
    val wantsSpin = playing && !buffering && spinEnabled &&
        !reduceMotion
    LaunchedEffect(wantsSpin) {
        var lastMs = -1L
        while (true) {
            val frameMs = withFrameMillis { it }
            if (lastMs < 0L) { lastMs = frameMs; continue }
            val dtMs = (frameMs - lastMs).coerceIn(1L, 100L)
            lastMs = frameMs
            val target = if (wantsSpin) {
                MediaRedesignTokens.VINYL_DEG_PER_SEC
            } else 0f
            val tau = if (target > velocity.floatValue) {
                MediaRedesignTokens.VINYL_SPIN_UP_TAU_MS
            } else {
                MediaRedesignTokens.VINYL_SPIN_DOWN_TAU_MS
            }
            val k = 1f - exp(-dtMs / tau)
            velocity.floatValue +=
                (target - velocity.floatValue) * k
            if (!wantsSpin && velocity.floatValue < 0.05f) {
                velocity.floatValue = 0f
                break
            }
            angle.floatValue =
                (angle.floatValue +
                    velocity.floatValue * dtMs / 1000f) % 360f
        }
    }
    // Paused desaturation, same 300ms / 0.38 as the old card.
    val saturation by animateFloatAsState(
        targetValue = if (playing) 1f else 0.38f,
        animationSpec = tween(300, easing = FastOutSlowIn),
        label = "vinylSaturation"
    )
    val resolved = LocalAlertColours.current
    val ringColour = if (resolved?.pureBlack == true) {
        Color.White.copy(alpha = 0.10f)
    } else {
        Color.White.copy(alpha = 0.16f)
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        // Grooved disc + rotating art share one layer rotation.
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                rotationZ = angle.floatValue
            },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // this.size = DrawScope size; plain `size`
                // is the Dp parameter.
                val r = this.size.minDimension / 2f
                drawCircle(Color(0xFF0A0A0C), radius = r)
                // Grooves: 3 hairlines inside the rim.
                listOf(0.94f, 0.88f, 0.82f).forEach { f ->
                    drawCircle(
                        ringColour, radius = r * f,
                        style = Stroke(width = 1f)
                    )
                }
                // One accent tick so rotation is legible even
                // on uniform art (top of disc, 3dp dot).
                drawCircle(
                    accent.copy(alpha = 0.85f),
                    radius = 1.5.dp.toPx(),
                    center = Offset(center.x, center.y - r * 0.88f)
                )
            }
            val artInset = if (size >= 44.dp) 5.dp else 3.dp
            if (artBitmap != null) {
                Image(
                    bitmap = artBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = remember(saturation) {
                        ColorFilter.colorMatrix(
                            ColorMatrix().apply {
                                setToSaturation(saturation)
                            }
                        )
                    },
                    modifier = Modifier
                        .padding(artInset)
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            } else {
                Box(
                    Modifier.padding(artInset).fillMaxSize()
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Tokens.MediaLayer2,
                                    Tokens.MediaLayer1
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    // Glyph counter-rotates: a spinning music
                    // note reads as a bug, a still one as art.
                    Box(Modifier.graphicsLayer {
                        rotationZ = -angle.floatValue
                    }) {
                        GlyphIcon(
                            fallbackGlyph, Color.White,
                            if (size >= 44.dp) 22.dp else 14.dp
                        )
                    }
                }
            }
        }
        // Centre hole + label dot (static, above the art).
        Box(
            Modifier.size(if (size >= 44.dp) 11.dp else 7.dp)
                .clip(CircleShape)
                .background(Color(0xFF050506))
                .border(1.dp, ringColour, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(if (size >= 44.dp) 4.dp else 3.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.9f))
            )
        }
    }
}

// ----------------------------------------------------------------
// Glassy surface
// ----------------------------------------------------------------

/**
 * Card surface: tint gradient (or the alert-colour bg when a
 * choice is set — chosen colour replaces art tint, exactly as
 * the current card), a soft accent glow top-left, a top
 * specular wash, and a 1dp edge. Pure black suppresses glow,
 * wash and edge entirely (shell stays true black). This is
 * layered translucency, not backdrop blur: the overlay window
 * has no backdrop to sample, and faking it with a blurred copy
 * of the art was the rejected "giant pixelated target".
 */
@Composable
fun MediaGlassBackground(
    tint: MediaTint,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val resolved = LocalAlertColours.current
    if (resolved?.pureBlack == true) return
    // Crossfade bands on track change (400ms, existing
    // AlbumTintCrossfadeMs); frames stay in this leaf.
    // Animations are hoisted above the branch so switching
    // alert-colour choice never changes the slot table.
    val b0 by animateColorAsState(
        tint.gradient.getOrElse(0) { Tokens.MediaLayer1 },
        tween(
            DesignTokens.AlbumTintCrossfadeMs,
            easing = FastOutSlowIn
        ), label = "mediaTint0"
    )
    val b1 by animateColorAsState(
        tint.gradient.getOrElse(1) { Tokens.MediaLayer2 },
        tween(
            DesignTokens.AlbumTintCrossfadeMs,
            easing = FastOutSlowIn
        ), label = "mediaTint1"
    )
    val b2 by animateColorAsState(
        tint.gradient.getOrElse(2) { Tokens.MediaLayer2 },
        tween(
            DesignTokens.AlbumTintCrossfadeMs,
            easing = FastOutSlowIn
        ), label = "mediaTint2"
    )
    val bands = if (resolved != null && !resolved.isDefault) {
        alertGradient(
            listOf(Tokens.MediaLayer1, Tokens.MediaLayer2)
        )
    } else {
        listOf(b0, b1, b2)
    }
    Box(
        modifier.fillMaxSize()
            .background(Brush.verticalGradient(bands))
    )
    // Accent glow, top-left, behind the artwork.
    Box(
        Modifier.fillMaxSize().background(
            Brush.radialGradient(
                listOf(accent.copy(alpha = 0.18f), Color.Transparent)
            )
        )
    )
    // Specular wash: light falls from the top edge only.
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.07f),
                0.18f to Color.Transparent,
                1f to Color.Transparent
            )
        )
    )
    Box(
        Modifier.fillMaxSize().border(
            1.dp, pureBlackInnerBorder(0.12f),
            RoundedCornerShape(DesignTokens.CardRadiusDp.dp)
        )
    )
}

// ----------------------------------------------------------------
// Custom action button (Save / Like)
// ----------------------------------------------------------------

/**
 * 44dp glass circle. SAVE = plus that becomes a filled check
 * when active; LIKE = heart outline that fills #FF375F.
 * Drawn, not glyph-font: Glyph has no heart/plus, and a
 * borrowed icon would clash with the island glyph set.
 * Press scale 0.92 / 90ms, release 160ms (existing family).
 */
@Composable
fun MediaCustomActionButton(
    action: MediaCustomAction,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = MediaRedesignTokens.CUSTOM_DP.dp,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && action.enabled) 0.92f else 1f,
        animationSpec = tween(
            if (pressed) 90 else 160, easing = FastOutSlowIn
        ),
        label = "customActionScale"
    )
    val resolved = LocalAlertColours.current
    val fillColour = when {
        !action.active -> Color.Transparent
        action.kind == MediaCustomActionKind.LIKE ->
            Color(0xFFFF375F)
        resolved != null && !resolved.isDefault &&
            !resolved.pureBlack -> resolved.accent ?: accent
        else -> accent
    }
    val glyphColour = when {
        action.active -> Color.White
        resolved?.pureBlack == true ->
            Color(AlertColours.DIM_GLYPH_ARGB)
        else -> Color.White.copy(alpha = 0.88f)
    }.copy(alpha = if (action.enabled) 1f else 0.4f)
    Box(
        modifier.size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(
                if (action.active) fillColour
                else alertFill(0.10f)
            )
            .border(1.dp, pureBlackInnerBorder(0.14f), CircleShape)
            .semantics {
                contentDescription = action.contentDescription
                role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = action.enabled
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(size * 0.46f)) {
            val w = this.size.width
            val h = this.size.height
            when (action.kind) {
                MediaCustomActionKind.SAVE -> {
                    if (action.active) {
                        val path = Path().apply {
                            moveTo(w * 0.18f, h * 0.54f)
                            lineTo(w * 0.42f, h * 0.76f)
                            lineTo(w * 0.84f, h * 0.26f)
                        }
                        drawPath(
                            path, glyphColour,
                            style = Stroke(
                                width = w * 0.13f,
                                cap = androidx.compose.ui.graphics
                                    .StrokeCap.Round,
                                join = androidx.compose.ui.graphics
                                    .StrokeJoin.Round
                            )
                        )
                    } else {
                        val sw = w * 0.12f
                        drawLine(
                            glyphColour,
                            Offset(w / 2, h * 0.20f),
                            Offset(w / 2, h * 0.80f),
                            strokeWidth = sw,
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round
                        )
                        drawLine(
                            glyphColour,
                            Offset(w * 0.20f, h / 2),
                            Offset(w * 0.80f, h / 2),
                            strokeWidth = sw,
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round
                        )
                    }
                }
                MediaCustomActionKind.LIKE -> {
                    val path = Path().apply {
                        moveTo(w * 0.50f, h * 0.86f)
                        cubicTo(
                            w * 0.08f, h * 0.58f,
                            w * 0.06f, h * 0.22f,
                            w * 0.28f, h * 0.14f
                        )
                        cubicTo(
                            w * 0.42f, h * 0.09f,
                            w * 0.50f, h * 0.18f,
                            w * 0.50f, h * 0.26f
                        )
                        cubicTo(
                            w * 0.50f, h * 0.18f,
                            w * 0.58f, h * 0.09f,
                            w * 0.72f, h * 0.14f
                        )
                        cubicTo(
                            w * 0.94f, h * 0.22f,
                            w * 0.92f, h * 0.58f,
                            w * 0.50f, h * 0.86f
                        )
                        close()
                    }
                    if (action.active) {
                        drawPath(path, glyphColour)
                    } else {
                        drawPath(
                            path, glyphColour,
                            style = Stroke(width = w * 0.10f)
                        )
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------
// Seek section (slot default; seek logic stays with caller)
// ----------------------------------------------------------------

/**
 * Default seek slot: the existing WavySlider with its measured
 * media parameters (amp 4.0, wavelength 38, touch 28dp, stroke
 * 1.8dp, thumb r4.75 gap 9, seek-on-release, absolute seek).
 * This composable owns NO seek state: [fractionState] is the
 * caller's display fraction (read here, in the leaf, so
 * playback frames recompose only this section), scrub/seek
 * leave through callbacks into the existing MediaSource path.
 * [onSeek] null = no duration / dead session: slider consumes
 * nothing and the tap opens the app, as today.
 */
@Composable
fun MediaRedesignSeekSection(
    card: CardData,
    condensed: Boolean,
    fractionState: State<Float>,
    accent: Color,
    onScrubChange: (Float?) -> Unit,
    onSeek: ((Float) -> Unit)?
) {
    val isYouTube = MediaCardLogic.isYouTube(card.packageName)
    val seekRed = Color(0xFFFF2B2B)
    WavySlider(
        fraction = fractionState.value,
        active = card.isPlaying &&
            card.extra["buffering"] != "true",
        color = if (isYouTube) seekRed else Color.White,
        trackColor = Color.White.copy(
            alpha = if (isYouTube) 0.28f else 0.22f
        ),
        amplitudeDp = 4.0f,
        wavelengthDp = 38f,
        touchHeightDp = MediaRedesignTokens.SEEK_SLIDER_DP.toFloat(),
        trackStrokeDp = 1.8f,
        thumbColor = if (isYouTube) seekRed else Color.White,
        thumbRadiusDp = 4.75f,
        thumbGapDp = 9f,
        insetThumb = true,
        seekOnRelease = true,
        absoluteSeek = true,
        sliderId = card.id,
        onScrubChange = onScrubChange,
        onSeek = onSeek
    )
    if (!condensed) {
        val shownMs = if (card.durationMs > 0) {
            (fractionState.value * card.durationMs).toLong()
                .coerceIn(0L, card.durationMs)
        } else card.positionMs
        Row(
            Modifier.fillMaxWidth()
                .height(MediaRedesignTokens.SEEK_LABELS_DP.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                formatMs(shownMs),
                style = cardText(
                    MediaRedesignTokens.TIME_SP, FontWeight.Medium,
                    Color.White.copy(alpha = 0.55f), tabular = true
                ).copy(lineHeight = 12.sp)
            )
            Text(
                if (card.durationMs > 0) {
                    "-" + formatMs(
                        (card.durationMs - shownMs).coerceAtLeast(0)
                    )
                } else "--:--",
                style = cardText(
                    MediaRedesignTokens.TIME_SP, FontWeight.Medium,
                    Color.White.copy(alpha = 0.55f), tabular = true
                ).copy(lineHeight = 12.sp)
            )
        }
    }
}

// ----------------------------------------------------------------
// History strip (last 8, progressive disclosure)
// ----------------------------------------------------------------

/**
 * Horizontal last-tracks strip: 48dp cells (36dp disc + 10sp
 * title), current track ringed in accent. 6 cells visible at
 * 320dp content width, the rest scroll — disclosure surface,
 * not a primary control, so scroll cost is acceptable here
 * and nowhere else on the card. Tap leaves via [onTrack];
 * with no queue API in MediaSource the honest default action
 * is opening the app (coordinator decides).
 */
@Composable
fun MediaHistoryStrip(
    tracks: List<MediaTrackRef>,
    currentKey: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onTrack: (MediaTrackRef) -> Unit
) {
    Row(
        modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tracks.take(MediaHistoryLogic.MAX_TRACKS).forEach { track ->
            val isCurrent = track.key == currentKey
            key(track.key) {
            Column(
                Modifier.width(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { onTrack(track) }
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(Tokens.MediaLayer2)
                        .border(
                            if (isCurrent) 2.dp else 1.dp,
                            if (isCurrent) accent
                            else pureBlackInnerBorder(0.14f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (track.artBitmap != null) {
                        Image(
                            bitmap = track.artBitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                                .clip(CircleShape)
                        )
                    } else {
                        GlyphIcon(Glyph.MUSIC, Color.White, 16.dp)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    track.title,
                    style = cardText(
                        10f,
                        if (isCurrent) FontWeight.SemiBold
                        else FontWeight.Medium,
                        Color.White.copy(
                            alpha = if (isCurrent) 1f else 0.65f
                        )
                    ).copy(lineHeight = 12.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            }
        }
    }
}

// ----------------------------------------------------------------
// Collapsed pill content (136x41 shell owned by caller)
// ----------------------------------------------------------------

/**
 * Pill content only — shell geometry, entrance, pet flourish
 * and tap handling stay with PillContent/OverlayController.
 * Grammar: 28dp spinning vinyl left (18dp padding, same
 * optical centre as every pill type), EQ right in the art
 * accent (YouTube red), centre untouched for the camera.
 * Paused: vinyl spins down, EQ bars flatten (EqBars 30%).
 * [iconModifier]/[textModifier] take the caller's entrance
 * modifiers (pillIconEntrance / pillTextEntrance).
 */
@Composable
fun MediaRedesignPillContent(
    card: CardData,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    textModifier: Modifier = Modifier
) {
    val isYouTube = MediaCardLogic.isYouTube(card.packageName)
    val tint = remember(card.artBitmap, card.isPlaying) {
        mediaTintForBitmap(card.artBitmap, card.isPlaying)
    }
    val resolved = LocalAlertColours.current
    val accent = when {
        isYouTube -> Color(0xFFFF2B2B)
        resolved != null && !resolved.isDefault &&
            !resolved.pureBlack -> resolved.accent ?: tint.accent
        resolved?.pureBlack == true ->
            Color(AlertColours.DIM_GLYPH_ARGB)
        else -> tint.accent
    }
    val vinyl = MediaRedesignLogic.vinylFor(
        card.packageName,
        spoken = card.extra["spoken"] == "true",
        artWidth = card.artBitmap?.width ?: 0,
        artHeight = card.artBitmap?.height ?: 0
    )
    // Battery Saver gate (v4.2.78): pill vinyl spin, EQ
    // motion and accent glow freeze; shape/artwork stay.
    val saverPolicy by BatterySaverSource.policyFlow
        .collectAsState()
    val saverActive = saverPolicy?.active == true
    val pillAccent = if (saverActive)
        accent.copy(alpha = 0.55f) else accent
    Row(
        modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            Modifier.size(28.dp).then(iconModifier),
            contentAlignment = Alignment.Center
        ) {
            if (vinyl) {
                SpinningVinyl(
                    artBitmap = card.artBitmap,
                    playing = card.isPlaying,
                    size = MediaRedesignTokens.VINYL_PILL_DP.dp,
                    buffering = card.extra["buffering"] == "true",
                    spinEnabled = !saverActive,
                    accent = pillAccent
                )
            } else if (card.artBitmap != null) {
                // Video/spoken: honest thumb, red play badge.
                Box(contentAlignment = Alignment.BottomEnd) {
                    Image(
                        card.artBitmap.asImageBitmap(), null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(28.dp)
                            .clip(CircleShape)
                    )
                    if (isYouTube) {
                        Box(
                            Modifier.size(13.dp).clip(CircleShape)
                                .background(Color(0xFFFF2B2B)),
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(Glyph.PLAY, Color.White, 8.dp)
                        }
                    }
                }
            } else {
                Box(
                    Modifier.size(28.dp).clip(CircleShape)
                        .background(
                            if (isYouTube) Color(0xFFFF2B2B)
                            else Tokens.MediaLayer2
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        if (isYouTube) Glyph.PLAY else Glyph.WAVE,
                        Color.White, 15.dp
                    )
                }
            }
        }
        Box(
            Modifier.width(56.dp).then(textModifier),
            contentAlignment = Alignment.Center
        ) {
            ValuePop(card.isPlaying.toString()) {
                EqBars(
                    playing = card.isPlaying && !saverActive,
                    color = pillAccent)
            }
        }
    }
}

// ----------------------------------------------------------------
// Expanded / condensed card
// ----------------------------------------------------------------

/**
 * Redesigned media card. Fits the existing 196dp expanded /
 * 140dp condensed shell (see [MediaRedesignTokens]); renders
 * inside [CardShell] so alert colours, radius and height stay
 * the coordinator's. Whole-card tap opens the app; transport,
 * custom action, history cells and the seekbar consume their
 * own touches.
 *
 * Seek contract: pass the existing display-fraction state as
 * [fractionState] plus the existing [onScrubChange]/[onSeek]
 * lambdas, OR pass a whole [seekBar] slot (then the three
 * seek params are ignored). No seek state lives here.
 *
 * [customAction] null = slot absent, title takes the space.
 * [history] empty = no history toggle. Both default off, so
 * the card is complete with zero new coordinator state.
 */
@Composable
fun MediaRedesignCard(
    card: CardData,
    condensed: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    history: List<MediaTrackRef> = emptyList(),
    customAction: MediaCustomAction? = null,
    onCustomAction: (() -> Unit)? = null,
    onHistoryTrack: ((MediaTrackRef) -> Unit)? = null,
    fractionState: State<Float>? = null,
    onScrubChange: (Float?) -> Unit = {},
    onSeek: ((Float) -> Unit)? = null,
    seekBar: (@Composable () -> Unit)? = null,
    vinylEnabled: Boolean? = null
) {
    val isYouTube = MediaCardLogic.isYouTube(card.packageName)
    val buffering = card.extra["buffering"] == "true"
    val tint = remember(card.artBitmap, card.isPlaying) {
        mediaTintForBitmap(card.artBitmap, card.isPlaying)
    }
    val resolved = LocalAlertColours.current
    val accent = when {
        isYouTube -> Color(0xFFFF2B2B)
        resolved != null && !resolved.isDefault &&
            !resolved.pureBlack -> resolved.accent ?: tint.accent
        resolved?.pureBlack == true ->
            Color(AlertColours.DIM_GLYPH_ARGB)
        else -> tint.accent
    }
    val vinyl = vinylEnabled ?: MediaRedesignLogic.vinylFor(
        card.packageName,
        spoken = card.extra["spoken"] == "true",
        artWidth = card.artBitmap?.width ?: 0,
        artHeight = card.artBitmap?.height ?: 0
    )
    // Fallback fraction for previews / slot-less callers; the
    // coordinator's Animatable is the real display truth.
    val fallbackFraction = remember(card.id) {
        mutableFloatStateOf(
            if (card.progress >= 0f) card.progress else 0f
        )
    }
    LaunchedEffect(card.progress) {
        if (fractionState == null && card.progress >= 0f) {
            fallbackFraction.floatValue = card.progress
        }
    }
    val shownFraction: State<Float> = fractionState ?: fallbackFraction

    var showHistory by remember(card.id, condensed) {
        mutableStateOf(false)
    }
    val currentKey = MediaHistoryLogic.keyOf(
        card.title, card.subtitle, card.packageName
    )
    val historyTracks = remember(history, currentKey) {
        // Current track stays in the strip, ringed: removing
        // it would make the strip jump on every track change.
        history.take(MediaHistoryLogic.MAX_TRACKS)
    }
    val canShowHistory = !condensed && historyTracks.isNotEmpty()

    CardShell(
        card, condensed,
        modifier = modifier.noRippleClick("music_card_open") {
            onOpen()
        }
    ) {
        MediaGlassBackground(tint, accent)
        Column(
            Modifier.fillMaxSize().padding(
                start = if (condensed) {
                    MediaRedesignTokens.C_PAD_H_DP.dp
                } else MediaRedesignTokens.PAD_H_DP.dp,
                end = if (condensed) {
                    MediaRedesignTokens.C_PAD_H_DP.dp
                } else MediaRedesignTokens.PAD_H_DP.dp,
                top = if (condensed) {
                    MediaRedesignTokens.C_PAD_TOP_DP.dp
                } else MediaRedesignTokens.PAD_TOP_DP.dp,
                bottom = if (condensed) {
                    MediaRedesignTokens.C_PAD_BOTTOM_DP.dp
                } else MediaRedesignTokens.PAD_BOTTOM_DP.dp
            )
        ) {
            // ---- Header: art/vinyl + title/artist + custom ----
            Row(
                Modifier.fillMaxWidth().height(
                    if (condensed) {
                        MediaRedesignTokens.C_HEADER_DP.dp
                    } else MediaRedesignTokens.HEADER_DP.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (vinyl) {
                    SpinningVinyl(
                        artBitmap = card.artBitmap,
                        playing = card.isPlaying,
                        size = if (condensed) {
                            MediaRedesignTokens.VINYL_CONDENSED_DP.dp
                        } else MediaRedesignTokens.VINYL_DP.dp,
                        buffering = buffering,
                        accent = accent
                    )
                } else {
                    MediaRectArt(card, condensed, isYouTube)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title,
                        style = cardText(
                            if (condensed) {
                                MediaRedesignTokens.TITLE_CONDENSED_SP
                            } else MediaRedesignTokens.TITLE_SP,
                            FontWeight.SemiBold
                        ).copy(
                            letterSpacing = (-0.1).sp,
                            lineHeight = if (isYouTube) 20.sp
                            else if (condensed) 19.sp else 21.sp
                        ),
                        maxLines = MediaCardLogic.titleMaxLines(
                            card.packageName
                        ),
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    val source = if (customAction != null) {
                        MediaRedesignLogic.sourceLabel(
                            card.packageName
                        )
                    } else null
                    Text(
                        if (source != null &&
                            card.subtitle.isNotBlank()
                        ) {
                            "${card.subtitle} · $source"
                        } else card.subtitle,
                        style = cardText(
                            if (condensed) {
                                MediaRedesignTokens.ARTIST_CONDENSED_SP
                            } else MediaRedesignTokens.ARTIST_SP,
                            FontWeight.Medium,
                            Color.White.copy(alpha = 0.60f)
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (customAction != null) {
                    Spacer(Modifier.width(12.dp))
                    MediaCustomActionButton(
                        action = if (onCustomAction == null) {
                            customAction.copy(enabled = false)
                        } else customAction,
                        accent = accent,
                        size = if (condensed) {
                            MediaRedesignTokens.CUSTOM_CONDENSED_DP.dp
                        } else MediaRedesignTokens.CUSTOM_DP.dp,
                        onClick = { onCustomAction?.invoke() }
                    )
                }
            }
            Spacer(
                Modifier.height(
                    if (condensed) {
                        MediaRedesignTokens.C_HEADER_GAP_DP.dp
                    } else MediaRedesignTokens.HEADER_GAP_DP.dp
                )
            )
            // ---- Seek + transport, or history disclosure ----
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = showHistory && canShowHistory,
                    transitionSpec = {
                        (fadeIn(tween(200, easing = FastOutSlowIn)) +
                            slideInVertically(
                                tween(220, easing = FastOutSlowIn)
                            ) { it / 8 }) togetherWith
                            (fadeOut(tween(140)) +
                                slideOutVertically(
                                    tween(180, easing = FastOutSlowIn)
                                ) { -it / 8 })
                    },
                    label = "mediaHistoryDisclosure"
                ) { historyOpen ->
                    if (historyOpen) {
                        Column(Modifier.fillMaxSize()) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                Text(
                                    "Recent",
                                    style = cardText(
                                        11f, FontWeight.SemiBold,
                                        Color.White.copy(alpha = 0.55f)
                                    )
                                )
                                Spacer(Modifier.weight(1f))
                                Box(
                                    Modifier.height(28.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(alertFill(0.10f))
                                        .border(
                                            1.dp,
                                            pureBlackInnerBorder(0.14f),
                                            RoundedCornerShape(50)
                                        )
                                        .noRippleClick(
                                            "music_history_close"
                                        ) { showHistory = false }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Controls",
                                        style = cardText(
                                            12f, FontWeight.SemiBold
                                        )
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            MediaHistoryStrip(
                                tracks = historyTracks,
                                currentKey = currentKey,
                                accent = accent,
                                onTrack = { track ->
                                    if (onHistoryTrack != null) {
                                        onHistoryTrack(track)
                                    } else onOpen()
                                }
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            if (seekBar != null) {
                                seekBar()
                            } else {
                                MediaRedesignSeekSection(
                                    card = card,
                                    condensed = condensed,
                                    fractionState = shownFraction,
                                    accent = accent,
                                    onScrubChange = onScrubChange,
                                    onSeek = if (
                                        MediaRedesignLogic
                                            .seekEnabled(card)
                                    ) onSeek else null
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            // ---- Transport ----
                            Box(
                                Modifier.fillMaxWidth().height(
                                    if (condensed) {
                                        MediaRedesignTokens
                                            .C_TRANSPORT_DP.dp
                                    } else {
                                        MediaRedesignTokens
                                            .TRANSPORT_DP.dp
                                    }
                                )
                            ) {
                                if (canShowHistory) {
                                    Box(
                                        Modifier.align(
                                            Alignment.CenterStart
                                        ).size(
                                            MediaRedesignTokens
                                                .SIDE_SLOT_DP.dp
                                        ).clip(CircleShape)
                                            .background(alertFill(0.08f))
                                            .semantics {
                                                contentDescription =
                                                    "Recent tracks"
                                                role = Role.Button
                                            }
                                            .noRippleClick(
                                                "music_history_open"
                                            ) { showHistory = true },
                                        contentAlignment =
                                            Alignment.Center
                                    ) {
                                        GlyphIcon(
                                            Glyph.QUEUE,
                                            Color.White.copy(
                                                alpha = 0.85f
                                            ),
                                            20.dp
                                        )
                                    }
                                }
                                Row(
                                    Modifier.align(Alignment.Center),
                                    horizontalArrangement =
                                        Arrangement.spacedBy(
                                            MediaRedesignTokens
                                                .SKIP_GAP_DP.dp
                                        ),
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {
                                    CircleButton(
                                        Glyph.PREV,
                                        size = if (condensed) {
                                            MediaRedesignTokens
                                                .SKIP_CONDENSED_DP.dp
                                        } else {
                                            MediaRedesignTokens
                                                .SKIP_DP.dp
                                        },
                                        glyphSize = 24.dp,
                                        bg = Color.Transparent,
                                        id = "music_prev"
                                    ) { onPrevious() }
                                    CircleButton(
                                        if (card.isPlaying) {
                                            Glyph.PAUSE
                                        } else Glyph.PLAY,
                                        size = if (condensed) {
                                            MediaRedesignTokens
                                                .PLAY_CONDENSED_DP.dp
                                        } else {
                                            MediaRedesignTokens
                                                .PLAY_DP.dp
                                        },
                                        bg = Color.White,
                                        tint = Color.Black,
                                        glyphSize = 24.dp,
                                        id = "music_play_pause"
                                    ) { onPlayPause() }
                                    CircleButton(
                                        Glyph.NEXT,
                                        size = if (condensed) {
                                            MediaRedesignTokens
                                                .SKIP_CONDENSED_DP.dp
                                        } else {
                                            MediaRedesignTokens
                                                .SKIP_DP.dp
                                        },
                                        glyphSize = 24.dp,
                                        bg = Color.Transparent,
                                        id = "music_next"
                                    ) { onNext() }
                                }
                                if (!condensed && !isYouTube) {
                                    Box(
                                        Modifier.align(
                                            Alignment.CenterEnd
                                        ).size(
                                            MediaRedesignTokens
                                                .SIDE_SLOT_DP.dp
                                        ).noRippleClick(
                                            "music_eq_open"
                                        ) { onOpen() },
                                        contentAlignment =
                                            Alignment.Center
                                    ) {
                                        EqBars(
                                            playing = card.isPlaying &&
                                                !buffering &&
                                                vinylEnabled != false,
                                            color = accent.copy(
                                                alpha = 0.9f
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Rectangular art for video / spoken audio: existing
 *  ArtworkBoxLogic sizes (YT 96x54 / 76x43, square 60/48
 *  capped to the header), paused desaturation, no spin. */
@Composable
private fun MediaRectArt(
    card: CardData,
    condensed: Boolean,
    isYouTube: Boolean
) {
    val saturation by animateFloatAsState(
        targetValue = if (card.isPlaying) 1f else 0.38f,
        animationSpec = tween(300, easing = FastOutSlowIn),
        label = "rectArtSaturation"
    )
    val artW = ArtworkBoxLogic.widthDp(
        card.packageName, condensed,
        card.artBitmap?.width ?: 0, card.artBitmap?.height ?: 0
    ).dp
    val headerDp = if (condensed) {
        MediaRedesignTokens.C_HEADER_DP
    } else MediaRedesignTokens.HEADER_DP
    val artH = minOf(
        ArtworkBoxLogic.heightDp(
            card.packageName, condensed,
            card.artBitmap?.width ?: 0, card.artBitmap?.height ?: 0
        ),
        headerDp
    ).dp
    val radius = if (isYouTube) 12.dp
    else if (condensed) 13.dp else 16.dp
    if (card.artBitmap != null) {
        Image(
            bitmap = card.artBitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = remember(saturation) {
                ColorFilter.colorMatrix(
                    ColorMatrix().apply { setToSaturation(saturation) }
                )
            },
            modifier = Modifier.width(artW).height(artH)
                .clip(RoundedCornerShape(radius))
                .border(
                    1.dp, pureBlackInnerBorder(0.14f),
                    RoundedCornerShape(radius)
                )
        )
    } else {
        Box(
            Modifier.width(artW).height(artH)
                .clip(RoundedCornerShape(radius))
                .background(
                    if (isYouTube) {
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF3A0D0D), Color(0xFF180505)
                            )
                        )
                    } else {
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.14f),
                                Color.White.copy(alpha = 0.14f)
                            )
                        )
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isYouTube) {
                Box(
                    Modifier.size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFFFF2B2B)),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.PLAY, Color.White, 18.dp)
                }
            } else {
                GlyphIcon(Glyph.MUSIC, Color.White, 28.dp)
            }
        }
    }
}
