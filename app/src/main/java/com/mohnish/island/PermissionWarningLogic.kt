package com.mohnish.island

/**
 * Permission warning state machine (v4.2.43, Issue 1 fix).
 *
 * Root cause of the false "needs Accessibility" toast: the old
 * ON_RESUME check read grant + bound synchronously at 0ms, before
 * the system delivered the async service bind (cold process,
 * ColorOS kill, reboot, return from Settings), and it checked the
 * settings-string parse BEFORE the bound flag, so a parse miss
 * warned even while the service was live.
 *
 * Rules here (pure, JVM-testable; Android reads live in
 * AdvancedProtection.kt / PermissionSnapshot):
 *  - Bound always wins over parse. AccessibilityManager-listed
 *    also overrides a parse miss (it proves the system has the
 *    service enabled), but listed-without-bound still goes
 *    through the bind grace below, so a genuinely dead service
 *    is still caught.
 *  - Granted but not bound => CHECKING. Rechecks at
 *    0/600/1500/3000/5000ms (single delayed chain, no polling).
 *    Only if still unbound at 5000ms does it become
 *    GRANTED_NOT_BOUND and toast, once per episode.
 *  - Revoked => double-read confirm: first revoked reading
 *    starts CHECKING, a second revoked reading >=1500ms later
 *    confirms REVOKED and toasts. Real warning preserved, just
 *    not on a single racy read.
 *  - Null / unreadable grant => UNKNOWN, never REVOKED, never
 *    toasts. (A real revoke writes an empty/other-services
 *    string, which parses as granted=false and warns normally;
 *    null means never written or the read failed.)
 *  - Advanced Protection LOCKDOWN + Accessibility not bound =>
 *    ADVANCED_PROTECTION_LIMITED. AP on alone is NOT limited:
 *    the Accessibility lockdown is Android 17 (SDK 37) / the
 *    DISALLOW_NON_TOOL_ACCESSIBILITY_SERVICES restriction.
 *    On Android 16 AP-on must follow the normal grant/bind
 *    path, never limited mode. No off/on loop wording under
 *    lockdown: toggling cannot fix it. We never declare
 *    isAccessibilityTool, and we never turn AP off for the
 *    user (no Shizuku shortcut): turning it off is less
 *    secure and is the user's choice in system Settings.
 *  - Toasts are once per episode and throttled across process
 *    restarts (persisted key + time, cleared on GrantedBound).
 *    Fast-unbind breaker tripped => no toast (the breaker
 *    guidance path already warns, throttled).
 */
object PermissionWarningLogic {

    enum class Kind(val label: String) {
        NOTIFICATION("Notification access"),
        ACCESSIBILITY("Accessibility")
    }

    enum class State {
        UNKNOWN,
        CHECKING,
        GRANTED_BOUND,
        GRANTED_NOT_BOUND,
        REVOKED,
        ADVANCED_PROTECTION_LIMITED
    }

    /** One raw reading. [granted] null = unreadable / never set. */
    data class Reading(
        val granted: Boolean?,
        val bound: Boolean,
        val managerListed: Boolean = false,
        val advancedProtection: Boolean = false,
        val breakerTripped: Boolean = false,
        /** Structure-only AP probe: on / off / probe-fail. */
        val apProbe: String =
            if (advancedProtection) "on" else "off",
        /** Lockdown actually blocking Accessibility:
         *  restriction present, or SDK >= 37 with AP on.
         *  AP on Android 16 is NOT lockdown. Defaults to
         *  [advancedProtection] for old callers that
         *  already mean lockdown. */
        val apLockdown: Boolean = advancedProtection
    ) {
        /** Manager listing overrides a parse miss. */
        val effectiveGranted: Boolean?
            get() = when {
                bound || managerListed -> true
                else -> granted
            }
    }

    /** Recheck offsets from episode start (ms). */
    val RECHECK_OFFSETS_MS = listOf(0L, 600L, 1500L, 3000L, 5000L)

    /** Granted+unbound must persist this long before warning. */
    const val BIND_GRACE_MS = 5000L

    /** Revoked needs a second revoked read at/after this gap. */
    const val REVOKE_CONFIRM_MS = 1500L

    /** Same toast key cannot repeat inside this window. */
    const val TOAST_THROTTLE_MS = 600_000L

    /** Instant classification, no timing. CHECKING means the
     *  episode machine still has to confirm with time. */
    fun classify(kind: Kind, r: Reading): State = when {
        r.bound -> State.GRANTED_BOUND
        kind == Kind.ACCESSIBILITY && r.apLockdown ->
            State.ADVANCED_PROTECTION_LIMITED
        r.effectiveGranted == null -> State.UNKNOWN
        r.effectiveGranted == true -> State.CHECKING
        else -> State.CHECKING // revoked candidate, unconfirmed
    }

    /** Toast text for a confirmed state, or null = stay silent.
     *  Simple English, minimalist. AP wording never says
     *  turn off/on (that loop cannot work under AP). */
    fun toastText(kind: Kind, state: State): String? = when (state) {
        State.REVOKED -> "Mohnish Island needs ${kind.label}."
        State.GRANTED_NOT_BOUND ->
            "Mohnish Island needs ${kind.label} (turn off, then on)."
        State.ADVANCED_PROTECTION_LIMITED ->
            if (kind == Kind.ACCESSIBILITY) {
                "Advanced Protection is on. " +
                    "Island is in limited mode."
            } else null
        else -> null
    }

    /** Persisted-throttle gate. [lastKey]/[lastAtMs] come from
     *  storage; a GrantedBound reading clears them (adapter). */
    fun toastAllowed(
        key: String,
        nowMs: Long,
        lastKey: String?,
        lastAtMs: Long
    ): Boolean =
        key != lastKey || nowMs - lastAtMs >= TOAST_THROTTLE_MS ||
            nowMs < lastAtMs

    fun toastKey(kind: Kind, state: State): String =
        "${kind.name}:${state.name}"

    data class Decision(
        val state: State,
        /** Non-null exactly once per episode (adapter still
         *  applies the persisted throttle before showing). */
        val toast: String?,
        /** Delay until the next recheck, null = chain ends. */
        val nextRecheckDelayMs: Long?
    )

    /**
     * One warning episode for one permission. Feed readings with
     * a monotonic clock; schedule [Decision.nextRecheckDelayMs]
     * as a single delayed callback and feed a fresh reading.
     * A GrantedBound reading ends the episode; the next bad
     * reading starts a fresh one (so re-revoke warns again).
     */
    class Episode(val kind: Kind) {
        var state: State = State.UNKNOWN
            private set
        private var pendingSinceMs: Long = -1L
        private var pendingGranted: Boolean? = null
        private var toasted: Boolean = false
        private var unknownReads: Int = 0

        fun onReading(r: Reading, nowMs: Long): Decision {
            // Bound wins over everything, including AP + parse.
            if (r.bound) {
                unknownReads = 0
                reset()
                state = State.GRANTED_BOUND
                return Decision(state, null, null)
            }
            if (kind == Kind.ACCESSIBILITY && r.apLockdown) {
                val first = state !=
                    State.ADVANCED_PROTECTION_LIMITED && !toasted
                state = State.ADVANCED_PROTECTION_LIMITED
                pendingSinceMs = -1L
                pendingGranted = null
                val toast = if (first) {
                    toasted = true
                    toastText(kind, state)
                } else null
                // No recheck chain: AP state only changes when
                // the user changes it; next resume re-reads.
                return Decision(state, toast, null)
            }
            unknownReads = 0
            val granted = r.effectiveGranted
            if (granted == null) {
                // Unreadable: never warn, never confirm. Keep
                // any pending episode timing untouched so a
                // flaky read cannot reset the grace either way;
                // one recheck to try reading again.
                state = State.UNKNOWN
                unknownReads++
                val delay = RECHECK_OFFSETS_MS
                    .getOrNull(unknownReads)
                    ?.minus(RECHECK_OFFSETS_MS[unknownReads - 1])
                return Decision(state, null, delay)
            }
            if (pendingSinceMs < 0L || pendingGranted != granted) {
                // New candidate (or flip granted<->revoked):
                // confirmation clock starts now.
                pendingSinceMs = nowMs
                pendingGranted = granted
                toasted = false
            }
            val elapsed = nowMs - pendingSinceMs
            val confirmed = if (granted) {
                elapsed >= BIND_GRACE_MS
            } else {
                elapsed >= REVOKE_CONFIRM_MS
            }
            if (!confirmed) {
                state = State.CHECKING
                return Decision(
                    state, null, nextDelay(elapsed, granted))
            }
            state = if (granted) {
                State.GRANTED_NOT_BOUND
            } else {
                State.REVOKED
            }
            val toast = if (!toasted && !r.breakerTripped) {
                toasted = true
                toastText(kind, state)
            } else null
            // Confirmed: chain ends. Next resume starts a new
            // check; persisted throttle stops repeat toasts.
            return Decision(state, toast, null)
        }

        /** Next recheck delay from the offset ladder. Revoked
         *  candidates only need the 1500ms confirm read. */
        private fun nextDelay(
            elapsedMs: Long,
            granted: Boolean
        ): Long {
            val target = if (granted) {
                RECHECK_OFFSETS_MS.firstOrNull { it > elapsedMs }
                    ?: BIND_GRACE_MS
            } else {
                REVOKE_CONFIRM_MS
            }
            return (target - elapsedMs).coerceAtLeast(1L)
        }

        /** Toast was suppressed by the caller (first-run
         *  setup): allow it once setup completes. */
        fun clearToasted() {
            toasted = false
        }

        private fun reset() {
            pendingSinceMs = -1L
            pendingGranted = null
            toasted = false
        }
    }

    // -----------------------------------------------------------------
    // Shared snapshot (toast / Setup / Home / Repair read this one)
    // -----------------------------------------------------------------

    data class Snapshot(
        val notification: State,
        val accessibility: State,
        val advancedProtection: Boolean,
        val overlayGranted: Boolean,
        val liveUpdateMirrorOn: Boolean,
        val breakerTripped: Boolean,
        /** Structure-only AP probe: on / off / probe-fail.
         *  probe-fail is never silently read as AP off. */
        val apProbe: String =
            if (advancedProtection) "on" else "off",
        /** Master switch truth for diagnostics (v4.2.60):
         *  a dead island with master off must say so. */
        val masterEnabled: Boolean = true,
        /** For Live Update honesty (SDK 36+ only). */
        val sdkInt: Int = 36
    ) {
        val accessibilityLimited: Boolean
            get() = accessibility ==
                State.ADVANCED_PROTECTION_LIMITED

        /** Confirmed problems only. CHECKING/UNKNOWN never count
         *  as missing (that was the false alarm). AP-limited
         *  counts so Home can route to the explanation. */
        val missingCount: Int
            get() {
                var n = 0
                if (notification == State.REVOKED ||
                    notification == State.GRANTED_NOT_BOUND
                ) n++
                if (accessibility == State.REVOKED ||
                    accessibility == State.GRANTED_NOT_BOUND ||
                    accessibilityLimited
                ) n++
                if (!overlayGranted &&
                    accessibility != State.GRANTED_BOUND
                ) n++
                return n
            }

        /** Structure-only diagnostic line. No content, ever. */
        fun diagLine(): String =
            "permSnap master=$masterEnabled nls=$notification " +
                "a11y=$accessibility " +
                "ap=$apProbe overlay=$overlayGranted " +
                "breaker=$breakerTripped " +
                "liveMirror=$liveUpdateMirrorOn"

        /** Repair-page rows from this snapshot, so Repair shows
         *  exactly what the toast/Setup/Home decided. AP row
         *  explains limited mode + the Live Update fallback
         *  instead of a useless off/on fix step. */
        fun repairItems(
            batteryOk: Boolean,
            shizukuOk: Boolean
        ): List<PermissionHealthLogic.Item> {
            val items = mutableListOf(
                PermissionHealthLogic.Item(
                    "listener", "Notification access",
                    healthState(notification),
                    healthHint(notification, Kind.NOTIFICATION)
                ),
                PermissionHealthLogic.Item(
                    "a11y", "Accessibility",
                    healthState(accessibility),
                    healthHint(accessibility, Kind.ACCESSIBILITY)
                ),
                PermissionHealthLogic.Item(
                    "overlay", "Show over apps",
                    when {
                        overlayGranted ->
                            PermissionHealthLogic.State.OK
                        accessibility == State.GRANTED_BOUND ->
                            PermissionHealthLogic.State.OFF
                        else -> PermissionHealthLogic.State.FIX
                    },
                    if (!overlayGranted &&
                        accessibility == State.GRANTED_BOUND
                    ) {
                        "Optional — Accessibility covers it"
                    } else ""
                )
            )
            if (accessibilityLimited) {
                // AP survival (v4.2.60): Show over apps is the
                // floating route that still works in limited
                // mode — promote it right under Accessibility,
                // above Live Update, with honest wording.
                val overlayIdx = items.indexOfFirst {
                    it.key == "overlay"
                }
                if (overlayIdx >= 0) {
                    val overlay = items.removeAt(overlayIdx)
                    items.add(
                        2, overlay.copy(
                            hint = if (overlayGranted) {
                                "On — island floats in limited mode"
                            } else {
                                "Turn on — island floats in " +
                                    "limited mode"
                            },
                            state = if (overlayGranted) {
                                PermissionHealthLogic.State.OK
                            } else {
                                PermissionHealthLogic.State.FIX
                            }
                        )
                    )
                }
                if (sdkInt >= 36) items +=
                    PermissionHealthLogic.Item(
                    "live_update", "Live Update on lock screen",
                    if (liveUpdateMirrorOn) {
                        PermissionHealthLogic.State.OK
                    } else {
                        PermissionHealthLogic.State.OFF
                    },
                    if (liveUpdateMirrorOn) {
                        "On — downloads and timers still show"
                    } else {
                        "Turn on — downloads and timers " +
                            "still show in limited mode"
                    }
                )
            }
            items += PermissionHealthLogic.Item(
                "battery", "Battery unrestricted",
                if (batteryOk) PermissionHealthLogic.State.OK
                else PermissionHealthLogic.State.OFF,
                if (batteryOk) "" else
                    "Optional — helps after reboot"
            )
            items += PermissionHealthLogic.Item(
                "shizuku", "Shizuku",
                if (shizukuOk) PermissionHealthLogic.State.OK
                else PermissionHealthLogic.State.OFF,
                if (shizukuOk) "" else "Optional"
            )
            return items
        }

        private fun healthState(
            s: State
        ): PermissionHealthLogic.State = when (s) {
            State.GRANTED_BOUND -> PermissionHealthLogic.State.OK
            State.CHECKING, State.UNKNOWN ->
                PermissionHealthLogic.State.OFF
            State.ADVANCED_PROTECTION_LIMITED ->
                PermissionHealthLogic.State.OFF
            State.REVOKED, State.GRANTED_NOT_BOUND ->
                PermissionHealthLogic.State.FIX
        }

        private fun healthHint(s: State, @Suppress("UNUSED_PARAMETER") kind: Kind): String =
            when (s) {
                State.GRANTED_BOUND -> ""
                State.CHECKING -> "Checking…"
                State.UNKNOWN -> "Checking…"
                State.REVOKED -> "Tap to fix"
                State.GRANTED_NOT_BOUND ->
                    "Tap to fix · if on, turn off, then on"
                State.ADVANCED_PROTECTION_LIMITED ->
                    "Advanced Protection is on. " +
                        "Island is in limited mode."
            }
    }

    /** AP limited-mode explanation for permission health.
     *  Simple English. Never tells the user to toggle
     *  Accessibility off/on (greyed out under AP). */
    const val AP_EXPLANATION =
        "Advanced Protection is on. It is Android's " +
            "strongest security mode, and it blocks " +
            "Accessibility for this app, so Island is in " +
            "limited mode.\n\n" +
            "You can keep it on: turn on Show over apps " +
            "so the island still floats, and Live Update " +
            "so downloads and timers still show.\n\n" +
            "Turning it off makes your phone less secure. " +
            "That choice is yours — only you can do it, in " +
            "phone Settings, with your PIN or fingerprint. " +
            "After that, come back and turn Accessibility on."

    /** Where the AP toggle lives. No public exact deep link
     *  exists; the opener tries a resolve-guarded candidate,
     *  then Security settings, and these steps stay on
     *  screen. ColorOS entry is unconfirmed — say so. */
    const val AP_STEPS =
        "Then tap Advanced Protection.\n" +
            "Pixel: Security & privacy → Other settings → " +
            "Advanced Protection → Device protection.\n" +
            "Samsung: Google → All services → Personal & " +
            "device safety → Advanced Protection.\n" +
            "ColorOS: look under Security / Google services " +
            "— the entry may not be there."

    const val AP_POPUP_TITLE = "Advanced Protection is on"
    const val AP_POPUP_BODY =
        "Island is in limited mode. Accessibility is " +
            "blocked while Advanced Protection is on.\n\n" +
            "Keep it on and use Live Update, or turn it off " +
            "in phone Settings — that makes your phone less " +
            "secure, so the choice is yours."
    const val AP_POPUP_ACTION = "Open Security settings"

    /** Install-source guidance (sideload / restricted
     *  settings). Wrong under Advanced Protection — never
     *  show it on an AP card. */
    const val INSTALL_SOURCE_HINT =
        "Installed from a browser or file? Android may grey out " +
            "these switches. App info → ⋮ → " +
            "Allow restricted settings, then come back. " +
            "Updates via Obtainium avoid this."
}
