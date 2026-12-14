//! Bridge to the Kotlin `RecorderPlugin`. On Android every call goes to
//! Kotlin; elsewhere (a desktop `cargo check`) calls fail with a clear error.

use serde::{de::DeserializeOwned, Serialize};
use tauri::{
    plugin::{Builder, TauriPlugin},
    Manager, Runtime,
};

pub struct Recorder<R: Runtime> {
    #[cfg(target_os = "android")]
    handle: tauri::plugin::PluginHandle<R>,
    #[cfg(not(target_os = "android"))]
    _r: std::marker::PhantomData<fn() -> R>,
}

impl<R: Runtime> Recorder<R> {
    /// Runs a Kotlin command and returns its answer, or the reason it failed.
    #[cfg(target_os = "android")]
    pub async fn call<T: DeserializeOwned>(&self, command: &str, payload: impl Serialize) -> Result<T, String> {
        self.handle.run_mobile_plugin_async(command, payload).await.map_err(|e| {
            let msg = e.to_string();
            log::warn!("recorder.{command}: {msg}");
            msg
        })
    }

    #[cfg(not(target_os = "android"))]
    pub async fn call<T: DeserializeOwned>(&self, command: &str, _payload: impl Serialize) -> Result<T, String> {
        Err(format!("Rekko for Android records on Android only ({command})."))
    }
}

pub fn init<R: Runtime>() -> TauriPlugin<R> {
    Builder::new("recorder")
        .setup(|app, _api| {
            #[cfg(target_os = "android")]
            let rec = Recorder { handle: _api.register_android_plugin("com.rekko.android", "RecorderPlugin")? };
            #[cfg(not(target_os = "android"))]
            let rec: Recorder<R> = Recorder { _r: std::marker::PhantomData };
            app.manage(rec);
            Ok(())
        })
        .build()
}
