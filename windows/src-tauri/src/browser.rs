//! Embedded VGallery Browser: one child WebView2 per tab inside the main window.
//!
//! Each tab owns its webview (label `vg-tab-*`), so switching tabs keeps the
//! page alive instead of navigating a shared webview. Every tab shares the main
//! window's WebView2 environment, so cookies and logins carry across tabs.

use tauri::{
    webview::{DownloadEvent, NewWindowResponse, WebviewBuilder},
    AppHandle, Emitter, LogicalPosition, LogicalSize, Manager, WebviewUrl, Window,
};
use url::Url;

use std::collections::HashMap;
use std::io::Cursor;
use std::path::{Path, PathBuf};
use std::time::Duration;

use webview2_com::Microsoft::Web::WebView2::Win32::{
    ICoreWebView2_13, ICoreWebView2BrowserExtension, ICoreWebView2Profile7,
};
use windows::core::{HSTRING, PWSTR};
use windows::core::BOOL;

#[derive(Clone, serde::Serialize)]
pub struct BrowserNavEvent {
    pub label: String,
    pub url: String,
}

#[derive(Clone, serde::Serialize)]
pub struct BrowserTitleEvent {
    pub label: String,
    pub title: String,
}

/// What a tab's page is doing, for the toolbar and the tab strip.
#[derive(Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BrowserStateEvent {
    pub label: String,
    /// `start`, `commit` (a real page replaced the old one), `history` or `done`.
    pub kind: &'static str,
    pub url: String,
    pub can_back: bool,
    pub can_forward: bool,
    pub ok: bool,
    pub error: Option<&'static str>,
}

/// A browser shortcut pressed while the page, not the app, had the keyboard.
#[derive(Clone, serde::Serialize)]
pub struct BrowserKeyEvent {
    pub key: &'static str,
    pub ctrl: bool,
    pub shift: bool,
    pub alt: bool,
}

#[derive(Clone, serde::Serialize)]
pub struct BrowserFullscreenEvent {
    pub label: String,
    pub on: bool,
}

/// A link that asked for a new tab.
#[derive(Clone, serde::Serialize)]
pub struct BrowserPopupEvent {
    pub label: String,
    pub url: String,
    pub background: bool,
}

fn main_window(app: &AppHandle) -> Result<Window, String> {
    app.get_window("main")
        .ok_or_else(|| "The main window is not available.".to_string())
}

fn parse_url(raw: &str) -> Result<Url, String> {
    let trimmed = raw.trim();
    // Extension pages (options, popups) live on chrome-extension:// and have no host.
    if trimmed.to_ascii_lowercase().starts_with("chrome-extension://") {
        return trimmed
            .parse::<Url>()
            .map_err(|e| format!("Invalid extension page: {e}"));
    }
    trimmed.parse::<Url>().map_err(|e| format!("Invalid URL: {e}"))
}

fn webview(app: &AppHandle, label: &str) -> Result<tauri::Webview, String> {
    app.get_webview(label)
        .ok_or_else(|| "The browser view is not open.".to_string())
}

/// Logical (CSS pixel) rectangle of the browser host element.
fn set_bounds(
    app: &AppHandle,
    webview: &tauri::Webview,
    x: f64,
    y: f64,
    width: f64,
    height: f64,
) -> Result<(), String> {
    let scale = main_window(app)?.scale_factor().map_err(|e| e.to_string())?;
    let left = (x * scale).round() as i32;
    let top = (y * scale).round() as i32;
    let w = (width * scale).round().max(0.0) as i32;
    let h = (height * scale).round().max(0.0) as i32;
    webview
        .with_webview(move |platform| unsafe {
            use windows::Win32::Foundation::{HWND, RECT};
            use windows::Win32::UI::WindowsAndMessaging::{SetWindowPos, SWP_NOACTIVATE, SWP_NOZORDER};

            let controller = platform.controller();
            let _ = controller.SetBounds(RECT {
                left: 0,
                top: 0,
                right: w,
                bottom: h,
            });
            let mut hwnd = HWND::default();
            if controller.ParentWindow(&mut hwnd).is_ok() {
                let _ = SetWindowPos(hwnd, None, left, top, w, h, SWP_NOZORDER | SWP_NOACTIVATE);
            }
        })
        .map_err(|e| e.to_string())
}

fn set_visible(webview: &tauri::Webview, visible: bool) -> Result<(), String> {
    webview
        .with_webview(move |platform| unsafe {
            use windows::Win32::Foundation::HWND;
            use windows::Win32::UI::WindowsAndMessaging::{
                SetWindowPos, ShowWindow, HWND_TOP, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE, SW_HIDE,
                SW_SHOW,
            };

            let controller = platform.controller();
            let _ = controller.SetIsVisible(visible);
            // The container HWND keeps eating mouse input even when the
            // WebView2 widget is hidden, so hide the whole child window.
            let mut hwnd = HWND::default();
            if controller.ParentWindow(&mut hwnd).is_ok() {
                let _ = ShowWindow(hwnd, if visible { SW_SHOW } else { SW_HIDE });
                if visible {
                    // Keep the page above the main webview and sibling tabs.
                    let _ = SetWindowPos(
                        hwnd,
                        Some(HWND_TOP),
                        0,
                        0,
                        0,
                        0,
                        SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
                    );
                }
            }
        })
        .map_err(|e| e.to_string())
}

/// COM interface pointers are just addresses; the environment is only ever
/// used on the WebView2 UI thread, so it is safe to hand to the builder.
struct SendEnv(webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2Environment);
unsafe impl Send for SendEnv {}

/// The main window's WebView2 environment, so every tab shares cookies/logins.
fn shared_environment(app: &AppHandle) -> Option<SendEnv> {
    let main = app.get_webview("main")?;
    let (tx, rx) = std::sync::mpsc::channel();
    main.with_webview(move |platform| {
        let _ = tx.send(SendEnv(platform.environment()));
    })
    .ok()?;
    rx.recv_timeout(std::time::Duration::from_secs(10)).ok()
}

fn core_action(
    app: &AppHandle,
    label: &str,
    action: fn(&webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2),
) -> Result<(), String> {
    let webview = webview(app, label)?;
    webview
        .with_webview(move |platform| unsafe {
            if let Ok(core) = platform.controller().CoreWebView2() {
                action(&core);
            }
        })
        .map_err(|e| e.to_string())
}

/// Why a page could not be reached, or `None` when the app should not cover the page.
///
/// Certificate problems keep WebView2's own warning, which explains the risk.
/// Downloads and stopped loads end as "aborted"/"cancelled" and are not failures.
fn navigation_error(status: i32) -> Option<&'static str> {
    match status {
        6 | 12 => Some("unreachable"),
        7 => Some("timeout"),
        8 => Some("bad-response"),
        10 => Some("reset"),
        11 => Some("offline"),
        13 => Some("not-found"),
        15 => Some("redirect"),
        _ => None,
    }
}

/// The JavaScript `key` of a browser shortcut the app handles, if this is one.
///
/// Everything else (Ctrl+F, Ctrl+R, Ctrl+P, copy, paste...) stays with the page.
fn shortcut_key(vk: u32, ctrl: bool, shift: bool, alt: bool) -> Option<&'static str> {
    if alt {
        // Ctrl+Alt is AltGr on many keyboards: it types characters.
        return (vk == 0x44 && !ctrl && !shift).then_some("d");
    }
    if !ctrl {
        return None;
    }
    match vk {
        0x09 => Some("tab"),
        0x54 => Some("t"),
        0xBB | 0x6B => Some("="),
        0xBD | 0x6D => Some("-"),
        _ if shift => None,
        0x21 => Some("pageup"),
        0x22 => Some("pagedown"),
        0x44 => Some("d"),
        0x4C => Some("l"),
        0x57 => Some("w"),
        0x30 | 0x60 => Some("0"),
        0x31..=0x39 => {
            const DIGITS: [&str; 9] = ["1", "2", "3", "4", "5", "6", "7", "8", "9"];
            Some(DIGITS[(vk - 0x31) as usize])
        }
        _ => None,
    }
}

fn key_down(vk: i32) -> bool {
    use windows::Win32::UI::Input::KeyboardAndMouse::GetKeyState;
    unsafe { GetKeyState(vk) < 0 }
}

const VK_SHIFT: i32 = 0x10;
const VK_CONTROL: i32 = 0x11;
const VK_ALT: i32 = 0x12;

/// Reports loading, history, full screen and shortcuts of a tab to the app UI.
fn watch_page(app: &AppHandle, webview: &tauri::Webview, label: &str) {
    let app = app.clone();
    let label = label.to_string();
    let _ = webview.with_webview(move |platform| unsafe {
        use std::cell::{Cell, RefCell};
        use std::rc::Rc;
        use webview2_com::Microsoft::Web::WebView2::Win32::{
            ICoreWebView2, COREWEBVIEW2_KEY_EVENT_KIND_KEY_DOWN,
            COREWEBVIEW2_KEY_EVENT_KIND_SYSTEM_KEY_DOWN,
        };
        use webview2_com::{
            take_pwstr, AcceleratorKeyPressedEventHandler,
            ContainsFullScreenElementChangedEventHandler, ContentLoadingEventHandler,
            HistoryChangedEventHandler, NavigationCompletedEventHandler,
            NavigationStartingEventHandler, SourceChangedEventHandler,
        };

        let controller = platform.controller();
        let Ok(core) = controller.CoreWebView2() else {
            return;
        };
        let mut token = 0i64;

        let send = {
            let app = app.clone();
            let label = label.clone();
            move |core: &ICoreWebView2,
                  kind: &'static str,
                  url: Option<String>,
                  ok: bool,
                  error: Option<&'static str>| {
                let mut back = BOOL::default();
                let mut forward = BOOL::default();
                let _ = core.CanGoBack(&mut back);
                let _ = core.CanGoForward(&mut forward);
                let url = url.unwrap_or_else(|| {
                    let mut raw = PWSTR::null();
                    match core.Source(&mut raw) {
                        Ok(()) => take_pwstr(raw),
                        Err(_) => String::new(),
                    }
                });
                let _ = app.emit(
                    "vgallery:browser-state",
                    BrowserStateEvent {
                        label: label.clone(),
                        kind,
                        url,
                        can_back: back.as_bool(),
                        can_forward: forward.as_bool(),
                        ok,
                        error,
                    },
                );
            }
        };

        // The newest navigation: an older one ending must not stop the spinner.
        let current = Rc::new(Cell::new(0u64));
        let target = Rc::new(RefCell::new(String::new()));

        let (report, id, url) = (send.clone(), current.clone(), target.clone());
        let _ = core.add_NavigationStarting(
            &NavigationStartingEventHandler::create(Box::new(move |core, args| {
                let (Some(core), Some(args)) = (core, args) else {
                    return Ok(());
                };
                // Host schemes (popup, video button) are cancelled before this runs.
                let mut cancelled = BOOL::default();
                args.Cancel(&mut cancelled)?;
                if cancelled.as_bool() {
                    return Ok(());
                }
                let mut navigation = 0u64;
                args.NavigationId(&mut navigation)?;
                let mut raw = PWSTR::null();
                args.Uri(&mut raw)?;
                let uri = take_pwstr(raw);
                id.set(navigation);
                url.replace(uri.clone());
                report(&core, "start", Some(uri), true, None);
                Ok(())
            })),
            &mut token,
        );

        let report = send.clone();
        let _ = core.add_ContentLoading(
            &ContentLoadingEventHandler::create(Box::new(move |core, args| {
                let (Some(core), Some(args)) = (core, args) else {
                    return Ok(());
                };
                let mut failed = BOOL::default();
                args.IsErrorPage(&mut failed)?;
                if !failed.as_bool() {
                    report(&core, "commit", None, true, None);
                }
                Ok(())
            })),
            &mut token,
        );

        let (report, id, url) = (send.clone(), current, target);
        let _ = core.add_NavigationCompleted(
            &NavigationCompletedEventHandler::create(Box::new(move |core, args| {
                let (Some(core), Some(args)) = (core, args) else {
                    return Ok(());
                };
                let mut navigation = 0u64;
                args.NavigationId(&mut navigation)?;
                // 0: the first load began before these handlers were attached.
                if id.get() != 0 && id.get() != navigation {
                    return Ok(());
                }
                let mut success = BOOL::default();
                args.IsSuccess(&mut success)?;
                let error = if success.as_bool() {
                    None
                } else {
                    let mut status = Default::default();
                    args.WebErrorStatus(&mut status)?;
                    navigation_error(status.0)
                };
                let failed_url = error.map(|_| url.borrow().clone()).filter(|url| !url.is_empty());
                report(&core, "done", failed_url, success.as_bool(), error);
                Ok(())
            })),
            &mut token,
        );

        // Sites such as YouTube change the address without loading a page.
        let report = send.clone();
        let _ = core.add_SourceChanged(
            &SourceChangedEventHandler::create(Box::new(move |core, _| {
                if let Some(core) = core {
                    report(&core, "history", None, true, None);
                }
                Ok(())
            })),
            &mut token,
        );
        let report = send;
        let _ = core.add_HistoryChanged(
            &HistoryChangedEventHandler::create(Box::new(move |core, _| {
                if let Some(core) = core {
                    report(&core, "history", None, true, None);
                }
                Ok(())
            })),
            &mut token,
        );

        // Without this a full-screen video only fills the tab's own rectangle.
        let full_app = app.clone();
        let _ = core.add_ContainsFullScreenElementChanged(
            &ContainsFullScreenElementChangedEventHandler::create(Box::new(move |core, _| {
                if let Some(core) = core {
                    let mut on = BOOL::default();
                    core.ContainsFullScreenElement(&mut on)?;
                    let _ = full_app.emit(
                        "vgallery:browser-fullscreen",
                        BrowserFullscreenEvent { label: label.clone(), on: on.as_bool() },
                    );
                }
                Ok(())
            })),
            &mut token,
        );

        // The page is a separate native view, so the app never sees its keys.
        let _ = controller.add_AcceleratorKeyPressed(
            &AcceleratorKeyPressedEventHandler::create(Box::new(move |_, args| {
                let Some(args) = args else {
                    return Ok(());
                };
                let mut kind = Default::default();
                args.KeyEventKind(&mut kind)?;
                if kind != COREWEBVIEW2_KEY_EVENT_KIND_KEY_DOWN
                    && kind != COREWEBVIEW2_KEY_EVENT_KIND_SYSTEM_KEY_DOWN
                {
                    return Ok(());
                }
                let mut vk = 0u32;
                args.VirtualKey(&mut vk)?;
                let (ctrl, shift, alt) =
                    (key_down(VK_CONTROL), key_down(VK_SHIFT), key_down(VK_ALT));
                if let Some(key) = shortcut_key(vk, ctrl, shift, alt) {
                    args.SetHandled(true)?;
                    let _ = app.emit(
                        "vgallery:browser-key",
                        BrowserKeyEvent { key, ctrl, shift, alt },
                    );
                }
                Ok(())
            })),
            &mut token,
        );
    });
}

/// Opens a tab's webview (or reuses it) at `url` over the host rectangle.
#[tauri::command]
pub async fn browser_open(
    app: AppHandle,
    label: String,
    url: String,
    x: f64,
    y: f64,
    width: f64,
    height: f64,
) -> Result<(), String> {
    let parsed = parse_url(&url)?;
    if let Some(existing) = app.get_webview(&label) {
        existing.navigate(parsed).map_err(|e| e.to_string())?;
        set_bounds(&app, &existing, x, y, width, height)?;
        set_visible(&existing, true)?;
        return Ok(());
    }

    let window = main_window(&app)?;
    let environment = shared_environment(&app);
    let handle_download = app.clone();
    let handle_popup = app.clone();
    let label_new = label.clone();
    let handle_extension = app.clone();
    let label_popup = label.clone();
    let handle_social = app.clone();
    let label_social = label.clone();
    let handle_nav = app.clone();
    let handle_title = app.clone();
    let label_nav = label.clone();
    let label_title = label.clone();
    let mut builder = WebviewBuilder::new(label.clone(), WebviewUrl::External(parsed))
        .browser_extensions_enabled(true)
        .initialization_script(POPUP_INJECT)
        .initialization_script(crate::social::BUTTON_SCRIPT)
        .on_navigation(move |url| {
            if url.scheme() == crate::social::SCHEME {
                let _ = handle_social.emit("vgallery:browser-social", label_social.clone());
                return false;
            }
            if url.scheme() == POPUP_SCHEME {
                // The site setting decides; a page cannot open popups by itself.
                let allowed = handle_extension
                    .state::<PopupState>()
                    .popup_enabled(&label_popup);
                if allowed {
                    if let Ok(target) = popup_target(url) {
                        let _ = open_popup_window(&handle_extension, &target);
                    }
                }
                return false;
            }
            true
        })
        .on_download(move |_webview, event| match event {
            DownloadEvent::Requested { url, .. } => {
                let _ = handle_download.emit("vgallery:browser-download", url.to_string());
                // Hand off to the in-app Downloads manager instead of WebView2's saver.
                false
            }
            _ => true,
        })
        .on_new_window(move |url, _features| {
            if !crate::adblock::is_blocked(url.as_str()) {
                let _ = handle_popup.emit(
                    "vgallery:browser-popup",
                    BrowserPopupEvent {
                        label: label_new.clone(),
                        url: url.to_string(),
                        // Ctrl+click opens behind the current tab; adding Shift brings it forward.
                        background: key_down(VK_CONTROL) && !key_down(VK_SHIFT),
                    },
                );
            }
            NewWindowResponse::Deny
        })
        .on_page_load(move |_webview, payload| {
            let _ = handle_nav.emit(
                "vgallery:browser-nav",
                BrowserNavEvent {
                    label: label_nav.clone(),
                    url: payload.url().to_string(),
                },
            );
        })
        .on_document_title_changed(move |_webview, title| {
            let _ = handle_title.emit(
                "vgallery:browser-title",
                BrowserTitleEvent {
                    label: label_title.clone(),
                    title,
                },
            );
        });

    if let Some(environment) = environment {
        builder = builder.with_environment(environment.0);
    }

    let webview = window
        .add_child(builder, LogicalPosition::new(x, y), LogicalSize::new(width, height))
        .map_err(|e| format!("Could not open the browser view: {e}"))?;
    crate::adblock::install(&webview);
    watch_page(&app, &webview, &label);
    set_visible(&webview, true)?;
    Ok(())
}

#[tauri::command]
pub async fn browser_set_bounds(
    app: AppHandle,
    label: String,
    x: f64,
    y: f64,
    width: f64,
    height: f64,
) -> Result<(), String> {
    let webview = webview(&app, &label)?;
    set_bounds(&app, &webview, x, y, width, height)
}

#[tauri::command]
pub async fn browser_set_visible(app: AppHandle, label: String, visible: bool) -> Result<(), String> {
    let webview = webview(&app, &label)?;
    set_visible(&webview, visible)
}

#[tauri::command]
pub async fn browser_navigate(app: AppHandle, label: String, url: String) -> Result<(), String> {
    let webview = webview(&app, &label)?;
    webview.navigate(parse_url(&url)?).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn browser_back(app: AppHandle, label: String) -> Result<(), String> {
    core_action(&app, &label, |core| unsafe {
        let _ = core.GoBack();
    })
}

#[tauri::command]
pub async fn browser_forward(app: AppHandle, label: String) -> Result<(), String> {
    core_action(&app, &label, |core| unsafe {
        let _ = core.GoForward();
    })
}

#[tauri::command]
pub async fn browser_reload(app: AppHandle, label: String) -> Result<(), String> {
    core_action(&app, &label, |core| unsafe {
        let _ = core.Reload();
    })
}

#[tauri::command]
pub async fn browser_stop(app: AppHandle, label: String) -> Result<(), String> {
    core_action(&app, &label, |core| unsafe {
        let _ = core.Stop();
    })
}

/// Gives the keyboard to a tab's page, or back to the app (`main`).
#[tauri::command]
pub async fn browser_focus(app: AppHandle, label: String) -> Result<(), String> {
    if label != "main" && !label.starts_with("vg-tab-") {
        return Err("Not a browser tab.".to_string());
    }
    webview(&app, &label)?.set_focus().map_err(|e| e.to_string())
}

/// Fills the screen with the page's full-screen video, or restores the window.
#[tauri::command]
pub async fn browser_fullscreen(app: AppHandle, on: bool) -> Result<(), String> {
    main_window(&app)?.set_fullscreen(on).map_err(|e| e.to_string())
}

/// Suspends a hidden tab to free its CPU and memory; showing it wakes it up.
/// Returns false when the tab is still in use (visible or playing sound).
#[tauri::command]
pub async fn browser_sleep(app: AppHandle, label: String) -> Result<bool, String> {
    let webview = webview(&app, &label)?;
    let (tx, rx) = std::sync::mpsc::channel();
    webview
        .with_webview(move |platform| unsafe {
            use webview2_com::Microsoft::Web::WebView2::Win32::{ICoreWebView2_3, ICoreWebView2_8};
            use webview2_com::TrySuspendCompletedHandler;
            use windows::core::Interface;

            let sleep = || -> windows::core::Result<bool> {
                let controller = platform.controller();
                let mut busy = BOOL::default();
                controller.IsVisible(&mut busy)?;
                if busy.as_bool() {
                    return Ok(false);
                }
                let core = controller.CoreWebView2()?;
                core.cast::<ICoreWebView2_8>()?.IsDocumentPlayingAudio(&mut busy)?;
                if busy.as_bool() {
                    return Ok(false);
                }
                core.cast::<ICoreWebView2_3>()?
                    .TrySuspend(&TrySuspendCompletedHandler::create(Box::new(|_, _| Ok(()))))?;
                Ok(true)
            };
            let _ = tx.send(sleep().map_err(|e| e.message()));
        })
        .map_err(|e| e.to_string())?;
    rx.recv_timeout(Duration::from_secs(10))
        .map_err(|e| e.to_string())?
}

#[tauri::command]
pub async fn browser_current_url(app: AppHandle, label: String) -> Result<String, String> {
    let webview = webview(&app, &label)?;
    webview.url().map(|u| u.to_string()).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn browser_close(app: AppHandle, label: String) -> Result<(), String> {
    if let Some(webview) = app.get_webview(&label) {
        webview.close().map_err(|e| e.to_string())?;
    }
    if let Some(state) = app.try_state::<PopupState>() {
        state.set_popup_enabled(&label, false);
    }
    Ok(())
}

/// JPEG snapshot (base64) of a tab's page.
///
/// In-app popovers are regular HTML, and a native child webview always paints
/// above them. Taking a snapshot lets the app hide the child window while an
/// overlay is open and still show the page behind it, like Chrome does.
#[tauri::command]
pub async fn browser_capture(app: AppHandle, label: String) -> Result<String, String> {
    let webview = webview(&app, &label)?;
    let (tx, rx) = std::sync::mpsc::channel::<Result<String, String>>();
    webview
        .with_webview(move |platform| {
            use webview2_com::CallDevToolsProtocolMethodCompletedHandler;
            use windows::core::HSTRING;

            let start = (|| -> Result<(), String> {
                let core = unsafe { platform.controller().CoreWebView2() }.map_err(|e| e.to_string())?;
                let done = tx.clone();
                let handler = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(
                    move |status, json| {
                        let _ = done.send(match status {
                            Ok(()) => image_data(&json),
                            Err(error) => Err(error.message()),
                        });
                        Ok(())
                    },
                ));
                unsafe {
                    core.CallDevToolsProtocolMethod(
                        &HSTRING::from("Page.captureScreenshot"),
                        &HSTRING::from(
                            r#"{"format":"jpeg","quality":85,"fromSurface":true,"captureBeyondViewport":false}"#,
                        ),
                        &handler,
                    )
                }
                .map_err(|e| e.to_string())
            })();
            if let Err(error) = start {
                let _ = tx.send(Err(error));
            }
        })
        .map_err(|e| e.to_string())?;
    rx.recv_timeout(std::time::Duration::from_secs(10))
        .map_err(|e| e.to_string())?
}

/// Pulls `data` out of the `Page.captureScreenshot` result JSON.
fn image_data(json: &str) -> Result<String, String> {
    const KEY: &str = "\"data\":\"";
    let start = json
        .find(KEY)
        .ok_or_else(|| "Screenshot was empty".to_string())?
        + KEY.len();
    let rest = &json[start..];
    let end = rest
        .find('"')
        .ok_or_else(|| "Screenshot was malformed".to_string())?;
    if end == 0 {
        return Err("Screenshot was empty".to_string());
    }
    Ok(rest[..end].to_string())
}

/// Runs one DevTools-protocol method on a tab and returns its result JSON.
///
/// This is the single door the front end uses for page scripting (find in page,
/// reader mode, media scan, user-agent override): `Runtime.evaluate` with
/// `returnByValue` gives results back, which `WebView::eval` cannot.
fn cdp_call(webview: &tauri::Webview, method: String, params: String) -> Result<String, String> {
    let (tx, rx) = std::sync::mpsc::channel::<Result<String, String>>();
    webview
        .with_webview(move |platform| {
            use webview2_com::CallDevToolsProtocolMethodCompletedHandler;

            let start = (|| -> Result<(), String> {
                let core = unsafe { platform.controller().CoreWebView2() }.map_err(|e| e.to_string())?;
                let done = tx.clone();
                let handler = CallDevToolsProtocolMethodCompletedHandler::create(Box::new(
                    move |status, json| {
                        let _ = done.send(match status {
                            Ok(()) => Ok(json),
                            Err(error) => Err(error.message()),
                        });
                        Ok(())
                    },
                ));
                unsafe {
                    core.CallDevToolsProtocolMethod(
                        &HSTRING::from(method.as_str()),
                        &HSTRING::from(params.as_str()),
                        &handler,
                    )
                }
                .map_err(|e| e.to_string())
            })();
            if let Err(error) = start {
                let _ = tx.send(Err(error));
            }
        })
        .map_err(|e| e.to_string())?;
    rx.recv_timeout(Duration::from_secs(15))
        .map_err(|e| e.to_string())?
}

/// Calls a DevTools method (e.g. `Runtime.evaluate`) on a tab; returns the raw result JSON.
#[tauri::command]
pub async fn browser_cdp(
    app: AppHandle,
    label: String,
    method: String,
    params: String,
) -> Result<String, String> {
    // Only the methods the browser UI needs; this is not a general debugging door.
    const ALLOWED: [&str; 4] = [
        "Runtime.evaluate",
        "Emulation.setUserAgentOverride",
        "Emulation.setEmulatedMedia",
        "Page.reload",
    ];
    if !ALLOWED.contains(&method.as_str()) {
        return Err(format!("{method} is not available."));
    }
    let webview = webview(&app, &label)?;
    cdp_call(&webview, method, params)
}

/// Page zoom for one tab (1.0 = 100%), kept by WebView2 across navigations.
#[tauri::command]
pub async fn browser_set_zoom(app: AppHandle, label: String, factor: f64) -> Result<(), String> {
    let webview = webview(&app, &label)?;
    let factor = factor.clamp(0.25, 5.0);
    webview
        .with_webview(move |platform| unsafe {
            let _ = platform.controller().SetZoomFactor(factor);
        })
        .map_err(|e| e.to_string())
}

/// Clears the shared WebView2 cache and cookies for the browser.
#[tauri::command]
pub async fn browser_clear_data(app: AppHandle, label: String) -> Result<(), String> {
    let webview = webview(&app, &label)?;
    webview
        .with_webview(move |platform| unsafe {
            use windows::core::HSTRING;

            if let Ok(core) = platform.controller().CoreWebView2() {
                let _ = core.CallDevToolsProtocolMethod(
                    &HSTRING::from("Network.clearBrowserCache"),
                    &HSTRING::from("{}"),
                    None,
                );
                let _ = core.CallDevToolsProtocolMethod(
                    &HSTRING::from("Network.clearBrowserCookies"),
                    &HSTRING::from("{}"),
                    None,
                );
            }
        })
        .map_err(|e| e.to_string())
}

// ---------------------------------------------------------------------------
// Browser extensions
// ---------------------------------------------------------------------------
//
// WebView2 can host unpacked Chrome extensions (Manifest V3) when the shared
// environment is created with `AreBrowserExtensionsEnabled`. Extension sources
// are copied into the app data folder so they keep working even if the user
// later deletes the folder they installed from.

#[derive(Clone, serde::Serialize)]
pub struct BrowserExtensionInfo {
    pub id: String,
    pub name: String,
    pub enabled: bool,
    /// Data URL of the extension's toolbar icon, when it has one.
    pub icon: Option<String>,
    /// `chrome-extension://<id>/<options page>` when the manifest declares one.
    pub options: Option<String>,
}

fn extensions_root(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app
        .path()
        .app_local_data_dir()
        .map_err(|e| e.to_string())?
        .join("extensions");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    Ok(dir)
}

fn registry_file(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(extensions_root(app)?.join(".installed.json"))
}

fn load_registry(app: &AppHandle) -> HashMap<String, String> {
    registry_file(app)
        .ok()
        .and_then(|path| std::fs::read_to_string(path).ok())
        .and_then(|text| serde_json::from_str(&text).ok())
        .unwrap_or_default()
}

fn save_registry(app: &AppHandle, registry: &HashMap<String, String>) {
    if let Ok(path) = registry_file(app) {
        if let Ok(text) = serde_json::to_string_pretty(registry) {
            let _ = std::fs::write(path, text);
        }
    }
}

/// Turns an extension file into a data URL the web UI can show.
fn file_data_url(path: &Path) -> Option<String> {
    use base64::Engine;

    let bytes = std::fs::read(path).ok()?;
    if bytes.len() > 512 * 1024 {
        return None;
    }
    let mime = match path
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase())
        .as_deref()
    {
        Some("svg") => "image/svg+xml",
        Some("jpg") | Some("jpeg") => "image/jpeg",
        Some("gif") => "image/gif",
        Some("webp") => "image/webp",
        _ => "image/png",
    };
    Some(format!(
        "data:{mime};base64,{}",
        base64::engine::general_purpose::STANDARD.encode(bytes)
    ))
}

/// Toolbar icon and options page declared by an extension's manifest.
///
/// Icons come from `icons` or `action.default_icon`; the manifest is inside the
/// extension folder that `browser_extensions_add` copied into app data.
fn manifest_details(folder: &str, id: &str) -> (Option<String>, Option<String>) {
    let root = Path::new(folder);
    let Ok(text) = std::fs::read_to_string(root.join("manifest.json")) else {
        return (None, None);
    };
    let Ok(manifest) = serde_json::from_str::<serde_json::Value>(&text) else {
        return (None, None);
    };

    let icon_from = |value: Option<&serde_json::Value>| -> Option<String> {
        let value = value?;
        if let Some(path) = value.as_str() {
            return file_data_url(&root.join(path));
        }
        let object = value.as_object()?;
        // Prefer 32px, then the closest larger, then the closest smaller size.
        let mut entries: Vec<(u64, &str)> = object
            .iter()
            .filter_map(|(size, path)| {
                Some((size.parse::<u64>().ok()?, path.as_str()?))
            })
            .collect();
        entries.sort_by_key(|(size, _)| {
            if *size >= 32 {
                (0, size.abs_diff(32))
            } else {
                (1, 32 - size)
            }
        });
        entries
            .first()
            .and_then(|(_, path)| file_data_url(&root.join(path)))
    };
    let icon = icon_from(manifest.get("icons")).or_else(|| {
        icon_from(
            manifest
                .get("action")
                .or_else(|| manifest.get("browser_action"))
                .and_then(|action| action.get("default_icon")),
        )
    });

    let options = manifest
        .get("options_ui")
        .and_then(|ui| ui.get("page"))
        .or_else(|| manifest.get("options_page"))
        .and_then(|page| page.as_str())
        .map(|page| format!("chrome-extension://{id}/{}", page.trim_start_matches('/')));

    (icon, options)
}

fn slugify(raw: &str) -> String {    let mut slug = String::new();
    for ch in raw.chars() {
        if ch.is_ascii_alphanumeric() {
            slug.push(ch.to_ascii_lowercase());
        } else if slug.chars().last().map(|c| c != '-').unwrap_or(false) {
            slug.push('-');
        }
    }
    let trimmed = slug.trim_matches('-').to_string();
    let out: String = trimmed.chars().take(48).collect();
    if out.is_empty() {
        "extension".to_string()
    } else {
        out
    }
}

fn copy_dir(source: &Path, dest: &Path) -> Result<(), String> {
    for entry in walkdir::WalkDir::new(source).into_iter().filter_map(|e| e.ok()) {
        let relative = entry.path().strip_prefix(source).map_err(|e| e.to_string())?;
        let target = dest.join(relative);
        if entry.file_type().is_dir() {
            std::fs::create_dir_all(&target).map_err(|e| e.to_string())?;
        } else if entry.file_type().is_file() {
            if let Some(parent) = target.parent() {
                std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            std::fs::copy(entry.path(), &target).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

fn extract_zip(bytes: &[u8], dest: &Path) -> Result<(), String> {
    let mut archive = zip::ZipArchive::new(Cursor::new(bytes)).map_err(|e| e.to_string())?;
    for index in 0..archive.len() {
        let mut entry = archive.by_index(index).map_err(|e| e.to_string())?;
        let Some(relative) = entry.enclosed_name() else {
            continue;
        };
        let target = dest.join(relative);
        if entry.is_dir() {
            std::fs::create_dir_all(&target).map_err(|e| e.to_string())?;
        } else {
            if let Some(parent) = target.parent() {
                std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let mut file = std::fs::File::create(&target).map_err(|e| e.to_string())?;
            std::io::copy(&mut entry, &mut file).map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

/// A `.crx` is a small header followed by a plain zip archive.
fn crx_payload(bytes: Vec<u8>) -> Result<Vec<u8>, String> {
    if bytes.len() < 16 || &bytes[..4] != b"Cr24" {
        return Err("That .crx file is not a Chrome extension.".to_string());
    }
    let read_u32 = |offset: usize| -> usize {
        u32::from_le_bytes([bytes[offset], bytes[offset + 1], bytes[offset + 2], bytes[offset + 3]])
            as usize
    };
    let start = match read_u32(4) {
        // v3 layout: "Cr24" | version | header size | header | zip.
        // Offsets 0..12 are already the prefix, so the zip starts at 12 + header size.
        3 => 12 + read_u32(8),
        // v2 layout: "Cr24" | version | key size | sig size | key | sig | zip.
        2 => 16 + read_u32(8) + read_u32(12),
        _ => return Err("That .crx version is not supported.".to_string()),
    };
    if start >= bytes.len() {
        return Err("That .crx file is incomplete.".to_string());
    }
    Ok(bytes[start..].to_vec())
}

/// Copies/unpacks an extension into the app data folder and returns its path.
fn prepare_extension(app: &AppHandle, source: &str) -> Result<PathBuf, String> {
    let src = PathBuf::from(source);
    if !src.exists() {
        return Err("That file or folder no longer exists.".to_string());
    }
    let root = extensions_root(app)?;
    let file_name = src
        .file_name()
        .and_then(|name| name.to_str())
        .unwrap_or("extension");
    let stem = Path::new(file_name)
        .file_stem()
        .and_then(|name| name.to_str())
        .unwrap_or(file_name);
    let slug = slugify(stem);
    let mut dest = root.join(&slug);
    let mut suffix = 2;
    while dest.exists() {
        dest = root.join(format!("{slug}-{suffix}"));
        suffix += 1;
    }

    let extension = src
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.to_ascii_lowercase());
    if src.is_dir() {
        copy_dir(&src, &dest)?;
    } else if matches!(extension.as_deref(), Some("zip") | Some("crx")) {
        let bytes = std::fs::read(&src).map_err(|e| e.to_string())?;
        let payload = if extension.as_deref() == Some("crx") {
            crx_payload(bytes)?
        } else {
            bytes
        };
        extract_zip(&payload, &dest)?;
    } else {
        return Err("Pick an unpacked extension folder or a .zip / .crx file.".to_string());
    }

    if !dest.join("manifest.json").exists() {
        // Most archives wrap the extension in a single top-level folder.
        let mut children: Vec<PathBuf> = std::fs::read_dir(&dest)
            .map_err(|e| e.to_string())?
            .filter_map(|entry| entry.ok().map(|entry| entry.path()))
            .filter(|path| path.is_dir())
            .collect();
        if children.len() == 1 && children[0].join("manifest.json").exists() {
            let inner = children.remove(0);
            let parked = root.join(format!(
                "{}-unpacked",
                dest.file_name().and_then(|name| name.to_str()).unwrap_or(&slug)
            ));
            let _ = std::fs::remove_dir_all(&parked);
            std::fs::rename(&inner, &parked).map_err(|e| e.to_string())?;
            let _ = std::fs::remove_dir_all(&dest);
            std::fs::rename(&parked, &dest).map_err(|e| e.to_string())?;
        } else {
            let _ = std::fs::remove_dir_all(&dest);
            return Err(
                "That folder has no manifest.json, so it is not a Chrome extension.".to_string(),
            );
        }
    }
    Ok(dest)
}

/// Runs `action` with the WebView2 profile shared by every browser tab.
fn profile_action<T, F>(app: &AppHandle, action: F) -> Result<T, String>
where
    T: Send + 'static,
    F: FnOnce(&ICoreWebView2Profile7, std::sync::mpsc::Sender<Result<T, String>>) -> Result<(), String>
        + Send
        + 'static,
{
    let main = app
        .get_webview("main")
        .ok_or_else(|| "The main window is not available.".to_string())?;
    let (tx, rx) = std::sync::mpsc::channel::<Result<T, String>>();
    let fallback = tx.clone();
    main.with_webview(move |platform| {
        let result = (|| -> Result<(), String> {
            use windows::core::Interface;

            let core = unsafe { platform.controller().CoreWebView2() }.map_err(|e| e.to_string())?;
            let newer: ICoreWebView2_13 = core.cast().map_err(|e| e.to_string())?;
            let profile: ICoreWebView2Profile7 = unsafe { newer.Profile() }
                .map_err(|e| e.to_string())?
                .cast()
                .map_err(|e| e.to_string())?;
            action(&profile, tx)
        })();
        if let Err(error) = result {
            let _ = fallback.send(Err(error));
        }
    })
    .map_err(|e| e.to_string())?;
    rx.recv_timeout(Duration::from_secs(30))
        .map_err(|_| "WebView2 did not answer the extension request.".to_string())?
}

fn extension_id(extension: &ICoreWebView2BrowserExtension) -> Option<String> {
    let mut raw = PWSTR::null();
    unsafe { extension.Id(&mut raw) }.ok()?;
    Some(webview2_com::take_pwstr(raw))
}

fn extension_name(extension: &ICoreWebView2BrowserExtension) -> String {
    let mut raw = PWSTR::null();
    match unsafe { extension.Name(&mut raw) } {
        Ok(()) => webview2_com::take_pwstr(raw),
        Err(_) => "Extension".to_string(),
    }
}

/// Extensions WebView2 loads by itself. They cannot really be removed (the
/// runtime brings them back), so the app hides them from the list.
fn is_builtin_extension(id: &str, name: &str) -> bool {
    const EDGE_PDF_VIEWER: &str = "mhjfbmdgcfjbbpaeojofohoefgiehjai";
    id == EDGE_PDF_VIEWER
        || name == "Microsoft Edge PDF Viewer"
        || name == "Microsoft Clipboard Extension"
}

fn read_extensions(
    list: Option<&webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2BrowserExtensionList>,
    folders: &HashMap<String, String>,
) -> Result<Vec<BrowserExtensionInfo>, String> {
    let Some(list) = list else {
        return Ok(Vec::new());
    };
    let mut count = 0u32;
    unsafe { list.Count(&mut count) }.map_err(|e| e.to_string())?;
    let mut items = Vec::new();
    for index in 0..count {
        let extension = unsafe { list.GetValueAtIndex(index) }.map_err(|e| e.to_string())?;
        let mut enabled = BOOL::default();
        unsafe { extension.IsEnabled(&mut enabled) }.map_err(|e| e.to_string())?;
        let id = extension_id(&extension).unwrap_or_default();
        let name = extension_name(&extension);
        if is_builtin_extension(&id, &name) {
            continue;
        }
        let (icon, options) = match folders.get(&id) {
            Some(folder) => manifest_details(folder, &id),
            None => (None, None),
        };
        items.push(BrowserExtensionInfo {
            id,
            name,
            enabled: enabled.as_bool(),
            icon,
            options,
        });
    }
    Ok(items)
}

/// Finds an installed extension and hands it to `action` once.
fn with_extension<F>(app: &AppHandle, id: &str, action: F) -> Result<(), String>
where
    F: FnOnce(
            ICoreWebView2BrowserExtension,
            std::sync::mpsc::Sender<Result<(), String>>,
        ) -> Result<(), String>
        + Send
        + 'static,
{
    let wanted = id.to_string();
    profile_action(app, move |profile, tx| {
        let done = tx.clone();
        let handler = webview2_com::ProfileGetBrowserExtensionsCompletedHandler::create(Box::new(
            move |status, list| {
                let result = (|| -> Result<(), String> {
                    status.map_err(|error| error.message())?;
                    let mut found = None;
                    if let Some(list) = list {
                        let mut count = 0u32;
                        unsafe { list.Count(&mut count) }.map_err(|e| e.to_string())?;
                        for index in 0..count {
                            let extension =
                                unsafe { list.GetValueAtIndex(index) }.map_err(|e| e.to_string())?;
                            if extension_id(&extension).as_deref() == Some(wanted.as_str()) {
                                found = Some(extension);
                                break;
                            }
                        }
                    }
                    let extension =
                        found.ok_or_else(|| "That extension is no longer installed.".to_string())?;
                    action(extension, done.clone())
                })();
                if let Err(error) = result {
                    let _ = done.send(Err(error));
                }
                Ok(())
            },
        ));
        unsafe { profile.GetBrowserExtensions(&handler) }.map_err(|e| e.to_string())
    })
}

#[tauri::command]
pub async fn browser_extensions_list(app: AppHandle) -> Result<Vec<BrowserExtensionInfo>, String> {
    let folders = load_registry(&app);
    profile_action(&app, move |profile, tx| {
        let done = tx.clone();
        let folders = folders.clone();
        let handler = webview2_com::ProfileGetBrowserExtensionsCompletedHandler::create(Box::new(
            move |status, list| {
                let result = (|| -> Result<Vec<BrowserExtensionInfo>, String> {
                    status.map_err(|error| error.message())?;
                    read_extensions(list.as_ref(), &folders)
                })();
                let _ = done.send(result);
                Ok(())
            },
        ));
        unsafe { profile.GetBrowserExtensions(&handler) }.map_err(|e| e.to_string())
    })
}

#[tauri::command]
pub async fn browser_extensions_add(app: AppHandle, path: String) -> Result<(), String> {
    let folder = prepare_extension(&app, &path)?;
    let registry_app = app.clone();
    let registry_folder = folder.to_string_lossy().to_string();
    let cleanup = folder.clone();
    let result = profile_action(&app, move |profile, tx| {
        let done = tx.clone();
        let registry_app = registry_app.clone();
        let registry_folder = registry_folder.clone();
        let handler = webview2_com::ProfileAddBrowserExtensionCompletedHandler::create(Box::new(
            move |status, extension| {
                let result = status.map_err(|error| error.message());
                if result.is_ok() {
                    if let Some(id) = extension.as_ref().and_then(extension_id) {
                        let mut registry = load_registry(&registry_app);
                        registry.insert(id, registry_folder.clone());
                        save_registry(&registry_app, &registry);
                    }
                }
                let _ = done.send(result);
                Ok(())
            },
        ));
        let folder = HSTRING::from(folder.as_path());
        unsafe { profile.AddBrowserExtension(&folder, &handler) }.map_err(|e| e.to_string())
    });
    if result.is_err() {
        let _ = std::fs::remove_dir_all(&cleanup);
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_unreachable_pages_get_the_error_screen() {
        assert_eq!(navigation_error(13), Some("not-found"));
        assert_eq!(navigation_error(11), Some("offline"));
        // Unknown (4xx pages), bad certificates, downloads and stopped loads.
        for status in [0, 1, 2, 3, 4, 5, 9, 14, 16, 17] {
            assert_eq!(navigation_error(status), None, "status {status}");
        }
    }

    #[test]
    fn browser_shortcuts_are_taken_from_the_page() {
        assert_eq!(shortcut_key(0x54, true, false, false), Some("t"));
        assert_eq!(shortcut_key(0x54, true, true, false), Some("t"));
        assert_eq!(shortcut_key(0x09, true, true, false), Some("tab"));
        assert_eq!(shortcut_key(0x31, true, false, false), Some("1"));
        assert_eq!(shortcut_key(0x39, true, false, false), Some("9"));
        assert_eq!(shortcut_key(0x44, false, false, true), Some("d"));
    }

    #[test]
    fn typing_and_page_shortcuts_stay_with_the_page() {
        assert_eq!(shortcut_key(0x54, false, false, false), None);
        assert_eq!(shortcut_key(0x46, true, false, false), None); // Ctrl+F
        assert_eq!(shortcut_key(0x43, true, false, false), None); // Ctrl+C
        assert_eq!(shortcut_key(0x4C, true, true, false), None); // Ctrl+Shift+L
        assert_eq!(shortcut_key(0x54, true, false, true), None); // AltGr+T
        assert_eq!(shortcut_key(0x44, true, false, true), None); // AltGr+D
    }

    #[test]
    fn snapshot_data_is_extracted() {
        assert_eq!(image_data(r#"{"data":"abc=="}"#).unwrap(), "abc==");
        assert!(image_data(r#"{"data":""}"#).is_err());
        assert!(image_data("{}").is_err());
    }

    #[test]
    fn crx_v3_header_is_skipped() {
        let mut bytes = b"Cr24".to_vec();
        bytes.extend_from_slice(&3u32.to_le_bytes());
        bytes.extend_from_slice(&3u32.to_le_bytes());
        bytes.extend_from_slice(b"hdr");
        bytes.extend_from_slice(b"PK\x03\x04payload");
        assert_eq!(crx_payload(bytes).unwrap(), b"PK\x03\x04payload");
    }

    #[test]
    fn crx_v2_header_is_skipped() {
        let mut bytes = b"Cr24".to_vec();
        bytes.extend_from_slice(&2u32.to_le_bytes());
        bytes.extend_from_slice(&3u32.to_le_bytes());
        bytes.extend_from_slice(&3u32.to_le_bytes());
        bytes.extend_from_slice(b"key");
        bytes.extend_from_slice(b"sig");
        bytes.extend_from_slice(b"zipdata");
        assert_eq!(crx_payload(bytes).unwrap(), b"zipdata");
    }

    #[test]
    fn crx_rejects_plain_zip() {
        assert!(crx_payload(b"PK\x03\x04not-a-crx".to_vec()).is_err());
    }

    #[test]
    fn zip_extracts_extension_files() {
        use std::io::Write;

        let archive_path = std::env::temp_dir().join(format!(
            "vgallery-ext-test-{}.zip",
            std::process::id()
        ));
        {
            let file = std::fs::File::create(&archive_path).unwrap();
            let mut writer = zip::ZipWriter::new(file);
            let options = zip::write::SimpleFileOptions::default();
            writer.start_file("manifest.json", options).unwrap();
            writer.write_all(b"{\"manifest_version\":3}").unwrap();
            writer.start_file("js/content.js", options).unwrap();
            writer.write_all(b"document.title = 'x';").unwrap();
            writer.finish().unwrap();
        }
        let bytes = std::fs::read(&archive_path).unwrap();
        let _ = std::fs::remove_file(&archive_path);
        let dest = std::env::temp_dir().join(format!(
            "vgallery-ext-test-out-{}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&dest);
        extract_zip(&bytes, &dest).unwrap();
        assert!(dest.join("manifest.json").exists());
        assert!(dest.join("js").join("content.js").exists());
        let _ = std::fs::remove_dir_all(&dest);
    }
}

#[tauri::command]
pub async fn browser_extensions_set_enabled(
    app: AppHandle,
    id: String,
    enabled: bool,
) -> Result<(), String> {
    with_extension(&app, &id, move |extension, tx| {
        let done = tx.clone();
        let handler = webview2_com::BrowserExtensionEnableCompletedHandler::create(Box::new(
            move |status| {
                let _ = done.send(status.map_err(|error| error.message()));
                Ok(())
            },
        ));
        unsafe { extension.Enable(enabled, &handler) }.map_err(|e| e.to_string())
    })
}

#[tauri::command]
pub async fn browser_extensions_remove(app: AppHandle, id: String) -> Result<(), String> {
    let folder = load_registry(&app).get(&id).cloned();
    let result = with_extension(&app, &id, move |extension, tx| {
        let done = tx.clone();
        let handler = webview2_com::BrowserExtensionRemoveCompletedHandler::create(Box::new(
            move |status| {
                let _ = done.send(status.map_err(|error| error.message()));
                Ok(())
            },
        ));
        unsafe { extension.Remove(&handler) }.map_err(|e| e.to_string())
    });
    if result.is_ok() {
        let mut registry = load_registry(&app);
        if registry.remove(&id).is_some() {
            save_registry(&app, &registry);
        }
        if let (Some(folder), Ok(root)) = (folder, extensions_root(&app)) {
            let path = PathBuf::from(folder);
            if path.starts_with(&root) {
                let _ = std::fs::remove_dir_all(path);
            }
        }
    }
    result
}

// ---------------------------------------------------------------------------
// Native popup windows
// ---------------------------------------------------------------------------
//
// Chrome-style popup windows: on saved sites, a link that would open a new
// context (or every link, depending on the mode) opens in a small resizable
// window instead of a tab. The page script asks the host by navigating to
// `vgallery-popup:<base64url>`; `on_navigation` cancels that navigation and
// opens the real window.

const POPUP_SCHEME: &str = "vgallery-popup";

/// Runs inside popup windows: minimal scrollbars plus a slim, hover-only
/// strip for dragging (the window is borderless) and closing it.
const POPUP_CHROME_INJECT: &str = r#"
(() => {
  if (window.__vgPopupChrome) return;
  window.__vgPopupChrome = true;

  // Chrome actions travel through the host scheme (the popup's webview has no
  // IPC permission for remote pages): on_navigation performs them natively.
  function ask(action) {
    try {
      location.href = "vgallery-popup:!" + action;
    } catch {
      // Nothing else to do.
    }
  }

  function install() {
    const root = document.documentElement;
    if (!root || document.getElementById("vg-popup-chrome")) return;

    const style = document.createElement("style");
    style.id = "vg-popup-chrome-style";
    style.textContent = `
      ::-webkit-scrollbar { width: 4px; height: 4px; background: transparent; }
      ::-webkit-scrollbar-track, ::-webkit-scrollbar-corner { background: transparent; }
      ::-webkit-scrollbar-thumb { background: rgba(128, 128, 128, 0.32); }
      ::-webkit-scrollbar-thumb:hover { background: rgba(128, 128, 128, 0.6); }
      #vg-popup-chrome {
        position: fixed; top: 0; left: 0; right: 0; height: 18px;
        z-index: 2147483647; pointer-events: none;
        opacity: 0.3; transition: opacity 0.15s ease;
      }
      #vg-popup-chrome:hover { opacity: 1; }
      #vg-popup-drag {
        position: absolute; top: 4px; left: 8px;
        width: 44px; height: 10px; cursor: move; pointer-events: auto;
        background: rgba(20, 20, 20, 0.55);
      }
      #vg-popup-drag::after {
        content: "";
        position: absolute; inset: 4px 6px;
        background: repeating-linear-gradient(90deg, rgba(255,255,255,0.55) 0 2px, transparent 2px 6px);
      }
      #vg-popup-close {
        position: absolute; top: 2px; right: 6px;
        display: grid; place-items: center;
        width: 16px; height: 16px; padding: 0;
        border: 0; border-radius: 0; cursor: pointer;
        pointer-events: auto;
        background: rgba(20, 20, 20, 0.55); color: rgba(255, 255, 255, 0.8);
        font: 10px/1 system-ui, sans-serif;
      }
      #vg-popup-close:hover { background: rgba(190, 40, 40, 0.9); color: #fff; }
      @media print { #vg-popup-chrome { display: none; } }
    `;
    (document.head || root).append(style);

    const bar = document.createElement("div");
    bar.id = "vg-popup-chrome";
    bar.setAttribute("aria-hidden", "true");
    const drag = document.createElement("div");
    drag.id = "vg-popup-drag";
    drag.title = "Drag to move";
    drag.addEventListener("mousedown", (event) => {
      if (event.button !== 0) return;
      event.preventDefault();
      ask("drag");
    });
    const close = document.createElement("button");
    close.id = "vg-popup-close";
    close.type = "button";
    close.title = "Close";
    close.textContent = "\u00d7";
    close.addEventListener("click", () => ask("close"));
    bar.append(drag, close);
    root.append(bar);
  }

  if (document.documentElement) install();
  else document.addEventListener("DOMContentLoaded", install, { once: true });
})();
"#;

/// Runs in every browser tab before the page scripts (all frames).
const POPUP_INJECT: &str = r#"
(() => {
  if (window.__vgPopupHooked) return;
  window.__vgPopupHooked = true;

  const nativeOpen = window.open.bind(window);
  let suppressUrl = "";
  let suppressUntil = 0;

  function config() {
    try {
      const root = document.documentElement;
      const raw = root && root.getAttribute("data-vg-popup");
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      return parsed && typeof parsed === "object" ? parsed : null;
    } catch {
      return null;
    }
  }

  function encode(text) {
    const bytes = new TextEncoder().encode(text);
    let binary = "";
    for (const byte of bytes) binary += String.fromCharCode(byte);
    return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }

  function openPopup(href) {
    try {
      location.href = "vgallery-popup:" + encode(href);
    } catch {
      // The host scheme is unavailable; do nothing.
    }
  }

  function recentlyHandled(url) {
    return url === suppressUrl && Date.now() < suppressUntil;
  }

  function markHandled(url) {
    suppressUrl = url;
    suppressUntil = Date.now() + 700;
  }

  function hasHref(node) {
    if (node.hasAttribute && node.hasAttribute("href")) return true;
    return typeof node.href === "string" && node.href !== "";
  }

  function anchorFrom(event) {
    const path = typeof event.composedPath === "function" ? event.composedPath() : [];
    for (const node of path) {
      if (node && node.nodeType === 1 && node.localName === "a" && hasHref(node)) return node;
    }
    const target = event.target;
    if (target && target.nodeType === 1 && typeof target.closest === "function") {
      return target.closest("a[href]");
    }
    return null;
  }

  function linkHref(anchor) {
    try {
      if (typeof anchor.href === "string" && anchor.href) return new URL(anchor.href, location.href).href;
      if (anchor.href && typeof anchor.href.baseVal === "string") {
        return new URL(anchor.href.baseVal, location.href).href;
      }
      const attr = anchor.getAttribute && anchor.getAttribute("href");
      if (!attr || attr.startsWith("javascript:")) return "";
      return new URL(attr, location.href).href;
    } catch {
      return "";
    }
  }

  function opensNewContext(anchor, event) {
    if (event.button === 1 || event.metaKey || event.ctrlKey || event.shiftKey) return true;
    const target = String(
      (typeof anchor.target === "string" && anchor.target) ||
        (anchor.getAttribute && anchor.getAttribute("target")) ||
        ""
    ).toLowerCase();
    return target !== "" && target !== "_self" && target !== "_parent" && target !== "_top";
  }

  function isHashOnly(url) {
    try {
      const here = new URL(location.href);
      return (
        url.origin === here.origin &&
        url.pathname === here.pathname &&
        url.search === here.search &&
        url.hash !== here.hash
      );
    } catch {
      return false;
    }
  }

  function wantsPopup(anchor, event) {
    const cfg = config();
    if (!cfg || !cfg.enabled || event.altKey || event.defaultPrevented) return false;
    if (anchor.hasAttribute && anchor.hasAttribute("download")) return false;
    if (anchor.closest && anchor.closest("[contenteditable='true']")) return false;
    const href = linkHref(anchor);
    if (!href) return false;
    let url;
    try {
      url = new URL(href);
    } catch {
      return false;
    }
    if (url.protocol !== "http:" && url.protocol !== "https:") return false;
    if (isHashOnly(url)) return false;
    if (cfg.mode === "all") return true;
    return opensNewContext(anchor, event);
  }

  function onActivate(event) {
    if (event.type === "click" && event.button !== 0) return;
    if (event.type === "auxclick" && event.button !== 1) return;
    const anchor = anchorFrom(event);
    if (!anchor || !wantsPopup(anchor, event)) return;
    const href = linkHref(anchor);
    if (!href || recentlyHandled(href)) {
      event.preventDefault();
      event.stopImmediatePropagation();
      return;
    }
    event.preventDefault();
    event.stopImmediatePropagation();
    markHandled(href);
    openPopup(href);
  }

  function onMouseDown(event) {
    if (event.button !== 1) return;
    const anchor = anchorFrom(event);
    if (!anchor || !wantsPopup(anchor, event)) return;
    event.preventDefault();
  }

  function mode() {
    const cfg = config();
    return cfg && cfg.mode === "all" ? "all" : "newtab";
  }

  document.addEventListener("mousedown", onMouseDown, true);
  document.addEventListener("mouseup", onMouseDown, true);
  document.addEventListener("click", (event) => { if (mode() === "all") onActivate(event); }, true);
  document.addEventListener("auxclick", (event) => { if (mode() === "all") onActivate(event); }, true);
  document.addEventListener("click", (event) => { if (mode() !== "all") onActivate(event); }, false);
  document.addEventListener("auxclick", (event) => { if (mode() !== "all") onActivate(event); }, false);

  window.open = function (url, target, features) {
    let href = "";
    try {
      const parsed = url == null || url === "" ? null : new URL(String(url), location.href);
      if (parsed && (parsed.protocol === "http:" || parsed.protocol === "https:")) href = parsed.href;
    } catch {
      href = "";
    }
    const cfg = config();
    const name = String(target || "").toLowerCase();
    const staysHere = name === "_self" || name === "_parent" || name === "_top";
    if (!href || !cfg || !cfg.enabled || staysHere || recentlyHandled(href)) {
      return nativeOpen(url, target, features);
    }
    markHandled(href);
    openPopup(href);
    return {
      closed: false,
      opener: window,
      name,
      focus() {},
      blur() {},
      close() { this.closed = true; },
      postMessage() {},
      location: {
        href,
        assign() {},
        replace() {},
        toString() { return href; },
      },
    };
  };
})();
"#;

#[derive(Clone, serde::Serialize, serde::Deserialize)]
pub struct PopupBounds {
    pub width: f64,
    pub height: f64,
    pub left: Option<f64>,
    pub top: Option<f64>,
}

impl Default for PopupBounds {
    fn default() -> Self {
        Self { width: 980.0, height: 720.0, left: None, top: None }
    }
}

fn normalize_popup_size(width: f64, height: f64) -> (f64, f64) {
    let w = if width.is_finite() { width.round() } else { 980.0 };
    let h = if height.is_finite() { height.round() } else { 720.0 };
    (w.clamp(240.0, 2400.0), h.clamp(180.0, 1600.0))
}

#[derive(Default)]
struct PopupStateInner {
    /// Popup window label -> the URL it shows.
    windows: HashMap<String, String>,
    /// Browser tab label -> whether the popup setting is on for its site.
    enabled: HashMap<String, bool>,
    /// Last known bounds, mirrored to disk.
    bounds: Option<PopupBounds>,
    last_save: Option<std::time::Instant>,
    seq: u64,
}

/// Popup windows and their remembered bounds.
#[derive(Default)]
pub struct PopupState {
    inner: std::sync::Mutex<PopupStateInner>,
}

impl PopupState {
    /// The frontend mirrors the per-site popup setting here, so the injected
    /// page script cannot open popups on sites where the user turned it off.
    pub(crate) fn set_popup_enabled(&self, label: &str, enabled: bool) {
        if let Ok(mut inner) = self.inner.lock() {
            inner.enabled.insert(label.to_string(), enabled);
        }
    }

    pub(crate) fn popup_enabled(&self, label: &str) -> bool {
        self.inner
            .lock()
            .map(|inner| inner.enabled.get(label).copied().unwrap_or(false))
            .unwrap_or(false)
    }
}

fn popup_bounds_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(crate::data_dir(app)?.join("popup_bounds.json"))
}

fn load_popup_bounds(app: &AppHandle) -> PopupBounds {
    if let Some(state) = app.try_state::<PopupState>() {
        if let Ok(inner) = state.inner.lock() {
            if let Some(bounds) = &inner.bounds {
                return bounds.clone();
            }
        }
    }
    popup_bounds_path(app)
        .ok()
        .and_then(|path| std::fs::read_to_string(path).ok())
        .and_then(|text| serde_json::from_str(&text).ok())
        .unwrap_or_default()
}

fn save_popup_bounds(app: &AppHandle, bounds: &PopupBounds) -> Result<(), String> {
    let path = popup_bounds_path(app)?;
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string_pretty(bounds).map_err(|e| e.to_string())?;
    std::fs::write(path, text).map_err(|e| e.to_string())
}

/// Remembers the window's client size and outer position (logical pixels).
fn remember_popup_bounds(window: &tauri::WebviewWindow) {
    let Ok(scale) = window.scale_factor() else {
        return;
    };
    let (Ok(size), Ok(pos)) = (window.inner_size(), window.outer_position()) else {
        return;
    };
    let (width, height) = normalize_popup_size(size.width as f64 / scale, size.height as f64 / scale);
    let bounds = PopupBounds {
        width,
        height,
        left: Some((pos.x as f64 / scale).round()),
        top: Some((pos.y as f64 / scale).round()),
    };
    let app = window.app_handle().clone();
    let Some(state) = app.try_state::<PopupState>() else {
        return;
    };
    let Ok(mut inner) = state.inner.lock() else {
        return;
    };
    inner.bounds = Some(bounds.clone());
    let now = std::time::Instant::now();
    let due = inner
        .last_save
        .map(|last| now.duration_since(last).as_millis() >= 400)
        .unwrap_or(true);
    if due {
        inner.last_save = Some(now);
        drop(inner);
        let _ = save_popup_bounds(&app, &bounds);
    }
}

fn popup_target(url: &Url) -> Result<String, String> {
    use base64::Engine;

    let bytes = base64::engine::general_purpose::URL_SAFE_NO_PAD
        .decode(url.path())
        .map_err(|e| format!("Bad popup request: {e}"))?;
    String::from_utf8(bytes).map_err(|e| format!("Bad popup URL: {e}"))
}

/// Opens `raw` in a popup window, or focuses the popup already showing it.
fn open_popup_window(app: &AppHandle, raw: &str) -> Result<(), String> {
    let parsed = raw
        .trim()
        .parse::<Url>()
        .map_err(|e| format!("Invalid popup URL: {e}"))?;
    if parsed.scheme() != "http" && parsed.scheme() != "https" {
        return Err("Only http and https links open in popup windows.".to_string());
    }
    let href = parsed.to_string();

    let state = app.state::<PopupState>();
    let bounds = load_popup_bounds(app);
    let (width, height) = normalize_popup_size(bounds.width, bounds.height);
    let label = {
        let mut inner = state.inner.lock().map_err(|e| e.to_string())?;
        inner.seq += 1;
        format!("vg-popup-{}", inner.seq)
    };
    let title = parsed.host_str().unwrap_or("Popup").to_string();

    let mut builder = tauri::WebviewWindowBuilder::new(
        app,
        label.clone(),
        WebviewUrl::External(parsed.clone()),
    )
    .title(&title)
    .inner_size(width, height)
    .min_inner_size(240.0, 180.0)
    .decorations(false)
    .shadow(true)
    .initialization_script(POPUP_CHROME_INJECT)
    // Must match the main window: same WebView2 data folder, same options.
    .browser_extensions_enabled(true);

    if let (Some(left), Some(top)) = (bounds.left, bounds.top) {
        builder = builder.position(left, top);
    } else if let Some(main) = app.get_window("main") {
        if let (Ok(pos), Ok(size), Ok(scale)) =
            (main.outer_position(), main.outer_size(), main.scale_factor())
        {
            let main_width = size.width as f64 / scale;
            let main_height = size.height as f64 / scale;
            let left = pos.x as f64 / scale + (main_width - width) / 2.0;
            let top = pos.y as f64 / scale + ((main_height - height) / 2.0).max(24.0);
            builder = builder.position(left.max(0.0), top.max(0.0));
        }
    }

    let handle_download = app.clone();
    let chrome_app = app.clone();
    let chrome_label = label.clone();
    builder = builder
        .on_download(move |_webview, event| match event {
            DownloadEvent::Requested { url, .. } => {
                let _ = handle_download.emit("vgallery:browser-download", url.to_string());
                // Hand off to the in-app Downloads manager instead of WebView2's saver.
                false
            }
            _ => true,
        })
        .on_navigation(move |url| {
            if url.scheme() == POPUP_SCHEME {
                // The borderless window's drag strip and close button.
                match url.path() {
                    "!drag" => {
                        if let Some(window) = chrome_app.get_webview_window(&chrome_label) {
                            let _ = window.start_dragging();
                        }
                    }
                    "!close" => {
                        if let Some(window) = chrome_app.get_webview_window(&chrome_label) {
                            let _ = window.close();
                        }
                    }
                    _ => {}
                }
                return false;
            }
            !crate::adblock::is_blocked(url.as_str())
        })
        .on_document_title_changed(|window, title| {
            if !title.trim().is_empty() {
                let _ = window.set_title(&title);
            }
        });

    let popup = builder
        .build()
        .map_err(|e| format!("Could not open the popup window: {e}"))?;
    crate::adblock::install(popup.as_ref());
    {
        let mut inner = state.inner.lock().map_err(|e| e.to_string())?;
        inner.windows.insert(label.clone(), href);
    }

    let handle = popup.clone();
    popup.on_window_event(move |event| match event {
        tauri::WindowEvent::Moved(_) | tauri::WindowEvent::Resized(_) => {
            remember_popup_bounds(&handle);
        }
        tauri::WindowEvent::Destroyed => {
            remember_popup_bounds(&handle);
            let app = handle.app_handle().clone();
            if let Some(state) = app.try_state::<PopupState>() {
                if let Ok(mut inner) = state.inner.lock() {
                    inner.windows.remove(handle.label());
                    if let Some(bounds) = inner.bounds.clone() {
                        drop(inner);
                        let _ = save_popup_bounds(&app, &bounds);
                    }
                }
            }
        }
        _ => {}
    });

    let _ = popup.set_focus();
    Ok(())
}

/// Enables or disables link interception for one browser tab.
#[tauri::command]
pub async fn browser_popup_config(
    app: AppHandle,
    label: String,
    enabled: bool,
    mode: String,
) -> Result<(), String> {
    let webview = webview(&app, &label)?;
    if let Some(state) = app.try_state::<PopupState>() {
        state.set_popup_enabled(&label, enabled);
    }
    let mode = if mode == "all" { "all" } else { "newtab" };
    let script = format!(
        "try {{ document.documentElement.setAttribute('data-vg-popup', JSON.stringify({{ enabled: {enabled}, mode: '{mode}' }})); }} catch (error) {{}}"
    );
    webview.eval(script).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn popup_open(app: AppHandle, url: String) -> Result<(), String> {
    open_popup_window(&app, &url)
}

/// Only popup windows may drive their own chrome (the commands are reachable
/// from any webview, so the label check matters).
fn popup_window(window: &tauri::Window) -> Result<(), String> {
    if window.label().starts_with("vg-popup-") {
        Ok(())
    } else {
        Err("Not a popup window.".to_string())
    }
}

#[tauri::command]
pub async fn popup_drag_start(window: tauri::Window) -> Result<(), String> {
    popup_window(&window)?;
    window.start_dragging().map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn popup_close(window: tauri::Window) -> Result<(), String> {
    popup_window(&window)?;
    window.close().map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn popup_bounds_get(app: AppHandle) -> Result<PopupBounds, String> {
    Ok(load_popup_bounds(&app))
}

#[tauri::command]
pub async fn popup_bounds_reset(app: AppHandle) -> Result<PopupBounds, String> {
    let bounds = PopupBounds::default();
    save_popup_bounds(&app, &bounds)?;
    let state = app.state::<PopupState>();
    if let Ok(mut inner) = state.inner.lock() {
        inner.bounds = Some(bounds.clone());
        inner.last_save = None;
    }
    Ok(bounds)
}

#[cfg(test)]
mod popup_tests {
    use super::*;

    #[test]
    fn popup_target_decodes_injected_payload() {
        use base64::Engine;

        let href = "https://example.com/a?b=1&c=2";
        let payload = base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(href);
        let url = Url::parse(&format!("vgallery-popup:{payload}")).unwrap();
        assert_eq!(popup_target(&url).unwrap(), href);
    }

    #[test]
    fn popup_size_is_clamped() {
        assert_eq!(normalize_popup_size(10.0, 5000.0), (240.0, 1600.0));
        assert_eq!(normalize_popup_size(f64::NAN, 720.0), (980.0, 720.0));
        assert_eq!(normalize_popup_size(1000.4, 700.6), (1000.0, 701.0));
    }
}
