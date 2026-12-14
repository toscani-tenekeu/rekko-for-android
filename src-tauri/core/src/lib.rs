//! Platform independent parts of Rekko for Android: the settings and the
//! rules that turn them into a recording plan (size, frame rate, bit rate,
//! codec, audio). Kept free of Tauri and Android so `cargo test` runs on any
//! computer.

pub mod plan;
pub mod settings;

pub use plan::{file_name, plan, Caps, Plan, Screen};
pub use settings::{AudioFormat, AudioSource, Codec, Resolution, Settings};
