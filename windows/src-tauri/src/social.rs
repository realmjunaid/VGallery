//! Video and audio from social sites, through yt-dlp, ffmpeg and Deno.
//!
//! The tools are not part of the installer: they are fetched from their official
//! releases on first use and checked against the published SHA-256. yt-dlp is looked
//! up again once a day because these sites change often.
//!
//! yt-dlp is the unpacked build: the single-file exe unpacks itself for seconds at
//! every start. Each build lives in its own folder and `yt-dlp.current` names the one
//! in use, so an update never touches files that are running.

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{mpsc, Mutex, Once};
use std::thread;
use std::time::{Duration, Instant, SystemTime};
use tauri::{AppHandle, Emitter, Manager};
use url::Url;

mod direct;

const HOSTS: [&str; 8] = [
    "youtube.com",
    "youtu.be",
    "facebook.com",
    "fb.watch",
    "tiktok.com",
    "instagram.com",
    "twitter.com",
    "x.com",
];

const YTDLP: &str = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_win.zip";
const YTDLP_SUMS: &str = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/SHA2-256SUMS";
const DENO: &str =
    "https://github.com/denoland/deno/releases/latest/download/deno-x86_64-pc-windows-msvc.zip";
// yt-dlp's own ffmpeg build; the shared variant is half the size of the static one.
const FFMPEG_DIR: &str = "https://github.com/yt-dlp/FFmpeg-Builds/releases/latest/download";
const FFMPEG: &str = "ffmpeg-master-latest-win64-gpl-shared.zip";

/// The scheme the in-page button navigates to; the browser cancels it and opens the menu.
pub const SCHEME: &str = "vgallery-social";

/// Shows a Download button under the playing video on social sites.
pub const BUTTON_SCRIPT: &str = r##"
(() => {
  if (window.top !== window || window.__vgSocial) return;
  window.__vgSocial = true;
  const sites = ["youtube.com", "youtu.be", "facebook.com", "fb.watch", "tiktok.com", "instagram.com", "twitter.com", "x.com"];
  const host = location.hostname.toLowerCase();
  if (!sites.some((s) => host === s || host.endsWith("." + s))) return;
  let button = null;

  function video() {
    let best = null;
    let score = 0;
    for (const v of document.querySelectorAll("video")) {
      const r = v.getBoundingClientRect();
      if (r.width < 200 || r.height < 120 || r.bottom < 60 || r.top > innerHeight - 60) continue;
      const s = r.width * r.height * (v.paused ? 1 : 4);
      if (s > score) { best = v; score = s; }
    }
    return best;
  }

  // Built node by node: YouTube's Trusted Types forbids innerHTML.
  function create() {
    const b = document.createElement("button");
    b.type = "button";
    b.title = "Download this video or its audio";
    b.style.cssText = "position:fixed;z-index:2147483647;display:flex;align-items:center;gap:8px;height:38px;padding:0 18px 0 14px;margin:0;border:1px solid rgba(255,255,255,.14);border-radius:10px;background:linear-gradient(180deg,#2b2b31,#121216);color:#fff;font:600 13px/1 system-ui,'Segoe UI',sans-serif;letter-spacing:.2px;cursor:pointer;box-shadow:0 8px 24px rgba(0,0,0,.45),inset 0 1px 0 rgba(255,255,255,.09);transition:transform .15s ease,box-shadow .15s ease,border-color .15s ease";

    const ns = "http://www.w3.org/2000/svg";
    const badge = document.createElement("span");
    badge.style.cssText = "display:grid;place-items:center;width:22px;height:22px;border-radius:7px;background:linear-gradient(135deg,#34d399,#0ea968);flex:none";
    const svg = document.createElementNS(ns, "svg");
    for (const [key, value] of [["viewBox", "0 0 24 24"], ["width", "14"], ["height", "14"], ["fill", "none"], ["stroke", "#04130c"], ["stroke-width", "2.6"], ["stroke-linecap", "round"], ["stroke-linejoin", "round"]]) svg.setAttribute(key, value);
    const path = document.createElementNS(ns, "path");
    path.setAttribute("d", "M12 4v11M7 11l5 5 5-5M5 20h14");
    svg.appendChild(path);
    badge.appendChild(svg);
    const label = document.createElement("span");
    label.textContent = "Download";
    b.append(badge, label);

    const lift = (on) => {
      b.style.transform = on ? "translateY(-1px)" : "none";
      b.style.borderColor = on ? "rgba(52,211,153,.65)" : "rgba(255,255,255,.14)";
      b.style.boxShadow = on
        ? "0 12px 30px rgba(0,0,0,.5),0 0 0 3px rgba(52,211,153,.18)"
        : "0 8px 24px rgba(0,0,0,.45),inset 0 1px 0 rgba(255,255,255,.09)";
    };
    b.addEventListener("mouseenter", () => lift(true));
    b.addEventListener("mouseleave", () => lift(false));
    b.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      location.href = "vgallery-social:download";
    }, true);
    return b;
  }

  function place() {
    const v = document.fullscreenElement ? null : video();
    if (!v) { if (button) button.style.display = "none"; return; }
    if (!button) {
      button = create();
    }
    if (!button.isConnected) document.documentElement.appendChild(button);
    const r = v.getBoundingClientRect();
    button.style.display = "flex";
    button.style.top = Math.max(8, Math.min(r.bottom + 8, innerHeight - 50)) + "px";
    button.style.left = Math.max(8, Math.min(r.right, innerWidth) - button.offsetWidth) + "px";
  }

  setInterval(place, 600);
  addEventListener("scroll", place, { passive: true, capture: true });
})();
"##;

pub fn is_social_url(raw: &str) -> bool {
    let Ok(url) = Url::parse(raw.trim()) else {
        return false;
    };
    if url.scheme() != "http" && url.scheme() != "https" {
        return false;
    }
    let host = url.host_str().unwrap_or("").to_ascii_lowercase();
    HOSTS
        .iter()
        .any(|site| host == *site || host.ends_with(&format!(".{site}")))
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SocialOption {
    pub label: String,
    pub format: String,
    pub is_audio: bool,
    pub size_bytes: u64,
}

#[derive(Serialize)]
pub struct SocialVideo {
    pub title: String,
    pub thumbnail: String,
    pub uploader: String,
    /// Seconds; 0 when the site does not say.
    pub duration: u64,
    pub options: Vec<SocialOption>,
}

// --- tools ---------------------------------------------------------------

#[derive(Clone, Copy)]
enum Tool {
    YtDlp,
    Deno,
    Ffmpeg,
}

/// One install at a time per tool, so a reading need not wait for ffmpeg.
static INSTALL: [Mutex<()>; 3] = [Mutex::new(()), Mutex::new(()), Mutex::new(())];
/// Bytes done and expected per tool; they arrive together and are shown as one number.
static FETCHED: Mutex<[(u64, u64); 3]> = Mutex::new([(0, 0); 3]);

fn tools_dir(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app
        .path()
        .app_local_data_dir()
        .map_err(|e| e.to_string())?
        .join("tools");
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

fn http_text(url: &str) -> Result<String, String> {
    ureq_agent()?
        .get(url)
        .call()
        .map_err(|e| format!("Could not reach the download tools: {e}"))?
        .into_string()
        .map_err(|e| e.to_string())
}

fn ureq_agent() -> Result<ureq::Agent, String> {
    let tls = ureq::native_tls::TlsConnector::new().map_err(|e| e.to_string())?;
    Ok(ureq::AgentBuilder::new()
        .tls_connector(std::sync::Arc::new(tls))
        .timeout_connect(Duration::from_secs(20))
        .timeout_read(Duration::from_secs(60))
        .build())
}

/// The first 64-digit hex run on a line that mentions `name` (any line when empty).
fn find_sha256(text: &str, name: &str) -> Option<String> {
    text.lines()
        .filter(|line| name.is_empty() || line.split_whitespace().any(|word| word == name))
        .flat_map(|line| line.split(|c: char| !c.is_ascii_hexdigit()))
        .find(|word| word.len() == 64)
        .map(str::to_ascii_lowercase)
}

fn published_sum(sums_url: &str, name: &str) -> Result<String, String> {
    find_sha256(&http_text(sums_url)?, name)
        .ok_or_else(|| "The download tool has no published checksum.".to_string())
}

fn show_progress(app: &AppHandle, tool: Tool, done: u64, total: u64) {
    let Ok(mut all) = FETCHED.lock() else { return };
    all[tool as usize] = (done, total);
    let (done, total) = all.iter().fold((0, 0), |sum, one| (sum.0 + one.0, sum.1 + one.1));
    let of = match total {
        0 => String::new(),
        t => format!(" of {}", t / 1_000_000),
    };
    let _ = app.emit("vgallery:social-tools", format!("{}{of} MB", done / 1_000_000));
}

/// Downloads `url` to `dest` and keeps it only if it matches the published hash.
/// `show` is empty for the daily update, which nobody is waiting for.
fn fetch_verified(show: Option<(&AppHandle, Tool)>, url: &str, expected: &str, dest: &Path) -> Result<(), String> {
    let response = ureq_agent()?
        .get(url)
        .call()
        .map_err(|e| format!("Could not download the video tools: {e}"))?;
    let part = dest.with_extension("part");
    let total: u64 = response.header("Content-Length").and_then(|v| v.parse().ok()).unwrap_or(0);
    let (mut done, mut shown) = (0u64, u64::MAX);
    let mut reader = response.into_reader();
    let mut file = File::create(&part).map_err(|e| e.to_string())?;
    let mut hash = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = reader.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        hash.update(&buf[..n]);
        file.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        done += n as u64;
        let megabytes = done / 1_000_000;
        if megabytes != shown {
            shown = megabytes;
            if let Some((app, tool)) = show {
                show_progress(app, tool, done, total);
            }
        }
    }
    drop(file);
    let actual: String = hash.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if actual != expected {
        let _ = fs::remove_file(&part);
        return Err("A video tool failed its checksum and was not installed.".into());
    }
    fs::rename(&part, dest).map_err(|e| e.to_string())
}

/// Copies the wanted files out of a zip, wherever they sit inside it, by base name.
fn unzip_where(zip_path: &Path, wanted: impl Fn(&str) -> bool, dir: &Path) -> Result<(), String> {
    let file = File::open(zip_path).map_err(|e| e.to_string())?;
    let mut archive = zip::ZipArchive::new(file).map_err(|e| e.to_string())?;
    for index in 0..archive.len() {
        let mut entry = archive.by_index(index).map_err(|e| e.to_string())?;
        if entry.is_dir() || !wanted(entry.name()) {
            continue;
        }
        let base = entry.name().rsplit('/').next().unwrap_or("").to_string();
        if base.is_empty() || base.contains(['\\', ':']) || base.starts_with('.') {
            continue;
        }
        let part = dir.join(format!("{base}.part"));
        let mut out = File::create(&part).map_err(|e| e.to_string())?;
        std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
        drop(out);
        fs::rename(&part, dir.join(&base)).map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// The checksum of the unpacked yt-dlp build in use.
fn current_hash(dir: &Path) -> Option<String> {
    find_sha256(&fs::read_to_string(dir.join("yt-dlp.current")).ok()?, "")
}

fn build_dir(dir: &Path, hash: &str) -> PathBuf {
    dir.join(format!("yt-dlp-{}", &hash[..12]))
}

fn unpacked_ytdlp(dir: &Path) -> Option<PathBuf> {
    let exe = build_dir(dir, &current_hash(dir)?).join("yt-dlp.exe");
    exe.is_file().then_some(exe)
}

/// The unpacked build, or the single-file exe that older versions installed.
fn ytdlp_exe(dir: &Path) -> PathBuf {
    unpacked_ytdlp(dir).unwrap_or_else(|| dir.join("yt-dlp.exe"))
}

/// Unpacks a checked zip into its own folder and switches to it once `works` agrees.
fn adopt_ytdlp(dir: &Path, zip_path: &Path, hash: &str, works: impl Fn(&Path) -> bool) -> Result<(), String> {
    let build = build_dir(dir, hash);
    if build.exists() {
        fs::remove_dir_all(&build).map_err(|e| e.to_string())?;
    }
    let file = File::open(zip_path).map_err(|e| e.to_string())?;
    let unpacked = zip::ZipArchive::new(file).and_then(|mut archive| archive.extract(&build));
    let _ = fs::remove_file(zip_path);
    if let Err(error) = unpacked {
        let _ = fs::remove_dir_all(&build);
        return Err(error.to_string());
    }
    if !works(&build.join("yt-dlp.exe")) {
        let _ = fs::remove_dir_all(&build);
        return Err("The new yt-dlp did not start.".into());
    }
    let part = dir.join("yt-dlp.current.part");
    fs::write(&part, hash).map_err(|e| e.to_string())?;
    fs::rename(&part, dir.join("yt-dlp.current")).map_err(|e| e.to_string())
}

fn install_ytdlp(show: Option<(&AppHandle, Tool)>, dir: &Path, hash: &str) -> Result<(), String> {
    let zip_path = dir.join("yt-dlp.zip");
    fetch_verified(show, YTDLP, hash, &zip_path)?;
    // Its first start is slow while Windows scans the new files, so do that here.
    adopt_ytdlp(dir, &zip_path, hash, |exe| {
        hidden(exe).arg("--version").output().is_ok_and(|out| out.status.success())
    })?;
    let _ = fs::write(dir.join("yt-dlp.checked"), "");
    Ok(())
}

/// Deletes replaced builds. Only called before this run has started any yt-dlp.
fn remove_old_builds(dir: &Path) {
    let Some(current) = current_hash(dir).filter(|_| unpacked_ytdlp(dir).is_some()) else {
        return;
    };
    let _ = fs::remove_file(dir.join("yt-dlp.exe"));
    let keep = build_dir(dir, &current);
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        let path = entry.path();
        let name = entry.file_name().to_string_lossy().into_owned();
        if !name.starts_with("yt-dlp-") || !path.is_dir() || path == keep {
            continue;
        }
        // Windows refuses to rename a folder in use, so this never deletes half a build.
        let old = dir.join(format!("{name}.old"));
        if fs::rename(&path, &old).is_ok() {
            let _ = fs::remove_dir_all(&old);
        }
    }
}

fn tool_ready(dir: &Path, tool: Tool) -> bool {
    match tool {
        Tool::YtDlp => ytdlp_exe(dir).is_file(),
        Tool::Deno => dir.join("deno.exe").is_file(),
        Tool::Ffmpeg => dir.join("ffmpeg.ok").is_file(),
    }
}

fn install(app: &AppHandle, dir: &Path, tool: Tool) -> Result<(), String> {
    let _one_at_a_time = INSTALL[tool as usize]
        .lock()
        .map_err(|_| "Video tools are busy.".to_string())?;
    if tool_ready(dir, tool) {
        return Ok(());
    }
    let show = Some((app, tool));
    match tool {
        Tool::YtDlp => install_ytdlp(show, dir, &published_sum(YTDLP_SUMS, "yt-dlp_win.zip")?),
        Tool::Deno => {
            let zip_path = dir.join("deno.zip");
            let hash = published_sum(&format!("{DENO}.sha256sum"), "")?;
            fetch_verified(show, DENO, &hash, &zip_path)?;
            unzip_where(&zip_path, |name| name == "deno.exe", dir)?;
            let _ = fs::remove_file(&zip_path);
            Ok(())
        }
        Tool::Ffmpeg => {
            let zip_path = dir.join("ffmpeg.zip");
            let hash = published_sum(&format!("{FFMPEG_DIR}/checksums.sha256"), FFMPEG)?;
            fetch_verified(show, &format!("{FFMPEG_DIR}/{FFMPEG}"), &hash, &zip_path)?;
            unzip_where(&zip_path, |name| name.contains("/bin/") && !name.ends_with("ffplay.exe"), dir)?;
            let _ = fs::remove_file(&zip_path);
            if !dir.join("ffmpeg.exe").is_file() || !dir.join("ffprobe.exe").is_file() {
                return Err("The ffmpeg archive was incomplete.".into());
            }
            // The marker is written last, so a half-extracted set is fetched again.
            fs::write(dir.join("ffmpeg.ok"), "").map_err(|e| e.to_string())
        }
    }
}

/// Installs whichever of `tools` are missing, side by side, and returns their folder.
fn ensure_tools(app: &AppHandle, tools: &[Tool]) -> Result<PathBuf, String> {
    static CLEANED: Once = Once::new();
    let dir = tools_dir(app)?;
    CLEANED.call_once(|| remove_old_builds(&dir));
    thread::scope(|scope| {
        let jobs: Vec<_> = tools
            .iter()
            .filter(|tool| !tool_ready(&dir, **tool))
            .map(|tool| scope.spawn(|| install(app, &dir, *tool)))
            .collect();
        jobs.into_iter()
            .try_for_each(|job| job.join().unwrap_or_else(|_| Err("The video tools could not be installed.".into())))
    })?;
    Ok(dir)
}

/// The daily yt-dlp update, run after an answer so that nobody waits for it. The
/// unpacked build cannot update itself. This also replaces the old single-file exe.
fn update_if_stale(dir: &Path) {
    let Ok(_one_at_a_time) = INSTALL[Tool::YtDlp as usize].try_lock() else {
        return;
    };
    let stamp = dir.join("yt-dlp.checked");
    let stale = fs::metadata(&stamp)
        .and_then(|meta| meta.modified())
        .map(|at| SystemTime::now().duration_since(at).unwrap_or_default())
        .map_or(true, |age| age > Duration::from_secs(24 * 60 * 60));
    if !stale && unpacked_ytdlp(dir).is_some() {
        return;
    }
    // A failure just keeps the current build until tomorrow.
    if let Ok(hash) = published_sum(YTDLP_SUMS, "yt-dlp_win.zip") {
        if unpacked_ytdlp(dir).is_none() || current_hash(dir).as_deref() != Some(hash.as_str()) {
            let _ = install_ytdlp(None, dir, &hash);
        }
    }
    let _ = fs::write(&stamp, "");
}

fn hidden(exe: &Path) -> Command {
    let mut command = Command::new(exe);
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        command.creation_flags(0x0800_0000); // no console window
    }
    command
}

fn ytdlp(dir: &Path) -> Command {
    let mut command = hidden(&ytdlp_exe(dir));
    command
        .args(["--ignore-config", "--no-playlist", "--no-warnings", "--encoding", "utf-8"])
        .arg("--js-runtimes")
        .arg(format!("deno:{}", dir.join("deno.exe").display()))
        .arg("--ffmpeg-location")
        .arg(dir);
    command
}

fn friendly_error(stderr: &str) -> String {
    let line = stderr
        .lines()
        .rev()
        .find(|line| line.starts_with("ERROR:"))
        .map(|line| line.trim_start_matches("ERROR:").trim())
        .unwrap_or("The video could not be read.");
    let lower = line.to_ascii_lowercase();
    if lower.contains("not a bot") {
        // It says "sign in" too, but it passes by itself.
        "YouTube is limiting requests right now. Wait a minute, then try again.".into()
    } else if lower.contains("sign in") || lower.contains("login required") || lower.contains("log in") {
        "This site asks you to sign in for this video, so it can't be downloaded.".into()
    } else {
        line.chars().take(200).collect()
    }
}

// --- saved readings ------------------------------------------------------
//
// What yt-dlp read for the quality list is kept, so that the download need not read
// the page again. The media links inside expire after some hours.

const READING_AGE: Duration = Duration::from_secs(2 * 60 * 60);
const READING_COUNT: usize = 20;
/// Waiting for a running reading always beats starting another, unless it hangs. Right
/// after the first install one can take over a minute.
const READING_WAIT: Duration = Duration::from_secs(180);

/// Videos being read right now.
static READING: Mutex<Vec<String>> = Mutex::new(Vec::new());

struct ReadingNow(String);

impl ReadingNow {
    fn start(key: &str) -> Self {
        if let Ok(mut keys) = READING.lock() {
            keys.push(key.to_string());
        }
        Self(key.to_string())
    }

    fn any(key: &str) -> bool {
        READING.lock().is_ok_and(|keys| keys.iter().any(|one| one == key))
    }
}

impl Drop for ReadingNow {
    fn drop(&mut self) {
        if let Ok(mut keys) = READING.lock() {
            if let Some(at) = keys.iter().position(|one| *one == self.0) {
                keys.swap_remove(at);
            }
        }
    }
}

fn youtube_id(raw: &str) -> Option<String> {
    let url = Url::parse(raw.trim()).ok()?;
    let host = url.host_str()?.to_ascii_lowercase();
    let mut path = url.path_segments()?;
    let id = if host == "youtu.be" {
        path.next()?.to_string()
    } else if host == "youtube.com" || host.ends_with(".youtube.com") {
        match path.next()? {
            "watch" => url.query_pairs().find(|(key, _)| key == "v")?.1.into_owned(),
            "shorts" | "live" | "embed" => path.next()?.to_string(),
            _ => return None,
        }
    } else {
        return None;
    };
    let valid = id.len() == 11 && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_');
    valid.then_some(id)
}

/// The same YouTube video has many addresses (time, playlist, short link).
fn video_key(url: &str) -> String {
    youtube_id(url).map_or_else(|| url.trim().to_string(), |id| format!("youtube:{id}"))
}

fn readings_dir(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app.path().app_cache_dir().map_err(|e| e.to_string())?.join("video-readings");
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

fn reading_path(dir: &Path, key: &str) -> PathBuf {
    // "2": readings made before the download's file name was part of them are not used.
    let hash: String = Sha256::digest(format!("2 {key}").as_bytes()).iter().map(|b| format!("{b:02x}")).collect();
    dir.join(format!("{hash}.json"))
}

fn file_age(path: &Path) -> Option<Duration> {
    let at = fs::metadata(path).and_then(|meta| meta.modified()).ok()?;
    Some(SystemTime::now().duration_since(at).unwrap_or_default())
}

fn fresh_reading(dir: &Path, key: &str) -> Option<PathBuf> {
    let path = reading_path(dir, key);
    file_age(&path).filter(|age| *age < READING_AGE).map(|_| path)
}

/// Keeps one video's reading. A post with several videos cannot be loaded back, so of
/// that only the fact is kept, which saves the download from reading it once more.
fn save_reading(dir: &Path, key: &str, info: &serde_json::Value, json: &[u8]) {
    let single = matches!(info["_type"].as_str(), None | Some("video"));
    let usable = single && info["formats"].as_array().is_some_and(|formats| !formats.is_empty());
    let json = if usable { json } else { b"{}" };
    let path = reading_path(dir, key);
    let part = path.with_extension("part");
    if fs::write(&part, json).is_ok() {
        let _ = fs::rename(&part, &path);
    }
    let mut files: Vec<(Duration, PathBuf)> = fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|entry| Some((file_age(&entry.path())?, entry.path())))
        .collect();
    files.sort();
    for (index, (age, old)) in files.iter().enumerate() {
        if index >= READING_COUNT || *age >= READING_AGE {
            let _ = fs::remove_file(old);
        }
    }
}

// --- inspect -------------------------------------------------------------

fn options_from(info: &serde_json::Value) -> Vec<SocialOption> {
    let formats = info["formats"].as_array().cloned().unwrap_or_default();
    // Exactly what the download will take, so the size shown is the size that arrives.
    let size = |choice: &str| {
        let sizes: Vec<u64> = direct::pick(&formats, choice)
            .into_iter()
            .flatten()
            .map(direct::size_of)
            .collect();
        if sizes.contains(&0) { 0 } else { sizes.iter().sum() }
    };
    // yt-dlp's "res" is the shorter side, so vertical videos get the usual labels too.
    let res = |f: &serde_json::Value| match (f["width"].as_u64(), f["height"].as_u64()) {
        (Some(w), Some(h)) => Some(w.min(h)),
        (_, h) => h,
    };

    let mut heights: Vec<u64> = formats
        .iter()
        .filter(|f| f["vcodec"].as_str() != Some("none"))
        .filter_map(res)
        .filter(|h| *h >= 100)
        .collect();
    heights.sort_unstable_by(|a, b| b.cmp(a));
    heights.dedup();

    let mut options: Vec<SocialOption> = heights
        .iter()
        .map(|height| {
            let format = format!("v:{height}");
            SocialOption {
                label: format!("{height}p"),
                size_bytes: size(&format),
                format,
                is_audio: false,
            }
        })
        .collect();
    if options.is_empty() {
        options.push(SocialOption {
            label: "Best quality".into(),
            format: "v:best".into(),
            is_audio: false,
            size_bytes: 0,
        });
    }
    for (label, format) in [("Audio (M4A)", "a:m4a"), ("Audio (MP3)", "a:mp3")] {
        options.push(SocialOption {
            label: label.into(),
            format: format.into(),
            is_audio: true,
            size_bytes: size(format),
        });
    }
    options
}

fn short_text(text: &str) -> String {
    text.chars().filter(|c| !c.is_control()).take(150).collect()
}

#[derive(Deserialize)]
struct PageFormat {
    mime: String,
    width: u64,
    height: u64,
    fps: u64,
    bitrate: u64,
    size: u64,
}

#[derive(Deserialize)]
struct PageVideo {
    id: String,
    title: String,
    author: String,
    seconds: u64,
    formats: Vec<PageFormat>,
}

/// Turns what a YouTube page says about its own player into choices. The page is not
/// trusted: only typed, bounded values for the video in the address get through.
fn video_from_page(url: &str, page: serde_json::Value) -> Result<SocialVideo, String> {
    let page: PageVideo =
        serde_json::from_value(page).map_err(|_| "The page gave no video details.".to_string())?;
    if youtube_id(url).as_deref() != Some(page.id.as_str()) {
        return Err("The page is playing another video.".into());
    }
    // In yt-dlp's own shape, so both lists follow the same rules.
    let mut listed: Vec<&PageFormat> = page.formats.iter().take(200).collect();
    listed.sort_by_key(|f| f.bitrate);
    let formats: Vec<serde_json::Value> = listed
        .into_iter()
        .filter_map(|f| {
            let video = f.mime.starts_with("video/") && (100..=20_000).contains(&f.width.min(f.height));
            let audio = f.mime.starts_with("audio/");
            (video || audio).then(|| {
                serde_json::json!({
                    "vcodec": if video { "page" } else { "none" },
                    "acodec": if audio { "page" } else { "none" },
                    "width": video.then_some(f.width),
                    "height": video.then_some(f.height),
                    "fps": video.then_some(f.fps.min(1000)),
                    "tbr": f.bitrate,
                    "protocol": "https",
                    "filesize": (1..1 << 42).contains(&f.size).then_some(f.size),
                })
            })
        })
        .collect();
    if !formats.iter().any(|f| f["vcodec"] == "page") {
        return Err("The page gave no video qualities.".into());
    }
    Ok(SocialVideo {
        title: short_text(&page.title),
        thumbnail: format!("https://i.ytimg.com/vi/{}/mqdefault.jpg", page.id),
        uploader: short_text(&page.author),
        duration: page.seconds.min(10_000_000),
        options: options_from(&serde_json::json!({ "formats": formats })),
    })
}

#[tauri::command]
pub async fn social_from_page(url: String, page: serde_json::Value) -> Result<SocialVideo, String> {
    video_from_page(&url, page)
}

/// Asks yt-dlp about a video; returns its JSON parsed and as written.
fn read_info(
    dir: &Path,
    url: &str,
    stopped: &impl Fn() -> Option<&'static str>,
) -> Result<(serde_json::Value, Vec<u8>), String> {
    let mut json = String::new();
    let mut command = ytdlp(dir);
    // The template puts the file name of the download into the answer.
    command.args(["--windows-filenames", "-o", FILE_NAME, "-J", "--"]).arg(url.trim());
    watch(&mut command, stopped, |line| json.push_str(&line))?;
    let info = serde_json::from_str(&json).map_err(|_| "The video details could not be read.".to_string())?;
    Ok((info, json.into_bytes()))
}

/// `prefetch` is a reading ahead of the user; it gives way to a newer one.
#[tauri::command]
pub async fn social_inspect(app: AppHandle, url: String, prefetch: Option<bool>) -> Result<SocialVideo, String> {
    static LATEST: AtomicU64 = AtomicU64::new(0);
    if !is_social_url(&url) {
        return Err("This page is not a supported video site.".into());
    }
    let turn = LATEST.fetch_add(1, Ordering::Relaxed) + 1;
    let key = video_key(&url);
    let reading = ReadingNow::start(&key);
    tauri::async_runtime::spawn_blocking(move || {
        let _reading = reading;
        const NEEDED: [Tool; 2] = [Tool::YtDlp, Tool::Deno];
        let dir = tools_dir(&app)?;
        if !tool_ready(&dir, Tool::Ffmpeg) {
            // Only the download needs it, so have it ready by then.
            let app = app.clone();
            thread::spawn(move || ensure_tools(&app, &[Tool::Ffmpeg]));
        }
        let first_time = NEEDED.iter().any(|tool| !tool_ready(&dir, *tool));
        ensure_tools(&app, &NEEDED)?;
        if first_time {
            let _ = app.emit("vgallery:social-tools", "Reading the video\u{2026}");
        }
        // The pages opened during a long install must not all be read at once after it.
        if prefetch == Some(true) && LATEST.load(Ordering::Relaxed) != turn {
            return Err("Another video was opened.".into());
        }
        let (info, json) = read_info(&dir, &url, &|| None)?;
        if let Ok(readings) = readings_dir(&app) {
            save_reading(&readings, &key, &info, &json);
        }
        thread::spawn(move || update_if_stale(&dir));
        Ok(SocialVideo {
            title: info["title"].as_str().unwrap_or("video").chars().take(150).collect(),
            thumbnail: info["thumbnail"].as_str().unwrap_or("").to_string(),
            uploader: info["uploader"].as_str().unwrap_or("").to_string(),
            duration: info["duration"].as_f64().unwrap_or(0.0) as u64,
            options: options_from(&info),
        })
    })
    .await
    .map_err(|e| e.to_string())?
}

// --- download ------------------------------------------------------------

const FILE_NAME: &str = "%(title).120B [%(id)s].%(ext)s";

/// The user's own stop, as opposed to something that went wrong.
fn is_stop(reason: &str) -> bool {
    reason == "paused" || reason == "cancelled"
}

fn format_args(format: &str) -> Result<Vec<String>, String> {
    let owned = |items: &[&str]| items.iter().map(|s| s.to_string()).collect::<Vec<_>>();
    if let Some(kind) = format.strip_prefix("a:") {
        return match kind {
            "m4a" | "mp3" => Ok(owned(&["-f", "ba/b", "-x", "--audio-format", kind])),
            _ => Err("Unknown audio format.".into()),
        };
    }
    let resolution = format.strip_prefix("v:").ok_or("Unknown video format.")?;
    let sort = match resolution {
        "best" => "lang,res,fps,proto,vbr,abr".to_string(),
        _ => {
            let height: u32 = resolution.parse().map_err(|_| "Unknown video format.")?;
            format!("lang,res:{height},fps,proto,vbr,abr")
        }
    };
    Ok(owned(&["-f", "bv*+ba/b", "-S", &sort, "--merge-output-format", "mp4"]))
}

fn work_dir(app: &AppHandle, id: &str) -> Result<PathBuf, String> {
    let safe: String = id.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-').collect();
    Ok(tools_dir(app)?.join("work").join(safe))
}

/// Deletes the half-finished files of a cancelled or removed download.
pub fn discard(app: &AppHandle, id: &str) {
    if let Ok(dir) = work_dir(app, id) {
        let _ = fs::remove_dir_all(dir);
    }
}

fn finished_file(dir: &Path) -> Option<PathBuf> {
    fs::read_dir(dir)
        .ok()?
        .filter_map(|entry| entry.ok())
        .filter(|entry| {
            let name = entry.file_name().to_string_lossy().to_ascii_lowercase();
            entry.path().is_file() && !name.ends_with(".part") && !name.ends_with(".ytdl")
        })
        .max_by_key(|entry| entry.metadata().map(|m| m.len()).unwrap_or(0))
        .map(|entry| entry.path())
}

/// Runs one download into its own work folder and returns the finished file.
/// `stopped` returns the reason ("paused" / "cancelled") once the user stops it.
pub fn run(
    app: &AppHandle,
    id: &str,
    url: &str,
    format: &str,
    stopped: impl Fn() -> Option<&'static str>,
    mut progress: impl FnMut(u64, i64, u64),
) -> Result<PathBuf, String> {
    if !is_social_url(url) {
        return Err("This page is not a supported video site.".into());
    }
    format_args(format)?;
    let tools = ensure_tools(app, &[Tool::YtDlp, Tool::Deno, Tool::Ffmpeg])?;
    // The quality list is often still being read; its answer saves reading the page twice.
    let key = video_key(url);
    let waiting = Instant::now();
    loop {
        if let Some(reason) = stopped() {
            return Err(reason.into());
        }
        if !ReadingNow::any(&key) || waiting.elapsed() > READING_WAIT {
            break;
        }
        thread::sleep(Duration::from_millis(100));
    }
    let work = work_dir(app, id)?;
    fs::create_dir_all(&work).map_err(|e| e.to_string())?;
    let readings = readings_dir(app)?;
    let result = get(&tools, &readings, &work, url, format, &stopped, &mut progress);
    if result.as_ref().is_err_and(|reason| reason == "cancelled") {
        let _ = fs::remove_dir_all(&work);
    }
    result
}

/// Gets the file into `work`: straight from the links of a reading, or else with yt-dlp.
fn get(
    tools: &Path,
    readings: &Path,
    work: &Path,
    url: &str,
    format: &str,
    stopped: &impl Fn() -> Option<&'static str>,
    progress: &mut impl FnMut(u64, i64, u64),
) -> Result<PathBuf, String> {
    let args = format_args(format)?;
    let key = video_key(url);
    for again in [false, true] {
        if fresh_reading(readings, &key).is_none() {
            // yt-dlp would read the page now anyway; this way its links are kept.
            let _reading = ReadingNow::start(&key);
            let (info, json) = read_info(tools, url, stopped)?;
            save_reading(readings, &key, &info, &json);
        }
        let Some(saved) = fresh_reading(readings, &key) else {
            break;
        };
        let info: serde_json::Value = fs::read(&saved).ok().and_then(|json| serde_json::from_slice(&json).ok()).unwrap_or_default();
        if info["formats"].is_null() {
            break;
        }
        let Some(plan) = direct::plan(&info, format) else {
            // Streams in many pieces and other special cases are yt-dlp's work.
            match fetch(tools, work, &args, Source::Saved(&saved), stopped, progress) {
                Err(reason) if !is_stop(&reason) => {}
                result => return result,
            }
            let _ = fs::remove_file(&saved);
            break;
        };
        match direct::run(&plan, || hidden(&tools.join("ffmpeg.exe")), work, stopped, progress) {
            Ok(file) => return Ok(file),
            Err(failed) if is_stop(&failed.reason) => return Err(failed.reason),
            Err(failed) => {
                // Its links can have expired. New ones carry on where these stopped.
                let _ = fs::remove_file(&saved);
                if again || !failed.moved {
                    break;
                }
            }
        }
    }
    let _ = fs::remove_dir_all(direct::folder(work));
    fetch(tools, work, &args, Source::Page(url), stopped, progress)
}

enum Source<'a> {
    Saved(&'a Path),
    Page(&'a str),
}

/// One yt-dlp run into `work`.
fn fetch(
    tools: &Path,
    work: &Path,
    args: &[String],
    source: Source,
    stopped: &impl Fn() -> Option<&'static str>,
    progress: &mut impl FnMut(u64, i64, u64),
) -> Result<PathBuf, String> {
    let mut command = ytdlp(tools);
    command
        .args(args)
        .args(["--newline", "--progress", "--windows-filenames", "--progress-template"])
        .arg("download:VG %(progress.downloaded_bytes)s %(progress.total_bytes,progress.total_bytes_estimate)s %(progress.speed)s")
        .arg("-o")
        .arg(work.join(FILE_NAME));
    match source {
        Source::Saved(json) => command.arg("--load-info-json").arg(json),
        Source::Page(url) => command.arg("--").arg(url),
    };
    // Video and audio arrive one after the other; report them as one download.
    let (mut finished, mut last_done, mut last_total) = (0u64, 0u64, 0i64);
    watch(&mut command, stopped, |line| {
        if let Some((done, total, speed)) = parse_progress(&line) {
            if done < last_done {
                finished += last_total.max(0) as u64;
            }
            (last_done, last_total) = (done, total);
            let whole = if total > 0 { total + finished as i64 } else { total };
            progress(done + finished, whole, speed);
        }
    })?;
    finished_file(work).ok_or_else(|| "yt-dlp finished without a file.".into())
}

/// Runs a tool to its end, handing over each line it prints. The user can stop it.
fn watch(
    command: &mut Command,
    stopped: &impl Fn() -> Option<&'static str>,
    mut on_line: impl FnMut(String),
) -> Result<(), String> {
    let mut child = command
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("Could not start the video tool: {e}"))?;

    let stdout = child.stdout.take().ok_or("yt-dlp gave no output.")?;
    let mut stderr = child.stderr.take().ok_or("yt-dlp gave no output.")?;
    let (lines, received) = mpsc::channel::<String>();
    thread::spawn(move || {
        for line in BufReader::new(stdout).split(b'\n').map_while(Result::ok) {
            if lines.send(String::from_utf8_lossy(&line).into_owned()).is_err() {
                break;
            }
        }
    });
    let errors = thread::spawn(move || {
        let mut bytes = Vec::new();
        let _ = stderr.read_to_end(&mut bytes);
        String::from_utf8_lossy(&bytes).into_owned()
    });

    loop {
        if let Some(reason) = stopped() {
            // /T also ends the ffmpeg that yt-dlp started.
            let _ = hidden(Path::new("taskkill"))
                .args(["/T", "/F", "/PID", &child.id().to_string()])
                .output();
            let _ = child.wait();
            return Err(reason.into());
        }
        match received.recv_timeout(Duration::from_millis(250)) {
            Ok(line) => on_line(line),
            Err(mpsc::RecvTimeoutError::Timeout) => {}
            Err(mpsc::RecvTimeoutError::Disconnected) => break,
        }
    }

    let status = child.wait().map_err(|e| e.to_string())?;
    if !status.success() {
        return Err(friendly_error(&errors.join().unwrap_or_default()));
    }
    Ok(())
}

fn parse_progress(line: &str) -> Option<(u64, i64, u64)> {
    let mut words = line.trim().strip_prefix("VG ")?.split_whitespace();
    let number = |word: Option<&str>| word.and_then(|w| w.parse::<f64>().ok());
    let done = number(words.next())? as u64;
    let total = number(words.next()).map_or(-1, |v| v as i64);
    let speed = number(words.next()).unwrap_or(0.0) as u64;
    Some((done, total, speed))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_social_hosts_match() {
        assert!(is_social_url("https://m.youtube.com/watch?v=x"));
        assert!(is_social_url("https://x.com/a/status/1"));
        assert!(!is_social_url("https://netflix.com/title/1"));
        assert!(!is_social_url("https://youtube.com.evil.test/"));
        assert!(!is_social_url("file:///c:/a.mp4"));
    }

    #[test]
    fn formats_are_validated() {
        assert!(format_args("v:720").unwrap().contains(&"lang,res:720,fps,proto,vbr,abr".to_string()));
        assert!(format_args("a:mp3").unwrap().contains(&"mp3".to_string()));
        assert!(format_args("v:--exec").is_err());
        assert!(format_args("a:wav").is_err());
    }

    #[test]
    fn a_robot_check_is_not_called_a_sign_in() {
        let said = friendly_error("ERROR: [youtube] x: Sign in to confirm you\u{2019}re not a bot. Use --cookies");
        assert!(said.contains("Wait a minute"));
        assert!(friendly_error("ERROR: [youtube] x: Sign in to confirm your age").contains("asks you to sign in"));
    }

    #[test]
    fn progress_and_checksums_parse() {
        assert_eq!(parse_progress("VG 10 100.5 NA"), Some((10, 100, 0)));
        assert_eq!(parse_progress("VG 10 NA 5.9"), Some((10, -1, 5)));
        assert_eq!(parse_progress("[Merger] x"), None);
        let hash = "a".repeat(64);
        let sums = format!("{}  yt-dlp\n{hash}  yt-dlp.exe\n", "b".repeat(64));
        assert_eq!(find_sha256(&sums, "yt-dlp.exe"), Some(hash.clone()));
        assert_eq!(find_sha256(&format!("Hash : {}", hash.to_uppercase()), ""), Some(hash));
    }

    #[test]
    fn options_list_heights_then_audio() {
        let info = serde_json::json!({ "formats": [
            { "vcodec": "avc1", "acodec": "none", "height": 720, "filesize": 100 },
            { "vcodec": "avc1", "acodec": "none", "height": 360, "filesize": 40 },
            { "vcodec": "none", "acodec": "mp4a", "filesize": 10 },
        ]});
        let options = options_from(&info);
        let labels: Vec<&str> = options.iter().map(|o| o.label.as_str()).collect();
        assert_eq!(labels, ["720p", "360p", "Audio (M4A)", "Audio (MP3)"]);
        assert_eq!(options[0].size_bytes, 110);
    }

    fn temp(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("vgallery-social-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn fake_zip(path: &Path) {
        let mut zip = zip::ZipWriter::new(File::create(path).unwrap());
        let options = zip::write::SimpleFileOptions::default();
        for name in ["yt-dlp.exe", "_internal/python.dll"] {
            zip.start_file(name, options).unwrap();
            zip.write_all(b"x").unwrap();
        }
        zip.finish().unwrap();
    }

    #[test]
    fn a_new_build_replaces_the_old_ones_only_when_it_works() {
        let dir = temp("build");
        let (first, second) = ("a".repeat(64), "b".repeat(64));
        let zip_path = dir.join("yt-dlp.zip");
        // An older install has just the single-file exe.
        fs::write(dir.join("yt-dlp.exe"), "old").unwrap();
        remove_old_builds(&dir);
        assert!(tool_ready(&dir, Tool::YtDlp));
        assert_eq!(ytdlp_exe(&dir), dir.join("yt-dlp.exe"));

        fake_zip(&zip_path);
        assert!(adopt_ytdlp(&dir, &zip_path, &first, |_| false).is_err());
        assert_eq!(ytdlp_exe(&dir), dir.join("yt-dlp.exe"));

        fake_zip(&zip_path);
        adopt_ytdlp(&dir, &zip_path, &first, |exe| exe.is_file()).unwrap();
        assert_eq!(current_hash(&dir), Some(first.clone()));
        assert!(build_dir(&dir, &first).join("_internal/python.dll").is_file());

        // The replaced build stays until the next run, as it can still be downloading.
        fake_zip(&zip_path);
        adopt_ytdlp(&dir, &zip_path, &second, |_| true).unwrap();
        assert_eq!(ytdlp_exe(&dir), build_dir(&dir, &second).join("yt-dlp.exe"));
        assert!(build_dir(&dir, &first).is_dir());
        remove_old_builds(&dir);
        assert!(!build_dir(&dir, &first).exists() && !dir.join("yt-dlp.exe").exists());
        assert!(ytdlp_exe(&dir).is_file());

        // A broken zip leaves the build in use alone.
        fs::write(&zip_path, "not a zip").unwrap();
        assert!(adopt_ytdlp(&dir, &zip_path, &first, |_| true).is_err());
        assert_eq!(current_hash(&dir), Some(second));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn readings_are_shared_by_video_and_bounded() {
        let key = video_key("https://www.youtube.com/watch?v=aqz-KE-bpKQ&t=9s&list=PL1");
        assert_eq!(key, "youtube:aqz-KE-bpKQ");
        assert_eq!(video_key("https://youtu.be/aqz-KE-bpKQ?si=1"), key);
        assert_eq!(video_key("https://m.youtube.com/shorts/aqz-KE-bpKQ"), key);
        assert_eq!(video_key("https://x.com/a/status/1"), "https://x.com/a/status/1");
        assert_eq!(youtube_id("https://youtube.com.evil.test/watch?v=aqz-KE-bpKQ"), None);

        let dir = temp("readings");
        let info = serde_json::json!({ "_type": "video", "formats": [{}] });
        save_reading(&dir, "post", &serde_json::json!({ "_type": "playlist", "formats": [{}] }), b"[1]");
        assert_eq!(fs::read(fresh_reading(&dir, "post").unwrap()).unwrap(), b"{}");
        for index in 0..READING_COUNT + 5 {
            save_reading(&dir, &format!("video {index}"), &info, b"{}");
        }
        assert_eq!(fs::read_dir(&dir).unwrap().count(), READING_COUNT);

        save_reading(&dir, &key, &info, b"{}");
        let saved = fresh_reading(&dir, &key).unwrap();
        let old = SystemTime::now() - READING_AGE - Duration::from_secs(1);
        File::options().write(true).open(&saved).unwrap().set_modified(old).unwrap();
        assert_eq!(fresh_reading(&dir, &key), None);
        save_reading(&dir, "newer", &info, b"{}");
        assert!(!saved.exists());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn a_running_reading_is_seen_until_it_ends() {
        let first = ReadingNow::start("test:one");
        let second = ReadingNow::start("test:one");
        drop(first);
        assert!(ReadingNow::any("test:one") && !ReadingNow::any("test:two"));
        drop(second);
        assert!(!ReadingNow::any("test:one"));
    }

    #[test]
    fn page_details_are_checked() {
        let url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ";
        let format = |mime: &str, width: u64, height: u64, size: u64| {
            serde_json::json!({ "mime": mime, "width": width, "height": height, "fps": 30, "bitrate": 1, "size": size })
        };
        let page = |id: &str, formats: Vec<serde_json::Value>| {
            serde_json::json!({ "id": id, "title": "A\n".repeat(500), "author": "b", "seconds": 61, "formats": formats })
        };
        let good = vec![
            format("video/webm", 1080, 1920, 100),
            format("video/mp4", 640, 360, 0),
            format("video/mp4", 999_999, 999_999, 5),
            format("audio/mp4", 0, 0, 10),
            format("text/html", 640, 480, 7),
        ];
        let video = video_from_page(url, page("aqz-KE-bpKQ", good.clone())).unwrap();
        let options: Vec<_> = video.options.iter().map(|o| (o.label.as_str(), o.size_bytes)).collect();
        assert_eq!(options, [("1080p", 110), ("360p", 0), ("Audio (M4A)", 10), ("Audio (MP3)", 10)]);
        assert_eq!(video.title, "A".repeat(150));
        assert!(video_from_page(url, page("xxxxxxxxxxx", good)).is_err());
        assert!(video_from_page(url, page("aqz-KE-bpKQ", vec![format("audio/mp4", 0, 0, 1)])).is_err());
        assert!(video_from_page(url, page("aqz-KE-bpKQ", vec![serde_json::json!({ "mime": 5 })])).is_err());
    }

    /// An older install moves to the unpacked build, from the real release.
    #[test]
    #[ignore = "needs the network"]
    fn real_update() {
        let dir = temp("update");
        fs::write(dir.join("yt-dlp.exe"), "old").unwrap();
        update_if_stale(&dir);
        let exe = unpacked_ytdlp(&dir).expect("the unpacked build");
        println!("installed {}", exe.display());
        assert!(!dir.join("yt-dlp.zip").exists() && dir.join("yt-dlp.checked").exists());
        let _ = fs::remove_dir_all(&dir);
    }

    /// Links that no longer work must still end in the whole file, by way of yt-dlp.
    #[test]
    #[ignore = "needs the network and the video tools"]
    fn real_fallback() {
        let tools = PathBuf::from(std::env::var("VG_TOOLS").unwrap());
        let (readings, work) = (temp("fallback-readings"), temp("fallback"));
        let url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ";
        let (mut info, _) = read_info(&tools, url, &|| None).unwrap();
        for format in info["formats"].as_array_mut().unwrap() {
            let broken = format["url"].as_str().unwrap().replace("sig=", "sig=x").replace("expire=1", "expire=2");
            format["url"] = broken.into();
        }
        let plan = direct::plan(&info, "v:144").expect("a plan");
        let failed = direct::run(&plan, || hidden(Path::new("none")), &work, &|| None, &mut |_, _, _| {}).err().unwrap();
        println!("the site said: {}", failed.reason);
        save_reading(&readings, &video_key(url), &info, info.to_string().as_bytes());
        let started = Instant::now();
        let file = get(&tools, &readings, &work, url, "v:144", &|| None, &mut |_, _, _| {}).unwrap();
        println!("fell back in {:.1?}, {} bytes", started.elapsed(), fs::metadata(&file).unwrap().len());
        assert!(!direct::folder(&work).exists());
        // With no reading at all, one is made and its links are used.
        let started = Instant::now();
        let file = get(&tools, &readings, &work, url, "v:144", &|| None, &mut |_, _, _| {}).unwrap();
        println!("no reading: {:.1?}, {} bytes", started.elapsed(), fs::metadata(&file).unwrap().len());
        let _ = (fs::remove_dir_all(&readings), fs::remove_dir_all(&work));
    }

    /// Times the real thing: `VG_TOOLS=<tools folder> cargo test real_download -- --ignored --nocapture`
    #[test]
    #[ignore = "needs the network and the video tools"]
    fn real_download() {
        let tools = PathBuf::from(std::env::var("VG_TOOLS").unwrap());
        let choices = std::env::var("VG_CHOICES").unwrap_or_else(|_| "v:144".into());
        let dir = temp("real");
        let url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ";
        let started = Instant::now();
        let (info, json) = read_info(&tools, url, &|| None).unwrap();
        save_reading(&dir, &video_key(url), &info, &json);
        let saved = fresh_reading(&dir, &video_key(url)).unwrap();
        println!("inspect {:.1?}", started.elapsed());
        for choice in choices.split(',') {
            let args = format_args(choice).unwrap();
            for name in ["direct", "yt-dlp"] {
                let work = dir.join(format!("{name}-{}", choice.replace(':', "")));
                fs::create_dir_all(&work).unwrap();
                let (started, mut first) = (Instant::now(), None);
                let mut progress = |done: u64, _: i64, _: u64| {
                    if done > 0 {
                        first.get_or_insert(started.elapsed());
                    }
                };
                let file = if name == "direct" {
                    let info: serde_json::Value = serde_json::from_slice(&fs::read(&saved).unwrap()).unwrap();
                    let plan = direct::plan(&info, choice).expect("a plan");
                    direct::run(&plan, || hidden(&tools.join("ffmpeg.exe")), &work, &|| None, &mut progress)
                        .map_err(|failed| failed.reason)
                } else {
                    fetch(&tools, &work, &args, Source::Saved(&saved), &|| None, &mut progress)
                }
                .unwrap();
                println!(
                    "{choice} {name}: first bytes {first:.1?}, done {:.1?}, {} bytes, {:?}",
                    started.elapsed(),
                    fs::metadata(&file).unwrap().len(),
                    file.file_name().unwrap()
                );
                if let Ok(keep) = std::env::var("VG_KEEP") {
                    let kept = format!("{name}-{}", choice.replace(':', ""));
                    fs::copy(&file, Path::new(&keep).join(kept).with_extension(file.extension().unwrap())).unwrap();
                }
            }
        }
        let _ = fs::remove_dir_all(&dir);
    }
}
