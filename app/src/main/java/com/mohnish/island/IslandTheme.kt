package com.mohnish.island

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp

/**
 * Plus Jakarta Sans (OFL) as the freely-licensed Google-Sans-like substitute
 * (STYLE-AUDIT P0-6). Weight mapping: titles Bold 700, pill/body SemiBold
 * 600, subtitles Medium 500. ExtraBold is not used anywhere in v4.1.
 */
val IslandFont = FontFamily(
    Font(R.font.plus_jakarta_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_bold, FontWeight.Bold)
)

/**
 * Notes fonts (v4.2.76): bundled subset OFL fonts so the
 * four choices look genuinely different on every OEM —
 * generic Serif/Monospace/Cursive map to near-identical
 * faces on ColorOS. Noto Serif, Liberation Mono, Caveat.
 */
val NoteSerifFont = FontFamily(
    Font(R.font.note_serif, FontWeight.Normal))
val NoteMonoFont = FontFamily(
    Font(R.font.note_mono, FontWeight.Normal))
val NoteHandFont = FontFamily(
    Font(R.font.note_hand, FontWeight.Normal))

/**
 * Button-label style that can never render blank
 * (v4.2.81 root cause): Plus Jakarta's natural line
 * height is 1.26em, and a label measured into a squeezed
 * fixed-height pill (last child of a weight column on a
 * short HUD / large font scale) got its glyph box
 * clipped to nothing by the pill's CircleShape — a
 * coloured button with no visible text, while the
 * tall screenshot harness showed it fine. Every hero /
 * extra / ghost / chip label uses this: explicit
 * lineHeight with room for ascenders+descenders,
 * includeFontPadding off (no double padding eating the
 * box), trim=None (glyphs are never trimmed away).
 * Callers pair it with heightIn(min=...) so the pill
 * itself can never be squeezed below the label.
 */
fun islandButtonTextStyle(
    sizeSp: Float,
    weight: FontWeight = FontWeight.Bold
): TextStyle = TextStyle(
    fontFamily = IslandFont,
    fontSize = sizeSp.sp,
    fontWeight = weight,
    lineHeight = (sizeSp * 1.35f).sp,
    platformStyle = PlatformTextStyle(
        includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None)
)

/** Tabular numerals so timers/percentages do not jitter. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/**
 * Settings-only palette (v4.2.11). Provided only inside the two
 * activities; the island overlay never reads it and stays black
 * in both modes.
 */
data class SettingsPalette(
    val dark: Boolean,
    val bg: Color,
    val card: Color,
    val chip: Color,
    val track: Color,
    val segmentedSelected: Color,
    val text: Color,
    val muted: Color,
    val section: Color,
    val chevron: Color,
    val switchOff: Color,
    val accent: Color,
    val accentText: Color,
    val green: Color,
    val amber: Color,
    val onAccent: Color,
    val glyphNeutral: Color,
    val glyphSports: Color,
    val glyphGravl: Color,
    val splashBg: Color,
    val disc: Color,
    val discGlyph: Color
)

object SettingsThemeLogic {
    /** Theme row values are stored verbatim: System / Light / Dark. */
    fun resolveDark(mode: String, systemDark: Boolean): Boolean =
        when (mode) {
            "Light" -> false
            "Dark" -> true
            else -> systemDark
        }

    /**
     * One-time v4.2.11 migration: the Theme row was dead before,
     * so a stored Light/Dark was never a real choice. Reset to
     * System once; later choices are kept.
     */
    fun migratedMode(stored: String, migrationVersion: Int): String =
        if (migrationVersion < 1) "System" else stored

    fun palette(dark: Boolean, pureBlack: Boolean): SettingsPalette =
        if (dark) darkPalette(pureBlack) else LightPalette

    val LightPalette = SettingsPalette(
        dark = false,
        bg = Color(0xFFE9EDF4),
        card = Color(0xB8FFFFFF),
        chip = Color(0x99FFFFFF),
        track = Color(0x663A4452),
        segmentedSelected = Color(0xFF2F7DF6),
        text = Color(0xFF111318),
        muted = Color(0xFF667085),
        section = Color(0xFF8A94A6),
        chevron = Color(0xFF98A2B3),
        switchOff = Color(0x553A4452),
        accent = Color(0xFF2F7DF6),
        accentText = Color(0xFF2F7DF6),
        green = Color(0xFF12B95E),
        amber = Color(0xFFE8930C),
        onAccent = Color(0xFFFFFFFF),
        glyphNeutral = Color(0xFF3A4452),
        glyphSports = Color(0xFF081424),
        glyphGravl = Color(0xFF7A9A00),
        splashBg = Color(0xFFFFFFFF),
        disc = Color(0x662F7DF6),
        discGlyph = Color(0xFF2F7DF6)
    )

    /**
     * Dark: near-black page / #16161A cards normally; Pure black
     * makes the page true #000000 with #111111 cards.
     */
    fun darkPalette(pureBlack: Boolean) = SettingsPalette(
        dark = true,
        bg = if (pureBlack) Color(0xFF000000) else Color(0xFF05070A),
        card = if (pureBlack) Color(0xCC101216) else Color(0xB8141A21),
        chip = if (pureBlack) Color(0xB31C2026) else Color(0x99303A46),
        track = Color(0x40FFFFFF),
        segmentedSelected = Color(0xFF2F7DF6),
        text = Color(0xFFFFFFFF),
        muted = Color(0xFF9AA3B2),
        section = Color(0xFF9AA3B2),
        chevron = Color(0xFF6B7280),
        switchOff = Color(0x5C787880),
        accent = Color(0xFF5A8BFF),
        accentText = Color(0xFF5B9BFF),
        green = Color(0xFF12B95E),
        amber = Color(0xFFE8930C),
        onAccent = Color(0xFFFFFFFF),
        glyphNeutral = Color(0xFFC7CEDA),
        glyphSports = Color(0xFFE8EDF5),
        glyphGravl = Color(0xFFCBFF00),
        splashBg = Color(0xFF0A0E14),
        disc = Color(0x402F7DF6),
        discGlyph = Color(0xFF6EC0F4)
    )
}

val LocalSettingsPalette = staticCompositionLocalOf<SettingsPalette> {
    SettingsThemeLogic.LightPalette
}

/**
 * Live theme state so tapping Theme / Pure black in Appearance
 * recolours every screen at once (Prefs alone is not snapshot
 * state). Activities call [sync] after Prefs.init; the theme
 * composable also syncs once as a safety net.
 */
object SettingsThemeState {
    var mode by mutableStateOf("System")
        private set
    var pureBlack by mutableStateOf(false)
        private set
    private var synced = false

    fun sync() {
        if (synced) return
        mode = Prefs.themeMode
        pureBlack = Prefs.pureBlack
        synced = true
    }

    fun updateMode(value: String) {
        mode = value
        Prefs.themeMode = value
    }

    fun updatePureBlack(value: Boolean) {
        pureBlack = value
        Prefs.pureBlack = value
    }
}

@Composable
fun MohnishIslandTheme(content: @Composable () -> Unit) {
    remember { SettingsThemeState.sync(); true }
    val systemDark = isSystemInDarkTheme()
    val dark = SettingsThemeLogic.resolveDark(
        SettingsThemeState.mode, systemDark
    )
    val palette = SettingsThemeLogic.palette(
        dark, SettingsThemeState.pureBlack
    )
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window
            ?: return@SideEffect
        val controller = androidx.core.view.WindowCompat
            .getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }
    val scheme = if (dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.card,
            onSurface = palette.text,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.muted,
            outline = palette.chevron,
            error = Color(0xFFD93025)
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.card,
            onSurface = palette.text,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.muted,
            outline = palette.chevron,
            error = Color(0xFFD93025)
        )
    }
    CompositionLocalProvider(
        LocalSettingsPalette provides palette,
        LocalTextStyle provides TextStyle(
            fontFamily = IslandFont, color = palette.text
        )
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/**
 * Single design-token source (v4.2.43 clutter P0). Settings
 * and card surfaces read these instead of local literals, so
 * radius / row height / type cannot drift per screen.
 * CardRadiusDp is the canonical island-card radius (36);
 * the morph shell must match it (see report: Logic.kt still
 * carries a 38dp geometry constant outside this file).
 */
object DesignTokens {
    // Radii.
    const val CardRadiusDp = 36
    const val SettingsCardRadiusDp = 22
    const val SettingsControlRadiusDp = 19

    // Rows: one line 52, with subtitle 64 (both >= 48 hit).
    const val RowHeightDp = 52
    const val RowHeightSubtitleDp = 64
    const val HomeNavRowDp = 64
    const val HomeBannerDp = 64

    // Home: power card shrinks 190 -> 136 (circle 80 + glow
    // 2x20 = 120 fits with margin); gear/filler already gone.
    const val HomePowerCardDp = 136

    // Spacing.
    const val PagePaddingDp = 20
    const val SectionGapDp = 14
    const val CardPaddingDp = 16

    // Type (sp).
    const val TitleSp = 24f
    const val RowTitleSp = 16f
    const val RowSubtitleSp = 13f
    const val SectionSp = 11.5f
    const val BodySp = 14f

    // Card-level motion (animation spec): incoming content
    // waits for the shell, then lands with a short blur.
    const val ContentDelayMs = 90
    const val ContentBlurDp = 6f
    const val ArtCrossfadeMs = 240
    const val AlbumTintCrossfadeMs = 400

    // Charging: one duration family, 450-600ms ease to the
    // true percent (spec). Percent text uses this; liquid /
    // arc / comet must use the same family in their files.
    const val ChargingMs = 560

    fun rowHeightDp(hasSubtitle: Boolean): Int =
        if (hasSubtitle) RowHeightSubtitleDp else RowHeightDp
}

/**
 * Morph performance budget (spec): at 120Hz a frame is
 * 8.3ms; morph UI CPU p95 must stay <= 6ms with zero
 * recompositions during morph. Pure logic only: the sampler
 * is a measurement hook for device runs (Macrobenchmark /
 * gfxinfo / Perfetto on the phone decide); nothing here
 * claims a measured p95 without a device.
 */
object MorphPerfLogic {
    const val FRAME_BUDGET_120HZ_MS = 8.3
    const val P95_BUDGET_MS = 6.0
    const val P99_BUDGET_MS = 8.3
    const val MORPH_RECOMPOSITION_BUDGET = 0

    /** Nearest-rank percentile; empty input -> 0. */
    fun percentile(samplesMs: List<Double>, p: Double): Double {
        if (samplesMs.isEmpty()) return 0.0
        val sorted = samplesMs.sorted()
        val rank = kotlin.math.ceil(p / 100.0 * sorted.size)
            .toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    fun p95(samplesMs: List<Double>): Double =
        percentile(samplesMs, 95.0)

    fun p99(samplesMs: List<Double>): Double =
        percentile(samplesMs, 99.0)

    /** True only with samples and both percentiles in budget. */
    fun withinBudget(samplesMs: List<Double>): Boolean =
        samplesMs.isNotEmpty() &&
            p95(samplesMs) <= P95_BUDGET_MS &&
            p99(samplesMs) <= P99_BUDGET_MS

    fun recompositionsWithinBudget(count: Int): Boolean =
        count <= MORPH_RECOMPOSITION_BUDGET
}

/**
 * Fixed-size ring sampler for morph frame durations. The
 * morph owner records one sample per frame (UI CPU ms);
 * [snapshot] feeds [MorphPerfLogic]. No allocation after
 * construction, safe to call from a frame callback.
 */
class MorphFrameSampler(capacity: Int = 240) {
    private val ring = DoubleArray(capacity.coerceAtLeast(1))
    private var head = 0
    var count: Int = 0
        private set

    fun record(durationMs: Double) {
        if (durationMs < 0.0 || durationMs.isNaN()) return
        ring[head] = durationMs
        head = (head + 1) % ring.size
        if (count < ring.size) count++
    }

    fun snapshot(): List<Double> =
        (0 until count).map { ring[it] }

    fun reset() {
        head = 0
        count = 0
    }
}
