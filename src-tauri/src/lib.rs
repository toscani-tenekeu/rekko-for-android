//! Rekko for Android. The UI (SolidJS) talks to these Rust commands; Rust owns
//! the settings and the recording plan, and asks the Kotlin side
//! (`RecorderPlugin` in gen/android) only for what needs Android itself:
//! screen capture, the hardware encoder, the media library and sharing.

mod commands;
mod recorder;
mod store;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    #[cfg(target_os = "android")]
    android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info).with_tag("Rekko"));

    tauri::Builder::default()
        .plugin(recorder::init())
        .setup(|app| {
            use tauri::Manager;
            let settings = store::load(app.handle());
            app.manage(store::SettingsState::new(settings));
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commands::get_settings,
            commands::set_settings,
            commands::reset_settings,
            commands::device_info,
            commands::prepare,
            commands::begin,
            commands::cancel,
            commands::restart,
            commands::open_source,
            commands::levels,
            commands::pause,
            commands::resume,
            commands::stop,
            commands::status,
            commands::list_recordings,
            commands::thumbnail,
            commands::open_recording,
            commands::share_recording,
            commands::delete_recordings,
            commands::screenshot,
            commands::crop_preview,
            commands::crop_save,
            commands::crop_discard,
            commands::check_update,
            commands::open_update,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Rekko");
}
