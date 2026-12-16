package com.vgallery.app.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * The app's motion system: one set of durations, curves and springs, so every animation in the
 * app feels like it comes from the same hand.
 *
 * House rules:
 *  - fast and eased: 120-260 ms, never a linear ramp;
 *  - GPU-friendly: only alpha, scale and translation are animated, never layout;
 *  - one-shot: entrance motion plays when something appears, never again on a data refresh;
 *  - respectful: with the system's animations removed [motionEnabled] is false and every helper
 *    falls back to an instant change.
 */
object Motion {
    /** No transition: the change is drawn on the next frame. */
    const val Instant = 0

    /** Taps, icon swaps, tiny colour changes. */
    const val Fast = 120

    /** The default: tabs, chips, switches, banners. */
    const val Standard = 180

    /** Something appearing or leaving the screen: panels, empty states, sections. */
    const val Emphasized = 240

    /** Large surfaces, such as the viewer overlay. */
    const val Slow = 260

    /**
     * Material's "fast out, slow in" shape: starts quickly (the touch is acknowledged at once)
     * and settles gently. The standard curve for anything that changes state in place.
     */
    val StandardEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** For things arriving: no hesitation at the start, a soft landing. */
    val EnterEasing: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    /** For things leaving: they get out of the way quickly. */
    val ExitEasing: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /** Press feedback: quick, no bounce, settles the moment the finger lifts. */
    val PressSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
    )

    /** The default tween for anything that changes state in place. */
    fun <T> standard(durationMillis: Int = Standard): TweenSpec<T> =
        tween(durationMillis = durationMillis, easing = StandardEasing)

    /** Something appearing (banners, panels, empty states). */
    fun <T> enter(durationMillis: Int = Emphasized): TweenSpec<T> =
        tween(durationMillis = durationMillis, easing = EnterEasing)

    /** Something leaving: slightly faster than it arrived. */
    fun <T> exit(durationMillis: Int = Fast): TweenSpec<T> =
        tween(durationMillis = durationMillis, easing = ExitEasing)
}

/**
 * Whether motion is allowed right now.
 *
 * Mirrors the system animator duration scale - the one "Remove animations" in the
 * accessibility settings sets to zero, `Settings.Global.ANIMATOR_DURATION_SCALE`. Compose also
 * scales every animation by that value on its own; this helper is what our modifiers read so
 * they can fall back to [snap] explicitly (and so a test can see the decision).
 *
 * The setting is a binder read, so it is resolved once per process and kept: flipping it in
 * the system settings takes effect for Compose's own animations at once, and for ours on the
 * next launch.
 */
@Composable
fun motionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) { MotionGate.enabled(context) }
}

private object MotionGate {
    @Volatile
    private var cached: Boolean? = null

    fun enabled(context: Context): Boolean {
        cached?.let { return it }
        val value = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) > 0f
        }.getOrDefault(true)
        cached = value
        return value
    }
}

/** [Motion.standard], or a snap when the user has turned animations off. */
@Composable
fun <T> motionSpec(durationMillis: Int = Motion.Standard): FiniteAnimationSpec<T> =
    if (motionEnabled()) Motion.standard(durationMillis) else snap()

/** [Motion.enter], or a snap when the user has turned animations off. */
@Composable
fun <T> motionEnterSpec(durationMillis: Int = Motion.Emphasized): FiniteAnimationSpec<T> =
    if (motionEnabled()) Motion.enter(durationMillis) else snap()

/** [Motion.exit], or a snap when the user has turned animations off. */
@Composable
fun <T> motionExitSpec(durationMillis: Int = Motion.Fast): FiniteAnimationSpec<T> =
    if (motionEnabled()) Motion.exit(durationMillis) else snap()

/** A fade-in for [androidx.compose.animation.AnimatedVisibility], with an optional vertical expansion. */
@Composable
fun motionEnter(
    expandVertically: Boolean = false,
    durationMillis: Int = Motion.Emphasized,
): EnterTransition {
    val fadeSpec: FiniteAnimationSpec<Float> = motionEnterSpec(durationMillis)
    val expandSpec: FiniteAnimationSpec<IntSize> = motionEnterSpec(durationMillis)
    val fade = fadeIn(fadeSpec)
    return if (expandVertically) {
        fade + expandVertically(expandSpec, expandFrom = Alignment.Top)
    } else {
        fade
    }
}

/** A fade-out for [androidx.compose.animation.AnimatedVisibility], with an optional vertical shrink. */
@Composable
fun motionExit(
    shrinkVertically: Boolean = false,
    durationMillis: Int = Motion.Fast,
): ExitTransition {
    val fadeSpec: FiniteAnimationSpec<Float> = motionExitSpec(durationMillis)
    val shrinkSpec: FiniteAnimationSpec<IntSize> = motionExitSpec(durationMillis)
    val fade = fadeOut(fadeSpec)
    return if (shrinkVertically) {
        fade + shrinkVertically(shrinkSpec, shrinkTowards = Alignment.Top)
    } else {
        fade
    }
}

/**
 * Press feedback: settles to [pressedScale] while the finger is down and springs back on
 * release. Runs on `graphicsLayer`, so it never re-measures or re-lays-out the content.
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val motion = motionEnabled()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = if (motion) Motion.PressSpring else snap(),
        label = "pressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * A one-shot entrance: fade plus a few pixels of lift, played the first time this node appears.
 * The played flag is remembered for as long as the node stays composed, so a data refresh (the
 * TeleDrive index poll, a download progress tick) never replays it.
 *
 * Only draws through `graphicsLayer`: no layout is animated. Use it on sections, empty states,
 * banners and dialog bodies - not on recycled lazy items, which would replay on every scroll.
 */
fun Modifier.animateEntrance(
    enabled: Boolean = true,
    durationMillis: Int = Motion.Emphasized,
    initialAlpha: Float = 0f,
    initialScale: Float = 0.99f,
    initialOffsetY: Float = 10f,
): Modifier = composed {
    val motion = motionEnabled()
    // A preview never runs effects: it would draw the first frame - invisible. Start
    // settled there, and animate only in a real composition.
    val inPreview = LocalInspectionMode.current
    var appeared by remember { mutableStateOf(inPreview) }
    LaunchedEffect(Unit) { appeared = true }
    val progress by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = if (motion && enabled && !inPreview) Motion.enter(durationMillis) else snap(),
        label = "entrance",
    )
    graphicsLayer {
        alpha = initialAlpha + (1f - initialAlpha) * progress
        scaleX = initialScale + (1f - initialScale) * progress
        scaleY = scaleX
        translationY = initialOffsetY * (1f - progress)
    }
}

/**
 * [androidx.compose.foundation.lazy.LazyItemScope.animateItem] with the app's own specs:
 * appearance and movement use the standard curve, disappearance is quick. Only use it on items
 * with stable keys - a key that changes every emission would animate on every data refresh.
 */
@Composable
fun LazyItemScope.motionAnimateItem(modifier: Modifier = Modifier): Modifier = modifier.animateItem(
    fadeInSpec = motionSpec<Float>(Motion.Standard),
    placementSpec = motionSpec<IntOffset>(Motion.Standard),
    fadeOutSpec = motionSpec<Float>(Motion.Fast),
)

/** The grid flavour of [motionAnimateItem]. */
@Composable
fun LazyGridItemScope.motionAnimateItem(modifier: Modifier = Modifier): Modifier = modifier.animateItem(
    fadeInSpec = motionSpec<Float>(Motion.Standard),
    placementSpec = motionSpec<IntOffset>(Motion.Standard),
    fadeOutSpec = motionSpec<Float>(Motion.Fast),
)

/**
 * Remembers the last non-null value of [value], so content that is animating out (a dismissed
 * banner) can still draw what it said while it leaves.
 */
@Composable
fun <T : Any> rememberLastNonNull(value: T?): T? {
    var last by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(value) { if (value != null) last = value }
    return last
}
