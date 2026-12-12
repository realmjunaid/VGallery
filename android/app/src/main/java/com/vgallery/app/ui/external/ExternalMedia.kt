package com.vgallery.app.ui.external

import android.content.Intent
import android.net.Uri

/** A photo or video another app asked VGallery to show. */
internal data class ExternalMedia(val uri: Uri, val isVideo: Boolean)

/**
 * What an "Open with" intent is asking for, or null when VGallery should not show it. Only content
 * URIs are accepted, so another app cannot point the viewer at this app's own files.
 */
internal fun externalMediaFrom(intent: Intent?, resolvedType: String?): ExternalMedia? {
    if (intent?.action != Intent.ACTION_VIEW) return null
    val uri = intent.data?.takeIf { it.scheme == "content" } ?: return null
    val type = resolvedType?.lowercase() ?: return null
    return when {
        type.startsWith("image/") -> ExternalMedia(uri, isVideo = false)
        type.startsWith("video/") -> ExternalMedia(uri, isVideo = true)
        else -> null
    }
}
