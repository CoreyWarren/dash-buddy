package com.coreywarren.dashbuddy

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Light theme colours, matching the Snap Fulfill extension and the cymbal order form. */
object Pal {
    val Ink = Color(0xFF15171A)
    val Dim = Color(0xFF5C636D)
    val Line = Color(0xFFE3E6EA)
    val Card = Color(0xFFF5F6F8)
    val Border = Color(0xFFC3C9D0)
    val Track = Color(0xFFE3E6EA)
    val Range = Color(0xFFC9DBF5)
    val Red = Color(0xFFD40000)
    val RedInk = Color(0xFF8A0000)
    val Blue = Color(0xFF1554C0)
    val BlueInk = Color(0xFF0E3A85)
    val BlueTint = Color(0xFFE6EEFB)
    val Green = Color(0xFF2F8A3E)
    val GreenInk = Color(0xFF14461F)
    val GreenTint = Color(0xFFE3F2E6)
    val Violet = Color(0xFF6B3FA0)
    val VioletInk = Color(0xFF3E2260)
    val VioletTint = Color(0xFFF0EAF7)
    /** Unselected tabs: clearly quieter than the selected one. */
    val Faint = Color(0xFFA3A9B1)
    val Amber = Color(0xFFC77700)
    val AmberTint = Color(0xFFFFEBC2)
    val White = Color.White
}

/*
 * The app's font is Zen Kaku Gothic New: even widths, and Latin and Japanese drawn as one design.
 * (The names Barlow and BarlowCond are kept so the rest of the app needn't change.)
 * Korean and other scripts it lacks fall back to the phone's own font.
 */
val Barlow = FontFamily(
    Font(R.font.zen_kaku_regular, FontWeight.Normal),
    Font(R.font.zen_kaku_medium, FontWeight.Medium),
    Font(R.font.zen_kaku_medium, FontWeight.SemiBold),
    Font(R.font.zen_kaku_bold, FontWeight.Bold),
)
val BarlowCond = FontFamily(Font(R.font.zen_kaku_bold, FontWeight.Bold))

/** Zen Kaku is wider than the old narrow headline font, so headings are drawn a little smaller to keep their room. */
const val HEADING_SCALE = 0.86f

@Composable
fun DashTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Pal.Ink, onPrimary = Pal.White,
            background = Pal.White, onBackground = Pal.Ink,
            surface = Pal.White, onSurface = Pal.Ink,
        ),
        typography = Typography(bodyLarge = TextStyle(fontFamily = Barlow, fontSize = 16.sp)),
    ) {
        CompositionLocalProvider(LocalContentColor provides Pal.Ink) { content() }
    }
}

/** Bold condensed text, used for headings, buttons and times. */
@Composable
fun Cond(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    maxLines: Int = 1,
    align: TextAlign? = null,
) {
    Text(
        text, modifier,
        color = color, fontFamily = BarlowCond, fontWeight = FontWeight.Bold,
        fontSize = size * HEADING_SCALE, lineHeight = size * HEADING_SCALE * 1.25f, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, textAlign = align,
    )
}

/** Regular body text. */
@Composable
fun Body(
    text: String,
    size: TextUnit = 15.sp,
    modifier: Modifier = Modifier,
    color: Color = Pal.Dim,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text, modifier,
        color = color, fontFamily = Barlow, fontSize = size, lineHeight = size * 1.3f,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

/** Formats milliseconds as m:ss, m:ss.cc (decimals = 2) or m:ss.mmm (decimals = 3). */
fun fmt(ms: Long, decimals: Int = 0): String {
    val t = if (ms < 0) 0L else ms
    val m = t / 60000
    val rest = t % 60000
    return when (decimals) {
        0 -> String.format(Locale.US, "%d:%02d", m, rest / 1000)
        2 -> String.format(Locale.US, "%d:%05.2f", m, rest / 1000.0)
        else -> String.format(Locale.US, "%d:%06.3f", m, rest / 1000.0)
    }
}
