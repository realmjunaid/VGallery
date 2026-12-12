package com.vgallery.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Frosted glass panel — translucent fill + hairline highlight, no heavy blur dependency. */
@Composable
fun Modifier.glassPanel(
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    fillAlpha: Float = 0.14f,
    strokeAlpha: Float = 0.18f,
): Modifier {
    val fill = Color.White.copy(alpha = fillAlpha)
    val stroke = Color.White.copy(alpha = strokeAlpha)
    return this
        .clip(shape)
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = fillAlpha + 0.04f),
                    fill,
                ),
            ),
        )
        .border(width = Dp.Hairline, color = stroke, shape = shape)
}

/** Bottom dock glass — compact, top edge rounded, soft top highlight. */
@Composable
fun Modifier.glassDock(
    topRadius: Dp = 16.dp,
    fillAlpha: Float = 0.10f,
): Modifier {
    val shape = RoundedCornerShape(topStart = topRadius, topEnd = topRadius)
    return this
        .clip(shape)
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = fillAlpha + 0.06f),
                    Color(0xCC0A0A0C),
                ),
            ),
        )
        .border(
            width = Dp.Hairline,
            brush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
            ),
            shape = shape,
        )
}

@Composable
fun Modifier.glassCard(
    radius: Dp = 14.dp,
): Modifier = glassPanel(
    shape = RoundedCornerShape(radius),
    fillAlpha = 0.09f,
    strokeAlpha = 0.14f,
)
