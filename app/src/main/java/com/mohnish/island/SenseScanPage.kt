package com.mohnish.island

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Screen Sense page (v4.2.68, minimalist).
 * Inbuilt feature: no Home door, toggle lives in
 * Features. This page only explains triggers in three
 * short rows and owns the dim behaviour switch.
 */
@Composable
fun SenseScanPage(
    refresh: Int,
    onBack: () -> Unit,
    navigate: (Page) -> Unit
) {
    @Suppress("UNUSED_EXPRESSION") refresh
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val on = remember(tick, refresh) { Prefs.senseScanEnabled }
    val dimOn = remember(tick, refresh) {
        Prefs.screenSenseEnabled
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Screen Sense", null, onBack = onBack)

        SettingsCard {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape)
                        .background(
                            Color(0xFF64D2FF).copy(alpha = 0.16f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        Glyph.SCREEN_SENSE, Color(0xFF64D2FF), 27.dp
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (on) "On" else "Off",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = SettingsText
                    )
                    Text(
                        "On-device only",
                        fontSize = 13.sp, color = SettingsMuted
                    )
                }
                BlueSwitch(on) { enable ->
                    if (enable) {
                        ImportantPopupHub.show(
                            context, "sense_scan_explain_page",
                            SenseScanLogic.Copy.EXPLAIN_TITLE,
                            SenseScanLogic.Copy.EXPLAIN_BODY,
                            actionLabel = "Turn on",
                            glyph = Glyph.SCREEN_SENSE
                        ) {
                            Prefs.senseScanEnabled = true
                            tick++
                        }
                    } else {
                        Prefs.senseScanEnabled = false
                        tick++
                    }
                }
            }
            if (on) {
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SettingsBlue)
                        .clickable {
                            SenseScanHub.trigger(
                                context, "features_page",
                                settleMs = 250
                            )
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Scan this screen",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        }

        SectionHeader("Start it from")
        SettingsCard {
            SettingsRow("Toolbox tile")
            SettingsRow("Quick Settings tile")
            SettingsRow(
                "Long-press the pill",
                onClick = { navigate(Page.SHORTCUTS) }
            )
        }

        SectionHeader("Island")
        SettingsCard {
            SettingsRow(
                "Dim during video & games",
                trailing = {
                    BlueSwitch(dimOn) {
                        Prefs.screenSenseEnabled = it
                        if (it) {
                            ExpressiveIslandAccessibilityService
                                .requestScreenSenseScan(context)
                        }
                        tick++
                    }
                }
            )
        }
    }
}
