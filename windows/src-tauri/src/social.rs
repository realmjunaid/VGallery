//! Video and audio from social sites, through yt-dlp, ffmpeg and Deno.
//!
//! The tools are not part of the installer: they are fetched from their official
//! releases on first use, checked against the published SHA-256, and yt-dlp updates
//! itself once a day because these sites change often.

use serde::Serialize;
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{BufRead, BufReader, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::{mpsc, Mutex};
use std::thread;
use std::time::{Duration, SystemTime};
use tauri::{AppHandle, Emitter, Manager};
use url::Url;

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

const YTDLP: &str = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe";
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

static INSTALL: Mutex<()> = Mutex::new(());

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

/// Downloads `url` to `dest` and keeps it only if it matches the published hash.
fn fetch_verified(
    app: &AppHandle,
    tool: &str,
    url: &str,
    sums_url: &str,
    name: &str,
    dest: &Path,
) -> Result<(), String> {
    let expected = find_sha256(&http_text(sums_url)?, name)
        .ok_or_else(|| "The download tool has no published checksum.".to_string())?;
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
            let of = match total {
                0 => String::new(),
                t => format!(" of {}", t / 1_000_000),
            };
            let _ = app.emit("vgallery:social-tools", format!("{tool}: {megabytes}{of} MB"));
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

/// Installs whatever is missing and returns the tools folder.
pub fn ensure_tools(app: &AppHandle) -> Result<PathBuf, String> {
    let _one_at_a_time = INSTALL.lock().map_err(|_| "Video tools are busy.".to_string())?;
    let dir = tools_dir(app)?;
    let stamp = dir.join("yt-dlp.checked");

    if !dir.join("yt-dlp.exe").is_file() {
        fetch_verified(app, "yt-dlp (1 of 3)", YTDLP, YTDLP_SUMS, "yt-dlp.exe", &dir.join("yt-dlp.exe"))?;
        let _ = fs::write(&stamp, "");
    }
    if !dir.join("deno.exe").is_file() {
        let zip_path = dir.join("deno.zip");
        fetch_verified(app, "Deno (2 of 3)", DENO, &format!("{DENO}.sha256sum"), "", &zip_path)?;
        unzip_where(&zip_path, |name| name == "deno.exe", &dir)?;
        let _ = fs::remove_file(&zip_path);
    }
    // The marker is written last, so a half-extracted set is fetched again.
    let ffmpeg_ready = dir.join("ffmpeg.ok");
    if !ffmpeg_ready.is_file() {
        let zip_path = dir.join("ffmpeg.zip");
        let url = format!("{FFMPEG_DIR}/{FFMPEG}");
        fetch_verified(app, "ffmpeg (3 of 3)", &url, &format!("{FFMPEG_DIR}/checksums.sha256"), FFMPEG, &zip_path)?;
        unzip_where(&zip_path, |name| name.contains("/bin/") && !name.ends_with("ffplay.exe"), &dir)?;
        let _ = fs::remove_file(&zip_path);
        if !dir.join("ffmpeg.exe").is_file() || !dir.join("ffprobe.exe").is_file() {
            return Err("The ffmpeg archive was incomplete.".into());
        }
        let _ = fs::write(&ffmpeg_ready, "");
        let _ = app.emit("vgallery:social-tools", "Reading the video\u{2026}");
    }

    Ok(dir)
}

fn tools_present(dir: &Path) -> bool {
    ["yt-dlp.exe", "deno.exe", "ffmpeg.ok"].iter().all(|name| dir.join(name).is_file())
}

/// yt-dlp's daily self-update, run after an answer so that nobody waits for it.
fn update_if_stale(dir: &Path) {
    let stamp = dir.join("yt-dlp.checked");
    let stale = fs::metadata(&stamp)
        .and_then(|meta| meta.modified())
        .map(|at| SystemTime::now().duration_since(at).unwrap_or_default())
        .map_or(true, |age| age > Duration::from_secs(24 * 60 * 60));
    if stale {
        // yt-dlp verifies its own update; a failure just keeps the current build.
        let _ = hidden(&dir.join("yt-dlp.exe")).arg("-U").output();
        let _ = fs::write(&stamp, "");
    }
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
    let mut command = hidden(&dir.join("yt-dlp.exe"));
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
    if lower.contains("sign in") || lower.contains("login required") || lower.contains("log in") {
        "This site asks you to sign in for this video, so it can't be downloaded.".into()
    } else {
        line.chars().take(200).collect()
    }
}

// --- inspect -------------------------------------------------------------

fn options_from(info: &serde_json::Value) -> Vec<SocialOption> {
    let formats = info["formats"].as_array().cloned().unwrap_or_default();
    let size = |f: &serde_json::Value| {
        f["filesize"]
            .as_u64()
            .or_else(|| f["filesize_approx"].as_f64().map(|v| v as u64))
            .unwrap_or(0)
    };
    let has = |f: &serde_json::Value, key: &str| f[key].as_str().is_some_and(|c| c != "none");
    let audio_size = formats
        .iter()
        .filter(|f| has(f, "acodec") && !has(f, "vcodec"))
        .map(size)
        .max()
        .unwrap_or(0);
    // yt-dlp's "res" is the shorter side, so vertical videos get the usual labels too.
    let res = |f: &serde_json::Value| match (f["width"].as_u64(), f["height"].as_u64()) {
        (Some(w), Some(h)) => Some(w.min(h)),
        (_, h) => h,
    };
    let rate = |f: &serde_json::Value, key: &str| f[key].as_f64().unwrap_or(0.0) as u64;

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
            // The same pick as the download: highest frame rate, then bitrate.
            let video = formats
                .iter()
                .filter(|f| f["vcodec"].as_str() != Some("none") && res(f) == Some(*height) && size(f) > 0)
                .max_by_key(|f| (rate(f, "fps"), rate(f, "tbr")));
            let mut bytes = video.map(size).unwrap_or(0);
            if bytes > 0 && video.is_some_and(|f| !has(f, "acodec")) {
                bytes += audio_size;
            }
            SocialOption {
                label: format!("{height}p"),
                format: format!("v:{height}"),
                is_audio: false,
                size_bytes: bytes,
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
            size_bytes: audio_size,
        });
    }
    options
}

#[tauri::command]
pub async fn social_inspect(app: AppHandle, url: String, prefetch: Option<bool>) -> Result<SocialVideo, String> {
    if !is_social_url(&url) {
        return Err("This page is not a supported video site.".into());
    }
    tauri::async_runtime::spawn_blocking(move || {
        // Reading ahead must never start the large first-time tool download.
        if prefetch == Some(true) && !tools_present(&tools_dir(&app)?) {
            return Err("The video tools are not installed yet.".into());
        }
        let dir = ensure_tools(&app)?;
        let output = ytdlp(&dir)
            .args(["-J", "--"])
            .arg(url.trim())
            .output()
            .map_err(|e| format!("Could not start yt-dlp: {e}"))?;
        if !output.status.success() {
            return Err(friendly_error(&String::from_utf8_lossy(&output.stderr)));
        }
        let info: serde_json::Value = serde_json::from_slice(&output.stdout)
            .map_err(|_| "The video details could not be read.".to_string())?;
        let tools = dir.clone();
        thread::spawn(move || update_if_stale(&tools));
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
    let args = format_args(format)?;
    let tools = ensure_tools(app)?;
    if let Some(reason) = stopped() {
        return Err(reason.into());
    }
    let work = work_dir(app, id)?;
    fs::create_dir_all(&work).map_err(|e| e.to_string())?;

    let mut child = ytdlp(&tools)
        .args(args)
        .args(["--newline", "--progress", "--windows-filenames", "--progress-template"])
        .arg("download:VG %(progress.downloaded_bytes)s %(progress.total_bytes,progress.total_bytes_estimate)s %(progress.speed)s")
        .arg("-o")
        .arg(work.join("%(title).120B [%(id)s].%(ext)s"))
        .arg("--")
        .arg(url)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("Could not start yt-dlp: {e}"))?;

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

    // Video and audio arrive one after the other; report them as one download.
    let (mut finished, mut last_done, mut last_total) = (0u64, 0u64, 0i64);
    loop {
        if let Some(reason) = stopped() {
            // /T also ends the ffmpeg that yt-dlp started.
            let _ = hidden(Path::new("taskkill"))
                .args(["/T", "/F", "/PID", &child.id().to_string()])
                .output();
            let _ = child.wait();
            if reason == "cancelled" {
                let _ = fs::remove_dir_all(&work);
            }
            return Err(reason.into());
        }
        match received.recv_timeout(Duration::from_millis(250)) {
            Ok(line) => {
                if let Some((done, total, speed)) = parse_progress(&line) {
                    if done < last_done {
                        finished += last_total.max(0) as u64;
                    }
                    (last_done, last_total) = (done, total);
                    let whole = if total > 0 { total + finished as i64 } else { total };
                    progress(done + finished, whole, speed);
                }
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {}
            Err(mpsc::RecvTimeoutError::Disconnected) => break,
        }
    }

    let status = child.wait().map_err(|e| e.to_string())?;
    if !status.success() {
        return Err(friendly_error(&errors.join().unwrap_or_default()));
    }
    finished_file(&work).ok_or_else(|| "yt-dlp finished without a file.".into())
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
}
