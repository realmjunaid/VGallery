package com.vgallery.app.data.preferences

/** How far a side-swipe / double-tap skips on video, in seconds. */
const val VIDEO_SEEK_MIN_SECONDS = 5
const val VIDEO_SEEK_MAX_SECONDS = 60
const val VIDEO_SEEK_DEFAULT_SECONDS = 10
const val VIDEO_SEEK_STEP_SECONDS = 5

/** Clamp and snap to the stepper's step size. */
fun videoSeekSeconds(value: Int): Int {
    val snapped = ((value + VIDEO_SEEK_STEP_SECONDS / 2) / VIDEO_SEEK_STEP_SECONDS) *
        VIDEO_SEEK_STEP_SECONDS
    return snapped.coerceIn(VIDEO_SEEK_MIN_SECONDS, VIDEO_SEEK_MAX_SECONDS)
}
