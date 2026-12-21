package com.vgallery.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Shapes
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.OutlinedButton as MaterialOutlinedButton
import androidx.compose.material3.TextButton as MaterialTextButton

/**
 * Square versions of the controls Material draws round. Material's shape theme covers cards,
 * dialogs, menus and text fields, but buttons, icon ripples and switches ignore it.
 *
 * Every control here also carries the app's motion: a quick press-scale, a short fade of its
 * content while held, and - for the switch - an animated knob and track.
 */

/** The app's one corner: a light 4 dp rounding for buttons, cards, tiles and menus. */
val SoftShape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp)

private val Square = SoftShape

/** Every Material shape token, with no corner at all. */
internal val SquareShapes = Shapes(
    extraSmall = Square,
    small = Square,
    medium = Square,
    large = Square,
    extraLarge = Square,
)

/**
 * Dims content slightly while its control is held. Only [LocalContentColor] is touched, so a
 * child that sets its own colour is left alone; the change is a 120 ms alpha, not a relayout.
 */
@Composable
private fun PressedContent(
    interactionSource: InteractionSource,
    content: @Composable () -> Unit,
) {
    val pressed by interactionSource.collectIsPressedAsState()
    val alpha by animateFloatAsState(
        targetValue = if (pressed) 0.82f else 1f,
        animationSpec = motionSpec(Motion.Fast),
        label = "pressedAlpha",
    )
    val color = LocalContentColor.current
    CompositionLocalProvider(
        LocalContentColor provides color.copy(alpha = color.alpha * alpha),
        content = content,
    )
}

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .pressScale(interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val tint = LocalContentColor.current
        CompositionLocalProvider(
            LocalContentColor provides if (enabled) tint else tint.copy(alpha = 0.38f),
        ) {
            PressedContent(interactionSource, content)
        }
    }
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    MaterialButton(
        onClick = onClick,
        modifier = modifier.pressScale(interactionSource, enabled = enabled),
        enabled = enabled,
        shape = SoftShape,
        colors = colors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = { PressedContent(interactionSource) { content() } },
    )
}

@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    MaterialTextButton(
        onClick = onClick,
        modifier = modifier.pressScale(interactionSource, enabled = enabled),
        enabled = enabled,
        shape = SoftShape,
        colors = colors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = { PressedContent(interactionSource) { content() } },
    )
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    MaterialOutlinedButton(
        onClick = onClick,
        modifier = modifier.pressScale(interactionSource, enabled = enabled),
        enabled = enabled,
        shape = SoftShape,
        colors = colors,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        content = { PressedContent(interactionSource) { content() } },
    )
}

@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val on = Violet500
    val off = TextMuted
    val alpha = if (enabled) 1f else 0.38f
    val interactionSource = remember { MutableInteractionSource() }
    val toggle = if (onCheckedChange == null) {
        Modifier
    } else {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            interactionSource = interactionSource,
            indication = ripple(),
            onValueChange = onCheckedChange,
        )
    }
    // One 180 ms pass for every part of the switch, so the knob and the track land together.
    val trackColor by animateColorAsState(
        targetValue = if (checked) on.copy(alpha = alpha) else SurfaceElevated,
        animationSpec = motionSpec(Motion.Standard),
        label = "switchTrack",
    )
    val borderColor by animateColorAsState(
        targetValue = (if (checked) on else off).copy(alpha = alpha),
        animationSpec = motionSpec(Motion.Standard),
        label = "switchBorder",
    )
    val knobColor by animateColorAsState(
        targetValue = (if (checked) OnAccent else off).copy(alpha = alpha),
        animationSpec = motionSpec(Motion.Standard),
        label = "switchKnob",
    )
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 0.dp,
        animationSpec = motionSpec(Motion.Standard),
        label = "switchKnobOffset",
    )
    Box(
        modifier = modifier
            .then(toggle)
            .minimumInteractiveComponentSize()
            .size(width = 40.dp, height = 22.dp)
            .pressScale(interactionSource, enabled = enabled, pressedScale = 0.94f)
            .background(trackColor)
            .border(1.dp, borderColor)
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = knobOffset)
                .size(16.dp)
                .background(knobColor),
        )
    }
}
