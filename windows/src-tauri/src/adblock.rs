//! Ad and tracker blocking for the embedded VGallery Browser webview.
//!
//! Every request in the browser webview passes through a WebView2
//! `WebResourceRequested` filter. Hosts from `blocklist.txt` are answered with
//! an empty 403, and popup windows are folded back into the same webview.

use std::sync::OnceLock;

use url::Url;

const BLOCKLIST: &str = include_str!("blocklist.txt");

fn blocked_hosts() -> &'static [String] {
    static HOSTS: OnceLock<Vec<String>> = OnceLock::new();
    HOSTS.get_or_init(|| {
        BLOCKLIST
            .lines()
            .map(str::trim)
            .filter(|line| !line.is_empty() && !line.starts_with('#'))
            .map(str::to_ascii_lowercase)
            .collect()
    })
}

/// True when the URL's host is a blocked domain or a subdomain of one.
pub fn is_blocked(url: &str) -> bool {
    let Ok(parsed) = Url::parse(url) else {
        return false;
    };
    let Some(host) = parsed.host_str() else {
        return false;
    };
    let host = host.trim_end_matches('.').to_ascii_lowercase();
    blocked_hosts().iter().any(|domain| {
        host == *domain
            || (host.len() > domain.len()
                && host.ends_with(domain.as_str())
                && host.as_bytes()[host.len() - domain.len() - 1] == b'.')
    })
}

#[cfg(windows)]
pub fn install(webview: &tauri::Webview) {
    use webview2_com::Microsoft::Web::WebView2::Win32::COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL;
    use webview2_com::{take_pwstr, WebResourceRequestedEventHandler};
    use windows::core::{HSTRING, PWSTR};

    let _ = webview.with_webview(|platform| {
        let environment = platform.environment();
        let Ok(core) = (unsafe { platform.controller().CoreWebView2() }) else {
            return;
        };
        unsafe {
            if core
                .AddWebResourceRequestedFilter(&HSTRING::from("*"), COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL)
                .is_err()
            {
                return;
            }
            let handler = WebResourceRequestedEventHandler::create(Box::new(move |_, args| {
                let Some(args) = args else {
                    return Ok(());
                };
                let request = args.Request()?;
                let mut uri = PWSTR::null();
                request.Uri(&mut uri)?;
                let uri = take_pwstr(uri);
                if !is_blocked(&uri) {
                    return Ok(());
                }
                let response = environment.CreateWebResourceResponse(
                    None,
                    403,
                    &HSTRING::from("Blocked"),
                    &HSTRING::from("Content-Type: text/plain"),
                )?;
                args.SetResponse(&response)?;
                Ok(())
            }));
            let mut token = Default::default();
            let _ = core.add_WebResourceRequested(&handler, &mut token);
        }
    });
}


