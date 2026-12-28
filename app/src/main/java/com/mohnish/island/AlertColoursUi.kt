package com.mohnish.island

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Alert colours page (v4.2.62): All segmented control +
 * 10 group rows; each group opens a sheet with
 * Same as All / Default / Pure black / Material You,
 * 8 accent swatches and a real preview (preview =
 * production: the actual island alert fires).
 */
@Composable
fun AlertColoursPage(refresh: Int, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    var tick by remember(refresh) { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    var sheetGroup by remember { mutableStateOf<AlertGroup?>(null) }
    val materialYou = AlertColours.materialYouAvailable(
        Build.VERSION.SDK_INT
    )
    val allChoice = AlertColourChoice.parse(Prefs.alertColourAll)
    val allEffective = allChoice ?: if (Prefs.pureBlackIsland) {
        AlertColourChoice.PURE_BLACK
    } else AlertColourChoice.DEFAULT
    val hasOverrides = AlertGroup.entries.any {
        Prefs.alertColourGroup(it) != null
    } || (allChoice != null &&
        allChoice != AlertColourChoice.DEFAULT)

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Alert colours", onBack = onBack)
        SettingsCard {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    "All alerts", fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SettingsText
                )
                Spacer(Modifier.height(10.dp))
                val options = if (materialYou) {
                    listOf("Default", "Material You", "Pure black")
                } else {
                    listOf("Default", "Pure black")
                }
                GlassSegmented(options, allEffective.label) { label ->
                    val choice = AlertColourChoice.entries
                        .first { it.label == label }
                    IslandState.setAlertColourAll(choice)
                    tick++
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        SettingsCard {
            AlertGroup.entries.forEach { group ->
                val groupChoice = AlertColourChoice.parse(
                    Prefs.alertColourGroup(group)
                )
                val resolved = currentAlertColours(group, context)
                SettingsRow(
                    group.label,
                    AlertColours.rowLabel(
                        groupChoice, allChoice,
                        Prefs.pureBlackIsland, group
                    ),
                    trailing = {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            AlertColourDot(resolved)
                            Spacer(Modifier.width(10.dp))
                            GlyphIcon(
                                Glyph.CHEVRON_RIGHT,
                                SettingsChevron, 20.dp
                            )
                        }
                    }
                ) { sheetGroup = group }
            }
        }
        if (hasOverrides) {
            Spacer(Modifier.height(14.dp))
            SettingsCard {
                SettingsRow("Reset alert colours") {
                    IslandState.resetAlertColours()
                    tick++
                }
            }
        }
    }

    sheetGroup?.let { group ->
        AlertColourSheet(
            group = group,
            materialYou = materialYou,
            onChanged = { tick++ },
            onDismiss = { sheetGroup = null }
        )
    }
}

@Composable
private fun AlertColourDot(resolved: AlertColours.Resolved) {
    val fill = when {
        resolved.pureBlack -> Color.Black
        resolved.accent != null -> resolved.accent!!
        else -> SettingsMuted
    }
    Box(
        Modifier.size(18.dp).clip(CircleShape)
            .background(fill)
            .border(1.dp, SettingsChevron, CircleShape)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertColourSheet(
    group: AlertGroup,
    materialYou: Boolean,
    onChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var tick by remember(group) { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") tick
    val groupChoice = AlertColourChoice.parse(
        Prefs.alertColourGroup(group)
    )

    fun pick(choice: AlertColourChoice?) {
        IslandState.setAlertColourGroup(group, choice)
        tick++
        onChanged()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true
        ),
        containerColor = SettingsBg,
        contentColor = SettingsText
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    group.label, fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = SettingsText,
                    modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                PreviewButton {
                    fireAlertColourPreview(context, group)
                }
            }
            Spacer(Modifier.height(8.dp))
            SheetChoiceRow(
                "Same as All", groupChoice == null
            ) { pick(null) }
            SheetChoiceRow(
                "Default",
                groupChoice == AlertColourChoice.DEFAULT
            ) { pick(AlertColourChoice.DEFAULT) }
            SheetChoiceRow(
                "Pure black",
                groupChoice == AlertColourChoice.PURE_BLACK
            ) { pick(AlertColourChoice.PURE_BLACK) }
            if (materialYou) {
                SheetChoiceRow(
                    "Material You",
                    groupChoice == AlertColourChoice.MATERIAL_YOU
                ) { pick(AlertColourChoice.MATERIAL_YOU) }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AlertColourChoice.ACCENTS.forEach { accent ->
                    val argb = AlertColours.accentArgb(accent)!!
                    val selected = groupChoice == accent
                    Box(
                        Modifier.size(44.dp)
                            .semantics {
                                role = Role.Button
                                contentDescription = accent.label
                            }
                            .clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                },
                                indication = null
                            ) { pick(accent) },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(if (selected) 36.dp else 32.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            2.dp, SettingsText,
                                            CircleShape
                                        )
                                    } else Modifier
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                GlyphIcon(
                                    Glyph.CHECK, Color.White, 16.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetChoiceRow(
    label: String, selected: Boolean, onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { onClick() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, fontSize = 16.sp,
            fontWeight = if (selected) {
                FontWeight.SemiBold
            } else FontWeight.Medium,
            color = SettingsText,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            GlyphIcon(Glyph.CHECK, SettingsBlue, 20.dp)
        }
    }
}

/** Real preview = production alert, never a mock. */
private fun fireAlertColourPreview(
    context: android.content.Context, group: AlertGroup
) {
    if (group.previewKey == "capsule") {
        if (!Prefs.masterEnabled) {
            ImportantPopupHub.show(
                context, "preview_master_off",
                "Island is off",
                "Turn on the power switch on Home, " +
                    "then tap preview again."
            )
            return
        }
        IslandService.start(context)
        OverlayController.attach(context)
        CapsuleHub.firePreview(
            CapsuleEvent.WIFI_CONNECTED,
            CapsuleEvent.WIFI_CONNECTED.label
        )
    } else {
        // Previews.show gates on the master switch itself.
        Previews.show(context, group.previewKey)
    }
}
