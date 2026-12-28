package com.mohnish.island

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // QA v4.2.7: prefs anchor guarded too (a failed init
        // must not crash launch).
        LaunchGuard.run("activity-create-prefs") { Prefs.init(this) }
        // v446: safe check FIRST, before permission requests,
        // theme/palette sync, deep-link state or any service
        // anchor. If the crash lives in theme/palette/font
        // or a permission dialog stacks over a black window,
        // the v445 safe screen (composed inside
        // MohnishIslandTheme + palette Surface) never drew.
        // The safe screen below is plain Compose with fixed
        // colours — nothing it needs can be the thing that
        // crashed. Settings are untouched either way.
        if (safeModeSafe()) {
            setContent { SafeModeScreen(onTryAgain = { tryAgain() }, onCopyDiagnostics = { DiagLog.copyDiagnostics(this) }) }
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            LaunchGuard.run("activity-create-perm-notif") {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100
                )
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            LaunchGuard.run("activity-create-perm-bt") {
                requestPermissions(
                    arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 101
                )
            }
        }
        if (masterEnabledSafe()) {
            // Belt-and-braces for force-stop-then-reopen: torch
            // callback registers on this manual launch.
            // v4.2.7: anchors isolated so the UI always opens.
            LaunchGuard.run("activity-create-flashlight") {
                FlashlightSource.start(this, from = "activity-create")
            }
            LaunchGuard.run("activity-create-service") {
                IslandService.start(this)
            }
            LaunchGuard.run("activity-create-overlay") {
                OverlayController.attach(this)
            }
        }
        // HUD "Open in app" deep link (v4.2.32).
        intent?.getStringExtra(AppNav.EXTRA_PAGE)?.let {
            AppNav.pendingPage.value = it
        }
        val showIntro = savedInstanceState == null
        LaunchGuard.run("activity-themeSync") {
            SettingsThemeState.sync()
        }
        setContent {
            MohnishIslandTheme {
                Box(Modifier.fillMaxSize()) {
                    Surface(
                        Modifier.fillMaxSize(),
                        color = LocalSettingsPalette.current.bg
                    ) {
                        SettingsRoot()
                    }
                    if (showIntro) SplashIntro()
                    // v4.2.49 What's New: once after update,
                    // main features since GitHub v4.2.40 with
                    // enable toggles for default-OFF features.
                    var whatsNew by remember {
                        mutableStateOf(
                            try {
                                val info = packageManager
                                    .getPackageInfo(packageName, 0)
                                val fresh = info.firstInstallTime ==
                                    info.lastUpdateTime
                                if (fresh) {
                                    Prefs.whatsNewSeenVersion =
                                        WhatsNewLogic.WHATS_NEW_VERSION
                                }
                                WhatsNewLogic.shouldShow(
                                    Prefs.whatsNewSeenVersion
                                        .ifBlank { null },
                                    WhatsNewLogic.WHATS_NEW_VERSION,
                                    fresh
                                )
                            } catch (t: Throwable) { false }
                        )
                    }
                    if (whatsNew) {
                        WhatsNewPopup(
                            onDismiss = {
                                Prefs.whatsNewSeenVersion =
                                    WhatsNewLogic.WHATS_NEW_VERSION
                                whatsNew = false
                            },
                        )
                    }
                }
            }
        }
    }

    /** Safe screen "Try again": clear safe + launch marker
     *  in one commit, then recreate into the normal flow.
     *  If it crashes again the handler re-enters safe mode
     *  and relaunches here once — still no loop. */
    private fun tryAgain() {
        LaunchGuard.run("activity-safeTryAgain") {
            Prefs.init(this)
            Prefs.clearSafeModeAndLaunchMarker()
        }
        recreate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (safeModeSafe()) return
        intent.getStringExtra(AppNav.EXTRA_PAGE)?.let {
            AppNav.pendingPage.value = it
        }
    }

    /** Fail CLOSED (v446): unreadable prefs = safe mode.
     *  v445 returned false here, disabling the protection
     *  exactly when prefs were broken. */
    private fun safeModeSafe(): Boolean = try {
        Prefs.safeMode
    } catch (t: Throwable) { true }

    private fun masterEnabledSafe(): Boolean = try {
        Prefs.masterEnabled
    } catch (t: Throwable) {
        LaunchGuard.run("activity-masterRead") { throw t }
        false
    }

    override fun onResume() {
        super.onResume()
        if (safeModeSafe()) return
        // Important popup: activity host owns it in front;
        // the background overlay steps aside (no duplicate).
        LaunchGuard.run("activity-resume-popup") {
            ImportantPopupHub.setActivityForeground(true)
        }
        if (masterEnabledSafe()) {
            LaunchGuard.run("activity-resume-flashlight") {
                FlashlightSource.start(this, from = "activity-resume")
            }
            LaunchGuard.run("activity-resume-service") {
                IslandService.start(this)
            }
            LaunchGuard.run("activity-resume-overlay") {
                OverlayController.attach(this)
            }
            LaunchGuard.run("activity-resume-headsup") {
                HeadsUpBlock.reapply(this, "app-open")
            }
        }
    }

    override fun onPause() {
        if (!safeModeSafe()) {
            // Unread important popup re-presents as black-glass
            // overlay (queued behind call/OTP), never lost.
            LaunchGuard.run("activity-pause-popup") {
                ImportantPopupHub.setActivityForeground(false)
            }
        }
        super.onPause()
    }
}

/**
 * Minimal safe-mode screen (v446): no app theme, no
 * settings palette, no permission work, no service or
 * overlay anchors — fixed colours only, so whatever
 * crashed cannot crash this too. "Try again" is the only
 * action; every setting stays preserved.
 */
@Composable
private fun SafeModeScreen(
    onTryAgain: () -> Unit,
    onCopyDiagnostics: () -> Boolean = { false }
) {
    var copied by remember { mutableStateOf(false) }
    val dark = isSystemInDarkTheme()
    val bg = if (dark) Color(0xFF0B0F14) else Color(0xFFF6F7F9)
    val text = if (dark) Color(0xFFF2F5F8) else Color(0xFF141A21)
    val muted = if (dark) Color(0xFF9AA7B4) else Color(0xFF5B6773)
    val accent = if (dark) Color(0xFF30E15D) else Color(0xFF0B7A33)
    Column(
        Modifier.fillMaxSize().background(bg).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "Mohnish Island",
            color = text,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Safe mode is on. The island is paused.",
            color = muted,
            fontSize = 14.sp
        )
        Spacer(Modifier.height(24.dp))
        Text(
            "Try again",
            color = accent,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { onTryAgain() }
                .padding(horizontal = 24.dp, vertical = 12.dp)
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (copied) "Copied" else "Copy diagnostics",
            color = muted,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { copied = onCopyDiagnostics() }
                .padding(horizontal = 24.dp, vertical = 12.dp)
        )
    }
}


/** v4.2.9 minimalist splash intro: island pill springs in on
 *  deep ink, fades out fast (~680ms total). Overlay only —
 *  never delays or blocks launch work underneath. */
@Composable
private fun SplashIntro() {
    var gone by remember { mutableStateOf(false) }
    val scale = remember { Animatable(0.72f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        scale.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
        delay(120)
        fade.animateTo(0f, tween(180))
        gone = true
    }
    if (gone) return
    val palette = LocalSettingsPalette.current
    Box(
        Modifier.fillMaxSize().alpha(fade.value)
            .background(palette.splashBg)
            .clickable(
                interactionSource = remember {
                    androidx.compose.foundation.interaction
                        .MutableInteractionSource()
                }, indication = null
            ) { },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.scale(scale.value)
                    .width(148.dp).height(52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF161D29)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier.size(14.dp).clip(CircleShape)
                        .background(Color(0xFF30E15D))
                )
                Spacer(Modifier.width(18.dp))
                listOf(18, 30, 13).forEach { h ->
                    Box(
                        Modifier.width(6.dp).height(h.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White)
                    )
                    Spacer(Modifier.width(7.dp))
                }
            }
            Spacer(Modifier.height(26.dp))
            Text(
                "Mohnish Island",
                color = palette.text, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
