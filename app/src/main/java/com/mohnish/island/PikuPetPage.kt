package com.mohnish.island

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pet page (v4.2.65, minimalist): production-identical
 * preview, one toggle, two pill sizes, one test button.
 * No story gallery, no internal lists — which alerts get
 * Piku lives in Help.
 *
 * Sizes shown to the user (only these two exist):
 *  - "Max pill"  -> [PetPlacement.PURE_BLACK], the wide
 *    screen-recording style pill. Default.
 *  - "Mini pill" -> [PetPlacement.COLLAPSED], Piku inside
 *    the normal 136x41 pill.
 * Legacy placements are unreachable: [Prefs] migrates any
 * old stored value to one of these two.
 */
@Composable
fun PetPage(refresh: Int, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    var petOn by remember(refresh) {
        mutableStateOf(Prefs.pikuPetEnabled)
    }
    var replay by remember { mutableIntStateOf(0) }
    var placement by remember(refresh) {
        mutableStateOf(Prefs.pikuPetPlacement)
    }

    fun setPet(on: Boolean) {
        petOn = on
        Prefs.pikuPetEnabled = on
        // Turning Piku off stops a playing story now.
        if (!on) IslandState.cancelPikuStory("pet-off")
        OverlayController.refreshVisibility()
    }

    fun setPlacement(mode: PetPlacement) {
        placement = mode
        Prefs.pikuPetPlacement = mode
        replay++
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Pet", onBack = onBack)

        // Preview: production surface, real frames, at the
        // selected size. Tap to replay.
        Box(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(108.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF14141A))
                .semantics { role = Role.Button }
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) { replay++ },
            contentAlignment = Alignment.Center
        ) {
            when (placement) {
                PetPlacement.COLLAPSED -> Box(
                    Modifier.size(136.dp, 41.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black)
                ) {
                    PikuStorySurface(
                        "Charging · 62%",
                        Modifier.fillMaxSize(),
                        placement = placement,
                        replayKey = replay)
                }
                // Max pill (and any legacy value Prefs has
                // not migrated yet) previews as Max.
                else -> Box(
                    Modifier.align(Alignment.TopCenter)
                        .padding(top = 14.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(55.dp)
                        .clip(RoundedCornerShape(27.5.dp))
                        .background(Color.Black)
                ) {
                    // Production surface, centre punch-hole
                    // geometry; lens dot simulates camera.
                    PikuStorySurface(
                        "", Modifier.fillMaxSize(),
                        placement = PetPlacement.PURE_BLACK,
                        cutoutWidthDp = 24f,
                        cutoutDeadLeftRelDp = 136f,
                        replayKey = replay)
                    Box(
                        Modifier.align(Alignment.Center)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0A0A0E))
                            .border(1.dp,
                                Color(0xFF26262E),
                                CircleShape))
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        SettingsCard {
            SettingsRow(
                "Living Island Pet",
                if (petOn) "On" else "Off",
                trailing = {
                    BlueSwitch(petOn) { on ->
                        setPet(on)
                        if (on) {
                            ImportantPopupHub.show(
                                context, "piku_pet_on",
                                "Piku is awake",
                                "Piku joins charging and " +
                                    "other alerts. Tap the " +
                                    "pill for the full card.")
                        }
                    }
                }
            )
        }

        SectionHeader("Pill size")
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            PillSizeOption(
                label = "Max pill",
                pillWidth = 76.dp, pillHeight = 22.dp,
                selected =
                    placement != PetPlacement.COLLAPSED,
                modifier = Modifier.weight(1f)
            ) { setPlacement(PetPlacement.PURE_BLACK) }
            Spacer(Modifier.width(12.dp))
            PillSizeOption(
                label = "Mini pill",
                pillWidth = 46.dp, pillHeight = 17.dp,
                selected =
                    placement == PetPlacement.COLLAPSED,
                modifier = Modifier.weight(1f)
            ) { setPlacement(PetPlacement.COLLAPSED) }
        }
        Spacer(Modifier.height(24.dp))

        // One test: exact island flow, never a dead button
        // (turning Piku on is part of the test).
        Box(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(56.dp)
                .clip(RoundedCornerShape(50))
                .background(SettingsBlue)
                .semantics { role = Role.Button }
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) {
                    if (!petOn) setPet(true)
                    replay++
                    IslandService.start(context)
                    OverlayController.attach(context)
                    Previews.show(context, "charging")
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Test Piku",
                color = Color.White, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/** One pill-size choice: true-to-shape pill visual + name. */
@Composable
private fun PillSizeOption(
    label: String,
    pillWidth: androidx.compose.ui.unit.Dp,
    pillHeight: androidx.compose.ui.unit.Dp,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .glassSurface()
            .then(
                if (selected) Modifier.border(
                    2.dp, SettingsBlue,
                    RoundedCornerShape(24.dp))
                else Modifier
            )
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            }
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { onClick() }
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.height(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(pillWidth, pillHeight)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black)
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            label,
            color = if (selected) SettingsBlue
                else SettingsText,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold
                else FontWeight.Medium
        )
    }
}
