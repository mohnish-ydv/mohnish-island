package com.mohnish.island

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Settings tokens read the live palette (v4.2.11): every screen
// follows System/Light/Dark + Pure black from MohnishIslandTheme.
// The island overlay never reads these and stays black.
val SettingsBlue: Color
    @Composable get() = LocalSettingsPalette.current.accent
val SettingsAccentText: Color
    @Composable get() = LocalSettingsPalette.current.accentText
val SettingsBg: Color
    @Composable get() = LocalSettingsPalette.current.bg
val SettingsMuted: Color
    @Composable get() = LocalSettingsPalette.current.muted
val SettingsText: Color
    @Composable get() = LocalSettingsPalette.current.text
val SettingsChevron: Color
    @Composable get() = LocalSettingsPalette.current.chevron
val SettingsChipBg: Color
    @Composable get() = LocalSettingsPalette.current.chip
val SettingsCardBg: Color
    @Composable get() = LocalSettingsPalette.current.card
val SettingsGreen: Color
    @Composable get() = LocalSettingsPalette.current.green
val SettingsAmber: Color
    @Composable get() = LocalSettingsPalette.current.amber
val SettingsSection: Color
    @Composable get() = LocalSettingsPalette.current.section
val SettingsTrack: Color
    @Composable get() = LocalSettingsPalette.current.track
val SettingsSegmentedSelected: Color
    @Composable get() = LocalSettingsPalette.current.segmentedSelected
val SettingsSwitchOff: Color
    @Composable get() = LocalSettingsPalette.current.switchOff
val SettingsDisc: Color
    @Composable get() = LocalSettingsPalette.current.disc
val SettingsDiscGlyph: Color
    @Composable get() = LocalSettingsPalette.current.discGlyph
val SettingsGlyphNeutral: Color
    @Composable get() = LocalSettingsPalette.current.glyphNeutral
val SettingsGlyphSports: Color
    @Composable get() = LocalSettingsPalette.current.glyphSports
val SettingsGlyphGravl: Color
    @Composable get() = LocalSettingsPalette.current.glyphGravl


// ---- Liquid glass (v4.2.20, owner reference video) ----
// Layered translucency + hairline highlight instead of real blur:
// same look, 60fps on his phone. Island overlay untouched.
@Composable
fun Modifier.glassSurface(
    radius: Int = DesignTokens.SettingsCardRadiusDp
): Modifier {
    val dark = LocalSettingsPalette.current.dark
    val top = if (dark) Color.White.copy(alpha = 0.10f)
        else Color.White.copy(alpha = 0.55f)
    return this
        .background(
            Brush.verticalGradient(
                listOf(top, SettingsCardBg, SettingsCardBg)
            )
        )
        .drawBehind {
            // Top specular line (reference card rim).
            val inset = size.height * 0.7f
            drawLine(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = if (dark) 0.35f else 0.7f),
                        Color.Transparent
                    )
                ),
                start = Offset(inset * 0.4f, 0.65f),
                end = Offset(size.width - inset * 0.4f, 0.65f),
                strokeWidth = 1.3f
            )
        }
        .border(
            0.9.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (dark) 0.22f else 0.85f),
                    Color.White.copy(alpha = if (dark) 0.05f else 0.25f)
                )
            ),
            RoundedCornerShape(radius.dp)
        )
}

@Composable
fun Modifier.glassPill(): Modifier {
    val dark = LocalSettingsPalette.current.dark
    return this
        .background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (dark) 0.14f else 0.65f),
                    SettingsChipBg
                )
            )
        )
        .border(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (dark) 0.28f else 0.9f),
                    Color.White.copy(alpha = if (dark) 0.06f else 0.3f)
                )
            ),
            RoundedCornerShape(50)
        )
}

const val TELEGRAM_URL = "https://t.me/mohnishisland"
const val TELEGRAM_CHAT_URL = "https://t.me/mohnishislandchat"
const val WHATSAPP_URL =
    "https://chat.whatsapp.com/KnlAAfdBP76Aja5SGqq4MW"
const val GITHUB_RELEASES_URL =
    "https://github.com/mohnish-ydv/mohnish-island/releases/latest"

enum class Page {
    SETUP, HOME, APPEARANCE, ADVANCED, HELP, SUPPORTED, SHORTCUTS,
    ACTION_SINGLE, ACTION_LONG, APP_PICKER, NOTIFICATIONS, NOTIF_APPS,
    CAPSULE, CALIBRATION, PROFILE_PORTRAIT, PROFILE_LANDSCAPE,
    PROFILE_UNFOLDED_PORTRAIT, PROFILE_UNFOLDED_LANDSCAPE, BLUETOOTH,
    PROGRESS_APPS, ACCESSIBILITY_WHY, COMMUNITIES, PER_APP, PER_APP_PICKER, REPAIR, BACKUP, LIBRARY, TOOLBOX, TOOLBOX_PICKER,
    COUNTDOWN, MYQR, PET, PET_GALLERY, ALERT_COLOURS,
    SENSE_SCAN, STANDBY
}


// ---- Floating liquid-glass bottom nav (v4.2.20) ----
// 4 tabs: Home | Library | Toolbox | Settings.
// Customize + Features live as Home rows, not tabs.
// Every subpage belongs to the tab it is reached from.
private fun tabFor(page: Page): Int = when (page) {
    Page.HOME -> 0
    Page.APPEARANCE, Page.CALIBRATION, Page.PROFILE_PORTRAIT,
    Page.PROFILE_LANDSCAPE, Page.PROFILE_UNFOLDED_PORTRAIT,
    Page.PROFILE_UNFOLDED_LANDSCAPE, Page.SHORTCUTS,
    Page.ACTION_SINGLE, Page.ACTION_LONG, Page.APP_PICKER,
    Page.PER_APP, Page.PER_APP_PICKER,
    Page.SUPPORTED, Page.PROGRESS_APPS, Page.CAPSULE, Page.MYQR,
    Page.BLUETOOTH, Page.NOTIFICATIONS, Page.NOTIF_APPS,
    Page.PET, Page.PET_GALLERY, Page.ALERT_COLOURS,
    Page.SENSE_SCAN, Page.STANDBY -> 0
    Page.LIBRARY -> 1
    Page.TOOLBOX, Page.TOOLBOX_PICKER,
    Page.COUNTDOWN -> 2
    Page.ADVANCED, Page.HELP, Page.COMMUNITIES, Page.REPAIR,
    Page.BACKUP, Page.SETUP, Page.ACCESSIBILITY_WHY -> 3
}

@Composable
private fun GlassBottomNav(page: Page, backdrop: Backdrop, onTab: (Page) -> Unit) {
    val tabs = listOf(
        Triple(Glyph.HOME, Page.HOME, "Home"),
        Triple(Glyph.FOLDER, Page.LIBRARY, "Library"),
        Triple(Glyph.WIDGETS, Page.TOOLBOX, "Toolbox"),
        Triple(Glyph.SETTINGS, Page.ADVANCED, "Settings")
    )
    val selected = tabFor(page)
    val dark = LocalSettingsPalette.current.dark
    Box(
        Modifier.fillMaxSize().padding(
            start = 14.dp, end = 14.dp, bottom = 14.dp
        ),
        contentAlignment = Alignment.BottomCenter
    ) {
        LiquidGlassBottomTabs(
            selectedTabIndex = { selected },
            onTabSelected = { onTab(tabs[it].second) },
            backdrop = backdrop,
            tabsCount = tabs.size,
            dark = dark,
            accent = SettingsBlue,
            modifier = Modifier.fillMaxWidth()
        ) {
            tabs.forEachIndexed { i, (glyph, target, label) ->
                val active = i == selected
                val tint by animateColorAsState(
                    targetValue = if (active) {
                        if (dark) Color.White else SettingsText
                    } else {
                        if (dark) Color.White.copy(alpha = 0.46f)
                        else SettingsMuted.copy(alpha = 0.70f)
                    },
                    animationSpec = spring(
                        dampingRatio = 1f, stiffness = 520f),
                    label = "navTint"
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (active) 1.10f else 0.96f,
                    animationSpec = IslandMotion.pop(),
                    label = "navIconScale"
                )
                LiquidGlassTab(label = label, onClick = { onTab(target) }) {
                    Box(
                        Modifier.graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                    ) {
                        GlyphIcon(glyph, tint, 27.dp)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsRoot() {
    val context = LocalContext.current
    // Page-by-page back stack (v4.2.22): system back pops one
    // page, exits only at root. Previously no BackHandler, so
    // back closed the whole app from any page.
    val pageStack = remember {
        androidx.compose.runtime.mutableStateListOf(
            if (Prefs.setupComplete) Page.HOME else Page.SETUP
        )
    }
    val page = pageStack.last()
    fun navigate(target: Page) {
        if (pageStack.last() != target) pageStack.add(target)
    }
    fun goBack() {
        if (pageStack.size > 1) pageStack.removeAt(pageStack.lastIndex)
    }
    fun resetTo(target: Page) {
        pageStack.clear(); pageStack.add(target)
    }
    BackHandler(enabled = pageStack.size > 1) { goBack() }
    // HUD "Open in app" deep link: land on the Toolbox
    // tab root, cold start or already-running alike.
    val pendingPage by AppNav.pendingPage
    LaunchedEffect(pendingPage) {
        if (pendingPage == "toolbox" ||
            pendingPage == "toolbox_edit"
        ) {
            if (pendingPage == "toolbox_edit") {
                AppNav.toolboxEditRequested.value = true
            }
            AppNav.pendingPage.value = null
            resetTo(Page.TOOLBOX)
        }
        if (pendingPage == "features") {
            AppNav.pendingPage.value = null
            resetTo(Page.SUPPORTED)
        }
        if (pendingPage == "qr") {
            // Island/toolbox QR button: land on the QR page,
            // back goes Home (page-by-page).
            AppNav.pendingPage.value = null
            resetTo(Page.HOME)
            navigate(Page.MYQR)
        }
    }
    var whyFromHelp by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // Demo previews never outlive the app (v4.2.21).
                Previews.clearAll()
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh++
                LaunchGuard.run("settings-resume-service") {
                    if (Prefs.masterEnabled) {
                        IslandService.start(context)
                        OverlayController.attach(context)
                    }
                }
                // Warn if permissions revoked (v4.2.43: grace
                // + confirm state machine — the old synchronous
                // check fired before the async bind landed and
                // false-warned on cold open. Single delayed
                // recheck chain, toast once per episode.)
                // Always: first-run Setup needs the live
                // snapshot too (coordinator suppresses toasts
                // until setup is complete).
                LaunchGuard.run("settings-resume-permWarn") {
                    PermissionWarningCoordinator.onResume(context)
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
    val dark = LocalSettingsPalette.current.dark
    // Real liquid glass (v4.2.21): background layer feeds toggles,
    // background+content feeds the nav bar lens.
    val bgBackdrop = rememberLayerBackdrop()
    val contentBackdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
    Box(
        Modifier.fillMaxSize().layerBackdrop(bgBackdrop).background(
            Brush.verticalGradient(
                if (dark) listOf(
                    Color(0xFF030407), SettingsBg, Color(0xFF000000)
                ) else listOf(
                    Color(0xFFF4F7FC), SettingsBg, Color(0xFFE2E9F4)
                )
            )
        )
    ) {
        val glowGreen = SettingsGreen
        val glowBlue = SettingsBlue
        // Ambient colour glow behind the glass (video: teal top).
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        glowGreen.copy(alpha = if (dark) 0.145f else 0.10f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, -size.height * 0.08f),
                    radius = size.width * 0.95f
                ),
                radius = size.width * 0.95f,
                center = Offset(size.width * 0.5f, -size.height * 0.08f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        glowBlue.copy(alpha = if (dark) 0.065f else 0.07f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.95f, size.height * 0.55f),
                    radius = size.width * 0.8f
                ),
                radius = size.width * 0.8f,
                center = Offset(size.width * 0.95f, size.height * 0.55f)
            )
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalGlassBackdrop provides bgBackdrop
    ) {
        val showNav = page != Page.SETUP &&
            page != Page.ACCESSIBILITY_WHY
        val motionReduced = rememberMotionReduced()
        AnimatedContent(
            // Depth in the state: push slides forward, back
            // slides back (tab order alone sent Back the
            // wrong way inside one tab).
            targetState = page to pageStack.size,
            transitionSpec = {
                val dir = when {
                    targetState.second > initialState.second -> 1
                    targetState.second < initialState.second -> -1
                    tabFor(targetState.first) >=
                        tabFor(initialState.first) -> 1
                    else -> -1
                }
                MotionUi.pageEnter(dir, reduced = motionReduced) togetherWith
                    MotionUi.pageExit(dir, reduced = motionReduced)
            },
            label = "pageSwitch",
            modifier = Modifier.fillMaxSize()
                .layerBackdrop(contentBackdrop)
                .padding(bottom = if (showNav) 92.dp else 0.dp)
        ) { (currentPage, _) ->
        when (currentPage) {
            Page.SETUP -> SetupPage(
                refresh,
                onDone = {
                    Prefs.setupComplete = true
                    HeadsUpBlock.reconcile(context, "setup-continue")
                    resetTo(Page.HOME)
                },
                onBack = if (Prefs.setupComplete) ({ goBack() }) else null,
                onWhyAccessibility = { whyFromHelp = false; navigate(Page.ACCESSIBILITY_WHY) }
            )
            Page.ACCESSIBILITY_WHY -> AccessibilityWhyPage {
                goBack()
            }
            Page.HOME -> HomePage(refresh) { navigate(it) }
            Page.APPEARANCE -> AppearancePage(
                refresh,
                onBack = if (pageStack.size > 1) {
                    { goBack() }
                } else null
            ) { navigate(it) }
            Page.ALERT_COLOURS -> AlertColoursPage(
                refresh,
                onBack = if (pageStack.size > 1) {
                    { goBack() }
                } else null
            )
            Page.ADVANCED -> AdvancedPage(
                refresh,
                onBack = if (pageStack.size > 1) {
                    { goBack() }
                } else null,
                onHelp = { navigate(Page.HELP) },
                onCommunities = { navigate(Page.COMMUNITIES) },
                onBackup = { navigate(Page.BACKUP) },
                onPermissions = { navigate(Page.REPAIR) }
            )
            Page.COMMUNITIES -> CommunitiesPage(onBack = { goBack() })
            Page.HELP -> HelpPage(
                onBack = { goBack() },
                onWhyAccessibility = { whyFromHelp = true; navigate(Page.ACCESSIBILITY_WHY) }
            )
            Page.SUPPORTED -> SupportedAppsPage(
                refresh,
                onBack = if (pageStack.size > 1) {
                    { goBack() }
                } else null
            ) { navigate(it) }
            Page.SHORTCUTS -> ShortcutsPage(refresh, onBack = { goBack() }) { navigate(it) }
            Page.ACTION_SINGLE -> ActionPickerPage(single = true, onBack = { goBack() }) {
                navigate(Page.APP_PICKER)
            }
            Page.ACTION_LONG -> ActionPickerPage(single = false, onBack = { goBack() }) {
                navigate(Page.APP_PICKER)
            }
            Page.APP_PICKER -> AppPickerPage(
                title = "Choose app",
                selected = setOf(Prefs.launchAppPackage),
                singleSelect = true,
                onBack = { goBack() }
            ) { pkg, _ ->
                Prefs.launchAppPackage = pkg
                goBack()
            }
            Page.NOTIFICATIONS -> NotificationsPage(refresh, onBack = { goBack() }) {
                navigate(Page.NOTIF_APPS)
            }
            Page.NOTIF_APPS -> AppPickerPage(
                title = "Choose apps",
                selected = Prefs.notificationApps,
                allSelected = !Prefs.notificationAppsConfigured,
                singleSelect = false,
                onBack = { goBack() },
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
            Page.CAPSULE -> CapsulePage(refresh, onBack = { goBack() }) {
                navigate(Page.BLUETOOTH)
            }
            Page.CALIBRATION -> CalibrationPage(onBack = { goBack() }) { navigate(it) }
            Page.PROFILE_PORTRAIT -> ProfileCalibrationPage("portrait", "Portrait") {
                goBack()
            }
            Page.PROFILE_LANDSCAPE -> ProfileCalibrationPage("landscape", "Landscape") {
                goBack()
            }
            Page.PROFILE_UNFOLDED_PORTRAIT ->
                ProfileCalibrationPage("unfolded_portrait", "Unfolded Portrait") {
                    navigate(Page.CALIBRATION)
                }
            Page.PROFILE_UNFOLDED_LANDSCAPE ->
                ProfileCalibrationPage("unfolded_landscape", "Unfolded Landscape") {
                    navigate(Page.CALIBRATION)
                }
            Page.BLUETOOTH -> BluetoothPage(refresh) { goBack() }
            Page.PROGRESS_APPS -> ProgressAppsPage(refresh) { goBack() }
            Page.PER_APP -> PerAppPage(refresh, onBack = { goBack() }) {
                navigate(Page.PER_APP_PICKER)
            }
            Page.PER_APP_PICKER -> AppPickerPage(
                title = "Hide island in",
                selected = Prefs.hiddenApps,
                singleSelect = false,
                onBack = { goBack() }
            ) { pkg, _ ->
                Prefs.hiddenApps = if (pkg in Prefs.hiddenApps) {
                    Prefs.hiddenApps - pkg
                } else Prefs.hiddenApps + pkg
                refresh++
            }
            Page.REPAIR -> RepairPage(refresh, onBack = { goBack() }) {
                navigate(Page.SETUP)
            }
            Page.BACKUP -> BackupPage(onBack = { goBack() })
            Page.LIBRARY -> LibraryTabPage(refresh)
            Page.TOOLBOX -> ToolboxTabPage(
                refresh,
                onAddApp = { navigate(Page.TOOLBOX_PICKER) },
                onCountdown = { navigate(Page.COUNTDOWN) },
                editRequested =
                    AppNav.toolboxEditRequested.value,
                onEditConsumed = {
                    AppNav.toolboxEditRequested.value = false
                }
            )
            Page.COUNTDOWN -> CountdownPage(
                refresh, onBack = { goBack() }
            )
            Page.MYQR -> QrLibraryPage(onBack = { goBack() })
            Page.SENSE_SCAN -> SenseScanPage(
                refresh, onBack = { goBack() }
            ) { navigate(it) }
            Page.STANDBY -> StandByPage(
                refresh, onBack = { goBack() })
            // Dedicated Pet page (Piku foundation);
            // gallery folds into it until it earns a page.
            Page.PET, Page.PET_GALLERY -> PetPage(
                refresh, onBack = { goBack() }
            )
            Page.TOOLBOX_PICKER -> AppPickerPage(
                title = "Add app tool",
                selected = Prefs.toolboxTools
                    .filter { it.startsWith("app:") }
                    .map { it.removePrefix("app:") }.toSet(),
                singleSelect = false,
                onBack = { goBack() }
            ) { pkg, _ ->
                val key = "app:$pkg"
                Prefs.toolboxTools = if (key in Prefs.toolboxTools) {
                    Prefs.toolboxTools - key
                } else Prefs.toolboxTools + key
                refresh++
            }
        }
        }
        if (showNav) {
            GlassBottomNav(
                page,
                rememberCombinedBackdrop(bgBackdrop, contentBackdrop)
            ) { resetTo(it) }
        }
        TelegramJoinPopup()
        // Important messages: readable popup with X, above
        // nav + Telegram popup, system-theme liquid glass.
        ImportantPopupHost()
    }
    }
    }
}

/**
 * Telegram join popup (v4.2.22, owner spec): on launch, first
 * 5s cannot be dismissed, then Later appears. "Do not show
 * this again" checked + dismissed = never again; unchecked =
 * shows next launch.
 */
@Composable
private fun TelegramJoinPopup() {
    val context = LocalContext.current
    var show by remember { mutableStateOf(!Prefs.telegramPopupShown) }
    if (!show) return
    var canDismiss by remember { mutableStateOf(false) }
    var dontShow by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(5000)
        canDismiss = true
    }
    fun dismiss() {
        if (dontShow) Prefs.telegramPopupShown = true
        show = false
    }
    BackHandler(enabled = true) { if (canDismiss) dismiss() }
    // Same spring pop as ImportantPopup/Save (was: instant).
    val pop = remember {
        androidx.compose.animation.core.Animatable(0f)
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        pop.animateTo(1f, IslandMotion.popup())
    }
    Box(
        Modifier.fillMaxSize()
            // Strong scrim: dims page + glass nav behind the card.
            .background(
                Color.Black.copy(
                    alpha = 0.84f *
                        pop.value.coerceIn(0f, 1f)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { if (canDismiss) dismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth()
                .graphicsLayer {
                    val sc = 0.86f + 0.14f * pop.value
                    scaleX = sc; scaleY = sc
                    alpha = pop.value.coerceIn(0f, 1f)
                    translationY = (1f - pop.value) * 18f
                }
                // Solid elevated card, no glass (v4.2.27).
                .shadow(36.dp, RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .background(
                    if (LocalSettingsPalette.current.dark) {
                        Color(0xFF1C2432)
                    } else Color.White
                )
                .border(
                    1.dp,
                    if (LocalSettingsPalette.current.dark) {
                        Color.White.copy(alpha = 0.22f)
                    } else Color.Black.copy(alpha = 0.10f),
                    RoundedCornerShape(30.dp)
                )
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) {}
                .padding(horizontal = 26.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(64.dp).clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF37AEE2),
                                Color(0xFF1E96C8)
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.SEND, Color.White, 30.dp)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "Join Telegram", fontSize = 22.sp,
                fontWeight = FontWeight.Bold, color = SettingsText
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Updates + bug reports",
                color = SettingsMuted, fontSize = 14.sp
            )
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().height(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF37AEE2),
                                Color(0xFF1E96C8)
                            )
                        )
                    )
                    .motionClickable(0.97f) {
                        try {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(TELEGRAM_URL)
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) { /* no browser */ }
                        if (canDismiss) dismiss() else {
                            if (dontShow) {
                                Prefs.telegramPopupShown = true
                            }
                            show = false
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Join", color = Color.White, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth()
                    .motionClickable(0.99f) {
                        if (canDismiss) dontShow = !dontShow
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (dontShow) SettingsBlue
                            else SettingsDisc
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = dontShow,
                        transitionSpec = {
                            (scaleIn(IslandMotion.pop(),
                                initialScale = 0.4f) +
                                fadeIn(tween(120))) togetherWith
                                (scaleOut(tween(100)) +
                                    fadeOut(tween(100)))
                        },
                        label = "dontShowCheck"
                    ) { show ->
                        if (show) GlyphIcon(
                            Glyph.CHECK, Color.White, 14.dp)
                        else Spacer(Modifier.size(14.dp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "Do not show this again",
                    color = SettingsText, fontSize = 14.sp
                )
            }
            AnimatedVisibility(
                visible = canDismiss,
                enter = fadeIn(tween(220)) +
                    expandVertically(IslandMotion.glideSize()),
                exit = fadeOut(tween(140)) +
                    shrinkVertically(IslandMotion.glideSize())
            ) {
                Column(
                    horizontalAlignment =
                        Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Later", color = SettingsMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .motionClickable(0.94f) { dismiss() }
                            .padding(8.dp)
                    )
                }
            }
        }
    }
}

// ---------- Shared components (typography/spacing tokens) ----------
@Composable
fun PageHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null) {
    Column(
        Modifier.padding(
            start = DesignTokens.PagePaddingDp.dp,
            end = DesignTokens.PagePaddingDp.dp,
            top = 48.dp, bottom = 8.dp
        )
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                val backSource = remember { MutableInteractionSource() }
                val backPressed by backSource.collectIsPressedAsState()
                val backScale by animateFloatAsState(
                    if (backPressed) 0.90f else 1f,
                    IslandMotion.press(), label = "backPress")
                Box(
                    Modifier.size(44.dp)
                        .graphicsLayer {
                            scaleX = backScale; scaleY = backScale
                        }
                        .clip(CircleShape).background(SettingsDisc)
                        .semantics { role = Role.Button; contentDescription = "Back" }
                        .clickable(
                            interactionSource = backSource,
                            indication = null
                        ) { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.ARROW_BACK, SettingsDiscGlyph, 22.dp)
                }
                Spacer(Modifier.width(12.dp))
            }
            Text(
                title, fontSize = DesignTokens.TitleSp.sp,
                fontWeight = FontWeight.Bold, color = SettingsText
            )
        }
        if (subtitle != null) {
            Spacer(Modifier.height(5.dp))
            Text(subtitle, color = SettingsMuted, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
fun SectionHeader(text: String) {
    Row(
        Modifier.motionEnter(riseDp = 6f)
            .padding(start = 20.dp, top = 26.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(width = 3.dp, height = 12.dp)
                .clip(RoundedCornerShape(50)).background(SettingsBlue)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text.uppercase(),
            color = SettingsSection,
            fontSize = DesignTokens.SectionSp.sp,
            fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp
        )
    }
}

@Composable
fun SettingsCard(
    modifier: Modifier = Modifier,
    radius: Int = DesignTokens.SettingsCardRadiusDp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Column(
        modifier.motionEnter().fillMaxWidth()
            .padding(horizontal = DesignTokens.PagePaddingDp.dp)
            .clip(RoundedCornerShape(radius.dp))
            .glassSurface()
            .padding(
                horizontal = DesignTokens.CardPaddingDp.dp,
                vertical = 4.dp
            ),
        content = content
    )
}

@Composable
fun SettingsRow(
    title: String,
    subtitle: String? = null,
    subtitleColor: Color? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val rowSource = remember { MutableInteractionSource() }
    val rowPressed by rowSource.collectIsPressedAsState()
    val rowScale by animateFloatAsState(
        if (rowPressed && onClick != null) 0.985f else 1f,
        IslandMotion.press(), label = "rowPress")
    Row(
        Modifier.fillMaxWidth().heightIn(
            min = DesignTokens.rowHeightDp(subtitle != null).dp
        )
            .graphicsLayer {
                scaleX = rowScale; scaleY = rowScale
            }
            .then(
                if (onClick != null) Modifier
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = rowSource,
                        indication = null
                    ) { onClick() } else Modifier
            )
            .padding(
                vertical = if (subtitle != null) 12.dp else 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = DesignTokens.RowTitleSp.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsText, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = subtitleColor ?: SettingsMuted,
                    fontSize = DesignTokens.RowSubtitleSp.sp,
                    lineHeight = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
fun BlueSwitch(
    checked: Boolean,
    confirmBeforeOn: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    LiquidGlassToggle(
        checked = checked,
        onCheckedChange = onCheckedChange,
        accent = SettingsBlue,
        dark = LocalSettingsPalette.current.dark,
        confirmBeforeOn = confirmBeforeOn
    )
}

/**
 * Canonical Live Update switch row (clutter dedupe): the
 * setting lives in Features; the only other switch is the
 * Advanced Protection context row in Repair, where it is
 * the limited-mode survival action. Setup no longer
 * duplicates it.
 */
@Composable
fun LiveUpdateMirrorRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val sdk = android.os.Build.VERSION.SDK_INT
    if (!LiveUpdateRowLogic.supported(sdk)) {
        // Honest disable (v4.2.60): no dead switch on a phone
        // without Android 16 Live Updates.
        SettingsRow(
            "Live Update on lock screen",
            LiveUpdateRowLogic.subtitle(sdk)
        )
        return
    }
    SettingsRow(
        "Live Update on lock screen",
        LiveUpdateRowLogic.subtitle(sdk),
        trailing = {
            BlueSwitch(checked, onCheckedChange = onCheckedChange)
        }
    )
}

/** Glass segmented control, sliding + draggable selection. */
@Composable
fun GlassSegmented(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    val index = options.indexOf(selected).coerceAtLeast(0)
    val currentOptions by
        androidx.compose.runtime.rememberUpdatedState(options)
    val currentSelected by
        androidx.compose.runtime.rememberUpdatedState(selected)
    val currentOnSelect by
        androidx.compose.runtime.rememberUpdatedState(onSelect)
    val animated by animateFloatAsState(
        targetValue = index.toFloat(),
        animationSpec = IslandMotion.glide(),
        label = "segmentedSlide"
    )
    val segDensity = androidx.compose.ui.platform.LocalDensity.current
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(44.dp)
            .clip(RoundedCornerShape(50))
            .glassPill().padding(3.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    val seg = size.width / currentOptions.size
                    val i = (change.position.x / seg).toInt()
                        .coerceIn(0, currentOptions.lastIndex)
                    if (currentOptions[i] != currentSelected) {
                        currentOnSelect(currentOptions[i])
                    }
                }
            }
    ) {
        val segWidth = maxWidth / options.size
        Box(
            Modifier.graphicsLayer {
                translationX = with(segDensity) {
                    segWidth.toPx()
                } * animated
            }
                .width(segWidth).height(38.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            SettingsBlue.copy(alpha = 0.90f),
                            SettingsBlue.copy(alpha = 0.72f)
                        )
                    )
                )
                .border(
                    1.dp, Color.White.copy(alpha = 0.35f),
                    RoundedCornerShape(19.dp)
                )
        )
        Row(Modifier.fillMaxWidth()) {
            options.forEach { option ->
                Box(
                    Modifier.weight(1f).height(38.dp)
                        .clip(RoundedCornerShape(50))
                        .semantics { role = Role.Button }
                        .motionClickable(0.96f) {
                            onSelect(option)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val labelColor by animateColorAsState(
                        if (option == selected) Color.White
                        else SettingsMuted,
                        spring(dampingRatio = 1f, stiffness = 520f),
                        label = "segmentLabel")
                    Text(
                        option, fontSize = 12.5.sp,
                        color = labelColor,
                        fontWeight = if (option == selected)
                            FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
fun RadioDot(selected: Boolean) {
    AnimatedContent(
        targetState = selected,
        transitionSpec = {
            (scaleIn(IslandMotion.pop(), initialScale = 0.5f) +
                fadeIn(tween(120))) togetherWith
                (scaleOut(tween(110)) + fadeOut(tween(110)))
        },
        label = "radioDot"
    ) { on ->
        if (on) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(SettingsBlue),
                contentAlignment = Alignment.Center
            ) { GlyphIcon(Glyph.CHECK, Color.White, 14.dp) }
        } else {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .background(SettingsTrack)
            )
        }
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
    val btnSource = remember { MutableInteractionSource() }
    val btnPressed by btnSource.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        if (btnPressed) 0.97f else 1f,
        IslandMotion.press(), label = "primaryPress")
    Box(
        Modifier.fillMaxWidth().height(height.dp)
            .graphicsLayer {
                scaleX = btnScale; scaleY = btnScale
            }
            .clip(RoundedCornerShape(50))
            .background(SettingsBlue)
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = btnSource,
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                (fadeIn(tween(150, easing = FastOutSlowInEasing)) +
                    slideInVertically(IslandMotion.glide()) {
                        it / 3
                    }) togetherWith
                    (fadeOut(tween(110)) +
                        slideOutVertically(IslandMotion.glide()) {
                            -it / 3
                        })
            },
            label = "primaryLabel"
        ) { label ->
            Text(
                label, color = Color.White,
                fontWeight = FontWeight.Bold, fontSize = 15.5.sp
            )
        }
    }
}

/** Permission status chip: ✓ On / Fix › / Reconnect ›. */
@Composable
fun StatusChip(
    granted: Boolean, reconnect: Boolean = false,
    optional: Boolean = false, limited: Boolean = false
) {
    val chipColour by animateColorAsState(
        when {
            limited -> SettingsAmber
            reconnect -> SettingsAmber
            granted -> SettingsGreen
            optional -> SettingsMuted
            else -> SettingsAccentText
        },
        spring(dampingRatio = 1f, stiffness = 520f),
        label = "statusChipColour"
    )
    Text(
        when {
            limited -> "Limited"
            reconnect -> "Reconnect ›"
            granted -> "✓ On"
            optional -> "Optional"
            else -> "Fix ›"
        },
        color = chipColour,
        fontWeight = FontWeight.Bold, fontSize = 13.5.sp
    )
}

@Composable
fun PreviewButton(onClick: () -> Unit) {
    // 44dp touch target, 32dp visual disc (no clutter).
    Box(
        Modifier.size(44.dp)
            .semantics { role = Role.Button; contentDescription = "Preview" }
            .motionClickable(0.88f) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape)
                .background(SettingsDisc),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(Glyph.PLAY, SettingsDiscGlyph, 13.dp)
        }
    }
}

// ---------- Permissions (setup) ----------
// ---------- Onboarding: 3 steps, one job per screen ----------
/**
 * Light first run (v4.2.52): 3 steps, live island demo on top,
 * progress dots, big primary button + Later. Everything else
 * (Shizuku, OEM rows, brightness) lives in Permissions after
 * setup. Step resumes from what is already granted.
 */
@Composable
fun OnboardingWizard(
    refresh: Int,
    onDone: () -> Unit,
    onWhyAccessibility: () -> Unit
) {
    val context = LocalContext.current
    val liveSnapshot by PermissionSnapshot.flow.collectAsState()
    val a11yBoundFlow by ExpressiveIslandAccessibilityService
        .boundFlow.collectAsState()
    val instantSnapshot = remember(refresh) {
        PermissionSnapshot.readInstant(context)
    }
    val rawSnapshot = liveSnapshot ?: instantSnapshot
    val snapshot = if (a11yBoundFlow) {
        rawSnapshot.copy(
            accessibility =
                PermissionWarningLogic.State.GRANTED_BOUND)
    } else rawSnapshot
    val listenerBound = snapshot.notification ==
        PermissionWarningLogic.State.GRANTED_BOUND
    val accessibilityBound = snapshot.accessibility ==
        PermissionWarningLogic.State.GRANTED_BOUND
    val overlayGranted = snapshot.overlayGranted
    val batteryOk = remember(refresh) {
        val pm = context.getSystemService(
            android.os.PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    // v4.2.60: overlay step only when Accessibility is
    // skipped; Try-it last; setup completes only with
    // notification access + a floating route.
    var a11ySkipped by remember { mutableStateOf(false) }
    var gateMessage by remember { mutableStateOf("") }
    val steps = buildList {
        add("listener"); add("a11y")
        if (OnboardingGateLogic.needsOverlayStep(
                accessibilityBound, a11ySkipped, overlayGranted)
        ) add("overlay")
        add("battery"); add("try")
    }
    val doneByStep = mapOf(
        "listener" to listenerBound,
        "a11y" to accessibilityBound,
        "overlay" to overlayGranted,
        "battery" to batteryOk,
        "try" to false
    )
    var step by remember {
        mutableIntStateOf(
            listOf(listenerBound, accessibilityBound, batteryOk)
                .indexOfFirst { !it }.let {
                    if (it < 0) 3 else it
                }
        )
    }
    val stepKey = steps[step.coerceIn(0, steps.lastIndex)]
    fun advance() {
        gateMessage = ""
        if (step < steps.lastIndex) {
            step++
            return
        }
        if (OnboardingGateLogic.canComplete(
                listenerBound, accessibilityBound, overlayGranted)
        ) {
            onDone()
        } else {
            // Never mark setup complete on a dead island:
            // jump back to the first missing essential.
            gateMessage =
                "Almost there — the island needs notification " +
                    "access and a way to float first."
            step = when {
                !listenerBound -> 0
                !accessibilityBound && !overlayGranted -> 1
                else -> 0
            }
        }
    }
    fun later() {
        if (stepKey == "a11y" && !accessibilityBound) {
            a11ySkipped = true
        }
        advance()
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(136.dp, 41.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            IdlePillContent(
                timeText = "9:41", batteryPct = 92,
                charging = false, petEnabled = false,
                petKind = PetKind.PIKU, mood = PetMood.HAPPY
            )
        }
        Spacer(Modifier.height(36.dp))
        val motionReduced = rememberMotionReduced()
        AnimatedContent(
            // Index, not key: direction must follow step
            // order, not alphabetical key order.
            targetState = step,
            transitionSpec = {
                MotionUi.pageEnter(
                    if (targetState >= initialState) 1 else -1,
                    fraction = 5, reduced = motionReduced
                ) togetherWith MotionUi.pageExit(
                    if (targetState >= initialState) 1 else -1,
                    fraction = 8, reduced = motionReduced
                )
            },
            label = "onboardingStep"
        ) { current ->
            val key = steps.getOrNull(
                current.coerceIn(0, steps.lastIndex)
            ) ?: stepKey
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when (key) {
                        "listener" ->
                            "See notifications in the island"
                        "a11y" -> "Show over your apps"
                        "overlay" -> "Show over apps instead"
                        "battery" -> "Keep it alive"
                        else -> "Try it"
                    },
                    fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    when (key) {
                        "listener" -> "Allow notification access " +
                            "so alerts can appear."
                        "a11y" -> "Allow Accessibility so the " +
                            "island can float on top."
                        "overlay" -> "No Accessibility? Allow " +
                            "Show over apps so the island can " +
                            "still float."
                        "battery" -> "Set battery to Unrestricted " +
                            "so Android does not stop it."
                        else -> "Tap Try it. A demo alert shows " +
                            "in the island."
                    },
                    fontSize = 15.sp, color = SettingsMuted,
                    lineHeight = 21.sp
                )
            }
        }
        if (stepKey == "a11y" &&
            OnboardingGateLogic.isSamsung(
                android.os.Build.MANUFACTURER,
                android.os.Build.BRAND)
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                OnboardingGateLogic.SAMSUNG_A11Y_HINT,
                fontSize = 13.5.sp, color = SettingsMuted,
                lineHeight = 19.sp
            )
        }
        if (doneByStep[stepKey] == true) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Done ✓", color = SettingsGreen,
                fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.motionSuccess(stepKey)
            )
        }
        if (gateMessage.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                gateMessage, color = SettingsAmber,
                fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                lineHeight = 19.sp
            )
        }
        if (stepKey == "a11y") {
            Spacer(Modifier.height(8.dp))
            Text(
                "Why?",
                color = SettingsBlue, fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .motionClickable(0.94f) {
                        onWhyAccessibility()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        Spacer(Modifier.height(36.dp))
        PrimaryButton(
            when {
                stepKey == "try" -> "Try it"
                doneByStep[stepKey] == true -> "Next"
                stepKey == "listener" -> "Allow notification access"
                stepKey == "a11y" -> "Allow Accessibility"
                stepKey == "overlay" -> "Allow Show over apps"
                else -> "Set battery to Unrestricted"
            }, 56
        ) {
            when {
                stepKey == "try" ->
                    Previews.show(context, "message_alerts")
                doneByStep[stepKey] == true -> advance()
                stepKey == "listener" -> context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                stepKey == "a11y" ->
                    if (snapshot.accessibilityLimited) {
                        AdvancedProtection.showPopup(context)
                    } else {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                stepKey == "overlay" -> context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                else -> {
                    val pkgUri = Uri.parse(
                        "package:" + context.packageName)
                    val attempts = listOf(
                        Intent(
                            Settings
                                .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            pkgUri),
                        Intent(
                            Settings
                                .ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                        Intent(
                            Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS,
                            pkgUri)
                    )
                    for (intent in attempts) {
                        try {
                            context.startActivity(
                                intent.addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK))
                            break
                        } catch (e: Exception) { }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (stepKey == "try") "Finish" else "Later",
            color = SettingsMuted, fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .motionClickable(0.94f) { later() }
                .padding(horizontal = 20.dp, vertical = 10.dp)
        )
        Spacer(Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(steps.size) { i ->
                val dotSize by animateDpAsState(
                    if (i == step) 9.dp else 7.dp,
                    IslandMotion.glide(), label = "stepDotSize"
                )
                val dotColour by animateColorAsState(
                    if (i == step) SettingsBlue
                    else SettingsMuted.copy(alpha = 0.35f),
                    spring(dampingRatio = 1f, stiffness = 520f),
                    label = "stepDotColour"
                )
                Box(
                    Modifier.size(dotSize)
                        .clip(CircleShape)
                        .background(dotColour)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "${step.coerceIn(0, steps.lastIndex) + 1} of ${steps.size}",
            color = SettingsMuted, fontSize = 12.sp
        )
    }
}

@Composable
fun SetupPage(
    refresh: Int,
    onDone: () -> Unit,
    onBack: (() -> Unit)?,
    onWhyAccessibility: () -> Unit
) {
    val context = LocalContext.current
    // Shared permission snapshot (v4.2.43): same decision the
    // toast/Home/Repair use, live-updated by the recheck chain
    // and the bound flow — no stale resume-time reads.
    val liveSnapshot by PermissionSnapshot.flow.collectAsState()
    val a11yBoundFlow by ExpressiveIslandAccessibilityService
        .boundFlow.collectAsState()
    val instantSnapshot = remember(refresh) {
        PermissionSnapshot.readInstant(context)
    }
    val rawSnapshot = liveSnapshot ?: instantSnapshot
    // Bound flow landing late overrides any stale snapshot.
    val snapshot = if (a11yBoundFlow) {
        rawSnapshot.copy(
            accessibility =
                PermissionWarningLogic.State.GRANTED_BOUND)
    } else rawSnapshot
    val listenerState = snapshot.notification
    val accessibilityState = snapshot.accessibility
    val listenerBound = listenerState ==
        PermissionWarningLogic.State.GRANTED_BOUND
    val accessibilityBound = accessibilityState ==
        PermissionWarningLogic.State.GRANTED_BOUND
    val overlayGranted = snapshot.overlayGranted
    val writeGranted = remember(refresh) { Settings.System.canWrite(context) }
    val shizukuReady = remember(refresh) { ShizukuHelper.isReady() }
    val shizukuRunning = remember(refresh) { ShizukuHelper.isRunning() }
    val firstRun = !Prefs.setupComplete
    if (firstRun) {
        OnboardingWizard(refresh, onDone, onWhyAccessibility)
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
        PageHeader(
            if (firstRun) "Set up Mohnish Island" else "Permissions",
            onBack = onBack
        )
        SectionHeader("Needed")
        SettingsCard {
            SettingsRow(
                "Notification access",
                when (listenerState) {
                    PermissionWarningLogic.State.GRANTED_NOT_BOUND ->
                        "Tap, turn off, turn on again"
                    PermissionWarningLogic.State.CHECKING,
                    PermissionWarningLogic.State.UNKNOWN ->
                        "Checking…"
                    else -> null
                },
                trailing = {
                    StatusChip(
                        listenerBound,
                        reconnect = listenerState ==
                            PermissionWarningLogic.State
                                .GRANTED_NOT_BOUND,
                        optional = listenerState ==
                            PermissionWarningLogic.State.CHECKING ||
                            listenerState ==
                            PermissionWarningLogic.State.UNKNOWN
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
                when (accessibilityState) {
                    PermissionWarningLogic.State.GRANTED_NOT_BOUND ->
                        "Tap, turn off, turn on again"
                    PermissionWarningLogic.State
                        .ADVANCED_PROTECTION_LIMITED ->
                        "Advanced Protection is on. " +
                            "Island is in limited mode."
                    PermissionWarningLogic.State.CHECKING,
                    PermissionWarningLogic.State.UNKNOWN ->
                        "Checking…"
                    else -> null
                },
                trailing = {
                    StatusChip(
                        accessibilityBound,
                        reconnect = accessibilityState ==
                            PermissionWarningLogic.State
                                .GRANTED_NOT_BOUND,
                        optional = accessibilityState ==
                            PermissionWarningLogic.State.CHECKING ||
                            accessibilityState ==
                            PermissionWarningLogic.State.UNKNOWN,
                        limited = snapshot.accessibilityLimited
                    )
                }
            ) {
                // Under AP lockdown this row is greyed out in
                // phone Settings: tapping there is a dead
                // loop. Show the honest AP choice popup.
                if (snapshot.accessibilityLimited) {
                    AdvancedProtection.showPopup(context)
                } else {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            SettingsRow(
                "Why Accessibility?"
            ) { onWhyAccessibility() }
            SettingsRow(
                "Show over apps",
                if (!overlayGranted && accessibilityBound) {
                    "Optional — Accessibility covers it"
                } else null,
                trailing = {
                    StatusChip(
                        overlayGranted,
                        optional = accessibilityBound)
                }
            ) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        if (snapshot.accessibilityLimited) {
            Spacer(Modifier.height(14.dp))
            SettingsCard {
                Text(
                    PermissionWarningLogic.AP_EXPLANATION,
                    color = SettingsMuted, fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                // Live Update switch lives in Features (and
                // Repair under Advanced Protection); no
                // third copy here.
                Text(
                    "Turn on Live Update in Features.",
                    color = SettingsMuted, fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                // Steps stay on screen; return re-detects via
                // the ON_RESUME coordinator chain. No install
                // hint here: it is wrong under AP.
                Text(
                    PermissionWarningLogic.AP_STEPS,
                    color = SettingsMuted, fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                SettingsRow(
                    PermissionWarningLogic.AP_POPUP_ACTION, null
                ) { AdvancedProtection.openSettings(context) }
            }
        }
        SectionHeader("Optional")
        SettingsCard {
            SettingsRow(
                "Change brightness",
                null,
                trailing = { StatusChip(writeGranted, optional = true) }
            ) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            SettingsRow(
                "Shizuku",
                null,
                trailing = {
                    if (shizukuReady || shizukuRunning) {
                        StatusChip(shizukuReady, optional = true)
                    } else {
                        Text(
                            "Not running", color = SettingsMuted,
                            fontWeight = FontWeight.Bold, fontSize = 13.5.sp
                        )
                    }
                }
            ) {
                if (shizukuRunning && !shizukuReady) {
                    ShizukuHelper.requestPermission()
                } else if (!shizukuReady) {
                    ImportantPopupHub.show(
                        context, "start_shizuku",
                        "Start Shizuku first",
                        "Open Shizuku and start it, " +
                            "then come back.")
                }
            }
            val notifAllowed = remember(refresh) {
                val nm = context.getSystemService(android.app.NotificationManager::class.java)
                nm?.areNotificationsEnabled() == true
            }
            SettingsRow(
                "Island notification",
                null,
                trailing = { StatusChip(notifAllowed, optional = true) }
            ) { KeepAliveGuide.openNotifications(context) }
            var callTick by remember { mutableIntStateOf(0) }
            @Suppress("UNUSED_EXPRESSION") callTick
            val companionOn = CallControlHub.companionEnabled(context)
            SettingsRow(
                "Call controls",
                CallControlHub.setupState(context),
                trailing = {
                    BlueSwitch(companionOn) {
                        CallControlHub.setCompanionEnabled(context, it)
                        callTick++
                    }
                }
            ) {
                if (!companionOn) {
                    CallControlHub.setCompanionEnabled(context, true)
                    callTick++
                }
            }
            val answerPerm = remember(refresh, callTick) {
                context.checkSelfPermission(
                    android.Manifest.permission.ANSWER_PHONE_CALLS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            SettingsRow(
                "Answer SIM calls",
                null,
                trailing = { StatusChip(answerPerm, optional = true) }
            ) {
                (context as? android.app.Activity)?.requestPermissions(
                    arrayOf(
                        android.Manifest.permission.ANSWER_PHONE_CALLS
                    ), 102
                )
                callTick++
            }
        }
        SectionHeader("Keep island running")
        SettingsCard {
            // Persisted verified state shows at once on reopen;
            // entry readback below re-measures and corrects it
            // either way — never a false Protected (v4.2.19).
            var protectOn by remember {
                mutableStateOf(Prefs.shizukuProtectedVerified)
            }
            var protectText by remember {
                mutableStateOf(
                    when {
                        // Stale-Protected honesty (v4.2.26): when
                        // Shizuku is not ready the persisted label
                        // cannot be re-measured yet.
                        Prefs.shizukuProtectedVerified &&
                            !ShizukuHelper.isReady() ->
                            "Protected · verified · recheck when Shizuku on"
                        Prefs.shizukuProtectedVerified ->
                            "Protected · verified"
                        ShizukuHelper.isReady() ->
                            "Tap to protect from Recents kill"
                        else -> "Needs Shizuku running"
                    }
                )
            }
            LaunchedEffect(Unit) {
                if (ShizukuHelper.isReady()) {
                    Thread {
                        val r = ShizukuProtect.measure(context)
                        if (r != null) {
                            protectOn = r.protected
                            protectText = r.summary()
                        }
                    }.start()
                }
            }
            SettingsRow(
                "Protect with Shizuku",
                protectText,
                trailing = { StatusChip(protectOn, optional = true) }
            ) {
                if (!ShizukuHelper.isRunning()) {
                    protectText = "Start Shizuku first"
                } else if (!ShizukuHelper.isGranted()) {
                    ShizukuHelper.requestPermission()
                    protectText = "Allow Shizuku, then tap again"
                } else {
                    protectText = "Applying…"
                    Thread {
                        val r = ShizukuProtect.apply(context)
                        protectOn = r?.protected == true
                        protectText = r?.summary()
                            ?: "Shizuku did not answer · retry"
                    }.start()
                }
            }
            val batteryUnrestricted = remember(refresh) {
                val pm = context.getSystemService(android.os.PowerManager::class.java)
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
            SettingsRow(
                "Battery",
                "Set to Unrestricted",
                trailing = { StatusChip(batteryUnrestricted, optional = true) }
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
                ImportantPopupHub.show(
                    context, "battery_unrestricted",
                    "Set Battery to Unrestricted",
                    if (opened) {
                        "Choose Unrestricted so the island " +
                            "keeps running."
                    } else {
                        "Settings → Apps → Mohnish Island " +
                            "→ Battery → Unrestricted."
                    })
            }
            val exactAllowed = remember(refresh) { IslandService.exactAlarmsAllowed(context) }
            SettingsRow(
                "Restart after swipe",
                null,
                trailing = { StatusChip(exactAllowed, optional = true) }
            ) { KeepAliveGuide.openExactAlarm(context) }
            var tick by remember { mutableIntStateOf(0) }
            @Suppress("UNUSED_EXPRESSION") tick
            // No API can verify these ColorOS toggles: rows open the
            // right screen and the switch is honest user confirmation,
            // never a fake measured "On". Battery + exact alarm above
            // are the two rows Android can actually verify.
            listOf(
                "auto_launch" to "Auto-launch",
                "background_activity" to "Background activity",
                "quick_freeze" to "Quick freeze",
                "recents_lock" to "Lock in Recents",
                "pause_unused" to "Pause if unused"
            ).forEach { (key, title) ->
                val confirmed = Prefs.keepAliveConfirmed(key)
                SettingsRow(
                    title,
                    when (key) {
                        "pause_unused", "quick_freeze" ->
                            "Turn this off · confirm here"
                        else -> "Confirm here after setting"
                    },
                    trailing = {
                        BlueSwitch(confirmed) {
                            Prefs.setKeepAliveConfirmed(key, it)
                            tick++
                        }
                    }
                ) {
                    when (key) {
                        "auto_launch" ->
                            KeepAliveGuide.openAutoLaunch(context)
                        "background_activity" ->
                            KeepAliveGuide.openBackgroundActivity(context)
                        "quick_freeze" -> {
                            KeepAliveGuide.openQuickFreeze(context)
                            ImportantPopupHub.show(
                                context, "quick_freeze",
                                "Turn off Quick freeze",
                                "Turn off Quick freeze / deep " +
                                    "sleep for Mohnish Island.")
                        }
                        "recents_lock" -> ImportantPopupHub.show(
                            context, "recents_lock",
                            "Lock in Recents",
                            "Recents → long-press Mohnish " +
                                "Island → Lock.")
                        "pause_unused" -> {
                            KeepAliveGuide.openPauseUnused(context)
                            ImportantPopupHub.show(
                                context, "pause_unused",
                                "Turn off Pause if unused",
                                "Turn off Pause app activity " +
                                    "if unused for Mohnish Island.")
                        }
                        else -> KeepAliveGuide.openAppDetails(context)
                    }
                }
            }
        }
        if (firstRun) {
            Spacer(Modifier.height(22.dp))
            Column(Modifier.padding(horizontal = 20.dp)) {
                // One exit only: "Later" did the exact
                // same thing as Done (duplicate removed).
                PrimaryButton("Done", 56) { onDone() }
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
                fontSize = 14.5.sp, lineHeight = 21.sp, color = SettingsText,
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
                "The app has no internet permission and no paid " +
                    "version. All features are free, and nothing " +
                    "leaves your phone.",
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

// ---------- Communities ----------
@Composable
fun CommunitiesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    fun open(url: String) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) { /* no browser */ }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        PageHeader("Join communities", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Telegram channel", "Updates + releases"
            ) { open(TELEGRAM_URL) }
            SettingsRow(
                "Discussion group", "Chat + bug reports"
            ) { open(TELEGRAM_CHAT_URL) }
            SettingsRow(
                "WhatsApp community", null
            ) { open(WHATSAPP_URL) }
        }
    }
}

// ---------- Help ----------
@Composable
fun HelpPage(onBack: () -> Unit, onWhyAccessibility: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
        PageHeader("Help", onBack = onBack)
        SettingsCard {
            HelpItem(
                "Island not showing?",
                "Open Permissions and fix anything marked Fix."
            )
            SettingsRow(
                "Why Accessibility?"
            ) { onWhyAccessibility() }
            HelpItem(
                "Is my data private?",
                "Yes. The app has no internet permission, " +
                    "so nothing can leave your phone. No " +
                    "account, no ads, no paid version — " +
                    "everything is free. Automatic Android " +
                    "backup is off for this app too."
            )
            HelpItem(
                "Accessibility keeps turning off?",
                "On OPPO / ColorOS: App info → ⋮ → Allow " +
                    "restricted settings. Battery → " +
                    "Unrestricted. Auto-launch and " +
                    "Background activity → On. Lock " +
                    "Mohnish Island in Recents. Then turn " +
                    "Accessibility off and on."
            )
            HelpItem(
                "Test your OTP",
                "Send yourself a new OTP. Only a fresh " +
                    "notification with a code shows the " +
                    "OTP pill — old ones do not. Check " +
                    "Notifications → OTP alerts is on."
            )
            HelpItem(
                "Charging time",
                "Time to full is an estimate from " +
                    "your phone. It can change while " +
                    "charging."
            )
            HelpItem(
                "When does Piku appear?",
                "With Pet on: charging, low battery, " +
                    "timer, stopwatch, downloads, " +
                    "delivery and ride updates, music, " +
                    "sports, countdown, headphones " +
                    "and USB. Never on OTP, payments, " +
                    "calls or private alerts."
            )
            HelpItem(
                "Duplicate pop-ups?",
                RepairCopyLogic.DUPLICATE_HELP
            )
            HelpItem(
                "Some notifications don't show",
                "Silent notifications are skipped. In Android Settings, " +
                    "set that app's notifications to Alerting."
            )
            HelpItem(
                "Reorder live activities",
                "Long-press a row and drag."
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
                "Turn off Hide phone banners first. If that fails, run: " +
                    HeadsUpBlock.RESTORE_COMMAND
            )
            HelpItem(
                "Something broken?",
                "Settings → Share diagnostics, and send the file."
            )
            HelpItem(
                "Auto-update",
                "Add this app in Obtainium for automatic updates."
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

/**
 * Home (v4.2.11, reference layout): status banner card on top,
 * big centred 80dp power circle alone in its card (no label
 * text), clean nav rows below. Same layout in light and dark;
 * only palette tokens change. Master side effects and their
 * order are unchanged.
 */
@Composable
fun HomePage(refresh: Int, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    var master by remember(refresh) { mutableStateOf(Prefs.masterEnabled) }
    val onFraction by animateFloatAsState(
        targetValue = if (master) 1f else 0f,
        animationSpec = tween(
            MasterSwitchLogic.COLOR_MS, easing = FastOutSlowIn
        ),
        label = "masterColour"
    )
    val circleColour = Color(MasterSwitchLogic.colorArgb(onFraction))
    val masterInteraction = remember { MutableInteractionSource() }
    val masterPressed by masterInteraction.collectIsPressedAsState()
    val masterScale by animateFloatAsState(
        targetValue = if (masterPressed) {
            MasterSwitchLogic.PRESS_SCALE
        } else 1f,
        animationSpec = spring(
            dampingRatio = MasterSwitchLogic.PRESS_DAMPING,
            stiffness = MasterSwitchLogic.PRESS_STIFFNESS
        ),
        label = "masterPress"
    )
    // Essential permissions at a glance, from the shared
    // snapshot (v4.2.43): confirmed problems only — CHECKING
    // during bind grace never counts as missing.
    val liveSnapshot by PermissionSnapshot.flow.collectAsState()
    val a11yBoundFlow by ExpressiveIslandAccessibilityService
        .boundFlow.collectAsState()
    val instantSnapshot = remember(refresh) {
        PermissionSnapshot.readInstant(context)
    }
    val rawSnapshot = liveSnapshot ?: instantSnapshot
    val homeSnapshot = if (a11yBoundFlow) {
        rawSnapshot.copy(
            accessibility =
                PermissionWarningLogic.State.GRANTED_BOUND)
    } else rawSnapshot
    val missing = homeSnapshot.missingCount
    val homeLimited = homeSnapshot.accessibilityLimited
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // No gear here: Settings is a bottom tab
            // (duplicate control removed, v4.2.43).
            Text(
                "Mohnish Island", fontSize = 24.sp,
                fontWeight = FontWeight.Bold, color = SettingsText,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(18.dp))
        // Status banner card.
        AnimatedContent(
            targetState = master,
            transitionSpec = {
                val dir = MasterSwitchLogic.slideDirection(
                    initialState, targetState
                )
                val spec = tween<IntOffset>(
                    MasterSwitchLogic.BANNER_MS, easing = FastOutSlowIn
                )
                val fadeSpec = tween<Float>(
                    MasterSwitchLogic.BANNER_MS, easing = FastOutSlowIn
                )
                (slideInVertically(spec) { dir * it / 2 } +
                    fadeIn(fadeSpec)) togetherWith
                    (slideOutVertically(spec) { -dir * it / 2 } +
                        fadeOut(fadeSpec))
            },
            label = "masterBanner"
        ) { on ->
            val stateColour = when {
                !on -> Color(MasterSwitchLogic.RED_ARGB)
                missing > 0 || homeLimited -> SettingsAmber
                else -> Color(MasterSwitchLogic.GREEN_ARGB)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .height(DesignTokens.HomeBannerDp.dp)
                    .clip(
                        RoundedCornerShape(
                            DesignTokens.SettingsCardRadiusDp.dp
                        )
                    )
                    .glassSurface()
                    .then(
                        // Banner always leads somewhere honest:
                        // missing/limited/master-off all open
                        // Repair (Permissions) — never a dead
                        // banner while off (v4.2.60).
                        if (missing > 0 || homeLimited || !on) {
                            Modifier
                                .semantics { role = Role.Button }
                                .clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource()
                                    },
                                    indication = null
                                ) { navigate(Page.REPAIR) }
                        } else Modifier
                    )
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(8.dp).clip(CircleShape)
                        .background(stateColour)
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        HomeStatusLogic.status(
                            on, missing, homeLimited).title,
                        color = stateColour, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp, maxLines = 1
                    )
                    Text(
                        HomeStatusLogic.status(
                            on, missing, homeLimited).subtitle,
                        color = SettingsMuted, fontSize = 13.5.sp,
                        lineHeight = 16.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        // Power card: centred circle only, no text.
        // Shrunk 190 -> 136dp (clutter P0): circle + glow
        // is 120dp, the rest was empty space.
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                .height(DesignTokens.HomePowerCardDp.dp)
                .clip(
                    RoundedCornerShape(
                        DesignTokens.SettingsCardRadiusDp.dp
                    )
                )
                .glassSurface(),
            contentAlignment = Alignment.Center
        ) {
            val glowBoxDp = MasterSwitchLogic.CIRCLE_DP +
                2f * MasterSwitchLogic.GLOW_DP
            Box(
                Modifier.size(glowBoxDp.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(glowBoxDp.dp)) {
                    val centre = Offset(size.width / 2, size.height / 2)
                    val radius = size.minDimension / 2
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to circleColour.copy(alpha = 0.35f),
                                (MasterSwitchLogic.CIRCLE_DP / glowBoxDp) to
                                    circleColour.copy(alpha = 0.35f),
                                1f to Color.Transparent
                            ),
                            center = centre,
                            radius = radius
                        ),
                        radius = radius,
                        center = centre
                    )
                }
                Box(
                    Modifier.size(MasterSwitchLogic.CIRCLE_DP.dp)
                        .graphicsLayer {
                            scaleX = masterScale
                            scaleY = masterScale
                        }
                        .clip(CircleShape)
                        .background(circleColour)
                        .semantics {
                            role = Role.Switch
                            contentDescription =
                                MasterSwitchLogic.POWER_DESCRIPTION
                            stateDescription = if (master) "On" else "Off"
                        }
                        .clickable(
                            interactionSource = masterInteraction,
                            indication = null
                        ) {
                            master = !master
                            Prefs.masterEnabled = master
                            IslandState.refreshMaster()
                            if (master) {
                                IslandService.intentionalStop = false
                                // Idempotent anchor: process may have
                                // started with master off (QA minor).
                                UninstallSource.start(context)
                                IslandService.armHeartbeat(context)
                                IslandService.start(context)
                                OverlayController.attach(context)
                                OverlayController.refreshVisibility()
                                HeadsUpBlock.reconcile(
                                    context, "master-on"
                                )
                            } else {
                                // Restore phone banners first.
                                HeadsUpBlock.reconcile(
                                    context, "master-off"
                                )
                                IslandService.stop(context)
                            }
                            Actions.haptic(context)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        Glyph.POWER, Color.White,
                        MasterSwitchLogic.GLYPH_DP.dp
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        // Clean nav rows: disc + title + chevron, live-state
        // subtitle only where it carries news.
        val notifSubtitle = when {
            !Prefs.notificationsEnabled -> "Off"
            !Prefs.notificationAppsConfigured -> "All apps"
            else -> "${Prefs.notificationApps.size} apps"
        }
        // Pet is a major feature: own Home door, first row
        // (was buried in Features — unfindable on phone).
        HomeNavRow(
            Glyph.SPARKLE, "Pet",
            if (Prefs.pikuPetEnabled) "Piku is awake"
            else "Piku is sleeping"
        ) { navigate(Page.PET) }
        // Screen Sense is inbuilt: no Home door. Toggle
        // lives in Features only (owner order 2026-12-27).
        // Slim Home: everything else lives in its tab.
        HomeNavRow(Glyph.NOTIFICATIONS, "Notifications", notifSubtitle) {
            navigate(Page.NOTIFICATIONS)
        }
        val quickOn = CAPSULE_ROWS.count { row ->
            row.keys.all { Prefs.capsuleEventEnabled(it) }
        }
        HomeNavRow(
            Glyph.BOLT, "Quick alerts", "$quickOn on"
        ) { navigate(Page.CAPSULE) }
        HomeNavRow(Glyph.TUNE, "Customize") {
            navigate(Page.APPEARANCE)
        }
        HomeNavRow(Glyph.APPS, "Features") {
            navigate(Page.SUPPORTED)
        }
        // Help has one door: Settings -> Support.
        // Library + Toolbox are bottom-nav tabs now;
        // no duplicate Home row.
    }
}

@Composable
private fun HomeNavRow(
    glyph: Glyph,
    title: String,
    subtitle: String? = null,
    subtitleColor: Color? = null,
    onClick: () -> Unit
) {
    val navSource = remember { MutableInteractionSource() }
    val navPressed by navSource.collectIsPressedAsState()
    val navScale by animateFloatAsState(
        if (navPressed) 0.98f else 1f,
        IslandMotion.press(), label = "homeNavPress")
    Row(
        Modifier.motionEnter().fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(DesignTokens.HomeNavRowDp.dp)
            .graphicsLayer {
                scaleX = navScale; scaleY = navScale
            }
            .clip(
                RoundedCornerShape(
                    DesignTokens.SettingsCardRadiusDp.dp
                )
            )
            .glassSurface()
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = navSource,
                indication = null
            ) { onClick() }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(SettingsDisc),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(glyph, SettingsDiscGlyph, 22.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold, color = SettingsText,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = subtitleColor ?: SettingsMuted,
                    fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        GlyphIcon(Glyph.CHEVRON_RIGHT, SettingsChevron, 18.dp)
    }
    Spacer(Modifier.height(14.dp))
}

// ---------- Customize ----------
@Composable
fun AppearancePage(refresh: Int, onBack: (() -> Unit)?, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    var theme by remember(refresh) { mutableStateOf(SettingsThemeState.mode) }
    var pureBlack by remember(refresh) {
        mutableStateOf(SettingsThemeState.pureBlack)
    }
    var lockScreen by remember(refresh) { mutableStateOf(Prefs.showOnLockScreen) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Customize", onBack = onBack)
        SettingsCard {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "Theme", fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                GlassSegmented(
                    listOf("System", "Light", "Dark"), theme
                ) {
                    theme = it
                    SettingsThemeState.updateMode(it)
                }
            }
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "Animation", fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                var animPreset by remember(refresh) {
                    mutableStateOf(Prefs.animationPreset)
                }
                GlassSegmented(
                    listOf("Smooth", "Snappy", "Bouncy"), animPreset
                ) {
                    animPreset = it
                    Prefs.animationPreset = it
                    IslandState.bumpAnimPreset()
                    // Feel it now: existing 5s demo preview.
                    if (Prefs.masterEnabled) {
                        IslandService.start(context)
                        OverlayController.attach(context)
                        Previews.show(context, "media")
                    }
                }
            }
            SettingsRow(
                "Pure black settings screens", null,
                trailing = {
                    BlueSwitch(pureBlack) {
                        pureBlack = it
                        SettingsThemeState.updatePureBlack(it)
                    }
                }
            )
            SettingsRow(
                "Pure black island", null,
                trailing = {
                    val islandState by IslandState.state
                        .collectAsState()
                    var pureIsland by remember(
                        refresh, islandState.alertColourTick
                    ) {
                        mutableStateOf(Prefs.pureBlackIsland)
                    }
                    BlueSwitch(pureIsland) {
                        pureIsland = it; IslandState.setPureBlackIsland(it)
                    }
                }
            )
            SettingsRow(
                "Alert colours",
                AlertColourChoice.parse(Prefs.alertColourAll)
                    ?.label ?: if (Prefs.pureBlackIsland) {
                        "Pure black"
                    } else "Default"
            ) { navigate(Page.ALERT_COLOURS) }
            SettingsRow(
                "Show on lock screen", null,
                trailing = {
                    BlueSwitch(lockScreen) { lockScreen = it; Prefs.showOnLockScreen = it }
                }
            )
            SettingsRow("Island position") { navigate(Page.CALIBRATION) }
        }
        Spacer(Modifier.height(14.dp))
        SettingsCard {
            SettingsRow("Tap & press") { navigate(Page.SHORTCUTS) }
            SettingsRow("Per-app rules") { navigate(Page.PER_APP) }
        }
    }
}

// ---------- Settings ----------
@Composable
fun AdvancedPage(
    refresh: Int, onBack: (() -> Unit)?, onHelp: () -> Unit,
    onCommunities: () -> Unit = {},
    onBackup: () -> Unit = {},
    onPermissions: () -> Unit = {}
) {
    val context = LocalContext.current
    var swipeStop by remember(refresh) { mutableStateOf(Prefs.swipeToStop) }
    var burnIn by remember(refresh) { mutableStateOf(Prefs.burnInEnabled) }
    var burnLevel by remember(refresh) { mutableStateOf(Prefs.burnInLevel) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Settings", onBack = onBack)
        SettingsCard {
            // One merged Permissions entry (setup + repair
            // used to be two rows on Home).
            SettingsRow("Permissions") { onPermissions() }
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
            // Stored values unchanged (Subtle/Balanced/Enhanced);
            // one segmented row instead of three radios.
            AnimatedVisibility(
                visible = burnIn,
                enter = MotionUi.expandEnter(
                    rememberMotionReduced()
                ),
                exit = MotionUi.expandExit(
                    rememberMotionReduced()
                )
            ) {
                Column(Modifier.padding(vertical = 12.dp)) {
                    GlassSegmented(
                        listOf("Low", "Medium", "High"),
                        when (burnLevel) {
                            "Subtle" -> "Low"
                            "Enhanced" -> "High"
                            else -> "Medium"
                        }
                    ) { label ->
                        burnLevel = when (label) {
                            "Low" -> "Subtle"
                            "High" -> "Enhanced"
                            else -> "Balanced"
                        }
                        Prefs.burnInLevel = burnLevel
                    }
                }
            }
            SettingsRow("Test island") {
                if (OverlayController.grantedNotBound(context)) {
                    ImportantPopupHub.show(
                        context, "a11y_off_on",
                        "Turn Accessibility off, then on",
                        "It is on but not connected. Turn it " +
                            "off, then on again.")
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
            SettingsRow(
                "Check for update"
            ) {
                // No INTERNET permission by design: browser check.
                try {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse(GITHUB_RELEASES_URL)
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) { /* no browser */ }
            }
            SettingsRow(
                "Join communities"
            ) { onCommunities() }
            SettingsRow(
                "Settings backup"
            ) { onBackup() }
            SettingsRow("Help") { onHelp() }
        }
    }
}

@Composable
fun DurationChips(selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(2, 5, 10, 20, 30).forEach { sec ->
            val chipBg by animateColorAsState(
                if (selected == sec) SettingsBlue else SettingsTrack,
                spring(dampingRatio = 1f, stiffness = 520f),
                label = "chipBg")
            val chipScale by animateFloatAsState(
                if (selected == sec) 1.05f else 1f,
                IslandMotion.pop(), label = "chipScale")
            Box(
                Modifier.graphicsLayer {
                    scaleX = chipScale; scaleY = chipScale
                }
                    .clip(RoundedCornerShape(50))
                    .background(chipBg)
                    .semantics { role = Role.Button }
                    .motionClickable(0.94f) { onSelect(sec) }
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

// ---------- Features ----------
@Composable
fun SupportedAppsPage(refresh: Int, onBack: (() -> Unit)?, navigate: (Page) -> Unit = {}) {
    val context = LocalContext.current
    val order = remember(refresh) {
        mutableStateListOf<String>().apply {
            // Distinct + only rows that exist on this page:
            // stored duplicates never render twice.
            addAll(
                Prefs.cardOrder.distinct().filter { key ->
                    Prefs.INTEGRATIONS.any { it.first == key }
                }
            )
        }
    }
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    val allEnabled = Prefs.INTEGRATIONS.all { Prefs.integrationEnabled(it.first) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        PageHeader("Features", onBack = onBack)
        SectionHeader("Live activities")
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
                            GravlNotificationListenerService
                                .instance?.rescanActive()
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
        if (Prefs.navSeenWhileOff &&
            !Prefs.integrationEnabled("navigation")
        ) {
            SettingsCard {
                SettingsRow(
                    "Directions is off", "Tap to turn on"
                ) {
                    Prefs.setIntegrationEnabled(
                        "navigation", true)
                    GravlNotificationListenerService
                        .instance?.rescanActive()
                    tick++
                }
            }
        }
        Text(
            "Long-press a row to reorder",
            color = SettingsMuted, fontSize = 12.sp,
            modifier = Modifier.padding(start = 24.dp, bottom = 4.dp)
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            itemsIndexed(order, key = { _, key -> key }) { _, key ->
                // GitHub#7: LazyColumn items are separate
                // subcompositions, so tick must be read HERE,
                // not only in the page above. Reading it only
                // outside left this row stale after a toggle:
                // Prefs flipped, checked never did, and the
                // switch snapped back.
                val rowEnabled = remember(tick, key) {
                    Prefs.integrationEnabled(key)
                }
                val name = Prefs.INTEGRATIONS.firstOrNull { it.first == key }?.second ?: key
                var offsetY by remember(key) { mutableFloatStateOf(0f) }
                // No drag-handle column (clutter P0):
                // long-press anywhere on the row drags to
                // reorder; preview and switch still work.
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = DesignTokens.RowHeightDp.dp)
                        .offset(y = offsetY.dp)
                        .semantics {
                            contentDescription = "Reorder $name"
                        }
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
                                        val rowHeight =
                                            DesignTokens.RowHeightDp.toFloat()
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
                            }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IntegrationIcon(key)
                    Spacer(Modifier.width(11.dp))
                    Text(
                        name, fontWeight = FontWeight.Medium, fontSize = 16.sp,
                        color = SettingsText,
                        modifier = Modifier.weight(1f)
                    )
                    PreviewButton {
                        // Preview fires the real pill even
                        // when the row is off.
                        IslandService.start(context)
                        Previews.show(context, key)
                    }
                    Spacer(Modifier.width(8.dp))
                    BlueSwitch(rowEnabled) { enabled ->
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
                                "screen_recording", "clock",
                                "navigation" ->
                                    GravlNotificationListenerService
                                        .instance?.rescanActive()
                            }
                        }
                        tick++
                    }
                }
            }
            item(key = "features_sections") {
                // GitHub#7: read tick inside this item too.
                @Suppress("UNUSED_EXPRESSION") tick
                V452FeaturesSections(
                    tick = tick,
                    onTick = { tick++ },
                    navigate = navigate
                )
                Spacer(Modifier.height(26.dp))
            }
        }
    }
    }
}

/**
 * Features sections (v4.2.52 declutter): grouped cards with
 * headers, ~2 screens. One home per setting: OTP + Payment
 * are a link row only (single disclaimer gate in
 * Notifications), My QR setup is a sub-page, pet faces and
 * sub-options render only when the pet is ON.
 */
@Composable
private fun V452FeaturesSections(
    tick: Int,
    onTick: () -> Unit,
    navigate: (Page) -> Unit
) {
    @Suppress("UNUSED_EXPRESSION") tick
    val ctx = LocalContext.current
    val idleOn = remember(tick) { Prefs.idlePillEnabled }
    val momentsOn = remember(tick) { Prefs.momentsEnabled }
    val liveMirror = remember(tick) { Prefs.liveUpdateMirror }
    val lockWake = remember(tick) { Prefs.chargingLockWake }
    // v4.2.77 packed toggles (grouped under "More" below).
    val batterySaver = remember(tick) { Prefs.islandBatterySaver }
    val networkSpeed = remember(tick) { Prefs.networkSpeedEnabled }
    val calendarGranted = remember(tick) {
        ctx.checkSelfPermission(
            android.Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }
    val calendarPill = remember(tick) {
        Prefs.calendarPillEnabled && calendarGranted
    }
    val cleanBar = remember(tick) { Prefs.cleanStatusBarEnabled }
    val calendarLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            Prefs.calendarPillEnabled = true
        } else {
            Prefs.calendarPillEnabled = false
            ImportantPopupHub.show(
                ctx, "calendar_access_needed",
                "Calendar access needed",
                "Calendar pill needs calendar access. " +
                    "Allow it in app settings, then turn " +
                    "Calendar pill on again.",
                actionLabel = "Open app settings"
            ) {
                try {
                    ctx.startActivity(
                        Intent(
                            Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${ctx.packageName}")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) { /* ignore */ }
            }
        }
        onTick()
    }
    // Backup restore / grant landed since last visit:
    // make the dream component and clean status bar match
    // the stored choices (never-stuck restore included).
    LaunchedEffect(Unit) {
        // Share to Island is always on (v4.2.78
        // minimalist audit): keep its component enabled
        // even if an old build disabled it.
        try {
            ctx.packageManager.setComponentEnabledSetting(
                android.content.ComponentName(
                    ctx, ShareActivity::class.java),
                PackageManager
                    .COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP)
        } catch (e: Exception) { /* ignore */ }
        setStandbyComponent(ctx, Prefs.standbyEnabled)
        CleanStatusBar.reconcile(
            ctx, Prefs.cleanStatusBarStore, Prefs.masterEnabled)
    }

    SectionHeader("Downloads")
    SettingsCard {
        SettingsRow("Download progress apps") {
            navigate(Page.PROGRESS_APPS)
        }
        LiveUpdateMirrorRow(liveMirror) {
            Prefs.liveUpdateMirror = it
            LiveMirror.refresh()
            onTick()
        }
    }

    SectionHeader("Island")
    SettingsCard {
        SettingsRow(
            "Idle time + battery",
            "Shown when nothing else is",
            trailing = {
                BlueSwitch(idleOn) {
                    Prefs.idlePillEnabled = it
                    OverlayController.refreshVisibility()
                    onTick()
                }
            }
        )
        SettingsRow(
            "Moment celebrations",
            "Wicket, goal, download",
            trailing = {
                BlueSwitch(momentsOn) {
                    Prefs.momentsEnabled = it; onTick()
                }
            }
        )
        SettingsRow(
            "Charging on lock screen",
            "Brief glow. Never blocks unlock. " +
                "Some phones show their own screen first.",
            trailing = {
                BlueSwitch(lockWake) {
                    Prefs.chargingLockWake = it; onTick()
                }
            }
        )
    }

    SectionHeader("Smart")
    SettingsCard {
        // Screen Sense is inbuilt; its only toggle is here
        // in Features (owner order 2026-12-27). Tap opens
        // the slim page (triggers + dim behaviour).
        SettingsRow(
            "Screen Sense",
            if (Prefs.senseScanEnabled) "On" else "Off",
            trailing = {
                BlueSwitch(Prefs.senseScanEnabled) { enable ->
                    if (enable) {
                        ImportantPopupHub.show(
                            ctx, "sense_scan_explain_features",
                            SenseScanLogic.Copy.EXPLAIN_TITLE,
                            SenseScanLogic.Copy.EXPLAIN_BODY,
                            actionLabel = "Turn on",
                            glyph = Glyph.SCREEN_SENSE
                        ) {
                            Prefs.senseScanEnabled = true
                            onTick()
                        }
                    } else {
                        Prefs.senseScanEnabled = false
                        onTick()
                    }
                }
            }
        ) { navigate(Page.SENSE_SCAN) }
        // Link only, no switch: single disclaimer gate.
        SettingsRow("OTP & payments") {
            navigate(Page.NOTIFICATIONS)
        }
    }

    SectionHeader("More")
    SettingsCard {
        SettingsRow(
            "Battery Saver",
            "Less motion, less battery",
            trailing = {
                BlueSwitch(batterySaver) {
                    Prefs.islandBatterySaver = it; onTick()
                }
            }
        )
        SettingsRow(
            "Network speed",
            "Download + upload in island",
            trailing = {
                BlueSwitch(networkSpeed) {
                    Prefs.networkSpeedEnabled = it; onTick()
                }
            }
        )
        // One row (owner screenshot: setup card was a
        // wall of text/space). Steps show only while
        // setup is incomplete; tap expands the rest.
        StandByFeatureRow(tick) { navigate(Page.STANDBY) }
        SettingsRow(
            "Calendar pill",
            if (calendarPill) "Next event in island"
            else "Needs calendar access",
            trailing = {
                BlueSwitch(calendarPill) { enable ->
                    if (!enable) {
                        Prefs.calendarPillEnabled = false
                        onTick()
                    } else if (calendarGranted) {
                        Prefs.calendarPillEnabled = true
                        onTick()
                    } else {
                        // Pref stays off until granted.
                        calendarLauncher.launch(
                            android.Manifest.permission
                                .READ_CALENDAR)
                    }
                }
            }
        )
        SettingsRow(
            "Clean status bar",
            cleanStatusBarSubtitle(ctx, cleanBar),
            trailing = {
                BlueSwitch(cleanBar) { enable ->
                    Prefs.cleanStatusBarEnabled = enable
                    val action = CleanStatusBar.reconcile(
                        ctx, Prefs.cleanStatusBarStore,
                        Prefs.masterEnabled)
                    when (action) {
                        CleanStatusBarLogic.Action
                            .NEEDS_MECHANISM ->
                            ImportantPopupHub.show(
                                ctx, "clean_bar_grant",
                                "One-time grant needed",
                                "Clean status bar needs the " +
                                    "one-time Shizuku grant, " +
                                    "same as Hide phone " +
                                    "banners. Grant it in " +
                                    "Permissions, then it " +
                                    "applies on its own.")
                        CleanStatusBarLogic.Action
                            .UNSUPPORTED_OEM ->
                            ImportantPopupHub.show(
                                ctx, "clean_bar_unsupported",
                                "Not supported here",
                                "This phone's status bar " +
                                    "does not accept the " +
                                    "change, so nothing was " +
                                    "kept changed.")
                        else -> Unit
                    }
                    onTick()
                }
            }
        )
    }

    SectionHeader("Share & QR")
    SettingsCard {
        SettingsRow("QR codes") { navigate(Page.MYQR) }
    }
}


/**
 * StandBy in Features: ONE link row only (v4.2.81).
 * Everything — templates, custom photo, brightness,
 * schedule — lives on its own page ([StandByPage]).
 * No giant card in Features.
 */
@Composable
private fun StandByFeatureRow(
    tick: Int, onOpen: () -> Unit
) {
    val standby = remember(tick) { Prefs.standbyEnabled }
    val style = remember(tick) { Prefs.standbyStyle }
    val scheduleOn = remember(tick) {
        Prefs.standbyScheduleEnabled
    }
    SettingsRow(
        "StandBy clock",
        when {
            !standby -> "Clock while charging"
            scheduleOn -> "${style.label} · " +
                StandByScheduleLogic.summary(
                    true,
                    Prefs.standbyScheduleStartMin,
                    Prefs.standbyScheduleEndMin,
                    Prefs.standbyUse24h)
            else -> "${style.label} · On"
        }
    ) { onOpen() }
}

@Composable
internal fun StandByTimeChip(
    label: String, time: String, modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier.clip(RoundedCornerShape(14.dp))
            .background(SettingsChipBg)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "$label  $time", fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = SettingsText)
    }
}

/** Minimalist time picker: clock only, Set/Cancel. */
@OptIn(
    androidx.compose.material3
        .ExperimentalMaterial3Api::class)
@Composable
internal fun StandByTimePickerDialog(
    title: String, initialMin: Int, use24h: Boolean,
    onDismiss: () -> Unit, onPick: (Int) -> Unit
) {
    val state = androidx.compose.material3
        .rememberTimePickerState(
            initialHour = initialMin / 60,
            initialMinute = initialMin % 60,
            is24Hour = use24h)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                title, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsText)
        },
        text = {
            androidx.compose.material3.TimePicker(state)
        },
        confirmButton = {
            Text(
                "Set", fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsText,
                modifier = Modifier
                    .clickable {
                        onPick(
                            StandByScheduleLogic
                                .minuteOfDay(
                                    state.hour, state.minute))
                    }
                    .padding(8.dp))
        },
        dismissButton = {
            Text(
                "Cancel", fontSize = 15.sp,
                color = SettingsText,
                modifier = Modifier
                    .clickable { onDismiss() }
                    .padding(8.dp))
        })
}

/** StandBy dream component follows the toggle exactly:
 *  disabled = not pickable in system Settings, so the
 *  clock can never run while StandBy is off. */
internal fun setStandbyComponent(context: Context, enabled: Boolean) {
    try {
        context.packageManager.setComponentEnabledSetting(
            android.content.ComponentName(
                context, StandByDreamService::class.java),
            if (enabled) PackageManager
                .COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP)
    } catch (e: Exception) { /* ignore */ }
}

internal fun openDreamSettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_DREAM_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e2: Exception) { /* ignore */ }
    }
}

/** One honest line for the Clean status bar row. */
private fun cleanStatusBarSubtitle(
    context: Context, enabled: Boolean
): String {
    if (!enabled) return "Hide alarm, Bluetooth, volume icons"
    val store = Prefs.cleanStatusBarStore
    return when {
        !Prefs.masterEnabled -> "Island is off"
        store.readbackMatched == false ->
            "Not supported on this phone"
        !CleanStatusBar.hasGrant(context) ->
            "Needs one-time Shizuku grant"
        store.appliedByUs -> "On"
        else -> "Applying…"
    }
}

@Composable
private fun IntegrationIcon(key: String) {
    val (glyph, bg) = when (key) {
        "otp" -> Glyph.LOCK to Color(0xFFFFB040)
        "payment" -> Glyph.CHECK to Color(0xFF30D158)
        "media" -> Glyph.MUSIC to SettingsGlyphNeutral
        "gravl" -> Glyph.HOURGLASS to SettingsGlyphGravl
        "message_alerts" -> Glyph.REPLY to Color(0xFF25D366)
        "navigation" -> Glyph.PIN to Color(0xFF3B82F6)
        "live_update" -> Glyph.REROUTE to Color(0xFF00B8A9)
        "flashlight" -> Glyph.TORCH to Color(0xFFD93025)
        "clock" -> Glyph.TIMER to SettingsGlyphNeutral
        "screen_recording" -> Glyph.RECORD to Color(0xFFFF2D40)
        "charging" -> Glyph.BOLT to Color(0xFF12B95E)
        "sports_score" -> Glyph.TROPHY to SettingsGlyphSports
        "voice_recorder" -> Glyph.MIC to Color(0xFFFF3B5C)
        "progress_indication" -> Glyph.DOWNLOAD to Color(0xFF37A8FE)
        "app_uninstalled" -> Glyph.APPS to Color(0xFFFF453A)
        "volume" -> Glyph.VOLUME to Color(0xFF3B82F6)
        else -> Glyph.WIDGETS to SettingsGlyphNeutral
    }
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(SettingsDisc),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(glyph, bg, 20.dp)
    }
}

// ---------- Hold Power for Toolbox setup ----------

/**
 * Two-step setup copy, OEM-worded. Android splits this
 * across two Settings screens and no API can set either:
 * (1) the Power hold must route to the assistant,
 * (2) Mohnish Island must be that assistant. Menu names
 * differ per OEM, so detect and say the words the user
 * will actually see. Everything else is one trade-off
 * line + one undo line — no wall of text.
 */
object PowerToolboxSetupLogic {
    enum class Oem { COLOR_OS, SAMSUNG, PIXEL, OTHER }

    fun oem(manufacturer: String?, brand: String?): Oem {
        val m = listOfNotNull(manufacturer, brand)
            .joinToString(" ").lowercase()
        return when {
            "samsung" in m -> Oem.SAMSUNG
            "oppo" in m || "oneplus" in m ||
                "realme" in m -> Oem.COLOR_OS
            "google" in m -> Oem.PIXEL
            else -> Oem.OTHER
        }
    }

    const val TITLE = "Hold Power for Toolbox"

    fun step1Title(oem: Oem): String =
        if (oem == Oem.SAMSUNG) "Side button"
        else "Power button"

    fun step1Action(oem: Oem): String = when (oem) {
        Oem.SAMSUNG -> "Long press → Digital assistant"
        Oem.PIXEL -> "Press & hold → Digital assistant"
        else -> "Press and hold → Assistant"
    }

    fun step1Path(oem: Oem): String = when (oem) {
        Oem.COLOR_OS -> "in Accessibility & convenience"
        Oem.SAMSUNG -> "in Advanced features"
        Oem.PIXEL -> "in System → Gestures"
        Oem.OTHER -> "search Settings for “Power button”"
    }

    const val STEP2_TITLE = "Default assistant"
    const val STEP2_ACTION = "→ Mohnish Island"

    fun step2Path(oem: Oem): String =
        if (oem == Oem.SAMSUNG)
            "in Apps → Choose default apps"
        else "in Apps → Default apps"

    const val TRADE_OFF =
        "Gemini gives up Power hold + assistant " +
            "gestures. “Hey Google” still works."
    const val UNDO =
        "Undo anytime — pick Gemini again in step 2."
}

/**
 * Step 1 deep link. No public intent opens the OEM
 * Power-button screen: Pixel accepts the Gestures
 * fragment, ColorOS/Samsung land on Settings home and
 * the path printed on the card guides the last taps.
 * The dialog stays open behind Settings, so step 2 is
 * waiting when the user comes back.
 */
private fun openPowerButtonSettings(
    context: Context,
    oem: PowerToolboxSetupLogic.Oem
): Boolean {
    val intent = Intent(Settings.ACTION_SETTINGS)
    if (oem == PowerToolboxSetupLogic.Oem.PIXEL) {
        intent.putExtra(
            ":settings:show_fragment",
            "com.android.settings.gestures." +
                "GestureSettingsDashboardFragment")
    }
    return BalLaunch.startActivity(context, intent)
}

@Composable
private fun PowerSetupStep(
    number: Int,
    done: Boolean,
    title: String,
    action: String,
    path: String,
    onOpen: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(
            horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top
    ) {
        val discColour by animateColorAsState(
            if (done) SettingsGreen else SettingsBlue,
            IslandMotion.glide(), label = "powerStepDisc"
        )
        Box(
            Modifier.padding(top = 1.dp).size(24.dp).clip(CircleShape)
                .background(discColour),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = done,
                transitionSpec = {
                    (scaleIn(IslandMotion.pop(), initialScale = 0.4f) +
                        fadeIn(tween(120))) togetherWith
                        (scaleOut(tween(100)) + fadeOut(tween(100)))
                },
                label = "powerStepDone"
            ) { isDone ->
                if (isDone) {
                    GlyphIcon(Glyph.CHECK, Color.White, 15.dp)
                } else {
                    Text(
                        "$number", color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsText)
            Text(
                action, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsAccentText)
            Spacer(Modifier.height(2.dp))
            Text(
                path, fontSize = 11.5.sp, lineHeight = 14.sp,
                color = SettingsMuted)
        }
        Spacer(Modifier.width(10.dp))
        Row(
            Modifier.align(Alignment.CenterVertically)
                .clip(RoundedCornerShape(50))
                .background(SettingsBlue.copy(alpha = 0.14f))
                .semantics { role = Role.Button }
                .motionClickable(0.92f) { onOpen() }
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Open", fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsAccentText)
            Spacer(Modifier.width(3.dp))
            GlyphIcon(
                Glyph.NORTH_EAST, SettingsAccentText, 13.dp)
        }
    }
}

@Composable
fun PowerToolboxSetupCard(
    oem: PowerToolboxSetupLogic.Oem,
    held: Boolean,
    onOpenStep1: () -> Unit,
    onOpenStep2: () -> Unit,
    onDismiss: () -> Unit
) {
    val dark = LocalSettingsPalette.current.dark
    Column(
        Modifier.motionEnter(riseDp = 16f).fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                if (dark) Color(0xFF171B22) else Color.White)
            .border(
                1.dp,
                if (dark) Color.White.copy(alpha = 0.10f)
                else Color.Black.copy(alpha = 0.06f),
                RoundedCornerShape(28.dp))
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(SettingsBlue.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.POWER, SettingsAccentText, 20.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                PowerToolboxSetupLogic.TITLE,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsText,
                modifier = Modifier.weight(1f))
            Box(
                Modifier.size(30.dp).clip(CircleShape)
                    .background(
                        if (dark) SettingsChipBg
                        else Color(0xFFEEF1F6))
                    .semantics {
                        role = Role.Button
                        contentDescription = "Close"
                    }
                    .motionClickable(0.88f) { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.CLOSE, SettingsMuted, 15.dp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(
                    if (dark) SettingsChipBg
                    else Color(0xFFF2F4F8))
        ) {
            PowerSetupStep(
                number = 1, done = false,
                title = PowerToolboxSetupLogic.step1Title(oem),
                action = PowerToolboxSetupLogic.step1Action(oem),
                path = PowerToolboxSetupLogic.step1Path(oem),
                onOpen = onOpenStep1)
            Box(
                Modifier.padding(start = 48.dp, end = 12.dp)
                    .fillMaxWidth().height(1.dp)
                    .background(SettingsMuted.copy(alpha = 0.18f)))
            PowerSetupStep(
                number = 2, done = held,
                title = PowerToolboxSetupLogic.STEP2_TITLE,
                action = PowerToolboxSetupLogic.STEP2_ACTION,
                path = PowerToolboxSetupLogic.step2Path(oem),
                onOpen = onOpenStep2)
        }
        Spacer(Modifier.height(16.dp))
        Row {
            GlyphIcon(
                Glyph.SPARKLE, SettingsMuted, 15.dp,
                Modifier.padding(top = 1.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                PowerToolboxSetupLogic.TRADE_OFF,
                fontSize = 13.sp, lineHeight = 18.sp,
                color = SettingsMuted)
        }
        Spacer(Modifier.height(8.dp))
        Row {
            GlyphIcon(
                Glyph.ROTATE, SettingsMuted, 15.dp,
                Modifier.padding(top = 1.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                PowerToolboxSetupLogic.UNDO,
                fontSize = 13.sp, lineHeight = 18.sp,
                color = SettingsMuted)
        }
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
    // Hold Power button (v4.2.43): live role state,
    // re-read on every ON_RESUME refresh so returning
    // from system Settings shows the truth. Four-finger
    // toggle removed: it needed Shizuku running always.
    val powerStatus = remember(refresh) {
        AssistantEntry.status(context)
    }
    var showPowerSheet by
        androidx.compose.runtime.saveable.rememberSaveable {
            mutableStateOf(false)
        }
    val capsuleShowing = IslandState.state.value.capsule != null
    fun closePillFirst() {
        ImportantPopupHub.show(
            context, "close_pill_first",
            "Close the pill first",
            "Close the island pill, then change this.")
    }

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
                    }
                }
            ) {
                if (capsuleShowing) {
                    closePillFirst()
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
                    }
                }
            ) {
                if (capsuleShowing) {
                    closePillFirst()
                } else {
                    if (!longEnabled) {
                        longEnabled = true; Prefs.longPressEnabled = true
                    }
                    navigate(Page.ACTION_LONG)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        SettingsCard {
            SettingsRow(
                PowerToolboxSetupLogic.TITLE,
                powerStatus.subtitle
            ) {
                showPowerSheet = true
            }
        }
        if (showPowerSheet) {
            val oem = PowerToolboxSetupLogic.oem(
                Build.MANUFACTURER, Build.BRAND)
            // Opens keep the dialog alive behind phone
            // Settings: finish step 1, come back, step 2
            // is still here (held re-reads on resume).
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { showPowerSheet = false }
            ) {
                PowerToolboxSetupCard(
                    oem = oem,
                    held = powerStatus.held,
                    onOpenStep1 = {
                        openPowerButtonSettings(context, oem)
                    },
                    onOpenStep2 = {
                        AssistantEntry
                            .openAssistantSettings(context)
                    },
                    onDismiss = { showPowerSheet = false })
            }
        }
        Spacer(Modifier.height(14.dp))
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
    // Shared permission snapshot (v4.2.43): live listener
    // state from the recheck chain, not a stale resume-time
    // read. CHECKING/UNKNOWN never shows the warning card
    // (bind may still be landing — the false-alarm root).
    val liveSnapshot by PermissionSnapshot.flow.collectAsState()
    val instantSnapshot = remember(refresh) {
        PermissionSnapshot.readInstant(context)
    }
    val listenerState = (liveSnapshot ?: instantSnapshot)
        .notification
    val listenerBound = listenerState ==
        PermissionWarningLogic.State.GRANTED_BOUND
    val listenerGranted = listenerBound || listenerState ==
        PermissionWarningLogic.State.GRANTED_NOT_BOUND
    val listenerChecking = listenerState ==
        PermissionWarningLogic.State.CHECKING ||
        listenerState == PermissionWarningLogic.State.UNKNOWN
    val bannerStatus = remember(refresh, bannerTick, hideBanners, enabled) {
        HeadsUpBlock.status(context)
    }
    val bannerBlocked = bannerStatus.startsWith("Blocked") ||
        bannerStatus.startsWith("Already blocked")
    val needsGuidance = hideBanners && enabled && !bannerBlocked &&
        !HeadsUpBlock.mechanismAvailable(context)
    // Repair text stays collapsed while healthy; it opens on its
    // own when banner blocking is broken, or when the status
    // line is tapped.
    var repairExpanded by remember(refresh) { mutableStateOf(false) }
    val showRepair = repairExpanded || needsGuidance ||
        (hideBanners && enabled && !bannerBlocked &&
            bannerStatus.contains("Couldn't"))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Notifications", onBack = onBack)
        if (!listenerBound && !listenerChecking) {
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
        SectionHeader("Show")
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
                null,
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
            Row(
                Modifier.fillMaxWidth()
                    .semantics {
                        role = Role.Button
                        contentDescription = "Banner repair"
                    }
                    .motionClickable(0.99f) {
                        repairExpanded = !repairExpanded
                    }
                    .padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    bannerStatus,
                    color = if (bannerBlocked) {
                        SettingsGreen
                    } else SettingsMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
                val repairRot by animateFloatAsState(
                    if (showRepair) 90f else 0f,
                    IslandMotion.glide(), label = "repairChevron"
                )
                Box(Modifier.graphicsLayer {
                    rotationZ = repairRot
                }) {
                    GlyphIcon(
                        Glyph.CHEVRON_RIGHT,
                        SettingsChevron, 18.dp
                    )
                }
            }
            if (showRepair && needsGuidance) {
                Text(
                    "Turn on Shizuku in Permissions, or grant once via ADB. Tap to copy:",
                    color = SettingsMuted, fontSize = 13.sp, lineHeight = 17.sp
                )
                Text(
                    HeadsUpBlock.GRANT_COMMAND,
                    color = SettingsAccentText, fontSize = 12.5.sp, lineHeight = 17.sp,
                    modifier = Modifier
                        .semantics { role = Role.Button; contentDescription = "Copy grant command" }
                        .motionClickable(0.98f) {
                            val cm = context.getSystemService(
                                ClipboardManager::class.java
                            )
                            cm?.setPrimaryClip(
                                ClipData.newPlainText(
                                    "grant", HeadsUpBlock.GRANT_COMMAND
                                )
                            )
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
            if (showRepair && bannerBlocked &&
                Prefs.headsUpAppliedByUs
            ) {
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
            if (showRepair && hideBanners && recentPkgs.isNotEmpty()) {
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
                        label, null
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
            var otpOn by remember(refresh) {
                mutableStateOf(Prefs.otpEnabled)
            }
            SettingsRow(
                "OTP alerts", null,
                trailing = {
                    BlueSwitch(otpOn) {
                        otpOn = it
                        Prefs.otpEnabled = it
                    }
                }
            )
            var peekOn by remember(refresh) {
                mutableStateOf(Prefs.sensePeek)
            }
            SettingsRow(
                "Peek on OTP screens",
                "Small lock in the island",
                trailing = {
                    BlueSwitch(peekOn) {
                        peekOn = it
                        Prefs.sensePeek = it
                        if (it && !Prefs.screenSenseEnabled) {
                            Prefs.screenSenseEnabled = true
                        }
                    }
                }
            )
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "OTP style", fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                var otpMode by remember(refresh) {
                    mutableStateOf(Prefs.otpMode)
                }
                GlassSegmented(
                    listOf("Expanded", "Compact"), otpMode
                ) {
                    otpMode = it
                    Prefs.otpMode = it
                }
            }
            // v4.2.27 optional SMS OTP route (default off) +
            // Enhanced-notifications guidance. One row each.
            var smsOtpOn by remember(refresh) {
                mutableStateOf(
                    Prefs.smsOtpEnabled &&
                        context.checkSelfPermission(
                            android.Manifest.permission.RECEIVE_SMS
                        ) == PackageManager.PERMISSION_GRANTED
                )
            }
            SettingsRow(
                "Read SMS for OTP & payments",
                "Only to find OTP codes and payments",
                trailing = {
                    BlueSwitch(smsOtpOn) { enabled ->
                        if (enabled) {
                            val granted = context
                                .checkSelfPermission(
                                    android.Manifest.permission
                                        .RECEIVE_SMS
                                ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                Prefs.smsOtpEnabled = true
                                smsOtpOn = true
                            } else {
                                // Pref stays off until granted;
                                // thumb snaps back (LiquidGlass).
                                smsOtpOn = false
                                (context as? android.app.Activity)
                                    ?.requestPermissions(
                                        arrayOf(
                                            android.Manifest
                                                .permission.RECEIVE_SMS
                                        ), 103
                                    )
                            }
                        } else {
                            Prefs.smsOtpEnabled = false
                            smsOtpOn = false
                        }
                    }
                }
            )
            SettingsRow(
                "Show full OTP",
                "Turn off Enhanced notifications in system settings"
            ) {
                try {
                    context.startActivity(
                        Intent("android.settings.NOTIFICATION_SETTINGS")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_SETTINGS)
                                .addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK
                                )
                        )
                    } catch (e2: Exception) { /* ignore */ }
                }
            }
            // v4.2.31 disclaimer fix: a plain switch (the old
            // segmented drag detector fired repeatedly and
            // flipped state under the dialog), saveable dialog
            // state (refresh/resume can no longer reset it),
            // and a logic guard ignoring toggles while showing.
            var paymentOn by remember {
                mutableStateOf(Prefs.paymentEnabled)
            }
            var showPaymentDisclaimer by
                androidx.compose.runtime.saveable.rememberSaveable {
                    mutableStateOf(false)
                }
            SettingsRow(
                "Payment alerts", null,
                trailing = {
                    BlueSwitch(
                        paymentOn, confirmBeforeOn = true
                    ) { wantOn ->
                        when (PaymentDisclaimerLogic.onToggle(
                            wantOn, paymentOn,
                            showPaymentDisclaimer
                        )) {
                            PaymentDisclaimerLogic.Action
                                .SHOW_DISCLAIMER ->
                                showPaymentDisclaimer = true
                            PaymentDisclaimerLogic.Action.TURN_OFF -> {
                                paymentOn = false
                                Prefs.paymentEnabled = false
                            }
                            PaymentDisclaimerLogic.Action.NONE -> { }
                        }
                    }
                }
            )
            if (showPaymentDisclaimer) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        showPaymentDisclaimer = false
                    },
                    title = {
                        Text(
                            "Payment alerts",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SettingsText
                        )
                    },
                    text = {
                        Text(
                            "Payment alerts come from " +
                                "SMS and bank apps. They " +
                                "can be wrong or late.",
                            fontSize = 14.sp,
                            color = SettingsText
                        )
                    },
                    confirmButton = {
                        Text(
                            "Turn on",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SettingsText,
                            modifier = Modifier
                                .motionClickable(0.94f) {
                                    showPaymentDisclaimer = false
                                    paymentOn = true
                                    Prefs.paymentEnabled = true
                                }
                                .padding(8.dp)
                        )
                    },
                    dismissButton = {
                        Text(
                            "Cancel",
                            fontSize = 15.sp,
                            color = SettingsText,
                            modifier = Modifier
                                .motionClickable(0.94f) {
                                    showPaymentDisclaimer = false
                                    paymentOn = false
                                }
                                .padding(8.dp)
                        )
                    }
                )
            }
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "Style", fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                        .background(SettingsTrack).padding(4.dp)
                ) {
                    listOf(
                        "minimized" to "Small pill",
                        "expanded" to "Full card"
                    ).forEach { (value, label) ->
                        val segBg by animateColorAsState(
                            if (mode == value) {
                                SettingsSegmentedSelected
                            } else Color.Transparent,
                            IslandMotion.glide(), label = "notifSegBg"
                        )
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(50))
                                .background(segBg)
                                .semantics { role = Role.Button }
                                .motionClickable(0.97f) {
                                    mode = value
                                    Prefs.notificationMode = value
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label, color = SettingsText,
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
                    Text(
                        NotifDisplayLogic.label(autoHide),
                        color = SettingsAccentText,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = NotifDisplayLogic
                        .sliderPosition(autoHide).toFloat(),
                    onValueChange = {
                        autoHide = NotifDisplayLogic
                            .secondsForSlider(it.toInt())
                        Prefs.notificationAutoHideSeconds = autoHide
                    },
                    valueRange = 1f..11f,
                    steps = 9,
                    colors = SliderDefaults.colors(
                        thumbColor = SettingsBlue,
                        activeTrackColor = SettingsBlue,
                        inactiveTrackColor = SettingsTrack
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
                    }
                }
            ) { onSelectApps() }
        }
    }
}

// ---------- Quick alerts ----------
/** Per-row preview tap counts for variant cycling. */
object CapsulePreviewTaps {
    private val taps = mutableMapOf<String, Int>()
    fun next(rowTitle: String): Int {
        val tap = taps[rowTitle] ?: 0
        taps[rowTitle] = tap + 1
        return tap
    }
}

@Composable
fun CapsulePage(refresh: Int, onBack: () -> Unit, onBluetooth: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    var duration by remember(refresh) { mutableIntStateOf(Prefs.capsuleDurationSeconds) }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Quick alerts", onBack = onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item {
                // GitHub#7: LazyColumn items are separate
                // subcompositions, so tick must be read HERE,
                // not only in the page above. Reading it only
                // outside left these switches stale after a
                // toggle: Prefs flipped, checked never did,
                // and the switch snapped back.
                val allOn = remember(tick) {
                    CAPSULE_ROWS.all { row ->
                        row.keys.all {
                            Prefs.capsuleEventEnabled(it)
                        }
                    }
                }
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
                    // Paused media never auto-hides (locked rule):
                    // no shrink/hide timer setting exists anymore.
                    SettingsRow(
                        "All quick alerts", null,
                        trailing = {
                            BlueSwitch(allOn) { enabled ->
                                CAPSULE_ROWS.forEach { row ->
                                    row.keys.forEach { key ->
                                        Prefs.setCapsuleEventEnabled(
                                            key, enabled
                                        )
                                    }
                                }
                                tick++
                            }
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
            items(CAPSULE_ROWS, key = { it.title }) { row ->
                // GitHub#7: read tick inside the item (see
                // the first item above).
                val rowEnabled = remember(tick, row.title) {
                    row.keys.all { Prefs.capsuleEventEnabled(it) }
                }
                val context = LocalContext.current
                Row(
                    Modifier.fillMaxWidth().heightIn(
                        min = DesignTokens.rowHeightDp(
                            row.hint.isNotEmpty()
                        ).dp
                    )
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            row.title, fontWeight = FontWeight.Medium,
                            fontSize = 16.sp, color = SettingsText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (row.hint.isNotEmpty()) {
                            Text(
                                row.hint, color = SettingsMuted,
                                fontSize = 13.sp
                            )
                        }
                    }
                    if (row.keys.any { it.startsWith("event_bluetooth") }) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape)
                                .background(SettingsTrack)
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Bluetooth devices"
                                }
                                .motionClickable(0.88f) {
                                    onBluetooth()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.CHEVRON_RIGHT, SettingsChevron, 18.dp
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    PreviewButton {
                        // Variant cycling (v454): each tap
                        // advances this row (on->off, 20->10->5,
                        // silent->vibrate->sound, BT kinds).
                        // Master off = popup, never silent.
                        if (!Prefs.masterEnabled) {
                            ImportantPopupHub.show(
                                context, "preview_master_off",
                                "Island is off",
                                "Turn on the power switch " +
                                    "on Home, then tap " +
                                    "preview again."
                            )
                        } else {
                            IslandService.start(context)
                            val tap = CapsulePreviewTaps
                                .next(row.title)
                            val event = CapsulePreviewCycle454
                                .eventFor(row.keys, tap)
                            if (event != null) {
                                CapsuleHub.firePreview(
                                    event, event.label,
                                    batteryPercent = when (event) {
                                        CapsuleEvent.LOW_BATTERY_20 ->
                                            20
                                        CapsuleEvent.LOW_BATTERY_10 ->
                                            10
                                        CapsuleEvent.LOW_BATTERY_5 ->
                                            5
                                        else -> null
                                    },
                                    btKind = CapsulePreviewCycle454
                                        .btKindFor(event, tap)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    // One switch writes every key in the pair, so
                    // on- and off-events stay wired together.
                    BlueSwitch(rowEnabled) { enabled ->
                        row.keys.forEach { key ->
                            Prefs.setCapsuleEventEnabled(key, enabled)
                        }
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
            SettingsRow(
                "Auto-detect camera", Prefs.cutoutPreset.ifBlank { null }
            ) {
                val activity = context as? android.app.Activity
                val cutout = if (Build.VERSION.SDK_INT >= 28) {
                    activity?.window?.decorView?.rootWindowInsets
                        ?.displayCutout
                } else null
                val rect = cutout?.boundingRects?.firstOrNull()
                val width = context.resources.displayMetrics
                    .widthPixels.toFloat()
                val preset = CutoutPresetLogic.detect(
                    rect?.let { it.left / width },
                    rect?.let { it.right / width }
                )
                Prefs.cutoutPreset = preset.label
                listOf("portrait", "landscape").forEach { profile ->
                    val old = Prefs.calibration(profile)
                    Prefs.saveCalibration(
                        profile, old.copy(
                            alignment = preset.alignment,
                            horizontal = preset.horizontal,
                            vertical = preset.vertical,
                            width = preset.width,
                            height = preset.height
                        )
                    )
                }
                IslandState.bumpCalibration()
            }
            CutoutPresetLogic.PRESETS.forEach { preset ->
                SettingsRow(
                    preset.label, null,
                    trailing = {
                        if (Prefs.cutoutPreset == preset.label) {
                            GlyphIcon(
                                Glyph.CHECK, SettingsBlue, 20.dp
                            )
                        }
                    }
                ) {
                    Prefs.cutoutPreset = preset.label
                    listOf("portrait", "landscape")
                        .forEach { profile ->
                            val old = Prefs.calibration(profile)
                            Prefs.saveCalibration(
                                profile, old.copy(
                                    alignment = preset.alignment,
                                    horizontal = preset.horizontal,
                                    vertical = preset.vertical,
                                    width = preset.width,
                                    height = preset.height
                                )
                            )
                        }
                    IslandState.bumpCalibration()
                    if (IslandState.state.value.cards.isEmpty()) {
                        IslandService.start(context)
                        OverlayController.attach(context)
                        Previews.show(context, "charging")
                        IslandState.setExpanded(false)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        SectionHeader("Fine tune")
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
        } else {
            Previews.rearm()
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader(label, onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Show island", null,
                trailing = {
                    BlueSwitch(calib.enabled) {
                        calib = calib.copy(enabled = it); preview()
                    }
                }
            )
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                        .background(SettingsTrack).padding(4.dp)
                ) {
                    listOf("left" to "Left", "centre" to "Centre", "right" to "Right")
                        .forEach { (value, text) ->
                            val alignBg by animateColorAsState(
                                if (calib.alignment == value) {
                                    SettingsSegmentedSelected
                                } else Color.Transparent,
                                IslandMotion.glide(),
                                label = "alignSegBg"
                            )
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(50))
                                    .background(alignBg)
                                    .semantics { role = Role.Button }
                                    .motionClickable(0.97f) {
                                        calib = calib.copy(alignment = value); preview()
                                    }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text, fontSize = 14.sp, color = SettingsText,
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
                        color = SettingsAccentText, fontWeight = FontWeight.Bold,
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
                    .motionClickable(0.97f) {
                        calib = Prefs.Calibration()
                        preview()
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Reset", color = SettingsText, fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(50))
                    .background(SettingsBlue)
                    .semantics { role = Role.Button }
                    .motionClickable(0.97f) {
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
                "${value.toInt()} dp", color = SettingsAccentText,
                fontWeight = FontWeight.Bold, fontSize = 14.sp
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = min..max,
            colors = SliderDefaults.colors(
                thumbColor = SettingsBlue,
                activeTrackColor = SettingsBlue,
                inactiveTrackColor = SettingsTrack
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
    var hideNames by remember(refresh) {
        mutableStateOf(Prefs.hideBtNames)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
        PageHeader("Bluetooth devices", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Hide device names", null,
                trailing = {
                    BlueSwitch(hideNames) {
                        hideNames = it
                        Prefs.hideBtNames = it
                    }
                }
            )
        }
        Spacer(Modifier.height(14.dp))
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
                    val override = Prefs.btTypeOverride(address)
                    SettingsRow(
                        name, null,
                        trailing = {
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                Text(
                                    override?.name?.lowercase()
                                        ?.replaceFirstChar {
                                            it.uppercase()
                                        } ?: "Auto",
                                    color = SettingsAccentText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier
                                        .semantics {
                                            role = Role.Button
                                            contentDescription =
                                                "Device type"
                                        }
                                        .motionClickable(0.92f) {
                                            val options =
                                                listOf<BtKind?>(null) +
                                                    BtKind.entries
                                            val next = options[
                                                (options.indexOf(
                                                    override
                                                ) + 1) % options.size
                                            ]
                                            Prefs.setBtTypeOverride(
                                                address, next
                                            )
                                            tick++
                                        }
                                        .padding(horizontal = 8.dp)
                                )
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
                    .motionClickable(0.99f) {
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
                // GitHub#7 audit: same pattern as Features /
                // Quick alerts — read tick inside the item,
                // not only in AppList above, so this row
                // always recomposes after a toggle.
                val isSelected = remember(
                    tick, app.pkg, effectiveSelected
                ) { app.pkg in effectiveSelected }
                Row(
                    Modifier.animateItem(
                        fadeInSpec = tween(180),
                        placementSpec = IslandMotion.glide(),
                        fadeOutSpec = tween(120)
                    ).fillMaxWidth().heightIn(min = 56.dp)
                        .semantics { role = Role.Button }
                        .motionClickable(0.99f) {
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
                                .background(SettingsTrack)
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
