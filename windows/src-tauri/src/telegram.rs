//! TeleDrive: a Telegram-backed photo/video library.
//!
//! One broadcast channel ("VGallery Drive") holds the media as documents and a
//! pinned JSON index. The index is the source of truth for folders, tags and
//! file metadata, so Windows and Android signed into the same Telegram account
//! see exactly the same library.

use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

use base64::Engine;
use grammers_client::{
    client::{LoginToken, PasswordToken, SignInError},
    media::{Media, Uploaded},
    message::{InputMessage, Message},
    session::{
        storages::SqliteSession,
        types::{PeerAuth, PeerId, PeerRef},
        updates::UpdatesLike,
        Session as _,
    },
    Client, InvocationError, SenderPool,
};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager};

const CHANNEL_TITLE: &str = "VGallery Drive";
const CHANNEL_ABOUT: &str = "VGallery TeleDrive storage. Do not delete messages here. #vgallery-teledrive-v1";
#[cfg(test)]
const CHANNEL_MARK: &str = "#vgallery-teledrive-v1";
const INDEX_FILE_NAME: &str = "vgallery-indice.json";
const INDEX_CAPTION: &str = "#vgallery-teledrive-v1 index";
/// History fallback when the pinned index message is not available.
const INDEX_SCAN_LIMIT: usize = 1000;
/// Messages above the pinned index searched for a newer, unpinned copy.
const INDEX_RECENT_SCAN: usize = 50;
/// Attempts for one Telegram call before the error is reported.
const RETRY_ATTEMPTS: usize = 4;
/// A FLOOD_WAIT longer than this is not worth waiting out inside the app.
const FLOOD_WAIT_CAP_SECS: u64 = 60;
/// Leftover upload part files older than this are removed on the next upload.
const UPLOAD_PART_TTL_SECS: u64 = 60 * 60;
/// grammers-client asserts chunk sizes in `MIN_CHUNK_SIZE..=MAX_CHUNK_SIZE` (512 KiB), so
/// asking for more would panic inside the stream handler at runtime.
const STREAM_CHUNK: i32 = 512 * 1024;
const STREAM_MAX_BYTES: usize = 8 * 1024 * 1024;
/// A plain GET of an image (an `<img>` sends no Range) is served whole when the
/// indexed file fits: a windowed 206 response would truncate the picture.
const IMAGE_FULL_MAX_BYTES: u64 = 40 * 1024 * 1024;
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
    /// True when the user picked the channel by hand (Settings): it is then
    /// never swapped for the automatically chosen "VGallery Drive".
    #[serde(default)]
    channel_manual: bool,
    /// Index messages whose content is already merged here (newest last), so
    /// a concurrent upload from another device is never skipped or re-read.
    #[serde(default)]
    merged_index_msgs: Vec<i32>,
}

/// How many merged index message ids are remembered.
const MERGED_INDEX_MSGS_KEEP: usize = 40;
/// How many recent index copies one sync merges (Android merges 10 too).
const INDEX_MERGE_MAX: usize = 10;
/// The cheap "did anything change in the channel" probe is trusted this long;
/// after that a full check runs anyway.
const PROBE_TRUST_SECS: u64 = 45;
/// How long the automatically chosen channel is trusted before the choice is
/// re-evaluated (a second "VGallery Drive" may have appeared on another device).
const CHANNEL_RECHECK_SECS: u64 = 10 * 60;
/// TDLib (Android) shifts server message ids by 20 bits; an old Android index
/// holds them unshifted-in-storage as multiples of this.
const TD_SERVER_ID_MULTIPLIER: i64 = 1 << 20;

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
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

/// Atomically replaces `to` with `from` (Windows rename refuses to overwrite).
fn replace_file(from: &Path, to: &Path) -> Result<(), String> {
    #[cfg(windows)]
    {
        use std::os::windows::ffi::OsStrExt;
        use windows::core::PCWSTR;
        use windows::Win32::Storage::FileSystem::{
            MoveFileExW, MOVEFILE_REPLACE_EXISTING, MOVEFILE_WRITE_THROUGH,
        };

        let from_w: Vec<u16> = from.as_os_str().encode_wide().chain(std::iter::once(0)).collect();
        let to_w: Vec<u16> = to.as_os_str().encode_wide().chain(std::iter::once(0)).collect();
        unsafe {
            MoveFileExW(
                PCWSTR(from_w.as_ptr()),
                PCWSTR(to_w.as_ptr()),
                MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH,
            )
        }
        .map_err(|e| e.to_string())
    }
    #[cfg(not(windows))]
    {
        std::fs::rename(from, to).map_err(|e| e.to_string())
    }
}

/// Writes via a temp file and keeps the previous contents as `.bak`, so a
/// crash mid-write can never leave a truncated index or config behind.
fn write_atomic(path: &Path, text: &str) -> Result<(), String> {
    // Unique temp so two writers never share one file.
    let tmp = path.with_extension(format!("{}.tmp", std::process::id()));
    std::fs::write(&tmp, text).map_err(|e| e.to_string())?;
    if path.exists() {
        let bak = path.with_extension("bak");
        let _ = std::fs::copy(path, &bak);
    }
    replace_file(&tmp, path)
}

/// Reads the config, falling back to the `.bak` copy if the main file is
/// caught mid-write or corrupted.
fn load_config(app: &AppHandle) -> StoredConfig {
    let Ok(path) = config_path(app) else {
        return StoredConfig::default();
    };
    for candidate in [path.clone(), path.with_extension("bak")] {
        if let Ok(text) = std::fs::read_to_string(&candidate) {
            if let Ok(config) = serde_json::from_str(&text) {
                return config;
            }
        }
    }
    StoredConfig::default()
}

fn save_config(app: &AppHandle, config: &StoredConfig) -> Result<(), String> {
    let path = config_path(app)?;
    let text = serde_json::to_string_pretty(config).map_err(|e| e.to_string())?;
    write_atomic(&path, &text)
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

/// The in-flight QR login token, kept so polls do not rebuild it.
#[derive(Default)]
struct QrLogin {
    token: Vec<u8>,
    expires: i64,
}

#[derive(Default)]
struct TgInner {
    client: Option<Client>,
    /// Same session the client uses; kept to change the home DC after a QR migration.
    session: Option<Arc<SqliteSession>>,
    api_id: i32,
    api_hash: String,
    login_token: Option<LoginToken>,
    password_token: Option<PasswordToken>,
    peer: Option<PeerRef>,
    qr: Option<QrLogin>,
    /// Set when Telegram sends `updateLoginToken` (the QR code was scanned).
    login_seen: Option<Arc<AtomicBool>>,
    /// When the automatic channel choice was last verified against Telegram.
    channel_checked: Option<std::time::Instant>,
}

/// What the channel looked like at the last full index sync: when it is
/// unchanged, a poll costs two small requests instead of a full scan.
struct SyncProbe {
    top_message: i32,
    pinned: Option<i32>,
    at: std::time::Instant,
}

/// Telegram connection shared by every TeleDrive command.
#[derive(Default)]
pub struct TelegramState {
    inner: tokio::sync::Mutex<TgInner>,
    probe: std::sync::Mutex<Option<SyncProbe>>,
    /// Serializes index read-merge-write cycles (poll, save, upload, delete) so
    /// two commands cannot merge the same remote copy and overwrite each other.
    index_lock: tokio::sync::Mutex<()>,
}

fn valid_api_hash(hash: &str) -> bool {
    let hash = hash.trim();
    hash.len() == 32 && hash.chars().all(|c| c.is_ascii_hexdigit())
}

/// True when an update batch carries `updateLoginToken`: the QR code was
/// scanned and the next export will complete (or ask for the 2FA password).
fn updates_contain_login_token(updates: &grammers_client::tl::enums::Updates) -> bool {
    use grammers_client::tl::enums::{Update, Updates};
    let contains = |list: &[Update]| list.iter().any(|item| matches!(item, Update::LoginToken));
    match updates {
        Updates::UpdateShort(short) => matches!(short.update, Update::LoginToken),
        Updates::Updates(list) => contains(&list.updates),
        Updates::Combined(list) => contains(&list.updates),
        _ => false,
    }
}

/// True when an update batch says a channel's messages changed (a new upload
/// or index from another device): the UI syncs at once instead of waiting.
fn updates_touch_channel(updates: &grammers_client::tl::enums::Updates) -> bool {
    use grammers_client::tl::enums::{Update, Updates};
    let hit = |item: &Update| {
        matches!(
            item,
            Update::NewChannelMessage(_)
                | Update::EditChannelMessage(_)
                | Update::DeleteChannelMessages(_)
                | Update::PinnedChannelMessages(_)
        )
    };
    match updates {
        Updates::UpdateShort(short) => hit(&short.update),
        Updates::Updates(list) => list.updates.iter().any(hit),
        Updates::Combined(list) => list.updates.iter().any(hit),
        _ => false,
    }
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
    let session = Arc::new(
        SqliteSession::open(&session_path)
            .await
            .map_err(|e| format!("Could not open the Telegram session: {e}"))?,
    );
    let pool = SenderPool::new(session.clone(), api_id);
    let client = Client::new(pool.handle);

    // Nothing else consumes the update stream, and the QR login watches it for
    // `updateLoginToken`, so keep draining it (otherwise the bounded channel fills).
    let login_seen = Arc::new(AtomicBool::new(false));
    {
        let mut updates = pool.updates;
        let flag = login_seen.clone();
        let notifier = app.clone();
        tauri::async_runtime::spawn(async move {
            while let Some(update) = updates.recv().await {
                if let UpdatesLike::Updates(updates) = &update {
                    if updates_contain_login_token(updates) {
                        flag.store(true, Ordering::Relaxed);
                    }
                    // Telegram pushes channel changes: tell the UI right away.
                    // (The poll stays as the fallback if no push arrives.)
                    if updates_touch_channel(updates) {
                        let _ = notifier.emit("vgallery:tg-changed", ());
                    }
                }
            }
        });
    }
    tauri::async_runtime::spawn(pool.runner.run());

    inner.client = Some(client.clone());
    inner.session = Some(session);
    inner.api_id = api_id;
    inner.api_hash = api_hash;
    inner.login_seen = Some(login_seen);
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
// Retries (Telegram answers FLOOD_WAIT, drops connections, expires file refs)
// ---------------------------------------------------------------------------

/// Seconds Telegram asked us to wait, when the error is a FLOOD_WAIT.
fn flood_wait_secs(error: &InvocationError) -> Option<u32> {
    match error {
        InvocationError::Rpc(rpc) if rpc.name == "FLOOD_WAIT" => Some(rpc.value.unwrap_or(1)),
        _ => None,
    }
}

/// Errors worth retrying: server-side failures, floods and broken connections.
fn is_retryable(error: &InvocationError) -> bool {
    match error {
        InvocationError::Rpc(rpc) => {
            rpc.code >= 500
                || rpc.name == "FLOOD_WAIT"
                || matches!(
                    rpc.name.as_str(),
                    "RPC_CALL_FAIL" | "INTERDC_CALL_ERROR" | "RPC_MCGET_FAIL" | "NO_WORKERS_LEFT"
                )
        }
        InvocationError::Io(_) | InvocationError::Transport(_) | InvocationError::Deserialize(_) => true,
        _ => false,
    }
}

/// The media's file reference went stale; re-fetching the message renews it.
fn is_file_reference_error(error: &InvocationError) -> bool {
    error.is("FILE_REFERENCE_*")
}

/// Sleeps before the next attempt; `false` means the error is final.
async fn backoff(error: &InvocationError, attempt: usize) -> bool {
    if attempt >= RETRY_ATTEMPTS {
        return false;
    }
    let delay = if let Some(secs) = flood_wait_secs(error) {
        Duration::from_secs(u64::from(secs).min(FLOOD_WAIT_CAP_SECS))
    } else if is_retryable(error) || is_file_reference_error(error) {
        Duration::from_millis(500 * attempt as u64)
    } else {
        return false;
    };
    tokio::time::sleep(delay).await;
    true
}

/// Runs a raw TL request, retrying transient failures.
async fn invoke_retry<R: grammers_client::tl::RemoteCall>(
    client: &Client,
    request: &R,
) -> Result<R::Return, String> {
    let mut attempt = 0;
    loop {
        match client.invoke(request).await {
            Ok(value) => return Ok(value),
            Err(error) => {
                attempt += 1;
                if !backoff(&error, attempt).await {
                    return Err(error.to_string());
                }
            }
        }
    }
}

/// Sends a message, retrying transient failures.
async fn send_message_retry(
    client: &Client,
    peer: PeerRef,
    message: InputMessage,
) -> Result<Message, String> {
    let mut attempt = 0;
    loop {
        match client.send_message(peer.clone(), message.clone()).await {
            Ok(sent) => return Ok(sent),
            Err(error) => {
                attempt += 1;
                if !backoff(&error, attempt).await {
                    return Err(error.to_string());
                }
            }
        }
    }
}

/// Uploads a file, retrying transient failures (io errors hide the reason).
async fn upload_file_retry(client: &Client, path: &Path) -> Result<Uploaded, String> {
    let mut attempt = 0;
    loop {
        match client.upload_file(path).await {
            Ok(uploaded) => return Ok(uploaded),
            Err(error) => {
                attempt += 1;
                if attempt >= RETRY_ATTEMPTS {
                    return Err(format!("Upload failed: {error}"));
                }
                tokio::time::sleep(Duration::from_secs(attempt as u64)).await;
            }
        }
    }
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
    let sealed = protect_secret(&api_hash)?;
    if unprotect_secret(&sealed).ok().as_deref() != Some(api_hash.as_str()) {
        return Err("Windows could not protect the api_hash. Try again.".to_string());
    }
    config.api_hash = sealed;
    // A different key means the old session belongs to another app id.
    let state = app.state::<TelegramState>();
    {
        let mut inner = state.inner.lock().await;
        if inner.client.is_some() && inner.api_id.to_string() != config.api_id {
            if let Some(client) = inner.client.take() {
                client.disconnect();
            }
            inner.peer = None;
            inner.qr = None;
        }
        inner.api_hash = api_hash;
    }
    config.channel_id = None;
    config.channel_hash = None;
    config.channel_title = None;
    config.channel_manual = false;
    config.index_msg_id = None;
    config.merged_index_msgs.clear();
    save_config(&app, &config)?;
    tg_status(app).await
}

/// The status as far as the saved config alone can tell, with no network call: a channel that
/// was picked or created before means the account was connected on this install. Used to paint
/// the TeleDrive tab at once while a long upload keeps the Telegram connection busy.
fn local_status(config: &StoredConfig) -> TgStatus {
    TgStatus {
        api_id: config.api_id.clone(),
        api_hash_set: !config.api_hash.is_empty(),
        authorized: !config.api_id.is_empty() && config.channel_id.is_some(),
        user_name: None,
        channel_title: config.channel_title.clone(),
    }
}

/// Instant, offline status (see [`local_status`]). Reads never wait on an upload.
#[tauri::command]
pub fn tg_status_local(app: AppHandle) -> TgStatus {
    local_status(&load_config(&app))
}

/// The cached index on disk, with no Telegram round trip (never waits on an upload).
#[tauri::command]
pub fn tg_index_local(app: AppHandle) -> DriveIndex {
    let mut index = read_local_index(&app);
    if index.version == 0 {
        index.version = 1;
    }
    index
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
        Ok(_) => {
            state.inner.lock().await.qr = None;
            Ok(TgLoginStep { step: "done".into(), hint: None })
        }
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
        Ok(_) => {
            state.inner.lock().await.qr = None;
            Ok(TgLoginStep { step: "done".into(), hint: None })
        }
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
    inner.qr = None;
    inner.channel_checked = None;
    let mut config = load_config(&app);
    config.channel_id = None;
    config.channel_hash = None;
    config.channel_title = None;
    config.channel_manual = false;
    forget_channel_cache(&app, &state, &mut config);
    save_config(&app, &config)?;
    Ok(())
}

// ---------------------------------------------------------------------------
// QR-code login (alternative to the phone + code flow)
// ---------------------------------------------------------------------------

/// What the sign-in card needs to draw the QR code and decide what comes next.
#[derive(Clone, Serialize)]
pub struct TgQrStep {
    /// `tg://login?token=...`, encoded as the QR image.
    pub url: String,
    /// Unix time (seconds) when Telegram rotates the token.
    pub expires: i64,
    /// `pending` | `scanned` | `password` | `done`.
    pub state: String,
}

fn qr_step(state: &str) -> TgQrStep {
    TgQrStep { url: String::new(), expires: 0, state: state.to_string() }
}

/// Telegram expects the token as unpadded base64url.
fn qr_url(token: &[u8]) -> String {
    format!(
        "tg://login?token={}",
        base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(token)
    )
}

/// One poll of the QR login: exports the token, follows DC migrations and
/// reports whether the code is still waiting, scanned, needs 2FA or is done.
async fn qr_poll_once(
    client: &Client,
    state: &TelegramState,
    api_id: i32,
    api_hash: &str,
) -> Result<TgQrStep, String> {
    // A token from a previous export only needs importing on its DC.
    let mut import: Option<(i32, Vec<u8>)> = None;
    for _ in 0..4 {
        let result = if let Some((dc_id, token)) = import.take() {
            client
                .invoke_in_dc(dc_id, &grammers_client::tl::functions::auth::ImportLoginToken { token })
                .await
        } else {
            client
                .invoke(&grammers_client::tl::functions::auth::ExportLoginToken {
                    api_id,
                    api_hash: api_hash.to_string(),
                    except_ids: Vec::new(),
                })
                .await
        };
        match result {
            Ok(grammers_client::tl::enums::auth::LoginToken::Success(_)) => {
                let mut inner = state.inner.lock().await;
                inner.qr = None;
                return Ok(qr_step("done"));
            }
            Ok(grammers_client::tl::enums::auth::LoginToken::MigrateTo(migrate)) => {
                // The account lives on another DC: import there and keep polling there.
                let session = { state.inner.lock().await.session.clone() };
                if let Some(session) = session {
                    session
                        .set_home_dc_id(migrate.dc_id)
                        .await
                        .map_err(|e| e.to_string())?;
                }
                import = Some((migrate.dc_id, migrate.token));
            }
            Ok(grammers_client::tl::enums::auth::LoginToken::Token(token)) => {
                let scanned = {
                    let mut inner = state.inner.lock().await;
                    if let Some(qr) = inner.qr.as_mut() {
                        qr.token = token.token.clone();
                        qr.expires = i64::from(token.expires);
                    }
                    inner
                        .login_seen
                        .as_ref()
                        .map(|flag| flag.swap(false, Ordering::Relaxed))
                        .unwrap_or(false)
                };
                return Ok(TgQrStep {
                    url: qr_url(&token.token),
                    expires: i64::from(token.expires),
                    state: if scanned { "scanned".into() } else { "pending".into() },
                });
            }
            Err(error) if error.is("SESSION_PASSWORD_NEEDED") => {
                // 2FA: same password flow as the phone login.
                let password: grammers_client::tl::types::account::Password = client
                    .invoke(&grammers_client::tl::functions::account::GetPassword {})
                    .await
                    .map_err(|e| format!("Could not read the two-step settings: {e}"))?
                    .into();
                state.inner.lock().await.password_token = Some(PasswordToken::new(password));
                return Ok(qr_step("password"));
            }
            Err(error) => return Err(format!("QR sign in failed: {error}")),
        }
    }
    Err("QR sign in did not settle. Try again.".to_string())
}

async fn qr_begin(app: &AppHandle) -> Result<TgQrStep, String> {
    let client = client_state(app).await?;
    if client.is_authorized().await.map_err(|e| e.to_string())? {
        return Ok(qr_step("done"));
    }
    let state = app.state::<TelegramState>();
    let (api_id, api_hash) = {
        let mut inner = state.inner.lock().await;
        inner.qr = Some(QrLogin::default());
        inner.password_token = None;
        if let Some(flag) = &inner.login_seen {
            flag.store(false, Ordering::Relaxed);
        }
        (inner.api_id, inner.api_hash.clone())
    };
    qr_poll_once(&client, &state, api_id, &api_hash).await
}

#[tauri::command]
pub async fn tg_qr_start(app: AppHandle) -> Result<TgQrStep, String> {
    qr_begin(&app).await
}

#[tauri::command]
pub async fn tg_qr_poll(app: AppHandle) -> Result<TgQrStep, String> {
    let client = client_state(&app).await?;
    if client.is_authorized().await.map_err(|e| e.to_string())? {
        return Ok(qr_step("done"));
    }
    let state = app.state::<TelegramState>();
    let (api_id, api_hash, started) = {
        let inner = state.inner.lock().await;
        (inner.api_id, inner.api_hash.clone(), inner.qr.is_some())
    };
    if !started {
        return Err("Start the QR login first.".to_string());
    }
    qr_poll_once(&client, &state, api_id, &api_hash).await
}

// ---------------------------------------------------------------------------
// Storage channel
// ---------------------------------------------------------------------------

fn peer_of_channel(id: i64, hash: i64) -> Result<PeerRef, String> {
    Ok(PeerRef {
        id: PeerId::channel(id).ok_or_else(|| "That channel id is not valid.".to_string())?,
        auth: PeerAuth::from_hash(hash),
    })
}

/// Every channel called "VGallery Drive" in this account, newest id last.
async fn channel_candidates(client: &Client) -> Result<Vec<(i64, i64)>, String> {
    let mut found = Vec::new();
    let mut dialogs = client.iter_dialogs();
    while let Some(dialog) = dialogs.next().await.map_err(|e| e.to_string())? {
        if let grammers_client::peer::Peer::Channel(channel) = dialog.peer() {
            // Only this account's own channels; joined channels are not storage.
            let owned = channel.raw.creator
                || channel
                    .raw
                    .admin_rights
                    .as_ref()
                    .map(|rights| match rights {
                    grammers_client::tl::enums::ChatAdminRights::Rights(rights) => {
                        rights.post_messages
                    }
                })
                    .unwrap_or(false);
            if !owned || channel.title() != CHANNEL_TITLE {
                continue;
            }
            found.push((
                channel.id().bare_id().unwrap_or_default(),
                channel.raw.access_hash.unwrap_or_default(),
            ));
        }
    }
    found.sort_by_key(|(id, _)| *id);
    Ok(found)
}

/// Finds the storage channel: the one whose newest index upload is the newest
/// (so devices that see several "VGallery Drive" channels agree on one), then
/// any with that title, so connecting never creates a duplicate while one exists.
async fn find_channel(client: &Client) -> Result<Option<(i64, i64, String)>, String> {
    let candidates = channel_candidates(client).await?;
    let mut best: Option<(i32, i64, i64)> = None;
    for (id, hash) in &candidates {
        if let Ok(peer) = peer_of_channel(*id, *hash) {
            if let Ok(Some(message)) = newest_index_message(client, peer).await {
                if best.map_or(true, |(newest, _, _)| message.id() > newest) {
                    best = Some((message.id(), *id, *hash));
                }
            }
        }
    }
    if let Some((_, id, hash)) = best {
        return Ok(Some((id, hash, CHANNEL_TITLE.to_string())));
    }
    Ok(candidates
        .last()
        .map(|(id, hash)| (*id, *hash, CHANNEL_TITLE.to_string())))
}

/// Forgets everything cached for the previous channel (its index copies and
/// message ids mean nothing in another channel).
fn forget_channel_cache(app: &AppHandle, state: &TelegramState, config: &mut StoredConfig) {
    config.index_msg_id = None;
    config.merged_index_msgs.clear();
    if let Ok(path) = index_cache_path(app) {
        let _ = std::fs::remove_file(path);
    }
    if let Ok(mut probe) = state.probe.lock() {
        *probe = None;
    }
}

async fn remember_channel(state: &TelegramState, peer: &PeerRef) {
    let mut inner = state.inner.lock().await;
    inner.peer = Some(peer.clone());
    inner.channel_checked = Some(std::time::Instant::now());
}

async fn ensure_channel(app: &AppHandle) -> Result<(PeerRef, String), String> {
    let client = authorized_client(app).await?;
    let state = app.state::<TelegramState>();
    {
        let inner = state.inner.lock().await;
        if let Some(peer) = &inner.peer {
            // A hand-picked channel is final; the automatic one is re-verified
            // now and then, so a second "VGallery Drive" made on another device
            // can never leave this PC syncing into a different channel.
            let fresh = inner
                .channel_checked
                .map(|at| at.elapsed() < Duration::from_secs(CHANNEL_RECHECK_SECS))
                .unwrap_or(false);
            let config = load_config(app);
            if config.channel_manual || fresh {
                return Ok((peer.clone(), config.channel_title.unwrap_or_else(|| CHANNEL_TITLE.into())));
            }
        }
    }
    let mut config = load_config(app);

    // The channel saved in the config, if it still exists.
    let mut configured: Option<(i64, i64, String)> = None;
    if let (Some(id), Some(hash)) = (config.channel_id, config.channel_hash) {
        if let Ok(peer) = peer_of_channel(id, hash) {
            if client.resolve_peer(peer).await.is_ok() {
                configured = Some((
                    id,
                    hash,
                    config.channel_title.clone().unwrap_or_else(|| CHANNEL_TITLE.into()),
                ));
            }
        }
    }
    if config.channel_manual {
        if let Some((id, hash, title)) = configured.clone() {
            let peer = peer_of_channel(id, hash)?;
            remember_channel(&state, &peer).await;
            return Ok((peer, title));
        }
        // The hand-picked channel is gone: go back to the automatic one.
        config.channel_manual = false;
    }

    // Automatic: the same rule Android uses (the channel whose newest index
    // upload is the newest), so both devices always land in one channel.
    let found = match find_channel(&client).await {
        Ok(found) => found,
        // A network hiccup must not break a channel that already works.
        Err(_) if configured.is_some() => None,
        Err(error) => return Err(error),
    };
    let chosen = match found.or(configured.clone()) {
        Some(chosen) => chosen,
        None => {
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
            find_channel(&client)
                .await?
                .ok_or_else(|| "The storage channel was created but could not be found.".to_string())?
        }
    };
    let (id, hash, title) = chosen;
    if config.channel_id != Some(id) {
        // A different channel than before: its index is not this one's.
        forget_channel_cache(app, &state, &mut config);
        let _ = app.emit("vgallery:tg-channel-changed", title.clone());
    }
    config.channel_id = Some(id);
    config.channel_hash = Some(hash);
    config.channel_title = Some(title.clone());
    save_config(app, &config)?;
    let peer = peer_of_channel(id, hash)?;
    remember_channel(&state, &peer).await;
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
            // Only channels this account owns or can post to; joined channels
            // are not storage and only clutter the picker.
            let owned = channel.raw.creator
                || channel
                    .raw
                    .admin_rights
                    .as_ref()
                    .map(|rights| match rights {
                    grammers_client::tl::enums::ChatAdminRights::Rights(rights) => {
                        rights.post_messages
                    }
                })
                    .unwrap_or(false);
            if !owned {
                continue;
            }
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
    let peer = peer_of_channel(id, hash)?;
    client
        .resolve_peer(peer.clone())
        .await
        .map_err(|e| format!("Can't use that channel: {e}"))?;

    let mut config = load_config(&app);
    config.channel_id = Some(id);
    config.channel_hash = Some(hash);
    config.channel_title = Some(title);
    // A hand-picked channel is never swapped for the automatic choice.
    config.channel_manual = true;
    let state = app.state::<TelegramState>();
    // The cached index belongs to the previous channel.
    forget_channel_cache(&app, &state, &mut config);
    save_config(&app, &config)?;
    remember_channel(&state, &peer).await;
    Ok(())
}

/// Forgets the chosen channel and goes back to the automatic "VGallery Drive".
#[tauri::command]
pub async fn tg_channel_reset(app: AppHandle) -> Result<String, String> {
    let mut config = load_config(&app);
    config.channel_id = None;
    config.channel_hash = None;
    config.channel_title = None;
    config.channel_manual = false;
    {
        let state = app.state::<TelegramState>();
        forget_channel_cache(&app, &state, &mut config);
        save_config(&app, &config)?;
        let mut inner = state.inner.lock().await;
        inner.peer = None;
        inner.channel_checked = None;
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
    /// When the file itself was last changed, not when it was uploaded.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub file_modified_at: Option<i64>,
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
    /// What `msgId`, `thumbMsgId` and `parts` mean: `"server"` is the MTProto
    /// id shared with Android. A missing marker is a legacy index Android
    /// migrates, so every Windows save must round-trip it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub id_space: Option<String>,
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
    write_atomic(&path, &text)
}

/// Merges by key, keeping the newer copy. On an equal `modified` timestamp,
/// `tie` decides whether the remote copy wins (it gets the remote and local
/// items): a deleted tombstone must beat a live copy so a delete is never
/// undone by another device's older state.
fn merge_by<T, K, F, G>(
    local: &mut Vec<T>,
    remote: Vec<T>,
    key: F,
    modified: impl Fn(&T) -> i64,
    tie: G,
)
where
    K: std::hash::Hash + Eq + Clone,
    F: Fn(&T) -> K,
    G: Fn(&T, &T) -> bool,
{
    let mut map: std::collections::HashMap<K, T> = local.drain(..).map(|item| (key(&item), item)).collect();
    for item in remote {
        let replace = match map.get(&key(&item)) {
            Some(current) => {
                let theirs = modified(&item);
                let mine = modified(current);
                theirs > mine || (theirs == mine && tie(&item, current))
            }
            None => true,
        };
        if replace {
            map.insert(key(&item), item);
        }
    }
    *local = map.into_values().collect();
}

/// Keeps the newest version of every entry, tag and folder.
fn merge_index(mut local: DriveIndex, remote: DriveIndex) -> DriveIndex {
    let cutoff = now_ms() - TOMBSTONE_TTL_MS;
    // A tombstone wins a tie: otherwise two devices with the same modifiedAt
    // keep different copies (one deleted, one live) and diverge forever.
    let tombstone_wins = |remote: &DriveEntry, local: &DriveEntry| remote.deleted && !local.deleted;
    merge_by(
        &mut local.entries,
        remote.entries,
        |e| e.id.clone(),
        |e| e.modified_at,
        tombstone_wins,
    );
    merge_by(
        &mut local.tags,
        remote.tags,
        |t| t.id.clone(),
        |t| t.modified_at,
        |remote: &DriveTag, local: &DriveTag| remote.deleted && !local.deleted,
    );
    merge_by(
        &mut local.folders,
        remote.folders,
        |f| f.path.clone(),
        |f| f.modified_at,
        |remote: &DriveFolder, local: &DriveFolder| remote.deleted && !local.deleted,
    );
    // Media tombstones age out; tag and folder tombstones are kept forever so a
    // deleted tag/folder cannot resurrect from a device that still has it.
    local.entries.retain(|e| !e.deleted || e.modified_at >= cutoff);
    // A missing idSpace marker means "legacy TDLib ids" to Android, so keep
    // whichever side has one, preferring "server" when either claims it.
    let local_marker = local.id_space.take();
    let remote_marker = remote.id_space;
    local.id_space = if local_marker.as_deref() == Some("server")
        || remote_marker.as_deref() == Some("server")
    {
        Some("server".to_string())
    } else {
        local_marker.or(remote_marker)
    };
    local.rev = local.rev.max(remote.rev);
    local.updated_at = local.updated_at.max(remote.updated_at);
    local
}

/// Thumbnail message ids from `candidates` that no live entry references.
/// Two entries can share one thumbnail, so it must not be deleted while used.
fn unreferenced_thumb_ids(index: &DriveIndex, candidates: impl IntoIterator<Item = i32>) -> Vec<i32> {
    let in_use: HashSet<i32> = index
        .entries
        .iter()
        .filter(|entry| !entry.deleted)
        .filter_map(|entry| entry.thumb_msg_id)
        .collect();
    let mut out: Vec<i32> = candidates.into_iter().filter(|id| !in_use.contains(id)).collect();
    out.sort_unstable();
    out.dedup();
    out
}

fn is_index_message(message: &Message) -> bool {
    matches!(message.media(), Some(Media::Document(document)) if document.name() == Some(INDEX_FILE_NAME))
}

/// The channel's pinned message id, read from the full channel info.
async fn pinned_message_id(client: &Client, peer: PeerRef) -> Option<i32> {
    use grammers_client::tl;
    let full = client
        .invoke(&tl::functions::channels::GetFullChannel { channel: peer.into() })
        .await
        .ok()?;
    match full {
        tl::enums::messages::ChatFull::Full(full) => match full.full_chat {
            tl::enums::ChatFull::ChannelFull(channel) => channel.pinned_msg_id,
            _ => None,
        },
    }
}

/// First index document among the newest `limit` messages of the channel.
async fn index_in_history(
    client: &Client,
    peer: PeerRef,
    limit: usize,
) -> Result<Option<Message>, String> {
    let mut messages = client.iter_messages(peer).limit(limit);
    while let Some(message) = messages.next().await.map_err(|e| e.to_string())? {
        if is_index_message(&message) {
            return Ok(Some(message));
        }
    }
    Ok(None)
}

async fn newest_index_message(client: &Client, peer: PeerRef) -> Result<Option<Message>, String> {
    // The index message is pinned after every save, so it is found even when
    // hundreds of media messages were sent after it.
    if let Some(pinned_id) = pinned_message_id(client, peer.clone()).await {
        let pinned = client
            .get_messages_by_id(peer.clone(), &[pinned_id])
            .await
            .map_err(|e| e.to_string())?
            .into_iter()
            .flatten()
            .find(is_index_message);
        if let Some(pinned) = pinned {
            // A newer, unpinned index may exist if pinning failed once.
            if let Some(newer) = index_in_history(client, peer, INDEX_RECENT_SCAN).await? {
                if newer.id() > pinned_id {
                    return Ok(Some(newer));
                }
            }
            return Ok(Some(pinned));
        }
    }
    index_in_history(client, peer, INDEX_SCAN_LIMIT).await
}

/// The channel's index document messages, newest first, up to `limit`: the
/// pinned one plus any recent unpinned copy (a failed pin, or another device
/// that uploaded at the same moment).
async fn recent_index_messages(
    client: &Client,
    peer: PeerRef,
    limit: usize,
) -> Result<Vec<Message>, String> {
    let mut found: std::collections::BTreeMap<i32, Message> = std::collections::BTreeMap::new();
    if let Some(pinned_id) = pinned_message_id(client, peer.clone()).await {
        let pinned = client
            .get_messages_by_id(peer.clone(), &[pinned_id])
            .await
            .map_err(|e| e.to_string())?
            .into_iter()
            .flatten()
            .find(is_index_message);
        if let Some(pinned) = pinned {
            found.insert(pinned.id(), pinned);
        }
    }
    let mut messages = client.iter_messages(peer.clone()).limit(INDEX_RECENT_SCAN);
    while let Some(message) = messages.next().await.map_err(|e| e.to_string())? {
        if is_index_message(&message) {
            found.insert(message.id(), message);
        }
    }
    if found.is_empty() {
        // Nothing pinned and nothing recent: look deeper before concluding the
        // channel has no library (a wrong "empty" would be overwritten).
        if let Some(message) = index_in_history(client, peer, INDEX_SCAN_LIMIT).await? {
            found.insert(message.id(), message);
        }
    }
    Ok(found.into_values().rev().take(limit).collect())
}

/// Result of merging the channel's index copies into the local one.
struct RemoteMerge {
    index: DriveIndex,
    /// Index message ids whose content is now merged.
    merged_now: Vec<i32>,
    /// The first copy that could not be read (shown to the user, never silent).
    error: Option<String>,
    /// Newest index message in the channel, if any.
    newest: Option<i32>,
}

/// Merges every recent index copy in the channel that was not merged before.
/// Merging only the newest would lose an edit another device uploaded at the
/// same moment (its copy is older but holds changes the newest lacks).
async fn merge_remote_copies(
    client: &Client,
    peer: PeerRef,
    mut index: DriveIndex,
    config: &StoredConfig,
) -> RemoteMerge {
    let mut merged_now = Vec::new();
    let mut error = None;
    let mut newest = None;
    let messages = match recent_index_messages(client, peer, INDEX_MERGE_MAX).await {
        Ok(messages) => messages,
        Err(e) => {
            return RemoteMerge { index, merged_now, error: Some(format!("Could not list the TeleDrive index: {e}")), newest };
        }
    };
    newest = messages.first().map(|message| message.id());
    // Oldest first, so a newer copy wins any tie.
    for message in messages.iter().rev() {
        let id = message.id();
        if config.index_msg_id == Some(id) || config.merged_index_msgs.contains(&id) {
            continue;
        }
        let Some(media) = message.media() else { continue };
        match download_media_bytes(client, &media).await {
            Ok(bytes) => match parse_remote_index(&bytes) {
                Ok(remote) => {
                    index = merge_index(index, remote);
                    merged_now.push(id);
                }
                Err(e) => error = error.or(Some(e)),
            },
            Err(e) => error = error.or(Some(format!("Could not download the TeleDrive index: {e}"))),
        }
    }
    RemoteMerge { index, merged_now, error, newest }
}

/// Reads an index copy written by either app. An old Android build wrote
/// TDLib's shifted message ids; they are converted to server ids here (the same
/// rule Android applies), because they do not even fit this app's `i32` ids and
/// the whole copy would otherwise be silently unreadable.
fn parse_remote_index(bytes: &[u8]) -> Result<DriveIndex, String> {
    let mut value: serde_json::Value = serde_json::from_slice(bytes)
        .map_err(|e| format!("The TeleDrive index in Telegram is not valid JSON: {e}"))?;
    migrate_legacy_ids(&mut value);
    let mut index: DriveIndex = serde_json::from_value(value)
        .map_err(|e| format!("The TeleDrive index in Telegram could not be read: {e}"))?;
    // Whatever it held, the ids are server ids now.
    index.id_space = Some("server".to_string());
    Ok(index)
}

fn migrate_legacy_ids(value: &mut serde_json::Value) {
    use serde_json::Value;
    if value.get("idSpace").and_then(Value::as_str) == Some("server") {
        return;
    }
    let Some(entries) = value.get_mut("entries").and_then(Value::as_array_mut) else {
        return;
    };
    let mut ids: Vec<i64> = Vec::new();
    for entry in entries.iter() {
        ids.extend(entry.get("msgId").and_then(Value::as_i64));
        ids.extend(entry.get("thumbMsgId").and_then(Value::as_i64));
        if let Some(parts) = entry.get("parts").and_then(Value::as_array) {
            ids.extend(parts.iter().filter_map(|part| part.get("msgId").and_then(Value::as_i64)));
        }
    }
    ids.retain(|id| *id > 0);
    // Only an index whose every id is a TDLib id is converted; one ordinary
    // server id proves it is already in the shared space.
    let tdlib_shaped = !ids.is_empty()
        && ids.iter().all(|id| id % TD_SERVER_ID_MULTIPLIER == 0)
        && ids.iter().any(|id| *id >= TD_SERVER_ID_MULTIPLIER);
    if !tdlib_shaped {
        return;
    }
    let shift = |field: &mut Value| {
        if let Some(id) = field.as_i64() {
            if id > 0 {
                *field = Value::from(id / TD_SERVER_ID_MULTIPLIER);
            }
        }
    };
    for entry in entries.iter_mut() {
        if let Some(field) = entry.get_mut("msgId") {
            shift(field);
        }
        if let Some(field) = entry.get_mut("thumbMsgId") {
            shift(field);
        }
        let mut first_part = None;
        if let Some(parts) = entry.get_mut("parts").and_then(Value::as_array_mut) {
            for part in parts.iter_mut() {
                if let Some(field) = part.get_mut("msgId") {
                    shift(field);
                    first_part = first_part.or(field.as_i64());
                }
            }
        }
        if let Some(first) = first_part {
            entry["id"] = Value::from(format!("m{first}"));
        }
    }
}

/// The channel's newest message id and pinned message id: two small requests
/// that tell whether anything at all happened since the last full sync.
async fn channel_probe(client: &Client, peer: PeerRef) -> Option<(i32, Option<i32>)> {
    let mut messages = client.iter_messages(peer.clone()).limit(1);
    let top = messages.next().await.ok()??.id();
    Some((top, pinned_message_id(client, peer).await))
}

fn remember_probe(state: &TelegramState, probe: Option<(i32, Option<i32>)>) {
    if let Ok(mut slot) = state.probe.lock() {
        *slot = probe.map(|(top_message, pinned)| SyncProbe {
            top_message,
            pinned,
            at: std::time::Instant::now(),
        });
    }
}

fn probe_unchanged(state: &TelegramState, probe: (i32, Option<i32>)) -> bool {
    state
        .probe
        .lock()
        .ok()
        .and_then(|slot| {
            slot.as_ref().map(|last| {
                last.top_message == probe.0
                    && last.pinned == probe.1
                    && last.at.elapsed() < Duration::from_secs(PROBE_TRUST_SECS)
            })
        })
        .unwrap_or(false)
}

/// Tells the UI whether the last sync could read the channel's library (an
/// empty message means healthy). Failures used to be swallowed, which looked
/// exactly like "the other device's files never arrive".
fn report_sync(app: &AppHandle, error: Option<&str>) {
    let _ = app.emit("vgallery:tg-sync-error", error.unwrap_or(""));
}

/// Loads the index: local cache first, then every recent copy in the channel.
#[tauri::command]
pub async fn tg_index_get(app: AppHandle) -> Result<DriveIndex, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let state = app.state::<TelegramState>();
    // Unchanged channel since the last full sync: answer from the cache. This
    // runs outside the index lock so a poll never waits behind an upload.
    let probe = channel_probe(&client, peer.clone()).await;
    if let Some(probe) = probe {
        if probe_unchanged(&state, probe) {
            return Ok(read_local_index(&app));
        }
    }
    // The read-merge-write below must not interleave with a save.
    let _guard = state.index_lock.lock().await;
    let mut config = load_config(&app);
    let merge = merge_remote_copies(&client, peer.clone(), read_local_index(&app), &config).await;
    let mut index = merge.index;
    if !merge.merged_now.is_empty() {
        write_local_index(&app, &index)?;
        config.merged_index_msgs.extend(merge.merged_now.iter().copied());
        let keep_from = config.merged_index_msgs.len().saturating_sub(MERGED_INDEX_MSGS_KEEP);
        config.merged_index_msgs.drain(..keep_from);
        config.index_msg_id = merge.merged_now.iter().copied().max().max(config.index_msg_id);
        save_config(&app, &config)?;
    }
    // Older installs uploaded without pinning: pin the newest copy (best effort).
    if let (Some(newest), Some((_, pinned))) = (merge.newest, probe) {
        if pinned != Some(newest) {
            let _ = invoke_retry(
                &client,
                &grammers_client::tl::functions::messages::UpdatePinnedMessage {
                    silent: true,
                    unpin: false,
                    pm_oneside: false,
                    peer: peer.clone().into(),
                    id: newest,
                },
            )
            .await;
        }
    }
    report_sync(&app, merge.error.as_deref());
    // A copy that could not be read must be retried on the next poll, so no
    // "unchanged" shortcut is stored for it.
    remember_probe(&state, if merge.error.is_none() { probe } else { None });
    if index.version == 0 {
        index.version = 1;
    }
    Ok(index)
}

async fn download_media_bytes(client: &Client, media: &Media) -> Result<Vec<u8>, String> {
    let mut attempt = 0;
    loop {
        let result = async {
            let mut bytes = Vec::new();
            let mut iter = client.iter_download(media);
            while let Some(chunk) = iter.next().await? {
                bytes.extend_from_slice(&chunk);
            }
            Ok::<Vec<u8>, InvocationError>(bytes)
        }
        .await;
        match result {
            Ok(bytes) => return Ok(bytes),
            Err(error) => {
                attempt += 1;
                if !backoff(&error, attempt).await {
                    return Err(error.to_string());
                }
            }
        }
    }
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

    // Telegram accepts at most 100 ids per request.
    for batch in ids.chunks(100) {
        client
            .invoke(&tl::functions::channels::DeleteMessages {
                channel: peer.clone().into(),
                id: batch.to_vec(),
            })
            .await
            .map_err(|e| e.to_string())?;
    }
    Ok(())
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

/// Removes a temp file however the operation ends.
struct TempPath(PathBuf);

impl Drop for TempPath {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

/// Removes a temp folder however the operation ends.
struct TempDir(PathBuf);

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

/// Deletes upload part files left behind by a crash or a failed upload.
fn clear_stale_upload_parts(dir: &Path) {
    let Ok(entries) = std::fs::read_dir(dir) else { return };
    for entry in entries.flatten() {
        let path = entry.path();
        let name = entry.file_name().to_string_lossy().to_string();
        if !name.starts_with("upload-part-") {
            continue;
        }
        let stale = entry
            .metadata()
            .ok()
            .and_then(|meta| meta.modified().ok())
            .and_then(|time| time.elapsed().ok())
            .map(|age| age.as_secs() > UPLOAD_PART_TTL_SECS)
            .unwrap_or(false);
        if stale {
            let _ = if path.is_dir() {
                std::fs::remove_dir_all(path)
            } else {
                std::fs::remove_file(path)
            };
        }
    }
}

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
    let meta = std::fs::metadata(path).map_err(|e| e.to_string())?;
    let size = meta.len();
    let file_modified_at = meta
        .modified()
        .ok()
        .and_then(|time| time.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|age| age.as_millis() as i64);
    let (kind, mime) = kind_and_mime(&name);
    emit_progress(app, "upload", &name, 0, size);

    let label = format!("#vgallery {}/{}", folder.trim_end_matches('/'), name);
    let part_count = if size == 0 { 1 } else { size.div_ceil(PART_SIZE) };
    let mut reader = std::fs::File::open(path).map_err(|e| e.to_string())?;
    let mut parts = Vec::new();
    let mut offset = 0u64;
    for index in 0..part_count {
        let part_size = (size - offset).min(PART_SIZE);
        // The file Telegram sees carries the real name (Android shows and plays
        // it by that name, and sniffs the type from the extension). A single
        // part is uploaded in place; only a split file needs temporary parts,
        // each in its own folder so the name stays the real one.
        let part_dir;
        let uploaded = if part_count == 1 {
            part_dir = None;
            upload_file_retry(client, path).await?
        } else {
            let dir = TempDir(telegram_dir(app)?.join(format!(
                "upload-part-{}-{}-{}",
                std::process::id(),
                now_ms(),
                index
            )));
            std::fs::create_dir_all(&dir.0).map_err(|e| e.to_string())?;
            let part_path = dir.0.join(&name);
            {
                let mut out = std::fs::File::create(&part_path).map_err(|e| e.to_string())?;
                std::io::copy(&mut (&mut reader).take(part_size), &mut out)
                    .map_err(|e| e.to_string())?;
            }
            let uploaded = upload_file_retry(client, &part_path).await?;
            part_dir = Some(dir);
            uploaded
        };
        let caption = if part_count > 1 {
            format!("{label} (part {}/{})", index + 1, part_count)
        } else {
            label.clone()
        };
        // A plain document file (`file`, not `document`) with the real mime type:
        // the bytes are never recompressed and Android always sees a document,
        // never a half-recognised video/photo message.
        let message = send_message_retry(
            client,
            peer.clone(),
            InputMessage::new().text(caption).mime_type(&mime).file(uploaded),
        )
        .await?;
        drop(part_dir);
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
            if let Ok(uploaded_thumb) = upload_file_retry(client, &thumb_path).await {
                if let Ok(thumb_msg) = send_message_retry(
                    client,
                    peer,
                    InputMessage::new()
                        .text("#vgallery-thumb")
                        .mime_type("image/jpeg")
                        .file(uploaded_thumb),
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
        file_modified_at,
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
    if let Ok(dir) = telegram_dir(&app) {
        clear_stale_upload_parts(&dir);
    }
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

    let mut replaced_parts = Vec::new();
    let mut replaced_thumbs = Vec::new();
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
                replaced_parts.push(part.msg_id);
            }
            if let Some(thumb) = old.thumb_msg_id {
                replaced_thumbs.push(thumb);
            }
        }
        index.entries.push(entry);
    }
    // Persist the index first: deleting messages before it is saved would
    // leave entries pointing at parts that no longer exist.
    let saved = save_index_remote(&app, &client, peer.clone(), index).await?;
    let mut replaced = replaced_parts;
    // A thumbnail can be shared with an entry that still lives.
    replaced.extend(unreferenced_thumb_ids(&saved, replaced_thumbs));
    if !replaced.is_empty() {
        let _ = delete_channel_messages(&client, peer, replaced).await;
    }
    Ok(saved)
}

/// Serializes an index save with every other index operation, then uploads it.
async fn save_index_remote(
    app: &AppHandle,
    client: &Client,
    peer: PeerRef,
    index: DriveIndex,
) -> Result<DriveIndex, String> {
    let state = app.state::<TelegramState>();
    let _guard = state.index_lock.lock().await;
    save_index_remote_locked(app, client, peer, index).await
}

/// Merges, writes, uploads, pins and cleans up one index copy. Callers must
/// hold `TelegramState::index_lock` when their own read-modify-write has to be
/// atomic with this (see `tg_delete`).
async fn save_index_remote_locked(
    app: &AppHandle,
    client: &Client,
    peer: PeerRef,
    mut index: DriveIndex,
) -> Result<DriveIndex, String> {
    if index.version == 0 {
        index.version = 1;
    }
    // The caller's object can be older than the local cache (a poll or another
    // window wrote in between), so merge the cache in before anything else:
    // saving a stale copy would drop those changes.
    index = merge_index(read_local_index(app), index);
    // Merge whatever another device uploaded since our last sync (every recent
    // copy, not only the newest), so two devices uploading at once do not
    // clobber each other's changes.
    let mut config = load_config(app);
    let merge = merge_remote_copies(client, peer.clone(), index, &config).await;
    index = merge.index;
    report_sync(app, merge.error.as_deref());
    // Only index messages whose content was really merged may be deleted;
    // a concurrent device's copy is never touched.
    let mut merged: Vec<i32> = config.merged_index_msgs.clone();
    merged.extend(config.index_msg_id);
    merged.extend(merge.merged_now.iter().copied());
    index.rev += 1;
    index.updated_at = now_ms();
    // These are server message ids: say so, so Android never "migrates" them.
    index.id_space = Some("server".to_string());
    write_local_index(app, &index)?;
    let temp = TempPath(telegram_dir(app)?.join(INDEX_FILE_NAME));
    std::fs::write(&temp.0, serde_json::to_string(&index).map_err(|e| e.to_string())?)
        .map_err(|e| e.to_string())?;
    let uploaded = upload_file_retry(client, &temp.0).await?;
    let message = send_message_retry(
        client,
        peer.clone(),
        InputMessage::new().text(INDEX_CAPTION).document(uploaded),
    )
    .await?;
    // Pin the newest copy: the index stays findable even when hundreds of
    // media messages arrive after it (a reinstall would otherwise start empty
    // and the next save would overwrite the real library).
    let _ = invoke_retry(
        client,
        &grammers_client::tl::functions::messages::UpdatePinnedMessage {
            silent: true,
            unpin: false,
            pm_oneside: false,
            peer: peer.clone().into(),
            id: message.id(),
        },
    )
    .await;
    // The upload counts as done even if pinning failed, but the old copies are
    // only deleted once the new one is confirmed pinned: otherwise a device
    // that cannot find the index would start empty and overwrite the library.
    let mut pinned = false;
    for attempt in 0..5 {
        if pinned_message_id(client, peer.clone()).await == Some(message.id()) {
            pinned = true;
            break;
        }
        if attempt < 4 {
            tokio::time::sleep(Duration::from_millis(500)).await;
        }
    }
    config.index_msg_id = Some(message.id());
    merged.sort_unstable();
    merged.dedup();
    merged.retain(|id| *id != message.id());
    if pinned && !merged.is_empty() {
        // Gone from Telegram, so nothing to remember about them any more.
        if delete_channel_messages(client, peer, merged.clone()).await.is_ok() {
            merged.clear();
        }
    }
    // Unpinned (or not deleted) copies stay remembered as merged; our own copy
    // is merged by definition.
    merged.push(message.id());
    let keep_from = merged.len().saturating_sub(MERGED_INDEX_MSGS_KEEP);
    config.merged_index_msgs = merged.split_off(keep_from);
    save_config(app, &config)?;
    // The channel just changed by our own hand: re-probe on the next poll.
    remember_probe(&app.state::<TelegramState>(), None);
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
        use std::io::{Seek, SeekFrom, Write};
        let mut file = std::fs::File::create(&temp).map_err(|e| e.to_string())?;
        let mut done = 0u64;
        for part in entry.part_list() {
            let part_start = done;
            let mut attempt = 0;
            loop {
                // A failed attempt leaves partial bytes: rewind to the part start.
                file.set_len(part_start).map_err(|e| e.to_string())?;
                file.seek(SeekFrom::Start(part_start)).map_err(|e| e.to_string())?;
                done = part_start;
                let result = async {
                    // Re-fetched on every attempt so a stale file reference is renewed.
                    let message = client
                        .get_messages_by_id(peer.clone(), &[part.msg_id])
                        .await?
                        .into_iter()
                        .flatten()
                        .next()
                        .ok_or_else(|| {
                            InvocationError::Dropped("a part of this file was deleted in Telegram")
                        })?;
                    let media = message
                        .media()
                        .ok_or_else(|| InvocationError::Dropped("that message has no file"))?;
                    let mut iter = client.iter_download(&media);
                    while let Some(chunk) = iter.next().await? {
                        file.write_all(&chunk).map_err(InvocationError::Io)?;
                        done += chunk.len() as u64;
                        emit_progress(&app, "download", &entry.name, done, entry.size as u64);
                    }
                    Ok::<(), InvocationError>(())
                }
                .await;
                match result {
                    Ok(()) => break,
                    Err(error) => {
                        attempt += 1;
                        if !backoff(&error, attempt).await {
                            return Err(error.to_string());
                        }
                    }
                }
            }
        }
    }
    replace_file(&temp, &path)?;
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

/// Tombstones the picked entries and folders (with every subfolder and file
/// inside them). Returns the part message ids and the thumbnail ids of what was
/// deleted; thumbnails may still be shared with a live entry.
fn tombstone_selection(
    index: &mut DriveIndex,
    ids: &[String],
    folders: &[String],
    now: i64,
) -> (Vec<i32>, Vec<i32>) {
    let clean = |path: &str| format!("/{}", path.trim_matches('/'));
    // The root is not a folder that can be deleted.
    let roots: Vec<String> = folders.iter().map(|f| clean(f)).filter(|f| f != "/").collect();
    let inside = |path: &str| {
        let path = clean(path);
        roots
            .iter()
            .any(|root| path == *root || path.starts_with(&format!("{root}/")))
    };
    let mut messages = Vec::new();
    let mut thumbs = Vec::new();
    for entry in index
        .entries
        .iter_mut()
        .filter(|e| !e.deleted && (ids.contains(&e.id) || inside(&e.folder)))
    {
        entry.deleted = true;
        entry.modified_at = now;
        for part in entry.part_list() {
            messages.push(part.msg_id);
        }
        if let Some(thumb) = entry.thumb_msg_id {
            thumbs.push(thumb);
        }
    }
    for folder in index.folders.iter_mut().filter(|f| !f.deleted && inside(&f.path)) {
        folder.deleted = true;
        folder.modified_at = now;
    }
    // A folder known only from its files has no record: add a tombstone, so a
    // record another device holds cannot bring the folder back.
    for root in &roots {
        if !index.folders.iter().any(|f| clean(&f.path) == *root) {
            index.folders.push(DriveFolder {
                path: root.clone(),
                created_at: now,
                modified_at: now,
                deleted: true,
            });
        }
    }
    (messages, thumbs)
}

/// Marks entries and folders deleted and removes their messages from the channel.
#[tauri::command]
pub async fn tg_delete(
    app: AppHandle,
    ids: Vec<String>,
    folders: Option<Vec<String>>,
) -> Result<DriveIndex, String> {
    let client = authorized_client(&app).await?;
    let (peer, _) = ensure_channel(&app).await?;
    let folders = folders.unwrap_or_default();
    // The tombstone write must be atomic with reading the index, or a
    // concurrent save could resurrect the entry. An upload that finishes later
    // merges this cache into its own copy, where the newer tombstone wins.
    let state = app.state::<TelegramState>();
    let guard = state.index_lock.lock().await;
    let mut index = read_local_index(&app);
    let (mut messages, thumbs) = tombstone_selection(&mut index, &ids, &folders, now_ms());
    if messages.is_empty() && thumbs.is_empty() && folders.is_empty() {
        return Ok(index);
    }
    // Save the tombstones before deleting, so a failed save never leaves
    // entries pointing at removed messages.
    let saved = save_index_remote_locked(&app, &client, peer.clone(), index).await?;
    messages.extend(unreferenced_thumb_ids(&saved, thumbs));
    // The index is saved; the media deletes need no lock.
    drop(guard);
    delete_channel_messages(&client, peer, messages)
        .await
        .map_err(|e| {
            format!("Removed from TeleDrive, but Telegram did not delete the channel messages: {e}")
        })?;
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
    if want == 0 {
        return Ok(Vec::new());
    }
    let chunk = STREAM_CHUNK as u64;
    let skip = start / chunk;
    let offset_in_chunk = (start % chunk) as usize;
    let mut attempt = 0;
    loop {
        let result = async {
            // Re-fetched on every attempt: an expired file reference is renewed.
            let message = client
                .get_messages_by_id(peer.clone(), &[msg_id])
                .await?
                .into_iter()
                .flatten()
                .next()
                .ok_or_else(|| InvocationError::Dropped("that message was deleted in Telegram"))?;
            let media = message
                .media()
                .ok_or_else(|| InvocationError::Dropped("that message has no file"))?;
            let mut iter = client
                .iter_download(&media)
                .chunk_size(STREAM_CHUNK)
                .skip_chunks(skip as i32);
            let mut bytes = Vec::with_capacity(want as usize);
            let mut offset = offset_in_chunk;
            while (bytes.len() as u64) < want {
                let Some(data) = iter.next().await? else {
                    break;
                };
                let slice = &data[offset.min(data.len())..];
                let remaining = want - bytes.len() as u64;
                let take = slice.len().min(remaining as usize);
                bytes.extend_from_slice(&slice[..take]);
                offset = 0;
            }
            Ok::<Vec<u8>, InvocationError>(bytes)
        }
        .await;
        match result {
            Ok(bytes) => return Ok(bytes),
            Err(error) => {
                attempt += 1;
                if !backoff(&error, attempt).await {
                    return Err(error.to_string());
                }
            }
        }
    }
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

/// Total bytes of the live entry containing `msg_id`, summed from its parts.
fn entry_total_size(entries: &[DriveEntry], msg_id: i32) -> Option<u64> {
    entries
        .iter()
        .find(|entry| {
            !entry.deleted && (entry.msg_id == msg_id || entry.parts.iter().any(|p| p.msg_id == msg_id))
        })
        .map(|entry| entry.part_list().iter().map(|part| part.size.max(0) as u64).sum())
}

/// `entry_total_size` for the cached index: no network access, no download.
fn indexed_total_size(app: &AppHandle, msg_id: i32) -> Option<u64> {
    entry_total_size(&read_local_index(app).entries, msg_id)
}

/// Serves an entire image in one 200 response, reading it in stream windows.
async fn whole_image_response(
    app: &AppHandle,
    msg_id: i32,
    total: u64,
    mime: &str,
) -> Result<tauri::http::Response<Vec<u8>>, String> {
    use tauri::http::{header, Response, StatusCode};

    let mut bytes = Vec::with_capacity(total.min(IMAGE_FULL_MAX_BYTES) as usize);
    while (bytes.len() as u64) < total {
        let start = bytes.len() as u64;
        let want = (total - start).min(STREAM_MAX_BYTES as u64);
        let piece = stream_range(app, msg_id, start, want).await?;
        if piece.bytes.is_empty() {
            // The index total was stale; serve the bytes that exist.
            break;
        }
        bytes.extend_from_slice(&piece.bytes);
    }
    Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, mime)
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CONTENT_LENGTH, bytes.len())
        .header(header::CACHE_CONTROL, "no-store")
        .body(bytes)
        .map_err(|e| e.to_string())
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
    method: &str,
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
    let indexed_total = indexed_total_size(app, msg_id);

    // HEAD asks only for the metadata: never read file bytes for it.
    if method.eq_ignore_ascii_case("HEAD") {
        let total = match indexed_total {
            Some(total) => total,
            None => stream_range(app, msg_id, 0, 1).await?.total,
        };
        return Response::builder()
            .status(StatusCode::OK)
            .header(header::CONTENT_TYPE, mime)
            .header(header::ACCEPT_RANGES, "bytes")
            .header(header::CONTENT_LENGTH, total.to_string())
            .header(header::CACHE_CONTROL, "no-store")
            .body(Vec::new())
            .map_err(|e| e.to_string());
    }

    // A plain GET of an image carries no Range: serve the whole body so the
    // picture is complete, not an 8 MiB window of it.
    if range_header.is_none() && mime.starts_with("image/") {
        if let Some(total) = indexed_total {
            if total <= IMAGE_FULL_MAX_BYTES {
                return whole_image_response(app, msg_id, total, &mime).await;
            }
        }
    }

    // Suffix ranges ("bytes=-500") need the total size, so probe one byte first
    // when the index does not know it.
    let suffix = range_header
        .and_then(|header| header.trim().strip_prefix("bytes=-"))
        .and_then(|value| value.trim().parse::<u64>().ok());
    let (start, requested_end) = if let Some(length) = suffix {
        let total = match indexed_total {
            Some(total) => total,
            None => stream_range(app, msg_id, 0, 1).await?.total,
        };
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
    #[test]
    fn local_status_needs_no_network_and_requires_a_known_channel() {
        let mut config = StoredConfig::default();
        assert!(!local_status(&config).authorized);
        config.api_id = "123".into();
        assert!(!local_status(&config).authorized);
        config.channel_id = Some(42);
        config.channel_title = Some("VGallery Drive".into());
        let status = local_status(&config);
        assert!(status.authorized);
        assert_eq!(status.channel_title.as_deref(), Some("VGallery Drive"));
    }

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
            file_modified_at: None,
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

    fn android_index(id_space: Option<&str>, ids: [i64; 2]) -> Vec<u8> {
        let mut value = serde_json::json!({
            "version": 1, "rev": 3, "updatedAt": 9,
            "entries": [{
                "id": format!("m{}", ids[0]), "folder": "/", "name": "clip.mp4",
                "mime": "video/mp4", "kind": "video", "size": 10,
                "msgId": ids[0], "thumbMsgId": ids[1],
                "createdAt": 1, "modifiedAt": 2, "deleted": false,
                "parts": [{ "msgId": ids[0], "size": 10 }]
            }],
            "tags": [], "folders": []
        });
        if let Some(space) = id_space {
            value["idSpace"] = space.into();
        }
        serde_json::to_vec(&value).unwrap()
    }

    #[test]
    fn android_index_with_server_ids_is_read() {
        let index = parse_remote_index(&android_index(Some("server"), [2051, 2052])).unwrap();
        assert_eq!(index.entries[0].msg_id, 2051);
        assert_eq!(index.entries[0].thumb_msg_id, Some(2052));
        assert_eq!(index.id_space.as_deref(), Some("server"));
    }

    #[test]
    fn the_files_own_date_survives_a_save_and_may_be_missing() {
        let mut index = parse_remote_index(&android_index(Some("server"), [2051, 2052])).unwrap();
        assert_eq!(index.entries[0].file_modified_at, None);
        index.entries[0].file_modified_at = Some(1_700_000_000_000);
        let saved = serde_json::to_value(&index).unwrap();
        assert_eq!(saved["entries"][0]["fileModifiedAt"], 1_700_000_000_000i64);
        let read = parse_remote_index(&serde_json::to_vec(&saved).unwrap()).unwrap();
        assert_eq!(read.entries[0].file_modified_at, Some(1_700_000_000_000));
    }

    #[test]
    fn legacy_tdlib_ids_are_converted_instead_of_failing_the_whole_copy() {
        // 2051 << 20 does not fit an i32: this copy used to be dropped silently.
        let tdlib = [2051 * TD_SERVER_ID_MULTIPLIER, 2052 * TD_SERVER_ID_MULTIPLIER];
        let index = parse_remote_index(&android_index(None, tdlib)).unwrap();
        assert_eq!(index.entries[0].msg_id, 2051);
        assert_eq!(index.entries[0].thumb_msg_id, Some(2052));
        assert_eq!(index.entries[0].parts[0].msg_id, 2051);
        assert_eq!(index.entries[0].id, "m2051");
    }

    #[test]
    fn ordinary_ids_without_a_marker_are_left_alone() {
        // One id that is not a multiple of 2^20 proves the index is already shared ids.
        let index = parse_remote_index(&android_index(None, [2051, 2052])).unwrap();
        assert_eq!(index.entries[0].msg_id, 2051);
        assert_eq!(index.entries[0].id, "m2051");
    }

    #[test]
    fn unreadable_index_reports_why() {
        let error = parse_remote_index(b"{ nope").err().unwrap();
        assert!(error.contains("not valid JSON"), "{error}");
        let broken = serde_json::json!({ "entries": [{ "id": "x" }] }).to_string();
        let error = parse_remote_index(broken.as_bytes()).err().unwrap();
        assert!(error.contains("could not be read"), "{error}");
    }

    #[test]
    fn channel_pushes_are_recognised() {
        use grammers_client::tl;
        let none = tl::enums::Updates::UpdateShort(tl::types::UpdateShort {
            update: tl::enums::Update::DialogFilters,
            date: 0,
        });
        assert!(!updates_touch_channel(&none));
    }

    #[test]
    fn qr_url_is_unpadded_base64url() {
        assert_eq!(qr_url(&[0xfb, 0xff]), "tg://login?token=-_8");
        assert_eq!(qr_url(&[]), "tg://login?token=");
    }

    #[test]
    fn login_token_update_is_recognised() {
        use grammers_client::tl;
        let scanned = tl::enums::Updates::UpdateShort(tl::types::UpdateShort {
            update: tl::enums::Update::LoginToken,
            date: 0,
        });
        assert!(updates_contain_login_token(&scanned));

        let other = tl::enums::Updates::UpdateShort(tl::types::UpdateShort {
            update: tl::enums::Update::DialogFilters,
            date: 0,
        });
        assert!(!updates_contain_login_token(&other));

        let combined = tl::enums::Updates::Updates(tl::types::Updates {
            updates: vec![tl::enums::Update::DialogFilters, tl::enums::Update::LoginToken],
            users: Vec::new(),
            chats: Vec::new(),
            date: 0,
            seq: 0,
        });
        assert!(updates_contain_login_token(&combined));
    }

    #[test]
    fn flood_wait_is_read_from_the_rpc_error() {
        use grammers_client::sender::RpcError;
        let flood = InvocationError::Rpc(RpcError {
            code: 420,
            name: "FLOOD_WAIT".into(),
            value: Some(7),
            caused_by: None,
        });
        assert_eq!(flood_wait_secs(&flood), Some(7));
        assert!(is_retryable(&flood));

        let server = InvocationError::Rpc(RpcError {
            code: 500,
            name: "INTERNAL".into(),
            value: None,
            caused_by: None,
        });
        assert_eq!(flood_wait_secs(&server), None);
        assert!(is_retryable(&server));

        let invalid = InvocationError::Rpc(RpcError {
            code: 400,
            name: "CHAT_INVALID".into(),
            value: None,
            caused_by: None,
        });
        assert!(!is_retryable(&invalid));
    }

    #[test]
    fn expired_file_reference_is_recognised() {
        use grammers_client::sender::RpcError;
        let error = InvocationError::Rpc(RpcError {
            code: 400,
            name: "FILE_REFERENCE_EXPIRED".into(),
            value: None,
            caused_by: None,
        });
        assert!(is_file_reference_error(&error));
        assert!(!is_file_reference_error(&InvocationError::Dropped("x")));
    }

    #[test]
    fn thumbnails_still_in_use_are_kept() {
        let thumb_entry = |id: &str, thumb: i32, deleted: bool| DriveEntry {
            id: id.into(),
            folder: "/".into(),
            name: format!("{id}.jpg"),
            mime: "image/jpeg".into(),
            kind: "image".into(),
            size: 1,
            msg_id: 1,
            parts: Vec::new(),
            thumb_msg_id: Some(thumb),
            width: 0,
            height: 0,
            created_at: 0,
            modified_at: 0,
            file_modified_at: None,
            deleted,
        };
        let index = DriveIndex {
            version: 1,
            entries: vec![thumb_entry("live", 5, false), thumb_entry("gone", 6, true)],
            ..Default::default()
        };
        // 5 is still used by a live entry; 6 is only used by a tombstone.
        assert_eq!(unreferenced_thumb_ids(&index, vec![5, 6, 6, 7]), vec![6, 7]);
    }

    #[test]
    fn deleting_a_folder_tombstones_its_whole_subtree_and_survives_a_stale_save() {
        let entry = |id: &str, folder: &str, msg: i32| -> DriveEntry {
            serde_json::from_value(serde_json::json!({
                "id": id, "folder": folder, "name": id, "mime": "image/jpeg", "kind": "image",
                "size": 1, "msgId": msg, "createdAt": 1, "modifiedAt": 1, "deleted": false,
            }))
            .unwrap()
        };
        let folder = |path: &str| DriveFolder {
            path: path.into(),
            created_at: 1,
            modified_at: 1,
            deleted: false,
        };
        let stale = DriveIndex {
            version: 1,
            entries: vec![
                entry("a", "/trip", 1),
                entry("b", "/trip/day1", 2),
                entry("c", "/trips", 3),
                entry("d", "/", 4),
                entry("e", "/", 5),
            ],
            folders: vec![folder("/trip"), folder("/trip/day1"), folder("/trips")],
            ..Default::default()
        };
        let mut index = stale.clone();
        let now = now_ms();
        let (mut messages, _) =
            tombstone_selection(&mut index, &["d".into()], &["/trip".into(), "/".into()], now);
        messages.sort_unstable();
        assert_eq!(messages, vec![1, 2, 4]);

        // An upload that started before the delete saves its old copy afterwards.
        let merged = merge_index(index, stale);
        let mut alive: Vec<&str> = merged
            .entries
            .iter()
            .filter(|e| !e.deleted)
            .map(|e| e.id.as_str())
            .collect();
        alive.sort_unstable();
        assert_eq!(alive, vec!["c", "e"]);
        let folders: Vec<&str> = merged
            .folders
            .iter()
            .filter(|f| !f.deleted)
            .map(|f| f.path.as_str())
            .collect();
        assert_eq!(folders, vec!["/trips"]);
    }

    #[test]
    fn merge_keeps_the_id_space_marker() {
        let bare = DriveIndex::default();
        let marked = DriveIndex { id_space: Some("server".into()), ..Default::default() };
        // Either side's marker survives, whichever side it came from.
        assert_eq!(merge_index(bare.clone(), marked.clone()).id_space.as_deref(), Some("server"));
        assert_eq!(merge_index(marked.clone(), bare).id_space.as_deref(), Some("server"));
        // And it round-trips through the JSON "server" writes.
        let text = serde_json::to_string(&marked).unwrap();
        assert!(text.contains("\"idSpace\":\"server\""), "{text}");
        let parsed: DriveIndex = serde_json::from_str(&text).unwrap();
        assert_eq!(parsed.id_space.as_deref(), Some("server"));
        // A marker-less index stays marker-less (Android then migrates it).
        let text = serde_json::to_string(&DriveIndex::default()).unwrap();
        assert!(!text.contains("idSpace"), "{text}");
    }

    #[test]
    fn tag_and_folder_tombstones_are_kept() {
        let old = now_ms() - TOMBSTONE_TTL_MS - 1;
        let local = DriveIndex {
            version: 1,
            tags: vec![DriveTag {
                id: "t1".into(),
                name: "Old".into(),
                media_ids: Vec::new(),
                folder_paths: Vec::new(),
                created_at: 1,
                modified_at: old,
                deleted: true,
            }],
            folders: vec![DriveFolder { path: "/gone".into(), created_at: 1, modified_at: old, deleted: true }],
            ..Default::default()
        };
        let merged = merge_index(local, DriveIndex::default());
        // Unlike media entries, deleted tags/folders outlive the tombstone TTL:
        // dropping them would let another device resurrect them.
        assert_eq!(merged.tags.len(), 1);
        assert!(merged.tags[0].deleted);
        assert_eq!(merged.folders.len(), 1);
        assert!(merged.folders[0].deleted);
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
            file_modified_at: None,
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
    fn entry_total_size_sums_every_part_without_network() {
        let split = entry(
            1,
            3_800_000_000,
            vec![
                DrivePart { msg_id: 1, size: 1_900_000_000 },
                DrivePart { msg_id: 2, size: 1_900_000_000 },
            ],
        );
        let single = entry(7, 1234, Vec::new());
        let mut gone = entry(9, 500, Vec::new());
        gone.deleted = true;
        let entries = vec![split, single, gone];
        // Every part id resolves to the whole file's total.
        assert_eq!(entry_total_size(&entries, 1), Some(3_800_000_000));
        assert_eq!(entry_total_size(&entries, 2), Some(3_800_000_000));
        // An older entry without parts is one message of its size.
        assert_eq!(entry_total_size(&entries, 7), Some(1234));
        // Tombstones and unknown ids have no local total.
        assert_eq!(entry_total_size(&entries, 9), None);
        assert_eq!(entry_total_size(&entries, 99), None);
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

    #[test]
    fn equal_modified_at_tombstone_wins() {
        // Recent, or the 30-day tombstone pruning would drop it.
        let stamp = now_ms() - 1_000;
        let mut alive = entry(1, 10, Vec::new());
        alive.modified_at = stamp;
        let mut tombstone = alive.clone();
        tombstone.deleted = true;

        // Remote tombstone vs local live copy: the tombstone wins.
        let merged = merge_index(
            DriveIndex { version: 1, entries: vec![alive.clone()], ..Default::default() },
            DriveIndex { version: 1, entries: vec![tombstone.clone()], ..Default::default() },
        );
        assert!(merged.entries[0].deleted);

        // Local tombstone vs remote live copy: it also wins (same rule both ways).
        let merged = merge_index(
            DriveIndex { version: 1, entries: vec![tombstone], ..Default::default() },
            DriveIndex { version: 1, entries: vec![alive.clone()], ..Default::default() },
        );
        assert!(merged.entries[0].deleted);

        // Two live copies on a tie keep the local one, as before.
        let mut local = alive.clone();
        local.name = "local.jpg".into();
        let mut remote = alive;
        remote.name = "remote.jpg".into();
        let merged = merge_index(
            DriveIndex { version: 1, entries: vec![local], ..Default::default() },
            DriveIndex { version: 1, entries: vec![remote], ..Default::default() },
        );
        assert_eq!(merged.entries[0].name, "local.jpg");
    }
}
