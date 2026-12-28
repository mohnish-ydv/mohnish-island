package com.mohnish.island

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// v4.2.30 instant routes.
//
// Payment: foreground UPI apps post NO notification on success,
// bank alerts delay 5-10min or never come (small amounts), SMS
// may never come — so the accessibility success screen is the
// instant primary route, notification + SMS are fallbacks.
// All routes funnel through PaymentPublisher so dedupe, card
// shape, preemption and payDiag are identical.
//
// Maps: Maps removes its nav notification while foreground and
// PiP replaces it, so no notification ever reaches the
// listener. MapsPipHub tracks the Maps window via a11y and
// publishes a synthetic presence card while PiP is up.
//
// Privacy: amount/payee live in memory on the card only.
// payDiag/navDiag carry structure only — never account, UPI
// id, ref, amount, payee, sender or location values.
// ---------------------------------------------------------------------------

object PaymentPublisher {
    private val handler = Handler(Looper.getMainLooper())
    private val appNameCache = HashMap<String, String>()

    fun appName(context: Context, pkg: String): String {
        if (pkg == "sms") return "Messages"
        return synchronized(appNameCache) {
            appNameCache[pkg] ?: try {
                context.packageManager.getApplicationLabel(
                    context.packageManager
                        .getApplicationInfo(pkg, 0)
                ).toString()
            } catch (e: Exception) { pkg }
                .also { appNameCache[pkg] = it }
        }
    }

    /**
     * Publish a payment card, preempting (bringToTop + expand
     * unless a call is current). Speed contract: the card is
     * upserted before any heavy work — icon load is async
     * when [icon] is null, service/overlay ensure runs after
     * publish. [eventElapsedMs] is when the triggering event
     * arrived; payDiag reports event->publish latencyMs.
     * [gate] lets the notification route run its suppression
     * publish(); default is a plain upsert.
     * Returns decision: published / deduped / suppressed.
     */
    fun publish(
        context: Context,
        pkg: String,
        result: PaymentLogic.Result,
        route: String,
        eventElapsedMs: Long,
        cardId: String,
        icon: Bitmap? = null,
        contentIntent: PendingIntent? = null,
        extra: Map<String, String> = emptyMap(),
        forceNewSession: Boolean = false,
        ensureOverlay: Boolean = false,
        gate: (CardData) -> Boolean = { card ->
            IslandState.upsertCard(card)
            true
        }
    ): String {
        val celebrate = GlimpseHub.paymentGate(
            PaymentLogic.dedupeKey(result),
            forceNewSession = forceNewSession,
            // Payee-only (amount unknown): shorter window so a
            // different payment to the same payee is not eaten.
            windowMs = if (result.amountText.isEmpty()) {
                120_000L
            } else 600_000L
        )
        if (celebrate == null) {
            logDiag(pkg, route, result, "deduped", eventElapsedMs)
            return "deduped"
        }
        val card = CardData(
            type = CardType.PAYMENT,
            id = cardId,
            title = "Paid",
            appName = appName(context, pkg),
            packageName = pkg,
            iconBitmap = icon,
            accent = Color(0xFF30D158),
            contentIntent = contentIntent,
            extra = extra + mapOf(
                "amountText" to result.amountText,
                "amountValue" to
                    (result.amountValue?.toString() ?: ""),
                "payee" to result.payee,
                "celebrate" to celebrate.toString(),
                "source" to route
            ),
            isOngoing = false
        )
        val published = gate(card)
        if (!published) {
            logDiag(pkg, route, result, "suppressed", eventElapsedMs)
            return "suppressed"
        }
        GlimpseHub.onPaymentPublished(context, card)
        IslandState.bringToTopId(card.id)
        val callCurrent = IslandState.state.value.cards.any {
            it.extra["call"] == "true" && it.id != card.id
        }
        if (!callCurrent) IslandState.setExpanded(true)
        val latencyMs =
            SystemClock.elapsedRealtime() - eventElapsedMs
        if (ensureOverlay) {
            try { IslandService.start(context) } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "payDiag v=1 pkg=$pkg route=$route " +
                        "decision=service_start_failed"
                )
            }
            try {
                OverlayController.attach(context)
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "payDiag v=1 pkg=$pkg route=$route " +
                        "decision=attach_failed"
                )
            }
        }
        OverlayController.refreshVisibility()
        logDiag(
            pkg, route, result, "published", eventElapsedMs,
            latencyMs = latencyMs, celebrate = celebrate
        )
        if (icon == null) loadIconAsync(context, pkg, cardId)
        return "published"
    }

    /** Structure-only payDiag (v=1). Never values. */
    fun logDiag(
        pkg: String, route: String,
        result: PaymentLogic.Result?, decision: String,
        eventElapsedMs: Long, latencyMs: Long? = null,
        celebrate: Boolean? = null, fresh: Boolean = true,
        pattern: String = result?.pattern ?: "none",
        hasAmount: Boolean = result?.amountText?.isNotEmpty()
            ?: false,
        hasPayee: Boolean = result?.payee?.isNotEmpty() ?: false,
        redacted: Boolean = false
    ) {
        DiagLog.log(
            DiagLog.NOTIF,
            "payDiag v=1 pkg=$pkg route=$route fresh=$fresh " +
                "pattern=$pattern hasAmount=$hasAmount " +
                "hasPayee=$hasPayee redacted=$redacted " +
                "decision=$decision" +
                (celebrate?.let { " celebrate=$it" } ?: "") +
                " latencyMs=" + (latencyMs
                    ?: (SystemClock.elapsedRealtime() -
                        eventElapsedMs))
        )
    }

    private fun loadIconAsync(
        context: Context, pkg: String, cardId: String
    ) {
        val appContext = context.applicationContext
        Thread {
            val bmp = try {
                val drawable = appContext.packageManager
                    .getApplicationIcon(pkg)
                val rendered = Bitmap.createBitmap(
                    144, 144, Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(rendered)
                drawable.setBounds(0, 0, 144, 144)
                drawable.draw(canvas)
                rendered
            } catch (e: Exception) { null } ?: return@Thread
            handler.post {
                val current = IslandState.state.value.cards
                    .firstOrNull { it.id == cardId }
                if (current != null &&
                    current.iconBitmap == null &&
                    current.type == CardType.PAYMENT
                ) {
                    IslandState.upsertCard(
                        current.copy(
                            iconBitmap = bmp,
                            updatedAt = System.currentTimeMillis()
                        ),
                        stealIfNew = false
                    )
                }
            }
        }.start()
    }
}

/**
 * Maps PiP presence (v4.2.30). Window state is fed by the
 * accessibility service (transitions only); the synthetic
 * card exists only while Maps is in PiP (kept through a
 * foreground detour, removed 10s after Maps goes absent
 * with no real nav notification). A real nav card always
 * replaces it. Session-hide is respected per PiP session
 * via the liveSession stamp (IslandState upsert guard).
 */
object MapsPipHub {
    enum class MapsWindow { PIP, FOREGROUND, ABSENT }

    const val SYNTHETIC_ID = "nav_pip_maps"
    const val MAPS_PKG = "com.google.android.apps.maps"
    private const val ABSENT_GRACE_MS = 10_000L

    private val handler = Handler(Looper.getMainLooper())

    @Volatile var window: MapsWindow = MapsWindow.ABSENT
        private set

    /** Listener registers its sweep pull-forward here. */
    @Volatile var onTransition: ((MapsWindow) -> Unit)? = null

    @Volatile private var lastData: NavPipDataLogic.Data? = null
    @Volatile private var lastDataAtMs = 0L

    /** Real Maps window data (PiP/nav screen texts, parsed).
     *  Updates the synthetic card in place; structure-only diag. */
    /** Active navigation: PiP up, synthetic showing, or a
     *  real nav card present. Browsing Maps is none of these. */
    fun isActiveNav(): Boolean =
        window == MapsWindow.PIP || syntheticShowing() ||
            hasRealNavCard()

    fun updateData(context: Context, data: NavPipDataLogic.Data) {
        if (!data.hasData || !isActiveNav()) return
        lastData = data
        lastDataAtMs = SystemClock.elapsedRealtime()
        if (syntheticShowing()) ensureSynthetic(context, "data", force = true)
    }

    private fun freshData(): NavPipDataLogic.Data? =
        lastData?.takeIf {
            SystemClock.elapsedRealtime() - lastDataAtMs < 90_000L
        }

    private var sessionSeq = 0
    private var sessionStamp = ""
    private var absentRemoval: Runnable? = null
    private var lastHiddenLogMs = 0L

    fun hasRealNavCard(): Boolean =
        IslandState.state.value.cards.any {
            it.type == CardType.NAVIGATION &&
                it.id != SYNTHETIC_ID && !it.isPreview
        }

    fun syntheticShowing(): Boolean =
        IslandState.state.value.cards.any { it.id == SYNTHETIC_ID }

    /** A11y window transition (already deduped by caller). */
    fun onMapsWindow(
        context: Context, newWindow: MapsWindow, source: String
    ) {
        val old = window
        if (old == newWindow) return
        window = newWindow
        DiagLog.log(
            DiagLog.NOTIF,
            "navDiag window maps=" +
                newWindow.name.lowercase() +
                " from=" + old.name.lowercase() +
                " source=$source"
        )
        when (newWindow) {
            MapsWindow.PIP -> {
                cancelAbsentRemoval()
                if (sessionStamp.isEmpty()) {
                    sessionSeq++
                    sessionStamp = LiveHideLogic.sessionHash(
                        "navpip:$sessionSeq:" +
                            SystemClock.elapsedRealtime()
                    )
                }
                ensureSynthetic(context, "pip_transition")
            }
            MapsWindow.FOREGROUND -> {
                cancelAbsentRemoval()
                // Keep an existing synthetic through the
                // foreground detour; never create one here
                // (browsing Maps is not navigation).
            }
            MapsWindow.ABSENT -> scheduleAbsentRemoval()
        }
        try {
            onTransition?.invoke(newWindow)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.NOTIF,
                "navDiag window transition hook FAILED " +
                    t.javaClass.simpleName
            )
        }
    }

    /**
     * Publish the synthetic presence card if conditions hold.
     * Returns decision for diag: published / already / real /
     * integration_off / session_hidden / not_pip.
     */
    fun ensureSynthetic(context: Context, source: String, force: Boolean = false): String {
        if (window != MapsWindow.PIP &&
            !(window == MapsWindow.FOREGROUND &&
                sessionStamp.isNotEmpty())
        ) return "not_pip"
        if (!Prefs.masterEnabled ||
            !Prefs.integrationEnabled("navigation")
        ) return "integration_off"
        if (hasRealNavCard()) {
            removeSynthetic("real_card")
            return "real"
        }
        if (syntheticShowing() && !force) return "already"
        // Session-hide respected: synthetic dismissed this PiP
        // session, or the real nav card was session-hidden.
        val hidden = try {
            SuppressionStore.records().any { rec ->
                rec.kind == SuppressionKind.SESSION_HIDE &&
                    rec.typeKey == "navigation" &&
                    (rec.sessionKeyHash == sessionStamp ||
                        (rec.sessionKeyHash.isEmpty() &&
                            rec.removedAtWallMs == 0L))
            }
        } catch (e: Exception) { false }
        if (hidden) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastHiddenLogMs > 60_000L) {
                lastHiddenLogMs = now
                DiagLog.log(
                    DiagLog.NOTIF,
                    "navDiag pip decision=session_hidden " +
                        "source=$source"
                )
            }
            return "session_hidden"
        }
        val data = freshData()
        val card = CardData(
            type = CardType.NAVIGATION,
            id = SYNTHETIC_ID,
            title = data?.title ?: "Navigation on",
            subtitle = data?.etaLine?.ifBlank { "Maps" } ?: "Tap to open Maps",
            appName = "Maps",
            packageName = MAPS_PKG,
            accent = Color(0xFF3B82F6),
            progress = -1f,
            extra = mapOf(
                "maneuver" to (data?.maneuver ?: "UNKNOWN"),
                "phase" to (data?.phase ?: "GUIDING"),
                "distanceText" to (data?.distanceText ?: ""),
                "instruction" to (data?.instruction ?: ""),
                "parseQuality" to "RAW",
                "hasExit" to "false",
                "liveState" to "pip",
                "source" to "pip",
                "liveSession" to sessionStamp
            ),
            isOngoing = true
        )
        IslandState.upsertCard(card)
        if (!syntheticShowing()) return "session_hidden"
        IslandState.bringToTopId(SYNTHETIC_ID)
        try { IslandService.start(context) } catch (e: Exception) { }
        try {
            OverlayController.attach(context)
        } catch (e: Exception) { }
        OverlayController.refreshVisibility()
        DiagLog.log(
            DiagLog.NOTIF,
            "navDiag pip decision=published source=$source"
        )
        return "published"
    }

    /** Real nav notification card published: it replaces us. */
    fun onRealNavCard() {
        if (syntheticShowing()) removeSynthetic("real_card")
    }

    fun removeSynthetic(reason: String) {
        if (!syntheticShowing()) return
        IslandState.removeCardNow(SYNTHETIC_ID)
        OverlayController.refreshVisibility()
        DiagLog.log(
            DiagLog.NOTIF,
            "navDiag pip decision=removed reason=$reason"
        )
    }

    private fun scheduleAbsentRemoval() {
        cancelAbsentRemoval()
        val r = Runnable {
            absentRemoval = null
            if (window != MapsWindow.ABSENT) return@Runnable
            if (!hasRealNavCard()) {
                removeSynthetic("absent_grace")
            }
            // PiP session over: next PiP is a new session, so
            // a dismissed synthetic may show again then.
            sessionStamp = ""
            // Session over: cached PiP data must not leak
            // into the next trip.
            lastData = null
            lastDataAtMs = 0L
        }
        absentRemoval = r
        handler.postDelayed(r, ABSENT_GRACE_MS)
    }

    private fun cancelAbsentRemoval() {
        absentRemoval?.let { handler.removeCallbacks(it) }
        absentRemoval = null
    }
}
