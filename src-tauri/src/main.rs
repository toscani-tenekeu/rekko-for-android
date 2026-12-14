// Rekko for Android starts from MainActivity; this entry point only lets
// `cargo build` and `tauri dev` work on a desktop for quick UI checks.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    rekko_lib::run()
}
