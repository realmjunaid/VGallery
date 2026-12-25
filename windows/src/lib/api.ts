import { convertFileSrc, invoke } from "@tauri-apps/api/core";

export type MediaKind = "image" | "video" | "motion";

export interface MediaItem {
  id: string;
  path: string;
  name: string;
  folder: string;
  folderPath: string;
  ext: string;
  kind: MediaKind;
  size: number;
  modified: number;
  /** Pixel width of a picture; 0 for videos until the player reports it. */
  width: number;
  height: number;
}

export interface FolderEntry {
  name: string;
  path: string;
  items: MediaItem[];
}

export interface Library {
  folders: FolderEntry[];
  roots: string[];
  totalCount: number;
  totalSize: number;
  scannedAt: number;
}

/** A single folder read on demand, e.g. when Explorer opens a file. */
export interface FolderScan {
  name: string;
  path: string;
  items: MediaItem[];
}

export interface TrashEntry {
  id: string;
  original: string;
  stored: string;
  name: string;
  size: number;
  trashedAt: number;
  kind: MediaKind;
}

export interface AppInfo {
  version: string;
  dataDir: string;
  cacheDir: string;
  roots: string[];
}

/** A subtitle or extra audio file that sits next to a video. */
export interface TrackOption {
  path: string;
  name: string;
  label: string;
  lang: string;
  format: string;
}

export interface VideoTracks {
  subtitles: TrackOption[];
  audio: TrackOption[];
}

declare global {
  interface Window {
    __TAURI_INTERNALS__?: unknown;
  }
}

export const inTauri = (): boolean => typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;

/** Turn an absolute Windows path into something an <img>/<video> can load. */
export function assetUrl(path: string): string {
  // Streams (TeleDrive) and inline data already are real URLs.
  if (/^(https?|data|blob):/i.test(path)) return path;
  if (!inTauri()) return path;
  try {
    return convertFileSrc(path);
  } catch {
    return path;
  }
}

export const scanLibrary = (): Promise<Library> => invoke<Library>("scan_library");
/** Read just the folder containing `path` (used by Explorer "Open with"). */
export const scanFolder = (path: string): Promise<FolderScan> =>
  invoke<FolderScan>("scan_folder", { path });
/** The media file this launch was asked to open, if any (one-shot). */
export const takeLaunchFile = (): Promise<string | null> =>
  invoke<string | null>("take_launch_file");
export const getRoots = (): Promise<string[]> => invoke<string[]>("get_roots");
export const addRoot = (path: string): Promise<string[]> => invoke<string[]>("add_root", { path });
export const removeRoot = (path: string): Promise<string[]> => invoke<string[]>("remove_root", { path });
export const makeThumbnail = (path: string, size = 480): Promise<string | null> =>
  invoke<string | null>("make_thumbnail", { path, size });
export const trashItems = (paths: string[]): Promise<number> => invoke<number>("trash_items", { paths });
export const listTrash = (): Promise<TrashEntry[]> => invoke<TrashEntry[]>("list_trash");
export const restoreTrash = (ids: string[]): Promise<number> => invoke<number>("restore_trash", { ids });
export const deleteForever = (ids: string[]): Promise<number> => invoke<number>("delete_forever", { ids });
export const emptyTrash = (): Promise<number> => invoke<number>("empty_trash");
export const revealInExplorer = (path: string): Promise<void> => invoke<void>("reveal_in_explorer", { path });
export const openExternal = (path: string): Promise<void> => invoke<void>("open_external", { path });
export const openUrl = (url: string): Promise<void> => invoke<void>("open_url", { url });

export interface UpdateProgress {
  received: number;
  total: number;
  phase: "downloading" | "installing";
}

/** Download the official installer and let it replace this app. The process exits on success. */
export const installWindowsUpdate = (url: string): Promise<void> =>
  invoke<void>("install_windows_update", { url });
export const listVideoTracks = (path: string): Promise<VideoTracks> =>
  invoke<VideoTracks>("list_video_tracks", { path });
/** Returns WebVTT text; `.srt` sidecars are converted in Rust. */
export const readSubtitle = (path: string): Promise<string> =>
  invoke<string>("read_subtitle", { path });
export const appInfo = (): Promise<AppInfo> => invoke<AppInfo>("app_info");

// ---------------------------------------------------------------------------
// Downloads
// ---------------------------------------------------------------------------

export type DownloadStatus =
  | "QUEUED"
  | "RUNNING"
  | "PAUSED"
  | "COMPLETED"
  | "FAILED"
  | "CANCELLED";

export type DownloadCategory = "VIDEO" | "IMAGE" | "ARCHIVE" | "AUDIO" | "OTHER";

export interface DownloadItem {
  id: string;
  url: string;
  fileName: string;
  mimeType: string;
  status: DownloadStatus;
  bytesDownloaded: number;
  totalBytes: number;
  speedBytesPerSec: number;
  errorMessage: string;
  localPath: string;
  createdAt: number;
  updatedAt: number;
  category: DownloadCategory;
  referer: string;
  subfolder: string;
  userAgent: string;
  /** Set after the user unpacks a zip/rar. Absent until the backend stores it. */
  extracted?: boolean;
  /** Epoch millis. While this is in the future the row stays queued and shows Scheduled. */
  scheduledAtMs?: number;
  /** Hex digest filled in by downloads_verify_checksum. */
  checksumSha256?: string;
  /** Milliseconds the transfer was actually running, when the backend tracks it. */
  activeTimeMs?: number;
  /** Epoch millis the file finished, when distinct from updatedAt. */
  completedAt?: number;
  /** Non-empty for a social video, which yt-dlp fetches. */
  format?: string;
}

export interface DownloadPrefs {
  speedLimitKbps: number;
}

export interface DownloadSnapshot {
  items: DownloadItem[];
  prefs: DownloadPrefs;
}

export interface AddDownloadRequest {
  url: string;
  fileName?: string;
  referer?: string;
  subfolder?: string;
  mimeType?: string;
  userAgent?: string;
  cookies?: string;
  /** Epoch millis; stay queued until then. */
  scheduledAtMs?: number;
  /** Base64url MEGA file key when the link alone is not enough. */
  megaKeyB64?: string;
  /** Known Content-Length when the server omits it. */
  contentLength?: number;
  /** Queue again even if the same URL is already listed. */
  allowDuplicate?: boolean;
  /** Social video choice: `v:<height>`, `v:best`, `a:m4a` or `a:mp3`. */
  format?: string;
}

export const downloadsList = (): Promise<DownloadSnapshot> => invoke<DownloadSnapshot>("downloads_list");
export const downloadsAdd = (request: AddDownloadRequest): Promise<DownloadItem> =>
  invoke<DownloadItem>("downloads_add", { request });
export const downloadsPause = (id: string): Promise<void> => invoke<void>("downloads_pause", { id });
export const downloadsResume = (id: string): Promise<void> => invoke<void>("downloads_resume", { id });
export const downloadsCancel = (id: string): Promise<void> => invoke<void>("downloads_cancel", { id });
export const downloadsRemove = (ids: string[], deleteFile = false): Promise<number> =>
  invoke<number>("downloads_remove", { ids, deleteFile });
export const downloadsClearFinished = (): Promise<number> => invoke<number>("downloads_clear_finished");
export const downloadsSetSpeedLimit = (kbps: number): Promise<DownloadPrefs> =>
  invoke<DownloadPrefs>("downloads_set_speed_limit", { kbps });
export const downloadsFolder = (): Promise<string> => invoke<string>("downloads_folder");
/** Empty string restores the default `Downloads\VGallery`. */
export const downloadsSetFolder = (path: string): Promise<DownloadPrefs> =>
  invoke<DownloadPrefs>("downloads_set_folder", { path });

/**
 * Newer queue commands. Argument names match Rust params in camelCase
 * (`fileName`, `extracted`, `scheduledAtMs`, `folderName`).
 */
export const downloadsRename = (id: string, fileName: string): Promise<void> =>
  invoke<void>("downloads_rename", { id, fileName });
export const downloadsMarkExtracted = (id: string, extracted = true): Promise<void> =>
  invoke<void>("downloads_mark_extracted", { id, extracted });
/** Epoch millis. Pass 0 to clear a schedule. */
export const downloadsSchedule = (id: string, scheduledAtMs: number): Promise<void> =>
  invoke<void>("downloads_schedule", { id, scheduledAtMs });
export const downloadsVerifyChecksum = (id: string): Promise<string> =>
  invoke<string>("downloads_verify_checksum", { id });
export const downloadsStart = (id: string): Promise<void> => invoke<void>("downloads_start", { id });
export const downloadsRetry = (id: string): Promise<void> => invoke<void>("downloads_retry", { id });
/** The three below return how many rows changed. */
export const downloadsPauseAll = (): Promise<number> => invoke<number>("downloads_pause_all");
export const downloadsResumeAll = (): Promise<number> => invoke<number>("downloads_resume_all");
export const downloadsRetryFailed = (): Promise<number> => invoke<number>("downloads_retry_failed");
/** Ids of finished downloads whose file is no longer on disk. */
export const downloadsMissing = (): Promise<string[]> => invoke<string[]>("downloads_missing");

/** Start a gallery/post grab. Progress arrives on `vgallery:gallery-progress`. */
export const galleryAlbumStart = (url: string, referer = "", folderName = ""): Promise<string> =>
  invoke<string>("gallery_album_start", { url, referer, folderName });

export type GalleryPhase = "SCANNING" | "DOWNLOADING" | "DONE" | "FAILED";

/** Payload of `vgallery:gallery-progress`. Fields are optional because the event can be partial. */
export interface GalleryProgress {
  id?: string;
  title?: string;
  name?: string;
  galleryUrl?: string;
  url?: string;
  phase?: GalleryPhase | string;
  statusLine?: string;
  grabDone?: number;
  grabTotal?: number;
  downloadCompleted?: number;
  downloadRunning?: number;
  downloadQueued?: number;
  downloadFailed?: number;
  downloadTotal?: number;
  /** Legacy aliases from older emitters. */
  grabbed?: number;
  total?: number;
  done?: number;
  active?: number;
  queued?: number;
  failed?: number;
  message?: string;
  error?: string | null;
}

// ---------------------------------------------------------------------------
// Browser (embedded webviews inside the main window, one per tab)
// ---------------------------------------------------------------------------

export interface EmbedBounds {
  x: number;
  y: number;
  width: number;
  height: number;
}

export const browserOpen = (label: string, url: string, bounds: EmbedBounds): Promise<void> =>
  invoke<void>("browser_open", { label, url, ...bounds });
export const browserSetBounds = (label: string, bounds: EmbedBounds): Promise<void> =>
  invoke<void>("browser_set_bounds", { label, ...bounds });
export const browserSetVisible = (label: string, visible: boolean): Promise<void> =>
  invoke<void>("browser_set_visible", { label, visible });
export const browserNavigate = (label: string, url: string): Promise<void> =>
  invoke<void>("browser_navigate", { label, url });
export const browserBack = (label: string): Promise<void> => invoke<void>("browser_back", { label });
export const browserForward = (label: string): Promise<void> =>
  invoke<void>("browser_forward", { label });
export const browserReload = (label: string): Promise<void> =>
  invoke<void>("browser_reload", { label });
export const browserStop = (label: string): Promise<void> => invoke<void>("browser_stop", { label });
/** Gives the keyboard to a tab's page, or back to the app with "main". */
export const browserFocus = (label: string): Promise<void> => invoke<void>("browser_focus", { label });
/** Fills the screen while a page shows a full-screen video. */
export const browserFullscreen = (on: boolean): Promise<void> =>
  invoke<void>("browser_fullscreen", { on });
/** Suspends a hidden tab; false when it is still in use (visible or playing sound). */
export const browserSleep = (label: string): Promise<boolean> =>
  invoke<boolean>("browser_sleep", { label });

/** Payload of `vgallery:browser-state`. */
export interface BrowserPageState {
  label: string;
  kind: "start" | "commit" | "history" | "done";
  url: string;
  canBack: boolean;
  canForward: boolean;
  ok: boolean;
  error: string | null;
}
export interface SocialOption {
  label: string;
  format: string;
  isAudio: boolean;
  sizeBytes: number;
}
export interface SocialVideo {
  title: string;
  thumbnail: string;
  uploader: string;
  /** Seconds; 0 when unknown. */
  duration: number;
  options: SocialOption[];
}
export const socialInspect = (url: string, prefetch = false): Promise<SocialVideo> =>
  invoke<SocialVideo>("social_inspect", { url, prefetch });
/** Checks what a YouTube page says about its own video and turns it into choices. */
export const socialFromPage = (url: string, page: unknown): Promise<SocialVideo> =>
  invoke<SocialVideo>("social_from_page", { url, page });
export const browserCurrentUrl = (label: string): Promise<string> =>
  invoke<string>("browser_current_url", { label });
export const browserClose = (label: string): Promise<void> =>
  invoke<void>("browser_close", { label });
/** Base64 JPEG of the page, used to keep it visible behind in-app overlays. */
export const browserCapture = (label: string): Promise<string> =>
  invoke<string>("browser_capture", { label });
/** Clears the shared WebView2 cache and cookies. */
export const browserClearData = (label: string): Promise<void> =>
  invoke<void>("browser_clear_data", { label });

/** Runs a DevTools method on a tab; resolves with the raw result JSON. */
export const browserCdp = (label: string, method: string, params: unknown): Promise<string> =>
  invoke<string>("browser_cdp", { label, method, params: JSON.stringify(params) });
/**
 * Evaluates JavaScript in a tab's page and returns its (JSON-able) value.
 * Wrap multi-statement scripts in an IIFE that returns the value.
 */
export async function browserEval<T = unknown>(label: string, expression: string): Promise<T | undefined> {
  const raw = await browserCdp(label, "Runtime.evaluate", {
    expression,
    returnByValue: true,
    awaitPromise: true,
    userGesture: true,
  });
  const parsed = JSON.parse(raw) as { result?: { value?: T }; exceptionDetails?: { text?: string } };
  if (parsed.exceptionDetails) throw new Error(parsed.exceptionDetails.text || "The page script failed.");
  return parsed.result?.value;
}
/** Page zoom of one tab (1 = 100%). */
export const browserSetZoom = (label: string, factor: number): Promise<void> =>
  invoke<void>("browser_set_zoom", { label, factor });

// ---------------------------------------------------------------------------
// Browser extensions (unpacked Chrome extensions in the shared WebView2 profile)
// ---------------------------------------------------------------------------

export interface BrowserExtensionInfo {
  id: string;
  name: string;
  enabled: boolean;
  /** Data URL of the extension's toolbar icon, when it has one. */
  icon: string | null;
  /** `chrome-extension://<id>/<options page>` when the manifest declares one. */
  options: string | null;
}

export const extensionsList = (): Promise<BrowserExtensionInfo[]> =>
  invoke<BrowserExtensionInfo[]>("browser_extensions_list");
/** `path` is an unpacked extension folder or a .zip / .crx file. */
export const extensionsAdd = (path: string): Promise<void> =>
  invoke<void>("browser_extensions_add", { path });
export const extensionsSetEnabled = (id: string, enabled: boolean): Promise<void> =>
  invoke<void>("browser_extensions_set_enabled", { id, enabled });
export const extensionsRemove = (id: string): Promise<void> =>
  invoke<void>("browser_extensions_remove", { id });

// ---------------------------------------------------------------------------
// Popup windows (Chrome-style popup instead of a new tab on saved sites)
// ---------------------------------------------------------------------------

export interface PopupBounds {
  width: number;
  height: number;
  left: number | null;
  top: number | null;
}

/** Enables link interception inside one browser tab's webview. */
export const browserPopupConfig = (
  label: string,
  enabled: boolean,
  mode: "newtab" | "all",
): Promise<void> => invoke<void>("browser_popup_config", { label, enabled, mode });
/** Opens a URL in a popup window (http/https only). */
export const popupOpen = (url: string): Promise<void> => invoke<void>("popup_open", { url });
export const popupBoundsGet = (): Promise<PopupBounds> => invoke<PopupBounds>("popup_bounds_get");
export const popupBoundsReset = (): Promise<PopupBounds> => invoke<PopupBounds>("popup_bounds_reset");

// ---------------------------------------------------------------------------
// TeleDrive (Telegram-backed library, shared between Windows and Android)
// ---------------------------------------------------------------------------

export interface TgStatus {
  apiId: string;
  apiHashSet: boolean;
  authorized: boolean;
  userName: string | null;
  channelTitle: string | null;
}

export interface TgLoginStep {
  step: "code" | "password" | "done";
  hint: string | null;
}

/** QR login poll result: the code to show and where the login stands. */
export interface TgQrStep {
  url: string;
  expires: number;
  state: "pending" | "scanned" | "password" | "done";
}

export interface DriveEntry {
  id: string;
  folder: string;
  name: string;
  mime: string;
  kind: string;
  size: number;
  msgId: number;
  parts: { msgId: number; size: number }[];
  thumbMsgId: number | null;
  width: number;
  height: number;
  createdAt: number;
  modifiedAt: number;
  /** When the file itself was last changed (ms); missing on older uploads. */
  fileModifiedAt?: number;
  deleted: boolean;
}

export interface DriveTag {
  id: string;
  name: string;
  mediaIds: string[];
  folderPaths: string[];
  createdAt: number;
  modifiedAt: number;
  deleted: boolean;
}

export interface DriveFolder {
  path: string;
  createdAt: number;
  modifiedAt: number;
  deleted: boolean;
}

export interface DriveIndex {
  version: number;
  rev: number;
  updatedAt: number;
  entries: DriveEntry[];
  tags: DriveTag[];
  folders: DriveFolder[];
  /** Message-id space of `msgId`/`thumbMsgId`/`parts`; "server" is shared with Android. */
  idSpace?: string;
}

export interface TgProgress {
  phase: "upload" | "download";
  name: string;
  done: number;
  total: number;
}

export const telegramStatusLocal = (): Promise<TgStatus> => invoke<TgStatus>("tg_status_local");
export const telegramIndexLocal = (): Promise<DriveIndex> => invoke<DriveIndex>("tg_index_local");
export const telegramStatus = (): Promise<TgStatus> => invoke<TgStatus>("tg_status");
export const telegramConfigSave = (apiId: string, apiHash: string): Promise<TgStatus> =>
  invoke<TgStatus>("tg_config_save", { apiId, apiHash });
export const telegramLoginStart = (phone: string): Promise<TgLoginStep> =>
  invoke<TgLoginStep>("tg_login_start", { phone });
export const telegramLoginCode = (code: string): Promise<TgLoginStep> =>
  invoke<TgLoginStep>("tg_login_code", { code });
export const telegramLoginPassword = (password: string): Promise<TgLoginStep> =>
  invoke<TgLoginStep>("tg_login_password", { password });
/** Starts a QR login: returns the `tg://login?token=...` code to show. */
export const telegramQrStart = (): Promise<TgQrStep> => invoke<TgQrStep>("tg_qr_start");
/** Polls the QR login (every ~2.5 s): refreshes the token and reports scans. */
export const telegramQrPoll = (): Promise<TgQrStep> => invoke<TgQrStep>("tg_qr_poll");
export const telegramLogout = (): Promise<void> => invoke<void>("tg_logout");
export const telegramChannelEnsure = (): Promise<string> => invoke<string>("tg_channel_ensure");

export interface TgChannelInfo {
  id: number;
  /** 64-bit value kept as a string so JavaScript does not round it. */
  accessHash: string;
  title: string;
}

export const telegramChannelsList = (): Promise<TgChannelInfo[]> =>
  invoke<TgChannelInfo[]>("tg_channels_list");
export const telegramChannelSet = (id: number, accessHash: string, title: string): Promise<void> =>
  invoke<void>("tg_channel_set", { id, accessHash, title });
export const telegramChannelReset = (): Promise<string> => invoke<string>("tg_channel_reset");
export const telegramIndexGet = (): Promise<DriveIndex> => invoke<DriveIndex>("tg_index_get");
export const telegramIndexSave = (index: DriveIndex): Promise<DriveIndex> =>
  invoke<DriveIndex>("tg_index_save", { index });
export const telegramUpload = (paths: string[], folder: string): Promise<DriveIndex> =>
  invoke<DriveIndex>("tg_upload", { paths, folder });
/** Downloads a TeleDrive file into the local cache, returning its path. */
export const telegramDownload = (id: string): Promise<string> =>
  invoke<string>("tg_download", { id });
/** Downloads an entry's Telegram thumbnail, returning its cached path. */
export const telegramThumb = (id: string): Promise<string> => invoke<string>("tg_thumb", { id });
export const telegramDelete = (ids: string[], folders: string[] = []): Promise<DriveIndex> =>
  invoke<DriveIndex>("tg_delete", { ids, folders });
export const telegramCacheClear = (): Promise<void> => invoke<void>("tg_cache_clear");
/** Bytes used by cached TeleDrive files and thumbnails. */
export const telegramCacheSize = (): Promise<number> => invoke<number>("tg_cache_size");

/** Range-streaming URL for a TeleDrive message, served by the `tgstream` scheme. */
export function telegramStreamUrl(msgId: number, name: string): string {
  return `http://tgstream.localhost/${msgId}/${encodeURIComponent(name)}`;
}
