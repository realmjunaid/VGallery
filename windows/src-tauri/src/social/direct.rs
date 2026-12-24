//! Downloads a video straight from the links in a saved reading.
//!
//! Starting yt-dlp takes seconds, and by then it has nothing left to find out. This
//! picks the formats yt-dlp would pick and fetches them with the app's own client.
//! Anything unusual is refused here, and the caller goes back to yt-dlp.

use super::{is_stop, watch};
use crate::download::SpeedMeter;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::cmp::Ordering as Order;
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::Mutex;
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use url::Url;

/// YouTube slows down or refuses requests for more than this at once.
const CHUNK: u64 = 10 * 1024 * 1024;
const CONNECTIONS: usize = 4;
const TRIES: u32 = 4;

// --- the choice ----------------------------------------------------------

fn codec<'a>(f: &'a Value, key: &str) -> Option<&'a str> {
    f[key].as_str()
}

/// yt-dlp counts a stream whose codec it does not know as present.
fn has_video(f: &Value) -> bool {
    codec(f, "vcodec") != Some("none")
}

fn has_audio(f: &Value) -> bool {
    codec(f, "acodec") != Some("none")
}

type Rank = (i32, f64);

fn rank(value: Option<f64>) -> Rank {
    value.map_or((-10, 0.0), |v| (0, v))
}

/// yt-dlp's order for `-S lang,res[:limit],fps,proto,vbr,abr`.
fn ranks(f: &Value, limit: Option<f64>) -> [Rank; 8] {
    let number = |key: &str| f[key].as_f64();
    let given = |key: &str| number(key).filter(|v| *v != 0.0);
    let known = |a: Option<f64>, b: Option<f64>| Some(a? - b?).filter(|v| *v != 0.0);
    // The missing bitrates are filled in as yt-dlp does, video first.
    let abr = if has_audio(f) { number("abr") } else { Some(0.0) };
    let vbr = match given("vbr") {
        _ if !has_video(f) => Some(0.0),
        Some(v) => Some(v),
        None => known(number("tbr"), abr),
    };
    let abr = match abr.filter(|v| *v != 0.0) {
        None if has_audio(f) => known(number("tbr"), vbr),
        _ => abr,
    };
    let res = [given("height"), given("width")].into_iter().flatten().fold(f64::INFINITY, f64::min);
    let res = if res.is_finite() { res } else { 0.0 };
    let proto = f["protocol"].as_str().unwrap_or("").to_ascii_lowercase();
    let proto = match proto.as_str() {
        p if p.starts_with("https") || p.starts_with("ftps") => 9.0,
        "http" | "ftp" => 8.0,
        p if p.starts_with("m3u8") => 7.0,
        p if p.contains("dash") => 6.0,
        p if p.starts_with("websocket_frag") => 5.0,
        p if p.starts_with("rtmp") => 4.0,
        p if p.starts_with("ws") || p.starts_with("websocket") => 2.0,
        p if p.starts_with("f4") => 1.0,
        _ => 3.0,
    };
    [
        rank(Some(if has_video(f) { 0.0 } else { -1.0 })),
        rank(Some(number("preference").unwrap_or(-1.0))),
        rank(Some(number("language_preference").unwrap_or(-1.0))),
        // Above the wanted size, the smallest comes first, but after everything that fits.
        match limit {
            Some(limit) if res > limit => (-1, -res),
            _ => (0, res),
        },
        rank(number("fps")),
        (0, proto),
        rank(vbr),
        rank(abr),
    ]
}

/// The formats yt-dlp takes for one of our choices: `bv*+ba/b`, or `ba/b` for audio.
/// The list must be in yt-dlp's own order (best last), which also settles every tie.
pub(super) fn pick<'a>(formats: &'a [Value], choice: &str) -> Option<Vec<&'a Value>> {
    let limit = choice.strip_prefix("v:").and_then(|size| size.parse().ok());
    let best = |wanted: &dyn Fn(&Value) -> bool| {
        let usable = formats
            .iter()
            .filter(|f| f["has_drm"] != true && (has_video(f) || has_audio(f)) && wanted(f));
        if choice.starts_with("a:") {
            return usable.last();
        }
        usable
            .map(|f| (ranks(f, limit), f))
            .max_by(|a, b| a.0.partial_cmp(&b.0).unwrap_or(Order::Equal))
            .map(|(_, f)| f)
    };
    let audio = best(&|f| !has_video(f));
    if choice.starts_with("a:") && audio.is_some() {
        return audio.map(|f| vec![f]);
    }
    if let (Some(video), Some(audio)) = (best(&has_video), audio) {
        // A file that already has sound gets no second track.
        return Some(if has_audio(video) { vec![video] } else { vec![video, audio] });
    }
    best(&|f| has_video(f) && has_audio(f))
        .or_else(|| {
            let one_kind = !formats.iter().any(has_video) || !formats.iter().any(has_audio);
            best(&|_| true).filter(|_| one_kind)
        })
        .map(|f| vec![f])
}

/// 0 when the site does not say.
pub(super) fn size_of(f: &Value) -> u64 {
    f["filesize"]
        .as_u64()
        .or_else(|| f["filesize_approx"].as_f64().map(|v| v as u64))
        .unwrap_or(0)
}

// --- the plan ------------------------------------------------------------

struct Part {
    id: String,
    url: String,
    headers: Vec<(String, String)>,
    ext: String,
    /// 0 until the server tells.
    size: u64,
    /// The most to ask for in one request.
    piece: u64,
    /// The site wants no request before this moment (Unix seconds).
    from: u64,
}

pub(super) struct Plan {
    parts: Vec<Part>,
    /// Name of the finished file.
    name: String,
    /// What ffmpeg does with the parts; empty when the file is ready as it is.
    join: Vec<&'static str>,
    https_only: bool,
}

/// The cookies the format's own entry carries for this address. `Err` when unclear.
fn cookies(raw: &str, url: &Url) -> Result<Option<String>, ()> {
    let host = url.host_str().ok_or(())?;
    // Each cookie is followed by its own attributes.
    let mut found: Vec<(String, bool, bool)> = Vec::new();
    for word in raw.split(';').map(str::trim).filter(|word| !word.is_empty()) {
        let (key, value) = word.split_once('=').unwrap_or((word, ""));
        match (key.to_ascii_lowercase().as_str(), found.last_mut()) {
            ("domain", Some(last)) => {
                let domain = value.trim_start_matches('.').to_ascii_lowercase();
                last.1 = !domain.is_empty() && (host == domain || host.ends_with(&format!(".{domain}")));
                last.2 = true;
            }
            ("path", Some(last)) => last.1 &= url.path().starts_with(value),
            ("expires" | "max-age" | "secure" | "httponly" | "version" | "samesite", Some(_)) => {}
            _ if value.contains(['"', '\\']) || !word.contains('=') => return Err(()),
            _ => found.push((word.to_string(), false, false)),
        }
    }
    if found.iter().any(|(_, _, scoped)| !scoped) {
        return Err(());
    }
    let sent: Vec<String> = found.into_iter().filter(|(_, ours, _)| *ours).map(|(pair, ..)| pair).collect();
    Ok((!sent.is_empty()).then(|| sent.join("; ")))
}

fn part(f: &Value) -> Option<Part> {
    let special = ["fragments", "request_data", "impersonate", "no_resume"]
        .iter()
        .any(|key| !f[*key].is_null() && f[*key] != false);
    let drm = !f["has_drm"].is_null() && f["has_drm"] != false;
    if special || drm || f["protocol"] != "https" {
        return None;
    }
    let url = Url::parse(f["url"].as_str()?).ok()?;
    if url.scheme() != "https" || !url.username().is_empty() || url.host_str().is_none() {
        return None;
    }
    let mut headers = Vec::new();
    for (name, value) in f["http_headers"].as_object().into_iter().flatten() {
        match name.to_ascii_lowercase().as_str() {
            "cookie" => return None,
            "range" | "host" | "connection" | "accept-encoding" | "content-length" => {}
            _ => headers.push((name.clone(), value.as_str()?.to_string())),
        }
    }
    if let Some(raw) = f["cookies"].as_str() {
        if let Some(cookie) = cookies(raw, &url).ok()? {
            headers.push(("Cookie".into(), cookie));
        }
    }
    let ext = f["ext"].as_str()?.to_string();
    if ext.is_empty() || ext.len() > 5 || !ext.chars().all(|c| c.is_ascii_alphanumeric()) {
        return None;
    }
    let piece = f["downloader_options"]["http_chunk_size"].as_u64().unwrap_or(CHUNK);
    Some(Part {
        id: f["format_id"].as_str()?.to_string(),
        url: url.into(),
        headers,
        ext,
        // An estimate is no use here: the length is checked to the byte.
        size: f["filesize"].as_u64().unwrap_or(0),
        piece: piece.clamp(64 * 1024, CHUNK),
        from: f["available_at"].as_u64().unwrap_or(0),
    })
}

/// The file name yt-dlp made from our template, without its ending.
fn stem(info: &Value) -> Option<&str> {
    let made = &info["requested_downloads"][0];
    let name = made["filename"].as_str().or_else(|| made["_filename"].as_str())?;
    let stem = name.strip_suffix(made["ext"].as_str()?)?.strip_suffix('.')?;
    let safe = !stem.is_empty() && !stem.contains(['/', '\\', ':', '*', '?', '"', '<', '>', '|', '\0']);
    safe.then_some(stem)
}

/// How to fetch a choice without yt-dlp, if it is a case this can do exactly alike.
pub(super) fn plan(info: &Value, choice: &str) -> Option<Plan> {
    let odd_shape = |v: &Value| !v["stretched_ratio"].is_null() && v["stretched_ratio"].as_f64() != Some(1.0);
    let chosen = pick(info["formats"].as_array()?, choice)?;
    if info["is_live"] == true || odd_shape(info) || chosen.iter().any(|f| odd_shape(f)) {
        return None;
    }
    let parts: Vec<Part> = chosen.iter().map(|f| part(f)).collect::<Option<_>>()?;
    let first = chosen[0];
    let sound = codec(first, "acodec").unwrap_or("");
    let aac = sound.starts_with("mp4a");
    let known = aac || ["opus", "vorbis", "ac-3", "ec-3"].contains(&sound);
    // The arguments yt-dlp itself gives ffmpeg for these cases.
    let (join, ext) = match choice.strip_prefix("a:") {
        None if parts.len() == 2 => (vec!["-c", "copy", "-map", "0:v:0", "-map", "1:a:0"], "mp4"),
        None => (vec![], parts[0].ext.as_str()),
        Some(_) if has_video(first) || !known => return None,
        Some("m4a") if aac && parts[0].ext != "m4a" => return None,
        Some("m4a") if aac && first["container"] == "m4a_dash" => {
            (vec!["-map", "0", "-dn", "-ignore_unknown", "-c", "copy", "-f", "mp4"], "m4a")
        }
        Some("m4a") if aac => (vec![], "m4a"),
        Some("m4a") => (vec!["-vn", "-acodec", "aac", "-q:a", "2.05"], "m4a"),
        Some("mp3") => (vec!["-vn", "-acodec", "libmp3lame", "-q:a", "5.0"], "mp3"),
        Some(_) => return None,
    };
    let name = format!("{}.{ext}", stem(info)?);
    Some(Plan { parts, name, join, https_only: true })
}

// --- the transfer --------------------------------------------------------

pub(super) struct Failed {
    pub reason: String,
    /// Something arrived before it failed, so new links can carry on from there.
    pub moved: bool,
}

/// What is already on disk of one part, by chunk.
#[derive(Serialize, Deserialize)]
struct Saved {
    id: String,
    size: u64,
    done: Vec<u64>,
}

struct Transfer<'a> {
    part: &'a Part,
    agent: ureq::Agent,
    size: u64,
    path: PathBuf,
    file: File,
    done: Vec<AtomicU64>,
}

enum Trouble {
    Retry(String),
    Fatal(String),
}

fn chunk_len(size: u64, index: usize) -> u64 {
    CHUNK.min(size - index as u64 * CHUNK)
}

/// `bytes 0-9/100` as (0, 9, 100).
fn content_range(text: &str) -> Option<(u64, u64, u64)> {
    let (range, total) = text.trim().strip_prefix("bytes ")?.split_once('/')?;
    let (from, to) = range.split_once('-')?;
    Some((from.parse().ok()?, to.parse().ok()?, total.parse().ok()?))
}

fn agent(part: &Part, https_only: bool) -> Result<ureq::Agent, String> {
    let tls = ureq::native_tls::TlsConnector::new().map_err(|e| e.to_string())?;
    // A redirect must not carry one site's cookies to another.
    let redirects = if part.headers.iter().any(|(name, _)| name == "Cookie") { 0 } else { 5 };
    Ok(ureq::AgentBuilder::new()
        .tls_connector(std::sync::Arc::new(tls))
        .https_only(https_only)
        .redirects(redirects)
        .max_idle_connections_per_host(CONNECTIONS)
        .timeout_connect(Duration::from_secs(10))
        .timeout_read(Duration::from_secs(10))
        .build())
}

/// Asks for bytes `from..=to`; returns the answer and the full length of the file.
fn ask(agent: &ureq::Agent, part: &Part, from: u64, to: u64) -> Result<(ureq::Response, u64), Trouble> {
    let mut request = agent
        .get(&part.url)
        .set("Accept-Encoding", "identity")
        .set("Range", &format!("bytes={from}-{to}"));
    for (name, value) in &part.headers {
        request = request.set(name, value);
    }
    let response = request.call().map_err(|error| match error {
        ureq::Error::Status(code, _) if code == 429 || code >= 500 => Trouble::Retry(format!("HTTP {code}")),
        ureq::Error::Status(code, _) => Trouble::Fatal(format!("HTTP {code}")),
        // Without the address: it is a private link.
        ureq::Error::Transport(error) => Trouble::Retry(error.kind().to_string()),
    })?;
    let total = response
        .header("Content-Range")
        .and_then(content_range)
        .filter(|(start, end, total)| (*start, *end) == (from, to) && to < *total)
        .map(|(.., total)| total);
    match total {
        Some(total) if response.status() == 206 && response.header("Content-Encoding").is_none() => Ok((response, total)),
        _ => Err(Trouble::Fatal("The site did not send the part that was asked for.".into())),
    }
}

#[cfg(windows)]
fn write_at(file: &File, mut bytes: &[u8], mut at: u64) -> std::io::Result<()> {
    use std::os::windows::fs::FileExt;
    while !bytes.is_empty() {
        let n = file.seek_write(bytes, at)?;
        if n == 0 {
            return Err(std::io::ErrorKind::WriteZero.into());
        }
        bytes = &bytes[n..];
        at += n as u64;
    }
    Ok(())
}

#[cfg(not(windows))]
fn write_at(file: &File, bytes: &[u8], at: u64) -> std::io::Result<()> {
    std::os::unix::fs::FileExt::write_all_at(file, bytes, at)
}

impl<'a> Transfer<'a> {
    fn open(part: &'a Part, https_only: bool, dir: &Path, index: usize, saved: Option<&Saved>) -> Result<Self, String> {
        let agent = agent(part, https_only)?;
        let mut size = part.size;
        let mut tries = 0;
        while size == 0 {
            match ask(&agent, part, 0, 0) {
                Ok((_, total)) => size = total,
                Err(Trouble::Fatal(reason)) => return Err(reason),
                Err(Trouble::Retry(reason)) => {
                    tries += 1;
                    if tries == TRIES {
                        return Err(reason);
                    }
                    thread::sleep(Duration::from_millis(300));
                }
            }
        }
        let path = dir.join(format!("{index}.{}", part.ext));
        let chunks = size.div_ceil(CHUNK) as usize;
        // Resume only the very same file, and only if all of it is still there.
        let kept = saved.filter(|saved| {
            saved.id == part.id
                && saved.size == size
                && saved.done.len() == chunks
                && saved.done.iter().enumerate().all(|(i, done)| *done <= chunk_len(size, i))
                && fs::metadata(&path).is_ok_and(|meta| meta.len() == size)
        });
        let file = File::options()
            .write(true)
            .create(true)
            .truncate(kept.is_none())
            .open(&path)
            .map_err(|e| e.to_string())?;
        file.set_len(size).map_err(|e| e.to_string())?;
        let done = (0..chunks).map(|i| AtomicU64::new(kept.map_or(0, |saved| saved.done[i]))).collect();
        Ok(Self { part, agent, size, path, file, done })
    }

    fn received(&self) -> u64 {
        self.done.iter().map(|done| done.load(Ordering::Relaxed)).sum()
    }

    /// Fetches what is missing of one chunk, trying again after a dropped connection.
    fn fill(&self, index: usize, stop: &AtomicBool) -> Result<(), String> {
        let done = &self.done[index];
        let len = chunk_len(self.size, index);
        let mut tries = 0;
        while done.load(Ordering::Relaxed) < len && !stop.load(Ordering::Relaxed) {
            let before = done.load(Ordering::Relaxed);
            let reason = match self.piece(index, len, stop) {
                Ok(()) => continue,
                Err(Trouble::Fatal(reason)) => return Err(reason),
                Err(Trouble::Retry(reason)) => reason,
            };
            tries = if done.load(Ordering::Relaxed) > before { 1 } else { tries + 1 };
            if tries >= TRIES {
                return Err(reason);
            }
            thread::sleep(Duration::from_millis(300 * u64::from(tries)));
        }
        Ok(())
    }

    fn piece(&self, index: usize, len: u64, stop: &AtomicBool) -> Result<(), Trouble> {
        let done = &self.done[index];
        let had = done.load(Ordering::Relaxed);
        let from = index as u64 * CHUNK + had;
        let wanted = (len - had).min(self.part.piece);
        let (response, total) = ask(&self.agent, self.part, from, from + wanted - 1)?;
        if total != self.size {
            return Err(Trouble::Fatal("The file has another length than expected.".into()));
        }
        let mut reader = response.into_reader();
        let mut buf = [0u8; 64 * 1024];
        let mut got = 0;
        loop {
            if stop.load(Ordering::Relaxed) {
                return Ok(());
            }
            let n = reader.read(&mut buf).map_err(|e| Trouble::Retry(e.to_string()))? as u64;
            if n == 0 {
                break;
            }
            if got + n > wanted {
                return Err(Trouble::Fatal("The site sent more than was asked for.".into()));
            }
            write_at(&self.file, &buf[..n as usize], from + got).map_err(|e| Trouble::Fatal(e.to_string()))?;
            got += n;
            done.fetch_add(n, Ordering::Relaxed);
        }
        if got < wanted {
            return Err(Trouble::Retry("The connection closed early.".into()));
        }
        Ok(())
    }
}

/// Written after the data itself, so it never claims bytes that a crash has lost.
fn save_state(state: &Path, transfers: &[Transfer]) {
    let saved: Vec<Saved> = transfers
        .iter()
        .map(|t| Saved {
            id: t.part.id.clone(),
            size: t.size,
            done: t.done.iter().map(|done| done.load(Ordering::Relaxed)).collect(),
        })
        .collect();
    let part = state.with_extension("part");
    let written = transfers.iter().all(|t| t.file.sync_data().is_ok())
        && serde_json::to_vec(&saved).is_ok_and(|text| fs::write(&part, text).is_ok());
    if written {
        let _ = fs::rename(&part, state);
    }
}

pub(super) fn folder(work: &Path) -> PathBuf {
    work.join("direct")
}

/// Fetches and joins the parts; the finished file ends up in `work`.
pub(super) fn run(
    plan: &Plan,
    ffmpeg: impl Fn() -> Command,
    work: &Path,
    stopped: &impl Fn() -> Option<&'static str>,
    progress: &mut impl FnMut(u64, i64, u64),
) -> Result<PathBuf, Failed> {
    let before = |reason: String| Failed { reason, moved: false };
    let dir = folder(work);
    fs::create_dir_all(&dir).map_err(|e| before(e.to_string()))?;
    // yt-dlp waits for this moment too; the site refuses earlier requests.
    let from = plan.parts.iter().map(|part| part.from).max().unwrap_or(0);
    let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(from, |now| now.as_secs());
    let ready_at = Instant::now() + Duration::from_secs(from.saturating_sub(now).min(60));
    while Instant::now() < ready_at {
        if let Some(reason) = stopped() {
            return Err(before(reason.into()));
        }
        thread::sleep(Duration::from_millis(100));
    }

    let state = dir.join("state.json");
    let saved: Vec<Saved> = fs::read(&state)
        .ok()
        .and_then(|text| serde_json::from_slice(&text).ok())
        .unwrap_or_default();
    let transfers: Vec<Transfer> = plan
        .parts
        .iter()
        .enumerate()
        .map(|(i, part)| Transfer::open(part, plan.https_only, &dir, i, saved.get(i)))
        .collect::<Result<_, _>>()
        .map_err(before)?;
    let total: u64 = transfers.iter().map(|t| t.size).sum();
    let received = || transfers.iter().map(Transfer::received).sum::<u64>();
    let start = received();
    let failed = |reason: String| Failed { reason, moved: received() > start };
    progress(start, total as i64, 0);

    let jobs: Vec<(&Transfer, usize)> =
        transfers.iter().flat_map(|t| (0..t.done.len()).map(move |i| (t, i))).collect();
    let (next, stop, running) = (AtomicUsize::new(0), AtomicBool::new(false), AtomicUsize::new(CONNECTIONS));
    let error: Mutex<Option<String>> = Mutex::new(None);
    let mut halted = None;
    thread::scope(|scope| {
        for _ in 0..CONNECTIONS {
            scope.spawn(|| {
                while let Some((transfer, index)) = jobs.get(next.fetch_add(1, Ordering::Relaxed)) {
                    if stop.load(Ordering::Relaxed) {
                        break;
                    }
                    if let Err(reason) = transfer.fill(*index, &stop) {
                        stop.store(true, Ordering::Relaxed);
                        if let Ok(mut error) = error.lock() {
                            error.get_or_insert(reason);
                        }
                    }
                }
                running.fetch_sub(1, Ordering::Release);
            });
        }
        let mut meter = SpeedMeter::new(Instant::now(), start);
        let mut kept = Instant::now();
        let mut begun = false;
        while running.load(Ordering::Acquire) > 0 {
            if halted.is_none() {
                halted = stopped();
                if halted.is_some() {
                    stop.store(true, Ordering::Relaxed);
                }
            }
            let done = received();
            if let Some(speed) = meter.tick(Instant::now(), done) {
                progress(done, total as i64, speed);
            } else if !begun && done > start {
                progress(done, total as i64, 0);
            }
            begun |= done > start;
            if kept.elapsed() > Duration::from_secs(5) {
                save_state(&state, &transfers);
                kept = Instant::now();
            }
            thread::sleep(Duration::from_millis(50));
        }
    });
    save_state(&state, &transfers);
    if let Some(reason) = halted {
        return Err(failed(reason.into()));
    }
    if let Some(reason) = error.into_inner().unwrap_or(None) {
        return Err(failed(reason));
    }
    let whole = |t: &Transfer| t.received() == t.size && fs::metadata(&t.path).is_ok_and(|meta| meta.len() == t.size);
    if !transfers.iter().all(whole) {
        return Err(failed("The download is incomplete.".into()));
    }
    progress(total, total as i64, 0);

    let finished = work.join(&plan.name);
    let paths: Vec<PathBuf> = transfers.iter().map(|t| t.path.clone()).collect();
    let ready = if plan.join.is_empty() {
        paths[0].clone()
    } else {
        let out = dir.join("out").with_extension(finished.extension().unwrap_or_default());
        let mut command = ffmpeg();
        command.args(["-y", "-nostdin", "-loglevel", "error"]);
        for path in &paths {
            command.arg("-i").arg(path);
        }
        command.args(&plan.join).args(["-movflags", "+faststart"]).arg(&out);
        watch(&mut command, stopped, |_| {}).map_err(|reason| Failed { moved: is_stop(&reason), reason })?;
        // A stream copy is about as long as what went in.
        let least = if plan.join.contains(&"copy") { total / 10 * 9 } else { 1 };
        if fs::metadata(&out).map_or(0, |meta| meta.len()) < least {
            return Err(before("Joining the video and the sound failed.".into()));
        }
        out
    };
    drop(transfers);
    fs::rename(&ready, &finished).map_err(|e| before(e.to_string()))?;
    let _ = fs::remove_dir_all(&dir);
    Ok(finished)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader, Write};
    use std::net::TcpListener;
    use std::sync::Arc;

    /// Real format lists with the answers of yt-dlp 2026.12.12 to our own -f and -S.
    fn fixture() -> Value {
        serde_json::from_str(include_str!("formats.json")).unwrap()
    }

    #[test]
    fn picks_what_ytdlp_picks() {
        let mut checked = 0;
        for (site, case) in fixture().as_object().unwrap() {
            for (choice, answer) in case["answers"].as_object().unwrap() {
                let picked = pick(case["formats"].as_array().unwrap(), choice).unwrap();
                let ids: Vec<&str> = picked.iter().map(|f| f["format_id"].as_str().unwrap()).collect();
                assert_eq!(ids.join("+"), answer.as_str().unwrap(), "{site} {choice}");
                checked += 1;
            }
        }
        assert!(checked > 25);
    }

    #[test]
    fn listed_sizes_are_those_of_the_download() {
        let options = super::super::options_from(&fixture()["youtube"]);
        let size = |label: &str| options.iter().find(|o| o.label == label).unwrap().size_bytes;
        // Not the 30 MB of the ready-made 360p file, which looks worse.
        assert_eq!(size("360p"), 25_547_214 + 30_767_611);
        assert_eq!(size("1080p"), 282_209_171 + 30_767_611);
        assert_eq!(size("2160p"), 1_468_852_876 + 30_767_611);
        assert_eq!(size("Audio (M4A)"), 30_767_611);
    }

    fn info() -> Value {
        serde_json::json!({
            "requested_downloads": [{ "filename": "A \u{ff1a} b [x].mp4", "ext": "mp4" }],
            "formats": [
                { "format_id": "140", "ext": "m4a", "protocol": "https", "vcodec": "none", "acodec": "mp4a.40.2",
                  "abr": 129, "filesize": 10, "url": "https://a.test/140", "container": "m4a_dash",
                  "http_headers": { "User-Agent": "x", "Range": "bytes=0-" } },
                { "format_id": "299", "ext": "mp4", "protocol": "https", "vcodec": "avc1", "acodec": "none", "width": 1920,
                  "height": 1080, "vbr": 900, "filesize": 20, "url": "https://a.test/299" },
            ],
        })
    }

    #[test]
    fn plans_only_plain_downloads() {
        let video = plan(&info(), "v:1080").unwrap();
        assert_eq!((video.name.as_str(), video.parts.len()), ("A \u{ff1a} b [x].mp4", 2));
        assert_eq!(video.parts[1].headers, [("User-Agent".to_string(), "x".to_string())]);
        assert_eq!(plan(&info(), "a:mp3").unwrap().name, "A \u{ff1a} b [x].mp3");
        assert!(plan(&info(), "a:m4a").unwrap().join.contains(&"copy"));

        for (key, value) in [
            ("url", serde_json::json!("http://a.test/299")),
            ("url", serde_json::json!("file:///c:/x")),
            ("protocol", serde_json::json!("m3u8_native")),
            ("has_drm", serde_json::json!("maybe")),
            ("fragments", serde_json::json!([{}])),
            ("ext", serde_json::json!("../a")),
            ("cookies", serde_json::json!("a=1")),
        ] {
            let mut odd = info();
            odd["formats"][1][key] = value;
            assert!(plan(&odd, "v:1080").is_none(), "{key}");
        }
        let mut odd = info();
        odd["requested_downloads"][0]["filename"] = "..\\a.mp4".into();
        assert!(plan(&odd, "v:1080").is_none());
        odd = info();
        odd["is_live"] = true.into();
        assert!(plan(&odd, "v:1080").is_none());
    }

    #[test]
    fn cookies_go_only_where_they_belong() {
        let url = Url::parse("https://v.tiktok.test/video/1").unwrap();
        let raw = "a=1; Domain=.tiktok.test; Path=/; Secure; Expires=9; b=2; Domain=other.test; Path=/";
        assert_eq!(cookies(raw, &url), Ok(Some("a=1".into())));
        assert_eq!(cookies("b=2; Domain=k.test; Path=/", &url), Ok(None));
        assert!(cookies("a=1", &url).is_err());
        assert!(cookies("a=\"1\"; Domain=tiktok.test", &url).is_err());
    }

    /// Serves `body` by range; `answer` may break a request, given its number.
    fn serve(body: Arc<Vec<u8>>, answer: impl Fn(usize) -> &'static str + Send + Sync + 'static) -> (String, Arc<AtomicUsize>) {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = format!("http://{}/v", listener.local_addr().unwrap());
        let (count, answer) = (Arc::new(AtomicUsize::new(0)), Arc::new(answer));
        let seen = count.clone();
        thread::spawn(move || {
            for stream in listener.incoming().flatten() {
                let (body, seen, answer) = (body.clone(), seen.clone(), answer.clone());
                thread::spawn(move || {
                    let mut reader = BufReader::new(stream.try_clone().unwrap());
                    let mut range = (0, 0);
                    for line in reader.by_ref().lines().map_while(Result::ok).take_while(|line| !line.is_empty()) {
                        if let Some(asked) = line.strip_prefix("Range: bytes=") {
                            let (from, to) = asked.split_once('-').unwrap();
                            range = (from.parse().unwrap(), to.parse().unwrap());
                        }
                    }
                    let how = answer(seen.fetch_add(1, Ordering::SeqCst));
                    let (from, to): (usize, usize) = range;
                    let mut stream = stream;
                    if how == "403" {
                        let _ = write!(stream, "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                        return;
                    }
                    let total = if how == "longer" { body.len() + 1 } else { body.len() };
                    let _ = write!(
                        stream,
                        "HTTP/1.1 206 P\r\nContent-Length: {}\r\nContent-Range: bytes {from}-{to}/{total}\r\nConnection: close\r\n\r\n",
                        to - from + 1
                    );
                    let end = if how == "cut" { from + (to - from) / 2 } else { to + 1 };
                    let _ = stream.write_all(&body[from..end]);
                });
            }
        });
        (address, count)
    }

    fn local(url: &str, size: u64) -> Plan {
        let part = Part { id: "1".into(), url: url.into(), headers: vec![], ext: "mp4".into(), size, piece: CHUNK, from: 0 };
        Plan { parts: vec![part], name: "done.mp4".into(), join: vec![], https_only: false }
    }

    fn work(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("vgallery-direct-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn body() -> Arc<Vec<u8>> {
        Arc::new((0..CHUNK as usize * 6 + 12_345).map(|i| (i / 7 % 251) as u8).collect())
    }

    fn no_tool() -> Command {
        Command::new("none")
    }

    #[test]
    fn a_dropped_connection_carries_on_and_the_file_is_exact() {
        let (body, dir) = (body(), work("cut"));
        let (url, _) = serve(body.clone(), |n| if n == 1 || n == 3 { "cut" } else { "" });
        let mut reports = Vec::new();
        // The size is not known here, so it has to come from the server.
        let file = run(&local(&url, 0), no_tool, &dir, &|| None, &mut |done, total, _| reports.push((done, total)));
        let file = file.unwrap_or_else(|failed| panic!("{}", failed.reason));
        assert!(fs::read(&file).unwrap() == *body);
        assert!(reports.iter().all(|(_, total)| *total == body.len() as i64));
        assert!(!folder(&dir).exists());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn a_pause_keeps_what_arrived() {
        let (body, dir) = (body(), work("pause"));
        let size = body.len() as u64;
        // The first two requests are answered, then the site refuses.
        let (url, _) = serve(body.clone(), |n| if n < 2 { "" } else { "403" });
        let failed = run(&local(&url, size), no_tool, &dir, &|| None, &mut |_, _, _| {}).err().unwrap();
        assert!(failed.moved && failed.reason.contains("403") && !dir.join("done.mp4").exists());
        let (url, _) = serve(body.clone(), |_| "");
        let paused = run(&local(&url, size), no_tool, &dir, &|| Some("paused"), &mut |_, _, _| {}).err().unwrap();
        assert_eq!(paused.reason, "paused");
        let mut first = None;
        let (url, count) = serve(body.clone(), |_| "");
        let file = run(&local(&url, size), no_tool, &dir, &|| None, &mut |done, _, _| {
            first.get_or_insert(done);
        });
        assert!(fs::read(file.ok().unwrap()).unwrap() == *body);
        assert!(first.unwrap() > 0 && count.load(Ordering::SeqCst) <= 7);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn a_changed_or_refused_file_is_never_finished() {
        let (body, dir) = (body(), work("bad"));
        for how in ["longer", "403"] {
            let (url, _) = serve(body.clone(), move |_| how);
            let failed = run(&local(&url, body.len() as u64), no_tool, &dir, &|| None, &mut |_, _, _| {}).err().unwrap();
            assert!(!failed.moved && !is_stop(&failed.reason), "{how}");
            assert!(!dir.join("done.mp4").exists());
        }
        // Partial data of another file is not used.
        fs::write(folder(&dir).join("state.json"), r#"[{"id":"2","size":5,"done":[5]}]"#).unwrap();
        let (url, _) = serve(body.clone(), |_| "");
        let file = run(&local(&url, body.len() as u64), no_tool, &dir, &|| None, &mut |_, _, _| {}).ok().unwrap();
        assert!(fs::read(file).unwrap() == *body);
        let _ = fs::remove_dir_all(&dir);
    }
}
