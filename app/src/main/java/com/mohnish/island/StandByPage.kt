package com.mohnish.island

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * StandBy's own page (v4.2.81): minimalist, one home for
 * everything — live preview, template picker, custom
 * photo upload + simple edits, brightness, schedule.
 * Features keeps a single link row to here.
 */
@Composable
fun StandByPage(refresh: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    fun bump() { tick++ }

    val enabled = remember(tick, refresh) {
        Prefs.standbyEnabled
    }
    var style by remember(tick, refresh) {
        mutableStateOf(Prefs.standbyStyle)
    }
    var custom by remember(tick, refresh) {
        mutableStateOf(Prefs.standbyCustomSettings)
    }
    var photoVersion by remember { mutableIntStateOf(0) }
    val hasPhoto = remember(tick, photoVersion) {
        StandByCustomPhoto.exists(context)
    }
    val photoBitmap by produceState<androidx.compose.ui
        .graphics.ImageBitmap?>(null, photoVersion, tick) {
        value = withContext(Dispatchers.IO) {
            StandByCustomPhoto.decode(context, 540)
                ?.asImageBitmap()
        }
    }
    val use24 = remember(tick, refresh) { Prefs.standbyUse24h }
    val scheduleOn = remember(tick, refresh) {
        Prefs.standbyScheduleEnabled
    }
    val startMin = remember(tick, refresh) {
        Prefs.standbyScheduleStartMin
    }
    val endMin = remember(tick, refresh) {
        Prefs.standbyScheduleEndMin
    }
    val activation = remember(tick, enabled) {
        if (enabled) StandByActivation.read(context) else null
    }
    val dreamReady = activation?.dreamReady ?: false
    var pickingStart by remember {
        mutableStateOf<Boolean?>(null)
    }

    fun saveCustom(next: StandByCustomSettings) {
        custom = next.sanitized()
        Prefs.standbyCustomSettings = custom
    }
    fun selectStyle(next: StandByClockStyle) {
        style = next
        Prefs.standbyStyle = next
    }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val auto = withContext(Dispatchers.IO) {
                StandByCustomPhoto.import(context, uri)
            }
            if (auto == null) {
                ImportantPopupHub.show(
                    context, "standby_photo_failed",
                    "Photo not added",
                    "That image could not be read. " +
                        "Try another photo.")
            } else {
                // Automated crop/placement/contrast are
                // already chosen; user can adjust below.
                saveCustom(auto)
                photoVersion++
                selectStyle(StandByClockStyle.CUSTOM)
                bump()
            }
        }
    }
    fun pickPhoto() {
        photoLauncher.launch(
            PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia
                    .ImageOnly))
    }

    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 110.dp)
    ) {
        PageHeader("StandBy", null, onBack = onBack)

        SettingsCard {
            SettingsRow(
                "StandBy clock",
                if (enabled) style.label
                else "Clock while charging",
                trailing = {
                    BlueSwitch(enabled) {
                        Prefs.standbyEnabled = it
                        setStandbyComponent(context, it)
                        bump()
                    }
                }
            )
            if (enabled && !dreamReady) {
                Column(
                    Modifier.padding(top = 4.dp, bottom = 10.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(5.dp)
                ) {
                    activation?.let { state ->
                        StandByActivationLogic.checklist(state)
                            .forEach { (label, done) ->
                                Row(
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (done) "✓" else "○",
                                        fontSize = 13.sp,
                                        color = if (done)
                                            Color(0xFF22E570)
                                        else SettingsMuted)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        label, fontSize = 13.sp,
                                        color = if (done)
                                            SettingsText
                                        else SettingsMuted)
                                }
                            }
                    }
                    Spacer(Modifier.height(4.dp))
                    StandByPageButton("Screensaver settings") {
                        openDreamSettings(context)
                    }
                }
            }
            if (enabled) {
                Box(
                    Modifier.fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clip(CircleShape)
                        .background(SettingsChipBg)
                        .clickable {
                            context.startActivity(
                                Intent(
                                    context,
                                    StandByActivity::class.java))
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Open now", fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SettingsText)
                }
            }
        }

        // ---- live preview (the real surface) ----
        SectionHeader("Preview")
        Box(
            Modifier.padding(horizontal = 20.dp)
                .fillMaxWidth().height(470.dp)
                .clip(RoundedCornerShape(28.dp))
                .border(
                    1.dp, Color.White.copy(alpha = 0.18f),
                    RoundedCornerShape(28.dp))
        ) {
            key(style, custom, use24, photoVersion) {
                StandByClock(
                    landscape = false,
                    use24h = use24,
                    initialStyle = style,
                    onStyleChange = { selectStyle(it) },
                    customSettings = custom)
            }
        }

        // ---- template picker ----
        SectionHeader("Face")
        Row(
            Modifier.padding(horizontal = 20.dp)
                .fillMaxWidth(),
            horizontalArrangement =
                Arrangement.spacedBy(10.dp)
        ) {
            StandByClockStyle.entries.forEach { entry ->
                val selected = style == entry
                Column(
                    Modifier.weight(1f).clickable {
                        if (entry ==
                            StandByClockStyle.CUSTOM &&
                            !hasPhoto
                        ) pickPhoto()
                        else selectStyle(entry)
                    }.semantics {
                        contentDescription =
                            "Face ${entry.label}"
                    },
                    horizontalAlignment =
                        Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(104.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(SettingsChipBg)
                            .border(
                                if (selected) 2.dp else 1.dp,
                                if (selected) SettingsBlue
                                else Color.White
                                    .copy(alpha = 0.14f),
                                RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            entry !=
                                StandByClockStyle.CUSTOM ->
                                Image(
                                    painter = painterResource(
                                        entry.plateRes),
                                    contentDescription = null,
                                    contentScale =
                                        ContentScale.Crop,
                                    modifier =
                                        Modifier.fillMaxSize())
                            photoBitmap != null -> Image(
                                bitmap = photoBitmap!!,
                                contentDescription = null,
                                contentScale =
                                    ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = custom.zoom
                                        scaleY = custom.zoom
                                        translationX =
                                            custom.offsetX *
                                                size.width
                                        translationY =
                                            custom.offsetY *
                                                size.height
                                    })
                            else -> Text(
                                "+",
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Light,
                                color = SettingsMuted)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        entry.label,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected)
                            FontWeight.Bold
                        else FontWeight.Medium,
                        color = if (selected) SettingsText
                        else SettingsMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1)
                }
            }
        }

        // ---- custom photo edits ----
        if (style == StandByClockStyle.CUSTOM && hasPhoto) {
            SectionHeader("My photo")
            SettingsCard {
                // Drag to move, pinch to zoom — the whole
                // crop editor, no sliders for position.
                Box(
                    Modifier.fillMaxWidth().height(210.dp)
                        .padding(vertical = 10.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.Black)
                        .pointerInput(custom.zoom) {
                            detectTransformGestures {
                                    _, pan, zoomChange, _ ->
                                saveCustom(
                                    custom.copy(
                                        zoom = custom.zoom *
                                            zoomChange,
                                        offsetX = custom.offsetX +
                                            pan.x / size.width,
                                        offsetY = custom.offsetY +
                                            pan.y / size.height))
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    photoBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                                .graphicsLayer {
                                    scaleX = custom.zoom
                                    scaleY = custom.zoom
                                    translationX =
                                        custom.offsetX * size.width
                                    translationY =
                                        custom.offsetY *
                                            size.height
                                })
                    }
                    Text(
                        "Drag · pinch to zoom",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .clip(CircleShape)
                            .background(
                                Color.Black.copy(alpha = 0.45f))
                            .padding(
                                horizontal = 12.dp,
                                vertical = 5.dp))
                }
                StandByChipRow(
                    "Time position",
                    StandByTimePosition.entries.map {
                        it.label },
                    custom.position.ordinal
                ) { i ->
                    saveCustom(custom.copy(
                        position =
                            StandByTimePosition.entries[i]))
                }
                StandByChipRow(
                    "Time style",
                    StandByTimeStyle.entries.map { it.label },
                    custom.style.ordinal
                ) { i ->
                    saveCustom(custom.copy(
                        style = StandByTimeStyle.entries[i]))
                }
                StandBySliderRow(
                    "Dim photo",
                    custom.dim / 0.75f,
                    "${(custom.dim / 0.75f * 100).toInt()}%"
                ) { fraction ->
                    saveCustom(custom.copy(
                        dim = fraction * 0.75f))
                }
                Row(
                    Modifier.fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {
                    StandByMiniButton(
                        "Change photo", Modifier.weight(1f)
                    ) { pickPhoto() }
                    StandByMiniButton(
                        "Reset crop", Modifier.weight(1f)
                    ) {
                        saveCustom(custom.copy(
                            zoom = 1f,
                            offsetX = 0f, offsetY = 0f))
                    }
                    StandByMiniButton(
                        "Remove", Modifier.weight(1f)
                    ) {
                        StandByCustomPhoto.delete(context)
                        photoVersion++
                        selectStyle(
                            StandByClockStyle.MIST_GT)
                        bump()
                    }
                }
            }
        } else if (!hasPhoto) {
            Spacer(Modifier.height(14.dp))
            Box(Modifier.padding(horizontal = 20.dp)) {
                StandByPageButton("Use my photo") { pickPhoto() }
            }
        }

        // ---- brightness ----
        SectionHeader("Brightness")
        SettingsCard {
            val day = remember(tick, refresh) {
                StandByBrightnessLogic.resolvePeriod(
                    night = false,
                    stored = Prefs.standbyBrightnessDay)
            }
            val night = remember(tick, refresh) {
                StandByBrightnessLogic.resolvePeriod(
                    night = true,
                    stored = Prefs.standbyBrightnessNight)
            }
            StandBySliderRow(
                "Day",
                StandByBrightnessLogic.fractionForValue(day),
                StandByBrightnessLogic.percentText(day)
            ) { fraction ->
                Prefs.standbyBrightnessDay =
                    StandByBrightnessLogic
                        .valueForFractionFromTop(1f - fraction)
                bump()
            }
            StandBySliderRow(
                "Night",
                StandByBrightnessLogic.fractionForValue(night),
                StandByBrightnessLogic.percentText(night)
            ) { fraction ->
                Prefs.standbyBrightnessNight =
                    StandByBrightnessLogic
                        .valueForFractionFromTop(1f - fraction)
                bump()
            }
        }

        // ---- schedule + clock ----
        SectionHeader("Schedule")
        SettingsCard {
            SettingsRow(
                "Only at set times",
                StandByScheduleLogic.summary(
                    scheduleOn, startMin, endMin, use24),
                trailing = {
                    BlueSwitch(scheduleOn) {
                        Prefs.standbyScheduleEnabled = it
                        bump()
                    }
                }
            )
            if (scheduleOn) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {
                    StandByTimeChip(
                        "Start",
                        StandByScheduleLogic.format(
                            startMin, use24),
                        Modifier.weight(1f)
                    ) { pickingStart = true }
                    StandByTimeChip(
                        "End",
                        StandByScheduleLogic.format(
                            endMin, use24),
                        Modifier.weight(1f)
                    ) { pickingStart = false }
                }
            }
            SettingsRow(
                "24-hour clock",
                trailing = {
                    BlueSwitch(use24) {
                        Prefs.standbyUse24h = it; bump()
                    }
                }
            )
            SettingsRow(
                "Auto-open while charging",
                "If screensaver isn't set up",
                trailing = {
                    val fallback = remember(tick, refresh) {
                        Prefs.standbyFallback
                    }
                    BlueSwitch(fallback) {
                        Prefs.standbyFallback = it; bump()
                    }
                }
            )
        }
    }

    pickingStart?.let { isStart ->
        StandByTimePickerDialog(
            title = if (isStart) "Start" else "End",
            initialMin = if (isStart) startMin else endMin,
            use24h = use24,
            onDismiss = { pickingStart = null }
        ) { picked ->
            if (isStart) {
                Prefs.standbyScheduleStartMin = picked
            } else {
                Prefs.standbyScheduleEndMin = picked
            }
            pickingStart = null
            bump()
        }
    }
}

@Composable
private fun StandByPageButton(
    label: String, onClick: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth()
            .clip(CircleShape)
            .background(SettingsBlue)
            .clickable { onClick() }
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White)
    }
}

@Composable
private fun StandByMiniButton(
    label: String, modifier: Modifier, onClick: () -> Unit
) {
    Box(
        modifier.clip(CircleShape)
            .background(SettingsChipBg)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = SettingsText, maxLines = 1)
    }
}

@Composable
private fun StandByChipRow(
    title: String,
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(
            title, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = SettingsMuted)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            labels.forEachIndexed { i, label ->
                val active = i == selected
                Box(
                    Modifier.weight(1f)
                        .clip(CircleShape)
                        .background(
                            if (active) SettingsBlue
                            else SettingsChipBg)
                        .clickable { onSelect(i) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label, fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) Color.White
                        else SettingsText,
                        maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun StandBySliderRow(
    title: String,
    fraction: Float,
    valueText: String,
    onFraction: (Float) -> Unit
) {
    var local by remember(fraction) {
        mutableStateOf(fraction.coerceIn(0f, 1f))
    }
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = SettingsText,
                modifier = Modifier.weight(1f))
            Text(
                valueText, fontSize = 13.sp,
                color = SettingsMuted)
        }
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onFraction(local) },
            valueRange = 0f..1f)
    }
}
