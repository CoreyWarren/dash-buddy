package com.coreywarren.dashbuddy

import androidx.compose.ui.graphics.graphicsLayer

import androidx.compose.ui.draw.shadow

import androidx.compose.foundation.basicMarquee

import androidx.compose.foundation.interaction.collectIsPressedAsState

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Large rounded button. A long press (if given) opens extra options. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    bg: Color = Pal.Card,
    fg: Color = Pal.Ink,
    border: Color = Pal.Border,
    minHeight: Dp = 56.dp,
    desc: String? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val haptic = LocalHapticFeedback.current
    val long: (() -> Unit)? = if (onLongClick != null) {
        { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() }
    } else null
    val theme = LocalSongTheme.current
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed = press.collectIsPressedAsState()
    // No outlines: a plain white button becomes light grey so it still stands out from the page.
    val fill = if (bg == Pal.White) Pal.Card else bg
    val glass = LocalGlass.current
    val glow = theme?.glowColor() ?: Color(0xFF9ED8FF)
    val ink = if (glass == GlassMode.Dark && fg == Pal.Ink) Color.White else fg
    val click = Modifier
        .combinedClickable(
            interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current,
            role = Role.Button, onLongClick = long, onClick = onClick,
        )
        .then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier)

    if (glass != GlassMode.None) {
        // Glass: a window onto the scene behind (frosted and bent like glass), a tint, then the
        // reflection and edges, with the icon on top.
        val isPlay = bg == Pal.Ink
        // Settings: Play can use the same see-through glass as the other buttons.
        val playMatch = isPlay && GlassSettings["playMatch"] == 1
        val paneInk = if (playMatch) (if (glass == GlassMode.Dark) Color.White else Pal.Ink) else ink
        Box(
            modifier.heightIn(min = minHeight).clip(RoundedCornerShape(GlassRadius)).then(click),
            propagateMinConstraints = true,
        ) {
            if (isPlay && !playMatch) {
                if (theme != null && Hub.themePlay) {
                    GlassScene(
                        Modifier.matchParentSize(),
                        extraBlur = GlassSettings["playFrost"].dp,
                        refract = GlassSettings["playRefract"].dp,
                        coverAlpha = GlassSettings["bgCover"] / 100f,
                        fieldAlpha = 1f,
                        fieldColors = { th -> th.glassField().map { shade(it, th.playK(), 0.45f) } },
                    )
                } else {
                    GlassScene(Modifier.matchParentSize(), extraBlur = GlassSettings["paneFrost"].dp, refract = GlassSettings["playRefract"].dp)
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                }
            } else {
                GlassScene(
                    Modifier.matchParentSize(),
                    extraBlur = GlassSettings["paneFrost"].dp,
                    refract = if (playMatch) GlassSettings["playRefract"].dp else GlassSettings["paneRefract"].dp,
                    // "Other buttons" colour strength: how much of the colour field shows through these panes.
                    fieldAlpha = (GlassSettings["bgPattern"] / 100f) *
                        ((if (playMatch) (if (Hub.themePlay) Hub.playStrength else 0) else Hub.themeStrength) / 100f).coerceIn(0f, 3f),
                )
                Box(Modifier.matchParentSize().background(if (playMatch || bg == Pal.Card || bg == Pal.White) glass.tint() else fill.copy(alpha = 0.5f)))
            }
            Box(Modifier.matchParentSize().glassFinish(glass, pressed, glow))
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompositionLocalProvider(LocalContentColor provides paneInk) {
                    // Symbols on see-through panes can take the opposite of what shows through.
                    if (!isPlay || playMatch) InvertLayer(invertStrength("buttons"), glass.tint()) { content() } else content()
                }
            }
        }
        return
    }

    val themed = when {
        theme == null -> Modifier.background(fill)
        bg == Pal.Ink && Hub.themePlay -> Modifier.themeFill(theme, pressed)
        bg == Pal.Card && Hub.themeButtons -> Modifier.background(Pal.Card).themeWash(theme, pressed)
        else -> Modifier.background(fill)
    }
    Row(
        modifier
            .heightIn(min = minHeight)
            .clip(shape)
            .then(themed)
            .then(click)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) { content() }
    }
}

/** A selectable chip in the green "on" style. */
@Composable
fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    DButton(
        onClick, modifier,
        bg = if (selected) Pal.GreenTint else Pal.Card,
        fg = if (selected) Pal.GreenInk else Pal.Ink,
        border = if (selected) Pal.Green else Pal.Border,
        minHeight = 48.dp,
    ) { Cond(label, 17.sp) }
}

@Composable
fun Ic(v: ImageVector, size: Dp = 24.dp, desc: String? = null) {
    Icon(v, desc, Modifier.size(size), tint = LocalContentColor.current)
}

/** Plain icon button for top bars. */
@Composable
fun IconBtn(v: ImageVector, desc: String, size: Dp = 28.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = desc, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { InvertLayer(invertStrength("header")) { Icon(v, null, Modifier.size(size), tint = onGlass(Pal.Ink)) } }
}

/** Screen title with the red rule underneath. */
@Composable
fun ScreenHeader(
    title: String,
    left: (@Composable () -> Unit)? = null,
    right: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (left != null) left() else Box(Modifier.width(10.dp))
            Box(Modifier.weight(1f).padding(start = 4.dp)) {
                InvertLayer(invertStrength("header")) { Cond(title, 26.sp, color = onGlass(Pal.Ink)) }
            }
            if (right != null) Row(verticalAlignment = Alignment.CenterVertically) { right() }
        }
        if (LocalGlass.current == GlassMode.None) Box(Modifier.fillMaxWidth().height(4.dp).background(Pal.Red))
    }
}

/** List row with a coloured left stripe, as in the Snap Fulfill lists. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StripeRow(
    stripe: Color,
    title: String,
    sub: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Pal.White,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** Shown right after the text (e.g. an artist's covers): the text gives way so this always shows, and scrolls if cut off. */
    afterText: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .heightIn(min = 62.dp)
            .background(tint)
            .border(1.dp, Pal.Line)
            .drawBehind { drawRect(stripe, size = Size(6.dp.toPx(), size.height)) }
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(start = if (leading != null) 14.dp else 18.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Box(Modifier.width(12.dp))
        }
        if (afterText != null) {
            Column(Modifier.weight(1f, fill = false)) {
                Cond(title, 20.sp, Modifier.marquee(), color = Pal.Ink)
                if (sub.isNotEmpty()) Body(sub, 14.sp, Modifier.marquee(), maxLines = 1)
            }
            Box(Modifier.width(14.dp))
            afterText()
            Box(Modifier.weight(0.0001f))
        } else {
            Column(Modifier.weight(1f)) {
                Cond(title, 20.sp, color = Pal.Ink)
                if (sub.isNotEmpty()) Body(sub, 14.sp, maxLines = 1)
            }
        }
        trailing?.invoke()
    }
}

/** Bordered panel with a coloured left stripe, for menus and editors. */
@Composable
fun Panel(stripe: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .background(Pal.White)
            .border(1.dp, Pal.Line)
            .drawBehind { drawRect(stripe, size = Size(5.dp.toPx(), size.height)) }
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Body(text.uppercase(), 12.sp, modifier.padding(top = 8.dp, bottom = 6.dp))
}


/** Scrolls text sideways when it doesn't fit, over and over, like a car radio display. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.marquee(): Modifier = this.basicMarquee(
    iterations = Int.MAX_VALUE,
    initialDelayMillis = 1500,
    repeatDelayMillis = 2000,
    velocity = 40.dp,
)
