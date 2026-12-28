package com.mohnish.island

import android.app.NotificationManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Android 17 Advanced Protection survival (v4.2.43).
 *
 * Advanced Protection restricts Accessibility to verified
 * accessibility tools only: non-tool services are revoked and
 * the Settings row is greyed out. We must never declare
 * isAccessibilityTool (we are not a screen reader / switch /
 * voice / Braille tool), so the honest survival mode is:
 * detect it, name it in permission health, explain limited
 * mode, and surface the Live Update fallback (opt-in mirror,
 * never silently forced on). No off/on loop wording.
 *
 * Detection is reflection-only: compileSdk is 36 and
 * AdvancedProtectionManager may not exist in that jar, and the
 * app must keep compiling/running on Android 16 (owner K12x).
 * Every probe is guarded; any failure reads as "not on", which
 * falls back to the normal revoked/granted-not-bound warning.
 */
object AdvancedProtection {

    /** Probe result for diagnostics. PROBE_FAIL (manager class
     *  present but unreadable, restriction key unknown) must
     *  never read as AP off in logs — Ashik's Find X8 diag has
     *  to tell "AP off" from "we could not tell". Structure
     *  only: ap=on / ap=off / ap=probe-fail. */
    enum class Probe(val diag: String) {
        ON("on"), OFF("off"), PROBE_FAIL("probe-fail")
    }

    @Volatile private var managerClass: Class<*>? = null
    @Volatile private var managerClassTried: Boolean = false

    fun isEnabled(context: Context): Boolean =
        probe(context) == Probe.ON

    /** Lockdown actually blocking Accessibility. AP on is
     *  NOT limited on Android 16: the non-tool Accessibility
     *  lockdown is Android 17 (SDK 37), or the user
     *  restriction itself wherever an OEM sets it. */
    fun isLockdown(context: Context): Boolean =
        lockdown(
            probe(context) == Probe.ON,
            viaUserRestriction(context) == true,
            Build.VERSION.SDK_INT)

    /** Pure lockdown rule (JVM-tested). */
    fun lockdown(
        apOn: Boolean, restriction: Boolean, sdkInt: Int
    ): Boolean = restriction || (apOn && sdkInt >= 37)

    /**
     * Open where the user can turn Advanced Protection off
     * themselves. No public exact deep link exists and we
     * NEVER turn it off via Shizuku/shell (less secure, the
     * user's choice, PIN/biometric in system Settings).
     * Chain: resolve-guarded candidate exact action ->
     * Security settings -> Settings. Route diag only.
     */
    fun openSettings(context: Context): String {
        val candidates = listOf(
            "android.settings.ADVANCED_PROTECTION_SETTINGS" to
                "exact",
            Settings.ACTION_SECURITY_SETTINGS to "security",
            Settings.ACTION_SETTINGS to "settings"
        )
        for ((action, route) in candidates) {
            val intent = Intent(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolves = try {
                context.packageManager.resolveActivity(intent, 0)
            } catch (t: Throwable) { null }
            if (route == "exact" && resolves == null) continue
            try {
                context.startActivity(intent)
                DiagLog.log(DiagLog.A11Y, "apOpen route=$route")
                return route
            } catch (t: Throwable) { /* try next */ }
        }
        DiagLog.log(DiagLog.A11Y, "apOpen route=failed")
        ImportantPopupHub.show(
            context, "ap_open_failed",
            "Could not open Settings",
            PermissionWarningLogic.AP_STEPS)
        return "failed"
    }

    /** AP message as a readable popup with X (never toast),
     *  with the honest choice + steps + opener action. */
    fun showPopup(context: Context) {
        ImportantPopupHub.show(
            context, "advanced_protection",
            PermissionWarningLogic.AP_POPUP_TITLE,
            PermissionWarningLogic.AP_POPUP_BODY + "\n\n" +
                PermissionWarningLogic.AP_STEPS,
            actionLabel =
                PermissionWarningLogic.AP_POPUP_ACTION,
            glyph = Glyph.LOCK
        ) { openSettings(context) }
    }

    fun probe(context: Context): Probe {
        // Restriction true is proof AP is on, whichever route.
        if (viaUserRestriction(context) == true) return Probe.ON
        return when (viaManager(context)) {
            true -> Probe.ON
            // Manager conclusively says off.
            false -> Probe.OFF
            // Class absent = OS without Advanced Protection.
            null -> if (managerClass == null && managerClassTried) {
                Probe.OFF
            } else {
                Probe.PROBE_FAIL
            }
        }
    }

    /** AdvancedProtectionManager.isAdvancedProtectionEnabled()
     *  via reflection (class + service name + method name are
     *  all looked up at runtime, nothing compile-time).
     *  Null = inconclusive (class absent, no manager instance,
     *  or no known method returned a Boolean). */
    private fun viaManager(context: Context): Boolean? {
        val cls = managerClass ?: run {
            if (managerClassTried) return null
            managerClassTried = true
            try {
                Class.forName(
                    "android.security.advancedprotection." +
                        "AdvancedProtectionManager"
                ).also { managerClass = it }
            } catch (t: Throwable) {
                return null
            }
        }
        val manager: Any = try {
            // Context.getSystemService(Class) reflected, so no
            // compile-time reference to the AP class is needed.
            Context::class.java
                .getMethod("getSystemService", Class::class.java)
                .invoke(context, cls)
        } catch (t: Throwable) {
            null
        } ?: try {
            context.getSystemService("advanced_protection")
        } catch (t: Throwable) {
            null
        } ?: return null
        for (name in listOf(
            "isAdvancedProtectionEnabled",
            "getAdvancedProtectionEnabled",
            "isEnabled"
        )) {
            try {
                val v = manager.javaClass
                    .getMethod(name).invoke(manager)
                if (v is Boolean) return v
            } catch (t: Throwable) {
                // try next name
            }
        }
        return null
    }

    /** AP sets DISALLOW_NON_TOOL_ACCESSIBILITY_SERVICES.
     *  Field value reflected if present; literal fallback
     *  follows the UserManager "no_*" naming pattern. True is
     *  proof; false/null is inconclusive on its own (a wrong
     *  key reads false), so only the manager can prove OFF. */
    fun restrictionPresent(context: Context): Boolean =
        viaUserRestriction(context) == true

    private fun viaUserRestriction(context: Context): Boolean? {
        val um = try {
            context.getSystemService(UserManager::class.java)
        } catch (t: Throwable) {
            null
        } ?: return null
        val key = try {
            UserManager::class.java
                .getField("DISALLOW_NON_TOOL_ACCESSIBILITY_SERVICES")
                .get(null) as? String
        } catch (t: Throwable) {
            null
        } ?: "no_non_tool_accessibility_services"
        return try {
            um.hasUserRestriction(key)
        } catch (t: Throwable) {
            null
        }
    }
}

/**
 * One shared permission snapshot for toast + Setup + Home +
 * Repair. Raw Android reads here; all decisions in the pure
 * [PermissionWarningLogic]. Structure-only diagnostics.
 */
object PermissionSnapshot {

    private val _flow =
        MutableStateFlow<PermissionWarningLogic.Snapshot?>(null)
    val flow: StateFlow<PermissionWarningLogic.Snapshot?> = _flow

    /** Raw readings, no timing decisions applied. */
    fun readReadings(
        context: Context
    ): Pair<PermissionWarningLogic.Reading,
        PermissionWarningLogic.Reading> {
        val pkg = context.packageName
        // Notification listener.
        val nlsFlat = secureString(
            context, "enabled_notification_listeners")
        val nlsGranted = nlsFlat?.let {
            AccessibilityParse.isEnabled(
                it, pkg,
                GravlNotificationListenerService::class.java.name)
        }
        val nlsListed = try {
            androidx.core.app.NotificationManagerCompat
                .getEnabledListenerPackages(context).contains(pkg)
        } catch (t: Throwable) {
            false
        }
        val notification = PermissionWarningLogic.Reading(
            granted = nlsGranted,
            bound = GravlNotificationListenerService.isBound(),
            managerListed = nlsListed
        )
        // Accessibility.
        val a11yFlat = secureString(
            context,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val a11yGranted = a11yFlat?.let {
            AccessibilityParse.isEnabled(
                it, pkg,
                ExpressiveIslandAccessibilityService::class.java
                    .name)
        }
        val apProbe = AdvancedProtection.probe(context)
        val accessibility = PermissionWarningLogic.Reading(
            granted = a11yGranted,
            bound = ExpressiveIslandAccessibilityService.isBound(),
            managerListed = accessibilityManagerListed(context),
            advancedProtection =
                apProbe == AdvancedProtection.Probe.ON,
            apLockdown = AdvancedProtection.lockdown(
                apProbe == AdvancedProtection.Probe.ON,
                AdvancedProtection.restrictionPresent(context),
                Build.VERSION.SDK_INT),
            apProbe = apProbe.diag,
            breakerTripped = try {
                ExpressiveIslandAccessibilityService
                    .fastUnbindTripped(context)
            } catch (t: Throwable) {
                false
            }
        )
        return notification to accessibility
    }

    /** Instant snapshot (classify only, no grace timing).
     *  CHECKING here resolves via the coordinator chain. */
    fun readInstant(
        context: Context
    ): PermissionWarningLogic.Snapshot {
        val (nls, a11y) = readReadings(context)
        return build(
            context,
            PermissionWarningLogic.classify(
                PermissionWarningLogic.Kind.NOTIFICATION, nls),
            PermissionWarningLogic.classify(
                PermissionWarningLogic.Kind.ACCESSIBILITY, a11y),
            a11y
        )
    }

    internal fun build(
        context: Context,
        notification: PermissionWarningLogic.State,
        accessibility: PermissionWarningLogic.State,
        a11yReading: PermissionWarningLogic.Reading
    ): PermissionWarningLogic.Snapshot =
        PermissionWarningLogic.Snapshot(
            notification = notification,
            accessibility = accessibility,
            advancedProtection = a11yReading.advancedProtection,
            apProbe = a11yReading.apProbe,
            overlayGranted = try {
                Settings.canDrawOverlays(context)
            } catch (t: Throwable) {
                false
            },
            liveUpdateMirrorOn = try {
                Prefs.init(context); Prefs.liveUpdateMirror
            } catch (t: Throwable) {
                false
            },
            breakerTripped = a11yReading.breakerTripped,
            sdkInt = android.os.Build.VERSION.SDK_INT,
            masterEnabled = try {
                Prefs.init(context); Prefs.masterEnabled
            } catch (t: Throwable) {
                false
            }
        )

    internal fun publish(
        snapshot: PermissionWarningLogic.Snapshot
    ) {
        _flow.value = snapshot
    }

    /** Null = never written or read failed => UNKNOWN upstream,
     *  never treated as revoked. */
    private fun secureString(
        context: Context, key: String
    ): String? = try {
        Settings.Secure.getString(context.contentResolver, key)
    } catch (t: Throwable) {
        null
    }

    /** AccessibilityManager enabled list: system-side proof the
     *  service is enabled, overrides a settings-string parse
     *  miss. Listed-but-unbound still goes through bind grace. */
    private fun accessibilityManagerListed(
        context: Context
    ): Boolean = try {
        val am = context.getSystemService(
            AccessibilityManager::class.java)
        val cls = ExpressiveIslandAccessibilityService::class.java
            .name
        am?.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo
                .FEEDBACK_ALL_MASK
        )?.any { info ->
            val si = info.resolveInfo?.serviceInfo
            si != null && si.packageName == context.packageName &&
                (si.name == cls ||
                    si.name == "." + cls.substringAfterLast('.'))
        } == true
    } catch (t: Throwable) {
        false
    }
}

/**
 * Resume warning coordinator: feeds fresh readings into the
 * pure episodes, schedules ONE delayed recheck chain
 * (0/600/1500/3000/5000ms, no polling), warns once per
 * episode after grace/confirm (readable popup with X,
 * never a toast), throttled across restarts.
 * Replaces the old synchronous ON_RESUME toast that fired
 * before the async bind could land.
 */
object PermissionWarningCoordinator {

    private const val PREFS = "perm_warning"
    private const val KEY_LAST_TOAST = "last_toast_key"
    private const val KEY_LAST_TOAST_AT = "last_toast_at_ms"
    private const val MAX_CHAIN_STEPS = 8

    private val handler = Handler(Looper.getMainLooper())
    private val notificationEpisode =
        PermissionWarningLogic.Episode(
            PermissionWarningLogic.Kind.NOTIFICATION)
    private val accessibilityEpisode =
        PermissionWarningLogic.Episode(
            PermissionWarningLogic.Kind.ACCESSIBILITY)
    private var generation = 0
    private var lastDiagLine = ""

    /** Call on every ON_RESUME (setup complete only). Cancels
     *  any previous chain: always a single delayed chain. */
    fun onResume(context: Context) {
        val app = context.applicationContext
        generation++
        val gen = generation
        handler.removeCallbacksAndMessages(null)
        step(app, gen, 0)
    }

    private fun step(context: Context, gen: Int, stepIndex: Int) {
        if (gen != generation) return
        val now = SystemClock.elapsedRealtime()
        val (nls, a11y) = PermissionSnapshot.readReadings(context)
        val nlsDecision = notificationEpisode.onReading(nls, now)
        val a11yDecision =
            accessibilityEpisode.onReading(a11y, now)
        val snapshot = PermissionSnapshot.build(
            context, nlsDecision.state, a11yDecision.state, a11y)
        PermissionSnapshot.publish(snapshot)
        val line = snapshot.diagLine()
        if (line != lastDiagLine) {
            lastDiagLine = line
            DiagLog.log(DiagLog.A11Y, line)
        }
        maybeWarn(
            context, PermissionWarningLogic.Kind.NOTIFICATION,
            nlsDecision)
        maybeWarn(
            context, PermissionWarningLogic.Kind.ACCESSIBILITY,
            a11yDecision)
        val delay = listOfNotNull(
            nlsDecision.nextRecheckDelayMs,
            a11yDecision.nextRecheckDelayMs
        ).minOrNull()
        if (delay != null && stepIndex < MAX_CHAIN_STEPS) {
            handler.postDelayed({
                // v447: delayed steps escaped LaunchGuard —
                // a throw at +600/1500ms was an uncaught
                // main-thread crash ~1s after Home.
                LaunchGuard.run("permWarn-step") {
                    step(context, gen, stepIndex + 1)
                }
            }, delay)
        }
    }

    private fun maybeWarn(
        context: Context,
        kind: PermissionWarningLogic.Kind,
        decision: PermissionWarningLogic.Decision
    ) {
        val prefs = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (t: Throwable) {
            null
        }
        if (decision.state ==
            PermissionWarningLogic.State.GRANTED_BOUND
        ) {
            // Episode over: a future revoke must warn again,
            // throttle must not swallow it.
            try {
                val last = try { prefs?.all?.get(KEY_LAST_TOAST) as? String } catch (t: Throwable) { null }
                if (last != null &&
                    last.startsWith(kind.name + ":")
                ) {
                    prefs?.edit()?.remove(KEY_LAST_TOAST)
                        ?.remove(KEY_LAST_TOAST_AT)?.apply()
                }
            } catch (t: Throwable) { /* ignore */ }
            return
        }
        decision.toast ?: return
        // No warning toasts during first-run setup; the
        // snapshot still updates Setup live.
        val setupDone = try {
            Prefs.init(context); Prefs.setupComplete
        } catch (t: Throwable) {
            false
        }
        if (!setupDone) {
            when (kind) {
                PermissionWarningLogic.Kind.NOTIFICATION ->
                    notificationEpisode.clearToasted()
                PermissionWarningLogic.Kind.ACCESSIBILITY ->
                    accessibilityEpisode.clearToasted()
            }
            return
        }
        val key = PermissionWarningLogic.toastKey(
            kind, decision.state)
        val nowWall = System.currentTimeMillis()
        val allowed = PermissionWarningLogic.toastAllowed(
            key, nowWall,
            // v447 type-safe: wrong-type legacy value must
            // never ClassCast on the delayed step.
            (try {
                prefs?.all?.get(KEY_LAST_TOAST) as? String
            } catch (t: Throwable) { null }),
            (try {
                (prefs?.all?.get(KEY_LAST_TOAST_AT)
                    as? Number)?.toLong()
            } catch (t: Throwable) { null }) ?: 0L
        )
        DiagLog.log(
            DiagLog.A11Y,
            "permWarn kind=$kind state=${decision.state} " +
                "toast=${if (allowed) "shown" else "throttled"}")
        if (!allowed) return
        try {
            prefs?.edit()?.putString(KEY_LAST_TOAST, key)
                ?.putLong(KEY_LAST_TOAST_AT, nowWall)?.apply()
        } catch (t: Throwable) { /* ignore */ }
        // Important message: readable popup with X, never
        // a toast. Episode + persisted throttle above keep
        // it once per episode; hub dedupes by key too.
        val (title, body, action) = when (decision.state) {
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED -> Triple(
                PermissionWarningLogic.AP_POPUP_TITLE,
                PermissionWarningLogic.AP_POPUP_BODY + "\n\n" +
                    PermissionWarningLogic.AP_STEPS,
                PermissionWarningLogic.AP_POPUP_ACTION)
            PermissionWarningLogic.State.GRANTED_NOT_BOUND ->
                Triple(
                    "Turn ${kind.label} off, then on",
                    "Mohnish Island needs ${kind.label}. " +
                        "Open phone Settings, turn it off, " +
                        "then on again.",
                    "Open Settings")
            else -> Triple(
                "Mohnish Island needs ${kind.label}",
                "Turn it on in phone Settings so the " +
                    "island can work.",
                "Open Settings")
        }
        ImportantPopupHub.show(
            context, "perm_warn:$key", title, body,
            actionLabel = action,
            glyph = if (decision.state ==
                PermissionWarningLogic.State
                    .ADVANCED_PROTECTION_LIMITED
            ) Glyph.LOCK else Glyph.INFO
        ) {
            if (decision.state ==
                PermissionWarningLogic.State
                    .ADVANCED_PROTECTION_LIMITED
            ) {
                AdvancedProtection.openSettings(context)
            } else {
                try {
                    context.startActivity(
                        Intent(
                            if (kind ==
                                PermissionWarningLogic.Kind
                                    .ACCESSIBILITY
                            ) {
                                Settings
                                    .ACTION_ACCESSIBILITY_SETTINGS
                            } else {
                                Settings
                                    .ACTION_NOTIFICATION_LISTENER_SETTINGS
                            }
                        ).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (t: Throwable) { /* stay */ }
            }
        }
    }
}
