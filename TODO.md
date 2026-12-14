# TODO

Pending requests, kept here so they survive between sessions.

- [ ] **Android: show the app type next to the version** (for the next update, per user).
  In the About / version line, append the installed ABI: `arm64-v8a` or `armeabi-v7a`
  (e.g. "VGallery 1.3.1 · arm64-v8a"). Suggested source: `Build.SUPPORTED_ABIS.first()`
  or `applicationInfo.primaryCpuAbi` (fall back to `os.arch`), rendered next to the
  version text in Settings > About and any other version label.
