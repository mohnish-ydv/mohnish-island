package com.mohnish.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * PIKU — Living Island Pet (feature/piku-pet-system).
 *
 * Owner flow (2026-12-26, vc482 placement rejected):
 *  1. Alert arrives (plug in) -> Piku story strip plays
 *     for the animation's own duration. Balanced full
 *     strip, Piku large, no empty stage, no info card
 *     stacked over/under it.
 *  2. Story ends -> island shrinks to the uniform
 *     collapsed 136x41 pill, which shows a DIFFERENT
 *     Piku face/action (happy celebration face + bolt
 *     badge; percent + perimeter arc unchanged).
 *  3. Tap the pill -> the ORIGINAL expanded card,
 *     byte-identical: no pet inside expanded, battery
 *     wave / info / watt zero change (IslandCards.kt and
 *     the LiquidBackground wave file are baseline-exact).
 *  Quick alerts: story strip, then gone (no pill left).
 *
 * Generalisation is structural: [PikuPetLogic] is the
 * registry (live type / quick event -> story asset).
 * Only alerts with a real, relevant Piku action asset
 * play a story — charging (live) and USB-connected
 * (quick) share the plug-in choreography today. Every
 * other alert keeps its exact current behaviour until
 * its own action asset lands; adding one is a registry
 * entry + frames, the flow/state machine is unchanged.
 * OTP, payment and calls NEVER get a pet and preempt a
 * playing story instantly.
 *
 * Pet OFF ([Prefs.pikuPetEnabled], default OFF): every
 * path here is gated off and behaviour is identical to
 * production. The old rejected pet stays hard-off
 * ([Prefs.petEnabled]).
 *
 * Hang lessons baked in: decode + prefetch always
 * off-main, 4-frame pinned LRU, interrupt/dispose clears
 * the cache in the same pass, epoch guard stops an
 * in-flight decode resurrecting it. Bitmaps are NEVER
 * recycled: a preempt/clear racing the focal scan or a
 * draw recycled a bitmap mid-getPixel (crashGuard
 * 2026-12-26). Dropping references lets GC reclaim the
 * bounded 4-frame cache safely.
 */
object PikuPetLogic {
    const val ASSET_DIR = "piku_charging"
    const val FRAME_COUNT = 96
    const val FPS = 24
    const val SPEED = 1.25f
    const val SETTLE_FRAME = 95
    const val CACHE_CAPACITY = 4

    /** Benchmark spring C (ChatGPT 82/100). */
    const val SPRING_DAMPING = 0.86f
    const val SPRING_STIFFNESS = 300f

    /** Shell morph-in before frame 0 starts moving, so
     *  the opening beat is seen at full strip geometry,
     *  never spent inside the growing pill. */
    const val STORY_MORPH_IN_MS = 280L

    /** Frame panorama 680x168. Strip height follows the
     *  panorama ratio at expanded width, so the scene
     *  fills the strip edge-to-edge (cable left, Piku
     *  travelling centre, phone right) with no empty
     *  band above/below and no crop. At 344dp wide the
     *  strip is 85dp and Piku stands ~75dp tall. */
    const val FRAME_W_PX = 680
    const val FRAME_H_PX = 168
    const val STORY_RADIUS_DP = 34f

    fun storyHeightDp(stripWidthDp: Float): Float =
        (stripWidthDp * FRAME_H_PX / FRAME_W_PX)
            .coerceIn(76f, 96f)

    /** Piku's rendered height inside the strip: he spans
     *  ~148 of the 168 frame rows. */
    fun storyPikuHeightDp(stripWidthDp: Float): Float =
        storyHeightDp(stripWidthDp) * 148f / FRAME_H_PX

    // Collapsed pill face: celebration frame (eyes shut,
    // arms up — a different face/action from the story's
    // settle frame), head crop, 30dp inside 136x41.
    const val COLLAPSED_FACE_FRAME = 80
    const val COLLAPSED_FACE_DP = 30
    // Measured head centre frame 80: crop 310..454
    // centres both eyes (352 cut the left eye).
    const val FACE_CROP_X_PX = 310
    const val FACE_CROP_Y_PX = 0
    const val FACE_CROP_SIZE_PX = 144

    /** 96 frames kept; interval shortened, no beats dropped. */
    val frameMs: Long get() = (1000.0 / FPS / SPEED).toLong()
    val durationMs: Long get() = frameMs * FRAME_COUNT

    /** Arrival -> collapsed pill (live) / gone (quick). */
    val storyTotalMs: Long get() = STORY_MORPH_IN_MS + durationMs

    // ---- Registry: which alerts own a Piku story ----
    // OTP / payment / call are permanently excluded,
    // checked first so a future registry entry can never
    // accidentally pet-ify them.

    // Eligibility is registry-driven (PetStoryRegistry):
    // only READY specs play, NEVER_PREEMPT (OTP/payment/
    // call) is checked by construction — a future entry
    // cannot accidentally pet-ify them.
    fun isPreemptType(type: CardType, isCall: Boolean): Boolean =
        PetStoryRegistry.isPreempt(type, isCall)

    /** Live card whose exact state has a truthful
     *  story (variant + gate in the registry). */
    fun liveStoryEligible(card: CardData): Boolean =
        PetStoryRegistry.readyLive(card) != null

    fun quickStoryEligible(event: CapsuleEvent): Boolean =
        PetStoryRegistry.readyQuick(event) != null

    /** Collapsed pill face badge only where a story
     *  exists for this exact card state; identity glyphs
     *  (app logo, artwork, ring, arrow) are kept and the
     *  face rides as a small badge over the slot edge. */
    fun collapsedFaceEligible(card: CardData): Boolean =
        liveStoryEligible(card)

    /**
     * Story-start decision for a live arrival. Pure, so
     * the whole flow contract is unit-tested: pet on,
     * eligible state, genuinely new (updates never
     * replay), host is the current pill, island collapsed
     * with no sheet/reply/capsule owning the surface.
     */
    fun shouldStartLiveStory(
        petOn: Boolean,
        card: CardData,
        isNewCard: Boolean,
        isCurrent: Boolean,
        expanded: Boolean,
        sheetOpen: Boolean,
        replyOpen: Boolean,
        capsuleShowing: Boolean
    ): Boolean = petOn && isNewCard && isCurrent &&
        !expanded && !sheetOpen && !replyOpen &&
        !capsuleShowing && liveStoryEligible(card)

    fun shouldStartQuickStory(
        petOn: Boolean, event: CapsuleEvent, expanded: Boolean
    ): Boolean = petOn && !expanded && quickStoryEligible(event)

    /** Playback sequence at ANY placement: the full
     *  truthful segment, first frame to settle, in
     *  both Max (312x55) and Mini (136x41). Mini must
     *  never tail-truncate — charging frames 71..95
     *  alone are just the plug already inserted; the
     *  run-in (0..70) is the animation (2026-12-27). */
    fun playbackSequence(
        source: PetStorySource.Frames
    ): List<Int> = source.frameSequence()

    fun frameAsset(index: Int): String =
        "$ASSET_DIR/frame_%03d.webp".format(
            Locale.US, index.coerceIn(0, FRAME_COUNT - 1))
}

/**
 * Bounded LRU with a pinned (currently displayed) entry.
 * Eviction and [clear] recycle everything EXCEPT the pinned
 * entry, so a bitmap is never recycled while it is drawn.
 * Pure logic, unit-tested with a fake value type.
 */
class PikuLruCache<T>(
    private val capacity: Int,
    private val recycle: (T) -> Unit
) {
    private val map = LinkedHashMap<Int, T>(capacity, 0.75f, true)
    private var pinnedKey: Int? = null
    var evictions = 0; private set
    val size: Int get() = synchronized(map) { map.size }
    val pinned: Int? get() = synchronized(map) { pinnedKey }

    fun get(key: Int): T? = synchronized(map) { map[key] }
    fun contains(key: Int): Boolean =
        synchronized(map) { map.containsKey(key) }

    fun pin(key: Int?) {
        synchronized(map) { pinnedKey = key }
    }

    fun put(key: Int, value: T) {
        synchronized(map) {
            map[key] = value
            while (map.size > capacity) {
                val victim = map.entries.firstOrNull {
                    it.key != pinnedKey
                } ?: break
                map.remove(victim.key)
                evictions++
                recycle(victim.value)
            }
        }
    }

    /** Interrupt/dispose: drop everything, recycle all but
     *  the pinned entry. Returns the pinned value (if any)
     *  so the caller can recycle it after undrawing it. */
    fun clear(): T? = synchronized(map) {
        var pinnedValue: T? = null
        map.entries.forEach { (k, v) ->
            if (k == pinnedKey) pinnedValue = v else recycle(v)
        }
        map.clear()
        pinnedKey = null
        pinnedValue
    }
}

/** Single asset decode (poster / face). IO thread only. */
fun decodePikuAsset(context: Context, path: String): Bitmap? =
    runCatching {
        val src = ImageDecoder.createSource(context.assets, path)
        ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    }.getOrNull()

/** WebP frame decoder + cache. All decode work is IO-bound
 *  and must be called off the main thread. */
class PikuFrameCache(
    private val context: Context,
    private val source: PetStorySource.Frames =
        PetStoryRegistry.chargingSource,
    private val computeFocal: Boolean = true,
    private val computeRightmost: Boolean = false
) {
    // No recycle callback: eviction/clear only drops the
    // reference. Recycling raced focal scans and draws
    // on preempt (see header) — GC owns reclamation.
    private val cache = PikuLruCache<Bitmap>(
        PikuPetLogic.CACHE_CAPACITY
    ) { }
    // Focal fraction per frame, computed at decode time
    // while the bitmap is exclusively owned, before it
    // enters the cache — never scanned after sharing.
    private val focal = mutableMapOf<Int, Float?>()
    private val rightmost = mutableMapOf<Int, Int?>()
    @Volatile private var epoch = 0
    private val inFlight = mutableSetOf<Int>()
    val size: Int get() = cache.size

    fun pin(index: Int?) = cache.pin(index)

    fun get(index: Int): Bitmap? = getWithFocal(index).first

    /** Rightmost content column measured at decode
     *  (delivery/ride pin); null until decoded. */
    fun rightmostPx(index: Int): Int? =
        synchronized(rightmost) { rightmost[index] }

    fun getWithFocal(index: Int): Pair<Bitmap?, Float?> {
        val myEpoch = epoch
        cache.get(index)?.let {
            return it to synchronized(focal) { focal[index] }
        }
        synchronized(inFlight) {
            // Wait/notify, never busy-wait: the feasibility
            // player's sleep-poll held overlaps for up to
            // 200ms against a 33ms frame budget (the 8/10
            // hang). Wake as soon as the owner decode lands.
            while (index in inFlight) {
                @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
                (inFlight as java.lang.Object).wait(50)
                cache.get(index)?.let {
                    return it to synchronized(focal) {
                        focal[index]
                    }
                }
                if (myEpoch != epoch) return null to null
            }
            inFlight.add(index)
        }
        val bmp = runCatching {
            val src = ImageDecoder.createSource(
                context.assets, source.frameAsset(index))
            ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                decoder.allocator =
                    ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        }.getOrNull()
        synchronized(inFlight) {
            inFlight.remove(index)
            @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
            (inFlight as java.lang.Object).notifyAll()
        }
        if (bmp == null) return null to null
        // Focal scan now, exclusively owned, pre-cache.
        val f = if (computeFocal)
            pikuFocalCentreFraction(bmp) else null
        val r = if (computeRightmost)
            pikuRightmostPx(bmp) else null
        // Interrupted while decoding: discard, never
        // resurrect. No recycle — just drop the reference.
        if (myEpoch != epoch) return null to null
        synchronized(focal) { focal[index] = f }
        synchronized(rightmost) { rightmost[index] = r }
        cache.put(index, bmp)
        return bmp to f
    }

    /** Decode ahead into the LRU (call from IO). */
    fun prefetch(indices: IntRange) {
        for (i in indices) {
            if (i < 0 || i >= source.frameCount) continue
            if (cache.contains(i)) continue
            get(i)
        }
    }

    /** Immediate stop: epoch++ kills in-flight decodes, cache
     *  drops + recycles everything except the pinned frame,
     *  which the caller recycles after undrawing it. */
    fun clear(): Bitmap? {
        epoch++
        synchronized(focal) { focal.clear() }
        synchronized(rightmost) { rightmost.clear() }
        synchronized(inFlight) {
            @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
            (inFlight as java.lang.Object).notifyAll()
        }
        return cache.clear()
    }
}

private fun pikuReducedMotion(context: Context): Boolean =
    IslandMotion.isReducedMotion(
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f))

/**
 * Story strip player: plays the spec's truthful segment
 * once at 1.25x after the shell morph-in (reverse /
 * mirrored / percent-scrubbed where the registry says),
 * or the procedural poster micro-motion, then holds the
 * settle pose until the shell shrink lands. Leaving
 * composition (preempt, dismiss, expand) stops the clock
 * and clears the cache in the same pass. Reduced motion
 * shows the settle pose statically with no clock.
 */
@Composable
fun PikuChargingStrip(
    modifier: Modifier = Modifier,
    replayKey: Int = 0,
    startDelayMs: Long = 0L,
    spec: PetStorySpec =
        PetStoryRegistry.spec("charging")!!,
    scrubFraction: Float? = null,
    placement: PetPlacement = PetPlacement.STORY_A,
    stageAspectOverride: Float? = null,
    // Camera dead span inside the stage (lens
    // clearance included); null = no cutout inside.
    deadLeftDp: Float? = null,
    deadRightDp: Float? = null
) {
    when (val source = spec.source) {
        is PetStorySource.Procedural ->
            PikuProceduralStrip(modifier, replayKey,
                startDelayMs, spec, source, placement,
                stageAspectOverride,
                deadLeftDp, deadRightDp)
        else -> PikuFramesStrip(modifier, replayKey,
            startDelayMs, spec,
            source as? PetStorySource.Frames
                ?: PetStoryRegistry.chargingSource,
            scrubFraction, placement, stageAspectOverride,
            deadLeftDp, deadRightDp)
    }
}

/**
 * Focal centre for the pocket/notch crop: Piku's body is
 * the leftmost strong-green mass in every clip (props sit
 * to his right), so the crop window tracks
 * leftmost-green + body half-width. This is what makes
 * travelling clips (charging run-in, message) readable
 * in a 36/56dp stage: a static crop leaves the pocket
 * empty for the first half. Stride-6 scan on the IO
 * thread (~3k samples of a 680x168 frame); returns null
 * when no green is found (caller keeps the last bias).
 */
private fun pikuFocalCentreFraction(bmp: Bitmap): Float? {
    if (bmp.isRecycled || bmp.width <= 0) return null
    return try {
        pikuFocalScan(bmp)
    } catch (e: IllegalStateException) {
        null // recycled under us: keep last bias, no crash
    }
}

private fun pikuFocalScan(bmp: Bitmap): Float? {
    var minX = Int.MAX_VALUE
    var y = 0
    while (y < bmp.height) {
        var x = 0
        while (x < bmp.width) {
            val c = bmp.getPixel(x, y)
            val a = (c ushr 24) and 0xFF
            if (a > 80) {
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (g > 120 && g > r + 30 && g > b + 10 &&
                    x < minX) minX = x
            }
            x += 6
        }
        y += 6
    }
    if (minX == Int.MAX_VALUE) return null
    return ((minX + bmp.width * 0.085f) / bmp.width)
        .coerceIn(0.05f, 0.95f)
}

/** Static focal for poster/settle: registry face centre
 *  (live) or frame centre (quick, no face crop). */
/** Rightmost alpha column (stride 2): the cart/wheel
 *  edge delivery/ride pin to the pill's right pad so
 *  the vehicle never runs with Piku. IO thread only,
 *  exclusively-owned bitmap, pre-cache like focal. */
private fun pikuRightmostPx(bmp: Bitmap): Int? {
    if (bmp.isRecycled || bmp.width <= 0) return null
    return try {
        var x = bmp.width - 1
        while (x >= 0) {
            var y = 0
            var hit = false
            while (y < bmp.height) {
                val a = (bmp.getPixel(x, y) ushr 24) and
                    0xFF
                if (a > 40) { hit = true; break }
                y += 2
            }
            if (hit) return x
            x -= 2
        }
        null
    } catch (e: IllegalStateException) {
        null
    }
}

private fun pikuStaticFocalFraction(spec: PetStorySpec): Float =
    (spec.collapsedFace as? PetCollapsedFace.FrameCrop)
        ?.let { (it.cropXPx + it.cropSizePx / 2f) / 680f }
        ?: 0.5f

/** Placements rendered as static-object composition
 *  (big pill + collapsed pill). Story A panorama and
 *  the notch pocket keep their exact prior render. */
private fun petComposed(placement: PetPlacement): Boolean =
    placement == PetPlacement.PURE_BLACK ||
        placement == PetPlacement.COLLAPSED

/**
 * Draw one frame as static-object composition: object
 * crop pinned right at [PetComposition.Layout] edges
 * (constant every frame), pet crop left/travelling.
 * Anchored scenes draw intact at a fixed offset.
 * [petTxDp]/[petTyDp]/[petScale]/[petRotDeg] transform
 * ONLY the pet layer (poster micro-motion).
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope
    .drawPikuComposed(
        bmp: Bitmap,
        anchor: PetComposeAnchor,
        layout: PetComposition.Layout,
        stageWidthDp: Float,
        alpha: Float,
        colorFilter: ColorFilter? = null,
        petTxDp: Float = 0f,
        petTyDp: Float = 0f,
        petScale: Float = 1f,
        petRotDeg: Float = 0f
    ) {
    val k = if (stageWidthDp > 0f)
        size.width / stageWidthDp else 1f
    val img = bmp.asImageBitmap()
    val dstH = (bmp.height * layout.scale * k).toInt()
        .coerceAtLeast(1)
    val top = (layout.topDp * k).toInt()
    fun drawCrop(
        srcX: Int, srcW: Int, dstLeftDp: Float,
        featherLeft: Boolean = false
    ) {
        val dstLeft = (dstLeftDp * k).toInt()
        val dstW = (srcW * layout.scale * k).toInt()
            .coerceAtLeast(1)
        if (!featherLeft) {
            drawImage(
                image = img,
                srcOffset = androidx.compose.ui.unit
                    .IntOffset(srcX, 0),
                srcSize = androidx.compose.ui.unit
                    .IntSize(srcW, bmp.height),
                dstOffset = androidx.compose.ui.unit
                    .IntOffset(dstLeft, top),
                dstSize = androidx.compose.ui.unit
                    .IntSize(dstW, dstH),
                alpha = alpha,
                colorFilter = colorFilter)
            return
        }
        // Seam feather: item crossing the split fades
        // into the object zone, never duplicates as a
        // hard sliver beside the bin/phone.
        val featherPx = 20f * layout.scale * k
        with(drawContext.canvas) {
            saveLayer(
                androidx.compose.ui.geometry.Rect(
                    dstLeft.toFloat(), top.toFloat(),
                    (dstLeft + dstW).toFloat(),
                    (top + dstH).toFloat()),
                androidx.compose.ui.graphics.Paint())
            drawImage(
                image = img,
                srcOffset = androidx.compose.ui.unit
                    .IntOffset(srcX, 0),
                srcSize = androidx.compose.ui.unit
                    .IntSize(srcW, bmp.height),
                dstOffset = androidx.compose.ui.unit
                    .IntOffset(dstLeft, top),
                dstSize = androidx.compose.ui.unit
                    .IntSize(dstW, dstH),
                alpha = alpha,
                colorFilter = colorFilter)
            drawRect(
                brush = androidx.compose.ui.graphics.Brush
                    .horizontalGradient(
                        colors = listOf(
                            Color.Transparent, Color.Black),
                        startX = dstLeft.toFloat(),
                        endX = dstLeft + featherPx),
                topLeft = androidx.compose.ui.geometry
                    .Offset(dstLeft.toFloat(), top.toFloat()),
                size = androidx.compose.ui.geometry.Size(
                    featherPx, dstH.toFloat()),
                blendMode = androidx.compose.ui.graphics
                    .BlendMode.DstIn)
            restore()
        }
    }
    when (anchor.mode) {
        PetComposeMode.ANCHORED_SCENE ->
            drawCrop(0, bmp.width, layout.frameLeftDp)
        else -> {
            val split = anchor.splitXPx
                .coerceIn(1, bmp.width - 1)
            // Pet layer (poster motion transforms only
            // this layer; object below never moves).
            val petCentreX = (layout.petCropLeftDp +
                split * layout.scale / 2f) * k
            val petCentreY = top + dstH / 2f
            with(drawContext.canvas) {
                save()
                translate(petTxDp * k, petTyDp * k)
                translate(petCentreX, petCentreY)
                rotate(petRotDeg)
                scale(petScale, petScale)
                translate(-petCentreX, -petCentreY)
                drawCrop(0, split, layout.petCropLeftDp)
                restore()
            }
            drawCrop(split, bmp.width - split,
                layout.objectLeftDp,
                featherLeft = layout.featherSeam)
        }
    }
}

@Composable
private fun PikuFramesStrip(
    modifier: Modifier,
    replayKey: Int,
    startDelayMs: Long,
    spec: PetStorySpec,
    source: PetStorySource.Frames,
    scrubFraction: Float?,
    placement: PetPlacement = PetPlacement.STORY_A,
    stageAspectOverride: Float? = null,
    deadLeftDp: Float? = null,
    deadRightDp: Float? = null
) {
    val context = LocalContext.current
    val cache = remember(
        spec.alertId, source.assetDir, placement) {
        val anchor0 = PetComposition.anchorFor(
            source.assetDir, source.frameWidthPx)
        PikuFrameCache(context.applicationContext, source,
            computeFocal =
                placement == PetPlacement.NOTCH_STRIP,
            computeRightmost = anchor0.pinRightmost &&
                petComposed(placement))
    }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    // Notch pocket crop: focal bias tracks Piku's body
    // (see pikuFocalCentreFraction). Big/collapsed use
    // static-object composition; Story A keeps the
    // exact FillBounds panorama, bias unused there.
    val cropStage =
        placement == PetPlacement.NOTCH_STRIP
    val composed = petComposed(placement)
    val anchor = PetComposition.anchorFor(
        source.assetDir, source.frameWidthPx)
    val stageAspect = stageAspectOverride
        ?: PetPlacementGeometry.stageAspect(placement)
    val frameAspect =
        source.frameWidthPx.toFloat() / source.frameHeightPx
    var focalBias by remember(spec.alertId, placement) {
        mutableFloatStateOf(
            PetPlacementGeometry.cropBias(
                pikuStaticFocalFraction(spec),
                stageAspect, frameAspect))
    }
    var focalInit by remember(spec.alertId, placement) {
        mutableStateOf(false)
    }
    // Story fraction by FRAME INDEX in its segment
    // (reverse clips travel backwards, collapsed tail
    // starts near adjacency). Drives pet-layer travel
    // only; the object never moves with it.
    var storyProgress by remember(spec.alertId, placement) {
        mutableFloatStateOf(0f)
    }
    var rightmostPx by remember(spec.alertId, placement) {
        mutableStateOf<Int?>(null)
    }
    fun segmentProgress(index: Int): Float {
        val span = source.segmentEnd - source.startFrame
        return if (span > 0)
            ((index - source.startFrame).toFloat() / span)
                .coerceIn(0f, 1f) else 1f
    }
    fun applyFocal(bmp: Bitmap?, targetBias: Float?) {
        if (bmp == null || bmp.isRecycled) return
        if (targetBias != null) {
            focalBias = if (!focalInit) targetBias
                else focalBias +
                    (targetBias - focalBias) * 0.4f
            focalInit = true
        }
        bitmap = bmp
    }
    suspend fun loadFrame(index: Int): Pair<Bitmap?, Float?> =
        withContext(Dispatchers.IO) {
            val (bmp, focalFraction) =
                cache.getWithFocal(index)
            val bias = if (cropStage && bmp != null)
                focalFraction?.let { f ->
                    PetPlacementGeometry.cropBias(
                        f, stageAspect, frameAspect)
                } else null
            bmp to bias
        }
    val entrance = remember { Animatable(0f) }
    val reducedMotion = remember { pikuReducedMotion(context) }
    // Full sequence in Max AND Mini (136x41): pet
    // runs left->right and completes the whole
    // action; composition scaling fits the entire
    // scene into the Mini pill (PetComposition).
    val sequence = remember(spec.alertId, placement) {
        PikuPetLogic.playbackSequence(source)
    }

    // Download scrub: frame follows real percent updates
    // while the strip is up; no clock of its own.
    if (source.scrub) {
        val frame = source.scrubFrame(scrubFraction ?: 0f)
        LaunchedEffect(replayKey, frame) {
            if (reducedMotion) entrance.snapTo(1f)
            else launch {
                entrance.animateTo(1f, spring(
                    dampingRatio = PikuPetLogic.SPRING_DAMPING,
                    stiffness = PikuPetLogic.SPRING_STIFFNESS))
            }
            val (bmp, bias) = loadFrame(frame)
            storyProgress = (scrubFraction ?: 0f)
                .coerceIn(0f, 1f)
            rightmostPx = cache.rightmostPx(frame)
            if (isActive && bmp != null && !bmp.isRecycled) {
                cache.pin(frame)
                applyFocal(bmp, bias)
            }
        }
    } else {
        LaunchedEffect(replayKey, spec.alertId) {
            if (reducedMotion) {
                entrance.snapTo(1f)
                val (bmp, bias) = loadFrame(source.settleFrame)
                storyProgress =
                    segmentProgress(source.settleFrame)
                rightmostPx =
                    cache.rightmostPx(source.settleFrame)
                if (isActive && bmp != null) {
                    cache.pin(source.settleFrame)
                    applyFocal(bmp, bias)
                }
                return@LaunchedEffect
            }
            entrance.snapTo(0f)
            launch {
                entrance.animateTo(1f, spring(
                    dampingRatio = PikuPetLogic.SPRING_DAMPING,
                    stiffness = PikuPetLogic.SPRING_STIFFNESS))
            }
            withContext(Dispatchers.IO) {
                cache.prefetch(
                    sequence.first()..sequence.first())
            }
            val (first, firstBias) =
                loadFrame(sequence.first())
            storyProgress =
                segmentProgress(sequence.first())
            rightmostPx =
                cache.rightmostPx(sequence.first())
            if (isActive && first != null &&
                !first.isRecycled) {
                cache.pin(sequence.first())
                applyFocal(first, firstBias)
            }
            if (startDelayMs > 0) delay(startDelayMs)
            var pos = 0
            var nextAt =
                android.os.SystemClock.elapsedRealtime()
            while (isActive && pos < sequence.size) {
                val index = sequence[pos]
                val ahead = sequence.getOrNull(pos + 1)
                val prefetchJob = if (ahead != null)
                    launch(Dispatchers.IO) {
                        cache.prefetch(ahead..ahead)
                    } else null
                val (bmp, bias) = loadFrame(index)
                if (!isActive) break
                if (bmp != null && !bmp.isRecycled) {
                    cache.pin(index)
                    applyFocal(bmp, bias)
                }
                storyProgress = segmentProgress(index)
                rightmostPx = cache.rightmostPx(index)
                pos++
                nextAt += source.frameMs
                val wait = nextAt -
                    android.os.SystemClock.elapsedRealtime()
                if (wait > 0) delay(wait)
                else nextAt =
                    android.os.SystemClock.elapsedRealtime()
                prefetchJob?.cancel()
            }
            if (isActive) {
                val (bmp, bias) = loadFrame(source.settleFrame)
                storyProgress =
                    segmentProgress(source.settleFrame)
                rightmostPx =
                    cache.rightmostPx(source.settleFrame)
                if (isActive && bmp != null &&
                    !bmp.isRecycled) {
                    cache.pin(source.settleFrame)
                    applyFocal(bmp, bias)
                }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Drop references only; never recycle (a draw
            // or scan may still hold the bitmap).
            bitmap = null
            cache.clear()
        }
    }
    if (composed) {
        // Static-object composition: object pinned
        // right every frame, pet left/travelling.
        // NO whole-scene pan (pakdam-pakdai fix).
        BoxWithConstraints(modifier.clipToBounds()) {
            val stageW = maxWidth.value
            val stageH = maxHeight.value
            val layout = PetComposition.layout(
                anchor, source.frameWidthPx,
                source.frameHeightPx, stageW, stageH,
                storyProgress, rightmostPx,
                deadLeftDp, deadRightDp)
            androidx.compose.foundation.Canvas(
                Modifier.matchParentSize()
                    .semantics {
                        contentDescription =
                            "Piku ${spec.title}"
                    }) {
                bitmap?.takeIf { !it.isRecycled }
                    ?.let { bmp ->
                        drawPikuComposed(
                            bmp, anchor, layout, stageW,
                            entrance.value
                                .coerceIn(0f, 1f))
                    }
            }
        }
    } else {
        Box(
            modifier.clipToBounds().graphicsLayer {
                alpha = entrance.value.coerceIn(0f, 1f)
                if (source.mirrorX) scaleX = -1f
            }
        ) {
            bitmap?.takeIf { !it.isRecycled }?.let {
                Image(
                    it.asImageBitmap(),
                    contentDescription =
                        "Piku ${spec.title}",
                    contentScale = if (cropStage)
                        ContentScale.Crop
                        else ContentScale.FillBounds,
                    alignment = if (cropStage)
                        BiasAlignment(focalBias, 0f)
                        else Alignment.Center,
                    modifier = Modifier.matchParentSize())
            }
        }
    }
}

/**
 * Procedural strip: poster pose + spring-C micro-motion.
 * Motion is a whole-poster transform (the poster is one
 * baked pose); truthful overlays (arcs/dome) are drawn
 * only for specs whose confirmed state earns them —
 * off/disconnected specs declare overlay NONE and read
 * desaturated, so success is never depicted early.
 */
@Composable
private fun PikuProceduralStrip(
    modifier: Modifier,
    replayKey: Int,
    startDelayMs: Long,
    spec: PetStorySpec,
    source: PetStorySource.Procedural,
    placement: PetPlacement = PetPlacement.STORY_A,
    stageAspectOverride: Float? = null,
    deadLeftDp: Float? = null,
    deadRightDp: Float? = null
) {
    val cropStage =
        placement == PetPlacement.NOTCH_STRIP
    val composed = petComposed(placement)
    val anchor = PetComposition.anchorFor(
        source.assetDir, 680)
    val focalBias = PetPlacementGeometry.cropBias(
        pikuStaticFocalFraction(spec),
        stageAspectOverride
            ?: PetPlacementGeometry.stageAspect(placement),
        680f / 168f)
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    val progress = remember { Animatable(0f) }
    val reducedMotion = remember { pikuReducedMotion(context) }
    LaunchedEffect(replayKey, spec.alertId) {
        val bmp = withContext(Dispatchers.IO) {
            decodePikuAsset(
                context.applicationContext, source.posterAsset)
        }
        if (isActive && bmp != null && !bmp.isRecycled) {
            bitmap = bmp
        }
        if (reducedMotion) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        if (startDelayMs > 0) delay(startDelayMs)
        progress.animateTo(1f, spring(
            dampingRatio = PikuPetLogic.SPRING_DAMPING,
            stiffness = PikuPetLogic.SPRING_STIFFNESS))
    }
    DisposableEffect(Unit) {
        onDispose { bitmap = null } // no recycle, see header
    }
    val p = progress.value.coerceIn(0f, 1.15f)
    val dir = if (source.reverse) -1f else 1f
    if (composed) {
        // Poster split: spring motion transforms the
        // pet layer only; object pinned right, static.
        BoxWithConstraints(modifier.clipToBounds()) {
            val stageW = maxWidth.value
            val stageH = maxHeight.value
            val layout = PetComposition.layout(
                anchor, 680, 168, stageW, stageH, 1f,
                deadLeftDp = deadLeftDp,
                deadRightDp = deadRightDp)
            var tx = 0f; var ty = 0f
            var sc = 1f; var rot = 0f
            when (source.motion) {
                ProceduralMotion.POP -> {
                    sc = 0.92f + 0.08f * p
                    ty = (1f - p) * 4f
                }
                ProceduralMotion.SLIDE_DOWN ->
                    ty = (1f - p) * -10f
                ProceduralMotion.SLIDE_UP ->
                    ty = (1f - p) * 10f
                ProceduralMotion.ROTATE_CW ->
                    rot = (1f - p) * -14f
                ProceduralMotion.ROTATE_CCW ->
                    rot = (1f - p) * 14f
                ProceduralMotion.PRESS -> {
                    sc = 1f - 0.04f * kotlin.math.sin(
                        p.coerceIn(0f, 1f) *
                            Math.PI.toFloat())
                    ty = (1f - p) * 3f
                }
                ProceduralMotion.SHAKE ->
                    rot = dir * 5f *
                        (1f - p.coerceIn(0f, 1f)) *
                        kotlin.math.sin(p * 28f)
            }
            androidx.compose.foundation.Canvas(
                Modifier.matchParentSize()
                    .semantics {
                        contentDescription =
                            "Piku ${spec.title}"
                    }) {
                bitmap?.takeIf { !it.isRecycled }
                    ?.let { bmp ->
                        drawPikuComposed(
                            bmp, anchor, layout, stageW,
                            0.25f + 0.75f *
                                p.coerceIn(0f, 1f),
                            colorFilter =
                                if (source.desaturate)
                                    ColorFilter
                                        .colorMatrix(
                                            ColorMatrix()
                                                .apply {
                                                    setToSaturation(
                                                        0.15f)
                                                })
                                else null,
                            petTxDp = tx, petTyDp = ty,
                            petScale = sc, petRotDeg = rot)
                    }
                if (source.overlay !=
                    ProceduralOverlay.NONE) {
                    val a = p.coerceIn(0f, 1f)
                    val k = size.width / stageW
                    val cx = (layout.objectLeftDp +
                        layout.objectRightDp) / 2f * k
                    val cy = size.height * 0.42f
                    when (source.overlay) {
                        ProceduralOverlay.ARCS ->
                            for (i in 0..1) {
                                val r = size.height *
                                    (0.22f + 0.16f * i) *
                                    (0.7f + 0.3f * a)
                                drawArc(
                                    color = Color(0xFF5AC8FA)
                                        .copy(alpha = 0.85f * a),
                                    startAngle = -55f,
                                    sweepAngle = 110f,
                                    useCenter = false,
                                    topLeft = androidx.compose
                                        .ui.geometry.Offset(
                                            cx - r, cy - r),
                                    size = androidx.compose.ui
                                        .geometry.Size(
                                            r * 2, r * 2),
                                    style = androidx.compose.ui
                                        .graphics.drawscope
                                        .Stroke(
                                            width = 4f,
                                            cap = androidx.compose
                                                .ui.graphics
                                                .StrokeCap.Round))
                            }
                        ProceduralOverlay.DOME -> {
                            val r = size.height * 0.52f
                            drawArc(
                                color = Color.White
                                    .copy(alpha = 0.75f * a),
                                startAngle = 180f,
                                sweepAngle = 180f,
                                useCenter = false,
                                topLeft = androidx.compose.ui
                                    .geometry.Offset(
                                        cx - r, cy - r),
                                size = androidx.compose.ui
                                    .geometry.Size(r * 2, r * 2),
                                style = androidx.compose.ui
                                    .graphics.drawscope.Stroke(
                                        width = 4f,
                                        cap = androidx.compose.ui
                                            .graphics.StrokeCap
                                            .Round))
                        }
                        ProceduralOverlay.NONE -> Unit
                    }
                }
            }
        }
        return
    }
    Box(modifier.clipToBounds()) {
        bitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            Image(
                bmp.asImageBitmap(),
                contentDescription = "Piku ${spec.title}",
                contentScale = if (cropStage)
                    ContentScale.Crop
                    else ContentScale.FillBounds,
                alignment = if (cropStage)
                    BiasAlignment(focalBias, 0f)
                    else Alignment.Center,
                colorFilter = if (source.desaturate)
                    ColorFilter.colorMatrix(
                        ColorMatrix().apply {
                            setToSaturation(0.15f)
                        })
                else null,
                modifier = Modifier.matchParentSize()
                    .graphicsLayer {
                        alpha = (0.25f + 0.75f *
                            p.coerceIn(0f, 1f))
                        when (source.motion) {
                            ProceduralMotion.POP -> {
                                val sc = 0.92f + 0.08f * p
                                scaleX = sc; scaleY = sc
                                translationY = (1f - p) * 10f
                            }
                            ProceduralMotion.SLIDE_DOWN ->
                                translationY = (1f - p) * -26f
                            ProceduralMotion.SLIDE_UP ->
                                translationY = (1f - p) * 26f
                            ProceduralMotion.ROTATE_CW ->
                                rotationZ = (1f - p) * -14f
                            ProceduralMotion.ROTATE_CCW ->
                                rotationZ = (1f - p) * 14f
                            ProceduralMotion.PRESS -> {
                                scaleY = 1f - 0.06f *
                                    kotlin.math.sin(
                                        p.coerceIn(0f, 1f) *
                                            Math.PI.toFloat())
                                translationY = (1f - p) * 8f
                            }
                            ProceduralMotion.SHAKE ->
                                rotationZ = dir * 5f *
                                    (1f - p.coerceIn(0f, 1f)) *
                                    kotlin.math.sin(
                                        p * 28f)
                        }
                    })
        }
        if (source.overlay != ProceduralOverlay.NONE) {
            androidx.compose.foundation.Canvas(
                Modifier.matchParentSize()
            ) {
                val a = p.coerceIn(0f, 1f)
                val cx = size.width * 0.78f
                val cy = size.height * 0.42f
                when (source.overlay) {
                    ProceduralOverlay.ARCS -> {
                        for (i in 0..1) {
                            val r = size.height *
                                (0.22f + 0.16f * i) *
                                (0.7f + 0.3f * a)
                            drawArc(
                                color = Color(0xFF5AC8FA)
                                    .copy(alpha = 0.85f * a),
                                startAngle = -55f,
                                sweepAngle = 110f,
                                useCenter = false,
                                topLeft = androidx.compose.ui
                                    .geometry.Offset(
                                        cx - r, cy - r),
                                size = androidx.compose.ui
                                    .geometry.Size(r * 2, r * 2),
                                style = androidx.compose.ui
                                    .graphics.drawscope.Stroke(
                                        width = 4f,
                                        cap = androidx.compose.ui
                                            .graphics.StrokeCap
                                            .Round))
                        }
                    }
                    ProceduralOverlay.DOME -> {
                        val r = size.height * 0.52f
                        drawArc(
                            color = Color.White
                                .copy(alpha = 0.75f * a),
                            startAngle = 180f, sweepAngle = 180f,
                            useCenter = false,
                            topLeft = androidx.compose.ui
                                .geometry.Offset(cx - r, cy - r),
                            size = androidx.compose.ui
                                .geometry.Size(r * 2, r * 2),
                            style = androidx.compose.ui
                                .graphics.drawscope.Stroke(
                                    width = 4f,
                                    cap = androidx.compose.ui
                                        .graphics.StrokeCap.Round))
                    }
                    ProceduralOverlay.NONE -> Unit
                }
            }
        }
    }
}

/** Album-zone identity glyph when no artwork/icon
 *  bitmap exists (charging bolt, wifi, ...). */
private fun pikuAlbumGlyph(spec: PetStorySpec): Glyph =
    when {
        spec.alertId == "charging" -> Glyph.BOLT
        spec.alertId.startsWith("media") -> Glyph.MUSIC
        spec.alertId == "gravl_message" -> Glyph.SEND
        spec.alertId == "gravl_notification" ->
            Glyph.NOTIFICATIONS
        spec.alertId.startsWith("navigation") ->
            Glyph.NAV_ARROW
        spec.alertId.startsWith("clock") -> Glyph.TIMER
        spec.alertId.startsWith("screen_recording") ->
            Glyph.RECORD
        spec.alertId.startsWith("sports") -> Glyph.TROPHY
        spec.alertId.startsWith("voice") -> Glyph.MIC
        spec.alertId.startsWith("progress") -> Glyph.DOWNLOAD
        spec.alertId == "app_uninstalled" -> Glyph.TRASH
        spec.alertId.startsWith("live_update") -> Glyph.PIN
        spec.alertId == "countdown" -> Glyph.HOURGLASS
        spec.alertId.startsWith("low_battery") ->
            Glyph.BATTERY_LOW
        spec.alertId == "device_unlocked" -> Glyph.LOCK_OPEN
        spec.alertId == "app_updated" -> Glyph.UPDATE
        spec.alertId.startsWith("wifi") -> Glyph.WIFI
        spec.alertId.startsWith("headphones") ->
            Glyph.HEADPHONES
        spec.alertId.startsWith("bluetooth") ->
            Glyph.BLUETOOTH
        spec.alertId.startsWith("airplane") -> Glyph.AIRPLANE
        spec.alertId.startsWith("hotspot") -> Glyph.HOTSPOT
        spec.alertId.startsWith("vpn") -> Glyph.VPN
        spec.alertId.startsWith("dnd") -> Glyph.MOON
        spec.alertId.startsWith("adaptive_brightness") ->
            Glyph.BRIGHTNESS_AUTO
        spec.alertId.startsWith("dark_theme") -> Glyph.MOON
        spec.alertId.startsWith("auto_rotate") -> Glyph.ROTATE
        spec.alertId.startsWith("sound_profile") ->
            Glyph.VOLUME
        spec.alertId.startsWith("usb") -> Glyph.USB
        else -> Glyph.SPARKLE
    }

/**
 * Story surface content at final placement geometry
 * (clip-revealed by the morphing shell):
 *  - STORY_A: black panorama edge-to-edge + safe label
 *    chip (registry labelFor — never private content).
 *  - COLLAPSED: full-pill 136x41 static-object FULL
 *    animation (object right, pet left->right, label
 *    wing for work-in-place scenes), then settle.
 *  - NOTCH_STRIP (Proposal 2): thin top-flush zones
 *    from runtime cutout width, 8dp clearance.
 * Zones scale proportionally if calibration/screen
 * size differs from nominal.
 */
private fun petSpecAssetDir(spec: PetStorySpec): String =
    when (val src = spec.source) {
        is PetStorySource.Frames -> src.assetDir
        is PetStorySource.Procedural -> src.assetDir
        null -> ""
    }

private fun petSpecFrameSize(
    spec: PetStorySpec
): Pair<Int, Int> =
    (spec.source as? PetStorySource.Frames)?.let {
        it.frameWidthPx to it.frameHeightPx
    } ?: (680 to 168)

@Composable
fun PikuStorySurface(
    label: String,
    modifier: Modifier = Modifier,
    spec: PetStorySpec =
        PetStoryRegistry.spec("charging")!!,
    scrubFraction: Float? = null,
    placement: PetPlacement = PetPlacement.STORY_A,
    albumBitmap: Bitmap? = null,
    cutoutWidthDp: Float = 0f,
    cutoutDeadLeftRelDp: Float? = null,
    replayKey: Int = 0
) {
    val delayMs =
        PetPlacementGeometry.startDelayMs(placement)
    // Camera dead span inside this surface:
    // cutoutDeadLeftRelDp already carries 8dp lens
    // clearance, width = hole + 16. Null/0 = no
    // cutout inside (K12x left hole, previews):
    // geometry below is then exactly as before.
    val deadLeftDp = cutoutDeadLeftRelDp
        ?.takeIf { cutoutWidthDp > 0f }
    val deadRightDp = deadLeftDp?.let {
        it + cutoutWidthDp + 2f *
            PetPlacementGeometry.NOTCH_CLEARANCE_DP
    }
    when (placement) {
        PetPlacement.PURE_BLACK ->
            BoxWithConstraints(
                modifier.background(Color.Black)) {
                // Static-object composition, full pill:
                // object pinned right, pet left brings
                // the item / does the work. Travel clips
                // use the whole width (no label to
                // collide with); work-in-place scenes
                // anchor right and the freed left wing
                // carries the safe label. No pan, ever.
                PikuChargingStrip(
                    Modifier.matchParentSize(),
                    replayKey = replayKey,
                    startDelayMs = delayMs,
                    spec = spec,
                    scrubFraction = scrubFraction,
                    placement = placement,
                    deadLeftDp = deadLeftDp,
                    deadRightDp = deadRightDp)
                val anchor = PetComposition.anchorFor(
                    petSpecAssetDir(spec),
                    petSpecFrameSize(spec).first)
                if (label.isNotBlank() &&
                    anchor.mode !=
                        PetComposeMode.TRAVEL_SPLIT) {
                    val layout = PetComposition.layout(
                        anchor,
                        petSpecFrameSize(spec).first,
                        petSpecFrameSize(spec).second,
                        maxWidth.value, maxHeight.value,
                        1f,
                        deadLeftDp = deadLeftDp,
                        deadRightDp = deadRightDp)
                    if (layout.labelMaxWidthDp > 48f) {
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = 16.dp)
                                .width(
                                    layout.labelMaxWidthDp
                                        .dp),
                            contentAlignment =
                                Alignment.CenterStart
                        ) {
                            Text(
                                label,
                                color = Color.White,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight =
                                    FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = androidx.compose
                                    .ui.text.style
                                    .TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        PetPlacement.STORY_A -> Box(
            modifier.background(Color.Black)) {
            PikuChargingStrip(
                Modifier.matchParentSize(),
                replayKey = replayKey,
                startDelayMs = delayMs,
                spec = spec, scrubFraction = scrubFraction,
                placement = placement)
            if (label.isNotBlank()) {
                Box(
                    Modifier.align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            Color.White.copy(alpha = 0.14f))
                        .padding(
                            horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        label,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false)
                }
            }
        }
        PetPlacement.COLLAPSED ->
            // Full-pill static-object full animation:
            // object pinned right inside 136x41, pet
            // runs left->right and completes the
            // action, then settle pill (face + value)
            // takes over. No album/text zones during
            // the animation.
            BoxWithConstraints(
                modifier.background(Color.Black)) {
                PikuChargingStrip(
                    Modifier.matchParentSize(),
                    replayKey = replayKey,
                    startDelayMs = delayMs,
                    spec = spec,
                    scrubFraction = scrubFraction,
                    placement = placement,
                    deadLeftDp = deadLeftDp,
                    deadRightDp = deadRightDp)
                // Work-in-place scenes anchor right; the
                // freed left wing carries the safe label
                // (travel clips use the full width).
                val anchor = PetComposition.anchorFor(
                    petSpecAssetDir(spec),
                    petSpecFrameSize(spec).first)
                if (label.isNotBlank() &&
                    anchor.mode !=
                        PetComposeMode.TRAVEL_SPLIT) {
                    val layout = PetComposition.layout(
                        anchor,
                        petSpecFrameSize(spec).first,
                        petSpecFrameSize(spec).second,
                        maxWidth.value, maxHeight.value,
                        1f,
                        deadLeftDp = deadLeftDp,
                        deadRightDp = deadRightDp)
                    if (layout.labelMaxWidthDp > 30f) {
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = 12.dp)
                                .width(
                                    layout.labelMaxWidthDp
                                        .dp),
                            contentAlignment =
                                Alignment.CenterStart
                        ) {
                            Text(
                                label.replace(" · ", "\n"),
                                color = Color.White,
                                fontSize = 11.5.sp,
                                lineHeight = 13.sp,
                                fontWeight =
                                    FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = androidx.compose
                                    .ui.text.style
                                    .TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        PetPlacement.NOTCH_STRIP ->
            BoxWithConstraints(
                modifier.background(Color.Black)) {
                val zones = if (cutoutDeadLeftRelDp != null)
                    PetPlacementGeometry.notchZonesRelative(
                        maxWidth.value,
                        cutoutDeadLeftRelDp, cutoutWidthDp)
                    else PetPlacementGeometry.notchZones(
                        maxWidth.value, cutoutWidthDp)
                Box(
                    Modifier.align(Alignment.CenterStart)
                        .offset(x = zones.stageLeftDp.dp)
                        .width(zones.stageWidthDp.dp)
                        .height(
                            PetPlacementGeometry
                                .NOTCH_STAGE_H_DP.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                ) {
                    PikuChargingStrip(
                        Modifier.matchParentSize(),
                        replayKey = replayKey,
                        startDelayMs = delayMs,
                        spec = spec,
                        scrubFraction = scrubFraction,
                        placement = placement)
                }
                // Thin strip text = value/state only
                // (stage carries the subject): "62%",
                // "Connected", "On" — never mid-word wrap.
                val notchLabel = when {
                    label.contains(" · ") ->
                        label.substringAfter(" · ")
                    label.length > 14 ->
                        label.substringAfterLast(" ")
                    else -> label
                }
                if (notchLabel.isNotBlank() &&
                    zones.textWidthDp > 8f) {
                    Box(
                        Modifier.align(Alignment.CenterStart)
                            .offset(x = zones.textLeftDp.dp)
                            .width(zones.textWidthDp.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            notchLabel,
                            color = Color.White,
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = androidx.compose.ui
                                .text.style.TextOverflow
                                .Ellipsis)
                    }
                }
            }
    }
}

/**
 * Collapsed-pill Piku face: head crop of a different
 * frame than the story settle, one static decode.
 */
@Composable
fun PikuCollapsedFace(
    modifier: Modifier = Modifier,
    face: PetCollapsedFace.FrameCrop =
        PetStoryRegistry.chargingFace
) {
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(face.assetDir, face.frame, face.file) {
        val bmp = withContext(Dispatchers.IO) {
            decodePikuAsset(
                context.applicationContext, face.frameAsset())
        }
        if (isActive && bmp != null && !bmp.isRecycled) {
            bitmap = bmp
        }
    }
    DisposableEffect(Unit) {
        onDispose { bitmap = null } // no recycle, see header
    }
    androidx.compose.foundation.Canvas(
        modifier.clip(CircleShape)
            .background(Color(0xFF0E2A1E))
            .semantics { contentDescription = "Piku" }
    ) {
        bitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            // Aspect-preserving source window (34x32
            // pocket face never stretches the head).
            val dstAspect = if (size.height > 0f)
                size.width / size.height else 1f
            val srcW = (face.cropSizePx * dstAspect)
                .toInt().coerceIn(1, bmp.width)
            val srcX = (face.cropXPx +
                (face.cropSizePx - srcW) / 2)
                .coerceIn(0, bmp.width - srcW)
            drawImage(
                image = bmp.asImageBitmap(),
                srcOffset = androidx.compose.ui.unit.IntOffset(
                    srcX, face.cropYPx),
                srcSize = androidx.compose.ui.unit.IntSize(
                    srcW, face.cropSizePx),
                dstSize = androidx.compose.ui.unit.IntSize(
                    size.width.toInt(), size.height.toInt()))
        }
    }
}

/**
 * Collapsed face badge for live alerts other than
 * charging: identity glyph stays, Piku's different face
 * rides the left slot's lower edge inside 136x41.
 * Pet OFF / no truthful spec = nothing composed.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope
    .PikuCollapsedBadge(card: CardData) {
    if (!Prefs.pikuPetEnabled) return
    if (card.type == CardType.CHARGING) return
    val spec = PetStoryRegistry.specForCardSurface(card) ?: return
    val face = spec.collapsedFace as?
        PetCollapsedFace.FrameCrop ?: return
    // Badge wholly in the left wing, clear of the
    // centre dead zone (x48..88 nominal): pocket
    // x18..36, other modes x26..46 over the glyph's
    // lower-right edge. The old x34..54 badge crossed
    // 6dp into the dead zone on centre-hole phones.
    val pocket = Prefs.pikuPetPlacement ==
        PetPlacement.COLLAPSED
    Box(
        Modifier.align(Alignment.BottomStart)
            .offset(
                x = if (pocket) 18.dp else 26.dp,
                y = (-1).dp)
    ) {
        PikuCollapsedFace(
            Modifier.size(
                if (pocket) 18.dp
                else minOf(face.sizeDp, 20).dp)
                .border(1.5.dp, Color.Black, CircleShape),
            face = face)
    }
}

/**
 * Pet-integrated idle pill (redesigned 2026-12-27,
 * [IdlePillGeometry]): one centred cluster when no
 * camera is inside the pill (K12x left punch-hole),
 * snug wings only around a real centre notch. Piku
 * wears the battery as a band-colour ring arc — pet +
 * battery are one element, never a sticker. Charging
 * bolt badges the ring; low battery keeps red %.
 * [layout] is the runtime cutout layout (null =
 * preview, treated as no cutout inside the pill).
 * Caller owns the uniform shell + gestures.
 */
@Composable
fun PikuIdlePocket(
    batteryPct: Int?,
    charging: Boolean,
    timeText: String? = null,
    layout: PillCutoutLogic.Layout? = null
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fontScale = LocalDensity.current.fontScale
        val zones = idleZonesSafe(
            pillWidthDp = maxWidth.value,
            pillHeightDp = maxHeight.value,
            forbidden = layout?.forbiddenLocal ?: emptyList(),
            showPet = true,
            timeText = timeText,
            batteryText = batteryPct?.let {
                IdleLogic.batteryText(it)
            },
            fontScale = fontScale)
        if (zones.petSizeDp > 0f) {
            IdlePetRing(
                batteryPct = batteryPct,
                charging = charging,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = zones.petLeftDp.dp)
                    .size(zones.petSizeDp.dp))
        }
        if (!timeText.isNullOrBlank() &&
            zones.timeWidthDp > 0f) {
            Text(
                timeText,
                style = TextStyle(
                    fontFamily = IslandFont,
                    fontSize = zones.timeFontSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    fontFeatureSettings = "tnum"),
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = zones.timeLeftDp.dp,
                        y = zones.timeYOffsetDp.dp)
                    .width(zones.timeWidthDp.dp))
        }
        if (batteryPct != null &&
            zones.batteryWidthDp > 0f) {
            Text(
                IdleLogic.batteryText(batteryPct),
                style = TextStyle(
                    fontFamily = IslandFont,
                    fontSize = zones.batteryFontSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (batteryPct < 20 &&
                        !charging)
                        Color(IdleLogic.COLOR_LOW_ARGB)
                        else Color.White,
                    fontFeatureSettings = "tnum"),
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = zones.batteryLeftDp.dp,
                        y = zones.batteryYOffsetDp.dp)
                    .width(zones.batteryWidthDp.dp))
        }
    }
}

/** Piku face inside its battery ring: faint track +
 *  band-colour arc (sweep = level, spring on change,
 *  no looping animation), bolt badge while charging. */
@Composable
private fun IdlePetRing(
    batteryPct: Int?,
    charging: Boolean,
    modifier: Modifier = Modifier
) {
    val pct = (batteryPct ?: 0).coerceIn(0, 100)
    val arc by animateFloatAsState(
        targetValue = pct / 100f,
        animationSpec = spring(
            dampingRatio = 1f, stiffness = 180f),
        label = "idleBatteryArc")
    Box(modifier) {
        PikuCollapsedFace(
            Modifier.align(Alignment.Center)
                .fillMaxSize()
                .padding(2.5.dp))
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(
                size.width - stroke, size.height - stroke)
            drawArc(
                color = Color.White.copy(alpha = 0.16f),
                startAngle = -90f, sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round))
            if (batteryPct != null && arc > 0.005f) {
                drawArc(
                    color = Color(
                        IdleLogic.bandColorArgb(pct)),
                    startAngle = -90f,
                    sweepAngle = 360f * arc,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(
                        stroke, cap = StrokeCap.Round))
            }
        }
        if (charging) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.BOLT,
                    Color(IdleLogic.bandColorArgb(pct)),
                    9.dp)
            }
        }
    }
}

/**
 * Cutout-safe pet charging settle pill content for
 * the uniform 136x41 shell (caller owns shell +
 * gestures). Wing grammar ([PetCutoutSafe]): Piku
 * face wearing the band-colour ring arc + bolt badge
 * in the left wing, percent in the right wing,
 * centre dead zone empty — bolt, % and arc can
 * never sit under a centre punch-hole (owner
 * screenshot 2026-12-27: all three were cut).
 * The ring arc replaces the shell perimeter arc on
 * this surface: integration must not draw both
 * (shell arc either suppressed here or drawn with
 * the [PetCutoutSafe.arcGap] top gap skipped).
 * Battery WAVE (expanded card) untouched.
 * [layout] = runtime cutout layout; null = preview
 * (centred cluster, no phantom gap).
 */
@Composable
fun PikuChargingSettlePill(
    percent: Int,
    layout: PillCutoutLogic.Layout? = null
) {
    val pct = percent.coerceIn(0, 100)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val zones = PetCutoutSafe.collapsedZones(
            pillWidthDp = maxWidth.value,
            forbidden = layout?.forbiddenLocal
                ?: emptyList())
        IdlePetRing(
            batteryPct = pct,
            charging = true,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = zones.faceLeftDp.dp)
                .size(zones.faceSizeDp.dp))
        Text(
            "$pct%",
            style = TextStyle(
                fontFamily = IslandFont,
                // Wide notch narrows the wing: type
                // steps down, percent never clips.
                // Thresholds from real glyph widths:
                // "100%" = 42dp @15sp, 37 @13, 31 @11
                // (% is 1.022em — v4.2.81 right-edge cut).
                fontSize = when {
                    zones.textWidthDp >= 45f -> 15.sp
                    zones.textWidthDp >= 39f -> 13.sp
                    else -> 11.sp
                },
                fontWeight = FontWeight.Bold,
                fontStyle = FontStyle.Italic,
                color = Color.White,
                fontFeatureSettings = "tnum"),
            maxLines = 1, softWrap = false,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = zones.textLeftDp.dp)
                .width(zones.textWidthDp.dp))
    }
}
