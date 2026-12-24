//! VGallery for Windows - the native half.
//!
//! Local gallery walk, thumbnails, trash, plus an HTTP download manager.
//! Network is used for downloads the user starts and for in-app updates.

use std::collections::{BTreeMap, HashSet};
use std::fs;
use std::hash::{Hash, Hasher};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager, State};
use walkdir::{DirEntry, WalkDir};

mod adblock;
mod browser;
mod download;
mod gallery_album;
mod mega;
mod social;
mod telegram;
mod update;

// ---------------------------------------------------------------------------
// Media catalogue
// ---------------------------------------------------------------------------

const IMAGE_EXTS: &[&str] = &[
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff", "avif",
];
const VIDEO_EXTS: &[&str] = &[
    "mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "flv", "3gp", "mpg", "mpeg", "ogv",
];
/// Formats that move on their own, so autoplay gives them their own runtime.
const MOTION_EXTS: &[&str] = &["gif", "apng"];

fn kind_for(ext: &str) -> Option<&'static str> {
    if VIDEO_EXTS.contains(&ext) {
        Some("video")
    } else if MOTION_EXTS.contains(&ext) {
        Some("motion")
    } else if IMAGE_EXTS.contains(&ext) {
        Some("image")
    } else {
        None
    }
}

/// Read just the picture header (not the pixels) so the feed knows the shape
/// of every item before it loads. Videos report `(0, 0)` until the player
/// itself reports its size.
fn dimensions_for(path: &Path, kind: &str) -> (u32, u32) {
    if kind == "video" {
        return (0, 0);
    }
    image::ImageReader::open(path)
        .ok()
        .and_then(|reader| reader.with_guessed_format().ok())
        .and_then(|reader| reader.into_dimensions().ok())
        .unwrap_or((0, 0))
}

#[derive(Debug, Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct MediaItem {
    pub id: String,
    pub path: String,
    pub name: String,
    pub folder: String,
    pub folder_path: String,
    pub ext: String,
    pub kind: String,
    pub size: u64,
    pub modified: u64,
    /// Pixel size of the picture, so the feed can reserve its box before the
    /// image has loaded. `0` when it is a video or the header cannot be read.
    pub width: u32,
    pub height: u32,
}

#[derive(Debug, Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct FolderEntry {
    pub name: String,
    pub path: String,
    pub items: Vec<MediaItem>,
}

/// One folder, read on demand when a file is opened from Explorer.
#[derive(Debug, Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct FolderScan {
    pub name: String,
    pub path: String,
    pub items: Vec<MediaItem>,
}

#[derive(Debug, Serialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct Library {
    pub folders: Vec<FolderEntry>,
    pub roots: Vec<String>,
    pub total_count: usize,
    pub total_size: u64,
    pub scanned_at: u64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppInfo {
    pub version: String,
    pub data_dir: String,
    pub cache_dir: String,
    pub roots: Vec<String>,
}

fn now_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn config_dir(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_config_dir()
        .map_err(|e| format!("Could not resolve the config folder: {e}"))
}

fn data_dir(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_data_dir()
        .map_err(|e| format!("Could not resolve the data folder: {e}"))
}

fn cache_dir(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_cache_dir()
        .map_err(|e| format!("Could not resolve the cache folder: {e}"))
}

fn trim_separators(value: &str) -> &str {
    value.trim_end_matches(|ch| ch == '\\' || ch == '/')
}

fn default_roots() -> Vec<PathBuf> {
    let candidates: Vec<PathBuf> = [
        dirs::picture_dir(),
        dirs::video_dir(),
        dirs::desktop_dir(),
        dirs::download_dir(),
    ]
    .into_iter()
    .flatten()
    .collect();

    let mut out: Vec<PathBuf> = Vec::with_capacity(candidates.len());
    for candidate in candidates {
        if !out.iter().any(|existing| paths_equal(existing, &candidate)) {
            out.push(candidate);
        }
    }
    out
}

fn paths_equal(a: &Path, b: &Path) -> bool {
    let left = a.to_string_lossy();
    let right = b.to_string_lossy();
    trim_separators(&left).eq_ignore_ascii_case(trim_separators(&right))
}

/// Saved roots live in `<config>/roots.json`. If the file is missing we fall
/// back to the usual Pictures / Videos / Desktop / Downloads folders.
fn read_roots(app: &AppHandle) -> Vec<PathBuf> {
    let Ok(dir) = config_dir(app) else {
        return default_roots();
    };
    let file = dir.join("roots.json");
    if let Ok(text) = fs::read_to_string(&file) {
        if let Ok(list) = serde_json::from_str::<Vec<String>>(&text) {
            return list.into_iter().map(PathBuf::from).collect();
        }
    }
    default_roots()
}

fn write_roots(app: &AppHandle, roots: &[PathBuf]) -> Result<(), String> {
    let dir = config_dir(app)?;
    fs::create_dir_all(&dir).map_err(|e| format!("Could not create the config folder: {e}"))?;
    let list: Vec<String> = roots
        .iter()
        .map(|p| p.to_string_lossy().to_string())
        .collect();
    let text = serde_json::to_string_pretty(&list).map_err(|e| e.to_string())?;
    fs::write(dir.join("roots.json"), text).map_err(|e| format!("Could not save folders: {e}"))
}

fn is_skipped(entry: &DirEntry) -> bool {
    if entry.depth() == 0 {
        return false;
    }
    let name = entry.file_name().to_string_lossy();
    if name.starts_with('.') {
        return true;
    }
    matches!(
        name.as_ref(),
        "$RECYCLE.BIN"
            | "System Volume Information"
            | "node_modules"
            | "__pycache__"
            | "Windows"
            | "AppData"
    )
}

fn scan_blocking(app: &AppHandle) -> Result<Library, String> {
    let roots = read_roots(app);
    let mut folders: BTreeMap<PathBuf, Vec<MediaItem>> = BTreeMap::new();
    let mut seen: HashSet<String> = HashSet::new();
    let mut total_size = 0u64;

    for root in &roots {
        if !root.is_dir() {
            continue;
        }
        let root_name = root
            .file_name()
            .map(|name| name.to_string_lossy().to_string())
            .unwrap_or_else(|| root.display().to_string());

        let walker = WalkDir::new(root)
            .follow_links(false)
            .into_iter()
            .filter_entry(|entry| !is_skipped(entry));

        for entry in walker.flatten() {
            if !entry.file_type().is_file() {
                continue;
            }
            let path = entry.path();
            let ext = path
                .extension()
                .and_then(|ext| ext.to_str())
                .map(|ext| ext.to_ascii_lowercase())
                .unwrap_or_default();
            let Some(kind) = kind_for(&ext) else {
                continue;
            };
            let path_str = path.to_string_lossy().to_string();
            if !seen.insert(path_str.clone()) {
                continue;
            }
            let Ok(meta) = entry.metadata() else {
                continue;
            };
            let parent = path.parent().unwrap_or(root);
            let folder_name = if paths_equal(parent, root) {
                root_name.clone()
            } else {
                parent
                    .file_name()
                    .map(|name| name.to_string_lossy().to_string())
                    .unwrap_or_else(|| parent.display().to_string())
            };
            let modified = meta
                .modified()
                .ok()
                .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
                .map(|dur| dur.as_secs())
                .unwrap_or(0);
            let name = path
                .file_name()
                .map(|name| name.to_string_lossy().to_string())
                .unwrap_or_else(|| path_str.clone());

            total_size = total_size.saturating_add(meta.len());
            let (width, height) = dimensions_for(path, kind);
            folders.entry(parent.to_path_buf()).or_default().push(MediaItem {
                id: path_str.clone(),
                path: path_str,
                name,
                folder: folder_name,
                folder_path: parent.to_string_lossy().to_string(),
                ext,
                kind: kind.to_string(),
                size: meta.len(),
                modified,
                width,
                height,
            });
        }
    }

    let folders = folders
        .into_iter()
        .map(|(path, mut items)| {
            items.sort_by(|a, b| {
                b.modified
                    .cmp(&a.modified)
                    .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
            });
            let name = path
                .file_name()
                .map(|name| name.to_string_lossy().to_string())
                .unwrap_or_else(|| path.display().to_string());
            FolderEntry {
                name,
                path: path.to_string_lossy().to_string(),
                items,
            }
        })
        .collect::<Vec<_>>();

    let total_count = folders.iter().map(|folder| folder.items.len()).sum();

    Ok(Library {
        folders,
        roots: roots
            .iter()
            .map(|path| path.to_string_lossy().to_string())
            .collect(),
        total_count,
        total_size,
        scanned_at: now_secs(),
    })
}

// ---------------------------------------------------------------------------
// Thumbnails
// ---------------------------------------------------------------------------

fn thumb_path_for(app: &AppHandle, path: &Path, size: u32) -> Result<PathBuf, String> {
    let dir = cache_dir(app)?.join("thumbs");
    fs::create_dir_all(&dir).map_err(|e| format!("Could not create the thumbnail cache: {e}"))?;

    let mut hasher = std::collections::hash_map::DefaultHasher::new();
    path.to_string_lossy().hash(&mut hasher);
    size.hash(&mut hasher);
    if let Ok(meta) = fs::metadata(path) {
        meta.len().hash(&mut hasher);
        if let Ok(modified) = meta.modified() {
            if let Ok(dur) = modified.duration_since(UNIX_EPOCH) {
                dur.as_secs().hash(&mut hasher);
            }
        }
    }
    let key = format!("{:016x}.jpg", hasher.finish());
    Ok(dir.join(key))
}

fn thumbnail_blocking(app: &AppHandle, path: &str, size: u32) -> Result<Option<String>, String> {
    let source = PathBuf::from(path);
    if !source.is_file() {
        return Ok(None);
    }
    let ext = source
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase())
        .unwrap_or_default();
    if VIDEO_EXTS.contains(&ext.as_str()) {
        // Videos are covered by a muted <video> element on the UI side.
        return Ok(None);
    }

    let out = thumb_path_for(app, &source, size)?;
    if out.is_file() {
        return Ok(Some(out.to_string_lossy().to_string()));
    }

    let decoded = image::ImageReader::open(&source)
        .map_err(|e| format!("Could not open {}: {e}", source.display()))?
        .with_guessed_format()
        .map_err(|e| format!("Could not read {}: {e}", source.display()))?
        .decode();

    let Ok(image) = decoded else {
        return Ok(None);
    };

    let thumb = image.thumbnail(size, size);
    let rgb = thumb.to_rgb8();
    let file = fs::File::create(&out).map_err(|e| format!("Could not write a thumbnail: {e}"))?;
    let mut writer = std::io::BufWriter::new(file);
    let mut encoder = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut writer, 84);
    encoder
        .encode_image(&rgb)
        .map_err(|e| format!("Could not encode a thumbnail: {e}"))?;

    Ok(Some(out.to_string_lossy().to_string()))
}

// ---------------------------------------------------------------------------
// Trash
// ---------------------------------------------------------------------------

#[derive(Debug, Serialize, Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct TrashEntry {
    pub id: String,
    pub original: String,
    pub stored: String,
    pub name: String,
    pub size: u64,
    pub trashed_at: u64,
    pub kind: String,
}

fn trash_dir(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = data_dir(app)?.join("trash");
    fs::create_dir_all(&dir).map_err(|e| format!("Could not create the trash folder: {e}"))?;
    Ok(dir)
}

/// Matches the "restorable for 30 days" text in the app.
const TRASH_RETENTION_SECS: u64 = 30 * 24 * 60 * 60;

fn manifest_path(dir: &Path) -> PathBuf {
    dir.join("trash.json")
}

fn read_manifest(dir: &Path) -> Vec<TrashEntry> {
    fs::read_to_string(manifest_path(dir))
        .ok()
        .and_then(|text| serde_json::from_str::<Vec<TrashEntry>>(&text).ok())
        .unwrap_or_default()
}

fn write_manifest(dir: &Path, entries: &[TrashEntry]) -> Result<(), String> {
    let text = serde_json::to_string_pretty(entries).map_err(|e| e.to_string())?;
    fs::write(manifest_path(dir), text).map_err(|e| format!("Could not update the trash list: {e}"))
}

fn short_key(path: &Path) -> String {
    let mut hasher = std::collections::hash_map::DefaultHasher::new();
    path.to_string_lossy().hash(&mut hasher);
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|dur| dur.as_nanos())
        .unwrap_or(0)
        .hash(&mut hasher);
    format!("{:016x}", hasher.finish())[..12].to_string()
}

fn move_file(from: &Path, to: &Path) -> std::io::Result<()> {
    if fs::rename(from, to).is_ok() {
        return Ok(());
    }
    if let Some(parent) = to.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::copy(from, to)?;
    fs::remove_file(from)
}

fn trash_items_blocking(app: &AppHandle, paths: Vec<String>) -> Result<usize, String> {
    let dir = trash_dir(app)?;
    let mut entries = read_manifest(&dir);
    let mut moved = 0usize;

    for raw in paths {
        let source = PathBuf::from(&raw);
        if !source.is_file() {
            continue;
        }
        let meta = match fs::metadata(&source) {
            Ok(meta) => meta,
            Err(_) => continue,
        };
        let name = source
            .file_name()
            .map(|name| name.to_string_lossy().to_string())
            .unwrap_or_else(|| "item".to_string());
        let ext = source
            .extension()
            .and_then(|ext| ext.to_str())
            .map(|ext| ext.to_ascii_lowercase())
            .unwrap_or_default();
        let kind = kind_for(&ext).unwrap_or("image").to_string();
        let id = short_key(&source);
        let stored = dir.join(format!("{id}-{name}"));
        if move_file(&source, &stored).is_err() {
            continue;
        }
        entries.push(TrashEntry {
            id,
            original: raw,
            stored: stored.to_string_lossy().to_string(),
            name,
            size: meta.len(),
            trashed_at: now_secs(),
            kind,
        });
        moved += 1;
    }

    write_manifest(&dir, &entries)?;
    Ok(moved)
}

fn list_trash_blocking(app: &AppHandle) -> Result<Vec<TrashEntry>, String> {
    let dir = trash_dir(app)?;
    let entries = read_manifest(&dir);
    let now = now_secs();
    let mut kept: Vec<TrashEntry> = Vec::with_capacity(entries.len());
    let mut changed = false;
    for entry in entries {
        let stored = Path::new(&entry.stored);
        if !stored.is_file() {
            // The file was removed outside the app; drop the stale manifest row.
            changed = true;
            continue;
        }
        // "Restorable for 30 days" is a promise, so expired rows leave for good.
        if now.saturating_sub(entry.trashed_at) > TRASH_RETENTION_SECS {
            let _ = fs::remove_file(stored);
            changed = true;
            continue;
        }
        kept.push(entry);
    }
    if changed {
        write_manifest(&dir, &kept)?;
    }
    kept.sort_by(|a, b| b.trashed_at.cmp(&a.trashed_at));
    Ok(kept)
}

fn restore_trash_blocking(app: &AppHandle, ids: Vec<String>) -> Result<usize, String> {
    let dir = trash_dir(app)?;
    let mut entries = read_manifest(&dir);
    let mut restored = 0usize;

    for id in ids {
        let Some(index) = entries.iter().position(|entry| entry.id == id) else {
            continue;
        };
        let entry = entries[index].clone();
        let stored = PathBuf::from(&entry.stored);
        let original = PathBuf::from(&entry.original);
        if !stored.is_file() {
            entries.remove(index);
            continue;
        }
        if original.exists() {
            continue;
        }
        if let Some(parent) = original.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if move_file(&stored, &original).is_ok() {
            entries.remove(index);
            restored += 1;
        }
    }

    write_manifest(&dir, &entries)?;
    Ok(restored)
}

fn delete_forever_blocking(app: &AppHandle, ids: Vec<String>) -> Result<usize, String> {
    let dir = trash_dir(app)?;
    let entries = read_manifest(&dir);
    let mut removed = 0usize;
    let mut kept = Vec::new();

    for entry in entries {
        if ids.contains(&entry.id) {
            let stored = PathBuf::from(&entry.stored);
            if stored.is_file() {
                let _ = fs::remove_file(&stored);
                removed += 1;
            }
            continue;
        }
        kept.push(entry);
    }

    write_manifest(&dir, &kept)?;
    Ok(removed)
}

fn empty_trash_blocking(app: &AppHandle) -> Result<usize, String> {
    let dir = trash_dir(app)?;
    let entries = read_manifest(&dir);
    let mut removed = 0usize;
    for entry in &entries {
        let stored = PathBuf::from(&entry.stored);
        if stored.is_file() && fs::remove_file(&stored).is_ok() {
            removed += 1;
        }
    }
    write_manifest(&dir, &[])?;
    Ok(removed)
}

// ---------------------------------------------------------------------------
// Subtitles and extra audio tracks
// ---------------------------------------------------------------------------

/// Sidecar subtitle formats we can hand to WebView2. `.vtt` goes through as-is;
/// `.srt` is rewritten into WebVTT first.
const SUB_EXTS: &[&str] = &["srt", "vtt"];
/// Sidecar audio a browser can play on its own, mixed under the (muted) video.
const AUDIO_EXTS: &[&str] = &[
    "m4a", "aac", "mp3", "opus", "flac", "wav", "ogg", "oga", "weba",
];

#[derive(Debug, Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct TrackOption {
    /// Absolute path of the sidecar file.
    pub path: String,
    /// File name, shown under the label in the picker.
    pub name: String,
    /// Friendly title: "English", "Bengali (forced)", "Track 2"...
    pub label: String,
    /// ISO 639-1 code when the file name told us one, else "".
    pub lang: String,
    /// Lowercase extension.
    pub format: String,
}

#[derive(Debug, Serialize, Clone, Default)]
#[serde(rename_all = "camelCase")]
pub struct VideoTracks {
    pub subtitles: Vec<TrackOption>,
    pub audio: Vec<TrackOption>,
}

/// Language tokens people actually put in file names, mapped to a label and an
/// ISO code. Both the 2-letter and the 3-letter (bibliographic) forms are here.
fn language_name(token: &str) -> Option<(&'static str, &'static str)> {
    let entry = match token {
        "en" | "eng" | "english" => ("English", "en"),
        "bn" | "ben" | "bengali" | "bangla" => ("Bengali", "bn"),
        "hi" | "hin" | "hindi" => ("Hindi", "hi"),
        "ur" | "urd" | "urdu" => ("Urdu", "ur"),
        "ar" | "ara" | "arabic" => ("Arabic", "ar"),
        "es" | "spa" | "spanish" => ("Spanish", "es"),
        "fr" | "fre" | "fra" | "french" => ("French", "fr"),
        "de" | "ger" | "deu" | "german" => ("German", "de"),
        "it" | "ita" | "italian" => ("Italian", "it"),
        "pt" | "por" | "portuguese" => ("Portuguese", "pt"),
        "ru" | "rus" | "russian" => ("Russian", "ru"),
        "ja" | "jpn" | "japanese" => ("Japanese", "ja"),
        "ko" | "kor" | "korean" => ("Korean", "ko"),
        "zh" | "chi" | "zho" | "chinese" | "chs" | "cht" => ("Chinese", "zh"),
        "tr" | "tur" | "turkish" => ("Turkish", "tr"),
        "ta" | "tam" | "tamil" => ("Tamil", "ta"),
        "te" | "tel" | "telugu" => ("Telugu", "te"),
        "ml" | "mal" | "malayalam" => ("Malayalam", "ml"),
        "kn" | "kan" | "kannada" => ("Kannada", "kn"),
        "mr" | "mar" | "marathi" => ("Marathi", "mr"),
        "gu" | "guj" | "gujarati" => ("Gujarati", "gu"),
        "pa" | "pan" | "punjabi" => ("Punjabi", "pa"),
        "si" | "sin" | "sinhala" => ("Sinhala", "si"),
        "ne" | "nep" | "nepali" => ("Nepali", "ne"),
        "th" | "tha" | "thai" => ("Thai", "th"),
        "vi" | "vie" | "vietnamese" => ("Vietnamese", "vi"),
        "id" | "ind" | "indonesian" => ("Indonesian", "id"),
        "ms" | "msa" | "may" | "malay" => ("Malay", "ms"),
        "tl" | "tgl" | "fil" | "tagalog" | "filipino" => ("Filipino", "fil"),
        "my" | "mya" | "burmese" => ("Burmese", "my"),
        "km" | "khm" | "khmer" => ("Khmer", "km"),
        "fa" | "per" | "fas" | "persian" | "farsi" => ("Persian", "fa"),
        "he" | "heb" | "hebrew" => ("Hebrew", "he"),
        "nl" | "dut" | "nld" | "dutch" => ("Dutch", "nl"),
        "pl" | "pol" | "polish" => ("Polish", "pl"),
        "sv" | "swe" | "swedish" => ("Swedish", "sv"),
        "no" | "nor" | "norwegian" => ("Norwegian", "no"),
        "da" | "dan" | "danish" => ("Danish", "da"),
        "fi" | "fin" | "finnish" => ("Finnish", "fi"),
        "el" | "gre" | "ell" | "greek" => ("Greek", "el"),
        "cs" | "ces" | "cze" | "czech" => ("Czech", "cs"),
        "hu" | "hun" | "hungarian" => ("Hungarian", "hu"),
        "ro" | "ron" | "rum" | "romanian" => ("Romanian", "ro"),
        "uk" | "ukr" | "ukrainian" => ("Ukrainian", "uk"),
        _ => return None,
    };
    Some(entry)
}

fn is_track_flag(token: &str) -> bool {
    matches!(token, "forced" | "sdh" | "cc" | "hi" | "default")
}

/// Split the bit of a file name after the video's own name into a language and
/// a flag, e.g. `Movie.2024.en.forced.srt` -> (English, en, forced).
fn parse_track_tokens(rest: &str) -> (Option<(&'static str, &'static str)>, Option<String>) {
    let mut language = None;
    let mut flag: Option<String> = None;
    for token in rest.split(['.', '_', '-', ' ', '(', ')', '[', ']']).filter(|t| !t.is_empty()) {
        let lower = token.to_ascii_lowercase();
        if language.is_none() {
            if let Some(found) = language_name(&lower) {
                language = Some(found);
                continue;
            }
        }
        if flag.is_none() && is_track_flag(&lower) {
            flag = Some(lower);
        }
    }
    (language, flag)
}

fn sidecar_track(path: &Path, rest: &str, index: usize, kind: &str) -> TrackOption {
    let name = path
        .file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_default();
    let format = path
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase())
        .unwrap_or_default();
    let (language, flag) = parse_track_tokens(rest);
    let mut label = match language {
        Some((label, _)) => label.to_string(),
        // `movie.srt` / `movie.m4a` has no language token at all: it is the
        // plain default, not "Subtitle 3".
        None if rest.trim().is_empty() => match kind {
            "Subtitle" => "Default".to_string(),
            _ => "Extra audio".to_string(),
        },
        None => format!("{} {}", kind, index),
    };
    if let Some(flag) = flag {
        if flag != "default" {
            label.push_str(&format!(" ({flag})"));
        }
    }
    TrackOption {
        path: path.to_string_lossy().to_string(),
        name,
        label,
        lang: language.map(|(_, code)| code.to_string()).unwrap_or_default(),
        format,
    }
}

fn list_tracks_blocking(video_path: &str) -> Result<VideoTracks, String> {
    let video = PathBuf::from(video_path);
    if !video.is_file() {
        return Err("That video is no longer there.".to_string());
    }
    let Some(dir) = video.parent() else {
        return Ok(VideoTracks::default());
    };
    let Some(stem) = video.file_stem().map(|stem| stem.to_string_lossy().to_string()) else {
        return Ok(VideoTracks::default());
    };
    let stem = stem.to_lowercase();

    let mut subtitles: Vec<TrackOption> = Vec::new();
    let mut audio: Vec<TrackOption> = Vec::new();

    let entries = fs::read_dir(dir).map_err(|e| format!("Could not read that folder: {e}"))?;
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let Some(file_stem) = path.file_stem().map(|stem| stem.to_string_lossy().to_string()) else {
            continue;
        };
        let file_stem = file_stem.to_lowercase();
        if !file_stem.starts_with(&stem) {
            continue;
        }
        let rest = &file_stem[stem.len()..];
        if !rest.is_empty()
            && !rest.starts_with(['.', '_', '-', ' ', '(', '['])
        {
            continue;
        }
        let ext = path
            .extension()
            .and_then(|ext| ext.to_str())
            .map(|ext| ext.to_ascii_lowercase())
            .unwrap_or_default();
        if SUB_EXTS.contains(&ext.as_str()) {
            let index = subtitles.len() + 1;
            subtitles.push(sidecar_track(&path, rest, index, "Subtitle"));
        } else if AUDIO_EXTS.contains(&ext.as_str()) {
            let index = audio.len() + 1;
            audio.push(sidecar_track(&path, rest, index, "Audio"));
        }
    }

    // Named tracks first, then the unnamed ones in the order they were found.
    subtitles.sort_by(|a, b| {
        a.lang
            .is_empty()
            .cmp(&b.lang.is_empty())
            .then_with(|| a.label.to_lowercase().cmp(&b.label.to_lowercase()))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
    audio.sort_by(|a, b| {
        a.lang
            .is_empty()
            .cmp(&b.lang.is_empty())
            .then_with(|| a.label.to_lowercase().cmp(&b.label.to_lowercase()))
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });

    Ok(VideoTracks { subtitles, audio })
}

/// Strip the ASS override blocks and <font> wrappers that leak in from SRT
/// files, so WebVTT does not render them as literal text.
fn clean_cue_text(line: &str) -> String {
    let mut out = String::with_capacity(line.len());
    let mut chars = line.chars().peekable();
    while let Some(ch) = chars.next() {
        if ch == '{' {
            for next in chars.by_ref() {
                if next == '}' {
                    break;
                }
            }
            continue;
        }
        out.push(ch);
    }
    out.replace("<font", "")
        .replace("</font>", "")
        .trim_end()
        .to_string()
}

fn srt_to_vtt(input: &str) -> String {
    let text = input.trim_start_matches('\u{feff}');
    if text.trim_start().starts_with("WEBVTT") {
        return text.to_string();
    }

    let mut out = String::with_capacity(text.len() + 16);
    out.push_str("WEBVTT\n\n");

    let mut lines = text.lines().peekable();
    while let Some(line) = lines.next() {
        let trimmed = line.trim();
        // A cue index: a lone number followed by a timestamp line.
        if !trimmed.is_empty()
            && trimmed.chars().all(|ch| ch.is_ascii_digit())
            && lines
                .peek()
                .map(|next| next.contains("-->"))
                .unwrap_or(false)
        {
            continue;
        }
        if trimmed.contains("-->") {
            // 00:00:01,000 --> 00:00:04,000  becomes WebVTT's dotted form.
            out.push_str(&trimmed.replace(',', "."));
            out.push('\n');
            continue;
        }
        if trimmed.is_empty() {
            out.push('\n');
            continue;
        }
        out.push_str(&clean_cue_text(line));
        out.push('\n');
    }
    out
}

fn read_subtitle_blocking(path: &str) -> Result<String, String> {
    let file = PathBuf::from(path);
    let ext = file
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase())
        .unwrap_or_default();
    if !SUB_EXTS.contains(&ext.as_str()) {
        return Err("That is not a subtitle file.".to_string());
    }
    let meta = fs::metadata(&file).map_err(|e| format!("Could not read that subtitle: {e}"))?;
    if meta.len() > 8 * 1024 * 1024 {
        return Err("That subtitle file is too large.".to_string());
    }
    let bytes = fs::read(&file).map_err(|e| format!("Could not read that subtitle: {e}"))?;
    let text = String::from_utf8_lossy(&bytes);
    Ok(srt_to_vtt(&text))
}

// ---------------------------------------------------------------------------
// Shell helpers
// ---------------------------------------------------------------------------

fn reveal_blocking(path: &str) -> Result<(), String> {
    let target = PathBuf::from(path);
    if !target.exists() {
        return Err("That file is no longer there.".to_string());
    }
    let arg = format!("/select,\"{}\"", target.display());
    Command::new("explorer")
        .arg(arg)
        .spawn()
        .map(|_| ())
        .map_err(|e| format!("Could not open Explorer: {e}"))
}

/// Opens a file or URL with the system default handler.
///
/// Uses `ShellExecuteW` directly: going through `cmd /C start` re-parses the
/// argument, so `&`, `|`, `%VAR%` in a file name or URL could run commands.
#[cfg(windows)]
fn shell_execute(target: &str) -> Result<(), String> {
    use windows::core::HSTRING;
    use windows::Win32::UI::Shell::ShellExecuteW;
    use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

    let operation = HSTRING::from("open");
    let file = HSTRING::from(target);
    let result = unsafe { ShellExecuteW(None, &operation, &file, None, None, SW_SHOWNORMAL) };
    // ShellExecuteW returns a value <= 32 on failure.
    if result.0 as isize <= 32 {
        Err(format!("Could not open {target}"))
    } else {
        Ok(())
    }
}

#[cfg(not(windows))]
fn shell_execute(target: &str) -> Result<(), String> {
    Err(format!("Opening {target} is only supported on Windows."))
}

fn open_blocking(path: &str) -> Result<(), String> {
    let target = PathBuf::from(path);
    if !target.exists() {
        return Err("That file is no longer there.".to_string());
    }
    shell_execute(&target.to_string_lossy())
}

fn open_url_blocking(url: &str) -> Result<(), String> {
    if !(url.starts_with("https://") || url.starts_with("http://")) {
        return Err("Only web links can be opened.".to_string());
    }
    shell_execute(url)
}

// ---------------------------------------------------------------------------
// One folder, on demand (Explorer "Open with")
// ---------------------------------------------------------------------------

fn media_item(path: &Path, meta: &fs::Metadata, folder_name: &str) -> Option<MediaItem> {
    let ext = path
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase())
        .unwrap_or_default();
    let kind = kind_for(&ext)?;
    let path_str = path.to_string_lossy().to_string();
    let parent = path.parent()?;
    let modified = meta
        .modified()
        .ok()
        .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
        .map(|dur| dur.as_secs())
        .unwrap_or(0);
    let name = path
        .file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_else(|| path_str.clone());
    let (width, height) = dimensions_for(path, kind);
    Some(MediaItem {
        id: path_str.clone(),
        path: path_str,
        name,
        folder: folder_name.to_string(),
        folder_path: parent.to_string_lossy().to_string(),
        ext,
        kind: kind.to_string(),
        size: meta.len(),
        modified,
        width,
        height,
    })
}

fn scan_folder_blocking(target: &str) -> Result<FolderScan, String> {
    let target = PathBuf::from(target);
    let dir = if target.is_dir() {
        target.clone()
    } else {
        target
            .parent()
            .map(Path::to_path_buf)
            .ok_or_else(|| "That file has no folder.".to_string())?
    };
    if !dir.is_dir() {
        return Err("That folder is no longer there.".to_string());
    }
    let name = dir
        .file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_else(|| dir.display().to_string());

    let mut items: Vec<MediaItem> = Vec::new();
    let entries = fs::read_dir(&dir).map_err(|e| format!("Could not read that folder: {e}"))?;
    for entry in entries.flatten() {
        let path = entry.path();
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        if !meta.is_file() {
            continue;
        }
        if let Some(item) = media_item(&path, &meta, &name) {
            items.push(item);
        }
    }
    items.sort_by(|a, b| {
        b.modified
            .cmp(&a.modified)
            .then_with(|| a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });

    Ok(FolderScan {
        name,
        path: dir.to_string_lossy().to_string(),
        items,
    })
}

fn is_media_arg(arg: &str) -> Option<String> {
    if arg.starts_with('-') {
        return None;
    }
    let path = PathBuf::from(arg);
    if !path.is_file() {
        return None;
    }
    let ext = path
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase())
        .unwrap_or_default();
    if kind_for(&ext).is_none() {
        return None;
    }
    Some(path.to_string_lossy().to_string())
}

fn first_media_arg<'a>(args: impl IntoIterator<Item = &'a String>) -> Option<String> {
    args.into_iter().find_map(|arg| is_media_arg(arg))
}

// ---------------------------------------------------------------------------
// Explorer integration ("Open with VGallery")
// ---------------------------------------------------------------------------

/// Registers the app for every image and video extension in the per-user
/// registry, so it shows up under Explorer's *Open with* without admin rights
/// and without touching anyone's default app. Runs on each release launch, so
/// moving the exe keeps the command path correct.
#[cfg(all(windows, not(debug_assertions)))]
fn register_file_associations() {
    if let Err(error) = register_file_associations_inner() {
        eprintln!("VGallery: could not register the Open with entries: {error}");
    }
}

#[cfg(all(windows, not(debug_assertions)))]
fn register_file_associations_inner() -> std::io::Result<()> {
    use winreg::enums::HKEY_CURRENT_USER;
    use winreg::RegKey;

    let exe = std::env::current_exe()?;
    let exe_path = exe.to_string_lossy().to_string();
    let exe_name = exe
        .file_name()
        .map(|name| name.to_string_lossy().to_string())
        .unwrap_or_else(|| "vgallery.exe".to_string());
    let command = format!("\"{exe_path}\" \"%1\"");
    let icon = format!("\"{exe_path}\",0");

    let classes = RegKey::predef(HKEY_CURRENT_USER).create_subkey("Software\\Classes")?.0;

    // 1. The Applications entry Explorer lists in "Choose another app".
    let (app_key, _) = classes.create_subkey(format!("Applications\\{exe_name}"))?;
    app_key.set_value("FriendlyAppName", &"VGallery")?;
    app_key.set_value("ApplicationCompany", &"M Junaid")?;
    let (app_icon, _) = app_key.create_subkey("DefaultIcon")?;
    app_icon.set_value("", &icon)?;
    let (app_command, _) = app_key.create_subkey("shell\\open\\command")?;
    app_command.set_value("", &command)?;
    let (supported, _) = app_key.create_subkey("SupportedTypes")?;

    // 2. A ProgID, the older but still necessary half of the same story.
    let (prog_id, _) = classes.create_subkey("VGallery.Media")?;
    prog_id.set_value("", &"VGallery photo or video")?;
    prog_id.set_value("FriendlyTypeName", &"VGallery")?;
    let (prog_icon, _) = prog_id.create_subkey("DefaultIcon")?;
    prog_icon.set_value("", &icon)?;
    let (prog_command, _) = prog_id.create_subkey("shell\\open\\command")?;
    prog_command.set_value("", &command)?;

    for ext in IMAGE_EXTS.iter().chain(VIDEO_EXTS.iter()).chain(MOTION_EXTS.iter()) {
        let dotted = format!(".{ext}");
        supported.create_subkey(&dotted)?;
        let (ext_key, _) = classes.create_subkey(&dotted)?;
        let (open_with, _) = ext_key.create_subkey("OpenWithProgids")?;
        open_with.set_value("VGallery.Media", &"")?;
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Tauri commands
// ---------------------------------------------------------------------------

#[derive(Default)]
pub struct AppState {
    trash_lock: Arc<Mutex<()>>,
}

#[derive(Default)]
pub struct LaunchState {
    file: Mutex<Option<String>>,
}

#[tauri::command]
async fn scan_library(app: AppHandle) -> Result<Library, String> {
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || scan_blocking(&handle))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn scan_folder(path: String) -> Result<FolderScan, String> {
    tauri::async_runtime::spawn_blocking(move || scan_folder_blocking(&path))
        .await
        .map_err(|e| e.to_string())?
}

/// The file this launch was asked to open, if any. Cleared after the first read.
#[tauri::command]
fn take_launch_file(state: State<'_, LaunchState>) -> Option<String> {
    state
        .file
        .lock()
        .ok()
        .and_then(|mut slot| slot.take())
}

#[tauri::command]
fn get_roots(app: AppHandle) -> Vec<String> {
    read_roots(&app)
        .iter()
        .map(|path| path.to_string_lossy().to_string())
        .collect()
}

#[tauri::command]
fn add_root(app: AppHandle, path: String) -> Result<Vec<String>, String> {
    let candidate = PathBuf::from(&path);
    if !candidate.is_dir() {
        return Err("Please choose a folder.".to_string());
    }
    let mut roots = read_roots(&app);
    if !roots.iter().any(|root| paths_equal(root, &candidate)) {
        roots.push(candidate);
        write_roots(&app, &roots)?;
    }
    Ok(roots
        .iter()
        .map(|path| path.to_string_lossy().to_string())
        .collect())
}

#[tauri::command]
fn remove_root(app: AppHandle, path: String) -> Result<Vec<String>, String> {
    let roots: Vec<PathBuf> = read_roots(&app)
        .into_iter()
        .filter(|root| !paths_equal(root, Path::new(&path)))
        .collect();
    write_roots(&app, &roots)?;
    Ok(roots
        .iter()
        .map(|path| path.to_string_lossy().to_string())
        .collect())
}

#[tauri::command]
async fn make_thumbnail(
    app: AppHandle,
    path: String,
    size: Option<u32>,
) -> Result<Option<String>, String> {
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        thumbnail_blocking(&handle, &path, size.unwrap_or(480))
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn trash_items(
    app: AppHandle,
    state: State<'_, AppState>,
    paths: Vec<String>,
) -> Result<usize, String> {
    let lock = state.trash_lock.clone();
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = lock.lock().map_err(|_| "The trash is busy.".to_string())?;
        trash_items_blocking(&handle, paths)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn list_trash(app: AppHandle, state: State<'_, AppState>) -> Result<Vec<TrashEntry>, String> {
    let lock = state.trash_lock.clone();
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = lock.lock().map_err(|_| "The trash is busy.".to_string())?;
        list_trash_blocking(&handle)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn restore_trash(
    app: AppHandle,
    state: State<'_, AppState>,
    ids: Vec<String>,
) -> Result<usize, String> {
    let lock = state.trash_lock.clone();
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = lock.lock().map_err(|_| "The trash is busy.".to_string())?;
        restore_trash_blocking(&handle, ids)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn delete_forever(
    app: AppHandle,
    state: State<'_, AppState>,
    ids: Vec<String>,
) -> Result<usize, String> {
    let lock = state.trash_lock.clone();
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = lock.lock().map_err(|_| "The trash is busy.".to_string())?;
        delete_forever_blocking(&handle, ids)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn empty_trash(app: AppHandle, state: State<'_, AppState>) -> Result<usize, String> {
    let lock = state.trash_lock.clone();
    let handle = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _guard = lock.lock().map_err(|_| "The trash is busy.".to_string())?;
        empty_trash_blocking(&handle)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn reveal_in_explorer(path: String) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || reveal_blocking(&path))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn open_external(path: String) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || open_blocking(&path))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn open_url(url: String) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || open_url_blocking(&url))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn list_video_tracks(path: String) -> Result<VideoTracks, String> {
    tauri::async_runtime::spawn_blocking(move || list_tracks_blocking(&path))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn read_subtitle(path: String) -> Result<String, String> {
    tauri::async_runtime::spawn_blocking(move || read_subtitle_blocking(&path))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn latest_windows_release_from_feed() -> Result<Option<update::FeedRelease>, String> {
    tauri::async_runtime::spawn_blocking(update::latest_from_feed)
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn install_windows_update(app: AppHandle, url: String) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || update::install_blocking(&app, &url))
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
fn app_info(app: AppHandle) -> AppInfo {
    AppInfo {
        version: app.package_info().version.to_string(),
        data_dir: data_dir(&app)
            .map(|path| path.to_string_lossy().to_string())
            .unwrap_or_default(),
        cache_dir: cache_dir(&app)
            .map(|path| path.to_string_lossy().to_string())
            .unwrap_or_default(),
        roots: read_roots(&app)
            .iter()
            .map(|path| path.to_string_lossy().to_string())
            .collect(),
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let launch_file = first_media_arg(std::env::args().skip(1).collect::<Vec<_>>().iter());

    let builder = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| {
            // A second launch (e.g. "Open with" while running) hands its path
            // to the window that is already open.
            if let Some(path) = first_media_arg(argv.iter()) {
                let _ = app.emit("vgallery:open-file", path);
            }
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.unminimize();
                let _ = window.set_focus();
            }
        }))
        .plugin(tauri_plugin_dialog::init())
        // TeleDrive streams media straight from Telegram:
        // http://tgstream.localhost/<msg_id>/<file name>
        .register_asynchronous_uri_scheme_protocol("tgstream", |ctx, request, responder| {
            let app = ctx.app_handle().clone();
            let uri = request.uri().clone();
            let method = request.method().as_str().to_string();
            let range = request
                .headers()
                .get("range")
                .and_then(|value| value.to_str().ok())
                .map(|value| value.to_string());
            tauri::async_runtime::spawn(async move {
                let response =
                    match telegram::scheme_response(&app, &uri, &method, range.as_deref()).await {
                    Ok(response) => response,
                    Err(error) => tauri::http::Response::builder()
                        .status(404)
                        .header("Content-Type", "text/plain")
                        .body(error.into_bytes())
                        .unwrap(),
                };
                responder.respond(response);
            });
        });

    builder
        .manage(AppState::default())
        .manage(download::DownloadState::default())
        .manage(browser::PopupState::default())
        .manage(telegram::TelegramState::default())
        .manage(LaunchState {
            file: Mutex::new(launch_file),
        })
        .setup(|app| {
            #[cfg(not(debug_assertions))]
            register_file_associations();
            {
                let state = app.state::<download::DownloadState>();
                download::boot(app.handle(), &*state);
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            scan_library,
            scan_folder,
            take_launch_file,
            get_roots,
            add_root,
            remove_root,
            make_thumbnail,
            trash_items,
            list_trash,
            restore_trash,
            delete_forever,
            empty_trash,
            reveal_in_explorer,
            open_external,
            open_url,
            list_video_tracks,
            read_subtitle,
            install_windows_update,
            latest_windows_release_from_feed,
            app_info,
            download::downloads_list,
            download::downloads_add,
            download::downloads_pause,
            download::downloads_resume,
            download::downloads_cancel,
            download::downloads_remove,
            download::downloads_clear_finished,
            download::downloads_set_speed_limit,
            download::downloads_folder,
            download::downloads_set_folder,
            download::downloads_rename,
            download::downloads_mark_extracted,
            download::downloads_schedule,
            download::downloads_verify_checksum,
            download::downloads_start,
            download::downloads_retry,
            download::downloads_pause_all,
            download::downloads_resume_all,
            download::downloads_retry_failed,
            download::downloads_missing,
            download::gallery_album_start,
            social::social_inspect,
            social::social_from_page,
            browser::browser_open,
            browser::browser_set_bounds,
            browser::browser_set_visible,
            browser::browser_navigate,
            browser::browser_back,
            browser::browser_forward,
            browser::browser_reload,
            browser::browser_stop,
            browser::browser_focus,
            browser::browser_fullscreen,
            browser::browser_sleep,
            browser::browser_current_url,
            browser::browser_close,
            browser::browser_capture,
            browser::browser_clear_data,
            browser::browser_cdp,
            browser::browser_set_zoom,
            browser::browser_extensions_list,
            browser::browser_extensions_add,
            browser::browser_extensions_set_enabled,
            browser::browser_extensions_remove,
            browser::browser_popup_config,
            browser::popup_open,
            browser::popup_drag_start,
            browser::popup_close,
            browser::popup_bounds_get,
            browser::popup_bounds_reset,
            telegram::tg_config_save,
            telegram::tg_status,
            telegram::tg_status_local,
            telegram::tg_index_local,
            telegram::tg_login_start,
            telegram::tg_login_code,
            telegram::tg_login_password,
            telegram::tg_qr_start,
            telegram::tg_qr_poll,
            telegram::tg_logout,
            telegram::tg_channel_ensure,
            telegram::tg_channels_list,
            telegram::tg_channel_set,
            telegram::tg_channel_reset,
            telegram::tg_index_get,
            telegram::tg_index_save,
            telegram::tg_upload,
            telegram::tg_download,
            telegram::tg_thumb,
            telegram::tg_delete,
            telegram::tg_cache_clear,
            telegram::tg_cache_size,
        ])
        .run(tauri::generate_context!())
        .expect("VGallery failed to start");
}
