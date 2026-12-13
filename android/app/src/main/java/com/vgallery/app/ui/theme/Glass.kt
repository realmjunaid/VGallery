package com.vgallery.app.ui.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Frosted glass panel — translucent fill + hairline highlight, no heavy blur dependency. */
@Composable
fun Modifier.glassPanel(
    shape: Shape = RectangleShape,
    fillAlpha: Float = 0.14f,
    strokeAlpha: Float = 0.18f,
): Modifier {
    val ink = TextPrimary
    return this
        .clip(shape)
        .background(Black)
        .background(ink.copy(alpha = fillAlpha / 2f))
        .border(width = Dp.Hairline, color = ink.copy(alpha = strokeAlpha / 2f), shape = shape)
}

/** Bottom dock: a flat square bar in the theme's own colours, with a hairline on top. */
@Composable
fun Modifier.glassDock(): Modifier {
    val line = TextPrimary.copy(alpha = 0.10f)
    return this
        .background(Black)
        .drawBehind {
            drawRect(color = line, size = Size(size.width, 1.dp.toPx()))
        }
}

@Composable
fun Modifier.glassCard(
    radius: Dp = 14.dp,
): Modifier = glassPanel(
    shape = RectangleShape,
    fillAlpha = 0.09f,
    strokeAlpha = 0.14f,
)
