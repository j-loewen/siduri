//! Siduri for Windows. Shows the web app of the user's Siduri server in a window of its own.
//!
//! Two windows, one at a time: "connect" (the local page in clients/connect) and "server" (the web
//! app). What differs from a browser: plain HTTP counts as secure for the chosen server, so the
//! screen stays on and notifications work on brew day.

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod server;

use std::{fs, path::PathBuf, sync::Mutex, time::Duration};

use serde::Serialize;
use tauri::{
    webview::{NewWindowResponse, PermissionKind, PermissionResponse},
    AppHandle, Manager, State, Url, WebviewUrl, WebviewWindowBuilder,
};
use tauri_plugin_opener::OpenerExt;

const CONNECT: &str = "connect";
const SERVER: &str = "server";
/// The web app opens siduri://change-server (CHANGE_SERVER_URL in packages/shared/src/shell.ts).
const APP_SCHEME: &str = "siduri";

/// What the connect page shows when it opens.
#[derive(Default)]
struct ConnectState {
    /// The saved server didn't answer.
    failed: bool,
}

#[derive(Serialize)]
struct PageState {
    platform: &'static str,
    server: Option<String>,
    failed: bool,
}

#[derive(Serialize)]
struct ConnectResult {
    ok: bool,
    error: Option<&'static str>,
}

#[tauri::command]
fn state(app: AppHandle, connect: State<'_, Mutex<ConnectState>>) -> PageState {
    PageState { platform: std::env::consts::OS, server: saved_server(&app), failed: connect.lock().unwrap().failed }
}

#[tauri::command]
async fn connect(app: AppHandle, address: String) -> ConnectResult {
    let failed = |error| ConnectResult { ok: false, error: Some(error) };
    let server = match server::find(&address, Duration::from_secs(8)).await {
        Ok(server) => server,
        Err(e) => return failed(e.code()),
    };
    if let Err(e) = save_server(&app, &server) {
        eprintln!("Can't save the server address: {e}");
    }
    match open_server(&app, &server) {
        Ok(()) => ConnectResult { ok: true, error: None },
        Err(e) => {
            eprintln!("Can't open {server}: {e}");
            failed("unreachable")
        }
    }
}

fn server_file(app: &AppHandle) -> tauri::Result<PathBuf> {
    Ok(app.path().app_config_dir()?.join("server.txt"))
}

fn saved_server(app: &AppHandle) -> Option<String> {
    let text = fs::read_to_string(server_file(app).ok()?).ok()?;
    server::candidates(&text)?.into_iter().next()
}

fn save_server(app: &AppHandle, server: &str) -> tauri::Result<()> {
    let file = server_file(app)?;
    if let Some(dir) = file.parent() {
        fs::create_dir_all(dir)?;
    }
    fs::write(file, server)?;
    Ok(())
}

fn close(app: &AppHandle, label: &str) {
    if let Some(window) = app.get_webview_window(label) {
        let _ = window.destroy();
    }
}

fn open_connect(app: &AppHandle, failed: bool) -> tauri::Result<()> {
    app.state::<Mutex<ConnectState>>().lock().unwrap().failed = failed;
    if app.get_webview_window(CONNECT).is_none() {
        WebviewWindowBuilder::new(app, CONNECT, WebviewUrl::default())
            .title("Siduri")
            .inner_size(560.0, 640.0)
            .min_inner_size(360.0, 480.0)
            .center()
            .build()?;
    }
    close(app, SERVER);
    Ok(())
}

/// Browser flags for the server's window. They replace the ones wry sets, so those are repeated.
fn browser_args(server: &str) -> String {
    let mut args = String::from(
        // The first three: wry's defaults. The last: keeps brew-day timers on time while minimized.
        "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection,IntensiveWakeUpThrottling",
    );
    if server.starts_with("http://") {
        // Browsers keep the screen on and show notifications only on "secure" pages. The user chose
        // this server, usually one at home without HTTPS.
        args.push_str(" --unsafely-treat-insecure-origin-as-secure=");
        args.push_str(server);
    }
    args
}

/// Every server has its own browser data: WebView2 needs that for windows with different flags,
/// and it keeps the sign-ins apart.
fn data_directory(app: &AppHandle, server: &str) -> tauri::Result<PathBuf> {
    let name: String = server.chars().map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '-') { c } else { '_' }).collect();
    Ok(app.path().app_local_data_dir()?.join("servers").join(name))
}

fn init_script(app: &AppHandle) -> String {
    let info = serde_json::json!({ "platform": std::env::consts::OS, "version": app.package_info().version.to_string() });
    // The shortcut also helps with servers up to 1.1, which have no "Change server" in the menu.
    format!(
        "window.siduriApp = {info};
        window.addEventListener('keydown', (e) => {{
          if (e.ctrlKey && e.shiftKey && !e.altKey && e.code === 'KeyS') {{ e.preventDefault(); location.href = '{APP_SCHEME}://change-server'; }}
        }}, true);"
    )
}

/// Opens links to other sites in the user's browser.
fn open_external(app: &AppHandle, url: &Url) {
    if matches!(url.scheme(), "http" | "https" | "mailto") {
        let _ = app.opener().open_url(url.as_str(), None::<&str>);
    }
}

fn open_server(app: &AppHandle, server: &str) -> tauri::Result<()> {
    let url: Url = server.parse().map_err(|_| tauri::Error::InvalidWebviewUrl("not an address"))?;
    let host = url.host_str().map(str::to_owned);
    let (nav_app, new_window_app) = (app.clone(), app.clone());

    WebviewWindowBuilder::new(app, SERVER, WebviewUrl::External(url))
        .title("Siduri")
        .inner_size(1280.0, 860.0)
        .min_inner_size(360.0, 480.0)
        .data_directory(data_directory(app, server)?)
        .additional_browser_args(&browser_args(server))
        .initialization_script(init_script(app))
        .on_navigation(move |url| {
            if url.scheme() == APP_SCHEME {
                // Not from inside this handler: it belongs to the window that is about to close.
                let app = nav_app.clone();
                tauri::async_runtime::spawn(async move {
                    if let Err(e) = open_connect(&app, false) {
                        eprintln!("Can't open the connect page: {e}");
                    }
                });
                return false;
            }
            // Any scheme and port of the same host, so a redirect to HTTPS stays in the window.
            if matches!(url.scheme(), "blob" | "about") || url.host_str() == host.as_deref() {
                return true;
            }
            open_external(&nav_app, url);
            false
        })
        .on_new_window(move |url, _| {
            open_external(&new_window_app, &url);
            NewWindowResponse::Deny
        })
        .on_permission_request(|_, kind| match kind {
            PermissionKind::Notifications => PermissionResponse::Allow,
            _ => PermissionResponse::Default,
        })
        .build()?;
    close(app, CONNECT);
    Ok(())
}

fn main() {
    tauri::Builder::default()
        // First, so that a second start only brings the open window to the front.
        .plugin(tauri_plugin_single_instance::init(|app, _, _| {
            for label in [SERVER, CONNECT] {
                if let Some(window) = app.get_webview_window(label) {
                    let _ = window.unminimize();
                    let _ = window.set_focus();
                }
            }
        }))
        .plugin(tauri_plugin_window_state::Builder::default().with_denylist(&[CONNECT]).build())
        // Its script for links would call a command that the server's pages may not use.
        // They go through on_navigation and on_new_window instead.
        .plugin(tauri_plugin_opener::Builder::new().open_js_links_on_click(false).build())
        .manage(Mutex::new(ConnectState::default()))
        .invoke_handler(tauri::generate_handler![state, connect])
        .setup(|app| {
            let app = app.handle().clone();
            let Some(server) = saved_server(&app) else {
                open_connect(&app, false)?;
                return Ok(());
            };
            tauri::async_runtime::spawn(async move {
                // Short: nothing is on screen yet. "Try again" waits longer.
                let opened = match server::find(&server, Duration::from_secs(3)).await {
                    Ok(server) => open_server(&app, &server),
                    Err(_) => open_connect(&app, true),
                };
                if let Err(e) = opened {
                    eprintln!("Can't open a window: {e}");
                    app.exit(1);
                }
            });
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running Siduri");
}
