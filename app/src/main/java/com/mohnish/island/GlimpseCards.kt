package com.mohnish.island

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------------------
// v4.2.26 OTP glimpse + payment success + Live Updates UI/hub.
// Privacy: the OTP code lives ONLY in GlimpseHub process memory
// — never disk, prefs, logs, card extras or SeenStore.
// Amounts likewise display-only. Diag lines carry shape only.
// ---------------------------------------------------------------------------

object GlimpseHub {
    private val handler = Handler(Looper.getMainLooper())
    private var otpCode: String? = null
    private var otpCardId: String? = null
    private val otpTimers = mutableListOf<Runnable>()
    private var paymentTimers = mutableListOf<Runnable>()
    private var lastCelebrationAtMs = 0L
    // v4.2.27 dedupe: hash + time only, never the code itself
    // beyond the live card's in-memory copy above.
    private var lastOtpHash: Int? = null
    private var lastOtpAtMs = 0L
    private var lastRealOtpAtMs = 0L
    private val paymentDedupe = LinkedHashMap<String, Long>()
    // v4.2.41 invisible fallback hold.
    private var pendingFallback: Runnable? = null
    @Volatile var pendingFallbackCardId: String? = null
        private set

    const val OTP_EXPANDED_MS = 25_000L
    const val OTP_PILL_MS = 90_000L
    const val OTP_UNDO_MS = 3_000L
    const val PAYMENT_HOLD_MS = 3_500L
    const val PAYMENT_PILL_MS = 1_200L

    private fun tick(context: Context, double: Boolean = false) {
        if (!Prefs.hapticEnabled) return
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)
                    ?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            if (double) {
                vibrator?.vibrate(
                    VibrationEffect.createWaveform(
                        longArrayOf(0, 18, 70, 18),
                        intArrayOf(0, 140, 0, 140), -1
                    )
                )
            } else {
                vibrator?.vibrate(
                    VibrationEffect.createOneShot(
                        18, 120
                    )
                )
            }
        } catch (e: Exception) { /* ignore */ }
    }

    private fun clearOtpTimers() {
        otpTimers.forEach { handler.removeCallbacks(it) }
        otpTimers.clear()
    }

    private fun scheduleOtp(
        delayMs: Long, action: () -> Unit
    ) {
        val r = Runnable {
            // Card swipe-dismissed meanwhile: drop the code.
            val id = otpCardId
            if (id == null || IslandState.state.value.cards
                    .none { it.id == id }
            ) {
                otpCode = null
                otpCardId = null
                return@Runnable
            }
            action()
        }
        otpTimers += r
        handler.postDelayed(r, delayMs)
    }

    /** New OTP replaces old; timers per design §1d. */
    /** Hold fallback invisibly; [publishFallback] runs only
     *  if no real code arrived within [holdMs]. */
    fun holdFallback(
        cardId: String, holdMs: Long, publishFallback: () -> Unit
    ): Boolean {
        if (pendingFallbackCardId != null) return false
        pendingFallbackCardId = cardId
        val r = Runnable {
            pendingFallback = null
            pendingFallbackCardId = null
            if (!realOtpCardShowing()) publishFallback()
        }
        pendingFallback = r
        handler.postDelayed(r, holdMs)
        return true
    }

    fun cancelPendingFallback() {
        pendingFallback?.let { handler.removeCallbacks(it) }
        pendingFallback = null
        pendingFallbackCardId = null
    }

    fun onOtpPublished(
        context: Context, card: CardData, code: String,
        expandedMode: Boolean
    ) {
        // Real code first: pending fallback never renders.
        if (code.isNotEmpty()) cancelPendingFallback()
        clearOtpTimers()
        // Never stack two OTP cards.
        IslandState.state.value.cards
            .filter { it.type == CardType.OTP && it.id != card.id }
            .forEach { IslandState.removeCardNow(it.id) }
        otpCode = code
        otpCardId = card.id
        if (code.isNotEmpty()) {
            lastOtpHash = OtpDedupeLogic.hashOf(code)
            lastOtpAtMs = SystemClock.elapsedRealtime()
            lastRealOtpAtMs = lastOtpAtMs
        }
        tick(context)
        if (expandedMode) {
            scheduleOtp(OTP_EXPANDED_MS) {
                if (IslandState.state.value.currentCardId == card.id &&
                    IslandState.state.value.expanded
                ) {
                    IslandState.setExpanded(false)
                }
            }
        }
        scheduleOtp(OTP_PILL_MS) {
            IslandState.removeCard(card.id)
            otpCode = null
            otpCardId = null
        }
    }

    fun otpCodeFor(cardId: String): String? =
        if (otpCardId == cardId) otpCode else null

    /** Same code already shown via another route (SMS/notification). */
    fun isDuplicateOtp(code: String): Boolean =
        OtpDedupeLogic.isDuplicate(
            lastOtpHash, lastOtpAtMs, code,
            SystemClock.elapsedRealtime()
        )

    /** A real (non-redacted) OTP card is actually showing. */
    fun realOtpCardShowing(): Boolean =
        IslandState.state.value.cards.any {
            it.type == CardType.OTP &&
                it.extra["redacted"] != "true" && !it.isPreview &&
                !otpCode.isNullOrEmpty() && otpCardId == it.id
        }

    /** v4.2.28: same code is swallowed ONLY while its real
     *  card is showing; a fallback gets upgraded and a
     *  dismissed/copied card re-shows on a new arrival. */
    fun shouldSwallowDuplicate(code: String): Boolean =
        OtpDedupeLogic.shouldSwallowDuplicate(
            isDuplicateOtp(code), realOtpCardShowing()
        )

    /** v4.2.28 cross-app suppression: a redacted twin after
     *  the real card was copied/dismissed must not resurrect
     *  as a fallback (owner diag 15:14:13/48 Truecaller). */
    fun shouldSuppressRedacted(
        pkg: String, smsRouteOn: Boolean
    ): Boolean = OtpDedupeLogic.shouldSuppressRedacted(
        pkg, smsRouteOn, lastRealOtpAtMs,
        SystemClock.elapsedRealtime()
    )

    /** Back-compat name: recent real OTP handled (showing or
     *  already copied/dismissed). */
    fun hasRecentRealOtp(): Boolean =
        lastRealOtpAtMs > 0L &&
            SystemClock.elapsedRealtime() - lastRealOtpAtMs in
            0..OtpDedupeLogic.REDACTED_SUPPRESS_MS

    /** Redacted fallback published (no code known yet). Same
     *  timers as a real OTP; a Shizuku/SMS upgrade replaces it. */
    fun onRedactedOtpPublished(
        context: Context, card: CardData, expandedMode: Boolean
    ) = onOtpPublished(context, card, "", expandedMode)

    /** Preview seeding (sample code, preview card only). Cleared
     *  by Previews on auto-close / clear-all. */
    fun seedPreviewOtp(cardId: String, code: String) {
        clearOtpTimers()
        IslandState.state.value.cards
            .filter { it.type == CardType.OTP && it.id != cardId }
            .forEach { IslandState.removeCardNow(it.id) }
        otpCode = code
        otpCardId = cardId
    }

    fun clearPreviewOtp(cardId: String) {
        if (otpCardId == cardId) {
            otpCode = null
            otpCardId = null
            clearOtpTimers()
        }
    }

    /** After the notification's own Copy action fired. */
    fun removeOtpCardSoon(cardId: String) {
        clearOtpTimers()
        val r = Runnable {
            IslandState.removeCard(cardId)
            if (otpCardId == cardId) {
                otpCode = null
                otpCardId = null
            }
        }
        otpTimers += r
        handler.postDelayed(r, 900L)
    }

    /** Copy bare digits + 60s auto-clear + dismiss.
     *  v4.2.29: no IS_SENSITIVE flag — it masked the clip as
     *  dots and keyboards hid the paste suggestion (owner
     *  video). Paste must show/work; auto-clear remains. */
    fun copyOtp(context: Context, cardId: String): Boolean {
        val code = otpCodeFor(cardId)
            ?.let { OtpLogic.clipText(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: return false
        val cm = context.getSystemService(ClipboardManager::class.java)
            ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("OTP", code))
        tick(context)
        // Auto-clear after 60s only if clipboard still holds ours.
        handler.postDelayed({
            try {
                val current = cm.primaryClip
                    ?.getItemAt(0)?.text?.toString()
                if (current == code) {
                    if (Build.VERSION.SDK_INT >= 28) {
                        cm.clearPrimaryClip()
                    } else {
                        cm.setPrimaryClip(
                            ClipData.newPlainText("", "")
                        )
                    }
                }
            } catch (e: Exception) { /* ignore */ }
        }, 60_000L)
        clearOtpTimers()
        val r = Runnable {
            IslandState.removeCard(cardId)
            if (otpCardId == cardId) {
                otpCode = null
                otpCardId = null
            }
        }
        otpTimers += r
        handler.postDelayed(r, 900L)
        DiagLog.log(DiagLog.NOTIF, "branch=otp copied")
        return true
    }

    /** ✕ dismiss-only (we cannot delete the SMS — honest glyph):
     *  collapse to Deleted · Undo pill for 3s, then cancel the
     *  notification and purge the code. */
    fun dismissOtpWithUndo(card: CardData) {
        clearOtpTimers()
        IslandState.upsertCard(
            card.copy(
                extra = card.extra + ("undo" to "true"),
                updatedAt = System.currentTimeMillis()
            ), stealIfNew = false
        )
        IslandState.bringToTopId(card.id)
        IslandState.setExpanded(false)
        scheduleOtp(OTP_UNDO_MS) {
            card.extra["sbnKey"]?.let {
                GravlNotificationListenerService.cancelNotification(it)
            }
            IslandState.removeCard(card.id)
            otpCode = null
            otpCardId = null
        }
    }

    fun undoOtpDismiss(context: Context, card: CardData) {
        clearOtpTimers()
        val restored = card.copy(
            extra = card.extra + ("undo" to "false"),
            updatedAt = System.currentTimeMillis()
        )
        IslandState.upsertCard(restored, stealIfNew = false)
        IslandState.bringToTopId(card.id)
        IslandState.setExpanded(true)
        // Interaction resets the timers (design §1d).
        scheduleOtp(OTP_EXPANDED_MS) {
            if (IslandState.state.value.currentCardId == card.id &&
                IslandState.state.value.expanded
            ) IslandState.setExpanded(false)
        }
        scheduleOtp(OTP_PILL_MS) {
            IslandState.removeCard(card.id)
            otpCode = null
            otpCardId = null
        }
        DiagLog.log(DiagLog.NOTIF, "branch=otp undo")
    }

    /**
     * Shared cross-route dedupe (v4.2.30): amount+payee key,
     * ~10min window, in memory only. The a11y instant route
     * fires first; the twin notification/SMS minutes later
     * (bank delay) must not re-celebrate, whichever pkg it
     * arrives from. [forceNewSession] is the a11y session
     * re-arm: a genuine repeat payment (success screen seen
     * again after absence) celebrates even inside the window.
     * Returns true = celebrate, false = inside celebration
     * cooldown (card only), null = duplicate, drop entirely.
     */
    fun paymentGate(
        dedupeKey: String,
        forceNewSession: Boolean = false,
        windowMs: Long = 600_000L
    ): Boolean? {
        val now = SystemClock.elapsedRealtime()
        val iter = paymentDedupe.entries.iterator()
        while (iter.hasNext()) {
            if (now - iter.next().value > 600_000L) iter.remove()
        }
        val seenAt = paymentDedupe[dedupeKey]
        if (!forceNewSession && seenAt != null &&
            now - seenAt in 0..windowMs
        ) return null
        paymentDedupe[dedupeKey] = now
        val celebrate = forceNewSession ||
            now - lastCelebrationAtMs >= 10_000L ||
            lastCelebrationAtMs == 0L
        if (celebrate) lastCelebrationAtMs = now
        return celebrate
    }

    fun onPaymentPublished(context: Context, card: CardData) {
        paymentTimers.forEach { handler.removeCallbacks(it) }
        paymentTimers = mutableListOf()
        IslandState.state.value.cards
            .filter { it.type == CardType.PAYMENT && it.id != card.id }
            .forEach { IslandState.removeCardNow(it.id) }
        if (card.extra["celebrate"] == "true") tick(context, double = true)
        val collapse = Runnable {
            if (IslandState.state.value.cards.any { it.id == card.id } &&
                IslandState.state.value.currentCardId == card.id &&
                IslandState.state.value.expanded
            ) IslandState.setExpanded(false)
        }
        val dismiss = Runnable {
            IslandState.removeCard(card.id)
        }
        paymentTimers += collapse
        paymentTimers += dismiss
        handler.postDelayed(collapse, PAYMENT_HOLD_MS)
        handler.postDelayed(dismiss, PAYMENT_HOLD_MS + PAYMENT_PILL_MS)
    }
}

private val OtpAmber = Color(0xFFFFB040)
private val OtpAmberDeep = Color(0xFFFF8A00)
private val OtpGradient = Brush.linearGradient(
    listOf(Color(0xFFFFC46B), OtpAmberDeep)
)
private val CopiedGradient = Brush.linearGradient(
    listOf(Color(0xFF5BE584), Color(0xFF1DB954))
)
private val PaymentGreen = Color(0xFF30D158)
private val GlimpseMuted = Color(0xFF9AA3B2)

private fun isLocked(context: Context): Boolean = try {
    context.getSystemService(KeyguardManager::class.java)
        ?.isKeyguardLocked == true
} catch (e: Exception) { false }

@Composable
private fun glimpseText(
    size: Float, weight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.White, tabular: Boolean = false,
    spacing: Float = 0f
): TextStyle {
    val resolved = LocalAlertColours.current
    return TextStyle(
        fontFamily = IslandFont, fontSize = size.sp,
        fontWeight = weight,
        color = if (resolved != null) {
            color.dimForPureBlack(resolved)
        } else color,
        fontFeatureSettings = if (tabular) "tnum" else null,
        letterSpacing = spacing.sp
    )
}

@Composable
private fun KeyGlyph(color: Color, sizeDp: Float = 15f) {
    Canvas(Modifier.size(sizeDp.dp)) {
        val stroke = 1.8.dp.toPx()
        val r = size.minDimension * 0.26f
        val centre = Offset(r + stroke, size.height / 2f)
        drawCircle(color, r, centre, style = Stroke(stroke))
        drawLine(
            color, Offset(centre.x + r * 0.7f, centre.y),
            Offset(size.width - stroke / 2, centre.y),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        drawLine(
            color,
            Offset(size.width - stroke * 1.6f, centre.y),
            Offset(size.width - stroke * 1.6f, centre.y + r * 0.85f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
        drawLine(
            color,
            Offset(size.width - stroke * 3.4f, centre.y),
            Offset(size.width - stroke * 3.4f, centre.y + r * 0.6f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
    }
}

@Composable
private fun CopyGlyph(color: Color, sizeDp: Float = 18f) {
    Canvas(Modifier.size(sizeDp.dp)) {
        val stroke = 1.8.dp.toPx()
        val w = size.width * 0.62f
        val h = size.height * 0.62f
        drawRoundRect(
            color,
            topLeft = Offset(size.width - w - stroke, stroke),
            size = Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                3.dp.toPx(), 3.dp.toPx()
            ),
            style = Stroke(stroke)
        )
        drawRoundRect(
            color,
            topLeft = Offset(stroke, size.height - h - stroke),
            size = Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                3.dp.toPx(), 3.dp.toPx()
            ),
            style = Stroke(stroke)
        )
    }
}

/** Expiry arc around a disc; fraction remaining of the pill life. */
@Composable
private fun ExpiryArc(card: CardData, sizeDp: Float) {
    val arrived = card.extra["arrivedElapsedMs"]?.toLongOrNull()
        ?: SystemClock.elapsedRealtime()
    // Phase-deferred: one linear Animatable for the whole
    // remaining life, read only in draw phase. The old
    // 500ms tick + animateFloatAsState recomposed this arc
    // on nearly every frame for the pill's whole life.
    val frac = remember(card.id) { Animatable(1f) }
    LaunchedEffect(card.id, arrived) {
        val elapsedMs = SystemClock.elapsedRealtime() - arrived
        val remainingMs = (GlimpseHub.OTP_PILL_MS - elapsedMs)
            .coerceAtLeast(0L)
        frac.snapTo(
            (remainingMs.toFloat() / GlimpseHub.OTP_PILL_MS)
                .coerceIn(0f, 1f)
        )
        if (remainingMs > 0L) {
            frac.animateTo(
                0f,
                tween(
                    remainingMs.toInt(),
                    easing = androidx.compose.animation.core
                        .LinearEasing
                )
            )
        }
    }
    Canvas(Modifier.size(sizeDp.dp)) {
        val stroke = 2.dp.toPx()
        drawArc(
            OtpAmber, -90f, 360f * frac.value, false,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round)
        )
    }
}

// ---------------- Pills (uniform 136x41, slots match IslandPill) ----

@Composable
fun OtpPill(card: CardData, entrance: Animatable<Float, *>?) {
    val context = LocalContext.current
    val locked = isLocked(context)
    if (card.extra["undo"] == "true") {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            KeyGlyph(GlimpseMuted, 15f)
        }
        Box(
            Modifier.width(72.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Row {
                Text("Deleted · ", style = glimpseText(13f))
                Text(
                    "Undo",
                    style = glimpseText(13f, color = OtpAmber)
                )
            }
        }
        return
    }
    Box(
        Modifier.size(28.dp).then(
            entrance?.let { Modifier.pillIconEntrance(it) }
                ?: Modifier
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            OtpAmber.copy(alpha = 0.32f),
                            OtpAmberDeep.copy(alpha = 0.10f)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) { KeyGlyph(OtpAmber, 15f) }
        ExpiryArc(card, 30f)
    }
    val code = GlimpseHub.otpCodeFor(card.id) ?: ""
    // Digits stagger-pop in (24ms apart), like the card.
    // Animatable clock read in layer phase only: digit
    // frames never recompose the pill.
    val digitElapsed = remember(card.id, code) {
        Animatable(0f)
    }
    LaunchedEffect(card.id, code) {
        digitElapsed.snapTo(0f)
        digitElapsed.animateTo(
            600f,
            tween(600, easing =
                androidx.compose.animation.core.LinearEasing)
        )
    }
    Box(
        Modifier.width(64.dp).then(
            entrance?.let { Modifier.pillTextEntrance(it) }
                ?: Modifier
        ),
        contentAlignment = Alignment.CenterEnd
    ) {
      if (locked || code.isEmpty()) {
        Text(
            "OTP",
            style = glimpseText(
                OtpLogic.pillDigitFontSp(code.length),
                tabular = true,
                spacing = if (code.length >= 7) 0f else 0.5f
            ),
            maxLines = 1, overflow = TextOverflow.Clip
        )
      } else {
        Row {
            OtpLogic.grouped(code).forEachIndexed { i, ch ->
                Text(
                    ch.toString(),
                    style = glimpseText(
                        OtpLogic.pillDigitFontSp(code.length),
                        tabular = true,
                        spacing = if (code.length >= 7) 0f
                        else 0.5f
                    ),
                    maxLines = 1, softWrap = false,
                    modifier = Modifier.graphicsLayer {
                        val t = ((digitElapsed.value - i * 24f) /
                            300f).coerceIn(0f, 1f)
                        alpha = PillMotionLogic.easeOutQuint(t)
                        translationY = (1f -
                            PillMotionLogic.easeOutQuint(t)) *
                            6.dp.toPx()
                        val sc = 0.80f + 0.20f *
                            PillMotionLogic.easeOutBackMild(t)
                        scaleX = sc; scaleY = sc
                    }
                )
            }
        }
      }
    }
}

@Composable
fun PaymentPill(card: CardData, entrance: Animatable<Float, *>?) {
    val context = LocalContext.current
    val locked = isLocked(context)
    Box(
        Modifier.size(28.dp).then(
            entrance?.let { Modifier.pillIconEntrance(it) }
                ?: Modifier
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape)
                .background(PaymentGreen.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            AnimatedGlyphIcon(
                Glyph.CHECK, PaymentGreen, 14.dp,
                animateIn = true
            )
        }
    }
    Box(
        Modifier.width(64.dp).then(
            entrance?.let { Modifier.pillTextEntrance(it) }
                ?: Modifier
        ),
        contentAlignment = Alignment.CenterEnd
    ) {
      ValuePop(card.extra["amountText"] ?: "") {
        Text(
            if (locked) "Paid"
            else card.extra["amountText"]?.ifBlank { "Paid" } ?: "Paid",
            style = glimpseText(14f, tabular = true),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
      }
    }
}

@Composable
fun LiveUpdatePill(card: CardData, entrance: Animatable<Float, *>?) {
    Box(
        Modifier.size(28.dp).then(
            entrance?.let { Modifier.pillIconEntrance(it) }
                ?: Modifier
        ),
        contentAlignment = Alignment.Center
    ) {
        if (card.artBitmap != null) {
            Image(
                card.artBitmap.asImageBitmap(), null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(26.dp).clip(CircleShape)
            )
        } else if (card.iconBitmap != null) {
            Image(
                card.iconBitmap.asImageBitmap(), null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(28.dp).clip(CircleShape)
            )
        } else {
            GlyphIcon(Glyph.CLOCK, Color.White, 18.dp)
        }
    }
    val chip = card.extra["shortCritical"]?.ifBlank { null }
        ?: card.subtitle.ifBlank { card.title }
    Box(
        Modifier.width(64.dp).then(
            entrance?.let { Modifier.pillTextEntrance(it) }
                ?: Modifier
        ),
        contentAlignment = Alignment.CenterEnd
    ) {
        ValuePop(chip) {
            Text(
                chip, style = glimpseText(13f, tabular = true),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ---------------- OTP card ----------------

@Composable
fun OtpCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val locked = isLocked(context)
    val code = GlimpseHub.otpCodeFor(card.id) ?: ""
    var copied by remember(card.id, card.updatedAt) {
        mutableStateOf(false)
    }
    // Digit stagger clock (28ms apart, pop spring feel).
    // Animatable read in layer phase only: the old
    // withFrameMillis state recomposed the whole OTP card
    // every frame for 700ms.
    val elapsed = remember(card.id, code) { Animatable(0f) }
    LaunchedEffect(card.id, code) {
        elapsed.snapTo(0f)
        elapsed.animateTo(
            700f,
            tween(700, easing =
                androidx.compose.animation.core.LinearEasing)
        )
    }
    val redacted = card.extra["redacted"] == "true" && code.isEmpty()
    // v4.2.28: same matcher as listener (label OR icon name).
    val copyAction = card.actions.firstOrNull {
        it.pendingIntent != null &&
            (it.label.contains("copy", ignoreCase = true) ||
                it.iconName.contains("copy", ignoreCase = true))
    }
    val arrived = card.extra["arrivedElapsedMs"]?.toLongOrNull() ?: 0L
    val ageMin = if (arrived > 0) {
        ((SystemClock.elapsedRealtime() - arrived) / 60_000L).toInt()
    } else 0
    CardShell(card, condensed) {
        // Soft glow (off in pure black; accent-tinted
        // under an accent/Material You choice).
        val otpResolved = LocalAlertColours.current
        if (otpResolved?.pureBlack != true)
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        (otpResolved?.accent ?: OtpAmber)
                            .copy(alpha = 0.13f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.18f, size.height),
                    radius = size.width * 0.55f
                ),
                radius = size.width * 0.55f,
                center = Offset(size.width * 0.18f, size.height)
            )
        }
        Column(
            Modifier.fillMaxSize()
                .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (card.iconBitmap != null) {
                        Image(
                            card.iconBitmap.asImageBitmap(), null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .background(OtpAmber.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) { KeyGlyph(OtpAmber, 18f) }
                    }
                    ExpiryArc(card, 40f)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title.ifBlank { card.appName },
                        style = glimpseText(15f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (ageMin <= 0) "OTP · now"
                        else "OTP · ${ageMin}m",
                        style = glimpseText(
                            12f, FontWeight.Medium, GlimpseMuted
                        ),
                        maxLines = 1
                    )
                }
                // Honest ✕: dismiss-only (SMS cannot be deleted
                // without the default-SMS role), Undo restores.
                Box(
                    Modifier.size(44.dp)
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) { GlimpseHub.dismissOtpWithUndo(card) },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape)
                            .background(alertFill(0.10f)),
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(
                            Glyph.CLOSE,
                            Color.White.copy(alpha = 0.75f), 18.dp
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                // Digit block is itself a copy target.
                Row(
                    Modifier.weight(1f).height(48.dp)
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) {
                            if (redacted) {
                                fireContentIntent(
                                    context, card, "otp_redacted_open"
                                )
                            } else if (!locked &&
                                GlimpseHub.copyOtp(context, card.id)
                            ) copied = true
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (redacted) {
                        Text(
                            "OTP received",
                            style = glimpseText(22f, tabular = true)
                        )
                    } else if (locked || code.isEmpty()) {
                        Text(
                            "OTP",
                            style = glimpseText(32f, tabular = true)
                        )
                    } else {
                        var digitIndex = 0
                        OtpLogic.groups(code)
                            .forEachIndexed { gi, group ->
                                if (gi > 0) Spacer(Modifier.width(14.dp))
                                // v4.2.29: intrinsic width — the
                                // underline's fillMaxWidth made the
                                // first group swallow the whole row
                                // and pushed group 2 off-card (only
                                // 2 digits showed). Column now wraps
                                // its digits; underline matches them.
                                Column(
                                    Modifier.width(IntrinsicSize.Max)
                                ) {
                                    Row {
                                        group.forEach { ch ->
                                            val i = digitIndex++
                                            Text(
                                                ch.toString(),
                                                style = glimpseText(
                                                    OtpLogic
                                                        .cardDigitFontSp(
                                                            code.length
                                                        ),
                                                    tabular = true,
                                                    spacing = OtpLogic
                                                        .cardDigitSpacingSp(
                                                            code.length
                                                        )
                                                ),
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .graphicsLayer {
                                                        val t = ((elapsed
                                                            .value -
                                                            i * 28f) /
                                                            320f)
                                                            .coerceIn(
                                                                0f, 1f)
                                                        val pop =
                                                            PillMotionLogic
                                                                .easeOutQuint(t)
                                                        alpha = pop
                                                        translationY =
                                                            (1f - pop) *
                                                                8.dp.toPx()
                                                        val sc = 0.88f +
                                                            0.12f *
                                                            PillMotionLogic
                                                                .easeOutBackMild(t)
                                                        scaleX = sc
                                                        scaleY = sc
                                                    }
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Box(
                                        Modifier.fillMaxWidth()
                                            .height(2.5.dp)
                                            .graphicsLayer {
                                                shadowElevation =
                                                    6.dp.toPx()
                                                shape =
                                                    RoundedCornerShape(2.dp)
                                                clip = false
                                            }
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(
                                                        OtpAmber.copy(
                                                            alpha = if (gi == 0) 1f else 0.55f
                                                        ),
                                                        OtpAmberDeep.copy(
                                                            alpha = if (gi == 0) 0.85f else 0.35f
                                                        )
                                                    )
                                                )
                                            )
                                    )
                                }
                            }
                    }
                }
                Spacer(Modifier.width(12.dp))
                val btnWidth = androidx.compose.animation.core
                    .animateFloatAsState(
                        targetValue = if (copied) 112f else 96f,
                        animationSpec = spring(
                            dampingRatio = 0.72f, stiffness = 420f
                        ),
                        label = "otpCopyWidth"
                    )
                val btnScale = androidx.compose.animation.core
                    .animateFloatAsState(
                        targetValue = if (copied) 1.04f else 1f,
                        animationSpec = spring(
                            dampingRatio = 0.55f, stiffness = 500f
                        ),
                        label = "otpCopyScale"
                    )
                Box(
                    Modifier
                        .layout { measurable, constraints ->
                            // Width state read in layout phase:
                            // spring frames relayout this button
                            // only, never recompose the card.
                            val w = btnWidth.value.dp.roundToPx()
                            val placeable = measurable.measure(
                                constraints.copy(
                                    minWidth = w, maxWidth = w
                                )
                            )
                            layout(placeable.width, placeable.height) {
                                placeable.place(0, 0)
                            }
                        }
                        .height(44.dp)
                        .graphicsLayer {
                            scaleX = btnScale.value
                            scaleY = btnScale.value
                            shadowElevation = 10.dp.toPx()
                            shape = RoundedCornerShape(22.dp)
                            clip = false
                        }
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            if (copied) CopiedGradient else OtpGradient
                        )
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) {
                            if (!copied) {
                                val done = when {
                                    redacted && copyAction != null ->
                                        fireAction(
                                            context, copyAction, card.id
                                        ).also {
                                            if (it) GlimpseHub
                                                .removeOtpCardSoon(card.id)
                                        }
                                    redacted -> fireContentIntent(
                                        context, card, "otp_redacted_open"
                                    )
                                    locked -> false
                                    else -> GlimpseHub.copyOtp(
                                        context, card.id
                                    )
                                }
                                if (done && !(redacted &&
                                        copyAction == null)
                                ) copied = true
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (copied) {
                            GlyphIcon(
                                Glyph.CHECK, Color(0xFF140E04), 18.dp
                            )
                        } else {
                            CopyGlyph(Color(0xFF140E04), 18f)
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(
                            when {
                                copied -> "Copied"
                                redacted && copyAction == null -> "Open"
                                else -> "Copy"
                            },
                            style = glimpseText(
                                15f, color = Color(0xFF140E04)
                            )
                        )
                    }
                }
            }
        }
    }
}

// ---------------- Payment card ----------------

@Composable
fun PaymentCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val locked = isLocked(context)
    val celebrate = card.extra["celebrate"] == "true"
    val reduceMotion = remember {
        try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global
                    .ANIMATOR_DURATION_SCALE, 1f
            ) == 0f
        } catch (e: Exception) { false }
    }
    // Celebration clock as Animatable: confetti/ring read it
    // in draw phase, amount count-up in its own leaf. The
    // old withFrameMillis state recomposed the whole payment
    // card every frame for 1200ms.
    val elapsed = remember(card.id, card.updatedAt) {
        Animatable(if (reduceMotion || !celebrate) 2000f else 0f)
    }
    LaunchedEffect(card.id, card.updatedAt) {
        if (reduceMotion || !celebrate) return@LaunchedEffect
        elapsed.snapTo(0f)
        elapsed.animateTo(
            1200f,
            tween(1200, easing =
                androidx.compose.animation.core.LinearEasing)
        )
    }
    val amountValue = card.extra["amountValue"]?.toDoubleOrNull()
    val amountText = card.extra["amountText"] ?: ""
    val payee = card.extra["payee"] ?: ""
    CardShell(card, condensed) {
        Box(Modifier.fillMaxSize()) {
            // Confetti-lite: 14 particles, once, clipped to
            // card. Guard + clock read in draw phase only.
            val confettiWhite = alertSolidWhite()
            if (celebrate && !reduceMotion) {
                Canvas(Modifier.fillMaxSize()) {
                    val elapsedMs = elapsed.value
                    if (elapsedMs < 300f || elapsedMs > 1000f) {
                        return@Canvas
                    }
                    val centre = Offset(44.dp.toPx(), size.height / 2)
                    val t = (elapsedMs - 300f) / 650f
                    val colours = listOf(
                        PaymentGreen, OtpAmber,
                        confettiWhite.copy(alpha = 0.9f),
                        Color(0xFF5AC8FA)
                    )
                    val seed = card.id.hashCode()
                    for (i in 0 until 14) {
                        val angle = ((seed shr (i % 16)) % 360) *
                            PI / 180.0 + i * 0.45
                        val radius = (34f + 24f * t).dp.toPx()
                        val x = centre.x + (cos(angle) * radius).toFloat()
                        val y = centre.y + (sin(angle) * radius).toFloat() +
                            (10f * t * t).dp.toPx()
                        val alpha = (1f - t).coerceIn(0f, 1f)
                        if (i < 8) {
                            val len = 6.dp.toPx()
                            val rot = angle + t * 0.7
                            drawLine(
                                colours[i % 4].copy(alpha = alpha),
                                Offset(x, y),
                                Offset(
                                    x + (cos(rot) * len).toFloat(),
                                    y + (sin(rot) * len).toFloat()
                                ),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        } else {
                            drawCircle(
                                colours[i % 4].copy(alpha = alpha),
                                1.5.dp.toPx(), Offset(x, y)
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxSize().padding(horizontal = 18.dp)
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { fireContentIntent(context, card, "payment_open") },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Tick ring: draw-on ring, then check lands.
                Box(
                    Modifier.size(52.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.size(52.dp)) {
                        val stroke = 3.dp.toPx()
                        drawCircle(
                            PaymentGreen.copy(alpha = 0.13f),
                            size.minDimension / 2
                        )
                        val ringT = ((elapsed.value - 60f) / 520f)
                            .coerceIn(0f, 1f)
                        val eased = PillMotionLogic
                            .easeOutQuint(ringT)
                        drawArc(
                            PaymentGreen, -90f, 360f * eased, false,
                            topLeft = Offset(stroke / 2, stroke / 2),
                            size = Size(
                                size.width - stroke,
                                size.height - stroke
                            ),
                            style = Stroke(stroke, cap = StrokeCap.Round)
                        )
                        val checkT = PillMotionLogic
                            .easeOutQuint(
                                ((elapsed.value - 240f) / 280f)
                                    .coerceIn(0f, 1f)
                            )
                        if (checkT > 0f) {
                            val w = size.width
                            val h = size.height
                            val p0 = Offset(w * 0.32f, h * 0.52f)
                            val p1 = Offset(w * 0.46f, h * 0.66f)
                            val p2 = Offset(w * 0.70f, h * 0.36f)
                            val path = Path().apply {
                                moveTo(p0.x, p0.y)
                                if (checkT < 0.4f) {
                                    val f = checkT / 0.4f
                                    lineTo(
                                        p0.x + (p1.x - p0.x) * f,
                                        p0.y + (p1.y - p0.y) * f
                                    )
                                } else {
                                    lineTo(p1.x, p1.y)
                                    val f = (checkT - 0.4f) / 0.6f
                                    lineTo(
                                        p1.x + (p2.x - p1.x) * f,
                                        p1.y + (p2.y - p1.y) * f
                                    )
                                }
                            }
                            drawPath(
                                path, PaymentGreen,
                                style = Stroke(
                                    3.5.dp.toPx(), cap = StrokeCap.Round
                                )
                            )
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Paid",
                        style = glimpseText(14f, color = PaymentGreen)
                    )
                    if (!locked && amountText.isNotBlank()) {
                        PaymentAmountText(
                            amountText, amountValue,
                            celebrate, reduceMotion, elapsed
                        )
                    }
                    if (!locked && payee.isNotBlank()) {
                        Text(
                            payee,
                            style = glimpseText(
                                13f, FontWeight.Medium, GlimpseMuted
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (card.iconBitmap != null) {
                    Image(
                        card.iconBitmap.asImageBitmap(), null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(36.dp)
                            .clip(CircleShape)
                            .align(Alignment.Top)
                            .padding(top = 14.dp)
                    )
                }
            }
        }
    }
}

/**
 * Amount count-up leaf: the only composition-phase reader
 * of the celebration clock, so count frames recompose
 * just this text.
 */
@Composable
private fun PaymentAmountText(
    amountText: String,
    amountValue: Double?,
    celebrate: Boolean,
    reduceMotion: Boolean,
    elapsed: Animatable<Float, *>
) {
    val countT = ((elapsed.value - 320f) / 380f)
        .coerceIn(0f, 1f)
    val shown = if (
        PaymentLogic.shouldCountUp(amountValue) &&
        celebrate && !reduceMotion
    ) {
        "₹" + PaymentLogic.formatIndian(
            (amountValue ?: 0.0) *
                PillMotionLogic.easeOutExpo(countT)
        )
    } else amountText
    Text(
        shown,
        style = glimpseText(
            if ((amountValue ?: 0.0) >= 100_000) 24f else 28f,
            FontWeight.Bold, tabular = true
        ),
        maxLines = 1
    )
}

// ---------------- Live Update card ----------------

@Composable
fun LiveUpdateCard(card: CardData, condensed: Boolean) {
    // v4.2.78: India stage updates get the real stage
    // track card, not the generic segment bar.
    if (card.extra["tier"] == "INDIA_STAGE") {
        IndiaStageCard(card, condensed)
        return
    }
    val context = LocalContext.current
    val segments = remember(card.extra["segments"]) {
        LiveUpdateLogic.decodeSegments(card.extra["segments"])
    }
    val points = remember(card.extra["points"]) {
        LiveUpdateLogic.decodePoints(card.extra["points"])
    }
    // Fraction springs between notification updates: segment
    // fill + tracker glide instead of stepping per repost.
    // Fraction state read in layer/draw phase only: glide
    // frames never recompose the card.
    val fraction = androidx.compose.animation.core
        .animateFloatAsState(
            card.progress,
            spring(
                dampingRatio = PillMotion.GLIDE_DAMPING,
                stiffness = PillMotion.RING_GLIDE_STIFFNESS
            ),
            label = "liveUpdateFraction"
        )
    val styled = card.extra["styledByProgress"] == "true"
    val accent = card.accent
    CardShell(card, condensed) {
        Column(
            Modifier.fillMaxSize()
                // Whole card body opens the app; action
                // buttons below consume their own touches.
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) {
                    if (!card.isPreview) {
                        fireContentIntent(
                            context, card, "live_update_open")
                        IslandState.setExpanded(false)
                    }
                }
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (card.artBitmap != null) {
                    Image(
                        card.artBitmap.asImageBitmap(), null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(36.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(12.dp))
                } else if (card.iconBitmap != null) {
                    Image(
                        card.iconBitmap.asImageBitmap(), null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(36.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title.ifBlank { card.appName },
                        style = glimpseText(15f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (card.subtitle.isNotBlank() &&
                        card.subtitle != card.title
                    ) {
                        Text(
                            card.subtitle,
                            style = glimpseText(
                                13f, FontWeight.Medium, GlimpseMuted
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val chip = card.extra["shortCritical"] ?: ""
                if (chip.isNotBlank()) {
                    Text(
                        chip,
                        style = glimpseText(15f, tabular = true),
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (segments.isNotEmpty()) {
                val total = segments.sumOf { it.length }.toFloat()
                    .coerceAtLeast(1f)
                Box(
                    Modifier.fillMaxWidth().height(14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(6.dp),
                        horizontalArrangement = Arrangement
                            .spacedBy(3.dp)
                    ) {
                        var acc = 0f
                        segments.forEach { seg ->
                            val segStart = acc / total
                            val segEnd = (acc + seg.length) / total
                            acc += seg.length
                            val base = if (seg.color != 0) {
                                Color(seg.color)
                            } else accent
                            Box(
                                Modifier.weight(
                                    seg.length.toFloat() / total
                                ).height(6.dp)
                                    .graphicsLayer {
                                        val f = fraction.value
                                        alpha = when {
                                            f < 0f -> 0.35f
                                            !styled -> 1f
                                            f >= segEnd -> 1f
                                            f <= segStart -> 0.28f
                                            else -> 0.75f
                                        }
                                    }
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(base)
                            )
                        }
                    }
                    // Milestone points on the bar.
                    val dotWhite = alertSolidWhite()
                    if (points.isNotEmpty() && total > 0f) {
                        Canvas(Modifier.fillMaxSize()) {
                            points.forEach { pt ->
                                val x = size.width *
                                    (pt.position / total)
                                        .coerceIn(0f, 1f)
                                drawCircle(
                                    if (pt.color != 0) Color(pt.color)
                                    else dotWhite,
                                    3.dp.toPx(),
                                    Offset(x, size.height / 2)
                                )
                            }
                            // Tracker dot at the fraction
                            // (draw-phase read).
                            val f = fraction.value
                            if (f >= 0f) {
                                drawCircle(
                                    dotWhite, 4.dp.toPx(),
                                    Offset(
                                        size.width *
                                            f.coerceIn(0f, 1f),
                                        size.height / 2
                                    )
                                )
                            }
                        }
                    }
                }
            }
            // Real notification actions only, icon buttons.
            val actions = card.actions.filter {
                it.pendingIntent != null && it.label.isNotBlank()
            }.take(3)
            if (actions.isNotEmpty() && !condensed) {
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    actions.forEach { action ->
                        Box(
                            Modifier.height(36.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(alertFill(0.10f))
                                .clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource()
                                    },
                                    indication = null
                                ) {
                                    fireAction(context, action, card.id)
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                action.label,
                                style = glimpseText(13f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------- India stage card (v4.2.78) ----------------
// Real stage track for INDIA_STAGE live updates: glyph
// discs per stage with the current one glowing, stage
// label caption, plate pill (white/black like a real
// plate), platform/delay chips, ETA glass capsule and a
// terminal check. Reads the extra fields the listener
// already publishes; no new parsing here.

@Composable
private fun IndiaStageCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val stageIndex = card.extra["stageIndex"]
        ?.toIntOrNull() ?: 0
    val stageCount = (card.extra["stageCount"]
        ?.toIntOrNull() ?: 1).coerceAtLeast(1)
    val stageLabel = card.extra["stageLabel"].orEmpty()
    val category = card.extra["indiaCategory"].orEmpty()
    val terminal = card.extra["terminal"] == "true"
    val plate = card.extra["plate"].orEmpty()
    val platform = card.extra["platform"].orEmpty()
    val delay = card.extra["delayMinutes"].orEmpty()
    val etaMinutes = card.extra["etaMinutes"].orEmpty()
    val etaClock = card.extra["etaClock"].orEmpty()
    val waiting = card.extra["waitingMinutes"].orEmpty()
    val nextStop = card.extra["nextStop"].orEmpty()
    val accent = card.accent
    val fraction = androidx.compose.animation.core
        .animateFloatAsState(
            card.progress,
            spring(
                dampingRatio = PillMotion.GLIDE_DAMPING,
                stiffness = PillMotion.RING_GLIDE_STIFFNESS
            ),
            label = "indiaStageFraction"
        )
    CardShell(card, condensed) {
        Column(
            Modifier.fillMaxSize()
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) {
                    if (!card.isPreview) {
                        fireContentIntent(
                            context, card, "india_stage_open")
                        IslandState.setExpanded(false)
                    }
                }
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (card.artBitmap != null) {
                    Image(
                        card.artBitmap.asImageBitmap(), null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(36.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(12.dp))
                } else if (card.iconBitmap != null) {
                    Image(
                        card.iconBitmap.asImageBitmap(), null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(36.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title.ifBlank { card.appName },
                        style = glimpseText(15f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (stageLabel.isNotBlank()) {
                        Text(
                            stageLabel,
                            style = glimpseText(
                                12.5f, FontWeight.SemiBold,
                                accent),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                // ETA glass capsule (or terminal check).
                if (terminal) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape)
                            .background(
                                Color(0xFF22E570)
                                    .copy(alpha = 0.18f))
                            .border(
                                1.dp,
                                Color(0xFF22E570)
                                    .copy(alpha = 0.55f),
                                CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(
                            Glyph.CHECK, Color(0xFF22E570),
                            18.dp)
                    }
                } else {
                    val etaText = when {
                        etaMinutes.isNotBlank() ->
                            "$etaMinutes min"
                        etaClock.isNotBlank() -> "by $etaClock"
                        waiting.isNotBlank() ->
                            "waiting $waiting min"
                        else -> card.extra["shortCritical"]
                            .orEmpty()
                    }
                    if (etaText.isNotBlank()) {
                        Box(
                            Modifier.clip(CircleShape)
                                .background(alertFill(0.10f))
                                .border(
                                    1.dp,
                                    pureBlackInnerBorder(0.18f),
                                    CircleShape)
                                .padding(
                                    horizontal = 12.dp,
                                    vertical = 6.dp)
                        ) {
                            Text(
                                etaText,
                                style = glimpseText(
                                    13f, FontWeight.Bold,
                                    tabular = true),
                                maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // Stage track: connector fill springs, discs
            // carry a glyph, current disc glows.
            Box(
                Modifier.fillMaxWidth().height(38.dp),
                contentAlignment = Alignment.Center
            ) {
                // Track line + filled portion.
                Box(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 19.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(alertFill(0.14f))
                )
                Box(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 19.dp)
                        .height(4.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(
                                fraction.value.coerceIn(0f, 1f))
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        accent,
                                        accent.copy(alpha = 0.75f))))
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(stageCount) { i ->
                        val done = i < stageIndex || terminal
                        val current = i == stageIndex && !terminal
                        val discSize = if (current) 38.dp else 30.dp
                        Box(
                            contentAlignment = Alignment.Center
                        ) {
                            if (current) {
                                // Current-stage glow halo.
                                Box(
                                    Modifier.size(38.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.radialGradient(
                                                listOf(
                                                    accent.copy(
                                                        alpha = 0.45f),
                                                    Color.Transparent
                                                )))
                                )
                            }
                            Box(
                                Modifier.size(discSize)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            current -> accent
                                            done -> accent.copy(
                                                alpha = 0.30f)
                                            else -> alertFill(0.10f)
                                        })
                                    .border(
                                        1.dp,
                                        when {
                                            current ->
                                                Color.White.copy(
                                                    alpha = 0.55f)
                                            done -> accent.copy(
                                                alpha = 0.45f)
                                            else ->
                                                pureBlackInnerBorder(
                                                    0.16f)
                                        },
                                        CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (done && i == stageCount - 1 &&
                                    terminal) {
                                    GlyphIcon(
                                        Glyph.CHECK, Color.White,
                                        16.dp)
                                } else {
                                    GlyphIcon(
                                        indiaStageGlyph(
                                            category, i,
                                            stageCount),
                                        if (current || done)
                                            Color.White
                                        else GlimpseMuted,
                                        if (current) 19.dp
                                        else 15.dp)
                                }
                            }
                        }
                    }
                }
            }
            if (!condensed) {
                // Plate / platform / delay / next-stop chips.
                val chips = buildList {
                    if (platform.isNotBlank()) {
                        add("Platform $platform" to false)
                    }
                    if (delay.isNotBlank() &&
                        delay != "0") {
                        add("Delayed $delay min" to false)
                    }
                    if (nextStop.isNotBlank()) {
                        add("Next: $nextStop" to false)
                    }
                    val line = card.extra["lineName"].orEmpty()
                    if (line.isNotBlank()) add(line to false)
                    val train =
                        card.extra["trainNumber"].orEmpty()
                    if (train.isNotBlank()) add(train to false)
                }
                if (plate.isNotBlank() || chips.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        if (plate.isNotBlank()) {
                            // Real plate: white, black text,
                            // black border.
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color.White)
                                    .border(
                                        1.5.dp, Color.Black,
                                        RoundedCornerShape(7.dp))
                                    .padding(
                                        horizontal = 10.dp,
                                        vertical = 4.dp)
                            ) {
                                Text(
                                    plate,
                                    color = Color.Black,
                                    fontFamily = IslandFont,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(
                                        fontFeatureSettings =
                                            "tnum",
                                        letterSpacing = 0.8.sp),
                                    maxLines = 1,
                                    softWrap = false)
                            }
                        }
                        chips.take(3).forEach { (label, _) ->
                            Box(
                                Modifier.clip(CircleShape)
                                    .background(alertFill(0.09f))
                                    .border(
                                        1.dp,
                                        pureBlackInnerBorder(0.16f),
                                        CircleShape)
                                    .padding(
                                        horizontal = 11.dp,
                                        vertical = 5.dp)
                            ) {
                                Text(
                                    label,
                                    style = glimpseText(
                                        12f, FontWeight.SemiBold,
                                        tabular = true),
                                    maxLines = 1,
                                    softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Stage disc glyph by category + position. Distinct
 *  per stage family, never one icon recoloured. */
private fun indiaStageGlyph(
    category: String, index: Int, count: Int
): Glyph {
    val last = index == count - 1
    return when (category) {
        "RIDE" -> when {
            last -> Glyph.CHECK
            index == 0 -> Glyph.CONTACT
            index == count - 2 -> Glyph.PIN
            else -> Glyph.NAV_ARROW
        }
        "TRANSIT" -> when {
            last -> Glyph.CHECK
            index == 0 -> Glyph.CLOCK
            index == count - 2 -> Glyph.PIN
            else -> Glyph.REROUTE
        }
        "PARCEL" -> when {
            last -> Glyph.CHECK
            index == 0 -> Glyph.DOWNLOAD
            index == count - 2 -> Glyph.PIN
            else -> Glyph.NAV_ARROW
        }
        else -> when { // FOOD / GROCERY
            last -> Glyph.CHECK
            index == 0 -> Glyph.NOTE
            index == 1 -> Glyph.CLOCK
            index == count - 2 -> Glyph.PIN
            else -> Glyph.NAV_ARROW
        }
    }
}

