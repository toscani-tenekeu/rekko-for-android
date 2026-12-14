//! Settings on disk: `settings.json` in the app's private config folder.

use rekko_core::Settings;
use std::path::PathBuf;
use std::sync::Mutex;
use tauri::{AppHandle, Manager, Runtime};

pub struct SettingsState(pub Mutex<Settings>);

impl SettingsState {
    pub fn new(s: Settings) -> Self {
        SettingsState(Mutex::new(s))
    }
    pub fn get(&self) -> Settings {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).clone()
    }
    pub fn set(&self, s: Settings) {
        *self.0.lock().unwrap_or_else(|e| e.into_inner()) = s;
    }
}

fn path<R: Runtime>(app: &AppHandle<R>) -> Option<PathBuf> {
    app.path().app_config_dir().ok().map(|d| d.join("settings.json"))
}

pub fn load<R: Runtime>(app: &AppHandle<R>) -> Settings {
    path(app)
        .and_then(|p| std::fs::read_to_string(p).ok())
        .map(|t| Settings::from_json(&t))
        .unwrap_or_default()
}

pub fn save<R: Runtime>(app: &AppHandle<R>, s: &Settings) -> Result<(), String> {
    let p = path(app).ok_or("No settings folder")?;
    if let Some(dir) = p.parent() {
        std::fs::create_dir_all(dir).map_err(|e| format!("Couldn't save the settings: {e}"))?;
    }
    // Write next to it and rename, so a crash never leaves half a file.
    let tmp = p.with_extension("json.tmp");
    std::fs::write(&tmp, s.to_json()).map_err(|e| format!("Couldn't save the settings: {e}"))?;
    std::fs::rename(&tmp, &p).map_err(|e| format!("Couldn't save the settings: {e}"))
}
