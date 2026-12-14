//! Basic gallery crawl for e-hentai / exhentai and pawchive posts.
//!
//! Fetches HTML, pulls original http(s) media URLs, and skips zip/rar/7z
//! (including e-hentai's archiver links). The download engine enqueues files.

use std::collections::BTreeMap;
use std::io::Read;
use std::thread;
use std::time::Duration;

use regex::Regex;

const MAX_LIST_PAGES: usize = 400;
const MAX_FILES: usize = 4000;
const LIST_DELAY: Duration = Duration::from_millis(400);
const VIEWER_DELAY: Duration = Duration::from_millis(500);

pub struct FoundFile {
    pub media_url: String,
    pub file_name: String,
    pub mime_type: String,
    pub referer: String,
}

pub struct ProgressNote {
    pub title: String,
    pub status_line: String,
    pub grabbed: u64,
    pub total: u64,
}

enum Site {
    Ehentai { canonical: String },
    Pawchive { canonical: String },
}

pub fn is_supported(url: &str) -> bool {
    detect(url.trim()).is_some()
}

pub fn crawl(
    url: &str,
    cookies: &str,
    user_agent: &str,
    on_note: &mut dyn FnMut(ProgressNote),
    on_file: &mut dyn FnMut(FoundFile),
) -> Result<(), String> {
    // Same mobile Chrome UA as the download engine — desktop Chrome is blocked on some CDNs.
    let ua = if user_agent.trim().is_empty() {
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    } else {
        user_agent.trim()
    };
    match detect(url.trim()).ok_or_else(|| "Not a supported gallery album link".to_string())? {
        Site::Pawchive { canonical } => crawl_pawchive(&canonical, cookies, ua, on_note, on_file),
        Site::Ehentai { canonical } => crawl_ehentai(&canonical, cookies, ua, on_note, on_file),
    }
}

fn detect(url: &str) -> Option<Site> {
    let eh = Regex::new(r"(?i)https?://(?:e-hentai\.org|exhentai\.org)/g/(\d+)/([0-9a-f]+)").ok()?;
    if let Some(caps) = eh.captures(url) {
        let host = host_of(url).unwrap_or_else(|| "e-hentai.org".into());
        let canonical = format!("https://{host}/g/{}/{}/", &caps[1], &caps[2]);
        return Some(Site::Ehentai { canonical });
    }
    let paw = Regex::new(
        r"(?i)https?://(?:www\.)?pawchive\.pw/([a-z0-9_-]+)/user/(\d+)/post/(\d+)",
    )
    .ok()?;
    if let Some(caps) = paw.captures(url) {
        let canonical = format!(
            "https://pawchive.pw/{}/user/{}/post/{}",
            caps[1].to_ascii_lowercase(),
            &caps[2],
            &caps[3]
        );
        return Some(Site::Pawchive { canonical });
    }
    let host = host_of(url);
    if host.as_deref() == Some("pawchive.pw") || host.as_deref() == Some("www.pawchive.pw") {
        if url.to_ascii_lowercase().contains("/post/") {
            return Some(Site::Pawchive {
                canonical: url.split('#').next().unwrap_or(url).to_string(),
            });
        }
    }
    None
}

fn host_of(url: &str) -> Option<String> {
    url::Url::parse(url)
        .ok()
        .and_then(|parsed| parsed.host_str().map(|host| host.to_ascii_lowercase()))
}

fn crawl_pawchive(
    page_url: &str,
    cookies: &str,
    ua: &str,
    on_note: &mut dyn FnMut(ProgressNote),
    on_file: &mut dyn FnMut(FoundFile),
) -> Result<(), String> {
    on_note(ProgressNote {
        title: String::new(),
        status_line: "Reading pawchive post…".into(),
        grabbed: 0,
        total: 0,
    });
    let html = fetch_html(page_url, page_url, cookies, ua)?;
    let title = sanitize_folder(&extract_pawchive_title(&html));
    let title = if title.is_empty() {
        "pawchive".to_string()
    } else {
        title
    };
    let files = extract_pawchive_files(&html, page_url);
    if files.is_empty() {
        return Err("No files found on this post".into());
    }
    let total = files.len() as u64;
    on_note(ProgressNote {
        title: title.clone(),
        status_line: format!("Found {total} original files"),
        grabbed: 0,
        total,
    });
    let mut emitted = 0u64;
    for (index, (media_url, name)) in files.into_iter().enumerate() {
        if emitted >= MAX_FILES as u64 {
            break;
        }
        let ext = ext_from(&name).or_else(|| ext_from(&media_url)).unwrap_or_else(|| "jpg".into());
        if is_archive_ext(&ext) || is_archive(&media_url) || is_archive(&name) {
            continue;
        }
        if !is_media_ext(&ext) && ext_from(&media_url).is_none() && ext_from(&name).is_none() {
            continue;
        }
        let file_name = if name.contains('.') {
            sanitize_file(&name)
        } else {
            sanitize_file(&format!("{:03}.{ext}", index + 1))
        };
        emitted += 1;
        on_note(ProgressNote {
            title: title.clone(),
            status_line: format!("Grabbing original {emitted} / {total}"),
            grabbed: emitted,
            total,
        });
        on_file(FoundFile {
            media_url,
            file_name,
            mime_type: mime_for(&ext),
            referer: page_url.to_string(),
        });
    }
    if emitted == 0 {
        return Err("No files found on this post".into());
    }
    on_note(ProgressNote {
        title,
        status_line: format!("Queued {emitted} originals"),
        grabbed: emitted,
        total: emitted,
    });
    Ok(())
}

fn crawl_ehentai(
    gallery_url: &str,
    cookies: &str,
    ua: &str,
    on_note: &mut dyn FnMut(ProgressNote),
    on_file: &mut dyn FnMut(FoundFile),
) -> Result<(), String> {
    on_note(ProgressNote {
        title: String::new(),
        status_line: "Reading post…".into(),
        grabbed: 0,
        total: 0,
    });
    let first = fetch_html(gallery_url, gallery_url, cookies, ua)?;
    let title_raw = extract_eh_title(&first);
    let title = if title_raw.is_empty() {
        "gallery".to_string()
    } else {
        sanitize_folder(&title_raw)
    };
    let expected = extract_length(&first);
    let pages = extract_page_count(&first, expected).clamp(1, MAX_LIST_PAGES);
    on_note(ProgressNote {
        title: title.clone(),
        status_line: if expected > 0 {
            format!("Found {expected} files")
        } else {
            "Listing pages…".into()
        },
        grabbed: 0,
        total: expected as u64,
    });

    let mut viewers: BTreeMap<u32, String> = BTreeMap::new();
    collect_viewers(&first, gallery_url, &mut viewers);
    for page in 1..pages {
        if expected > 0 && viewers.len() >= expected {
            break;
        }
        thread::sleep(LIST_DELAY);
        let page_url = format!("{gallery_url}?p={page}");
        let html = fetch_html(&page_url, gallery_url, cookies, ua)?;
        collect_viewers(&html, gallery_url, &mut viewers);
        let found = viewers.len().min(MAX_FILES);
        on_note(ProgressNote {
            title: title.clone(),
            status_line: if expected > 0 {
                format!("Listing pages… {found} / {expected}")
            } else {
                format!("Listing pages… {found}")
            },
            grabbed: found as u64,
            total: if expected > 0 { expected as u64 } else { found as u64 },
        });
    }
    if viewers.is_empty() {
        return Err("No files found on this post".into());
    }

    let ordered: Vec<(u32, String)> = viewers.into_iter().take(MAX_FILES).collect();
    let total = if expected > 0 {
        expected.max(ordered.len())
    } else {
        ordered.len()
    };
    let logged_in = cookies.contains("ipb_member_id=");
    let mut emitted = 0u64;
    for (idx, (_page, viewer_url)) in ordered.iter().enumerate() {
        if idx > 0 {
            thread::sleep(VIEWER_DELAY);
        }
        let grabbed = (idx as u64) + 1;
        on_note(ProgressNote {
            title: title.clone(),
            status_line: format!("Grabbing original {grabbed} / {total}"),
            grabbed,
            total: total as u64,
        });
        let html = fetch_html(viewer_url, gallery_url, cookies, ua)?;
        let Some(media_url) = extract_best_media(&html, viewer_url, logged_in) else {
            return Err(format!("Could not find media on page {}", idx + 1));
        };
        if is_archive(&media_url) {
            continue;
        }
        let ext = ext_from(&media_url).unwrap_or_else(|| "jpg".into());
        if is_archive_ext(&ext) || !is_media_ext(&ext) {
            continue;
        }
        emitted += 1;
        on_file(FoundFile {
            media_url,
            file_name: format!("{emitted:03}.{ext}"),
            mime_type: mime_for(&ext),
            referer: viewer_url.clone(),
        });
    }
    if emitted == 0 {
        return Err("No files found on this post".into());
    }
    on_note(ProgressNote {
        title,
        status_line: format!("Queued {emitted} originals"),
        grabbed: emitted,
        total: emitted,
    });
    Ok(())
}

fn collect_viewers(html: &str, gallery_url: &str, into: &mut BTreeMap<u32, String>) {
    let gid = Regex::new(r"/g/(\d+)/")
        .ok()
        .and_then(|re| re.captures(gallery_url).map(|caps| caps[1].to_string()));
    let host = host_of(gallery_url).unwrap_or_else(|| "e-hentai.org".into());
    let absolute = Regex::new(
        r"(?i)https?://(?:e-hentai\.org|exhentai\.org)/s/[0-9a-fA-F-]+/(\d+)-(\d+)",
    )
    .expect("viewer regex");
    for caps in absolute.captures_iter(html) {
        consider_viewer(&caps[0], &caps[1], &caps[2], gid.as_deref(), into);
    }
    let relative = Regex::new(r#"(?i)href=["'](/s/[0-9a-fA-F-]+/(\d+)-(\d+))["']"#).expect("viewer href");
    for caps in relative.captures_iter(html) {
        let url = format!("https://{host}{}", &caps[1]);
        consider_viewer(&url, &caps[2], &caps[3], gid.as_deref(), into);
    }
}

fn consider_viewer(url: &str, gid: &str, page: &str, expect_gid: Option<&str>, into: &mut BTreeMap<u32, String>) {
    if expect_gid.is_some_and(|expected| expected != gid) {
        return;
    }
    let Ok(page_no) = page.parse::<u32>() else {
        return;
    };
    into.entry(page_no).or_insert_with(|| url.split('#').next().unwrap_or(url).to_string());
}

fn extract_eh_title(html: &str) -> String {
    if let Some(title) = capture(html, r#"(?i)<h1[^>]*id=["']gn["'][^>]*>([^<]*)</h1>"#) {
        let title = decode_html(&title);
        if !title.trim().is_empty() {
            return title.trim().to_string();
        }
    }
    if let Some(title) = capture(html, r#"(?i)<h1[^>]*id=["']gj["'][^>]*>([^<]*)</h1>"#) {
        let title = decode_html(&title);
        if !title.trim().is_empty() {
            return title.trim().to_string();
        }
    }
    capture(html, r"(?i)<title>([^<]*)</title>")
        .map(|title| decode_html(&title))
        .map(|title| title.split(" - ").next().unwrap_or(&title).trim().to_string())
        .unwrap_or_default()
}

fn extract_length(html: &str) -> usize {
    capture(html, r"(?is)Length:.{0,240}?(\d+)\s+pages?")
        .and_then(|value| value.parse().ok())
        .unwrap_or(0)
}

fn extract_page_count(html: &str, total_images: usize) -> usize {
    let re = Regex::new(r"(?i)[?&]p=(\d+)").expect("page regex");
    let from_pager = re
        .captures_iter(html)
        .filter_map(|caps| caps[1].parse::<usize>().ok())
        .max()
        .map(|max| max + 1)
        .unwrap_or(1);
    if total_images > 0 {
        let from_count = (total_images + 19) / 20;
        from_pager.max(from_count).max(1)
    } else {
        from_pager.max(1)
    }
}

fn extract_best_media(html: &str, page_url: &str, logged_in: bool) -> Option<String> {
    let full = extract_fullimg(html, page_url);
    if logged_in {
        if let Some(url) = full.clone() {
            if !is_junk_media(&url) {
                return Some(url);
            }
        }
    }
    if let Some(url) = capture(
        html,
        r#"(?i)<(?:video|source)[^>]+src=["'](https?://[^"']+\.(?:mp4|webm|mkv|mov|m4v)(?:\?[^"']*)?)["']"#,
    ) {
        return Some(decode_html(&url));
    }
    if let Some(url) = capture(
        html,
        r#"(?i)<img[^>]*id=["']img["'][^>]*src=["']([^"']+)["']"#,
    )
    .or_else(|| capture(html, r#"(?i)<img[^>]*src=["']([^"']+)["'][^>]*id=["']img["']"#))
    {
        let url = absolutize(&decode_html(&url), page_url);
        if !is_junk_media(&url) {
            return Some(url);
        }
    }
    if let Some(url) = full {
        if !is_junk_media(&url) {
            return Some(url);
        }
    }
    let any = Regex::new(
        r#"(?i)(?:src|href)=["'](https?://[^"']+\.(?:jpe?g|png|gif|webp|bmp|mp4|webm|mkv|mov)(?:\?[^"']*)?)["']"#,
    )
    .expect("media regex");
    any.captures_iter(html)
        .map(|caps| decode_html(&caps[1]))
        .filter(|url| !is_junk_media(url) && !is_archive(url))
        .max_by_key(|url| media_rank(url))
}

fn extract_fullimg(html: &str, page_url: &str) -> Option<String> {
    let patterns = [
        r#"(?i)href=["']([^"']*fullimg[^"']*)["']"#,
        r#"(?i)href=["'](/fullimg/[^"']+)["']"#,
    ];
    for pattern in patterns {
        if let Some(raw) = capture(html, pattern) {
            let url = absolutize(&decode_html(&raw), page_url);
            if !is_junk_media(&url) {
                return Some(url);
            }
        }
    }
    None
}

fn extract_pawchive_title(html: &str) -> String {
    if let Some(raw) = capture(html, r#"(?i)"headline"\s*:\s*"((?:\\.|[^"\\])*)""#) {
        let decoded = decode_json_string(&raw);
        if !decoded.trim().is_empty() {
            return decoded.trim().to_string();
        }
    }
    if let Some(raw) = capture(
        html,
        r#"(?i)<meta\s+property=["']og:title["']\s+content=["']([^"']+)["']"#,
    ) {
        let title = decode_html(&raw);
        let title = title.split(" | ").next().unwrap_or(&title).trim();
        if !title.is_empty() {
            return title.to_string();
        }
    }
    capture(html, r"(?i)<title>([^<]*)</title>")
        .map(|title| decode_html(&title).split(" | ").next().unwrap_or("").trim().to_string())
        .unwrap_or_default()
}

fn extract_pawchive_files(html: &str, page_url: &str) -> Vec<(String, String)> {
    let mut out: Vec<(String, String)> = Vec::new();
    let mut seen = std::collections::HashSet::new();
    let anchor = Regex::new(r#"(?is)<a\b([^>]*\bfileThumb\b[^>]*)>"#).expect("fileThumb");
    let href_re = Regex::new(r#"(?i)href=["']([^"']+)["']"#).expect("href");
    let download_re = Regex::new(r#"(?i)download=["']([^"']*)["']"#).expect("download");
    for caps in anchor.captures_iter(html) {
        let attrs = &caps[1];
        let Some(href) = href_re.captures(attrs).map(|c| c[1].to_string()) else {
            continue;
        };
        let download = download_re.captures(attrs).map(|c| decode_html(&c[1]));
        push_paw_file(&mut out, &mut seen, &href, download.as_deref(), page_url);
    }
    let cdn = Regex::new(r#"(?i)href=["'](https?://n\d+\.pawchive\.pw/data/[^"']+)["']"#).expect("cdn");
    for caps in cdn.captures_iter(html) {
        push_paw_file(&mut out, &mut seen, &caps[1], None, page_url);
    }
    out
}

fn push_paw_file(
    out: &mut Vec<(String, String)>,
    seen: &mut std::collections::HashSet<String>,
    href_raw: &str,
    download: Option<&str>,
    page_url: &str,
) {
    let href = absolutize(&decode_html(href_raw), page_url);
    let key = href.split('#').next().unwrap_or(&href).to_string();
    let lower = key.to_ascii_lowercase();
    if !Regex::new(r"(?i)https?://n\d+\.pawchive\.pw/data/")
        .expect("cdn host")
        .is_match(&lower)
    {
        return;
    }
    if lower.contains("thumbnail")
        || lower.contains("img.pawchive.pw")
        || lower.contains("/static/")
        || lower.contains("/icons/")
        || lower.contains("/banners/")
    {
        return;
    }
    if is_archive(&key) {
        return;
    }
    if !seen.insert(key.clone()) {
        return;
    }
    let from_query = query_param(&key, "f");
    let name = download
        .filter(|name| !name.trim().is_empty())
        .map(|name| name.to_string())
        .or(from_query)
        .unwrap_or_else(|| file_tail(&key));
    if is_archive(&name) {
        return;
    }
    out.push((key, sanitize_file(&name)));
}

fn fetch_html(url: &str, referer: &str, cookies: &str, ua: &str) -> Result<String, String> {
    let tls = std::sync::Arc::new(
        ureq::native_tls::TlsConnector::new().map_err(|_| "Could not start a secure download.".to_string())?,
    );
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(20))
        .timeout_read(Duration::from_secs(30))
        .redirects(8)
        .tls_connector(tls)
        .user_agent(ua)
        .build();
    let mut req = agent.get(url).set("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8");
    if !referer.is_empty() {
        req = req.set("Referer", &header_safe(referer));
    }
    if !cookies.trim().is_empty() {
        req = req.set("Cookie", &header_safe(cookies));
    }
    let response = match req.call() {
        Ok(response) => response,
        Err(ureq::Error::Status(code, _)) => {
            return Err(format!("Gallery HTTP {code} for {url}"));
        }
        Err(err) => return Err(format!("Gallery request failed: {err}")),
    };
    let mut buf = Vec::new();
    response
        .into_reader()
        .take(8 * 1024 * 1024)
        .read_to_end(&mut buf)
        .map_err(|err| format!("Could not read gallery page: {err}"))?;
    Ok(String::from_utf8_lossy(&buf).into_owned())
}

fn capture(html: &str, pattern: &str) -> Option<String> {
    Regex::new(pattern)
        .ok()?
        .captures(html)
        .map(|caps| caps[1].to_string())
}

fn decode_html(input: &str) -> String {
    input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

fn decode_json_string(raw: &str) -> String {
    let wrapped = format!("\"{raw}\"");
    serde_json::from_str::<String>(&wrapped).unwrap_or_else(|_| raw.to_string())
}

fn absolutize(raw: &str, base: &str) -> String {
    let raw = raw.trim();
    let lower = raw.to_ascii_lowercase();
    if lower.starts_with("http://") || lower.starts_with("https://") {
        return raw.to_string();
    }
    if let Ok(base) = url::Url::parse(base) {
        if let Ok(joined) = base.join(raw) {
            return joined.to_string();
        }
    }
    raw.to_string()
}

fn is_junk_media(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    lower.contains("bounce_login")
        || lower.contains("/t/")
        || lower.contains("thumb")
        || lower.contains("favicon")
        || lower.contains("archiver.php")
}

fn is_archive(value: &str) -> bool {
    let lower = value.to_ascii_lowercase();
    if lower.contains("archiver.php") || lower.contains("/archiver?") || lower.contains("/archiver/") {
        return true;
    }
    matches!(ext_from(&lower).as_deref(), Some("zip" | "rar" | "7z"))
}

fn is_archive_ext(ext: &str) -> bool {
    matches!(ext, "zip" | "rar" | "7z")
}

fn is_media_ext(ext: &str) -> bool {
    matches!(
        ext,
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "bmp" | "avif" | "mp4" | "webm" | "mkv" | "mov" | "m4v"
    )
}

fn media_rank(url: &str) -> i64 {
    let lower = url.to_ascii_lowercase();
    let mut score = url.len() as i64;
    if lower.contains("fullimg") {
        score += 1_000_000;
    }
    if lower.contains(".gif") {
        score += 200_000;
    }
    if lower.contains(".png") {
        score += 150_000;
    }
    score
}

fn ext_from(value: &str) -> Option<String> {
    let path = value.split('?').next()?.split('#').next()?;
    let last = path.rsplit('/').find(|part| !part.is_empty())?;
    let (_, ext) = last.rsplit_once('.')?;
    if ext.is_empty() || ext.len() > 5 || !ext.chars().all(|c| c.is_ascii_alphanumeric()) {
        return None;
    }
    let ext = ext.to_ascii_lowercase();
    Some(if ext == "jpeg" { "jpg".into() } else { ext })
}

fn query_param(url: &str, key: &str) -> Option<String> {
    let query = url.split_once('?')?.1.split('#').next()?;
    for pair in query.split('&') {
        let Some((name, value)) = pair.split_once('=') else {
            continue;
        };
        if name == key && !value.is_empty() {
            return Some(percent_decode(value));
        }
    }
    None
}

fn file_tail(url: &str) -> String {
    url.split('?')
        .next()
        .unwrap_or(url)
        .rsplit('/')
        .find(|part| !part.is_empty())
        .unwrap_or("file")
        .to_string()
}

fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (from_hex(bytes[i + 1]), from_hex(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn from_hex(byte: u8) -> Option<u8> {
    match byte {
        b'0'..=b'9' => Some(byte - b'0'),
        b'a'..=b'f' => Some(byte - b'a' + 10),
        b'A'..=b'F' => Some(byte - b'A' + 10),
        _ => None,
    }
}

fn mime_for(ext: &str) -> String {
    match ext {
        "png" => "image/png",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "bmp" => "image/bmp",
        "avif" => "image/avif",
        "mp4" | "m4v" => "video/mp4",
        "webm" => "video/webm",
        "mkv" => "video/x-matroska",
        "mov" => "video/quicktime",
        _ => "image/jpeg",
    }
    .to_string()
}

fn sanitize_folder(title: &str) -> String {
    let collapsed = sanitize_file(title).split_whitespace().collect::<Vec<_>>().join(" ");
    let mut out = collapsed.trim().trim_matches('.').to_string();
    if out.chars().count() > 80 {
        out = out.chars().take(80).collect();
    }
    if out.is_empty() {
        "gallery".into()
    } else {
        out
    }
}

fn sanitize_file(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|ch| match ch {
            '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*' => '_',
            ch if ch.is_control() => '_',
            ch => ch,
        })
        .collect();
    let mut out = cleaned.trim().to_string();
    if out.chars().count() > 120 {
        out = out.chars().take(120).collect();
    }
    if out.is_empty() {
        "file".into()
    } else {
        out
    }
}

fn header_safe(value: &str) -> String {
    value.chars().filter(|ch| *ch != '\r' && *ch != '\n').collect()
}
