//! TeleDrive: a Telegram-backed photo/video library.
//!
//! One broadcast channel ("VGallery Drive") holds the media as documents and a
//! pinned JSON index. The index is the source of truth for folders, tags and
//! file metadata, so Windows and Android signed into the same Telegram account
//! see exactly the same library.

use std::path::{Path, PathBuf};
use std::sync::Arc;

use base64::Engine;
use grammers_client::{
    client::{LoginToken, PasswordToken, SignInError},
    message::InputMessage,
    session::{
        storages::SqliteSession,
        types::{PeerAuth, PeerId, PeerRef},
    },
    Client, SenderPool,
};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager};

const CHANNEL_TITLE: &str = "VGallery Drive";
const CHANNEL_ABOUT: &str = "VGallery TeleDrive storage. Do not delete messages here. #vgallery-teledrive-v1";
#[cfg(test)]
const CHANNEL_MARK: &str = "#vgallery-teledrive-v1";
const INDEX_FILE_NAME: &str = "vgallery-indice.json";
const INDEX_CAPTION: &str = "#vgallery-teledrive-v1 index";
const INDEX_SCAN_LIMIT: usize = 200;
const STREAM_CHUNK: i32 = 1024 * 1024;
const STREAM_MAX_BYTES: usize = 8 * 1024 * 1024;
const CACHE_THUMB_DIR: &str = "teldrive-thumbs";
const CACHE_MEDIA_DIR: &str = "teldrive-media";

// ---------------------------------------------------------------------------
// Config (api credentials + channel reference)
// ---------------------------------------------------------------------------

#[derive(Clone, Serialize, Deserialize, Default)]
struct StoredConfig {
    #[serde(default)]
    api_id: String,
    /// DPAPI-protected api_hash, base64.
    #[serde(default)]
    api_hash: String,
    #[serde(default)]
    channel_id: Option<i64>,
    #[serde(default)]
    channel_hash: Option<i64>,
    #[serde(default)]
    channel_title: Option<String>,
    #[serde(default)]
    index_msg_id: Option<i32>,
}

#[derive(Clone, Serialize)]
pub struct TgStatus {
    pub api_id: String,
    pub api_hash_set: bool,
    pub authorized: bool,
    pub user_name: Option<String>,
    pub channel_title: Option<String>,
}

#[derive(Clone, Serialize)]
pub struct TgLoginStep {
    pub step: String,
    pub hint: Option<String>,
}

fn telegram_dir(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = crate::data_dir(app)?.join("telegram");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

fn config_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(telegram_dir(app)?.join("telegram.json"))
}

fn load_config(app: &AppHandle) -> StoredConfig {
    config_path(app)
        .ok()
        .and_then(|path| std::fs::read_to_string(path).ok())
        .and_then(|text| serde_json::from_str(&text).ok())
        .unwrap_or_default()
}

fn save_config(app: &AppHandle, config: &StoredConfig) -> Result<(), String> {
    let path = config_path(app)?;
    let text = serde_json::to_string_pretty(config).map_err(|e| e.to_string())?;
    std::fs::write(path, text).map_err(|e| e.to_string())
}

// ---------------------------------------------------------------------------
// Windows DPAPI (the api_hash is a credential, never stored raw)
// ---------------------------------------------------------------------------

#[cfg(windows)]
fn protect_secret(text: &str) -> Result<String, String> {
    use windows::Win32::Foundation::LocalFree;
    use windows::Win32::Security::Cryptography::{CryptProtectData, CRYPT_INTEGER_BLOB};

    let bytes = text.as_bytes();
    let input = CRYPT_INTEGER_BLOB {
        cbData: bytes.len() as u32,
        pbData: bytes.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe { CryptProtectData(&input, None, None, None, None, 0, &mut output) }
        .map_err(|e| e.to_string())?;
    let blob = unsafe { std::slice::from_raw_parts(output.pbData, output.cbData as usize) }.to_vec();
    unsafe {
        let _ = LocalFree(Some(windows::Win32::Foundation::HLOCAL(output.pbData as *mut _)));
    }
    Ok(base64::engine::general_purpose::STANDARD.encode(blob))
}

#[cfg(windows)]
fn unprotect_secret(encoded: &str) -> Result<String, String> {
    use windows::Win32::Foundation::LocalFree;
    use windows::Win32::Security::Cryptography::{CryptUnprotectData, CRYPT_INTEGER_BLOB};

    let blob = base64::engine::general_purpose::STANDARD
        .decode(encoded)
        .map_err(|e| e.to_string())?;
    let input = CRYPT_INTEGER_BLOB {
        cbData: blob.len() as u32,
        pbData: blob.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB::default();
    unsafe { CryptUnprotectData(&input, None, None, None, None, 0, &mut output) }
        .map_err(|e| e.to_string())?;
    let plain = unsafe { std::slice::from_raw_parts(output.pbData, output.cbData as usize) }.to_vec();
    unsafe {
        let _ = LocalFree(Some(windows::Win32::Foundation::HLOCAL(output.pbData as *mut _)));
    }
    String::from_utf8(plain).map_err(|e| e.to_string())
}

#[cfg(not(windows))]
fn protect_secret(text: &str) -> Result<String, String> {
    Ok(base64::engine::general_purpose::STANDARD.encode(text.as_bytes()))
}

#[cfg(not(windows))]
fn unprotect_secret(encoded: &str) -> Result<String, String> {
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(encoded)
        .map_err(|e| e.to_string())?;
    String::from_utf8(bytes).map_err(|e| e.to_string())
}

// ---------------------------------------------------------------------------
// Live client state
// ---------------------------------------------------------------------------

#[derive(Default)]
struct TgInner {
    client: Option<Client>,
    api_id: i32,
    api_hash: String,
    login_token: Option<LoginToken>,
    password_token: Option<PasswordToken>,
    peer: Option<PeerRef>,
}

/// Telegram connection shared by every TeleDrive command.
#[derive(Default)]
pub struct TelegramState {
    inner: tokio::sync::Mutex<TgInner>,
}

fn valid_api_hash(hash: &str) -> bool {
    let hash = hash.trim();
    hash.len() == 32 && hash.chars().all(|c| c.is_ascii_hexdigit())
}

async fn connect(app: &AppHandle, state: &TelegramState) -> Result<Client, String> {
    let mut inner = state.inner.lock().await;
    if let Some(client) = &inner.client {
        return Ok(client.clone());
    }

    let config = load_config(app);
    let api_id: i32 = config
        .api_id
        .trim()
        .parse()
        .map_err(|_| "Add your Telegram api_id and api_hash in Settings first.".to_string())?;
    let api_hash = unprotect_secret(&config.api_hash)
        .map_err(|_| "The saved Telegram api_hash could not be read. Enter it again.".to_string())?;

    let session_path = telegram_dir(app)?.join("session.sqlite");
    let session = SqliteSession::open(&session_path)
        .await
        .map_err(|e| format!("Could not open the Telegram session: {e}"))?;
    let pool = SenderPool::new(Arc::new(session), api_id);
    let client = Client::new(pool.handle);
    tauri::async_runtime::spawn(pool.runner.run());

    inner.client = Some(client.clone());
    inner.api_id = api_id;
    inner.api_hash = api_hash;
    Ok(client)
}

async fn client_state(app: &AppHandle) -> Result<Client, String> {
    let state = app.state::<TelegramState>();
    connect(app, &state).await
}

async fn authorized_client(app: &AppHandle) -> Result<Client, String> {
    let client = client_state(app).await?;
    if !client
        .is_authorized()
        .await
        .map_err(|e| e.to_string())?
    {
        return Err("Connect your Telegram account first.".to_string());
    }
    Ok(client)
}

// ---------------------------------------------------------------------------
// Commands: config + login
// ---------------------------------------------------------------------------

#[tauri::command]
pub async fn tg_config_save(app: AppHandle, api_id: String, api_hash: String) -> Result<TgStatus, String> {
    let api_id = api_id.trim().to_string();
    let api_hash = api_hash.trim().to_ascii_lowercase();
    if api_id.parse::<i32>().is_err() {
        return Err("api_id must be the number from my.telegram.org.".to_string());
    }
    if !valid_api_hash(&api_hash) {
        return Err("api_hash must be the 32-character hex code from my.telegram.org.".to_string());
    }
    let mut config = load_config(&app);
    config.api_id = api_id;
    config.api_hash = protect_secret(&api_hash)?;
    // A different key means the old session belongs to another app id.
    let state = app.state::<TelegramState>();
    {
        let mut inner = state.inner.lock().await;
        if inner.client.is_some() && inner.api_id.to_string() != config.api_id {
            if let Some(client) = inner.client.take() {
                client.disconnect();
            }
            inner.peer = None;
        }
        inner.api_hash = api_hash;
    }
    config.channel_id = None;
    config.channel_hash = None;
    config.channel_title = None;
    save_config(&app, &config)?;
    tg_status(app).await
}

#[tauri::command]
pub async fn tg_status(app: AppHandle) -> Result<TgStatus, String> {
    let config = load_config(&app);
    let mut status = TgStatus {
        api_id: config.api_id.clone(),
        api_hash_set: !config.api_hash.is_empty(),
        authorized: false,
        user_name: None,
        channel_title: config.channel_title.clone(),
    };
    if config.api_id.is_empty() {
        return Ok(status);
    }
    let state = app.state::<TelegramState>();
    let client = connect(&app, &state).await?;
    if client.is_authorized().await.map_err(|e| e.to_string())? {
        status.authorized = true;
        if let Ok(me) = client.get_me().await {
            let name = me.full_name().trim().to_string();
            status.user_name = Some(if name.is_empty() {
                me.username().unwrap_or("Telegram").to_string()
            } else {
                name
            });
        }
    }
    Ok(status)
}

#[tauri::command]
pub async fn tg_login_start(app: AppHandle, phone: String) -> Result<TgLoginStep, String> {
    let client = client_state(&app).await?;
    if client.is_authorized().await.map_err(|e| e.to_string())? {
        return Ok(TgLoginStep { step: "done".into(), hint: None });
    }
    let state = app.state::<TelegramState>();
    let api_hash = {
        let inner = state.inner.lock().await;
        inner.api_hash.clone()
    };
    let phone = phone.trim().replace(' ', "");
    let token = client
        .request_login_code(&phone, &api_hash)
        .await
        .map_err(|e| format!("Could not send the login code: {e}"))?;
    let mut inner = state.inner.lock().await;
    inner.login_token = Some(token);
    Ok(TgLoginStep { step: "code".into(), hint: None })
}

#[tauri::command]
pub async fn tg_login_code(app: AppHandle, code: String) -> Result<TgLoginStep, String> {
    let client = client_state(&app).await?;
    let state = app.state::<TelegramState>();
    let token = {
        let mut inner = state.inner.lock().await;
        inner
            .login_token
            .take()
            .ok_or_else(|| "Request a login code first.".to_string())?
    };
    match client.sign_in(&token, code.trim()).await {
        Ok(_) => Ok(TgLoginStep { step: "done".into(), hint: None }),
        Err(SignInError::PasswordRequired(token)) => {
            let hint = token.hint().map(|hint| hint.to_string());
            let mut inner = state.inner.lock().await;
            inner.password_token = Some(token);
            Ok(TgLoginStep { step: "password".into(), hint })
        }
        Err(SignInError::InvalidCode) => {
            // Keep the token: grammers borrows it, so a typo can be retried.
            state.inner.lock().await.login_token = Some(token);
            Err("That login code is not valid.".to_string())
        }
        Err(error) => {
            state.inner.lock().await.login_token = Some(token);
            Err(format!("Sign in failed: {error}"))
        }
    }
}

#[tauri::command]
pub async fn tg_login_password(app: AppHandle, password: String) -> Result<TgLoginStep, String> {
    let client = client_state(&app).await?;
    let state = app.state::<TelegramState>();
    let token = {
        let mut inner = state.inner.lock().await;
        inner.password_token.take()
    };
    // InvalidPassword hands the token back so the user can try again.
    let token = token.ok_or_else(|| "Enter the login code first.".to_string())?;
    match client.check_password(token, password.trim()).await {
        Ok(_) => Ok(TgLoginStep { step: "done".into(), hint: None }),
        Err(SignInError::InvalidPassword(token)) => {
            let mut inner = state.inner.lock().await;
            inner.password_token = Some(token);
            Err("That password is not valid.".to_string())
        }
        Err(error) => {
            // Retry with the same token unless Telegram rejected it.
            state.inner.lock().await.password_token = None;
            Err(format!("Sign in failed: {error}"))
        }
    }
}

#[tauri::command]
pub async fn tg_logout(app: AppHandle) -> Result<(), String> {
    let client = authorized_client(&app).await?;
    client.sign_out().await.map_err(|e| e.to_string())?;
    let state = app.state::<TelegramState>();
    let mut inner = state.inner.lock().await;
    inner.peer = None;
    let mut config = load_config(&app);
    config.channel_id = None;
    config.channel_hash = None;
    config.channel_title = None;
    save_config(&app, &config)?;
    Ok(())
}

// ---------------------------------------------------------------------------
// Storage channel
// ---------------------------------------------------------------------------

fn peer_of_channel(id: i64, hash: i64) -> PeerRef {
    PeerRef {
        id: PeerId::channel(id).expect("channel id in range"),
        auth: PeerAuth::from_hash(hash),
    }
}

async fn find_channel(client: &Client) -> Result<Option<(i64, i64, String)>, String> {
    let mut dialogs = client.iter_dialogs();
    let mut scanned = 0;
    while let Some(dialog) = dialogs.next().await.map_err(|e| e.to_string())? {
        scanned += 1;
        if scanned > 500 {
            break;
        }
        if let grammers_client::peer::Peer::Channel(channel) = dialog.peer() {
            let title = channel.title().to_string();
            if title == CHANNEL_TITLE {
                return Ok(Some((
                    channel.id().bare_id().unwrap_or_default(),
                    channel.raw.access_hash.unwrap_or_default(),
                    title,
                )));
            }
        }
    }
    Ok(None)
}

async fn ensure_channel(app: &AppHandle) -> Result<(PeerRef, String), String> {
    let client = authorized_client(app).await?;
    let state = app.state::<TelegramState>();
    {
        let inner = state.inner.lock().await;
        if let Some(peer) = &inner.peer {
            return Ok((peer.clone(), load_config(app).channel_title.unwrap_or_else(|| CHANNEL_TITLE.into())));
        }
    }
    let mut config = load_config(app);
    if let (Some(id), Some(hash)) = (config.channel_id, config.channel_hash) {
        let peer = peer_of_channel(id, hash);
        if client.resolve_peer(peer.clone()).await.is_ok() {
            let title = config.channel_title.clone().unwrap_or_else(|| CHANNEL_TITLE.into());
            let mut inner = state.inner.lock().await;
            inner.peer = Some(peer.clone());
            return Ok((peer, title));
        }
        // The channel is gone (deleted on the phone); find or create it again.
        config.channel_id = None;
        config.channel_hash = None;
    }

    if let Some((id, hash, title)) = find_channel(&client).await? {
        config.channel_id = Some(id);
        config.channel_hash = Some(hash);
        config.channel_title = Some(title.clone());
        save_config(app, &config)?;
        let peer = peer_of_channel(id, hash);
        let mut inner = state.inner.lock().await;
        inner.peer = Some(peer.clone());
        return Ok((peer, title));
    }

    // Create the storage channel, then find it in the dialog list.
    use grammers_client::tl;
    client
        .invoke(&tl::functions::channels::CreateChannel {
            broadcast: true,
            megagroup: false,
            title: CHANNEL_TITLE.to_string(),
            about: CHANNEL_ABOUT.to_string(),
            geo_point: None,
            address: None,
            for_import: false,
            forum: false,
            ttl_period: None,
        })
        .await
        .map_err(|e| format!("Could not create the storage channel: {e}"))?;
    let (id, hash, title) = find_channel(&client)
        .await?
        .ok_or_else(|| "The storage channel was created but could not be found.".to_string())?;
    config.channel_id = Some(id);
    config.channel_hash = Some(hash);
    config.channel_title = Some(title.clone());
    save_config(app, &config)?;
    let peer = peer_of_channel(id, hash);
    let mut inner = state.inner.lock().await;
    inner.peer = Some(peer.clone());
    Ok((peer, title))
}

#[tauri::command]
pub async fn tg_channel_ensure(app: AppHandle) -> Result<String, String> {
    let (_, title) = ensure_channel(&app).await?;
    Ok(title)
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TgChannelInfo {
    pub id: i64,
    /// Kept as a string: 64-bit access hashes lose precision as JS numbers.
    pub access_hash: String,
    pub title: String,
}

#[tauri::command]
pub async fn tg_channels_list(app: AppHandle) -> Result<Vec<TgChannelInfo>, String> {
    let client = authorized_client(&app).await?;
    let mut dialogs = client.iter_dialogs();
    let mut items = Vec::new();
    let mut scanned = 0;
    while let Some(dialog) = dialogs.next().await.map_err(|e| e.to_string())? {
        scanned += 1;
        if scanned > 500 {
            break;
        }
        if let grammers_client::peer::Peer::Channel(channel) = dialog.peer() {
            items.push(TgChannelInfo {
                id: channel.id().bare_id().unwrap_or_default(),
                access_hash: channel.raw.access_hash.unwrap_or_default().to_string(),
                title: channel.title().to_string(),
            });
        }
    }
    items.sort_by(|a, b| a.title.to_lowercase().cmp(&b.title.to_lowercase()));
    Ok(items)
}

#[tauri::command]
pub async fn tg_channel_set(
    app: AppHandle,
    id: i64,
    access_hash: String,
    title: String,
) -> Result<(), String> {
    let hash: i64 = access_hash
        .trim()
        .parse()
        .map_err(|_| "That channel reference is not valid.".to_string())?;
    let client = authorized_client(&app).await?;
    let peer = peer_of_channel(id, hash);
    client
        .resolve_peer(peer.clone())
        .await
        .map_err(|e| format!("Can't use that channel: {e}"))?;

    let mut config = load_config(&app);
    config.channel_id = Some(id);
    config.channel_hash = Some(hash);
    config.channel_title = Some(title);
    config.index_msg_id = None;
    save_config(&app, &config)?;
    // The cached index belongs to the previous channel.
    let _ = std::fs::remove_file(index_cache_path(&app)?);
    let state = app.state::<TelegramState>();
    let mut inner = state.inner.lock().await;
    inner.peer = Some(peer);
    Ok(())
}

/// Forgets the chosen channel and goes back to the automatic "VGallery Drive".
#[tauri::command]
pub async fn tg_channel_reset(app: AppHandle) -> Result<String, String> {
    let mut config = load_config(&app);
    config.channel_id = None;
    config.channel_hash = None;
    config.channel_title = None;
    config.index_msg_id = None;
    save_config(&app, &config)?;
    let _ = std::fs::remove_file(index_cache_path(&app)?);
    {
        let state = app.state::<TelegramState>();
        let mut inner = state.inner.lock().await;
        inner.peer = None;
    }
    let (_, title) = ensure_channel(&app).await?;
    Ok(title)
}

// ---------------------------------------------------------------------------
// Shared index (the library that Windows and Android both see)
// ---------------------------------------------------------------------------

fn index_version() -> u32 {
    1
}

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DrivePart {
    pub msg_id: i32,
    pub size: i64,
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DriveEntry {
    pub id: String,
    pub folder: String,
    pub name: String,
    pub mime: String,
    pub kind: String,
    pub size: i64,
    /// First part's message id (kept for older indexes and thumbnails).
    pub msg_id: i32,
    #[serde(default)]
    pub parts: Vec<DrivePart>,
    #[serde(default)]
    pub thumb_msg_id: Option<i32>,
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
    pub created_at: i64,
    pub modified_at: i64,
    #[serde(default)]
    pub deleted: bool,
}

impl DriveEntry {
    /// Every Telegram message that makes up this file, in order.
    fn part_list(&self) -> Vec<DrivePart> {
        if self.parts.is_empty() {
            vec![DrivePart { msg_id: self.msg_id, size: self.size }]
        } else {
            self.parts.clone()
        }
    }
}

/// Maps a global file offset to the part that contains it and the offset
/// inside that part. A boundary offset belongs to the next part; an offset at
/// or past the end returns `None`.
fn locate_part(parts: &[DrivePart], offset: u64) -> Option<(usize, u64)> {
    let mut part_start = 0u64;
    for (index, part) in parts.iter().enumerate() {
        let size = part.size.max(0) as u64;
        let part_end = part_start + size;
        if offset < part_end {
            return Some((index, offset - part_start));
        }
        part_start = part_end;
    }
    None
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DriveTag {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub media_ids: Vec<String>,
    #[serde(default)]
    pub folder_paths: Vec<String>,
    pub created_at: i64,
    pub modified_at: i64,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DriveFolder {
    pub path: String,
    pub created_at: i64,
    pub modified_at: i64,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct DriveIndex {
    #[serde(default = "index_version")]
    pub version: u32,
    #[serde(default)]
    pub rev: u64,
    #[serde(default)]
    pub updated_at: i64,
    #[serde(default)]
    pub entries: Vec<DriveEntry>,
    #[serde(default)]
    pub tags: Vec<DriveTag>,
    #[serde(default)]
    pub folders: Vec<DriveFolder>,
}

const TOMBSTONE_TTL_MS: i64 = 30 * 24 * 60 * 60 * 1000;

fn index_cache_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(telegram_dir(app)?.join("index.json"))
}

fn read_local_index(app: &AppHandle) -> DriveIndex {
    index_cache_path(app)
        .ok()
        .and_then(|path| std::fs::read_to_string(path).ok())
        .and_then(|text| serde_json::from_str(&text).ok())
        .unwrap_or_default()
}

fn write_local_index(app: &AppHandle, index: &DriveIndex) -> Result<(), String> {
    let path = index_cache_path(app)?;
    let text = serde_json::to_string(index).map_err(|e| e.to_string())?;
    std::fs::write(path, text).map_err(|e| e.to_string())
}

fn merge_by<T, K, F>(local: &mut Vec<T>, remote: Vec<T>, key: F, modified: impl Fn(&T) -> i64)
where
    K: std::hash::Hash + Eq + Clone,
    F: Fn(&T) -> K,
{
    let mut map: std::collections::HashMap<K, T> = local.drain(..).map(|item| (key(&item), item)).collect();
    for item in remote {
        match map.get(&key(&item)) {
            Some(current) if modified(current) >= modified(&item) => {}
            _ => {
                map.insert(key(&item), item);
            }
        }
    }
    *local = map.into_values().collect();
}

/// Keeps the newest version of every entry, tag and folder.
fn merge_index(mut local: DriveIndex, remote: DriveIndex) -> DriveIndex {
    let cutoff = now_ms() - TOMBSTONE_TTL_MS;
    merge_by(&mut local.entries, remote.entries, |e| e.id.clone(), |e| e.modified_at);
    merge_by(&mut local.tags, remote.tags, |t| t.id.clone(), |t| t.modified_at);
    merge_by(&mut local.folders, remote.folders, |f| f.path.clone(), |f| f.modified_at);
    local.entries.retain(|e| !e.deleted || e.modified_at >= cutoff);
    local.tags.retain(|t| !t.deleted || t.modified_at >= cutoff);
    local.folders.retain(|f| !f.deleted || f.modified_at >= cutoff);
    local.rev = local.rev.max(remote.rev);
    local.updated_at = local.updated_at.max(remote.updated_at);
    local
}

async fn newest_index_message(client: &Client, peer: PeerRef) -> Result<Option<grammers_client::message::Message>, String> {
    let mut messages = client.iter_messages(peer).limit(INDEX_SCAN_LIMIT);
    while let Some(message) = messages.next().await.map_err(|e| e.to_string())? {
        if let Some(grammers_client::media::Media::Document(document)) = message.media() {
            if document.name() == Some(INDEX_FILE_NAME) {
                return Ok(Some(message));
            }
        }
    }
    Ok(None)
}

/// Loads the index: local cache first, then the newest copy in the channel.
#[tauri::command]
pub async fn tg_index_get(app: AppHandle) -> Result<DriveIndex, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let mut index = read_local_index(&app);
    if let Some(message) = newest_index_message(&client, peer).await? {
        let mut config = load_config(&app);
        if config.index_msg_id != Some(message.id()) {
            if let Some(media) = message.media() {
                // Only mark the message as synced once it was really merged;
                // a failed download must be retried on the next poll.
                if let Ok(bytes) = download_media_bytes(&client, &media).await {
                    if let Ok(remote) = serde_json::from_slice::<DriveIndex>(&bytes) {
                        index = merge_index(index, remote);
                        write_local_index(&app, &index)?;
                        config.index_msg_id = Some(message.id());
                        save_config(&app, &config)?;
                    }
                }
            }
        }
    }
    Ok(index)
}

async fn download_media_bytes(client: &Client, media: &grammers_client::media::Media) -> Result<Vec<u8>, String> {
    let mut bytes = Vec::new();
    let mut iter = client.iter_download(media);
    while let Some(chunk) = iter.next().await.map_err(|e| e.to_string())? {
        bytes.extend_from_slice(&chunk);
    }
    Ok(bytes)
}

/// Writes the index locally and uploads it to the channel.
#[tauri::command]
pub async fn tg_index_save(app: AppHandle, index: DriveIndex) -> Result<DriveIndex, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    save_index_remote(&app, &client, peer, index).await
}

async fn delete_channel_messages(client: &Client, peer: PeerRef, ids: Vec<i32>) -> Result<(), String> {
    use grammers_client::tl;

    if ids.is_empty() {
        return Ok(());
    }
    client
        .invoke(&tl::functions::channels::DeleteMessages {
            channel: peer.into(),
            id: ids,
        })
        .await
        .map(|_| ())
        .map_err(|e| e.to_string())
}

// ---------------------------------------------------------------------------
// Media helpers, upload, download, streaming
// ---------------------------------------------------------------------------

fn sanitize_file_name(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_' | ' ') { c } else { '_' })
        .collect();
    let trimmed = cleaned.trim().trim_matches('.').to_string();
    if trimmed.is_empty() { "file".into() } else { trimmed.chars().take(120).collect() }
}

fn kind_and_mime(name: &str) -> (String, String) {
    let ext = Path::new(name)
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    let (kind, mime) = match ext.as_str() {
        "jpg" | "jpeg" => ("image", "image/jpeg"),
        "png" => ("image", "image/png"),
        "gif" => ("image", "image/gif"),
        "webp" => ("image", "image/webp"),
        "bmp" => ("image", "image/bmp"),
        "tif" | "tiff" => ("image", "image/tiff"),
        "heic" => ("image", "image/heic"),
        "mp4" | "m4v" => ("video", "video/mp4"),
        "webm" => ("video", "video/webm"),
        "mkv" => ("video", "video/x-matroska"),
        "mov" => ("video", "video/quicktime"),
        "avi" => ("video", "video/x-msvideo"),
        "3gp" => ("video", "video/3gpp"),
        "mp3" => ("audio", "audio/mpeg"),
        "pdf" => ("file", "application/pdf"),
        "zip" => ("file", "application/zip"),
        "apk" => ("file", "application/vnd.android.package-archive"),
        _ => ("file", "application/octet-stream"),
    };
    (kind.to_string(), mime.to_string())
}

pub fn mime_for_name(name: &str) -> String {
    kind_and_mime(name).1
}

fn cache_kind_dir(app: &AppHandle, kind: &str) -> Result<PathBuf, String> {
    let base = crate::cache_dir(app)?;
    let dir = base.join(if kind == "thumb" { CACHE_THUMB_DIR } else { CACHE_MEDIA_DIR });
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

fn media_cache_path(app: &AppHandle, entry: &DriveEntry) -> Result<PathBuf, String> {
    Ok(cache_kind_dir(app, "media")?.join(format!(
        "{}-{}",
        entry.msg_id,
        sanitize_file_name(&entry.name)
    )))
}

fn thumb_cache_path(app: &AppHandle, entry: &DriveEntry) -> Result<PathBuf, String> {
    Ok(cache_kind_dir(app, "thumb")?.join(format!("{}.jpg", entry.msg_id)))
}

fn make_thumb(path: &Path) -> Option<PathBuf> {
    let image = image::ImageReader::open(path).ok()?.with_guessed_format().ok()?.decode().ok()?;
    let thumb = image.thumbnail(320, 320);
    let out = std::env::temp_dir().join(format!("vgallery-thumb-{}.jpg", now_ms()));
    thumb.save_with_format(&out, image::ImageFormat::Jpeg).ok()?;
    Some(out)
}

fn emit_progress(app: &AppHandle, phase: &str, name: &str, done: u64, total: u64) {
    let _ = app.emit(
        "vgallery:tg-progress",
        serde_json::json!({ "phase": phase, "name": name, "done": done, "total": total }),
    );
}

const PART_SIZE: u64 = 1900 * 1024 * 1024;

async fn upload_one(
    app: &AppHandle,
    client: &Client,
    peer: PeerRef,
    path: &Path,
    folder: &str,
) -> Result<DriveEntry, String> {
    use std::io::Read;

    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("file")
        .to_string();
    let size = std::fs::metadata(path).map_err(|e| e.to_string())?.len();
    let (kind, mime) = kind_and_mime(&name);
    emit_progress(app, "upload", &name, 0, size);

    let label = format!("#vgallery {}/{}", folder.trim_end_matches('/'), name);
    let part_count = if size == 0 { 1 } else { size.div_ceil(PART_SIZE) };
    let mut reader = std::fs::File::open(path).map_err(|e| e.to_string())?;
    let mut parts = Vec::new();
    let mut offset = 0u64;
    for index in 0..part_count {
        let part_size = (size - offset).min(PART_SIZE);
        let temp = telegram_dir(app)?.join(format!(
            "upload-part-{}-{}-{}.bin",
            std::process::id(),
            now_ms(),
            index
        ));
        {
            let mut out = std::fs::File::create(&temp).map_err(|e| e.to_string())?;
            std::io::copy(&mut (&mut reader).take(part_size), &mut out)
                .map_err(|e| e.to_string())?;
        }
        let uploaded = client.upload_file(&temp).await.map_err(|e| e.to_string())?;
        let _ = std::fs::remove_file(&temp);
        let caption = if part_count > 1 {
            format!("{label} (part {}/{})", index + 1, part_count)
        } else {
            label.clone()
        };
        let message = client
            .send_message(peer.clone(), InputMessage::new().text(caption).document(uploaded))
            .await
            .map_err(|e| e.to_string())?;
        parts.push(DrivePart { msg_id: message.id(), size: part_size as i64 });
        offset += part_size;
        emit_progress(app, "upload", &name, offset, size);
    }
    let first_msg_id = parts
        .first()
        .map(|part| part.msg_id)
        .ok_or_else(|| "Nothing was uploaded.".to_string())?;

    let mut thumb_msg_id = None;
    if kind == "image" {
        if let Some(thumb_path) = make_thumb(path) {
            if let Ok(uploaded_thumb) = client.upload_file(&thumb_path).await {
                if let Ok(thumb_msg) = client
                    .send_message(
                        peer,
                        InputMessage::new().text("#vgallery-thumb").document(uploaded_thumb),
                    )
                    .await
                {
                    thumb_msg_id = Some(thumb_msg.id());
                }
            }
            let _ = std::fs::remove_file(thumb_path);
        }
    }

    let (width, height) = if kind == "image" {
        image::image_dimensions(path).unwrap_or((0, 0))
    } else {
        (0, 0)
    };
    Ok(DriveEntry {
        id: format!("m{first_msg_id}"),
        folder: folder.to_string(),
        name,
        mime,
        kind,
        size: size as i64,
        msg_id: first_msg_id,
        parts,
        thumb_msg_id,
        width,
        height,
        created_at: now_ms(),
        modified_at: now_ms(),
        deleted: false,
    })
}

fn ensure_folder(index: &mut DriveIndex, path: &str) {
    let path = path.trim_end_matches('/');
    if path.is_empty() {
        return;
    }
    let mut current = String::new();
    for part in path.split('/').filter(|p| !p.is_empty()) {
        current.push('/');
        current.push_str(part);
        if !index.folders.iter().any(|f| f.path == current && !f.deleted) {
            index.folders.push(DriveFolder {
                path: current.clone(),
                created_at: now_ms(),
                modified_at: now_ms(),
                deleted: false,
            });
        }
    }
}

fn join_folder(folder: &str, sub: &str) -> String {
    let folder = folder.trim_end_matches('/');
    let sub = sub.trim_start_matches('/');
    if folder.is_empty() {
        format!("/{sub}")
    } else if sub.is_empty() {
        folder.to_string()
    } else {
        format!("{folder}/{sub}")
    }
}

/// Uploads files or whole folders into TeleDrive.
#[tauri::command]
pub async fn tg_upload(app: AppHandle, paths: Vec<String>, folder: String) -> Result<DriveIndex, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let mut index = read_local_index(&app);
    if index.version == 0 {
        index.version = 1;
    }
    let folder = if folder.trim().is_empty() { "/".to_string() } else { folder.trim().to_string() };

    let mut jobs: Vec<(PathBuf, String)> = Vec::new();
    for raw in &paths {
        let path = PathBuf::from(raw);
        if path.is_dir() {
            let base_name = path
                .file_name()
                .and_then(|n| n.to_str())
                .unwrap_or("Folder")
                .to_string();
            let root = join_folder(&folder, &base_name);
            ensure_folder(&mut index, &root);
            for entry in walkdir::WalkDir::new(&path).into_iter().filter_map(|e| e.ok()) {
                if entry.file_type().is_dir() {
                    let relative = entry
                        .path()
                        .strip_prefix(&path)
                        .map(|p| p.to_string_lossy().replace('\\', "/"))
                        .unwrap_or_default();
                    if !relative.is_empty() {
                        ensure_folder(&mut index, &join_folder(&root, &relative));
                    }
                } else if entry.file_type().is_file() {
                    let relative = entry
                        .path()
                        .strip_prefix(&path)
                        .map(|p| p.to_string_lossy().replace('\\', "/"))
                        .unwrap_or_default();
                    let parent = Path::new(&relative)
                        .parent()
                        .map(|p| p.to_string_lossy().replace('\\', "/"))
                        .unwrap_or_default();
                    jobs.push((entry.path().to_path_buf(), join_folder(&root, &parent)));
                }
            }
        } else if path.is_file() {
            jobs.push((path, folder.clone()));
        }
    }

    let mut replaced_messages = Vec::new();
    for (path, target) in jobs {
        let entry = upload_one(&app, &client, peer.clone(), &path, &target).await?;
        // The newest upload of a name replaces older copies in the same folder.
        for old in index
            .entries
            .iter_mut()
            .filter(|e| !e.deleted && e.folder == entry.folder && e.name == entry.name && e.id != entry.id)
        {
            old.deleted = true;
            old.modified_at = now_ms();
            for part in old.part_list() {
                replaced_messages.push(part.msg_id);
            }
            if let Some(thumb) = old.thumb_msg_id {
                replaced_messages.push(thumb);
            }
        }
        index.entries.push(entry);
    }
    // Persist the index first: deleting messages before it is saved would
    // leave entries pointing at parts that no longer exist.
    let saved = save_index_remote(&app, &client, peer.clone(), index).await?;
    if !replaced_messages.is_empty() {
        let _ = delete_channel_messages(&client, peer, replaced_messages).await;
    }
    Ok(saved)
}

async fn save_index_remote(
    app: &AppHandle,
    client: &Client,
    peer: PeerRef,
    mut index: DriveIndex,
) -> Result<DriveIndex, String> {
    if index.version == 0 {
        index.version = 1;
    }
    // Merge whatever another device uploaded since our last sync, so two PCs
    // uploading at once do not clobber each other's files.
    let mut config = load_config(app);
    let mut stale: Vec<i32> = config.index_msg_id.into_iter().collect();
    if let Ok(Some(message)) = newest_index_message(client, peer).await {
        if config.index_msg_id != Some(message.id()) {
            if let Some(media) = message.media() {
                if let Ok(bytes) = download_media_bytes(client, &media).await {
                    if let Ok(remote) = serde_json::from_slice::<DriveIndex>(&bytes) {
                        index = merge_index(index, remote);
                        stale.push(message.id());
                    }
                }
            }
        }
    }
    index.rev += 1;
    index.updated_at = now_ms();
    write_local_index(app, &index)?;
    let temp = telegram_dir(app)?.join(INDEX_FILE_NAME);
    std::fs::write(&temp, serde_json::to_string(&index).map_err(|e| e.to_string())?)
        .map_err(|e| e.to_string())?;
    let uploaded = client.upload_file(&temp).await.map_err(|e| e.to_string())?;
    let message = client
        .send_message(peer, InputMessage::new().text(INDEX_CAPTION).document(uploaded))
        .await
        .map_err(|e| e.to_string())?;
    config.index_msg_id = Some(message.id());
    save_config(app, &config)?;
    stale.sort_unstable();
    stale.dedup();
    stale.retain(|id| Some(*id) != config.index_msg_id);
    if !stale.is_empty() {
        let _ = delete_channel_messages(client, peer, stale).await;
    }
    let _ = std::fs::remove_file(temp);
    Ok(index)
}

/// Downloads a TeleDrive file into the local cache and returns its path.
#[tauri::command]
pub async fn tg_download(app: AppHandle, id: String) -> Result<String, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let entry = read_local_index(&app)
        .entries
        .into_iter()
        .find(|e| e.id == id && !e.deleted)
        .ok_or_else(|| "That file is no longer in TeleDrive.".to_string())?;
    let path = media_cache_path(&app, &entry)?;
    if path.exists() && std::fs::metadata(&path).map(|m| m.len() as i64 == entry.size).unwrap_or(false) {
        return Ok(path.to_string_lossy().to_string());
    }

    // Unique temp name (two downloads of one entry must not collide) and a
    // sweep of stale leftovers from failed downloads.
    if let Ok(dir) = cache_kind_dir(&app, "media") {
        for leftover in std::fs::read_dir(dir).into_iter().flatten().flatten() {
            let path = leftover.path();
            if path.extension().and_then(|ext| ext.to_str()) != Some("part") {
                continue;
            }
            let stale = leftover
                .metadata()
                .ok()
                .and_then(|meta| meta.modified().ok())
                .and_then(|time| time.elapsed().ok())
                .map(|age| age.as_secs() > 3600)
                .unwrap_or(false);
            if stale {
                let _ = std::fs::remove_file(path);
            }
        }
    }
    let temp = path.with_extension(format!("{}.part", now_ms()));
    {
        use std::io::Write;
        let mut file = std::fs::File::create(&temp).map_err(|e| e.to_string())?;
        let mut done = 0u64;
        for part in entry.part_list() {
            let message = client
                .get_messages_by_id(peer.clone(), &[part.msg_id])
                .await
                .map_err(|e| e.to_string())?
                .into_iter()
                .flatten()
                .next()
                .ok_or_else(|| "A part of this file was deleted in Telegram.".to_string())?;
            let media = message.media().ok_or_else(|| "That message has no file.".to_string())?;
            let mut iter = client.iter_download(&media);
            while let Some(chunk) = iter.next().await.map_err(|e| e.to_string())? {
                file.write_all(&chunk).map_err(|e| e.to_string())?;
                done += chunk.len() as u64;
                emit_progress(&app, "download", &entry.name, done, entry.size as u64);
            }
        }
    }
    std::fs::rename(&temp, &path).map_err(|e| e.to_string())?;
    Ok(path.to_string_lossy().to_string())
}

/// Downloads the Telegram thumbnail of an entry (generated at upload).
#[tauri::command]
pub async fn tg_thumb(app: AppHandle, id: String) -> Result<String, String> {
    let entry = read_local_index(&app)
        .entries
        .into_iter()
        .find(|e| e.id == id && !e.deleted)
        .ok_or_else(|| "That file is no longer in TeleDrive.".to_string())?;
    let path = thumb_cache_path(&app, &entry)?;
    if path.exists() {
        return Ok(path.to_string_lossy().to_string());
    }
    let thumb_msg_id = entry
        .thumb_msg_id
        .ok_or_else(|| "No thumbnail for this file.".to_string())?;
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let message = client
        .get_messages_by_id(peer, &[thumb_msg_id])
        .await
        .map_err(|e| e.to_string())?
        .into_iter()
        .flatten()
        .next()
        .ok_or_else(|| "The thumbnail message was deleted.".to_string())?;
    let media = message.media().ok_or_else(|| "The thumbnail is missing.".to_string())?;
    let bytes = download_media_bytes(&client, &media).await?;
    std::fs::write(&path, bytes).map_err(|e| e.to_string())?;
    Ok(path.to_string_lossy().to_string())
}

/// Marks entries deleted and removes their messages from the channel.
#[tauri::command]
pub async fn tg_delete(app: AppHandle, ids: Vec<String>) -> Result<DriveIndex, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let mut index = read_local_index(&app);
    let mut messages = Vec::new();
    for entry in index.entries.iter_mut().filter(|e| ids.contains(&e.id) && !e.deleted) {
        entry.deleted = true;
        entry.modified_at = now_ms();
        for part in entry.part_list() {
            messages.push(part.msg_id);
        }
        if let Some(thumb) = entry.thumb_msg_id {
            messages.push(thumb);
        }
    }
    if messages.is_empty() {
        return Ok(index);
    }
    // Save the tombstones before deleting, so a failed save never leaves
    // entries pointing at removed messages.
    let saved = save_index_remote(&app, &client, peer.clone(), index).await?;
    delete_channel_messages(&client, peer, messages).await?;
    Ok(saved)
}

/// Clears every cached TeleDrive file and thumbnail.
#[tauri::command]
pub async fn tg_cache_clear(app: AppHandle) -> Result<(), String> {
    for kind in ["media", "thumb"] {
        let dir = cache_kind_dir(&app, kind)?;
        for entry in std::fs::read_dir(&dir).map_err(|e| e.to_string())?.flatten() {
            let _ = std::fs::remove_file(entry.path());
        }
    }
    Ok(())
}

/// Bytes used by cached TeleDrive files and thumbnails.
#[tauri::command]
pub async fn tg_cache_size(app: AppHandle) -> Result<u64, String> {
    let mut total = 0u64;
    for kind in ["media", "thumb"] {
        let dir = cache_kind_dir(&app, kind)?;
        total += walkdir::WalkDir::new(dir)
            .into_iter()
            .filter_map(|entry| entry.ok())
            .filter(|entry| entry.file_type().is_file())
            .filter_map(|entry| entry.metadata().ok())
            .map(|metadata| metadata.len())
            .sum::<u64>();
    }
    Ok(total)
}

// ---------------------------------------------------------------------------
// Streaming (served by the `tgstream` URI scheme in lib.rs)
// ---------------------------------------------------------------------------

pub struct StreamPiece {
    pub bytes: Vec<u8>,
    pub start: u64,
    pub total: u64,
}

/// Reads `want` bytes at `start` from one Telegram message.
async fn stream_message_range(
    client: &Client,
    peer: PeerRef,
    msg_id: i32,
    start: u64,
    want: u64,
) -> Result<Vec<u8>, String> {
    let message = client
        .get_messages_by_id(peer, &[msg_id])
        .await
        .map_err(|e| e.to_string())?
        .into_iter()
        .flatten()
        .next()
        .ok_or_else(|| "That message was deleted in Telegram.".to_string())?;
    let media = message.media().ok_or_else(|| "That message has no file.".to_string())?;
    if want == 0 {
        return Ok(Vec::new());
    }

    let chunk = STREAM_CHUNK as u64;
    let skip = start / chunk;
    let mut offset_in_chunk = (start % chunk) as usize;
    let mut iter = client
        .iter_download(&media)
        .chunk_size(STREAM_CHUNK)
        .skip_chunks(skip as i32);
    let mut bytes = Vec::with_capacity(want as usize);
    while (bytes.len() as u64) < want {
        let Some(data) = iter.next().await.map_err(|e| e.to_string())? else {
            break;
        };
        let slice = &data[offset_in_chunk.min(data.len())..];
        let remaining = want - bytes.len() as u64;
        let take = slice.len().min(remaining as usize);
        bytes.extend_from_slice(&slice[..take]);
        offset_in_chunk = 0;
    }
    Ok(bytes)
}

/// Reads up to `want` bytes at `start` across every part of a file, so a file
/// split at Telegram's 2 GB limit still plays as one video.
pub async fn stream_range(
    app: &AppHandle,
    msg_id: i32,
    start: u64,
    want: u64,
) -> Result<StreamPiece, String> {
    let client = authorized_client(app).await?;
    let (peer, _) = ensure_channel(app).await?;

    let entry = read_local_index(app)
        .entries
        .into_iter()
        .find(|e| !e.deleted && (e.msg_id == msg_id || e.parts.iter().any(|p| p.msg_id == msg_id)));
    let parts = match &entry {
        Some(entry) => entry.part_list(),
        None => {
            // Not indexed (yet): treat the id as a single message.
            let bytes = stream_message_range(&client, peer, msg_id, start, want).await?;
            return Ok(StreamPiece { bytes, start, total: start + want });
        }
    };
    let total: u64 = parts.iter().map(|part| part.size.max(0) as u64).sum();
    let Some((first, local_start)) = locate_part(&parts, start) else {
        return Ok(StreamPiece { bytes: Vec::new(), start, total });
    };

    let mut bytes = Vec::new();
    let mut local = local_start;
    for part in &parts[first..] {
        if bytes.len() as u64 >= want {
            break;
        }
        let part_size = part.size.max(0) as u64;
        let remaining = want - bytes.len() as u64;
        let here = remaining.min(part_size - local);
        let piece = stream_message_range(&client, peer.clone(), part.msg_id, local, here).await?;
        // A short read means the data ended early; continuing would serve the
        // next part at the wrong global offset.
        if piece.len() as u64 != here {
            return Err("Telegram returned an incomplete part.".to_string());
        }
        bytes.extend_from_slice(&piece);
        local = 0;
    }
    Ok(StreamPiece { bytes, start, total })
}

/// The `tgstream` handler in lib.rs: parses `Range: bytes=a-b` style headers.
pub fn parse_range_start(header: &str) -> Option<(u64, Option<u64>)> {
    let spec = header.trim().strip_prefix("bytes=")?;
    let (start, end) = spec.split_once('-')?;
    let start: u64 = start.trim().parse().ok()?;
    let end = end.trim();
    let end = if end.is_empty() {
        None
    } else {
        Some(end.parse::<u64>().ok()?)
    };
    if let Some(end) = end {
        if end < start {
            return None;
        }
    }
    Some((start, end))
}

/// Builds the HTTP response for `http://tgstream.localhost/<msg_id>/<name>`.
pub async fn scheme_response(
    app: &AppHandle,
    uri: &tauri::http::Uri,
    range_header: Option<&str>,
) -> Result<tauri::http::Response<Vec<u8>>, String> {
    use tauri::http::{header, Response, StatusCode};

    let path = uri.path().trim_start_matches('/');
    let (id_part, name) = match path.split_once('/') {
        Some((id, name)) => (id, name),
        None => (path, "file"),
    };
    let msg_id: i32 = id_part
        .parse()
        .map_err(|_| "Bad TeleDrive stream id.".to_string())?;
    let mime = mime_for_name(name);

    // Suffix ranges ("bytes=-500") need the total size, so probe one byte first.
    let suffix = range_header
        .and_then(|header| header.trim().strip_prefix("bytes=-"))
        .and_then(|value| value.trim().parse::<u64>().ok());
    let (start, requested_end) = if let Some(length) = suffix {
        let probe = stream_range(app, msg_id, 0, 1).await?;
        let total = probe.total;
        (total.saturating_sub(length), Some(total.saturating_sub(1)))
    } else {
        range_header.and_then(parse_range_start).unwrap_or((0, None))
    };
    let want = requested_end
        .map(|end| end.saturating_sub(start) + 1)
        .unwrap_or(STREAM_MAX_BYTES as u64)
        .min(STREAM_MAX_BYTES as u64);

    let piece = stream_range(app, msg_id, start, want).await?;
    if piece.bytes.is_empty() && start >= piece.total {
        return Response::builder()
            .status(StatusCode::RANGE_NOT_SATISFIABLE)
            .header(header::CONTENT_RANGE, format!("bytes */{}", piece.total))
            .body(Vec::new())
            .map_err(|e| e.to_string());
    }

    let end = piece.start + piece.bytes.len() as u64;
    let mut builder = Response::builder()
        .header(header::CONTENT_TYPE, mime)
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CONTENT_LENGTH, piece.bytes.len())
        .header(header::CACHE_CONTROL, "no-store");
    // A plain GET of a big file is still only a window, so it must not claim
    // 200 OK for the whole resource.
    if range_header.is_some() || end < piece.total {
        builder = builder
            .status(StatusCode::PARTIAL_CONTENT)
            .header(
                header::CONTENT_RANGE,
                format!("bytes {}-{}/{}", piece.start, end.saturating_sub(1), piece.total),
            );
    } else {
        builder = builder.status(StatusCode::OK);
    }
    builder.body(piece.bytes).map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn about_carries_the_marker() {
        assert!(CHANNEL_ABOUT.contains(CHANNEL_MARK));
    }

    #[test]
    fn range_header_parses() {
        assert_eq!(parse_range_start("bytes=0-1023"), Some((0, Some(1023))));
        assert_eq!(parse_range_start("bytes=1024-"), Some((1024, None)));
        assert_eq!(parse_range_start("bytes=5-4"), None);
        assert_eq!(parse_range_start("nonsense"), None);
    }

    #[test]
    fn merge_keeps_the_newest_entry() {
        let older = DriveEntry {
            id: "a".into(),
            folder: "/".into(),
            name: "old.jpg".into(),
            mime: "image/jpeg".into(),
            kind: "image".into(),
            size: 1,
            msg_id: 1,
            parts: Vec::new(),
            thumb_msg_id: None,
            width: 0,
            height: 0,
            created_at: 1,
            modified_at: 1,
            deleted: false,
        };
        let mut newer = older.clone();
        newer.modified_at = 5;
        newer.name = "new.jpg".into();
        let local = DriveIndex { version: 1, entries: vec![older], ..Default::default() };
        let remote = DriveIndex { version: 1, entries: vec![newer], ..Default::default() };
        let merged = merge_index(local, remote);
        assert_eq!(merged.entries.len(), 1);
        assert_eq!(merged.entries[0].name, "new.jpg");
    }
}

#[cfg(test)]
mod part_tests {
    use super::*;

    fn entry(msg_id: i32, size: i64, parts: Vec<DrivePart>) -> DriveEntry {
        DriveEntry {
            id: format!("m{msg_id}"),
            folder: "/".into(),
            name: "clip.mp4".into(),
            mime: "video/mp4".into(),
            kind: "video".into(),
            size,
            msg_id,
            parts,
            thumb_msg_id: None,
            width: 0,
            height: 0,
            created_at: 0,
            modified_at: 0,
            deleted: false,
        }
    }

    #[test]
    fn older_entries_are_one_part() {
        let parts = entry(7, 1234, Vec::new()).part_list();
        assert_eq!(parts.len(), 1);
        assert_eq!(parts[0].msg_id, 7);
        assert_eq!(parts[0].size, 1234);
    }

    #[test]
    fn split_entries_keep_every_part_in_order() {
        let parts = entry(
            1,
            3_800_000_000,
            vec![
                DrivePart { msg_id: 1, size: 1_900_000_000 },
                DrivePart { msg_id: 2, size: 1_900_000_000 },
            ],
        )
        .part_list();
        assert_eq!(parts.iter().map(|p| p.msg_id).collect::<Vec<_>>(), vec![1, 2]);
        assert_eq!(parts.iter().map(|p| p.size).sum::<i64>(), 3_800_000_000);
    }

    const PART: i64 = 1_900 * 1024 * 1024; // 1.9 GB

    fn four_parts() -> Vec<DrivePart> {
        (0..4)
            .map(|i| DrivePart { msg_id: i + 1, size: PART })
            .collect()
    }

    #[test]
    fn locate_part_inside_the_first_part() {
        assert_eq!(locate_part(&four_parts(), 0), Some((0, 0)));
        assert_eq!(locate_part(&four_parts(), 1234), Some((0, 1234)));
    }

    #[test]
    fn locate_part_exactly_on_a_boundary_belongs_to_the_next_part() {
        let parts = four_parts();
        assert_eq!(locate_part(&parts, PART as u64), Some((1, 0)));
        assert_eq!(locate_part(&parts, (PART * 2) as u64), Some((2, 0)));
    }

    #[test]
    fn locate_part_deep_inside_part_three() {
        let parts = four_parts();
        let offset = (PART * 3 + 987_654) as u64;
        assert_eq!(locate_part(&parts, offset), Some((3, 987_654)));
    }

    #[test]
    fn locate_part_at_the_total_is_none() {
        let parts = four_parts();
        assert_eq!(locate_part(&parts, (PART * 4) as u64), None);
    }

    #[test]
    fn locate_part_past_the_total_is_none() {
        let parts = four_parts();
        assert_eq!(locate_part(&parts, (PART * 4 + 1) as u64), None);
    }

    #[test]
    fn newer_remote_tombstone_beats_older_local_entry() {
        let now = now_ms();
        let mut alive = entry(1, 10, Vec::new());
        alive.modified_at = now - 2_000;
        let mut tombstone = alive.clone();
        tombstone.deleted = true;
        tombstone.modified_at = now - 1_000;
        let local = DriveIndex { version: 1, entries: vec![alive], ..Default::default() };
        let remote = DriveIndex { version: 1, entries: vec![tombstone], ..Default::default() };
        let merged = merge_index(local, remote);
        assert_eq!(merged.entries.len(), 1);
        assert!(merged.entries[0].deleted);
        assert_eq!(merged.entries[0].modified_at, now - 1_000);
    }

    #[test]
    fn old_tombstones_are_purged_and_recent_ones_kept() {
        let now = now_ms();
        let mut old = entry(1, 10, Vec::new());
        old.deleted = true;
        old.modified_at = now - TOMBSTONE_TTL_MS - 1;
        let mut recent = entry(2, 10, Vec::new());
        recent.deleted = true;
        recent.modified_at = now - 1_000;
        let mut alive = entry(3, 10, Vec::new());
        alive.modified_at = 1; // very old, but still alive: never purged
        let local = DriveIndex { version: 1, entries: vec![old, recent, alive], ..Default::default() };
        let merged = merge_index(local, DriveIndex::default());
        let ids: Vec<_> = merged.entries.iter().map(|e| e.id.as_str()).collect();
        assert!(!ids.contains(&"m1"), "tombstone older than 30 days should be purged");
        assert!(ids.contains(&"m2"), "recent tombstone should be kept");
        assert!(ids.contains(&"m3"), "alive entries are never purged");
    }
}
