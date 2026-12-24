//! HTTP download manager — Android Downloads parity (minus Wi‑Fi-only and OS notifications).
//!
//! Queue: `<data>/downloads_queue.json`. Files: `Downloads/VGallery[/subfolder]`.
//! Up to four jobs at once. Ranged hosts with a known length use up to four
//! parallel segments into `.vgpart`, with offsets saved beside that file.

use std::collections::hash_map::DefaultHasher;
use std::collections::{HashMap, VecDeque};
use std::fs::{self, File, OpenOptions};
use std::hash::{Hash, Hasher};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager, State};

const MAX_CONCURRENT: usize = 6;
const MULTI_MIN_BYTES: u64 = 512 * 1024;
/// One segment per this many bytes, so big files saturate the connection.
const SEGMENT_TARGET_BYTES: u64 = 8 * 1024 * 1024;
const MAX_SEGMENTS: u64 = 8;
const GALLERY_EVENT: &str = "vgallery:gallery-progress";
static DOWNLOAD_SEQ: AtomicU64 = AtomicU64::new(1);
static SCHEDULER_STARTED: AtomicBool = AtomicBool::new(false);
/// How often one download reports progress to the screen.
const PROGRESS_EVERY: Duration = Duration::from_millis(250);
const SPEED_WINDOW: Duration = Duration::from_secs(3);
/// Hash of the queue text last written. Also serialises writers of the file.
static LAST_SAVED: Mutex<Option<u64>> = Mutex::new(None);
const PART_EXT: &str = ".vgpart";
const SEG_SUFFIX: &str = ".segments.json";
// Desktop Chrome UAs get HTTP 403 on some CDNs (e.g. pawchive). Match Android's
// mobile Chrome string so the same hotlink rules apply.
const AGENT: &str =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DownloadStatus {
    Queued,
    Running,
    Paused,
    Completed,
    Failed,
    Cancelled,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum DownloadCategory {
    Video,
    Image,
    Archive,
    Audio,
    Other,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadItem {
    pub id: String,
    pub url: String,
    pub file_name: String,
    pub mime_type: String,
    pub status: DownloadStatus,
    pub bytes_downloaded: u64,
    pub total_bytes: i64,
    pub speed_bytes_per_sec: u64,
    pub error_message: String,
    pub local_path: String,
    pub created_at: u64,
    pub updated_at: u64,
    pub category: DownloadCategory,
    pub referer: String,
    pub subfolder: String,
    #[serde(default)]
    pub user_agent: String,
    #[serde(default)]
    pub extracted: bool,
    #[serde(default)]
    pub scheduled_at_ms: u64,
    #[serde(default)]
    pub checksum_sha256: String,
    #[serde(default)]
    pub cookies: String,
    /// Persisted so a paused MEGA download can decrypt again after restart.
    #[serde(default)]
    pub mega_key_b64: String,
    /// Non-empty for a social video: `v:<height>`, `v:best`, `a:m4a` or `a:mp3`.
    #[serde(default)]
    pub format: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct DownloadPrefs {
    pub speed_limit_kbps: u32,
    /// Empty means the default `Downloads\VGallery`.
    #[serde(default)]
    pub download_dir: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadSnapshot {
    pub items: Vec<DownloadItem>,
    pub prefs: DownloadPrefs,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AddDownloadRequest {
    pub url: String,
    #[serde(default)]
    pub file_name: String,
    #[serde(default)]
    pub referer: String,
    #[serde(default)]
    pub subfolder: String,
    #[serde(default)]
    pub mime_type: String,
    #[serde(default)]
    pub user_agent: String,
    #[serde(default)]
    pub cookies: String,
    #[serde(default)]
    pub scheduled_at_ms: u64,
    #[serde(default)]
    pub mega_key_b64: String,
    /// Known payload size. `0` or negative means unknown.
    #[serde(default)]
    pub content_length: i64,
    #[serde(default)]
    pub allow_duplicate: bool,
    #[serde(default)]
    pub format: String,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum ControlFlag {
    Run,
    Pause,
    Cancel,
}

struct GalleryJob {
    id: String,
    title: String,
    gallery_url: String,
    status_line: String,
    grabbed: u64,
    total: u64,
    download_ids: Vec<String>,
    scanning: bool,
    error: String,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct GalleryProgressEvent {
    id: String,
    title: String,
    gallery_url: String,
    phase: String,
    /// Prefer Android / UI names so the Downloads screen maps fields directly.
    status_line: String,
    message: String,
    grab_done: u64,
    grab_total: u64,
    download_completed: u64,
    download_running: u64,
    download_queued: u64,
    download_failed: u64,
    download_total: u64,
    /// Kept for older listeners.
    grabbed: u64,
    total: u64,
    done: u64,
    active: u64,
    queued: u64,
    failed: u64,
    error: String,
}

#[derive(Clone, Serialize, Deserialize)]
struct SegRec {
    start: u64,
    end: u64,
    done: u64,
}

struct Inner {
    items: Vec<DownloadItem>,
    prefs: DownloadPrefs,
    active: HashMap<String, thread::JoinHandle<()>>,
    control: HashMap<String, ControlFlag>,
    loaded: bool,
    auto_retried: HashMap<String, u32>,
    progress_sent: HashMap<String, Instant>,
    gallery_jobs: Vec<GalleryJob>,
}

pub struct DownloadState {
    inner: Arc<Mutex<Inner>>,
}

impl Default for DownloadState {
    fn default() -> Self {
        Self {
            inner: Arc::new(Mutex::new(Inner {
                items: Vec::new(),
                prefs: DownloadPrefs::default(),
                active: HashMap::new(),
                control: HashMap::new(),
                loaded: false,
                auto_retried: HashMap::new(),
                progress_sent: HashMap::new(),
                gallery_jobs: Vec::new(),
            })),
        }
    }
}

impl DownloadState {
    fn arc(&self) -> Arc<Mutex<Inner>> {
        self.inner.clone()
    }
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn data_dir(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_data_dir()
        .map_err(|e| format!("Could not resolve the data folder: {e}"))
}

fn queue_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(data_dir(app)?.join("downloads_queue.json"))
}

fn prefs_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(data_dir(app)?.join("download_prefs.json"))
}

fn download_root(app: &AppHandle) -> Result<PathBuf, String> {
    let custom = load_prefs(app).download_dir;
    let root = if custom.trim().is_empty() {
        dirs::download_dir()
            .ok_or_else(|| "Could not find the Downloads folder.".to_string())?
            .join("VGallery")
    } else {
        PathBuf::from(custom.trim())
    };
    fs::create_dir_all(&root).map_err(|e| format!("Could not create the download folder: {e}"))?;
    Ok(root)
}

fn sanitize_name(raw: &str) -> String {
    let trimmed = raw.trim().trim_matches(|c| c == '/' || c == '\\');
    if trimmed.is_empty() {
        return "download".to_string();
    }
    let cleaned: String = trimmed
        .chars()
        .map(|c| match c {
            '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*' => '_',
            c if c.is_control() => '_',
            c => c,
        })
        .collect();
    let mut out = cleaned.trim().to_string();
    if out.is_empty() {
        out = "download".to_string();
    }
    if out.len() > 180 {
        // Truncate on a char boundary: byte truncation panics on UTF-8.
        out = out.chars().take(180).collect();
    }
    out
}

fn sanitize_subfolder(raw: &str) -> String {
    if raw.trim().is_empty() {
        return String::new();
    }
    let cleaned = sanitize_name(raw);
    if cleaned.len() > 80 {
        cleaned.chars().take(80).collect()
    } else {
        cleaned
    }
}

fn guess_name_from_url(url: &str) -> String {
    let without_query = url.split('?').next().unwrap_or(url);
    let last = without_query
        .rsplit('/')
        .find(|part| !part.is_empty())
        .unwrap_or("download");
    sanitize_name(&percent_decode(last))
}

/// Parse `Content-Disposition` for a usable file name (RFC 6266 + filename*).
fn filename_from_disposition(header: &str) -> Option<String> {
    let header = header.trim();
    if header.is_empty() {
        return None;
    }
    // Prefer filename*=charset'lang'percent-encoded
    for part in header.split(';') {
        let part = part.trim();
        let lower = part.to_ascii_lowercase();
        if !lower.starts_with("filename*") {
            continue;
        }
        let value = part
            .split_once('=')
            .map(|(_, v)| v.trim().trim_matches('"'))
            .unwrap_or("");
        if let Some(encoded) = value.splitn(3, '\'').nth(2) {
            let name = sanitize_name(&percent_decode(encoded));
            if !name.is_empty() {
                return Some(name);
            }
        }
    }
    for part in header.split(';') {
        let part = part.trim();
        let lower = part.to_ascii_lowercase();
        if lower.starts_with("filename*") || !lower.starts_with("filename") {
            continue;
        }
        let value = part
            .split_once('=')
            .map(|(_, v)| v.trim().trim_matches('"').trim_matches('\''))
            .unwrap_or("");
        let name = sanitize_name(&percent_decode(value));
        if !name.is_empty() {
            return Some(name);
        }
    }
    None
}

fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(a), Some(b)) = (from_hex(bytes[i + 1]), from_hex(bytes[i + 2])) {
                out.push((a << 4) | b);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn from_hex(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn category_for(name: &str, mime: &str) -> DownloadCategory {
    let lower = name.to_ascii_lowercase();
    let mime = mime.to_ascii_lowercase();
    if mime.starts_with("video/")
        || [".mp4", ".mkv", ".webm", ".mov", ".m4v"].iter().any(|e| lower.ends_with(e))
    {
        DownloadCategory::Video
    } else if mime.starts_with("image/")
        || [".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp"].iter().any(|e| lower.ends_with(e))
    {
        DownloadCategory::Image
    } else if mime.starts_with("audio/")
        || [".mp3", ".m4a", ".flac", ".wav", ".ogg"].iter().any(|e| lower.ends_with(e))
    {
        DownloadCategory::Audio
    } else if [".zip", ".rar", ".7z", ".tar", ".gz"].iter().any(|e| lower.ends_with(e)) {
        DownloadCategory::Archive
    } else {
        DownloadCategory::Other
    }
}

fn allocate_path(dir: &Path, file_name: &str, taken: &[String]) -> PathBuf {
    let path = Path::new(file_name);
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("download");
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .map(|e| format!(".{e}"))
        .unwrap_or_default();
    for n in 0..10_000 {
        let name = if n == 0 {
            file_name.to_string()
        } else {
            format!("{stem} ({n}){ext}")
        };
        let candidate = dir.join(&name);
        let text = candidate.to_string_lossy().to_string();
        let used = taken.iter().any(|existing| existing.eq_ignore_ascii_case(&text));
        if !used && !candidate.exists() {
            return candidate;
        }
    }
    dir.join(format!("{stem}-{}", now_ms()))
}

fn load_queue(app: &AppHandle) -> Vec<DownloadItem> {
    let Ok(path) = queue_path(app) else {
        return Vec::new();
    };
    // Fall back to the previous copy instead of silently emptying the queue
    // when a write was interrupted.
    for candidate in [path.clone(), path.with_extension("bak")] {
        if let Ok(text) = fs::read_to_string(&candidate) {
            if let Ok(items) = serde_json::from_str::<Vec<DownloadItem>>(&text) {
                return items;
            }
        }
    }
    Vec::new()
}

fn save_queue(app: &AppHandle, items: &[DownloadItem]) -> Result<(), String> {
    let dir = data_dir(app)?;
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let text = serde_json::to_string_pretty(items).map_err(|e| e.to_string())?;
    let path = queue_path(app)?;
    let mut hasher = DefaultHasher::new();
    text.hash(&mut hasher);
    let hash = hasher.finish();
    // The scheduler asks every few seconds; an unchanged queue costs no disk write.
    let mut last = LAST_SAVED.lock().unwrap_or_else(|err| err.into_inner());
    if *last == Some(hash) {
        return Ok(());
    }
    // Atomic replace: several download workers can finish at once.
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, text).map_err(|e| format!("Could not save the download queue: {e}"))?;
    if path.exists() {
        let _ = fs::copy(&path, path.with_extension("bak"));
    }
    fs::rename(&tmp, &path).map_err(|e| format!("Could not save the download queue: {e}"))?;
    *last = Some(hash);
    Ok(())
}

fn load_prefs(app: &AppHandle) -> DownloadPrefs {
    let Ok(path) = prefs_path(app) else {
        return DownloadPrefs::default();
    };
    let Ok(text) = fs::read_to_string(path) else {
        return DownloadPrefs::default();
    };
    serde_json::from_str(&text).unwrap_or_default()
}

fn save_prefs(app: &AppHandle, prefs: &DownloadPrefs) -> Result<(), String> {
    let dir = data_dir(app)?;
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let text = serde_json::to_string_pretty(prefs).map_err(|e| e.to_string())?;
    fs::write(prefs_path(app)?, text).map_err(|e| format!("Could not save download prefs: {e}"))
}

fn emit_update(app: &AppHandle, item: &DownloadItem) {
    let _ = app.emit("vgallery:download-update", item.clone());
}

fn ensure_loaded(app: &AppHandle, inner: &mut Inner) {
    if inner.loaded {
        return;
    }
    inner.items = load_queue(app);
    for item in &mut inner.items {
        // Process death: an in-flight row becomes paused at the on-disk offset.
        // A user pause is already Paused. Queued rows stay queued so pump can start them.
        if item.status == DownloadStatus::Running {
            item.status = DownloadStatus::Paused;
            item.speed_bytes_per_sec = 0;
        }
    }
    inner.prefs = load_prefs(app);
    inner.loaded = true;
}

fn agent_for(item: &DownloadItem) -> Result<ureq::Agent, String> {
    // ureq's native-tls feature alone does not install a connector; wire one
    // explicitly (same as update.rs) or HTTPS fails with "Unknown Scheme".
    let tls = std::sync::Arc::new(
        ureq::native_tls::TlsConnector::new()
            .map_err(|_| "Could not start a secure download.".to_string())?,
    );
    Ok(ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(20))
        // Per-read stall limit (not whole-file). Keep generous for slow CDNs.
        .timeout_read(Duration::from_secs(60))
        .timeout_write(Duration::from_secs(60))
        .tls_connector(tls)
        .user_agent(if item.user_agent.is_empty() {
            AGENT
        } else {
            &item.user_agent
        })
        .build())
}

/// Prefer a same-site referer. Hotlink CDNs (pawchive) 403 Google/search referers.
fn effective_referer(item: &DownloadItem) -> Option<String> {
    let url_host = url::Url::parse(&item.url)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_ascii_lowercase()))
        .unwrap_or_default();
    let ref_host = url::Url::parse(&item.referer)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_ascii_lowercase()))
        .unwrap_or_default();

    if url_host.ends_with("pawchive.pw") {
        if ref_host == "pawchive.pw" || ref_host.ends_with(".pawchive.pw") {
            return Some(item.referer.clone());
        }
        return Some("https://pawchive.pw/".to_string());
    }

    if !item.referer.is_empty() {
        Some(item.referer.clone())
    } else {
        None
    }
}

fn apply_headers(req: ureq::Request, item: &DownloadItem) -> ureq::Request {
    let mut req = req
        .set("Accept", "*/*")
        .set("Accept-Language", "en-US,en;q=0.9")
        // Prefer raw bytes; avoid gzip wrappers some CDNs use for browser clients.
        .set("Accept-Encoding", "identity");
    if let Some(referer) = effective_referer(item) {
        let referer = header_safe(&referer);
        if !referer.is_empty() {
            req = req.set("Referer", &referer);
            if let Ok(parsed) = url::Url::parse(&referer) {
                if let Some(host) = parsed.host_str() {
                    let origin = format!("{}://{}", parsed.scheme(), host);
                    req = req.set("Origin", &origin);
                }
            }
        }
    }
    if !item.cookies.is_empty() {
        let cookies = header_safe(&item.cookies);
        if !cookies.is_empty() {
            req = req.set("Cookie", &cookies);
        }
    }
    req
}

fn header_safe(value: &str) -> String {
    value.chars().filter(|ch| *ch != '\r' && *ch != '\n').collect()
}

fn ensure_scheduler(app: AppHandle, inner: Arc<Mutex<Inner>>) {
    if SCHEDULER_STARTED.swap(true, Ordering::SeqCst) {
        return;
    }
    thread::spawn(move || loop {
        thread::sleep(Duration::from_secs(5));
        pump_queue(app.clone(), inner.clone());
    });
}

fn broadcast_gallery(app: &AppHandle, inner: &Arc<Mutex<Inner>>) {
    let Ok(guard) = inner.lock() else {
        return;
    };
    let ids: Vec<String> = guard.gallery_jobs.iter().map(|job| job.id.clone()).collect();
    for id in ids {
        emit_gallery_progress(app, &guard, &id);
    }
}

fn remove_partials(local_path: &str) {
    if local_path.is_empty() {
        return;
    }
    let part = format!("{local_path}{PART_EXT}");
    let _ = fs::remove_file(&part);
    let _ = fs::remove_file(format!("{part}{SEG_SUFFIX}"));
}

fn is_magnet_or_torrent(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    if lower.starts_with("magnet:") {
        return true;
    }
    lower.split('?').next().unwrap_or(&lower).ends_with(".torrent")
}

fn duplicate_message(items: &[DownloadItem], url: &str) -> Option<String> {
    if let Some(active) = items.iter().find(|item| {
        item.url == url
            && matches!(
                item.status,
                DownloadStatus::Queued | DownloadStatus::Running | DownloadStatus::Paused
            )
    }) {
        return Some(format!("Already downloading: {}", active.file_name));
    }
    if let Some(done) = items.iter().find(|item| item.url == url && item.status == DownloadStatus::Completed) {
        return Some(format!("Already downloaded: {}", done.file_name));
    }
    None
}

/// The error in lower case without links: a URL can contain "403" or "timeout" itself.
fn error_words(err: &str) -> String {
    err.split_whitespace()
        .filter(|word| !word.contains("://"))
        .collect::<Vec<_>>()
        .join(" ")
        .to_ascii_lowercase()
}

/// The HTTP status named in an error from ureq, yt-dlp or this file.
fn http_code(err: &str) -> Option<u16> {
    let words = error_words(err);
    ["status code ", "http error ", "http "].iter().find_map(|marker| {
        let rest = &words[words.find(marker)? + marker.len()..];
        let digits: String = rest.chars().take_while(char::is_ascii_digit).collect();
        digits.parse().ok().filter(|code| (400..600).contains(code))
    })
}

/// Some servers allow only one or two connections at a time; one stream still works there.
fn limits_connections(err: &str) -> bool {
    matches!(http_code(err), Some(429 | 503))
}

fn is_forbidden(err: &str) -> bool {
    http_code(err) == Some(403) || error_words(err).contains("forbidden")
}

/// Errors that the same request will meet again, so an automatic retry is pointless.
fn is_permanent(err: &str) -> bool {
    is_forbidden(err) || is_disk_full(err) || matches!(http_code(err), Some(401 | 404 | 410))
}

fn is_disk_full(err: &str) -> bool {
    let lower = err.to_ascii_lowercase();
    lower.contains("no space")
        || lower.contains("not enough space")
        || lower.contains("disk full")
        || lower.contains("enospc")
        || lower.contains("os error 112")
        || lower.contains("os error 28")
}

fn public_error(err: &str) -> String {
    if err.trim().is_empty() {
        return "The download failed.".into();
    }
    if is_disk_full(err) {
        return "The disk is full. Free some space, then retry.".into();
    }
    if is_forbidden(err) {
        return "The site refused this download (403). Open its page in the browser and start it from there.".into();
    }
    if let Some(code) = http_code(err) {
        return match code {
            401 => "This link needs a sign-in (401). Sign in with the browser and start it from there.".into(),
            404 | 410 => format!("The file is no longer at this link ({code})."),
            429 => "The site is limiting downloads (429). Wait a few minutes, then retry.".into(),
            500.. => format!("The site has a problem right now ({code}). Retry later."),
            _ => format!("The site answered with an error ({code})."),
        };
    }
    let words = error_words(err);
    let has = |needles: &[&str]| needles.iter().any(|needle| words.contains(needle));
    if has(&["timed out", "timeout", "os error 10060"]) {
        "The connection timed out. Retry to continue.".into()
    } else if has(&["dns", "failed to lookup", "connection failed", "os error 11001", "os error 10061"]) {
        "Could not reach the site. Check your internet connection, then retry.".into()
    } else if has(&["connection closed", "stopped early", "unexpected eof", "os error 10053", "os error 10054"]) {
        "The connection dropped. Retry to continue.".into()
    } else if has(&["access is denied", "os error 5)"]) {
        "Could not write to the download folder. Check it in Settings, then retry.".into()
    } else {
        err.to_string()
    }
}

fn emit_gallery_progress(app: &AppHandle, guard: &Inner, job_id: &str) {
    if let Some(job) = guard.gallery_jobs.iter().find(|j| j.id == job_id) {
        let mut done = 0u64;
        let mut active = 0u64;
        let mut queued = 0u64;
        let mut failed = 0u64;
        for id in &job.download_ids {
            if let Some(item) = guard.items.iter().find(|i| i.id == *id) {
                match item.status {
                    DownloadStatus::Completed => done += 1,
                    DownloadStatus::Running => active += 1,
                    DownloadStatus::Queued | DownloadStatus::Paused => queued += 1,
                    DownloadStatus::Failed | DownloadStatus::Cancelled => failed += 1,
                }
            }
        }
        let listed = job.download_ids.len() as u64;
        let phase = if job.scanning {
            "SCANNING"
        } else if listed == 0 {
            "FAILED"
        } else if active + queued == 0 && done + failed >= listed {
            if done == 0 && failed > 0 { "FAILED" } else { "DONE" }
        } else {
            "DOWNLOADING"
        };
        let total = job.total.max(listed);
        let status_line = if job.scanning {
            if job.status_line.is_empty() {
                "Scanning post…".to_string()
            } else {
                job.status_line.clone()
            }
        } else if phase == "FAILED" {
            if job.error.is_empty() { "Failed".into() } else { job.error.clone() }
        } else if phase == "DONE" {
            format!("Done — {done} / {listed} saved")
        } else {
            let mut line = format!("Downloaded {done} / {total}");
            if active > 0 {
                line.push_str(&format!(" · {active} downloading"));
            }
            if queued > 0 {
                line.push_str(&format!(" · {queued} queued"));
            }
            if failed > 0 {
                line.push_str(&format!(" · {failed} failed"));
            }
            line
        };
        let title = if job.title.is_empty() {
            "Gallery album".into()
        } else {
            job.title.clone()
        };
        let grab_total = job.total.max(listed);
        let _ = app.emit(
            GALLERY_EVENT,
            GalleryProgressEvent {
                id: job.id.clone(),
                title,
                gallery_url: job.gallery_url.clone(),
                phase: phase.into(),
                message: status_line.clone(),
                status_line,
                grab_done: job.grabbed,
                grab_total,
                download_completed: done,
                download_running: active,
                download_queued: queued,
                download_failed: failed,
                download_total: listed.max(job.total),
                grabbed: job.grabbed,
                total: grab_total,
                done,
                active,
                queued,
                failed,
                error: job.error.clone(),
            },
        );
    }
}

struct HeadInfo {
    length: Option<u64>,
    accept_ranges: bool,
    filename: Option<String>,
}

fn head_info(agent: &ureq::Agent, item: &DownloadItem) -> HeadInfo {
    let Ok(resp) = apply_headers(agent.head(&item.url), item).call() else {
        return HeadInfo {
            length: None,
            accept_ranges: false,
            filename: None,
        };
    };
    let length = resp.header("Content-Length").and_then(|v| v.parse::<u64>().ok());
    let accept_ranges = resp
        .header("Accept-Ranges")
        .map(|v| v.eq_ignore_ascii_case("bytes"))
        .unwrap_or(false);
    let filename = resp
        .header("Content-Disposition")
        .and_then(filename_from_disposition);
    HeadInfo {
        length,
        accept_ranges,
        filename,
    }
}

struct SpeedGate {
    limit_bps: u64,
    window_start: Instant,
    window_bytes: u64,
}

impl SpeedGate {
    fn new(limit_kbps: u32) -> Self {
        Self {
            limit_bps: u64::from(limit_kbps) * 1024,
            window_start: Instant::now(),
            window_bytes: 0,
        }
    }

    fn wait(&mut self, n: u64) {
        if self.limit_bps == 0 {
            return;
        }
        self.window_bytes += n;
        let elapsed = self.window_start.elapsed().as_secs_f64().max(0.001);
        let allowed = self.limit_bps as f64 * elapsed;
        if (self.window_bytes as f64) > allowed {
            let need = (self.window_bytes as f64 - allowed) / self.limit_bps as f64;
            thread::sleep(Duration::from_secs_f64(need.min(2.0)));
        }
        if self.window_start.elapsed() > Duration::from_secs(1) {
            self.window_start = Instant::now();
            self.window_bytes = 0;
        }
    }
}

/// Average speed over the last few seconds, so the speed and the time left do not jump about.
pub(crate) struct SpeedMeter {
    samples: VecDeque<(Instant, u64)>,
}

impl SpeedMeter {
    pub(crate) fn new(at: Instant, bytes: u64) -> Self {
        Self { samples: VecDeque::from([(at, bytes)]) }
    }

    /// The speed once a report is due, `None` before that.
    pub(crate) fn tick(&mut self, at: Instant, bytes: u64) -> Option<u64> {
        let last = self.samples.back()?.0;
        if at.duration_since(last) < PROGRESS_EVERY {
            return None;
        }
        self.samples.push_back((at, bytes));
        while self.samples.len() > 2 && at.duration_since(self.samples[1].0) >= SPEED_WINDOW {
            self.samples.pop_front();
        }
        let (from, start) = self.samples[0];
        Some((bytes.saturating_sub(start) as f64 / at.duration_since(from).as_secs_f64()) as u64)
    }
}

fn control_of(inner: &Arc<Mutex<Inner>>, id: &str) -> ControlFlag {
    inner
        .lock()
        .ok()
        .and_then(|g| g.control.get(id).copied())
        .unwrap_or(ControlFlag::Cancel)
}

fn patch_progress(app: &AppHandle, inner: &Arc<Mutex<Inner>>, id: &str, bytes: u64, total: i64, speed: u64) {
    let mut guard = match inner.lock() {
        Ok(g) => g,
        Err(_) => return,
    };
    if let Some(item) = guard.items.iter_mut().find(|i| i.id == id) {
        item.bytes_downloaded = bytes;
        item.total_bytes = total;
        item.speed_bytes_per_sec = speed;
        item.updated_at = now_ms();
        let clone = item.clone();
        // yt-dlp can report many times a second; the screen only needs a few.
        let now = Instant::now();
        let due = guard
            .progress_sent
            .get(id)
            .map_or(true, |sent| now.duration_since(*sent) >= PROGRESS_EVERY.mul_f32(0.8));
        if due {
            guard.progress_sent.insert(id.to_string(), now);
        }
        drop(guard);
        if due {
            emit_update(app, &clone);
        }
    }
}

fn patch_status(
    app: &AppHandle,
    inner: &Arc<Mutex<Inner>>,
    id: &str,
    status: DownloadStatus,
    error: &str,
    local_path: Option<&str>,
    bytes: Option<u64>,
    total: Option<i64>,
) {
    let mut guard = match inner.lock() {
        Ok(g) => g,
        Err(_) => return,
    };
    if let Some(item) = guard.items.iter_mut().find(|i| i.id == id) {
        item.status = status;
        item.error_message = error.to_string();
        item.speed_bytes_per_sec = 0;
        item.updated_at = now_ms();
        if let Some(path) = local_path {
            item.local_path = path.to_string();
        }
        if let Some(b) = bytes {
            item.bytes_downloaded = b;
        }
        if let Some(t) = total {
            item.total_bytes = t;
        }
        let clone = item.clone();
        let items = guard.items.clone();
        drop(guard);
        let _ = save_queue(app, &items);
        emit_update(app, &clone);
        broadcast_gallery(app, inner);
    }
}

fn current_limit_kbps(inner: &Arc<Mutex<Inner>>) -> u32 {
    inner.lock().ok().map(|guard| guard.prefs.speed_limit_kbps).unwrap_or(0)
}

fn write_stream(
    app: &AppHandle,
    inner: &Arc<Mutex<Inner>>,
    id: &str,
    mut reader: impl Read,
    mut file: File,
    start_at: u64,
    total: i64,
) -> Result<u64, String> {
    let mut buf = [0u8; 128 * 1024];
    let mut written = start_at;
    let mut gate = SpeedGate::new(current_limit_kbps(inner));
    let mut meter = SpeedMeter::new(Instant::now(), written);

    loop {
        gate.limit_bps = u64::from(current_limit_kbps(inner)) * 1024;
        match control_of(inner, id) {
            ControlFlag::Cancel => {
                file.flush().ok();
                patch_progress(app, inner, id, written, total, 0);
                return Err("cancelled".into());
            }
            ControlFlag::Pause => {
                file.flush().ok();
                patch_progress(app, inner, id, written, total, 0);
                return Err("paused".into());
            }
            ControlFlag::Run => {}
        }
        let n = reader.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        written += n as u64;
        gate.wait(n as u64);

        if let Some(speed) = meter.tick(Instant::now(), written) {
            patch_progress(app, inner, id, written, total, speed);
        }
    }
    file.flush().ok();
    // A clean EOF before the advertised length means the connection died or
    // the server sent a shorter body; do not report it as a completed file.
    if total > 0 && written < total as u64 {
        return Err(format!(
            "The download stopped early ({} of {} bytes).",
            written, total
        ));
    }
    Ok(written)
}

fn claim_final_path(app: &AppHandle, inner: &Arc<Mutex<Inner>>, item: &DownloadItem) -> Result<PathBuf, String> {
    let root = download_root(app)?;
    let dest_dir = if item.subfolder.is_empty() {
        root
    } else {
        let dir = root.join(sanitize_subfolder(&item.subfolder));
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        dir
    };
    let final_name = if item.file_name.is_empty() {
        guess_name_from_url(&item.url)
    } else {
        sanitize_name(&item.file_name)
    };

    let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    let existing = guard.items.iter().find(|entry| entry.id == item.id).and_then(|entry| {
        if entry.local_path.is_empty() {
            None
        } else {
            Some(entry.local_path.clone())
        }
    });
    if let Some(path) = existing {
        return Ok(PathBuf::from(path));
    }
    let taken: Vec<String> = guard
        .items
        .iter()
        .filter(|entry| entry.id != item.id && !entry.local_path.is_empty())
        .map(|entry| entry.local_path.clone())
        .collect();
    let path = allocate_path(&dest_dir, &final_name, &taken);
    let text = path.to_string_lossy().to_string();
    if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == item.id) {
        slot.local_path = text;
        slot.updated_at = now_ms();
    }
    let items = guard.items.clone();
    drop(guard);
    save_queue(app, &items)?;
    Ok(path)
}

fn run_job(app: AppHandle, inner: Arc<Mutex<Inner>>, id: String) {
    let item = {
        let guard = match inner.lock() {
            Ok(g) => g,
            Err(_) => return,
        };
        match guard.items.iter().find(|i| i.id == id) {
            Some(item) => item.clone(),
            None => return,
        }
    };

    let result = (|| -> Result<(PathBuf, u64, i64), String> {
        if !item.format.is_empty() {
            return run_social(&app, &inner, &id, &item);
        }
        if crate::mega::is_mega_host(&item.url) || !item.mega_key_b64.is_empty() {
            return run_mega(&app, &inner, &id, &item);
        }
        let agent = agent_for(&item)?;
        let head = head_info(&agent, &item);

        // Prefer the server's Content-Disposition name before we reserve a path.
        if let Some(name) = head.filename.clone() {
            let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
            if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == id) {
                if slot.local_path.is_empty() {
                    slot.file_name = name.clone();
                    slot.category = category_for(&name, &slot.mime_type);
                    slot.updated_at = now_ms();
                    let clone = slot.clone();
                    let items = guard.items.clone();
                    drop(guard);
                    let _ = save_queue(&app, &items);
                    emit_update(&app, &clone);
                }
            }
        }

        let item = {
            let guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
            guard
                .items
                .iter()
                .find(|entry| entry.id == id)
                .cloned()
                .ok_or_else(|| "Download was removed.".to_string())?
        };

        let final_path = claim_final_path(&app, &inner, &item)?;
        {
            let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
            let flag = guard.control.get(&id).copied().unwrap_or(ControlFlag::Cancel);
            if flag != ControlFlag::Run {
                return Err(if flag == ControlFlag::Pause { "paused" } else { "cancelled" }.into());
            }
            if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == id) {
                if matches!(slot.status, DownloadStatus::Paused | DownloadStatus::Cancelled) {
                    let paused = slot.status == DownloadStatus::Paused;
                    return Err(if paused { "paused" } else { "cancelled" }.into());
                }
                slot.status = DownloadStatus::Running;
                slot.local_path = final_path.to_string_lossy().to_string();
                slot.speed_bytes_per_sec = 0;
                slot.error_message.clear();
                slot.updated_at = now_ms();
                let clone = slot.clone();
                let items = guard.items.clone();
                drop(guard);
                let _ = save_queue(&app, &items);
                emit_update(&app, &clone);
            }
        }

        let part_path = PathBuf::from(format!("{}{PART_EXT}", final_path.to_string_lossy()));
        let mut total = match head.length {
            Some(len) if len > 0 => len as i64,
            _ => {
                if item.total_bytes > 0 {
                    item.total_bytes
                } else {
                    -1
                }
            }
        };
        let ranged = head.accept_ranges && total > 0;

        let mut existing = if part_path.exists() {
            fs::metadata(&part_path).map(|meta| meta.len()).unwrap_or(0)
        } else {
            0
        };
        let seg_path = segments_path(&part_path);
        let mut seg_exists = seg_path.is_file();
        // A paused multi-segment download can rebuild the total from its segments.
        if seg_exists && total <= 0 {
            if let Ok(segs) = serde_json::from_str::<Vec<SegRec>>(&fs::read_to_string(&seg_path).unwrap_or_default()) {
                if let Some(last) = segs.last() {
                    total = last.end.saturating_add(1) as i64;
                }
            }
        }
        if total > 0 && existing > total as u64 {
            existing = 0;
            seg_exists = false;
        }
        if !seg_exists && total > 0 && existing == total as u64 && part_path.is_file() {
            fs::rename(&part_path, &final_path).map_err(|e| e.to_string())?;
            return Ok((final_path, existing, total));
        }

        let legacy_partial = !seg_exists && existing > 0 && (total <= 0 || existing < total as u64);
        // Resume multi-segment even when HEAD hides range support: the segments
        // sidecar is the truth for a download we already started.
        if total > 0 && (total as u64) >= MULTI_MIN_BYTES && (ranged || seg_exists) && !legacy_partial {
            match download_multi(&app, &inner, &id, &agent, &item, &part_path, &final_path, total as u64) {
                Ok(done) => return Ok(done),
                Err(err) if err == "fallback-single" => {
                    existing = fs::metadata(&part_path).map(|meta| meta.len()).unwrap_or(0);
                }
                Err(err) => return Err(err),
            }
        }

        // Always try a ranged resume when bytes are already on disk. Many servers
        // do not advertise Accept-Ranges on HEAD but still answer 206.
        let resume = existing > 0 && (total < 0 || existing < total as u64);
        let (file, resp, start_at) = if resume {
            let mut file = OpenOptions::new()
                .create(true)
                .write(true)
                .open(&part_path)
                .map_err(|e| e.to_string())?;
            file.seek(SeekFrom::Start(existing)).map_err(|e| e.to_string())?;
            let resp = apply_headers(agent.get(&item.url), &item)
                .set("Range", &format!("bytes={existing}-"))
                .call()
                .map_err(|e| e.to_string())?;
            let code = resp.status();
            if code == 206 {
                (file, resp, existing)
            } else if code == 200 {
                file.set_len(0).map_err(|e| e.to_string())?;
                file.seek(SeekFrom::Start(0)).map_err(|e| e.to_string())?;
                (file, resp, 0)
            } else {
                return Err(format!("HTTP {code}"));
            }
        } else {
            let file = OpenOptions::new()
                .create(true)
                .write(true)
                .truncate(true)
                .open(&part_path)
                .map_err(|e| e.to_string())?;
            let resp = apply_headers(agent.get(&item.url), &item)
                .call()
                .map_err(|e| e.to_string())?;
            let code = resp.status();
            if !(200..300).contains(&code) {
                return Err(format!("HTTP {code}"));
            }
            (file, resp, 0)
        };

        if start_at == 0 {
            if let Some(len) = resp.header("Content-Length").and_then(|value| value.parse::<i64>().ok()) {
                total = len;
            }
            if let Some(name) = resp
                .header("Content-Disposition")
                .and_then(filename_from_disposition)
            {
                let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
                if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == id) {
                    slot.file_name = name;
                    slot.category = category_for(&slot.file_name, &slot.mime_type);
                    slot.updated_at = now_ms();
                    let clone = slot.clone();
                    drop(guard);
                    emit_update(&app, &clone);
                }
            }
        } else if total < 0 {
            if let Some(len) = resp.header("Content-Length").and_then(|value| value.parse::<i64>().ok()) {
                total = start_at as i64 + len;
            }
        }

        let written = write_stream(&app, &inner, &id, resp.into_reader(), file, start_at, total)?;
        fs::rename(&part_path, &final_path).map_err(|e| e.to_string())?;
        Ok((final_path, written, total))
    })();

    match result {
        Ok((path, bytes, total)) => {
            if let Ok(mut guard) = inner.lock() {
                guard.auto_retried.remove(&id);
            }
            let total = if total > 0 { total } else { bytes as i64 };
            patch_status(
                &app,
                &inner,
                &id,
                DownloadStatus::Completed,
                "",
                Some(&path.to_string_lossy()),
                Some(bytes),
                Some(total),
            );
        }
        // Resumed or retried before this worker had wound down: leave it queued.
        Err(err) if (err == "paused" || err == "cancelled") && is_queued(&inner, &id) => {}
        Err(err) if err == "paused" => {
            patch_status(&app, &inner, &id, DownloadStatus::Paused, "", None, None, None);
        }
        Err(err) if err == "cancelled" => {
            patch_status(&app, &inner, &id, DownloadStatus::Cancelled, "", None, None, None);
        }
        Err(err) => {
            // yt-dlp already retries; its errors (sign in, blocked) do not fix themselves.
            let retryable = item.format.is_empty() && !is_permanent(&err);
            patch_status(
                &app,
                &inner,
                &id,
                DownloadStatus::Failed,
                &public_error(&err),
                None,
                None,
                None,
            );
            if retryable {
                let attempt = inner
                    .lock()
                    .ok()
                    .map(|mut guard| {
                        let count = guard.auto_retried.entry(id.clone()).or_insert(0);
                        *count += 1;
                        *count
                    })
                    .unwrap_or(99);
                if attempt <= 3 {
                    let app2 = app.clone();
                    let inner2 = inner.clone();
                    let id2 = id.clone();
                    thread::spawn(move || {
                        thread::sleep(Duration::from_secs(2 * attempt as u64));
                        let _ = retry_download(&app2, &inner2, &id2, true);
                    });
                } else {
                    eprintln!("[vgallery] download {id} gave up after {attempt} attempts");
                }
            } else {
                eprintln!("[vgallery] download {id} failed: {err}");
            }
        }
    }

    if let Ok(mut guard) = inner.lock() {
        guard.active.remove(&id);
        guard.control.remove(&id);
        guard.progress_sent.remove(&id);
    }
    pump_queue(app, inner);
}

/// A social video: yt-dlp fetches into a work folder, then the file joins the others.
fn run_social(
    app: &AppHandle,
    inner: &Arc<Mutex<Inner>>,
    id: &str,
    item: &DownloadItem,
) -> Result<(PathBuf, u64, i64), String> {
    let file = crate::social::run(
        app,
        id,
        &item.url,
        &item.format,
        || match control_of(inner, id) {
            ControlFlag::Run => None,
            ControlFlag::Pause => Some("paused"),
            ControlFlag::Cancel => Some("cancelled"),
        },
        |done, total, speed| patch_progress(app, inner, id, done, total, speed),
    )?;
    let name = file
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .ok_or_else(|| "yt-dlp finished without a file.".to_string())?;
    let mut named = item.clone();
    named.file_name = name.clone();
    if let Ok(mut guard) = inner.lock() {
        if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == id) {
            slot.file_name = name.clone();
            slot.mime_type.clear();
            slot.category = category_for(&name, "");
        }
    }
    let dest = claim_final_path(app, inner, &named)?;
    if fs::rename(&file, &dest).is_err() {
        // The download folder can be on another drive.
        fs::copy(&file, &dest).map_err(|e| e.to_string())?;
    }
    crate::social::discard(app, id);
    let bytes = fs::metadata(&dest).map_err(|e| e.to_string())?.len();
    Ok((dest, bytes, bytes as i64))
}

fn segments_path(part: &Path) -> PathBuf {
    let mut name = part.as_os_str().to_os_string();
    name.push(SEG_SUFFIX);
    PathBuf::from(name)
}

fn http_call(req: ureq::Request) -> Result<ureq::Response, String> {
    match req.call() {
        Ok(response) => Ok(response),
        Err(ureq::Error::Status(code, _)) => Err(format!("HTTP {code}")),
        Err(err) => Err(err.to_string()),
    }
}

fn partial_on_disk(item: &DownloadItem) -> u64 {
    if item.local_path.is_empty() {
        return item.bytes_downloaded;
    }
    let part = format!("{}{PART_EXT}", item.local_path);
    let sidecar = format!("{part}{SEG_SUFFIX}");
    if let Ok(text) = fs::read_to_string(&sidecar) {
        if let Ok(segs) = serde_json::from_str::<Vec<SegRec>>(&text) {
            return segs.iter().map(|seg| seg.done).sum();
        }
    }
    fs::metadata(&part).map(|meta| meta.len()).unwrap_or(item.bytes_downloaded)
}

fn is_queued(inner: &Arc<Mutex<Inner>>, id: &str) -> bool {
    inner.lock().is_ok_and(|guard| {
        guard.items.iter().any(|item| item.id == id && item.status == DownloadStatus::Queued)
    })
}

/// Put a stopped row back in the queue, keeping whatever part of the file is on disk.
fn requeue(item: &mut DownloadItem) {
    if item.status == DownloadStatus::Completed {
        // Downloading again: a new path is reserved, so a file that is still there is kept.
        item.local_path.clear();
        item.bytes_downloaded = 0;
        item.checksum_sha256.clear();
        item.extracted = false;
    } else {
        item.bytes_downloaded = partial_on_disk(item);
        if item.bytes_downloaded == 0 {
            remove_partials(&item.local_path);
        }
    }
    item.status = DownloadStatus::Queued;
    item.error_message.clear();
    item.scheduled_at_ms = 0;
    item.speed_bytes_per_sec = 0;
    item.updated_at = now_ms();
}

/// Pauses everything running or waiting for a slot. Scheduled rows keep their time.
fn pause_all(items: &mut [DownloadItem], now: u64) -> Vec<String> {
    items
        .iter_mut()
        .filter(|item| match item.status {
            DownloadStatus::Running => true,
            DownloadStatus::Queued => item.scheduled_at_ms <= now,
            _ => false,
        })
        .map(|item| {
            item.status = DownloadStatus::Paused;
            item.speed_bytes_per_sec = 0;
            item.updated_at = now;
            item.id.clone()
        })
        .collect()
}

fn resume_all(items: &mut [DownloadItem], now: u64) -> usize {
    let mut count = 0;
    for item in items.iter_mut().filter(|item| item.status == DownloadStatus::Paused) {
        item.status = DownloadStatus::Queued;
        item.error_message.clear();
        item.updated_at = now;
        count += 1;
    }
    count
}

/// Ids of finished rows whose file was moved or deleted. A path that cannot be checked is not reported.
fn missing_ids(finished: Vec<(String, String)>) -> Vec<String> {
    finished
        .into_iter()
        .filter(|(_, path)| path.is_empty() || matches!(Path::new(path).try_exists(), Ok(false)))
        .map(|(id, _)| id)
        .collect()
}

fn retry_download(app: &AppHandle, inner: &Arc<Mutex<Inner>>, id: &str, automatic: bool) -> Result<(), String> {
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(app, &mut guard);
        let Some(index) = guard.items.iter().position(|item| item.id == id) else {
            return if automatic {
                Ok(())
            } else {
                Err("Download not found.".into())
            };
        };
        let status = guard.items[index].status.clone();
        let allowed = if automatic {
            status == DownloadStatus::Failed
        } else {
            matches!(
                status,
                DownloadStatus::Failed | DownloadStatus::Cancelled | DownloadStatus::Completed
            )
        };
        if !allowed {
            return Ok(());
        }
        if !automatic {
            guard.auto_retried.remove(id);
        }
        requeue(&mut guard.items[index]);
        let item = guard.items.remove(index);
        let clone = item.clone();
        guard.items.insert(0, item);
        let items = guard.items.clone();
        drop(guard);
        save_queue(app, &items)?;
        emit_update(app, &clone);
    }
    pump_queue(app.clone(), inner.clone());
    Ok(())
}

fn build_segments(total: u64) -> Vec<SegRec> {
    let count = ((total + SEGMENT_TARGET_BYTES - 1) / SEGMENT_TARGET_BYTES).clamp(2, MAX_SEGMENTS);
    let size = (total + count - 1) / count;
    let mut out = Vec::new();
    let mut start = 0u64;
    while start < total && out.len() < count as usize {
        let end = (start + size - 1).min(total - 1);
        out.push(SegRec { start, end, done: 0 });
        start = end.saturating_add(1);
        if end == total - 1 {
            break;
        }
    }
    if out.is_empty() {
        out.push(SegRec { start: 0, end: total.saturating_sub(1), done: 0 });
    }
    out
}

fn load_segments(path: &Path, fresh: &[SegRec]) -> Vec<SegRec> {
    let Ok(text) = fs::read_to_string(path) else {
        return fresh.to_vec();
    };
    let Ok(saved) = serde_json::from_str::<Vec<SegRec>>(&text) else {
        return fresh.to_vec();
    };
    if saved.is_empty() {
        return fresh.to_vec();
    }
    let saved_total = saved.last().map(|seg| seg.end + 1).unwrap_or(0);
    let fresh_total = fresh.last().map(|seg| seg.end + 1).unwrap_or(0);
    if saved_total != fresh_total {
        return fresh.to_vec();
    }
    if saved.len() == fresh.len() {
        return fresh
            .iter()
            .zip(saved)
            .map(|(base, prev)| {
                let span = base.end - base.start + 1;
                let done = if base.start == prev.start && base.end == prev.end {
                    prev.done.min(span)
                } else {
                    0
                };
                SegRec { start: base.start, end: base.end, done }
            })
            .collect();
    }
    // The segment count changed between runs (e.g. an app update): keep the
    // downloaded ranges instead of throwing the partial file away.
    let done_ranges: Vec<(u64, u64)> = saved.iter().map(|seg| (seg.start, seg.start + seg.done)).collect();
    fresh
        .iter()
        .map(|base| {
            let span = base.end - base.start + 1;
            let done: u64 = done_ranges
                .iter()
                .map(|(start, end)| (*end).min(base.end + 1).saturating_sub((*start).max(base.start)))
                .sum::<u64>()
                .min(span);
            SegRec { start: base.start, end: base.end, done }
        })
        .collect()
}

fn save_segments(path: &Path, segs: &[SegRec]) {
    if let Ok(text) = serde_json::to_string(segs) {
        let _ = fs::write(path, text);
    }
}

fn contiguous_prefix(segs: &[SegRec]) -> u64 {
    let mut at = 0u64;
    for seg in segs {
        if seg.start != at {
            break;
        }
        let span = seg.end - seg.start + 1;
        if seg.done < span {
            return seg.start + seg.done;
        }
        at = seg.end + 1;
    }
    at
}

struct StopGate {
    rank: u8,
    message: String,
}

fn raise_stop(stop: &Mutex<StopGate>, rank: u8, message: &str) {
    let mut gate = stop.lock().unwrap_or_else(|err| err.into_inner());
    if rank > gate.rank {
        gate.rank = rank;
        gate.message = message.to_string();
    }
}

include!("download_multi_body.rs");

fn mega_name_should_replace(current: &str, url: &str) -> bool {
    current.is_empty() || current == "download" || current == "mega-file" || current == guess_name_from_url(url)
}

fn run_mega(
    app: &AppHandle,
    inner: &Arc<Mutex<Inner>>,
    id: &str,
    item: &DownloadItem,
) -> Result<(PathBuf, u64, i64), String> {
    let payload = crate::mega::resolve(&item.url, &item.mega_key_b64)?;
    let mut item = item.clone();
    if let Some(name) = payload.file_name.clone() {
        let name = sanitize_name(&name);
        if mega_name_should_replace(&item.file_name, &item.url) && !name.is_empty() {
            item.file_name = name;
        }
    }
    if payload.size > 0 {
        item.total_bytes = payload.size;
    }
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == id) {
            slot.file_name = item.file_name.clone();
            slot.category = category_for(&slot.file_name, &slot.mime_type);
            slot.total_bytes = item.total_bytes;
            if slot.mega_key_b64.is_empty() {
                if let Some(key) = crate::mega::embedded_key_b64(&item.url) {
                    slot.mega_key_b64 = key;
                }
            }
            slot.updated_at = now_ms();
            let clone = slot.clone();
            let items = guard.items.clone();
            drop(guard);
            let _ = save_queue(app, &items);
            emit_update(app, &clone);
        }
    }

    let final_path = claim_final_path(app, inner, &item)?;
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        let flag = guard.control.get(id).copied().unwrap_or(ControlFlag::Cancel);
        if flag != ControlFlag::Run {
            return Err(if flag == ControlFlag::Pause { "paused" } else { "cancelled" }.into());
        }
        if let Some(slot) = guard.items.iter_mut().find(|entry| entry.id == id) {
            if matches!(slot.status, DownloadStatus::Paused | DownloadStatus::Cancelled) {
                let paused = slot.status == DownloadStatus::Paused;
                return Err(if paused { "paused" } else { "cancelled" }.into());
            }
            slot.status = DownloadStatus::Running;
            slot.local_path = final_path.to_string_lossy().to_string();
            slot.total_bytes = item.total_bytes;
            slot.speed_bytes_per_sec = 0;
            slot.error_message.clear();
            slot.updated_at = now_ms();
            let clone = slot.clone();
            let items = guard.items.clone();
            drop(guard);
            let _ = save_queue(app, &items);
            emit_update(app, &clone);
        }
    }

    let part_path = PathBuf::from(format!("{}{PART_EXT}", final_path.to_string_lossy()));
    let target = if payload.size > 0 { payload.size } else { item.total_bytes };
    let mut existing = if part_path.is_file() {
        fs::metadata(&part_path).map(|meta| meta.len()).unwrap_or(0)
    } else {
        0
    };
    if target > 0 && existing > target as u64 {
        existing = 0;
    }
    if target > 0 && existing == target as u64 && part_path.is_file() {
        fs::rename(&part_path, &final_path).map_err(|err| err.to_string())?;
        return Ok((final_path.clone(), existing, target));
    }

    let mut fetch = item.clone();
    fetch.url = payload.download_url.clone();
    let agent = agent_for(&fetch)?;
    let ranged = existing > 0 && (target < 0 || existing < target as u64);
    let (response, mut start_at) = if ranged {
        match http_call(apply_headers(agent.get(&fetch.url), &fetch).set("Range", &format!("bytes={existing}-"))) {
            Ok(response) if response.status() == 206 => (response, existing),
            Ok(response) => (response, 0),
            Err(_) => (http_call(apply_headers(agent.get(&fetch.url), &fetch))?, 0),
        }
    } else {
        (http_call(apply_headers(agent.get(&fetch.url), &fetch))?, 0)
    };
    let code = response.status();
    if !(200..300).contains(&code) {
        return Err(format!("HTTP {code}"));
    }
    if code != 206 {
        start_at = 0;
    }
    let mut cipher = crate::mega::MegaCtr::new(&payload.key, start_at)?;
    let mut file = OpenOptions::new()
        .create(true)
        .write(true)
        .open(&part_path)
        .map_err(|err| err.to_string())?;
    if start_at == 0 {
        file.set_len(0).map_err(|err| err.to_string())?;
    }
    file.seek(SeekFrom::Start(start_at)).map_err(|err| err.to_string())?;

    let mut reader = response.into_reader();
    let mut buf = [0u8; 128 * 1024];
    let mut written = start_at;
    let mut gate = SpeedGate::new(current_limit_kbps(inner));
    let mut meter = SpeedMeter::new(Instant::now(), written);
    let limit = if target > 0 { target as u64 } else { u64::MAX };
    loop {
        gate.limit_bps = u64::from(current_limit_kbps(inner)) * 1024;
        match control_of(inner, id) {
            ControlFlag::Cancel => {
                let _ = file.flush();
                patch_progress(app, inner, id, written, target, 0);
                return Err("cancelled".into());
            }
            ControlFlag::Pause => {
                let _ = file.flush();
                patch_progress(app, inner, id, written, target, 0);
                return Err("paused".into());
            }
            ControlFlag::Run => {}
        }
        if written >= limit {
            break;
        }
        let room = (limit - written).min(buf.len() as u64) as usize;
        let n = reader.read(&mut buf[..room]).map_err(|err| err.to_string())?;
        if n == 0 {
            break;
        }
        cipher.apply(&mut buf[..n]);
        file.write_all(&buf[..n]).map_err(|err| err.to_string())?;
        written += n as u64;
        gate.wait(n as u64);
        if let Some(speed) = meter.tick(Instant::now(), written) {
            patch_progress(app, inner, id, written, target, speed);
        }
    }
    let _ = file.flush();
    if target > 0 && written > target as u64 {
        file.set_len(target as u64).map_err(|err| err.to_string())?;
        written = target as u64;
    }
    if target > 0 && written + 16 < target as u64 {
        return Err(format!("MEGA download incomplete ({written} of {target} bytes)."));
    }
    if final_path.exists() {
        let _ = fs::remove_file(&final_path);
    }
    fs::rename(&part_path, &final_path).map_err(|err| err.to_string())?;
    let total_out = if target > 0 { target } else { written as i64 };
    Ok((final_path, written, total_out))
}

fn pump_queue(app: AppHandle, inner: Arc<Mutex<Inner>>) {
    let mut guard = match inner.lock() {
        Ok(g) => g,
        Err(_) => return,
    };
    guard.active.retain(|_, handle| !handle.is_finished());

    let mut started = Vec::new();
    while guard.active.len() < MAX_CONCURRENT {
        let now = now_ms();
        let next_id = guard
            .items
            .iter()
            .find(|item| {
                item.status == DownloadStatus::Queued
                    && item.scheduled_at_ms <= now
                    && !guard.active.contains_key(&item.id)
            })
            .map(|item| item.id.clone());
        let Some(id) = next_id else {
            break;
        };
        if let Some(item) = guard.items.iter_mut().find(|item| item.id == id) {
            // Mark running before the worker starts so this loop cannot
            // launch the same queued row once per free slot.
            item.status = DownloadStatus::Running;
            item.speed_bytes_per_sec = 0;
            item.error_message.clear();
            item.updated_at = now_ms();
            started.push(item.clone());
        }
        guard.control.insert(id.clone(), ControlFlag::Run);
        let app2 = app.clone();
        let inner2 = inner.clone();
        let id2 = id.clone();
        let handle = thread::spawn(move || run_job(app2, inner2, id2));
        guard.active.insert(id, handle);
    }
    let items = guard.items.clone();
    drop(guard);
    let _ = save_queue(&app, &items);
    for item in &started {
        emit_update(&app, item);
    }
}

pub fn boot(app: &AppHandle, state: &DownloadState) {
    let inner = state.arc();
    {
        let mut guard = match inner.lock() {
            Ok(g) => g,
            Err(_) => return,
        };
        ensure_loaded(app, &mut guard);
        let items = guard.items.clone();
        drop(guard);
        let _ = save_queue(app, &items);
    }
    ensure_scheduler(app.clone(), inner.clone());
    pump_queue(app.clone(), inner);
}

#[tauri::command]
pub fn downloads_list(app: AppHandle, state: State<'_, DownloadState>) -> Result<DownloadSnapshot, String> {
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    Ok(DownloadSnapshot {
        items: guard.items.clone(),
        prefs: guard.prefs.clone(),
    })
}

#[tauri::command]
pub fn downloads_add(
    app: AppHandle,
    state: State<'_, DownloadState>,
    request: AddDownloadRequest,
) -> Result<DownloadItem, String> {
    let url = request.url.trim().to_string();
    if url.is_empty() {
        return Err("Paste a download link first.".into());
    }
    if is_magnet_or_torrent(&url) {
        return Err("Torrent / magnet links are not supported".into());
    }
    if crate::mega::is_mega_host(&url) {
        if crate::mega::is_folder_link(&url) {
            return Err(
                "MEGA folder links are not supported. Open the folder in the browser and queue each file with its key."
                    .into(),
            );
        }
        if !crate::mega::link_has_key(&url) && request.mega_key_b64.trim().is_empty() {
            return Err("MEGA file needs a decryption key from the browser (mega_key_b64).".into());
        }
    } else if !(url.starts_with("http://") || url.starts_with("https://")) {
        return Err("Only http(s) links can be downloaded.".into());
    }

    let file_name = if request.file_name.trim().is_empty() {
        guess_name_from_url(&url)
    } else {
        sanitize_name(&request.file_name)
    };
    let mime = request.mime_type.trim().to_string();
    let total_bytes = if request.content_length > 0 {
        request.content_length
    } else {
        -1
    };
    let mega_key_b64 = {
        let provided = request.mega_key_b64.trim();
        if provided.is_empty() {
            crate::mega::embedded_key_b64(&url).unwrap_or_default()
        } else {
            provided.to_string()
        }
    };
    let item = DownloadItem {
        id: format!("dl-{}-{}", now_ms(), DOWNLOAD_SEQ.fetch_add(1, Ordering::Relaxed)),
        url,
        file_name: file_name.clone(),
        mime_type: mime.clone(),
        status: DownloadStatus::Queued,
        bytes_downloaded: 0,
        total_bytes,
        speed_bytes_per_sec: 0,
        error_message: String::new(),
        local_path: String::new(),
        created_at: now_ms(),
        updated_at: now_ms(),
        category: category_for(&file_name, &mime),
        referer: request.referer.trim().to_string(),
        subfolder: sanitize_subfolder(request.subfolder.trim()),
        user_agent: request.user_agent.trim().to_string(),
        extracted: false,
        scheduled_at_ms: request.scheduled_at_ms,
        checksum_sha256: String::new(),
        cookies: request.cookies.trim().to_string(),
        mega_key_b64,
        format: request.format.trim().to_string(),
    };

    let inner = state.arc();
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        if !request.allow_duplicate {
            if let Some(message) = duplicate_message(&guard.items, &item.url) {
                return Err(message);
            }
        }
        guard.items.insert(0, item.clone());
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
    }
    emit_update(&app, &item);
    pump_queue(app, inner);
    Ok(item)
}

#[tauri::command]
pub fn downloads_pause(app: AppHandle, state: State<'_, DownloadState>, id: String) -> Result<(), String> {
    eprintln!("[vgallery] pause {id}");
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    if let Some(flag) = guard.control.get_mut(&id) {
        *flag = ControlFlag::Pause;
    }
    let updated = guard.items.iter_mut().find(|item| item.id == id).and_then(|item| {
        if matches!(item.status, DownloadStatus::Queued | DownloadStatus::Running) {
            item.status = DownloadStatus::Paused;
            item.speed_bytes_per_sec = 0;
            item.updated_at = now_ms();
            Some(item.clone())
        } else {
            None
        }
    });
    if let Some(clone) = updated {
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        emit_update(&app, &clone);
    }
    Ok(())
}

#[tauri::command]
pub fn downloads_resume(app: AppHandle, state: State<'_, DownloadState>, id: String) -> Result<(), String> {
    let inner = state.arc();
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        if let Some(item) = guard.items.iter_mut().find(|i| i.id == id) {
            if matches!(
                item.status,
                DownloadStatus::Paused | DownloadStatus::Failed | DownloadStatus::Cancelled
            ) {
                item.status = DownloadStatus::Queued;
                item.error_message.clear();
                item.updated_at = now_ms();
                let clone = item.clone();
                let items = guard.items.clone();
                drop(guard);
                save_queue(&app, &items)?;
                emit_update(&app, &clone);
                pump_queue(app, inner);
                return Ok(());
            }
        }
    }
    Ok(())
}

#[tauri::command]
pub fn downloads_cancel(app: AppHandle, state: State<'_, DownloadState>, id: String) -> Result<(), String> {
    eprintln!("[vgallery] cancel {id}");
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    if let Some(flag) = guard.control.get_mut(&id) {
        *flag = ControlFlag::Cancel;
    }
    let updated = guard.items.iter_mut().find(|item| item.id == id).and_then(|item| {
        if matches!(
            item.status,
            DownloadStatus::Queued | DownloadStatus::Running | DownloadStatus::Paused | DownloadStatus::Failed
        ) {
            item.status = DownloadStatus::Cancelled;
            item.speed_bytes_per_sec = 0;
            item.updated_at = now_ms();
            Some(item.clone())
        } else {
            None
        }
    });
    if let Some(clone) = updated {
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        emit_update(&app, &clone);
    }
    Ok(())
}

#[tauri::command]
pub fn downloads_remove(
    app: AppHandle,
    state: State<'_, DownloadState>,
    ids: Vec<String>,
    delete_file: bool,
) -> Result<usize, String> {
    let inner = state.arc();
    let removed = {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        let mut removed = 0usize;
        for id in &ids {
            crate::social::discard(&app, id);
            if let Some(flag) = guard.control.get_mut(id) {
                *flag = ControlFlag::Cancel;
            }
            if let Some(pos) = guard.items.iter().position(|i| &i.id == id) {
                let item = guard.items.remove(pos);
                if delete_file && !item.local_path.is_empty() {
                    let _ = fs::remove_file(&item.local_path);
                    remove_partials(&item.local_path);
                }
                removed += 1;
            }
        }
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        removed
    };
    pump_queue(app, inner);
    Ok(removed)
}

#[tauri::command]
pub fn downloads_clear_finished(app: AppHandle, state: State<'_, DownloadState>) -> Result<usize, String> {
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    let before = guard.items.len();
    guard.items.retain(|i| i.status != DownloadStatus::Completed);
    let removed = before - guard.items.len();
    let items = guard.items.clone();
    drop(guard);
    save_queue(&app, &items)?;
    Ok(removed)
}

#[tauri::command]
pub fn downloads_set_speed_limit(
    app: AppHandle,
    state: State<'_, DownloadState>,
    kbps: u32,
) -> Result<DownloadPrefs, String> {
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    guard.prefs.speed_limit_kbps = kbps;
    let prefs = guard.prefs.clone();
    drop(guard);
    save_prefs(&app, &prefs)?;
    Ok(prefs)
}

#[tauri::command]
pub fn downloads_rename(
    app: AppHandle,
    state: State<'_, DownloadState>,
    id: String,
    file_name: String,
) -> Result<(), String> {
    let trimmed = file_name.trim();
    if trimmed.is_empty() {
        return Err("File name cannot be empty.".into());
    }
    let safe = sanitize_name(trimmed);
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    let updated = guard.items.iter_mut().find(|item| item.id == id).map(|item| {
        item.file_name = safe.clone();
        item.category = category_for(&safe, &item.mime_type);
        item.updated_at = now_ms();
        item.clone()
    });
    if let Some(clone) = updated {
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        emit_update(&app, &clone);
        Ok(())
    } else {
        Err("Download not found.".into())
    }
}

#[tauri::command]
pub fn downloads_mark_extracted(
    app: AppHandle,
    state: State<'_, DownloadState>,
    id: String,
    extracted: Option<bool>,
) -> Result<(), String> {
    let extracted = extracted.unwrap_or(true);
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    let updated = guard.items.iter_mut().find(|item| item.id == id).map(|item| {
        item.extracted = extracted;
        item.updated_at = now_ms();
        item.clone()
    });
    if let Some(clone) = updated {
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        emit_update(&app, &clone);
        Ok(())
    } else {
        Err("Download not found.".into())
    }
}

#[tauri::command]
pub fn downloads_schedule(
    app: AppHandle,
    state: State<'_, DownloadState>,
    id: String,
    scheduled_at_ms: u64,
) -> Result<(), String> {
    let inner = state.arc();
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        let updated = guard.items.iter_mut().find(|item| item.id == id).map(|item| {
            item.scheduled_at_ms = scheduled_at_ms;
            if item.status != DownloadStatus::Running && item.status != DownloadStatus::Completed {
                item.status = DownloadStatus::Queued;
            }
            if scheduled_at_ms == 0 {
                if item.error_message == "Scheduled" {
                    item.error_message.clear();
                }
            } else if scheduled_at_ms > now_ms() {
                item.error_message = "Scheduled".into();
            }
            item.updated_at = now_ms();
            item.clone()
        });
        if let Some(clone) = updated {
            let items = guard.items.clone();
            drop(guard);
            save_queue(&app, &items)?;
            emit_update(&app, &clone);
        } else {
            return Err("Download not found.".into());
        }
    }
    pump_queue(app, inner);
    Ok(())
}

#[tauri::command]
pub async fn downloads_verify_checksum(
    app: AppHandle,
    state: State<'_, DownloadState>,
    id: String,
) -> Result<String, String> {
    let path = {
        let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        let item = guard
            .items
            .iter()
            .find(|item| item.id == id)
            .ok_or_else(|| "Download not found.".to_string())?;
        if item.local_path.is_empty() || !Path::new(&item.local_path).is_file() {
            return Err("No file to verify".into());
        }
        item.local_path.clone()
    };
    // Hashing a multi-GB file must not block the UI thread.
    let digest = tauri::async_runtime::spawn_blocking(move || -> Result<String, String> {
        use sha2::{Digest, Sha256};
        let mut file = File::open(&path).map_err(|_| "No file to verify".to_string())?;
        let mut hasher = Sha256::new();
        let mut buf = [0u8; 128 * 1024];
        loop {
            let n = file.read(&mut buf).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            hasher.update(&buf[..n]);
        }
        Ok(hasher.finalize().iter().map(|byte| format!("{byte:02x}")).collect())
    })
    .await
    .map_err(|e| e.to_string())??;

    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    if let Some(item) = guard.items.iter_mut().find(|item| item.id == id) {
        item.checksum_sha256 = digest.clone();
        item.updated_at = now_ms();
        let clone = item.clone();
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        emit_update(&app, &clone);
    }
    Ok(digest)
}

#[tauri::command]
pub fn downloads_start(app: AppHandle, state: State<'_, DownloadState>, id: String) -> Result<(), String> {
    let inner = state.arc();
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        let index = guard.items.iter().position(|item| item.id == id);
        let Some(index) = index else {
            return Err("Download not found.".into());
        };
        match guard.items[index].status {
            DownloadStatus::Paused | DownloadStatus::Failed => {
                guard.items[index].status = DownloadStatus::Queued;
                guard.items[index].error_message.clear();
                guard.items[index].updated_at = now_ms();
            }
            DownloadStatus::Queued => {}
            _ => return Ok(()),
        }
        // Prefer this id next.
        let item = guard.items.remove(index);
        let clone = item.clone();
        guard.items.insert(0, item);
        let items = guard.items.clone();
        drop(guard);
        save_queue(&app, &items)?;
        emit_update(&app, &clone);
    }
    pump_queue(app, inner);
    Ok(())
}

#[tauri::command]
pub fn downloads_retry(app: AppHandle, state: State<'_, DownloadState>, id: String) -> Result<(), String> {
    retry_download(&app, &state.arc(), &id, false)
}

#[tauri::command]
pub fn downloads_pause_all(app: AppHandle, state: State<'_, DownloadState>) -> Result<usize, String> {
    let inner = state.arc();
    let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    let ids = pause_all(&mut guard.items, now_ms());
    for id in &ids {
        if let Some(flag) = guard.control.get_mut(id) {
            *flag = ControlFlag::Pause;
        }
    }
    let items = guard.items.clone();
    drop(guard);
    save_queue(&app, &items)?;
    broadcast_gallery(&app, &inner);
    Ok(ids.len())
}

#[tauri::command]
pub fn downloads_resume_all(app: AppHandle, state: State<'_, DownloadState>) -> Result<usize, String> {
    let inner = state.arc();
    let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    let count = resume_all(&mut guard.items, now_ms());
    let items = guard.items.clone();
    drop(guard);
    save_queue(&app, &items)?;
    pump_queue(app.clone(), inner.clone());
    broadcast_gallery(&app, &inner);
    Ok(count)
}

#[tauri::command]
pub fn downloads_retry_failed(app: AppHandle, state: State<'_, DownloadState>) -> Result<usize, String> {
    let inner = state.arc();
    let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    let Inner { items, auto_retried, .. } = &mut *guard;
    let mut count = 0;
    for item in items.iter_mut().filter(|item| item.status == DownloadStatus::Failed) {
        auto_retried.remove(&item.id);
        requeue(item);
        count += 1;
    }
    let items = guard.items.clone();
    drop(guard);
    save_queue(&app, &items)?;
    pump_queue(app.clone(), inner.clone());
    broadcast_gallery(&app, &inner);
    Ok(count)
}

/// Finished downloads whose file is no longer on disk.
#[tauri::command]
pub async fn downloads_missing(app: AppHandle, state: State<'_, DownloadState>) -> Result<Vec<String>, String> {
    let finished = {
        let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        guard
            .items
            .iter()
            .filter(|item| item.status == DownloadStatus::Completed)
            .map(|item| (item.id.clone(), item.local_path.clone()))
            .collect()
    };
    // A sleeping or unplugged drive can take seconds to answer.
    tauri::async_runtime::spawn_blocking(move || missing_ids(finished))
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
pub fn gallery_album_start(
    app: AppHandle,
    state: State<'_, DownloadState>,
    url: String,
    referer: Option<String>,
    folder_name: Option<String>,
    cookies: Option<String>,
    user_agent: Option<String>,
) -> Result<String, String> {
    let referer = referer.unwrap_or_default();
    let folder_name = folder_name.unwrap_or_default();
    let cookies = cookies.unwrap_or_default();
    let user_agent = user_agent.unwrap_or_default();
    let url = url.trim().to_string();
    if !crate::gallery_album::is_supported(&url) {
        return Err("Need a gallery/post link (e-hentai /g/… or pawchive.pw/…/post/…)".into());
    }
    let job_id = format!("gal-{}-{}", now_ms(), DOWNLOAD_SEQ.fetch_add(1, Ordering::Relaxed));
    let inner = state.arc();
    {
        let mut guard = inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
        ensure_loaded(&app, &mut guard);
        guard.gallery_jobs.insert(
            0,
            GalleryJob {
                id: job_id.clone(),
                title: folder_name.trim().to_string(),
                gallery_url: url.clone(),
                status_line: "Scanning post…".into(),
                grabbed: 0,
                total: 0,
                download_ids: Vec::new(),
                scanning: true,
                error: String::new(),
            },
        );
    }
    let app2 = app.clone();
    let inner2 = inner.clone();
    let job_id2 = job_id.clone();
    let referer = referer.trim().to_string();
    let folder_name = folder_name.trim().to_string();
    let cookies = cookies.trim().to_string();
    let user_agent = user_agent.trim().to_string();
    thread::spawn(move || {
        let folder = Arc::new(Mutex::new(folder_name));
        let crawl_url = url.clone();
        let crawl_cookies = cookies.clone();
        let crawl_ua = user_agent.clone();
        let crawl_result = {
            let folder_note = folder.clone();
            let inner_note = inner2.clone();
            let app_note = app2.clone();
            let job_note = job_id2.clone();
            let mut note_cb = move |note: crate::gallery_album::ProgressNote| {
                if let Ok(mut guard) = inner_note.lock() {
                    if let Some(job) = guard.gallery_jobs.iter_mut().find(|j| j.id == job_note) {
                        if job.title.is_empty() && !note.title.is_empty() {
                            job.title = note.title.clone();
                        }
                        if let Ok(mut folder_guard) = folder_note.lock() {
                            if folder_guard.is_empty() && !note.title.is_empty() {
                                *folder_guard = note.title.clone();
                            }
                        }
                        job.status_line = note.status_line;
                        job.grabbed = note.grabbed;
                        job.total = note.total.max(job.total);
                        emit_gallery_progress(&app_note, &guard, &job_note);
                    }
                }
            };
            let folder_file = folder.clone();
            let inner_file = inner2.clone();
            let app_file = app2.clone();
            let job_file = job_id2.clone();
            let mut file_cb = move |file: crate::gallery_album::FoundFile| {
                let sub = folder_file
                    .lock()
                    .ok()
                    .map(|g| g.clone())
                    .filter(|s| !s.is_empty())
                    .unwrap_or_else(|| "gallery".to_string());
                let req = AddDownloadRequest {
                    url: file.media_url,
                    file_name: file.file_name,
                    referer: if file.referer.trim().is_empty() {
                        referer.clone()
                    } else {
                        file.referer
                    },
                    subfolder: sub.clone(),
                    mime_type: file.mime_type,
                    user_agent: user_agent.clone(),
                    cookies: cookies.clone(),
                    scheduled_at_ms: 0,
                    mega_key_b64: String::new(),
                    format: String::new(),
                    content_length: -1,
                    allow_duplicate: false,
                };
                if let Ok(mut guard) = inner_file.lock() {
                    let media_url = req.url.trim();
                    if !(media_url.starts_with("http://") || media_url.starts_with("https://"))
                        || is_magnet_or_torrent(media_url)
                        || duplicate_message(&guard.items, media_url).is_some()
                    {
                        return;
                    }
                    let name = if req.file_name.trim().is_empty() {
                        guess_name_from_url(&req.url)
                    } else {
                        sanitize_name(&req.file_name)
                    };
                    let mime = req.mime_type.trim().to_string();
                    let item = DownloadItem {
                        id: format!(
                            "dl-{}-{}",
                            now_ms(),
                            DOWNLOAD_SEQ.fetch_add(1, Ordering::Relaxed)
                        ),
                        url: req.url.trim().to_string(),
                        file_name: name.clone(),
                        mime_type: mime.clone(),
                        status: DownloadStatus::Queued,
                        bytes_downloaded: 0,
                        total_bytes: -1,
                        speed_bytes_per_sec: 0,
                        error_message: String::new(),
                        local_path: String::new(),
                        created_at: now_ms(),
                        updated_at: now_ms(),
                        category: category_for(&name, &mime),
                        referer: req.referer,
                        subfolder: sanitize_subfolder(&req.subfolder),
                        user_agent: req.user_agent,
                        extracted: false,
                        scheduled_at_ms: 0,
                        checksum_sha256: String::new(),
                        cookies: req.cookies,
                        mega_key_b64: String::new(),
                        format: String::new(),
                    };
                    if let Some(job) = guard.gallery_jobs.iter_mut().find(|j| j.id == job_file) {
                        job.download_ids.push(item.id.clone());
                        if job.title.is_empty() {
                            job.title = sub;
                        }
                        job.grabbed = job.download_ids.len() as u64;
                        job.total = job.total.max(job.grabbed);
                        job.status_line = format!("Queued {} files…", job.grabbed);
                    }
                    let clone = item.clone();
                    guard.items.push(item);
                    let items = guard.items.clone();
                    emit_gallery_progress(&app_file, &guard, &job_file);
                    drop(guard);
                    let _ = save_queue(&app_file, &items);
                    emit_update(&app_file, &clone);
                    pump_queue(app_file.clone(), inner_file.clone());
                }
            };
            crate::gallery_album::crawl(
                &crawl_url,
                &crawl_cookies,
                &crawl_ua,
                &mut note_cb,
                &mut file_cb,
            )
        };

        if let Ok(mut guard) = inner2.lock() {
            if let Some(job) = guard.gallery_jobs.iter_mut().find(|j| j.id == job_id2) {
                job.scanning = false;
                match crawl_result {
                    Ok(()) => {
                        let folder_now = folder.lock().ok().map(|g| g.clone()).unwrap_or_default();
                        if job.title.is_empty() {
                            job.title = if folder_now.is_empty() {
                                "gallery".into()
                            } else {
                                folder_now
                            };
                        }
                        job.status_line = format!("Downloading {} files…", job.download_ids.len());
                    }
                    Err(err) => {
                        job.error = err.clone();
                        job.status_line = err;
                    }
                }
                emit_gallery_progress(&app2, &guard, &job_id2);
            }
        }
    });
    Ok(job_id)
}

#[tauri::command]
pub fn downloads_folder(app: AppHandle) -> Result<String, String> {
    Ok(download_root(&app)?.to_string_lossy().to_string())
}

#[tauri::command]
pub fn downloads_set_folder(
    app: AppHandle,
    state: State<'_, DownloadState>,
    path: String,
) -> Result<DownloadPrefs, String> {
    let trimmed = path.trim().to_string();
    if !trimmed.is_empty() {
        fs::create_dir_all(&trimmed).map_err(|e| format!("Could not use that folder: {e}"))?;
    }
    let mut guard = state.inner.lock().map_err(|_| "Downloads are busy.".to_string())?;
    ensure_loaded(&app, &mut guard);
    guard.prefs.download_dir = trimmed;
    let prefs = guard.prefs.clone();
    drop(guard);
    save_prefs(&app, &prefs)?;
    Ok(prefs)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    #[test]
    fn sanitize_keeps_extension() {
        assert_eq!(sanitize_name("photo?.jpg"), "photo_.jpg");
        assert!(!sanitize_name("").is_empty());
    }

    #[test]
    fn guess_name_from_simple_url() {
        let name = guess_name_from_url("https://cdn.example/a/b/clip.mp4?x=1");
        assert!(name.ends_with(".mp4"), "{name}");
        assert!(name.contains("clip"), "{name}");
    }

    #[test]
    fn segments_cover_total() {
        let total = MULTI_MIN_BYTES;
        let segs = build_segments(total);
        assert!(segs.len() >= 2);
        assert_eq!(segs.first().unwrap().start, 0);
        assert_eq!(segs.last().unwrap().end, total - 1);
        let covered: u64 = segs.iter().map(|s| s.end - s.start + 1).sum();
        assert_eq!(covered, total);
    }

    #[test]
    fn duplicate_message_flags_same_url() {
        let item = DownloadItem {
            id: "1".into(),
            url: "https://example.com/a.bin".into(),
            file_name: "a.bin".into(),
            mime_type: String::new(),
            status: DownloadStatus::Queued,
            bytes_downloaded: 0,
            total_bytes: -1,
            speed_bytes_per_sec: 0,
            error_message: String::new(),
            local_path: String::new(),
            created_at: 0,
            updated_at: 0,
            category: DownloadCategory::Other,
            referer: String::new(),
            subfolder: String::new(),
            user_agent: String::new(),
            extracted: false,
            scheduled_at_ms: 0,
            checksum_sha256: String::new(),
            cookies: String::new(),
            mega_key_b64: String::new(),
            format: String::new(),
        };
        assert!(duplicate_message(&[item.clone()], "https://example.com/a.bin").is_some());
        assert!(duplicate_message(&[item], "https://example.com/other.bin").is_none());
    }

    #[test]
    fn http_smoke_writes_file() {
        let dir = std::env::temp_dir().join(format!("vgallery-dl-smoke-{}", now_ms()));
        fs::create_dir_all(&dir).expect("temp dir");
        let path = dir.join("smoke.bin");
        let item = DownloadItem {
            id: "smoke".into(),
            url: "https://httpbin.org/bytes/64".into(),
            file_name: "smoke.bin".into(),
            mime_type: String::new(),
            status: DownloadStatus::Queued,
            bytes_downloaded: 0,
            total_bytes: -1,
            speed_bytes_per_sec: 0,
            error_message: String::new(),
            local_path: String::new(),
            created_at: 0,
            updated_at: 0,
            category: DownloadCategory::Other,
            referer: String::new(),
            subfolder: String::new(),
            user_agent: String::new(),
            extracted: false,
            scheduled_at_ms: 0,
            checksum_sha256: String::new(),
            cookies: String::new(),
            mega_key_b64: String::new(),
            format: String::new(),
        };
        let agent = agent_for(&item).expect("tls agent");
        let resp = agent.get(&item.url).call().expect("httpbin reachable");
        assert_eq!(resp.status(), 200);
        let mut body = Vec::new();
        resp.into_reader()
            .take(128)
            .read_to_end(&mut body)
            .expect("read body");
        assert_eq!(body.len(), 64);
        let mut file = fs::File::create(&path).expect("create");
        file.write_all(&body).expect("write");
        assert_eq!(fs::metadata(&path).unwrap().len(), 64);
        let _ = fs::remove_dir_all(&dir);
    }

    fn row(id: &str, status: DownloadStatus) -> DownloadItem {
        serde_json::from_value(serde_json::json!({
            "id": id, "url": "https://example.com/a.bin", "fileName": "a.bin", "mimeType": "",
            "status": status, "bytesDownloaded": 0, "totalBytes": -1, "speedBytesPerSec": 9,
            "errorMessage": "", "localPath": "", "createdAt": 0, "updatedAt": 0,
            "category": "OTHER", "referer": "", "subfolder": ""
        }))
        .expect("row")
    }

    #[test]
    fn pause_all_keeps_scheduled_and_stopped_rows() {
        let mut later = row("later", DownloadStatus::Queued);
        later.scheduled_at_ms = 2_000;
        let mut items = vec![
            row("run", DownloadStatus::Running),
            row("wait", DownloadStatus::Queued),
            later,
            row("done", DownloadStatus::Completed),
            row("bad", DownloadStatus::Failed),
        ];
        assert_eq!(pause_all(&mut items, 1_000), ["run", "wait"]);
        assert_eq!(items[0].speed_bytes_per_sec, 0);
        assert_eq!(items[2].status, DownloadStatus::Queued);
        assert_eq!(items[3].status, DownloadStatus::Completed);
        assert_eq!(resume_all(&mut items, 1_000), 2);
        assert_eq!(items[0].status, DownloadStatus::Queued);
        assert_eq!(items[4].status, DownloadStatus::Failed);
    }

    #[test]
    fn requeue_restarts_finished_and_continues_partial() {
        let dir = std::env::temp_dir().join(format!("vgallery-requeue-{}", now_ms()));
        fs::create_dir_all(&dir).expect("temp dir");
        let path = dir.join("a.bin").to_string_lossy().to_string();

        let mut done = row("done", DownloadStatus::Completed);
        done.local_path = path.clone();
        done.bytes_downloaded = 50;
        done.extracted = true;
        requeue(&mut done);
        assert_eq!(done.status, DownloadStatus::Queued);
        assert_eq!((done.bytes_downloaded, done.local_path.as_str(), done.extracted), (0, "", false));

        fs::write(format!("{path}{PART_EXT}"), [0u8; 7]).unwrap();
        let mut failed = row("bad", DownloadStatus::Failed);
        failed.local_path = path.clone();
        failed.error_message = "x".into();
        requeue(&mut failed);
        assert_eq!((failed.bytes_downloaded, failed.local_path), (7, path));
        assert!(failed.error_message.is_empty());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn missing_ids_finds_deleted_files() {
        let here = std::env::current_exe().unwrap().to_string_lossy().to_string();
        let gone = format!("{here}.gone");
        assert_eq!(missing_ids(vec![("a".into(), here), ("b".into(), gone)]), ["b"]);
    }

    #[test]
    fn speed_is_an_average_over_the_window() {
        let start = Instant::now();
        let at = |ms: u64| start + Duration::from_millis(ms);
        let mut meter = SpeedMeter::new(start, 1_000);
        assert_eq!(meter.tick(at(100), 1_100), None);
        assert_eq!(meter.tick(at(500), 1_500), Some(1_000));
        for step in 2..=20 {
            meter.tick(at(step * 500), 1_000 + step * 500);
        }
        // A burst moves the number a little, and old samples no longer count.
        let burst = meter.tick(at(10_500), 13_000).unwrap();
        assert!((1_400..=2_000).contains(&burst), "{burst}");
        assert!(meter.samples.len() <= 8, "{}", meter.samples.len());
    }

    #[test]
    fn errors_are_plain_and_ignore_the_link() {
        assert_eq!(http_code("https://x.com/403.zip: status code 404"), Some(404));
        assert_eq!(http_code("ERROR: HTTP Error 403: Forbidden"), Some(403));
        assert_eq!(http_code("HTTP 503"), Some(503));
        assert_eq!(http_code("The download stopped early (403 of 900 bytes)."), None);
        assert!(!is_forbidden("https://x.com/403.zip: status code 404"));
        assert!(limits_connections("HTTP 429") && limits_connections("HTTP 503"));
        assert!(!limits_connections("HTTP 404") && !limits_connections("https://x.com/429.zip: status code 500"));
        assert!(is_permanent("HTTP 404") && !is_permanent("HTTP 503"));
        assert!(public_error("https://x.com/a: status code 404").contains("no longer at this link"));
        assert!(public_error("https://x.com/a: Dns Failed: resolve dns name").contains("internet connection"));
        assert!(public_error("Connection closed before the download finished").contains("dropped"));
        assert!(public_error("Access is denied. (os error 5)").contains("download folder"));
        assert_eq!(public_error("Video unavailable"), "Video unavailable");
    }

    #[test]
    fn segments_scale_with_size() {
        assert_eq!(build_segments(4 * 1024 * 1024).len(), 2);
        assert_eq!(build_segments(64 * 1024 * 1024).len(), 8);
        assert_eq!(build_segments(200 * 1024 * 1024).len(), 8);
    }

    #[test]
    fn segments_survive_a_count_change() {
        let dir = std::env::temp_dir().join(format!("vgallery-seg-merge-{}", now_ms()));
        fs::create_dir_all(&dir).expect("temp dir");
        let path = dir.join("file.vgpart.segments.json");
        let old = vec![
            SegRec { start: 0, end: 9, done: 10 },
            SegRec { start: 10, end: 19, done: 5 },
        ];
        fs::write(&path, serde_json::to_string(&old).unwrap()).unwrap();
        let fresh = vec![
            SegRec { start: 0, end: 4, done: 0 },
            SegRec { start: 5, end: 14, done: 0 },
            SegRec { start: 15, end: 19, done: 0 },
        ];
        let merged = load_segments(&path, &fresh);
        assert_eq!(merged.len(), 3);
        assert_eq!(merged[0].done, 5);
        assert_eq!(merged[1].done, 10);
        assert_eq!(merged[2].done, 0);
        let done: u64 = merged.iter().map(|seg| seg.done).sum();
        assert_eq!(done, 15);
        let _ = fs::remove_dir_all(&dir);
    }
}
