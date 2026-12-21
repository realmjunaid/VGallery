package com.vgallery.app.ui.settings

import android.os.Build

/**
 * The CPU ABI this install runs as (`arm64-v8a`, `armeabi-v7a`, ...), shown next to the version
 * so a user can tell which APK they have. Falls back to the JVM's `os.arch`.
 */
fun installedAbi(): String =
    Build.SUPPORTED_ABIS?.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: System.getProperty("os.arch").orEmpty().ifBlank { "unknown" }

/** "1.4.0 · arm64-v8a" */
fun versionWithAbi(versionName: String): String = "$versionName · ${installedAbi()}"
