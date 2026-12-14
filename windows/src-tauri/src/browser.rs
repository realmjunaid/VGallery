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

fn main_window(app: &AppHandle) -> Result<Window, String> {
    app.get_window("main")
        .ok_or_else(|| "The main window is not available.".to_string())
}

fn parse_url(raw: &str) -> Result<Url, String> {
    raw.trim().parse::<Url>().map_err(|e| format!("Invalid URL: {e}"))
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
    let handle_nav = app.clone();
    let handle_title = app.clone();
    let label_nav = label.clone();
    let label_title = label.clone();
    let mut builder = WebviewBuilder::new(label.clone(), WebviewUrl::External(parsed))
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
                let _ = handle_popup.emit("vgallery:browser-popup", url.to_string());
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
pub async fn browser_current_url(app: AppHandle, label: String) -> Result<String, String> {
    let webview = webview(&app, &label)?;
    webview.url().map(|u| u.to_string()).map_err(|e| e.to_string())
}

#[tauri::command]
pub async fn browser_close(app: AppHandle, label: String) -> Result<(), String> {
    if let Some(webview) = app.get_webview(&label) {
        webview.close().map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// PNG snapshot (base64) of a tab's page.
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
                            Ok(()) => png_data(&json),
                            Err(error) => Err(error.message()),
                        });
                        Ok(())
                    },
                ));
                unsafe {
                    core.CallDevToolsProtocolMethod(
                        &HSTRING::from("Page.captureScreenshot"),
                        &HSTRING::from(
                            r#"{"format":"png","fromSurface":true,"captureBeyondViewport":false}"#,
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
fn png_data(json: &str) -> Result<String, String> {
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
