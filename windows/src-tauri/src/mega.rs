//! MEGA public file links: API lookup plus AES-CTR decrypt.
//!
//! Folder links are rejected. A file link without a key (URL fragment or
//! `mega_key_b64`) fails with a message that the browser must supply the key.
//! When `mega_key_b64` is set on an ordinary http(s) URL, that URL is the CDN
//! ciphertext and only the decrypt step runs.

use std::sync::atomic::{AtomicU64, Ordering};

use aes::Aes128;
use base64::Engine;
use cipher::{BlockDecrypt, KeyInit, KeyIvInit, StreamCipher, StreamCipherSeek};
use ctr::Ctr64BE;

static MEGA_SEQ: AtomicU64 = AtomicU64::new(1);

type Aes128Ctr = Ctr64BE<Aes128>;

pub struct MegaPayload {
    pub download_url: String,
    pub file_name: Option<String>,
    pub size: i64,
    pub key: [u8; 32],
}

struct ParsedLink {
    folder: bool,
    handle: String,
    key: Option<String>,
}

pub fn is_mega_host(url: &str) -> bool {
    let Ok(parsed) = url::Url::parse(url) else {
        return false;
    };
    match parsed.host_str().unwrap_or("").to_ascii_lowercase().as_str() {
        "mega.nz" | "www.mega.nz" | "mega.co.nz" | "www.mega.co.nz" => true,
        _ => false,
    }
}

pub fn is_folder_link(url: &str) -> bool {
    if let Some(link) = parse_link(url) {
        return link.folder;
    }
    let lower = url.to_ascii_lowercase();
    lower.contains("/folder/") || lower.contains("#f!")
}

pub fn link_has_key(url: &str) -> bool {
    parse_link(url).and_then(|link| link.key).is_some()
}

pub fn embedded_key_b64(url: &str) -> Option<String> {
    parse_link(url).and_then(|link| link.key)
}

pub fn resolve(url: &str, key_b64: &str) -> Result<MegaPayload, String> {
    if is_mega_host(url) {
        let parsed = parse_link(url).ok_or_else(|| "Not a valid MEGA public link".to_string())?;
        if parsed.folder {
            return Err(
                "MEGA folder links are not supported. Open the folder in the browser and queue each file with its key."
                    .into(),
            );
        }
        let key_str = if !key_b64.trim().is_empty() {
            key_b64.trim().to_string()
        } else {
            parsed.key.ok_or_else(|| {
                "MEGA file needs a decryption key from the browser (mega_key_b64).".to_string()
            })?
        };
        let key = decode_file_key(&key_str)?;
        let (download_url, size, file_name) = fetch_file(&parsed.handle, &key)?;
        Ok(MegaPayload {
            download_url,
            file_name,
            size,
            key,
        })
    } else {
        let key = decode_file_key(key_b64.trim())?;
        Ok(MegaPayload {
            download_url: url.to_string(),
            file_name: None,
            size: -1,
            key,
        })
    }
}

/// AES-CTR over the MEGA file key. `offset` is the ciphertext byte offset.
pub struct MegaCtr {
    cipher: Aes128Ctr,
}

impl MegaCtr {
    pub fn new(file_key: &[u8; 32], offset: u64) -> Result<Self, String> {
        let (aes_key, nonce) = split_key(file_key);
        let mut iv = [0u8; 16];
        iv[..8].copy_from_slice(&nonce);
        let mut cipher = Aes128Ctr::new(&aes_key.into(), &iv.into());
        if offset > 0 {
            cipher
                .try_seek(offset)
                .map_err(|_| "Could not seek MEGA cipher".to_string())?;
        }
        Ok(Self { cipher })
    }

    pub fn apply(&mut self, buf: &mut [u8]) {
        self.cipher.apply_keystream(buf);
    }
}

fn split_key(file_key: &[u8; 32]) -> ([u8; 16], [u8; 8]) {
    let mut aes_key = [0u8; 16];
    for i in 0..16 {
        aes_key[i] = file_key[i] ^ file_key[16 + i];
    }
    let mut nonce = [0u8; 8];
    nonce.copy_from_slice(&file_key[16..24]);
    (aes_key, nonce)
}

fn decode_file_key(b64: &str) -> Result<[u8; 32], String> {
    let raw = b64_decode(b64).ok_or_else(|| "Invalid MEGA file key".to_string())?;
    if raw.len() >= 32 {
        let mut key = [0u8; 32];
        key.copy_from_slice(&raw[..32]);
        Ok(key)
    } else if raw.len() == 16 {
        let mut key = [0u8; 32];
        key[..16].copy_from_slice(&raw);
        Ok(key)
    } else {
        Err(format!("Invalid MEGA file key length {}", raw.len()))
    }
}

fn b64_decode(input: &str) -> Option<Vec<u8>> {
    let trimmed = input.trim();
    if trimmed.is_empty() {
        return None;
    }
    let mut standard = trimmed.replace('-', "+").replace('_', "/");
    let pad = (4 - standard.len() % 4) % 4;
    standard.push_str(&"=".repeat(pad));
    base64::engine::general_purpose::STANDARD.decode(standard).ok()
}

fn parse_link(url: &str) -> Option<ParsedLink> {
    if !is_mega_host(url) {
        return None;
    }
    if let Some(handle) = handle_after(url, "/folder/") {
        return Some(ParsedLink {
            folder: true,
            handle,
            key: modern_fragment(url),
        });
    }
    if let Some(handle) = handle_after(url, "/file/") {
        return Some(ParsedLink {
            folder: false,
            handle,
            key: modern_fragment(url),
        });
    }
    let frag = url.split_once('#')?.1.split('?').next().unwrap_or("");
    if let Some(rest) = frag.strip_prefix("F!").or_else(|| frag.strip_prefix("f!")) {
        let mut parts = rest.split('!');
        let handle = parts.next()?.trim();
        if handle.is_empty() {
            return None;
        }
        let key = parts.next().filter(|part| !part.is_empty()).map(|part| part.to_string());
        return Some(ParsedLink {
            folder: true,
            handle: handle.to_string(),
            key,
        });
    }
    if let Some(rest) = frag.strip_prefix('!') {
        let mut parts = rest.split('!');
        let handle = parts.next()?.trim();
        if handle.is_empty() {
            return None;
        }
        let key = parts.next().filter(|part| !part.is_empty()).map(|part| part.to_string());
        return Some(ParsedLink {
            folder: false,
            handle: handle.to_string(),
            key,
        });
    }
    None
}

fn handle_after(url: &str, marker: &str) -> Option<String> {
    let lower = url.to_ascii_lowercase();
    let idx = lower.find(&marker.to_ascii_lowercase())?;
    let rest = &url[idx + marker.len()..];
    let handle: String = rest
        .chars()
        .take_while(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
        .collect();
    if handle.is_empty() {
        None
    } else {
        Some(handle)
    }
}

fn modern_fragment(url: &str) -> Option<String> {
    let frag = url.split_once('#')?.1.split('?').next().unwrap_or("").trim();
    if frag.is_empty() || frag.contains('!') || frag.contains('/') {
        None
    } else {
        Some(frag.to_string())
    }
}

fn fetch_file(handle: &str, file_key: &[u8; 32]) -> Result<(String, i64, Option<String>), String> {
    let id = MEGA_SEQ.fetch_add(1, Ordering::Relaxed);
    let endpoint = format!("https://g.api.mega.co.nz/cs?id={id}");
    let body = serde_json::json!([{
        "a": "g",
        "g": 1,
        "p": handle,
    }]);
    let tls = std::sync::Arc::new(
        ureq::native_tls::TlsConnector::new().map_err(|_| "Could not start a secure download.".to_string())?,
    );
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(std::time::Duration::from_secs(20))
        .timeout_read(std::time::Duration::from_secs(40))
        .tls_connector(tls)
        .user_agent("Mozilla/5.0 VGallery")
        .build();
    let response = agent
        .post(&endpoint)
        .set("Content-Type", "application/json")
        .send_string(&body.to_string())
        .map_err(|err| match err {
            ureq::Error::Status(code, _) => format!("MEGA API HTTP {code}"),
            other => format!("MEGA API request failed: {other}"),
        })?;
    let text = response
        .into_string()
        .map_err(|err| format!("MEGA API response was unreadable: {err}"))?;
    let value: serde_json::Value =
        serde_json::from_str(text.trim()).map_err(|err| format!("MEGA API response was invalid: {err}"))?;
    if let Some(code) = value.as_i64() {
        return Err(format!("MEGA API error {code}"));
    }
    let obj = value
        .as_array()
        .and_then(|rows| rows.first())
        .ok_or_else(|| "MEGA file lookup failed".to_string())?;
    if let Some(code) = obj.get("e").and_then(|entry| entry.as_i64()) {
        return Err(format!("MEGA error {code}"));
    }
    let download_url = obj
        .get("g")
        .and_then(|entry| entry.as_str())
        .filter(|url| url.starts_with("http://") || url.starts_with("https://"))
        .ok_or_else(|| "MEGA download URL missing".to_string())?
        .to_string();
    let size = obj.get("s").and_then(|entry| entry.as_i64()).unwrap_or(-1);
    let name = obj
        .get("at")
        .and_then(|entry| entry.as_str())
        .and_then(|at| decrypt_name(at, file_key));
    Ok((download_url, size, name))
}

fn decrypt_name(at: &str, file_key: &[u8; 32]) -> Option<String> {
    let raw = b64_decode(at)?;
    let (aes_key, _) = split_key(file_key);
    let cipher = Aes128::new(&aes_key.into());
    let mut prev = [0u8; 16];
    let mut plain = Vec::with_capacity(raw.len());
    for chunk in raw.chunks_exact(16) {
        let mut block = cipher::generic_array::GenericArray::clone_from_slice(chunk);
        cipher.decrypt_block(&mut block);
        for i in 0..16 {
            block[i] ^= prev[i];
        }
        prev.copy_from_slice(chunk);
        plain.extend_from_slice(&block);
    }
    let text = String::from_utf8_lossy(&plain);
    let text = text.trim_end_matches('\0').trim();
    let json = text.strip_prefix("MEGA")?;
    let value: serde_json::Value = serde_json::from_str(json).ok()?;
    let name = value.get("n")?.as_str()?.trim();
    if name.is_empty() {
        None
    } else {
        Some(name.to_string())
    }
}
