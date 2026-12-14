//! Commands the UI calls. Settings and the recording plan are decided here;
//! the Kotlin side only carries them out.

use crate::recorder::Recorder;
use crate::store::{self, SettingsState};
use rekko_core::{plan, Screen, Settings};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use tauri::{AppHandle, Runtime, State};

type Res<T> = Result<T, String>;

#[tauri::command]
pub fn get_settings(state: State<'_, SettingsState>) -> Settings {
    state.get()
}

#[tauri::command]
pub fn set_settings<R: Runtime>(app: AppHandle<R>, state: State<'_, SettingsState>, settings: Settings) -> Res<Settings> {
    let s = settings.normalized();
    store::save(&app, &s)?;
    state.set(s.clone());
    Ok(s)
}

#[tauri::command]
pub fn reset_settings<R: Runtime>(app: AppHandle<R>, state: State<'_, SettingsState>) -> Res<Settings> {
    let s = Settings::default();
    store::save(&app, &s)?;
    state.set(s.clone());
    Ok(s)
}

/// What this phone can do: its screen, Android version and encoders.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeviceInfo {
    pub width: u32,
    pub height: u32,
    pub density_dpi: u32,
    pub sdk: u32,
    pub hevc: bool,
    pub model: String,
}

#[tauri::command]
pub async fn device_info(rec: State<'_, Recorder<tauri::Wry>>) -> Res<DeviceInfo> {
    rec.call("deviceInfo", json!({})).await
}

/// First step of a recording: asks for the microphone if needed and for
/// Android's screen capture consent, and keeps the capture ready. The
/// countdown runs in the UI between `prepare` and `begin`.
#[tauri::command]
pub async fn prepare(rec: State<'_, Recorder<tauri::Wry>>, state: State<'_, SettingsState>) -> Res<Value> {
    let info: DeviceInfo = rec.call("deviceInfo", json!({})).await?;
    let screen = Screen { width: info.width, height: info.height, density_dpi: info.density_dpi };
    let stamp = chrono::Local::now().format("%Y-%m-%d %H-%M-%S").to_string();
    let p = plan(&state.get(), screen, info.hevc, &stamp);
    log::info!("plan: {p:?}");
    rec.call("prepare", &p).await
}

#[tauri::command]
pub async fn begin(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("begin", json!({})).await
}

#[tauri::command]
pub async fn cancel(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("cancel", json!({})).await
}

/// Live sound levels: `{ mic, device }`, each 0 to 1, or -1 when not recorded.
#[tauri::command]
pub async fn levels(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("levels", json!({})).await
}

/// Opens Rekko's source code on GitHub.
#[tauri::command]
pub async fn open_source(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("openSource", json!({})).await
}

/// Throws the take away and keeps the capture ready for a new take.
#[tauri::command]
pub async fn restart(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("restart", json!({})).await
}

#[tauri::command]
pub async fn pause(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("pause", json!({})).await
}

#[tauri::command]
pub async fn resume(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("resume", json!({})).await
}

/// Stops and saves; answers with the saved recording (or an error).
#[tauri::command]
pub async fn stop(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("stop", json!({})).await
}

#[tauri::command]
pub async fn status(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("status", json!({})).await
}

#[tauri::command]
pub async fn list_recordings(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("list", json!({})).await
}

#[tauri::command]
pub async fn thumbnail(rec: State<'_, Recorder<tauri::Wry>>, id: i64) -> Res<Value> {
    rec.call("thumbnail", json!({ "id": id })).await
}

#[tauri::command]
pub async fn open_recording(rec: State<'_, Recorder<tauri::Wry>>, id: i64) -> Res<Value> {
    rec.call("open", json!({ "id": id })).await
}

#[tauri::command]
pub async fn share_recording(rec: State<'_, Recorder<tauri::Wry>>, ids: Vec<i64>) -> Res<Value> {
    if ids.is_empty() {
        return Err("Nothing to share.".into());
    }
    rec.call("share", json!({ "ids": ids })).await
}

#[tauri::command]
pub async fn delete_recordings(rec: State<'_, Recorder<tauri::Wry>>, ids: Vec<i64>) -> Res<Value> {
    if ids.is_empty() {
        return Ok(json!({ "deleted": 0 }));
    }
    rec.call("delete", json!({ "ids": ids })).await
}

// ---------- screenshots (full screen or an area), as on the desktop ----------

fn shot_name() -> String {
    format!("Rekko {}.png", chrono::Local::now().format("%Y-%m-%d %H-%M-%S"))
}

/// Takes a screenshot of what's behind Rekko. `area`: the app then opens on the
/// picture to choose the part to keep.
#[tauri::command]
pub async fn screenshot(rec: State<'_, Recorder<tauri::Wry>>, area: bool) -> Res<Value> {
    rec.call("screenshot", json!({ "area": area, "name": shot_name() })).await
}

/// The picture waiting for its area to be chosen: `{ url, width, height }`.
#[tauri::command]
pub async fn crop_preview(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("cropPreview", json!({})).await
}

/// Saves the chosen area, given as fractions (0 to 1) of the picture.
#[tauri::command]
pub async fn crop_save(rec: State<'_, Recorder<tauri::Wry>>, x: f64, y: f64, w: f64, h: f64) -> Res<Value> {
    let c = |v: f64| if v.is_finite() { v.clamp(0.0, 1.0) } else { 0.0 };
    let (x, y) = (c(x), c(y));
    let (w, h) = (c(w).min(1.0 - x), c(h).min(1.0 - y));
    if w <= 0.0 || h <= 0.0 {
        return Err("Choose a bigger area.".into());
    }
    rec.call("cropSave", json!({ "x": x, "y": y, "w": w, "h": h })).await
}

#[tauri::command]
pub async fn crop_discard(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("cropDiscard", json!({})).await
}

// ---------- updates ----------

/// The newest release on GitHub: `{ tag, available }`.
#[tauri::command]
pub async fn check_update(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("checkUpdate", json!({})).await
}

/// Opens the download of the release that `check_update` found.
#[tauri::command]
pub async fn open_update(rec: State<'_, Recorder<tauri::Wry>>) -> Res<Value> {
    rec.call("openUpdate", json!({})).await
}
