package com.mohnish.island

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val SettingsBlue = Color(0xFF2F7DF6)
val SettingsBg = Color.White
val SettingsMuted = Color(0xFF667085)
val SettingsText = Color(0xFF111318)
val SettingsChevron = Color(0xFF98A2B3)
val SettingsChipBg = Color(0xFFF1F3F6)
val SettingsCardBg = Color(0xFFF7F8FA)
val SettingsGreen = Color(0xFF12B95E)
val SettingsAmber = Color(0xFFE8930C)

enum class Page {
    SETUP, HOME, APPEARANCE, ADVANCED, HELP, SUPPORTED, SHORTCUTS,
    ACTION_SINGLE, ACTION_LONG, APP_PICKER, NOTIFICATIONS, NOTIF_APPS,
    CAPSULE, CALIBRATION, PROFILE_PORTRAIT, PROFILE_LANDSCAPE,
    PROFILE_UNFOLDED_PORTRAIT, PROFILE_UNFOLDED_LANDSCAPE, BLUETOOTH,
    PROGRESS_APPS, ACCESSIBILITY_WHY
}

@Composable
fun SettingsRoot() {
    val context = LocalContext.current
    var page by remember {
        mutableStateOf(if (Prefs.setupComplete) Page.HOME else Page.SETUP)
    }
    var whyFromHelp by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh++
                if (Prefs.masterEnabled) {
                    IslandService.start(context)
                    OverlayController.attach(context)
                }
                // Warn if permissions revoked
                if (Prefs.setupComplete &&
                    !ExpressiveIslandAccessibilityService.isEnabled(context) &&
                    !Settings.canDrawOverlays(context)
                ) {
                    Toast.makeText(
                        context,
                        "Mohnish Island needs Accessibility or Show over apps.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                // NOTE (v4.2.1 UI simplify, auditor flag 3): permission
                // requests are deliberately NOT deferred — MainActivity
                // and this resume path keep requesting exactly as before
                // so cold-start detection cannot regress.
                if (Build.VERSION.SDK_INT >= 31 &&
                    context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    (context as? android.app.Activity)?.requestPermissions(
                        arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 101
                    )
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalTextStyle provides
            TextStyle(fontFamily = IslandFont, color = SettingsText)
    ) {
    Box(Modifier.fillMaxSize().background(SettingsBg)) {
        when (page) {
            Page.SETUP -> SetupPage(
                refresh,
                onDone = {
                    Prefs.setupComplete = true
                    HeadsUpBlock.reconcile(context, "setup-continue")
                    page = Page.HOME
                },
                onBack = if (Prefs.setupComplete) ({ page = Page.HOME }) else null,
                onWhyAccessibility = { whyFromHelp = false; page = Page.ACCESSIBILITY_WHY }
            )
            Page.ACCESSIBILITY_WHY -> AccessibilityWhyPage {
                page = if (whyFromHelp) Page.HELP else Page.SETUP
            }
            Page.HOME -> HomePage(refresh) { page = it }
            Page.APPEARANCE -> AppearancePage(
                refresh, onBack = { page = Page.HOME }
            ) { page = it }
            Page.ADVANCED -> AdvancedPage(refresh, onBack = { page = Page.HOME })
            Page.HELP -> HelpPage(
                onBack = { page = Page.HOME },
                onWhyAccessibility = { whyFromHelp = true; page = Page.ACCESSIBILITY_WHY }
            )
            Page.SUPPORTED -> SupportedAppsPage(refresh, onBack = { page = Page.HOME }) { page = Page.PROGRESS_APPS }
            Page.SHORTCUTS -> ShortcutsPage(refresh, onBack = { page = Page.HOME }) { page = it }
            Page.ACTION_SINGLE -> ActionPickerPage(single = true, onBack = { page = Page.SHORTCUTS }) {
                page = Page.APP_PICKER
            }
            Page.ACTION_LONG -> ActionPickerPage(single = false, onBack = { page = Page.SHORTCUTS }) {
                page = Page.APP_PICKER
            }
            Page.APP_PICKER -> AppPickerPage(
                title = "Choose app",
                selected = setOf(Prefs.launchAppPackage),
                singleSelect = true,
                onBack = { page = Page.SHORTCUTS }
            ) { pkg, _ ->
                Prefs.launchAppPackage = pkg
                page = Page.SHORTCUTS
            }
            Page.NOTIFICATIONS -> NotificationsPage(refresh, onBack = { page = Page.HOME }) {
                page = Page.NOTIF_APPS
            }
            Page.NOTIF_APPS -> AppPickerPage(
                title = "Choose apps",
                selected = Prefs.notificationApps,
                allSelected = !Prefs.notificationAppsConfigured,
                singleSelect = false,
                onBack = { page = Page.NOTIFICATIONS },
                onToggleAll = { allPkgs, enable ->
                    Prefs.notificationApps = NotificationGate.setAll(
                        Prefs.notificationAppsConfigured,
                        Prefs.notificationApps, allPkgs, enable
                    )
                    refresh++
                }
            ) { pkg, allPkgs ->
                // First toggle from unconfigured materialises all-but-one.
                Prefs.notificationApps = NotificationGate.materialiseToggle(
                    Prefs.notificationAppsConfigured,
                    Prefs.notificationApps, allPkgs, pkg
                )
                refresh++
            }
            Page.CAPSULE -> CapsulePage(refresh, onBack = { page = Page.HOME }) {
                page = Page.BLUETOOTH
            }
            Page.CALIBRATION -> CalibrationPage(onBack = { page = Page.APPEARANCE }) { page = it }
            Page.PROFILE_PORTRAIT -> ProfileCalibrationPage("portrait", "Portrait") {
                page = Page.CALIBRATION
            }
            Page.PROFILE_LANDSCAPE -> ProfileCalibrationPage("landscape", "Landscape") {
                page = Page.CALIBRATION
            }
            Page.PROFILE_UNFOLDED_PORTRAIT ->
                ProfileCalibrationPage("unfolded_portrait", "Unfolded Portrait") {
                    page = Page.CALIBRATION
                }
            Page.PROFILE_UNFOLDED_LANDSCAPE ->
                ProfileCalibrationPage("unfolded_landscape", "Unfolded Landscape") {
                    page = Page.CALIBRATION
                }
            Page.BLUETOOTH -> BluetoothPage(refresh) { page = Page.CAPSULE }
            Page.PROGRESS_APPS -> ProgressAppsPage(refresh) { page = Page.SUPPORTED }
        }
    }
    }
}

// ---------- Shared components (typography/spacing tokens) ----------
@Composable
fun PageHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 48.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(SettingsChipBg)
                        .semantics { role = Role.Button; contentDescription = "Back" }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.ARROW_BACK, SettingsText, 22.dp)
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = SettingsText)
        }
        if (subtitle != null) {
            Spacer(Modifier.height(5.dp))
            Text(subtitle, color = SettingsMuted, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
fun SectionHeader(text: String) {
    Text(
        text, color = Color(0xFF8A94A6), fontSize = 12.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp)
    )
}

@Composable
fun SettingsCard(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(16.dp)).background(SettingsCardBg)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        content = content
    )
}

@Composable
fun SettingsRow(
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .then(
                if (onClick != null) Modifier
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onClick() } else Modifier
            )
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = SettingsText)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = SettingsMuted, fontSize = 13.sp, lineHeight = 16.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        } else if (onClick != null) {
            GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
        }
    }
}

@Composable
fun BlueSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Box(
        Modifier.size(width = 46.dp, height = 28.dp)
            .clip(RoundedCornerShape(50))
            .background(if (checked) SettingsBlue else Color(0xFFD0D5DD))
            .semantics {
                role = Role.Switch
                stateDescription = if (checked) "On" else "Off"
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(Color.White))
    }
}

@Composable
fun RadioDot(selected: Boolean) {
    if (selected) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(SettingsBlue),
            contentAlignment = Alignment.Center
        ) { GlyphIcon(Glyph.CHECK, Color.White, 14.dp) }
    } else {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .background(Color(0xFFE8EBF0))
        )
    }
}

@Composable
fun SettingsSearchField(value: String, hint: String, onValueChange: (String) -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(50))
            .background(SettingsChipBg).padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) Text(hint, color = SettingsMuted, fontSize = 14.5.sp)
        BasicTextField(
            value = value, onValueChange = onValueChange,
            textStyle = TextStyle(fontSize = 14.5.sp, color = SettingsText),
            cursorBrush = SolidColor(SettingsBlue),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun PrimaryButton(text: String, height: Int = 56, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(50))
            .background(SettingsBlue)
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
    }
}

/** Permission status chip: ✓ On / Fix › / Reconnect ›. */
@Composable
fun StatusChip(granted: Boolean, reconnect: Boolean = false) {
    Text(
        when {
            reconnect -> "Reconnect ›"
            granted -> "✓ On"
            else -> "Fix ›"
        },
        color = when {
            reconnect -> SettingsAmber
            granted -> SettingsGreen
            else -> SettingsBlue
        },
        fontWeight = FontWeight.Bold, fontSize = 13.5.sp
    )
}

@Composable
fun PreviewButton(onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(SettingsChipBg)
            .semantics { role = Role.Button; contentDescription = "Preview" }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(Glyph.PLAY, SettingsText, 15.dp)
    }
}

// ---------- Permissions (setup) ----------
@Composable
fun SetupPage(
    refresh: Int,
    onDone: () -> Unit,
    onBack: (() -> Unit)?,
    onWhyAccessibility: () -> Unit
) {
    val context = LocalContext.current
    val listenerGranted = remember(refresh) {
        GravlNotificationListenerService.isEnabled(context)
    }
    val listenerBound = remember(refresh) {
        GravlNotificationListenerService.isBound()
    }
    val accessibilityGranted = remember(refresh) {
        ExpressiveIslandAccessibilityService.isEnabled(context)
    }
    val accessibilityBound = remember(refresh) {
        ExpressiveIslandAccessibilityService.isBound()
    }
    val overlayGranted = remember(refresh) { Settings.canDrawOverlays(context) }
    val writeGranted = remember(refresh) { Settings.System.canWrite(context) }
    val shizukuReady = remember(refresh) { ShizukuHelper.isReady() }
    val shizukuRunning = remember(refresh) { ShizukuHelper.isRunning() }
    val firstRun = !Prefs.setupComplete

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
        PageHeader(
            if (firstRun) "Set up Mohnish Island" else "Permissions",
            onBack = onBack
        )
        SectionHeader("NEEDED")
        SettingsCard {
            SettingsRow(
                "Notification access",
                if (listenerGranted && !listenerBound)
                    "Tap, turn off, turn on again"
                else "See music, calls & alerts",
                trailing = {
                    StatusChip(
                        listenerGranted,
                        reconnect = listenerGranted && !listenerBound
                    )
                }
            ) {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            SettingsRow(
                "Accessibility",
                if (accessibilityGranted && !accessibilityBound)
                    "Tap, turn off, turn on again"
                else "Tap & swipe on the island",
                trailing = {
                    StatusChip(
                        accessibilityGranted,
                        reconnect = accessibilityGranted && !accessibilityBound
                    )
                }
            ) {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            SettingsRow(
                "Why Accessibility?", null,
                trailing = { GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp) }
            ) { onWhyAccessibility() }
            SettingsRow(
                "Show over apps",
                "Keeps island alive",
                trailing = { StatusChip(overlayGranted) }
            ) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        SectionHeader("OPTIONAL")
        SettingsCard {
            SettingsRow(
                "Change brightness",
                "For the brightness card",
                trailing = { StatusChip(writeGranted) }
            ) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            SettingsRow(
                "Shizuku (optional)",
                "For silent mode",
                trailing = {
                    if (shizukuReady || shizukuRunning) {
                        StatusChip(shizukuReady)
                    } else {
                        Text(
                            "Not running", color = SettingsMuted,
                            fontWeight = FontWeight.Bold, fontSize = 13.5.sp
                        )
                    }
                }
            ) {
                if (shizukuRunning && !shizukuReady) ShizukuHelper.requestPermission()
            }
            val notifAllowed = remember(refresh) {
                val nm = context.getSystemService(android.app.NotificationManager::class.java)
                nm?.areNotificationsEnabled() == true
            }
            SettingsRow(
                "Island notification",
                "Keeps island running",
                trailing = { StatusChip(notifAllowed) }
            ) { KeepAliveGuide.openNotifications(context) }
        }
        SectionHeader("KEEP ISLAND RUNNING")
        SettingsCard {
            val batteryUnrestricted = remember(refresh) {
                val pm = context.getSystemService(android.os.PowerManager::class.java)
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
            SettingsRow(
                "Battery",
                "Set to Unrestricted",
                trailing = { StatusChip(batteryUnrestricted) }
            ) {
                // ColorOS silently ignores the direct request on some
                // builds: chain fallbacks and always give feedback.
                val pkgUri = Uri.parse("package:" + context.packageName)
                val attempts = listOf(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
                )
                var opened = false
                for (intent in attempts) {
                    try {
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        opened = true
                        break
                    } catch (e: Exception) { /* try next */ }
                }
                Toast.makeText(
                    context,
                    if (opened) "Set Battery to Unrestricted"
                    else "Settings → Apps → Mohnish Island → Battery",
                    Toast.LENGTH_LONG
                ).show()
            }
            val exactAllowed = remember(refresh) { IslandService.exactAlarmsAllowed(context) }
            SettingsRow(
                "Restart after swipe",
                "Island restarts itself",
                trailing = { StatusChip(exactAllowed) }
            ) { KeepAliveGuide.openExactAlarm(context) }
            var tick by remember { mutableIntStateOf(0) }
            @Suppress("UNUSED_EXPRESSION") tick
            listOf(
                "auto_launch" to "Auto-launch",
                "background_activity" to "Background activity",
                "recents_lock" to "Lock in Recents",
                "pause_unused" to "Pause if unused"
            ).forEach { (key, title) ->
                val confirmed = Prefs.keepAliveConfirmed(key)
                SettingsRow(
                    title,
                    if (key == "pause_unused") "Turn this off"
                    else "Tap to open · switch on when done",
                    trailing = {
                        BlueSwitch(confirmed) {
                            Prefs.setKeepAliveConfirmed(key, it)
                            tick++
                        }
                    }
                ) {
                    when (key) {
                        "auto_launch", "background_activity" ->
                            KeepAliveGuide.openAutoLaunch(context)
                        "recents_lock" -> Toast.makeText(
                            context,
                            "Recents → long-press → Lock",
                            Toast.LENGTH_LONG
                        ).show()
                        else -> KeepAliveGuide.openAppDetails(context)
                    }
                }
            }
        }
        if (firstRun) {
            Spacer(Modifier.height(22.dp))
            Column(Modifier.padding(horizontal = 20.dp)) {
                PrimaryButton("Done", 56) { onDone() }
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(50))
                        .semantics { role = Role.Button }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onDone() },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Later", color = SettingsMuted, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun AccessibilityWhyPage(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
        PageHeader("Why Accessibility?", onBack = onBack)
        SettingsCard {
            Text(
                "Mohnish Island uses Accessibility to show the island over " +
                    "other apps and keep supported cards (like Clock timers) in sync.",
                fontSize = 14.5.sp, lineHeight = 21.sp,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            Text(
                "Accessibility can expose what is on screen. Mohnish Island " +
                    "uses it only for the features above, all on your phone. " +
                    "Nothing is collected or sent anywhere.",
                fontSize = 14.5.sp, lineHeight = 21.sp, color = SettingsMuted,
                modifier = Modifier.padding(vertical = 8.dp)
            )
            Text(
                "You can say no and still use features that don't need it. " +
                    "Turn it on later in Permissions.",
                fontSize = 14.5.sp, lineHeight = 21.sp, color = SettingsMuted,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
    }
}

// ---------- Help ----------
@Composable
fun HelpPage(onBack: () -> Unit, onWhyAccessibility: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
        PageHeader("Help", onBack = onBack)
        SettingsCard {
            HelpItem(
                "Island not showing?",
                "Open Permissions and fix anything marked Fix. " +
                    "On OPPO/ColorOS also finish \"Keep island running\"."
            )
            SettingsRow(
                "Why Accessibility?", null,
                trailing = { GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp) }
            ) { onWhyAccessibility() }
            HelpItem(
                "Duplicate pop-ups?",
                "Turn on Hide phone banners in Notifications. The island " +
                    "still shows; only the phone's banner is hidden. Sound " +
                    "and shade stay. It reapplies itself after restart. " +
                    "Turn it off any time to get banners back. If a banner " +
                    "still shows: Notifications page → tap that app → " +
                    "turn off Banner."
            )
            HelpItem(
                "Some notifications don't show",
                "Silent notifications are skipped. In Android Settings, " +
                    "set that app's notifications to Alerting."
            )
            HelpItem(
                "Reorder live activities",
                "Long-press the handle and drag."
            )
            HelpItem(
                "Bluetooth devices",
                "Turning one off only hides its island pill. " +
                    "It still connects normally."
            )
            HelpItem(
                "After Force stop",
                "Open Mohnish Island once — Android blocks everything " +
                    "until you do. Same before first launch."
            )
            HelpItem(
                "Banners stuck off?",
                "Turn off Hide phone banners first. If Mohnish Island " +
                    "was removed while banners were hidden, run: " +
                    "${HeadsUpBlock.RESTORE_COMMAND} — or Settings → " +
                    "Notifications → each app → turn Banner back on."
            )
            HelpItem(
                "Something broken?",
                "Advanced → Share diagnostics, and send the file."
            )
        }
    }
}

@Composable
private fun HelpItem(title: String, body: String) {
    Column(Modifier.padding(vertical = 12.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = SettingsText)
        Spacer(Modifier.height(3.dp))
        Text(body, color = SettingsMuted, fontSize = 13.5.sp, lineHeight = 18.sp)
    }
}

// ---------- Home ----------
@Composable
fun HomePage(refresh: Int, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    var master by remember(refresh) { mutableStateOf(Prefs.masterEnabled) }
    val transition = rememberInfiniteTransition(label = "masterGlow")
    val glow by transition.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow"
    )
    // Essential permissions at a glance: listener bound, accessibility
    // bound (not just granted), overlay.
    val missing = remember(refresh) {
        listOf(
            GravlNotificationListenerService.isEnabled(context) &&
                GravlNotificationListenerService.isBound(),
            ExpressiveIslandAccessibilityService.isBound(),
            Settings.canDrawOverlays(context)
        ).count { !it }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        Text(
            "Mohnish Island", fontSize = 24.sp, fontWeight = FontWeight.Bold,
            color = SettingsText,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 48.dp)
        )
        Spacer(Modifier.height(16.dp))
        SettingsCard {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Island", fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    color = SettingsText, modifier = Modifier.weight(1f)
                )
                Text(
                    if (master) "On" else "Off",
                    color = if (master) SettingsGreen else SettingsMuted,
                    fontWeight = FontWeight.Bold, fontSize = 13.5.sp
                )
            }
            Box(
                Modifier.fillMaxWidth().height(182.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(170.dp)) {
                    val centre = Offset(size.width / 2, size.height / 2)
                    drawCircle(
                        Color(0xFF22E570).copy(alpha = if (master) 0.10f * glow else 0.04f),
                        radius = 75.dp.toPx(), center = centre
                    )
                    drawCircle(
                        Color(0xFF22E570).copy(alpha = if (master) 0.16f * glow else 0.06f),
                        radius = 59.dp.toPx(), center = centre
                    )
                }
                Box(
                    Modifier.size(96.dp).clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                if (master) listOf(Color(0xFF4BE38A), Color(0xFF12B95E))
                                else listOf(Color(0xFFD5DAE2), Color(0xFFAEB6C2))
                            )
                        )
                        .semantics {
                            role = Role.Switch
                            contentDescription = "Island"
                            stateDescription = if (master) "On" else "Off"
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            master = !master
                            Prefs.masterEnabled = master
                            IslandState.refreshMaster()
                            if (master) {
                                IslandService.intentionalStop = false
                                IslandService.armHeartbeat(context)
                                IslandService.start(context)
                                OverlayController.attach(context)
                                OverlayController.refreshVisibility()
                                HeadsUpBlock.reconcile(context, "master-on")
                            } else {
                                // Restore phone banners before stopping.
                                HeadsUpBlock.reconcile(context, "master-off")
                                IslandService.stop(context) // real stop, no resurrection
                            }
                            Actions.haptic(context)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.POWER, Color.White, 42.dp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        SettingsCard {
            SettingsRow(
                "Permissions",
                if (missing == 0) null else "Tap to fix",
                trailing = {
                    Text(
                        if (missing == 0) "✓ All set" else "$missing missing",
                        color = if (missing == 0) SettingsGreen else SettingsAmber,
                        fontWeight = FontWeight.Bold, fontSize = 13.5.sp
                    )
                }
            ) { navigate(Page.SETUP) }
        }
        SectionHeader("LIVE ACTIVITIES")
        SettingsCard {
            SettingsRow("Live activities") { navigate(Page.SUPPORTED) }
            SettingsRow("Quick alerts") { navigate(Page.CAPSULE) }
            SettingsRow("Tap & press") { navigate(Page.SHORTCUTS) }
        }
        SectionHeader("NOTIFICATIONS")
        SettingsCard {
            SettingsRow(
                "Notifications", null,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                !Prefs.notificationsEnabled -> "Off"
                                !Prefs.notificationAppsConfigured -> "On · All apps"
                                else -> "On · ${Prefs.notificationApps.size} apps"
                            },
                            color = SettingsMuted, fontSize = 13.5.sp
                        )
                        Spacer(Modifier.width(6.dp))
                        GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
                    }
                }
            ) { navigate(Page.NOTIFICATIONS) }
        }
        SectionHeader("APPEARANCE")
        SettingsCard {
            SettingsRow("Appearance") { navigate(Page.APPEARANCE) }
        }
        SectionHeader("ADVANCED")
        SettingsCard {
            SettingsRow("Advanced") { navigate(Page.ADVANCED) }
            SettingsRow("Help") { navigate(Page.HELP) }
        }
    }
}

// ---------- Appearance ----------
@Composable
fun AppearancePage(refresh: Int, onBack: () -> Unit, navigate: (Page) -> Unit) {
    var theme by remember(refresh) { mutableStateOf(Prefs.themeMode) }
    var pureBlack by remember(refresh) { mutableStateOf(Prefs.pureBlack) }
    var lockScreen by remember(refresh) { mutableStateOf(Prefs.showOnLockScreen) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Appearance", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Theme", null,
                trailing = {
                    Text(theme, color = SettingsMuted, fontSize = 13.5.sp)
                }
            ) {
                theme = when (theme) {
                    "System" -> "Light"; "Light" -> "Dark"; else -> "System"
                }
                Prefs.themeMode = theme
            }
            SettingsRow(
                "Pure black", null,
                trailing = {
                    BlueSwitch(pureBlack) { pureBlack = it; Prefs.pureBlack = it }
                }
            )
            SettingsRow(
                "Show on lock screen", null,
                trailing = {
                    BlueSwitch(lockScreen) { lockScreen = it; Prefs.showOnLockScreen = it }
                }
            )
            SettingsRow("Island position") { navigate(Page.CALIBRATION) }
        }
    }
}

// ---------- Advanced ----------
@Composable
fun AdvancedPage(refresh: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var swipeStop by remember(refresh) { mutableStateOf(Prefs.swipeToStop) }
    var burnIn by remember(refresh) { mutableStateOf(Prefs.burnInEnabled) }
    var burnLevel by remember(refresh) { mutableStateOf(Prefs.burnInLevel) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Advanced", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Swipe away to stop", null,
                trailing = {
                    BlueSwitch(swipeStop) { swipeStop = it; Prefs.swipeToStop = it }
                }
            )
            SettingsRow(
                "Burn-in protection", null,
                trailing = {
                    BlueSwitch(burnIn) { burnIn = it; Prefs.burnInEnabled = it }
                }
            )
            // Stored values unchanged (Subtle/Balanced/Enhanced).
            listOf(
                "Subtle" to "Low",
                "Balanced" to "Medium",
                "Enhanced" to "High"
            ).forEach { (level, label) ->
                SettingsRow(
                    label, null,
                    trailing = { RadioDot(burnLevel == level) }
                ) {
                    burnLevel = level
                    Prefs.burnInLevel = level
                }
            }
            SettingsRow("Test island") {
                if (OverlayController.grantedNotBound(context)) {
                    Toast.makeText(
                        context, "Turn Accessibility off, then on",
                        Toast.LENGTH_LONG
                    ).show()
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { /* ignore */ }
                } else {
                    IslandService.start(context)
                    OverlayController.attach(context)
                    Previews.show(context, "media")
                }
            }
            SettingsRow("Share diagnostics") { DiagLog.share(context) }
        }
    }
}

fun collapseDelayLabel(seconds: Int): String = when (seconds) {
    0 -> "Instantly"
    -1 -> "Never"
    60 -> "1 minute"
    120 -> "2 minutes"
    300 -> "5 minutes"
    else -> "${seconds}s"
}

@Composable
fun DurationChips(selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(2, 5, 10, 20, 30).forEach { sec ->
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (selected == sec) SettingsBlue else Color(0xFFE8EBF0))
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelect(sec) }
                    .padding(horizontal = 15.dp, vertical = 8.dp)
            ) {
                Text(
                    "${sec}s",
                    color = if (selected == sec) Color.White else SettingsText,
                    fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp
                )
            }
        }
    }
}

// ---------- Live activities ----------
@Composable
fun SupportedAppsPage(refresh: Int, onBack: () -> Unit, onProgressApps: () -> Unit = {}) {
    val context = LocalContext.current
    val order = remember(refresh) {
        mutableStateListOf<String>().apply { addAll(Prefs.cardOrder) }
    }
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    val allEnabled = Prefs.INTEGRATIONS.all { Prefs.integrationEnabled(it.first) }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Live activities", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "All live activities", null,
                trailing = {
                    BlueSwitch(allEnabled) { enabled ->
                        Prefs.INTEGRATIONS.forEach {
                            Prefs.setIntegrationEnabled(it.first, enabled)
                        }
                        if (enabled) {
                            // Re-query live sources now instead of
                            // waiting for their next event.
                            BatterySource.start(context)
                            FlashlightSource.start(
                                context, from = "integration-enable-all"
                            )
                        }
                        tick++
                    }
                }
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            itemsIndexed(order, key = { _, key -> key }) { _, key ->
                val name = Prefs.INTEGRATIONS.firstOrNull { it.first == key }?.second ?: key
                var offsetY by remember(key) { mutableFloatStateOf(0f) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .offset(y = offsetY.dp)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(34.dp)
                            .semantics { contentDescription = "Reorder" }
                            .pointerInput(key) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { },
                                    onDragEnd = {
                                        offsetY = 0f
                                        Prefs.cardOrder = order.toList()
                                    },
                                    onDragCancel = { offsetY = 0f },
                                    onDrag = { change, drag ->
                                        change.consume()
                                        offsetY += drag.y / density
                                        val rowHeight = 68f
                                        val currentIndex = order.indexOf(key)
                                        val target = (currentIndex + (offsetY / rowHeight).toInt())
                                            .coerceIn(0, order.lastIndex)
                                        if (target != currentIndex) {
                                            order.removeAt(currentIndex)
                                            order.add(target, key)
                                            offsetY -= (target - currentIndex) * rowHeight
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(Glyph.DRAG, SettingsMuted, 20.dp)
                    }
                    IntegrationIcon(key)
                    Spacer(Modifier.width(11.dp))
                    Text(
                        name, fontWeight = FontWeight.Medium, fontSize = 16.sp,
                        color = SettingsText,
                        modifier = Modifier.weight(1f)
                    )
                    PreviewButton {
                        if (!Prefs.integrationEnabled(key)) {
                            Toast.makeText(
                                context, "Turn on $name first",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            IslandService.start(context)
                            Previews.show(context, key)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    BlueSwitch(Prefs.integrationEnabled(key)) { enabled ->
                        Prefs.setIntegrationEnabled(key, enabled)
                        if (enabled) {
                            // Re-query on re-enable: charging/torch
                            // already active must show now, not at
                            // their next broadcast/toggle. Media
                            // self-heals via its 1s poll.
                            when (key) {
                                "charging" -> BatterySource.start(context)
                                "flashlight" -> FlashlightSource.start(
                                    context, from = "integration-enable"
                                )
                            }
                        }
                        tick++
                    }
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                SettingsCard {
                    SettingsRow("Download progress apps") { onProgressApps() }
                }
                Spacer(Modifier.height(26.dp))
            }
        }
    }
}

@Composable
private fun IntegrationIcon(key: String) {
    val (glyph, bg) = when (key) {
        "media" -> Glyph.MUSIC to Color(0xFF3A4452)
        "gravl" -> Glyph.REPLY to Color(0xFF25D366)
        "navigation" -> Glyph.PIN to Color(0xFF3B82F6)
        "flashlight" -> Glyph.TORCH to Color(0xFFD93025)
        "clock" -> Glyph.TIMER to Color(0xFF3A4452)
        "charging" -> Glyph.BOLT to Color(0xFF12B95E)
        "sports_score" -> Glyph.TROPHY to Color(0xFF081424)
        "voice_recorder" -> Glyph.MIC to Color(0xFFFF3B5C)
        "progress_indication" -> Glyph.DOWNLOAD to Color(0xFF22D3EE)
        "volume" -> Glyph.VOLUME to Color(0xFF3B82F6)
        else -> Glyph.WIDGETS to Color(0xFF3A4452)
    }
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(SettingsChipBg),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(glyph, bg, 20.dp)
    }
}

// ---------- Tap & press ----------
@Composable
fun ShortcutsPage(refresh: Int, onBack: () -> Unit, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    var singleEnabled by remember(refresh) { mutableStateOf(Prefs.singleTapEnabled) }
    var longEnabled by remember(refresh) { mutableStateOf(Prefs.longPressEnabled) }
    var haptics by remember(refresh) { mutableStateOf(Prefs.hapticEnabled) }
    var pattern by remember(refresh) { mutableStateOf(Prefs.hapticPattern) }
    val capsuleShowing = IslandState.state.value.capsule != null

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Tap & press", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Single tap",
                if (singleEnabled) Actions.label(Prefs.singleTapAction) else "Off",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BlueSwitch(singleEnabled) {
                            singleEnabled = it; Prefs.singleTapEnabled = it
                        }
                        Spacer(Modifier.width(6.dp))
                        GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
                    }
                }
            ) {
                if (capsuleShowing) {
                    Toast.makeText(
                        context, "Close the pill first",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    if (!singleEnabled) {
                        singleEnabled = true; Prefs.singleTapEnabled = true
                    }
                    navigate(Page.ACTION_SINGLE)
                }
            }
            SettingsRow(
                "Long press",
                if (longEnabled) Actions.label(Prefs.longPressAction) else "Off",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BlueSwitch(longEnabled) {
                            longEnabled = it; Prefs.longPressEnabled = it
                        }
                        Spacer(Modifier.width(6.dp))
                        GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
                    }
                }
            ) {
                if (capsuleShowing) {
                    Toast.makeText(
                        context, "Close the pill first",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    if (!longEnabled) {
                        longEnabled = true; Prefs.longPressEnabled = true
                    }
                    navigate(Page.ACTION_LONG)
                }
            }
        }
        SectionHeader("VIBRATION")
        SettingsCard {
            SettingsRow(
                "Vibrate on tap", null,
                trailing = {
                    BlueSwitch(haptics) { haptics = it; Prefs.hapticEnabled = it }
                }
            )
            SettingsRow(
                "Vibration",
                when (pattern) {
                    "two" -> "Two taps"
                    "three" -> "Three taps"
                    else -> "One tap"
                }
            ) {
                pattern = when (pattern) {
                    "one" -> "two"; "two" -> "three"; else -> "one"
                }
                Prefs.hapticPattern = pattern
                Actions.haptic(context)
            }
        }
    }
}

@Composable
fun ActionPickerPage(single: Boolean, onBack: () -> Unit, onPickApp: () -> Unit) {
    val selected = if (single) Prefs.singleTapAction else Prefs.longPressAction
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader(
            if (single) "Single tap" else "Long press",
            onBack = onBack
        )
        SettingsCard {
            Actions.SHORTCUTS.forEach { (id, pair) ->
                SettingsRow(
                    pair.first, null,
                    trailing = { RadioDot(selected == id) }
                ) {
                    if (single) Prefs.singleTapAction = id else Prefs.longPressAction = id
                    if (id == "launch_app") onPickApp() else onBack()
                }
            }
        }
    }
}

// ---------- Notifications ----------
@Composable
fun NotificationsPage(refresh: Int, onBack: () -> Unit, onSelectApps: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember(refresh) { mutableStateOf(Prefs.notificationsEnabled) }
    var hideBanners by remember(refresh) { mutableStateOf(Prefs.blockAndroidBanner) }
    var mode by remember(refresh) { mutableStateOf(Prefs.notificationMode) }
    var autoHide by remember(refresh) { mutableIntStateOf(Prefs.notificationAutoHideSeconds) }
    var bannerTick by remember { mutableIntStateOf(0) }
    val listenerGranted = remember(refresh) {
        GravlNotificationListenerService.isEnabled(context)
    }
    val listenerBound = remember(refresh) {
        GravlNotificationListenerService.isBound()
    }
    val bannerStatus = remember(refresh, bannerTick, hideBanners, enabled) {
        HeadsUpBlock.status(context)
    }
    val bannerBlocked = bannerStatus.startsWith("Blocked") ||
        bannerStatus.startsWith("Already blocked")
    val needsGuidance = hideBanners && enabled && !bannerBlocked &&
        !HeadsUpBlock.mechanismAvailable(context)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Notifications", onBack = onBack)
        if (!listenerGranted || !listenerBound) {
            SettingsCard {
                SettingsRow(
                    "Notification access needed",
                    if (listenerGranted) "Tap, turn off, turn on again" else null,
                    trailing = {
                        StatusChip(listenerGranted, reconnect = listenerGranted)
                    }
                ) {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        SettingsCard {
            SettingsRow(
                "Show notifications", null,
                trailing = {
                    BlueSwitch(enabled) {
                        enabled = it
                        Prefs.notificationsEnabled = it
                        HeadsUpBlock.reconcile(
                            context, "notifications-toggle",
                            userInitiated = hideBanners
                        ) { bannerTick++ }
                    }
                }
            )
            SettingsRow(
                "Hide phone banners",
                "Stops duplicate pop-ups. Sound and shade stay.",
                trailing = {
                    BlueSwitch(hideBanners) {
                        hideBanners = it
                        Prefs.blockAndroidBanner = it
                        HeadsUpBlock.reconcile(
                            context, "banner-toggle", userInitiated = true
                        ) { bannerTick++ }
                    }
                }
            ) {
                // Tap the row to apply/repair now (status says so).
                if (hideBanners && enabled && !bannerBlocked) {
                    HeadsUpBlock.reconcile(
                        context, "banner-row-tap", userInitiated = true
                    ) { bannerTick++ }
                }
            }
            Text(
                bannerStatus,
                color = if (bannerBlocked) SettingsGreen else SettingsMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 10.dp)
            )
            if (needsGuidance) {
                Text(
                    "Turn on Shizuku in Permissions, or grant once via ADB. Tap to copy:",
                    color = SettingsMuted, fontSize = 13.sp, lineHeight = 17.sp
                )
                Text(
                    HeadsUpBlock.GRANT_COMMAND,
                    color = SettingsBlue, fontSize = 12.5.sp, lineHeight = 17.sp,
                    modifier = Modifier
                        .semantics { role = Role.Button; contentDescription = "Copy grant command" }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            val cm = context.getSystemService(
                                ClipboardManager::class.java
                            )
                            cm?.setPrimaryClip(
                                ClipData.newPlainText(
                                    "grant", HeadsUpBlock.GRANT_COMMAND
                                )
                            )
                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        }
                        .padding(vertical = 6.dp)
                )
                Text(
                    "Still seeing a banner? Use the app list below, or " +
                        "Settings → Notifications → that app → turn off Banner.",
                    color = SettingsMuted, fontSize = 13.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            if (bannerBlocked && Prefs.headsUpAppliedByUs) {
                Text(
                    "Shade and sound still work. If Mohnish Island is " +
                        "removed while banners are hidden, they stay off " +
                        "until restored (see Help).",
                    color = SettingsMuted, fontSize = 13.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            // Guided fallback (guaranteed): per-app Banner off for
            // recent senders, deep-linked to app notification settings.
            val recentPkgs = remember(refresh, bannerTick) {
                Prefs.recentNotifPkgs.take(4)
            }
            if (hideBanners && recentPkgs.isNotEmpty()) {
                Text(
                    "Banner still showing? Turn off Banner for that app:",
                    color = SettingsMuted, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
                recentPkgs.forEach { pkg ->
                    val label = remember(pkg) {
                        try {
                            context.packageManager.getApplicationLabel(
                                context.packageManager.getApplicationInfo(pkg, 0)
                            ).toString()
                        } catch (e: Exception) { pkg }
                    }
                    SettingsRow(
                        label, "Open notification settings",
                        trailing = {
                            GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
                        }
                    ) {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) { /* ignore */ }
                    }
                }
            }
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "Style", fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                        .background(Color(0xFFE8EBF0)).padding(4.dp)
                ) {
                    listOf(
                        "minimized" to "Small pill",
                        "expanded" to "Full card"
                    ).forEach { (value, label) ->
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(50))
                                .background(if (mode == value) Color.White else Color.Transparent)
                                .semantics { role = Role.Button }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    mode = value
                                    Prefs.notificationMode = value
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                fontWeight = if (mode == value) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "Hide after", fontSize = 16.sp,
                        fontWeight = FontWeight.Medium, color = SettingsText,
                        modifier = Modifier.weight(1f)
                    )
                    Text("${autoHide}s", color = SettingsBlue, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = autoHide.toFloat(),
                    onValueChange = {
                        autoHide = it.toInt().coerceIn(1, 10)
                        Prefs.notificationAutoHideSeconds = autoHide
                    },
                    valueRange = 1f..10f,
                    steps = 8,
                    colors = SliderDefaults.colors(
                        thumbColor = SettingsBlue, activeTrackColor = SettingsBlue
                    )
                )
            }
            SettingsRow(
                "Choose apps", null,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (!Prefs.notificationAppsConfigured) "All apps"
                            else "${Prefs.notificationApps.size} chosen",
                            color = SettingsMuted, fontSize = 13.5.sp
                        )
                        Spacer(Modifier.width(6.dp))
                        GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
                    }
                }
            ) { onSelectApps() }
            SettingsRow("Send test") {
                IslandService.start(context)
                Previews.show(context, "gravl")
            }
        }
    }
}

// ---------- Quick alerts ----------
@Composable
fun CapsulePage(refresh: Int, onBack: () -> Unit, onBluetooth: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    var collapseDelay by remember(refresh) { mutableIntStateOf(Prefs.collapseDelaySeconds) }
    var duration by remember(refresh) { mutableIntStateOf(Prefs.capsuleDurationSeconds) }
    val allOn = CAPSULE_ROWS.all { Prefs.capsuleEventEnabled(it.first) }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Quick alerts", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item {
                SettingsCard {
                    // Hide after / Shrink after live only here (dedupe:
                    // deleted from the old Settings page).
                    Column(Modifier.padding(vertical = 12.dp)) {
                        Text(
                            "Hide after", fontSize = 16.sp,
                            fontWeight = FontWeight.Medium, color = SettingsText
                        )
                        Spacer(Modifier.height(10.dp))
                        DurationChips(duration) {
                            duration = it
                            Prefs.capsuleDurationSeconds = it
                        }
                    }
                    SettingsRow(
                        "Shrink after", null,
                        trailing = {
                            Text(
                                collapseDelayLabel(collapseDelay),
                                color = SettingsMuted, fontSize = 13.5.sp
                            )
                        }
                    ) {
                        val options = listOf(0, 5, 15, 30, 60, 120, 300, -1)
                        collapseDelay = options[(options.indexOf(collapseDelay) + 1) % options.size]
                        Prefs.collapseDelaySeconds = collapseDelay
                    }
                    SettingsRow(
                        "All quick alerts", null,
                        trailing = {
                            BlueSwitch(allOn) { enabled ->
                                CAPSULE_ROWS.forEach {
                                    Prefs.setCapsuleEventEnabled(it.first, enabled)
                                }
                                tick++
                            }
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
            items(CAPSULE_ROWS, key = { it.first + it.second }) { (key, title, hint) ->
                val context = LocalContext.current
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            title, fontWeight = FontWeight.Medium, fontSize = 16.sp,
                            color = SettingsText
                        )
                        if (hint.isNotEmpty()) {
                            Text(hint, color = SettingsMuted, fontSize = 13.sp)
                        }
                    }
                    if (key.startsWith("event_bluetooth")) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape)
                                .background(Color(0xFFE8EBF0))
                                .semantics { role = Role.Button; contentDescription = "Bluetooth devices" }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onBluetooth() },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 18.dp)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    PreviewButton {
                        IslandService.start(context)
                        val event = CapsuleEvent.entries.firstOrNull { it.key == key }
                        if (event != null) {
                            CapsuleHub.fire(event, title)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    BlueSwitch(Prefs.capsuleEventEnabled(key)) { enabled ->
                        Prefs.setCapsuleEventEnabled(key, enabled)
                        tick++
                    }
                }
            }
            item { Spacer(Modifier.height(26.dp)) }
        }
    }
}

// ---------- Island position ----------
@Composable
fun CalibrationPage(onBack: () -> Unit, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    val orientation = context.resources.configuration.orientation
    val currentProfile = if (orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    ) "Landscape" else "Portrait"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Island position", onBack = onBack)
        SettingsCard {
            listOf(
                Triple("Portrait", "portrait", Page.PROFILE_PORTRAIT),
                Triple("Landscape", "landscape", Page.PROFILE_LANDSCAPE),
                Triple("Unfolded Portrait", "unfolded_portrait", Page.PROFILE_UNFOLDED_PORTRAIT),
                Triple("Unfolded Landscape", "unfolded_landscape", Page.PROFILE_UNFOLDED_LANDSCAPE)
            ).forEach { (label, _, page) ->
                SettingsRow(
                    label, null,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (label == currentProfile) {
                                Text(
                                    "Current", color = SettingsMuted,
                                    fontSize = 13.5.sp
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 20.dp)
                        }
                    }
                ) { navigate(page) }
            }
        }
    }
}

@Composable
fun ProfileCalibrationPage(profile: String, label: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var calib by remember { mutableStateOf(Prefs.calibration(profile)) }
    fun preview() {
        Prefs.saveCalibration(profile, calib)
        IslandState.bumpCalibration()
        IslandService.start(context)
        // Show a pill so calibration is visible live
        if (IslandState.state.value.cards.isEmpty()) {
            Previews.show(context, "charging")
            IslandState.setExpanded(false)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader(label, onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Custom position", null,
                trailing = {
                    BlueSwitch(calib.enabled) {
                        calib = calib.copy(enabled = it); preview()
                    }
                }
            )
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                        .background(Color(0xFFE8EBF0)).padding(4.dp)
                ) {
                    listOf("left" to "Left", "centre" to "Centre", "right" to "Right")
                        .forEach { (value, text) ->
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(50))
                                    .background(
                                        if (calib.alignment == value) Color.White
                                        else Color.Transparent
                                    )
                                    .semantics { role = Role.Button }
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        calib = calib.copy(alignment = value); preview()
                                    }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text, fontSize = 14.sp,
                                    fontWeight = if (calib.alignment == value)
                                        FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                }
            }
            CalibrationSlider(
                "Move left–right", calib.horizontal, -60f, 60f
            ) { calib = calib.copy(horizontal = it); preview() }
            CalibrationSlider(
                "Move up–down", calib.vertical, -30f, 30f
            ) { calib = calib.copy(vertical = it); preview() }
            // Clamped so content still fits the uniform pill.
            CalibrationSlider(
                "Width", calib.width.coerceIn(-16f, 16f), -16f, 16f
            ) { calib = calib.copy(width = it); preview() }
            CalibrationSlider(
                "Height", calib.height.coerceIn(-6f, 16f), -6f, 16f
            ) { calib = calib.copy(height = it); preview() }
            SettingsRow(
                "Big card", null,
                trailing = {
                    Text(
                        if (calib.expandedBelowStatus) "Below camera" else "Over camera",
                        color = SettingsBlue, fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp
                    )
                }
            ) {
                calib = calib.copy(expandedBelowStatus = !calib.expandedBelowStatus)
                preview()
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(50))
                    .background(SettingsChipBg)
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        calib = Prefs.Calibration()
                        preview()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Reset", fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(50))
                    .background(SettingsBlue)
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        Prefs.saveCalibration(profile, calib)
                        IslandState.bumpCalibration()
                        onBack()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Save", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CalibrationSlider(
    label: String, value: Float, min: Float, max: Float,
    onChange: (Float) -> Unit
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                label, fontWeight = FontWeight.Medium, fontSize = 16.sp,
                color = SettingsText, modifier = Modifier.weight(1f)
            )
            Text(
                "${value.toInt()} dp", color = SettingsBlue,
                fontWeight = FontWeight.Bold, fontSize = 14.sp
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = min..max,
            colors = SliderDefaults.colors(
                thumbColor = SettingsBlue, activeTrackColor = SettingsBlue
            )
        )
    }
}

// ---------- Bluetooth devices ----------
@Composable
fun BluetoothPage(refresh: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val devices = remember(refresh, tick) { CapsuleHub.pairedDevices(context) }
    val hasPermission = remember(refresh) {
        Build.VERSION.SDK_INT < 31 ||
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Bluetooth devices", onBack = onBack)
        SettingsCard {
            when {
                !hasPermission -> SettingsRow(
                    "Allow Nearby devices in Android Settings", null,
                    trailing = { StatusChip(false) }
                ) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                devices.isEmpty() -> Text(
                    "No paired devices",
                    color = SettingsMuted, fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 14.dp)
                )
                else -> devices.forEach { (name, address) ->
                    val excluded = address in Prefs.bluetoothExcludedAddresses ||
                        name in Prefs.bluetoothExcludedNames
                    SettingsRow(
                        name, null,
                        trailing = {
                            BlueSwitch(!excluded) { allowed ->
                                val addresses = Prefs.bluetoothExcludedAddresses.toMutableSet()
                                val names = Prefs.bluetoothExcludedNames.toMutableSet()
                                if (allowed) {
                                    addresses.remove(address); names.remove(name)
                                } else {
                                    addresses.add(address); names.add(name)
                                }
                                Prefs.bluetoothExcludedAddresses = addresses
                                Prefs.bluetoothExcludedNames = names
                                tick++
                            }
                        }
                    )
                }
            }
        }
    }
}

// ---------- Download progress apps ----------
@Composable
fun ProgressAppsPage(refresh: Int, onBack: () -> Unit) {
    var selectedOnly by remember(refresh) { mutableStateOf(Prefs.progressSelectedOnly) }
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    Column(Modifier.fillMaxSize()) {
        PageHeader("Download progress apps", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Only chosen apps", null,
                trailing = { RadioDot(selectedOnly) }
            ) {
                selectedOnly = true
                Prefs.progressSelectedOnly = true
            }
            SettingsRow(
                "All apps except chosen", null,
                trailing = { RadioDot(!selectedOnly) }
            ) {
                selectedOnly = false
                Prefs.progressSelectedOnly = false
            }
        }
        AppList(
            selected = Prefs.progressFilterPackages,
            allSelected = false,
            onToggle = { pkg, _ ->
                val current = Prefs.progressFilterPackages.toMutableSet()
                if (pkg in current) current.remove(pkg) else current.add(pkg)
                Prefs.progressFilterPackages = current
                tick++
            },
            onToggleAll = null
        )
    }
}

// ---------- App picker ----------
data class AppEntry(val label: String, val pkg: String, val icon: android.graphics.Bitmap?)

@Composable
fun rememberInstalledApps(): List<AppEntry> {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != context.packageName }
                .map { pkg ->
                    val label = try {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    } catch (e: Exception) { pkg }
                    val icon = try {
                        val drawable = pm.getApplicationIcon(pkg)
                        val bmp = android.graphics.Bitmap.createBitmap(
                            96, 96, android.graphics.Bitmap.Config.ARGB_8888
                        )
                        val canvas = android.graphics.Canvas(bmp)
                        drawable.setBounds(0, 0, 96, 96)
                        drawable.draw(canvas)
                        bmp
                    } catch (e: Exception) { null }
                    AppEntry(label, pkg, icon)
                }
                .sortedBy { it.label.lowercase() }
        }
    }
    return apps
}

@Composable
fun AppPickerPage(
    title: String,
    selected: Set<String>,
    allSelected: Boolean = false,
    singleSelect: Boolean,
    onBack: () -> Unit,
    onToggleAll: ((List<String>, Boolean) -> Unit)? = null,
    onToggle: (String, List<String>) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        PageHeader(title, onBack = onBack)
        if (!singleSelect) {
            Text(
                if (allSelected) "All apps" else "${selected.size} chosen",
                color = SettingsMuted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
        }
        AppList(
            selected = selected,
            allSelected = allSelected,
            onToggle = onToggle,
            onToggleAll = if (singleSelect) null else onToggleAll
        )
    }
}

@Composable
fun AppList(
    selected: Set<String>,
    allSelected: Boolean,
    onToggle: (String, List<String>) -> Unit,
    onToggleAll: ((List<String>, Boolean) -> Unit)?
) {
    val apps = rememberInstalledApps()
    var query by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    // Package name shown only when two installed apps share a label.
    val duplicateLabels = remember(apps) {
        apps.groupBy { it.label.lowercase() }
            .filterValues { it.size > 1 }.keys
    }
    val allPkgs = apps.map { it.pkg }
    val effectiveSelected = if (allSelected) allPkgs.toSet() else selected
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        SettingsSearchField(query, "Search apps") { query = it }
        Spacer(Modifier.height(10.dp))
        if (onToggleAll != null && apps.isNotEmpty()) {
            val allOn = allSelected || allPkgs.all { it in selected }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        onToggleAll(allPkgs, !allOn)
                        tick++
                    }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "All apps", fontWeight = FontWeight.Medium, fontSize = 16.sp,
                    color = SettingsText, modifier = Modifier.weight(1f)
                )
                BlueSwitch(allOn) {
                    onToggleAll(allPkgs, it)
                    tick++
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (apps.isEmpty()) {
            Text(
                "Loading…", color = SettingsMuted,
                modifier = Modifier.padding(8.dp)
            )
        }
        val filtered = apps.filter {
            query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true)
        }
        if (apps.isNotEmpty() && filtered.isEmpty()) {
            Text(
                "No apps found", color = SettingsMuted,
                modifier = Modifier.padding(8.dp)
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filtered, key = { it.pkg }) { app ->
                val isSelected = app.pkg in effectiveSelected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .semantics { role = Role.Button }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onToggle(app.pkg, allPkgs)
                            tick++
                        }
                        .padding(vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (app.icon != null) {
                        Image(
                            app.icon.asImageBitmap(), null,
                            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                        )
                    } else {
                        Box(
                            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFFE8EBF0))
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            app.label, fontWeight = FontWeight.Medium,
                            fontSize = 16.sp, color = SettingsText
                        )
                        if (app.label.lowercase() in duplicateLabels) {
                            Text(app.pkg, color = SettingsMuted, fontSize = 12.sp)
                        }
                    }
                    BlueSwitch(isSelected) {
                        onToggle(app.pkg, allPkgs)
                        tick++
                    }
                }
            }
            item { Spacer(Modifier.height(26.dp)) }
        }
    }
}
