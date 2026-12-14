//! Turns the settings and the screen into what the encoder is asked for.

use crate::settings::{AudioFormat, Codec, Settings};
use serde::{Deserialize, Serialize};

/// The phone screen as the recorder sees it right now (portrait or landscape).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Screen {
    pub width: u32,
    pub height: u32,
    pub density_dpi: u32,
}

/// Everything the Android side needs to start a recording.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Plan {
    pub file_name: String,
    /// "mp4", "webm" (VP8 + Opus) or "ogg" (Opus, sound only).
    pub container: String,
    /// "audio/mp4a-latm" (AAC) or "audio/opus".
    pub audio_mime: String,
    /// false: sound only, no screen capture.
    pub video: bool,
    pub width: u32,
    pub height: u32,
    pub density_dpi: u32,
    pub fps: u32,
    pub video_bitrate: u32,
    pub mime: String,
    pub mic: bool,
    pub device_audio: bool,
    pub mic_enhance: bool,
    pub sample_rate: u32,
    pub audio_bitrate: u32,
    pub hide_on_start: bool,
}

/// Bits per pixel per frame that keep screen content (text, sharp edges) clean.
fn bits_per_pixel(codec: Codec) -> f64 {
    match codec {
        Codec::H264 => 0.12,
        Codec::Hevc => 0.075,
        Codec::Vp8 => 0.14,
    }
}

const MIN_BITRATE: u32 = 1_000_000;
const MAX_BITRATE: u32 = 40_000_000;

/// Output size: the screen scaled so its short side matches the preset (never
/// enlarged), with both sides even, as every hardware encoder requires.
pub fn output_size(screen: Screen, short_side: Option<u32>) -> (u32, u32) {
    let (w, h) = (screen.width.max(2), screen.height.max(2));
    let short = w.min(h);
    let target = short_side.map_or(short, |s| s.min(short));
    let scale = target as f64 / short as f64;
    let even = |v: f64| ((v / 2.0).round() as u32 * 2).max(2);
    (even(w as f64 * scale), even(h as f64 * scale))
}

pub fn video_bitrate(width: u32, height: u32, fps: u32, codec: Codec) -> u32 {
    let bits = width as f64 * height as f64 * fps as f64 * bits_per_pixel(codec);
    (bits.round() as u32).clamp(MIN_BITRATE, MAX_BITRATE)
}

/// A name like `Rekko 2026-12-14 15-48-46.mp4` (same pattern as Rekko for Windows).
/// `stamp` is the local date and time as `YYYY-MM-DD HH-MM-SS`.
pub fn file_name(stamp: &str) -> String {
    format!("Rekko {stamp}.mp4")
}

/// The encoders this phone has, beyond H.264 and AAC (which every phone has).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Caps {
    pub hevc: bool,
    pub vp8: bool,
    pub opus: bool,
}

/// The recording plan for these settings on this screen. `caps` says
/// whether the phone has an HEVC encoder; without one H.264 is used.
pub fn plan(settings: &Settings, screen: Screen, caps: Caps, stamp: &str) -> Plan {
    // A format the phone can't make falls back to MP4 H.264. WebM needs Opus for its sound.
    let codec = match settings.codec {
        Codec::Hevc if !caps.hevc => Codec::H264,
        Codec::Vp8 if !(caps.vp8 && caps.opus) => Codec::H264,
        c => c,
    };
    let opus = if settings.video { codec == Codec::Vp8 } else { settings.audio_format == AudioFormat::Opus && caps.opus };
    let (container, ext) = match (settings.video, codec, opus) {
        (true, Codec::Vp8, _) => ("webm", "webm"),
        (true, _, _) => ("mp4", "mp4"),
        (false, _, true) => ("ogg", "ogg"),
        (false, _, false) => ("mp4", "m4a"),
    };
    let (width, height) = output_size(screen, settings.resolution.short_side());
    Plan {
        file_name: format!("Rekko {stamp}.{ext}"),
        container: container.to_string(),
        audio_mime: if opus { "audio/opus" } else { "audio/mp4a-latm" }.to_string(),
        video: settings.video,
        width,
        height,
        density_dpi: screen.density_dpi.max(1),
        fps: settings.fps,
        video_bitrate: video_bitrate(width, height, settings.fps, codec),
        mime: codec.mime().to_string(),
        mic: settings.audio.mic(),
        device_audio: settings.audio.device(),
        mic_enhance: settings.mic_enhance,
        sample_rate: 48_000,
        audio_bitrate: 128_000,
        hide_on_start: settings.hide_on_start,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::settings::{AudioSource, Resolution};

    const ALL: Caps = Caps { hevc: true, vp8: true, opus: true };
    const PHONE: Screen = Screen { width: 1080, height: 2400, density_dpi: 420 };

    #[test]
    fn native_keeps_the_screen_size() {
        assert_eq!(output_size(PHONE, None), (1080, 2400));
    }

    #[test]
    fn presets_scale_the_short_side_in_portrait_and_landscape() {
        assert_eq!(output_size(PHONE, Some(720)), (720, 1600));
        let land = Screen { width: 2400, height: 1080, density_dpi: 420 };
        assert_eq!(output_size(land, Some(720)), (1600, 720));
        assert_eq!(output_size(PHONE, Some(480)), (480, 1066));
    }

    #[test]
    fn presets_never_enlarge() {
        let small = Screen { width: 720, height: 1520, density_dpi: 320 };
        assert_eq!(output_size(small, Some(1080)), (720, 1520));
    }

    #[test]
    fn sizes_are_even() {
        let odd = Screen { width: 1081, height: 2341, density_dpi: 400 };
        let (w, h) = output_size(odd, None);
        assert_eq!((w % 2, h % 2), (0, 0));
        let (w, h) = output_size(odd, Some(720));
        assert_eq!((w % 2, h % 2), (0, 0));
    }

    #[test]
    fn bitrate_grows_with_size_and_fps_and_stays_in_range() {
        let a = video_bitrate(720, 1600, 30, Codec::H264);
        let b = video_bitrate(1080, 2400, 30, Codec::H264);
        let c = video_bitrate(1080, 2400, 60, Codec::H264);
        assert!(a < b && b < c);
        assert!(video_bitrate(1080, 2400, 30, Codec::Hevc) < b);
        assert_eq!(video_bitrate(16, 16, 24, Codec::H264), MIN_BITRATE);
        assert_eq!(video_bitrate(4000, 4000, 60, Codec::H264), MAX_BITRATE);
    }

    #[test]
    fn hevc_falls_back_to_h264_without_an_encoder() {
        let s = Settings { codec: Codec::Hevc, ..Settings::default() };
        assert_eq!(plan(&s, PHONE, Caps::default(), "x").mime, "video/avc");
        assert_eq!(plan(&s, PHONE, ALL, "x").mime, "video/hevc");
    }

    #[test]
    fn formats_pick_their_container() {
        let webm = plan(&Settings { codec: Codec::Vp8, ..Settings::default() }, PHONE, ALL, "t");
        assert_eq!((webm.container.as_str(), webm.audio_mime.as_str(), webm.file_name.as_str()), ("webm", "audio/opus", "Rekko t.webm"));
        let no_vp8 = plan(&Settings { codec: Codec::Vp8, ..Settings::default() }, PHONE, Caps::default(), "t");
        assert_eq!(no_vp8.container, "mp4");
        let sound = Settings { video: false, audio: AudioSource::Mic, ..Settings::default() };
        assert_eq!(plan(&sound, PHONE, ALL, "t").file_name, "Rekko t.m4a");
        let ogg = plan(&Settings { audio_format: AudioFormat::Opus, ..sound }, PHONE, ALL, "t");
        assert_eq!((ogg.container.as_str(), ogg.file_name.as_str()), ("ogg", "Rekko t.ogg"));
    }

    #[test]
    fn plan_carries_audio_choices() {
        let s = Settings { audio: AudioSource::Both, resolution: Resolution::P720, ..Settings::default() };
        let p = plan(&s, PHONE, ALL, "2026-12-14 15-48-46");
        assert!(p.mic && p.device_audio);
        assert_eq!((p.width, p.height), (720, 1600));
        assert_eq!(p.file_name, "Rekko 2026-12-14 15-48-46.mp4");
        let none = plan(&Settings { audio: AudioSource::None, ..s }, PHONE, ALL, "x");
        assert!(!none.mic && !none.device_audio);
    }
}
