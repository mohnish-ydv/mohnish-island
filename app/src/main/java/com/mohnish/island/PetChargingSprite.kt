package com.mohnish.island

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Master-prompt Phase 2-4: sprite-sheet charging performance.
 * ONE production renderer ([PetChargingSpriteScene]) used by
 * both the live story strip and [PetAnimationGallery], so the
 * gallery preview is pixel-identical to production — no AI
 * image/video preview anywhere.
 *
 * Sheet: assets/pet/charging_sheet.png, 28 frames, 7x4 grid,
 * each frame 1056x272 (264x68dp at 4x). Generated offline by
 * tools/pet-sprites/make_charging_sheet.py; shipped locally,
 * no internet, decoded once and cached.
 */
object PetChargingSprite {
    const val FRAMES = 28
    const val COLS = 7
    const val ROWS = 4
    const val FRAME_W = 1056
    const val FRAME_H = 272
    // Must equal production charging spec duration
    // (V457: base 3200 + 600 = 3600) so gallery timing is
    // identical to the island, per master prompt §8.
    const val DURATION_MS = 3600L

    @Volatile private var cached: ImageBitmap? = null

    fun sheet(ctx: android.content.Context): ImageBitmap? {
        cached?.let { return it }
        return try {
            ctx.assets.open("pet/charging_sheet.png").use {
                BitmapFactory.decodeStream(it)
            }?.asImageBitmap()?.also { cached = it }
        } catch (t: Throwable) {
            null
        }
    }

    /** Frame for an elapsed time; holds final pose at end. */
    fun frameAt(elapsedMs: Long, durationMs: Long): Int {
        if (durationMs <= 0) return FRAMES - 1
        val f = (elapsedMs.coerceAtLeast(0) * FRAMES /
            durationMs).toInt()
        return f.coerceIn(0, FRAMES - 1)
    }
}

/**
 * The production charging scene at actual strip geometry:
 * black pill, sprite frame fitted to the strip, percent label
 * left like the existing story strip.
 */
@Composable
fun PetChargingSpriteScene(
    elapsedMs: Long,
    durationMs: Long,
    percent: Int,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val sheet = remember { PetChargingSprite.sheet(ctx) }
    val frame = PetChargingSprite.frameAt(elapsedMs, durationMs)
    Box(modifier.background(Color.Black)) {
        Canvas(Modifier.fillMaxSize()) {
            val img = sheet ?: return@Canvas
            // Fit frame (1056x272) into canvas, centred,
            // preserving aspect — same in gallery + island.
            val scale = minOf(
                size.width / PetChargingSprite.FRAME_W,
                size.height / PetChargingSprite.FRAME_H)
            val dw = (PetChargingSprite.FRAME_W * scale).toInt()
            val dh = (PetChargingSprite.FRAME_H * scale).toInt()
            drawImage(
                image = img,
                srcOffset = IntOffset(
                    (frame % PetChargingSprite.COLS) *
                        PetChargingSprite.FRAME_W,
                    (frame / PetChargingSprite.COLS) *
                        PetChargingSprite.FRAME_H),
                srcSize = IntSize(
                    PetChargingSprite.FRAME_W,
                    PetChargingSprite.FRAME_H),
                dstOffset = IntOffset(
                    ((size.width - dw) / 2f).toInt(),
                    ((size.height - dh) / 2f).toInt()),
                dstSize = IntSize(dw, dh),
                filterQuality = FilterQuality.High)
        }
        // Live percent from the real card, top-left chip so
        // it never covers the adapter/pet/phone action.
        Text(
            "${percent.coerceIn(0, 100)}%",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart)
                .padding(start = 66.dp, top = 10.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/**
 * Internal gallery (master prompt §8): same renderer, same
 * assets, same scale/timing as production. Select (charging
 * is the only approved-in-progress animation this phase),
 * replay, pause, restart, frame scrub/inspect, actual pill
 * size. No real system alert is triggered.
 */
@Composable
fun PetAnimationGallery(onBack: () -> Unit) {
    var playing by remember { mutableStateOf(true) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableFloatStateOf(0f) }
    var runId by remember { mutableLongStateOf(0L) }
    val duration = PetChargingSprite.DURATION_MS

    LaunchedEffect(playing, runId) {
        if (!playing) return@LaunchedEffect
        var last = -1L
        while (elapsed < duration) {
            withFrameMillis { now ->
                if (last >= 0) {
                    elapsed = (elapsed + (now - last))
                        .coerceAtMost(duration)
                    scrub = elapsed.toFloat() / duration
                }
                last = now
            }
        }
        playing = false
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
    ) {
        PageHeader("Animation gallery", onBack = onBack)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                "Charging — approval build. Same renderer " +
                    "as the island.",
                fontSize = 13.sp, color = SettingsMuted)
            Spacer(Modifier.height(14.dp))
            // Actual pill geometry: expanded width, 88dp stage,
            // radius 38 — exactly the production strip.
            Box(
                Modifier.fillMaxWidth().height(88.dp)
                    .clip(RoundedCornerShape(38.dp))
            ) {
                PetChargingSpriteScene(
                    elapsedMs = elapsed,
                    durationMs = duration,
                    percent = 50,
                    modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(10.dp))
            val frame = PetChargingSprite.frameAt(elapsed, duration)
            Text(
                "Frame ${frame + 1} / ${PetChargingSprite.FRAMES}" +
                    "  ·  ${elapsed}ms / ${duration}ms",
                fontSize = 13.sp, color = SettingsMuted)
            Slider(
                value = scrub,
                onValueChange = {
                    playing = false
                    scrub = it
                    elapsed = (it * duration).toLong()
                })
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GalleryButton(if (playing) "Pause" else "Play") {
                    if (!playing && elapsed >= duration) {
                        elapsed = 0L; scrub = 0f; runId++
                    }
                    playing = !playing
                }
                GalleryButton("Restart") {
                    elapsed = 0L; scrub = 0f
                    playing = true; runId++
                }
                GalleryButton("First") {
                    playing = false; elapsed = 0L; scrub = 0f
                }
                GalleryButton("Middle") {
                    playing = false
                    elapsed = duration / 2; scrub = 0.5f
                }
                GalleryButton("Final") {
                    playing = false
                    elapsed = duration; scrub = 1f
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "Only charging is rebuilt in this phase. " +
                    "Approve this performance first; the " +
                    "remaining alerts follow the same pipeline.",
                fontSize = 13.sp, color = SettingsMuted)
        }
    }
}

@Composable
private fun GalleryButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(16.dp))
            .background(SettingsBlue.copy(alpha = 0.14f))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(
            label, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = SettingsBlue)
    }
}
