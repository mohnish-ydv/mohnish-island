package com.mohnish.island

import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Screen Sense Phase 1 (v4.2.50): structure-only context.
 *
 * The island notices WHAT KIND of screen is showing — never
 * what it says. The collector reads node structure only
 * (class, view-id, editable/password flags, input type,
 * bounds, package category). It never reads node content,
 * stores nothing, and takes no autonomous action: effects
 * are dimming, one gentle OTP-entry peek, toolbox reorder
 * and a pill icon morph. Lowest tier: any real alert wins.
 *
 * Trust tiers:
 *  S0 deterministic (media/PiP/IME/category/fullscreen)
 *  S1 anchored (OTP-entry/sensitive/video/game/typing)
 *  S2 generic — abstain or reorder only, never surface
 *  S3 never surface (lockscreen, sensitive-blank bank)
 * Ambiguity abstains: top candidate must beat runner-up by
 * [ScreenSenseLogic.MARGIN] or the context is GENERIC.
 */

enum class SenseContext {
    OTP_ENTRY, SENSITIVE, VIDEO, GAME, TYPING,
    MEDIA, PIP, FULLSCREEN, CALCULATOR, DIALER,
    LOCKSCREEN, GENERIC
}

enum class SenseTrust { S0, S1, S2, S3 }

/** Structure-only snapshot. No content fields exist here. */
data class SenseSnapshot(
    val packageName: String = "",
    val appCategory: Int = -1, // ApplicationInfo.category
    val nodeCount: Int = 0,
    val editableCount: Int = 0,
    val passwordField: Boolean = false,
    /** Anchored OTP field: numeric editable with otp-ish id. */
    val otpFieldAnchor: Boolean = false,
    val imeVisible: Boolean = false,
    val mediaPlaying: Boolean = false,
    val pipActive: Boolean = false,
    val fullscreen: Boolean = false,
    val videoSurface: Boolean = false,
    val focusedEditable: Boolean = false,
    val lockScreen: Boolean = false
)

data class SenseResult(
    val context: SenseContext,
    val trust: SenseTrust,
    val score: Int,
    val margin: Int
) {
    val abstained: Boolean get() = context == SenseContext.GENERIC
}

object ScreenSenseLogic {
    const val MARGIN = 20
    const val MAX_NODES = 300
    const val DWELL_MS = 600L
    const val PEEK_COOLDOWN_MS = 60_000L
    const val SUPPRESS_MS = 10 * 60_000L

    // Package anchors (structure, not content).
    private val CALCULATORS = setOf(
        "com.google.android.calculator",
        "com.coloros.calculator", "com.oplus.calculator",
        "com.miui.calculator", "com.sec.android.app.popupcalculator"
    )
    private val DIALERS = setOf(
        "com.google.android.dialer", "com.android.dialer",
        "com.coloros.dialer", "com.oplus.dialer",
        "com.samsung.android.dialer"
    )
    private val SENSITIVE_HINTS = listOf(
        "bank", "paytm", "phonepe", "gpay", "googlepay",
        "bhim", "upi", "wallet", "zerodha", "groww",
        "cred", "slice", "jupiter", "fi.money", "onecard"
    )
    private val VIDEO_HINTS = listOf(
        "youtube", "netflix", "hotstar", "primevideo",
        "mxplayer", "jiocinema", "zee5", "sonyliv"
    )

    /** Package segment match: hints match whole dot/underscore
     *  segments (or a long segment prefix), never a substring
     *  inside an unrelated word ("cred" in "credentials",
     *  "upi" in "groupin" must not match). */
    fun segmentMatch(pkg: String, hint: String): Boolean {
        val segments = pkg.lowercase()
            .split('.', '_', '-').filter { it.isNotBlank() }
        if (hint.contains('.')) {
            val parts = hint.split('.')
            return segments.windowed(parts.size).any { it == parts }
        }
        return segments.any { seg ->
            seg == hint ||
                (hint.length >= 5 && seg.startsWith(hint)) ||
                // bankapp / banking are banking; "cred" in
                // "credentials" is not.
                (hint == "bank" && seg.startsWith("bank"))
        }
    }

    fun isCalculator(pkg: String) = pkg in CALCULATORS ||
        segmentMatch(pkg, "calculator")
    fun isDialer(pkg: String) = pkg in DIALERS ||
        segmentMatch(pkg, "dialer")
    fun isSensitivePkg(pkg: String): Boolean =
        SENSITIVE_HINTS.any { segmentMatch(pkg, it) }
    fun isVideoPkg(pkg: String): Boolean =
        VIDEO_HINTS.any { segmentMatch(pkg, it) }

    // ApplicationInfo categories: GAME=0, AUDIO=1, VIDEO=2,
    // IMAGE=3, SOCIAL=4, NEWS=5, MAPS=6, PRODUCTIVITY=7.
    fun classify(s: SenseSnapshot): SenseResult {
        // S3 vetoes first: never surface, whatever else matches.
        if (s.lockScreen) {
            return SenseResult(SenseContext.LOCKSCREEN,
                SenseTrust.S3, 100, 100)
        }
        val sensitivePkg = isSensitivePkg(s.packageName)
        // Hierarchy vetoes, strongest first: lockscreen >
        // sensitive-blank (S3, never surface) > calculator /
        // dialer (never dim or peek) > PiP. A blank bank
        // screen in PiP is still private first.
        if (sensitivePkg && s.nodeCount <= 2 &&
            !s.otpFieldAnchor
        ) {
            return SenseResult(SenseContext.SENSITIVE,
                SenseTrust.S3, 90, 90)
        }
        if (isCalculator(s.packageName)) {
            return SenseResult(SenseContext.CALCULATOR,
                SenseTrust.S0, 95, 95)
        }
        if (isDialer(s.packageName)) {
            return SenseResult(SenseContext.DIALER,
                SenseTrust.S0, 95, 95)
        }
        // PiP is a definitive window mode (S0): no margin vote.
        if (s.pipActive) {
            return SenseResult(SenseContext.PIP,
                SenseTrust.S0, 100, 100)
        }

        val scores = mutableMapOf<SenseContext, Int>()
        fun add(c: SenseContext, v: Int) {
            scores[c] = maxOf(scores[c] ?: 0, v)
        }
        // S1 anchored.
        if (s.otpFieldAnchor && s.imeVisible) {
            add(SenseContext.OTP_ENTRY, 92)
        } else if (s.otpFieldAnchor) {
            add(SenseContext.OTP_ENTRY, 70)
        }
        if (s.passwordField) add(SenseContext.SENSITIVE, 88)
        if (sensitivePkg) add(SenseContext.SENSITIVE, 80)
        if (s.videoSurface && isVideoPkg(s.packageName)) {
            add(SenseContext.VIDEO, 98)
        } else if (s.videoSurface && s.appCategory == 2) {
            add(SenseContext.VIDEO, 78)
        } else if (s.videoSurface) {
            add(SenseContext.VIDEO, 55)
        }
        if (s.appCategory == 0) add(SenseContext.GAME, 92)
        if (s.imeVisible && s.focusedEditable &&
            !s.otpFieldAnchor && !s.passwordField
        ) {
            add(SenseContext.TYPING, 72)
        }
        // S0 deterministic.
        if (s.pipActive) add(SenseContext.PIP, 96)
        if (s.mediaPlaying) add(SenseContext.MEDIA, 84)
        if (s.fullscreen) add(SenseContext.FULLSCREEN, 70)

        val ranked = scores.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull()
            ?: return SenseResult(SenseContext.GENERIC,
                SenseTrust.S2, 0, 0)
        val runner = ranked.getOrNull(1)?.value ?: 0
        val margin = top.value - runner
        if (margin < MARGIN) {
            // Hierarchy fix: a strong anchor must not abstain
            // just because a related context also scored
            // (OTP field inside a bank app: 92 vs 80; password
            // in a bank app: 88 vs 80). Same family or a very
            // strong top score wins by hierarchy order.
            val runnerCtx = ranked.getOrNull(1)?.key
            val family = setOf(
                SenseContext.OTP_ENTRY, SenseContext.SENSITIVE
            )
            val hierarchyWin = top.value >= 88 &&
                (top.key in family && runnerCtx in family ||
                    top.key == SenseContext.GAME ||
                    top.key == SenseContext.VIDEO)
            if (!hierarchyWin) {
                // Ambiguous: abstain. S2 never surfaces.
                return SenseResult(SenseContext.GENERIC,
                    SenseTrust.S2, top.value, margin)
            }
        }
        val trust = when (top.key) {
            SenseContext.PIP, SenseContext.MEDIA,
            SenseContext.FULLSCREEN -> SenseTrust.S0
            else -> SenseTrust.S1
        }
        return SenseResult(top.key, trust, top.value, margin)
    }

    /** Effects allowed per result. Pure; UI applies them. */
    data class Effects(
        val dim: Boolean = false,
        val peekOtp: Boolean = false,
        val reorder: Boolean = false,
        val pillGlyph: Glyph? = null,
        /** Label shown with the first peek so it explains
         *  itself; later peeks are glyph-only. */
        val peekLabel: String? = null
    )

    fun effects(r: SenseResult): Effects = when {
        r.trust == SenseTrust.S3 -> Effects(dim = true)
        r.abstained -> Effects()
        else -> when (r.context) {
            SenseContext.OTP_ENTRY -> Effects(
                peekOtp = true, pillGlyph = Glyph.LOCK,
                peekLabel = "Code screen")
            SenseContext.SENSITIVE -> Effects(
                dim = true, pillGlyph = Glyph.LOCK)
            SenseContext.VIDEO, SenseContext.FULLSCREEN ->
                Effects(dim = true, reorder = true,
                    pillGlyph = Glyph.PLAY)
            SenseContext.GAME -> Effects(
                dim = true, reorder = true, pillGlyph = Glyph.TROPHY)
            SenseContext.TYPING -> Effects(
                reorder = true, pillGlyph = Glyph.NOTE)
            SenseContext.MEDIA -> Effects(
                reorder = true, pillGlyph = Glyph.MUSIC)
            SenseContext.PIP -> Effects(pillGlyph = Glyph.PLAY_SMALL)
            SenseContext.CALCULATOR -> Effects(
                reorder = true, pillGlyph = Glyph.TUNE)
            SenseContext.DIALER -> Effects(pillGlyph = Glyph.CALL)
            else -> Effects()
        }
    }

    /** Toolbox promotion per context (reorder only, S2-safe). */
    fun promotedTools(context: SenseContext): List<String> =
        when (context) {
            SenseContext.TYPING -> listOf("pin_note", "countdown")
            SenseContext.VIDEO, SenseContext.MEDIA ->
                listOf("volume", "brightness", "dnd")
            SenseContext.GAME -> listOf("dnd", "brightness")
            SenseContext.CALCULATOR -> listOf("pin_note")
            SenseContext.OTP_ENTRY -> listOf("my_qr")
            else -> emptyList()
        }

    fun reorder(tools: List<String>, context: SenseContext): List<String> {
        val promoted = promotedTools(context)
            .filter { it in tools }
        if (promoted.isEmpty()) return tools
        return promoted + tools.filter { it !in promoted }
    }
}

/**
 * Dwell / hysteresis / cooldown / suppression state machine.
 * A context must dwell [ScreenSenseLogic.DWELL_MS] before
 * dimming; OTP peek fires once per cooldown; user dismissal
 * suppresses peeks for [ScreenSenseLogic.SUPPRESS_MS].
 */
class ScreenSenseState {
    var current: SenseResult = SenseResult(
        SenseContext.GENERIC, SenseTrust.S2, 0, 0)
        private set
    private var candidate: SenseContext? = null
    private var candidateSinceMs: Long = 0L
    private var lastPeekMs: Long = -ScreenSenseLogic.PEEK_COOLDOWN_MS
    private var suppressedUntilMs: Long = 0L
    private var peekedForEntry: Boolean = false
    private var genericSinceMs: Long = -1L
    private var firstPeekShown: Boolean = false

    /** Stale contexts decay to GENERIC: if only generic
     *  screens are seen for a while, dim/peek/glyph clear
     *  instead of sticking forever. */
    fun decay(nowMs: Long): Applied {
        if (genericSinceMs >= 0L &&
            nowMs - genericSinceMs >= DECAY_MS &&
            current.context != SenseContext.GENERIC
        ) {
            current = SenseResult(
                SenseContext.GENERIC, SenseTrust.S2, 0, 0)
            candidate = null
            peekedForEntry = false
        }
        return Applied(current, ScreenSenseLogic.effects(current))
    }

    companion object { const val DECAY_MS = 3_000L }

    data class Applied(
        val result: SenseResult,
        val effects: ScreenSenseLogic.Effects
    )

    fun onResult(r: SenseResult, nowMs: Long): Applied {
        if (r.context == SenseContext.GENERIC) {
            if (genericSinceMs < 0L) genericSinceMs = nowMs
            val decayed = decay(nowMs)
            if (decayed.result.context == SenseContext.GENERIC &&
                current.context == SenseContext.GENERIC
            ) return decayed
            // Not yet decayed: keep previous effects briefly
            // (hysteresis), then decay clears them.
            if (current.context != SenseContext.GENERIC) {
                return Applied(current,
                    ScreenSenseLogic.effects(current))
            }
        } else {
            genericSinceMs = -1L
        }
        if (r.context != current.context) {
            if (candidate != r.context) {
                candidate = r.context
                candidateSinceMs = nowMs
            }
            val dwellNeeded = when (r.trust) {
                SenseTrust.S0, SenseTrust.S3 -> 0L
                else -> ScreenSenseLogic.DWELL_MS
            }
            if (nowMs - candidateSinceMs >= dwellNeeded) {
                current = r
                candidate = null
                if (r.context != SenseContext.OTP_ENTRY) {
                    peekedForEntry = false
                }
            } else {
                // Not yet dwelled: keep previous effects.
                return Applied(current,
                    ScreenSenseLogic.effects(current))
            }
        } else {
            current = r
            candidate = null
        }
        var fx = ScreenSenseLogic.effects(current)
        if (fx.peekOtp) {
            val allowed = !peekedForEntry &&
                nowMs - lastPeekMs >=
                ScreenSenseLogic.PEEK_COOLDOWN_MS &&
                nowMs >= suppressedUntilMs
            if (allowed) {
                peekedForEntry = true
                lastPeekMs = nowMs
                // First peek is labelled; later peeks are
                // glyph-only so it never nags.
                if (firstPeekShown) {
                    fx = fx.copy(peekLabel = null)
                } else {
                    firstPeekShown = true
                }
            } else {
                fx = fx.copy(peekOtp = false, peekLabel = null)
            }
        }
        return Applied(current, fx)
    }

    /** User dismissed a peek: suppress for a while. */
    fun suppress(nowMs: Long) {
        suppressedUntilMs = nowMs + ScreenSenseLogic.SUPPRESS_MS
    }
}

/**
 * Structure-only collector. Reads class/id/flags/input-type
 * and bounds; content is never touched (static-scan tested).
 * Budget: <=300 nodes, off-main, coalesced.
 */
object ScreenSenseCollector {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "screen-sense").apply { isDaemon = true }
    }
    private val inFlight = AtomicBoolean(false)
    private val pending = AtomicBoolean(false)

    fun requestScan(
        rootProvider: () -> AccessibilityNodeInfo?,
        snapshotExtras: () -> SenseSnapshot,
        onSnapshot: (SenseSnapshot) -> Unit
    ) {
        if (!inFlight.compareAndSet(false, true)) {
            pending.set(true) // coalesce: one follow-up scan
            return
        }
        executor.execute {
            try {
                val snap = scan(rootProvider, snapshotExtras)
                if (snap != null) onSnapshot(snap)
            } catch (t: Throwable) {
                // Structure-only diag: class name, no content.
                DiagLog.log(DiagLog.A11Y,
                    "screenSense scan failed ${t.javaClass.simpleName}")
            } finally {
                inFlight.set(false)
                if (pending.getAndSet(false)) {
                    requestScan(rootProvider, snapshotExtras, onSnapshot)
                }
            }
        }
    }

    internal fun scan(
        rootProvider: () -> AccessibilityNodeInfo?,
        extras: () -> SenseSnapshot
    ): SenseSnapshot? {
        val root = rootProvider() ?: return extras()
        var nodes = 0
        var editables = 0
        var password = false
        var otpAnchor = false
        var focusedEditable = false
        var videoSurface = false
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty() &&
            nodes < ScreenSenseLogic.MAX_NODES
        ) {
            val node = stack.removeLast()
            nodes++
            val cls = node.className?.toString() ?: ""
            val viewId = node.viewIdResourceName ?: ""
            if (node.isPassword) password = true
            if (node.isEditable) {
                editables++
                if (node.isFocused) focusedEditable = true
                val idLower = viewId.lowercase()
                val numeric = node.inputType and
                    android.text.InputType.TYPE_CLASS_NUMBER != 0
                if (numeric && (idLower.contains("otp") ||
                        idLower.contains("pin") ||
                        idLower.contains("code"))
                ) {
                    otpAnchor = true
                }
            }
            if (cls.contains("SurfaceView") ||
                cls.contains("TextureView") ||
                cls.contains("VideoView")
            ) {
                // Big surface only (bounds structure).
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.width() > 400 && bounds.height() > 200) {
                    videoSurface = true
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.add(it) }
            }
        }
        val base = extras()
        return base.copy(
            nodeCount = nodes,
            editableCount = editables,
            passwordField = password || base.passwordField,
            otpFieldAnchor = otpAnchor,
            focusedEditable = focusedEditable,
            videoSurface = videoSurface || base.videoSurface
        )
    }
}

/** Hub: latest applied context/effects for UI consumers. */
object ScreenSenseHub {
    private val state = ScreenSenseState()
    private val _applied = MutableStateFlow(
        ScreenSenseState.Applied(
            SenseResult(SenseContext.GENERIC, SenseTrust.S2, 0, 0),
            ScreenSenseLogic.Effects()
        )
    )
    val applied: StateFlow<ScreenSenseState.Applied> = _applied
    @Volatile var lastScanMs: Long = 0L

    fun onSnapshot(snap: SenseSnapshot, nowMs: Long) {
        val result = ScreenSenseLogic.classify(snap)
        val applied = state.onResult(result, nowMs)
        _applied.value = applied
        // Structure-only diag: context/trust/counts, no content.
        DiagLog.log(DiagLog.A11Y,
            "screenSense ctx=${applied.result.context} " +
                "trust=${applied.result.trust} " +
                "margin=${applied.result.margin} " +
                "nodes=${snap.nodeCount} dim=${applied.effects.dim}")
    }

    /** "Right now" status in simple English. Decays stale
     *  contexts to normal instead of sticking. */
    fun plainStatus(): String {
        val decayed = state.decay(System.currentTimeMillis())
        if (decayed.result.context !=
            _applied.value.result.context
        ) {
            _applied.value = decayed
        }
        return SenseCopy.status(_applied.value.result.context)
    }

    fun currentContext(): SenseContext =
        _applied.value.result.context

    fun suppressPeek() =
        state.suppress(System.currentTimeMillis())
}
