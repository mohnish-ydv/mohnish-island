package com.mohnish.island

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Per-app rules, permission repair, settings backup.
// Toolbox tab lives in ToolboxSettings.kt.

@Composable
fun PerAppPage(refresh: Int, onBack: () -> Unit, onPickApps: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    var fullscreen by remember(refresh) {
        mutableStateOf(Prefs.hideInFullscreen)
    }
    var dnd by remember(refresh) { mutableStateOf(Prefs.respectDnd) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Per-app rules", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Hide island in apps",
                if (Prefs.hiddenApps.isEmpty()) "None chosen"
                else "${Prefs.hiddenApps.size} apps",
                trailing = {
                    GlyphIcon(
                        Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp
                    )
                }
            ) { onPickApps() }
            SettingsRow(
                "Hide in fullscreen & games", null,
                trailing = {
                    BlueSwitch(fullscreen) {
                        fullscreen = it
                        Prefs.hideInFullscreen = it
                        OverlayController.refreshVisibility()
                    }
                }
            )
            SettingsRow(
                "Hide in Do Not Disturb", "Calls still show",
                trailing = {
                    BlueSwitch(dnd) {
                        dnd = it
                        Prefs.respectDnd = it
                        OverlayController.refreshVisibility()
                    }
                }
            )
        }
        SectionHeader("Tap on pill")
        SettingsCard {
            if (Prefs.hiddenApps.isEmpty()) {
                Text(
                    "Choose apps above to set tap action.",
                    color = SettingsMuted,
                    fontSize = DesignTokens.BodySp.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                Prefs.hiddenApps.sorted().forEach { pkg ->
                    val label = remember(pkg) {
                        try {
                            context.packageManager
                                .getApplicationLabel(
                                    context.packageManager
                                        .getApplicationInfo(pkg, 0)
                                ).toString()
                        } catch (e: Exception) { pkg }
                    }
                    val action = Prefs.appTapAction(pkg)
                    SettingsRow(
                        label,
                        when (action) {
                            "open" -> "Tap opens app"
                            "none" -> "Tap does nothing"
                            else -> "Tap expands"
                        },
                        trailing = {
                            GlyphIcon(
                                Glyph.CHEVRON_RIGHT,
                                SettingsChevron, 20.dp
                            )
                        }
                    ) {
                        val next = when (action) {
                            "expand" -> "open"
                            "open" -> "none"
                            else -> "expand"
                        }
                        Prefs.setAppTapAction(pkg, next)
                        tick++
                    }
                }
            }
        }
    }
}

@Composable
fun RepairPage(refresh: Int, onBack: () -> Unit, onSetup: () -> Unit) {
    val context = LocalContext.current
    fun open(intent: Intent) {
        try {
            context.startActivity(
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) { /* ignore */ }
    }
    // Shared permission snapshot (v4.2.43): Repair shows
    // exactly what the toast/Setup/Home decided, live-updated
    // by the recheck chain + bound flow — no stale reads, no
    // false "Fix" while a bind is still landing.
    val liveSnapshot by PermissionSnapshot.flow.collectAsState()
    val a11yBoundFlow by ExpressiveIslandAccessibilityService
        .boundFlow.collectAsState()
    val instantSnapshot = remember(refresh) {
        PermissionSnapshot.readInstant(context)
    }
    var liveMirror by remember(refresh) {
        mutableStateOf(Prefs.liveUpdateMirror)
    }
    val rawSnapshot = liveSnapshot ?: instantSnapshot
    val snapshot = (if (a11yBoundFlow) {
        rawSnapshot.copy(
            accessibility =
                PermissionWarningLogic.State.GRANTED_BOUND)
    } else rawSnapshot).copy(liveUpdateMirrorOn = liveMirror)
    val limited = snapshot.accessibilityLimited
    val a11yOk = snapshot.accessibility ==
        PermissionWarningLogic.State.GRANTED_BOUND
    val batteryOk = remember(refresh) {
        val pm = context.getSystemService(
            android.os.PowerManager::class.java
        )
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    val shizukuOk = remember(refresh) { ShizukuHelper.isReady() }
    val items = snapshot.repairItems(batteryOk, shizukuOk)
    fun toggleLiveMirror(on: Boolean) {
        liveMirror = on
        Prefs.liveUpdateMirror = on
        LiveMirror.refresh()
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader(
            "Permissions",
            subtitle = if (limited) "Limited mode"
            else PermissionHealthLogic.summary(items),
            onBack = onBack
        )
        SettingsCard {
            items.forEach { item ->
                SettingsRow(
                    item.title, item.hint.ifBlank { null },
                    trailing = {
                        // AP context row (justified): only
                        // shown in limited mode, where this
                        // switch is the survival action.
                        // Canonical home is Features.
                        if (item.key == "live_update") {
                            BlueSwitch(liveMirror) {
                                toggleLiveMirror(it)
                            }
                        } else {
                            StatusChip(
                                granted = item.state ==
                                    PermissionHealthLogic.State.OK,
                                reconnect =
                                    (item.key == "a11y" &&
                                        snapshot.accessibility ==
                                        PermissionWarningLogic.State
                                            .GRANTED_NOT_BOUND) ||
                                        (item.key == "listener" &&
                                            snapshot.notification ==
                                            PermissionWarningLogic
                                                .State
                                                .GRANTED_NOT_BOUND),
                                optional = item.state ==
                                    PermissionHealthLogic.State.OFF,
                                limited = item.key == "a11y" &&
                                    limited
                            )
                        }
                    }
                ) {
                    when (item.key) {
                        "live_update" ->
                            toggleLiveMirror(!liveMirror)
                        "listener" -> open(
                            Intent(
                                Settings
                                    .ACTION_NOTIFICATION_LISTENER_SETTINGS
                            )
                        )
                        // Under AP lockdown the row is greyed
                        // out in phone Settings. Never a dead
                        // tap: show the honest AP choice popup.
                        "a11y" -> if (limited) {
                            AdvancedProtection.showPopup(context)
                        } else open(
                            Intent(
                                Settings.ACTION_ACCESSIBILITY_SETTINGS
                            )
                        )
                        "overlay" -> open(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse(
                                    "package:${context.packageName}"
                                )
                            )
                        )
                        "battery" -> open(
                            Intent(
                                Settings
                                    .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse(
                                    "package:${context.packageName}"
                                )
                            )
                        )
                        "shizuku" -> {
                            if (ShizukuHelper.isRunning() &&
                                !ShizukuHelper.isReady()
                            ) {
                                ShizukuHelper.requestPermission()
                            } else {
                                ImportantPopupHub.show(
                                    context, "start_shizuku",
                                    "Start Shizuku first",
                                    "Open Shizuku and start it, " +
                                        "then come back.")
                            }
                        }
                    }
                }
            }
        }
        if (RepairCopyLogic.isXiaomi(
                android.os.Build.MANUFACTURER,
                android.os.Build.BRAND)
        ) {
            // HyperOS duplicate honesty, auto-expanded on
            // Xiaomi (v4.2.60): floating notifications are a
            // per-app system toggle we cannot block.
            Spacer(Modifier.height(DesignTokens.SectionGapDp.dp))
            SectionHeader("Xiaomi / HyperOS")
            SettingsCard {
                Text(
                    RepairCopyLogic.XIAOMI_REPAIR_TITLE,
                    color = SettingsText,
                    fontSize = DesignTokens.BodySp.sp,
                    fontWeight = androidx.compose.ui.text
                        .font.FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                Text(
                    RepairCopyLogic.XIAOMI_REPAIR_BODY,
                    color = SettingsMuted,
                    fontSize = DesignTokens.BodySp.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                SettingsRow("Open app settings", null) {
                    open(
                        Intent(
                            Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse(
                                "package:${context.packageName}"
                            )
                        )
                    )
                }
            }
        }
        if (limited) {
            // Advanced Protection survival: explanation +
            // step-0 check replace the off/on repair steps.
            Spacer(Modifier.height(DesignTokens.SectionGapDp.dp))
            SectionHeader("Advanced Protection")
            SettingsCard {
                Text(
                    PermissionWarningLogic.AP_EXPLANATION,
                    color = SettingsMuted,
                    fontSize = DesignTokens.BodySp.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                Text(
                    PermissionWarningLogic.AP_STEPS,
                    color = SettingsMuted, fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                SettingsRow(
                    PermissionWarningLogic.AP_POPUP_ACTION,
                    "Then tap Advanced Protection"
                ) {
                    // Exact candidate if it resolves, else
                    // Security settings. Return re-detects
                    // via ON_RESUME; then Accessibility on.
                    AdvancedProtection.openSettings(context)
                }
            }
        } else if (snapshot.breakerTripped || !a11yOk) {
            // v4.2.41 fast-unbind repair, in order, with the
            // Advanced Protection check first (step 0): if AP
            // is on, steps 1-7 cannot work.
            Spacer(Modifier.height(DesignTokens.SectionGapDp.dp))
            SectionHeader(
                if (snapshot.breakerTripped) {
                    "Accessibility keeps turning off"
                } else "Fix in order")
            SettingsCard {
                SettingsRow(
                    "0 · Advanced Protection",
                    if (snapshot.apProbe == "probe-fail") {
                        "Could not check — if the Accessibility " +
                            "row is greyed out, it may be on"
                    } else if (snapshot.advancedProtection) {
                        // AP on, not lockdown (Android 16):
                        // normal steps below still work.
                        "On — steps below still work"
                    } else {
                        "Off"
                    }
                ) {
                    AdvancedProtection.openSettings(context)
                }
                A11yBindLogic.repairSteps.forEachIndexed { i, step ->
                    SettingsRow(
                        step,
                        if (i == A11yBindLogic.repairSteps.lastIndex) {
                            if (a11yOk) "On now — keep watching"
                            else "Not on yet"
                        } else null
                    ) {
                        when (i) {
                            0 -> KeepAliveGuide
                                .openRestrictedSettings(context)
                            1 -> KeepAliveGuide.openBattery(context)
                            2 -> KeepAliveGuide
                                .openAutoLaunch(context)
                            3 -> KeepAliveGuide
                                .openCleanupException(context)
                            4 -> KeepAliveGuide
                                .openPauseUnused(context)
                            5 -> open(
                                Intent(
                                    Settings
                                        .ACTION_ACCESSIBILITY_SETTINGS))
                            else -> { }
                        }
                    }
                }
                // ColorOS kills unpinned apps from Recents;
                // repairSteps has no lock step, add it here.
                SettingsRow(
                    "8 · Lock in Recents",
                    "Recents → long-press Mohnish Island → Lock"
                ) { }
            }
        }
        val hint = PermissionHealthLogic.restrictedHint(
            Build.VERSION.SDK_INT
        )
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(DesignTokens.SectionGapDp.dp))
            SettingsCard {
                // Restricted-settings advice is wrong under
                // Advanced Protection; rows stay, hint goes.
                if (!limited) {
                    Text(
                        hint, color = SettingsMuted,
                    fontSize = DesignTokens.BodySp.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
                SettingsRow("Open app info", null) {
                    open(
                        Intent(
                            Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse(
                                "package:${context.packageName}"
                            )
                        )
                    )
                }
                SettingsRow("Full setup", null) { onSetup() }
            }
        }
        // OTP only fires on a fresh code notification;
        // users fixing Accessibility need a way to test.
        Spacer(Modifier.height(DesignTokens.SectionGapDp.dp))
        SettingsCard {
            Text(
                "Test your OTP: send yourself a new OTP. " +
                    "Only a fresh notification with a code " +
                    "shows the OTP pill — old ones do not.",
                color = SettingsMuted,
                fontSize = DesignTokens.BodySp.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
        Spacer(Modifier.height(DesignTokens.SectionGapDp.dp))
        SectionHeader("Check a notification")
        NotificationCheckCard()
    }
}

/** Try-a-notification + Why-didn't-show (v4.2.77).
 *  Sample text stays on this screen only: it is explained
 *  by [TryNotificationLogic] and never stored or logged. */
@Composable
private fun NotificationCheckCard() {
    val context = LocalContext.current
    // Exact packages: a look-alike must not earn a branded
    // stage card (same rule as IndiaStageParser).
    val apps = listOf(
        "Zomato" to "com.application.zomato",
        "Swiggy" to "in.swiggy.android",
        "Blinkit" to "com.grofers.customerapp",
        "Amazon" to "in.amazon.mshop.android.shopping",
        "Uber" to "com.ubercab",
        "Other" to ""
    )
    var appIndex by remember { mutableIntStateOf(0) }
    var sample by remember { mutableStateOf("") }
    var result by remember {
        mutableStateOf<TryNotificationLogic.Explanation?>(null)
    }
    var diagnosis by remember {
        mutableStateOf<WhyDidntShowLogic.Diagnosis?>(null)
    }
    SettingsCard {
        Text(
            "Paste a notification. See what the island " +
                "would do.",
            color = SettingsMuted,
            fontSize = DesignTokens.BodySp.sp,
            lineHeight = 20.sp,
            modifier = Modifier.padding(top = 12.dp)
        )
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            apps.forEachIndexed { i, (label, _) ->
                val selected = i == appIndex
                Text(
                    label,
                    color = if (selected) Color.White
                        else SettingsText,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (selected) SettingsBlue
                            else SettingsChipBg)
                        .clickable {
                            appIndex = i
                            result = null
                            diagnosis = null
                        }
                        .padding(
                            horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        SettingsSearchField(sample, "Notification text") {
            sample = it
            result = null
        }
        Spacer(Modifier.height(10.dp))
        PrimaryButton("Check", height = 48) {
            result = TryNotificationLogic.explain(
                apps[appIndex].second, "", sample)
        }
        result?.let { r ->
            // Actual resulting card (v4.2.78): production
            // IslandCard rendering of the parsed stage
            // card, not a mock.
            r.stageCard?.let { india ->
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().height(132.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color.Black)
                ) {
                    IslandCard(
                        CardData(
                            type = CardType.LIVE_UPDATE,
                            id = "try_preview",
                            title = india.headline,
                            subtitle = india.detail,
                            accent = Color(0xFF64D2FF),
                            isPreview = true,
                            extra = mapOf(
                                "tier" to "INDIA_STAGE",
                                "indiaProvider" to
                                    india.provider.name,
                                "indiaCategory" to
                                    india.category.name,
                                "category" to
                                    india.category.name,
                                "indiaStage" to india.stage.name,
                                "stageIndex" to
                                    india.stageIndex.toString(),
                                "stageCount" to
                                    india.stageCount.toString(),
                                "stageLabel" to india.stageLabel,
                                "etaMinutes" to
                                    (india.etaMinutes
                                        ?.toString() ?: ""),
                                "etaClock" to
                                    (india.etaClock ?: ""),
                                "plate" to (india.plate ?: ""),
                                "platform" to
                                    (india.platform ?: ""),
                                "delayMinutes" to
                                    (india.delayMinutes
                                        ?.toString() ?: ""),
                                "nextStop" to
                                    (india.nextStop ?: ""),
                                "lineName" to
                                    (india.lineName ?: ""),
                                "trainNumber" to
                                    (india.trainNumber ?: ""),
                                "terminal" to
                                    india.isTerminal.toString())),
                        condensed = false, isTop = true)
                }
            }
            Text(
                r.title,
                color = SettingsText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 14.dp)
            )
            r.reasons.forEach { reason ->
                Text(
                    "• $reason",
                    color = SettingsMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        SettingsRow(
            "Why didn't it show?",
            "Check the real settings now"
        ) {
            diagnosis = diagnoseWhyDidntShow(
                context, apps[appIndex].second)
        }
        diagnosis?.let { d ->
            Text(
                d.primary.title,
                color = SettingsText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                d.primary.body,
                color = SettingsMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )
            Text(
                d.primary.action,
                color = SettingsMuted,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(
                    top = 4.dp, bottom = 12.dp)
            )
            if (d.blockers.size > 1) {
                Text(
                    "Also: " + d.blockers.drop(1)
                        .joinToString(", ") { it.title },
                    color = SettingsMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
        }
    }
}

/** Real gate reads for [WhyDidntShowLogic]: master switch,
 *  notification access + bound state, Accessibility bound,
 *  Advanced Protection limit, hidden-app and per-app
 *  notification rules, and live Do Not Disturb. Per-
 *  notification history (duplicate/filtered/dismissed) is
 *  not retained, so those gates stay false rather than
 *  guessing. */
private fun diagnoseWhyDidntShow(
    context: android.content.Context, pkg: String
): WhyDidntShowLogic.Diagnosis {
    Prefs.init(context)
    val (nls, a11y) = PermissionSnapshot.readReadings(context)
    val apLimited = PermissionWarningLogic.classify(
        PermissionWarningLogic.Kind.ACCESSIBILITY, a11y
    ) == PermissionWarningLogic.State
        .ADVANCED_PROTECTION_LIMITED
    val dndOn = try {
        val nm = context.getSystemService(
            android.app.NotificationManager::class.java)
        val filter = nm?.currentInterruptionFilter
            ?: android.app.NotificationManager
                .INTERRUPTION_FILTER_UNKNOWN
        filter != android.app.NotificationManager
            .INTERRUPTION_FILTER_ALL &&
            filter != android.app.NotificationManager
                .INTERRUPTION_FILTER_UNKNOWN
    } catch (e: Exception) { false }
    return WhyDidntShowLogic.diagnose(
        WhyDidntShowLogic.Gates(
            masterEnabled = Prefs.masterEnabled,
            notificationAccessGranted =
                nls.effectiveGranted == true,
            notificationAccessBound = nls.bound,
            advancedProtectionLimited = apLimited,
            accessibilityBound = a11y.bound,
            perAppHidden = pkg.isNotEmpty() &&
                pkg in Prefs.hiddenApps,
            integrationEnabled = Prefs.notificationsEnabled &&
                (pkg.isEmpty() ||
                    Prefs.notificationAppAllowed(pkg)),
            dndOn = dndOn,
            dndBlocksIsland = Prefs.respectDnd,
            ownNotification = pkg.isNotEmpty() &&
                pkg == context.packageName
        )
    )
}

@Composable
fun BackupPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                val (text, skipped) =
                    Prefs.exportBackupFull(context)
                val stream = context.contentResolver
                    .openOutputStream(uri)
                if (stream == null) {
                    status = "Could not save"
                } else {
                    stream.use { it.write(text.toByteArray()) }
                    status = if (skipped == 0) "Saved"
                    else "Saved. $skipped large file(s) " +
                        "were too big for the backup."
                }
            } catch (e: Exception) {
                status = "Could not save"
            }
        }
    }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                // Bounded read: never load an unbounded file.
                val bytes = context.contentResolver
                    .openInputStream(uri)?.use { input ->
                        val buf = ByteArray(8192)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > BackupLogic.MAX_BYTES) {
                                return@use null
                            }
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                if (bytes == null) {
                    status = "File too large"
                } else {
                    val result = Prefs.importBackup(
                        String(bytes, Charsets.UTF_8), context)
                    status = if (result != null) {
                        // Reconcile services + countdown with
                        // the restored settings immediately.
                        IslandState.bumpCalibration()
                        IslandState.refreshMaster()
                        IslandState.bumpAlertColours()
                        if (Prefs.masterEnabled) {
                            IslandService.start(context)
                            OverlayController.attach(context)
                        } else {
                            IslandService.stop(context)
                        }
                        HeadsUpBlock.reapply(
                            context, "backup-restore",
                            force = true)
                        CountdownSource.check(context)
                        OverlayController.refreshVisibility()
                        "Restored ${result.count} settings" +
                            if (result.filesRestored > 0) {
                                " and ${result.filesRestored} files"
                            } else "" +
                            if (result.paymentNeedsConfirm) {
                                ". Payment is off — turn it " +
                                    "on in Notifications to " +
                                    "confirm."
                            } else ""
                    } else "Not a Mohnish Island backup"
                }
            } catch (e: Exception) {
                status = "Could not read file"
            }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Backup", onBack = onBack)
        SettingsCard {
            Text(
                "One file with your settings, toolbox, " +
                    "QR codes and categories, pins, presets " +
                    "and per-app rules. QR logos and shared " +
                    "files are inside too. Photos and " +
                    "documents saved to Gallery or Documents " +
                    "stay on the phone, and Bluetooth device " +
                    "rules are not copied.",
                color = SettingsMuted,
                fontSize = DesignTokens.BodySp.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            SettingsRow("Save backup", null) {
                saveLauncher.launch("mohnish-island-backup.json")
            }
            SettingsRow("Share backup", null) {
                try {
                    val (text, skipped) =
                        Prefs.exportBackupFull(context)
                    val dir = java.io.File(
                        context.cacheDir, "backup"
                    ).apply { mkdirs() }
                    val file = java.io.File(
                        dir, "mohnish-island-backup.json"
                    )
                    file.writeText(text)
                    val uri = androidx.core.content.FileProvider
                        .getUriForFile(
                            context,
                            "${context.packageName}.scannerfiles",
                            file
                        )
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(
                            Intent.EXTRA_SUBJECT,
                            "Mohnish Island backup"
                        )
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    context.startActivity(
                        Intent.createChooser(send, "Share backup")
                            .addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent
                                        .FLAG_GRANT_READ_URI_PERMISSION
                            )
                    )
                    if (skipped > 0) {
                        status = "$skipped large file(s) " +
                            "were too big for the backup."
                    }
                } catch (e: Exception) {
                    status = "Could not share"
                }
            }
            SettingsRow("Restore backup", null) {
                openLauncher.launch(arrayOf("*/*"))
            }
            if (status.isNotBlank()) {
                Text(
                    status, color = SettingsMuted,
                    fontSize = DesignTokens.BodySp.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }
}
