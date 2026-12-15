package com.mohnish.island

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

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

/** Tabular numerals so timers/percentages do not jitter. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")
