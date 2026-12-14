//! User settings, stored as JSON in the app's private config folder.

use serde::{Deserialize, Serialize};

/// Output size: the screen's own size, or a preset for the short side.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum Resolution {
    #[default]
    Native,
    #[serde(rename = "1080")]
    P1080,
    #[serde(rename = "720")]
    P720,
    #[serde(rename = "480")]
    P480,
}

impl Resolution {
    /// Pixels on the short side, or `None` for the screen's own size.
    pub fn short_side(self) -> Option<u32> {
        match self {
            Resolution::Native => None,
            Resolution::P1080 => Some(1080),
            Resolution::P720 => Some(720),
            Resolution::P480 => Some(480),
        }
    }
}

/// Video format. MP4 H.264 plays everywhere; HEVC is about half the size;
/// WebM VP8 is open and plays in browsers.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum Codec {
    #[default]
    H264,
    Hevc,
    Vp8,
}

impl Codec {
    pub fn mime(self) -> &'static str {
        match self {
            Codec::H264 => "video/avc",
            Codec::Hevc => "video/hevc",
            Codec::Vp8 => "video/x-vnd.on2.vp8",
        }
    }
}

/// Sound-only format: M4A (AAC) plays everywhere; Ogg (Opus) is smaller.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum AudioFormat {
    #[default]
    Aac,
    Opus,
}

/// Which sound goes into the recording.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum AudioSource {
    None,
    Mic,
    /// Sound played by apps (Android 10+; apps can opt out of capture).
    #[default]
    Device,
    Both,
}

impl AudioSource {
    pub fn mic(self) -> bool {
        matches!(self, AudioSource::Mic | AudioSource::Both)
    }
    pub fn device(self) -> bool {
        matches!(self, AudioSource::Device | AudioSource::Both)
    }
}

/// Frame rates offered in Settings.
pub const FPS_CHOICES: [u32; 3] = [24, 30, 60];
/// Countdown lengths offered in Settings, in seconds.
pub const COUNTDOWN_CHOICES: [u32; 4] = [0, 3, 5, 10];

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Settings {
    /// Record the screen; false records sound only (an .m4a), as on the desktop.
    pub video: bool,
    pub resolution: Resolution,
    pub fps: u32,
    pub codec: Codec,
    pub audio: AudioSource,
    /// The format of sound-only recordings.
    pub audio_format: AudioFormat,
    /// Noise suppression and automatic level on the microphone, where the phone has them.
    pub mic_enhance: bool,
    /// Seconds to count down before recording starts.
    pub countdown: u32,
    /// Go to the home screen when recording starts, so Rekko isn't in the video.
    pub hide_on_start: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            video: true,
            resolution: Resolution::Native,
            fps: 30,
            codec: Codec::H264,
            audio: AudioSource::Device,
            audio_format: AudioFormat::Aac,
            mic_enhance: true,
            countdown: 3,
            hide_on_start: true,
        }
    }
}

impl Settings {
    /// Settings from saved JSON. Unknown or broken values fall back to their
    /// defaults one by one, so an old or damaged file never loses everything.
    pub fn from_json(text: &str) -> Settings {
        let value: serde_json::Value = serde_json::from_str(text).unwrap_or(serde_json::Value::Null);
        let mut s = Settings::default();
        let Some(obj) = value.as_object() else { return s };
        fn field<T: serde::de::DeserializeOwned>(obj: &serde_json::Map<String, serde_json::Value>, key: &str) -> Option<T> {
            obj.get(key).and_then(|v| serde_json::from_value(v.clone()).ok())
        }
        if let Some(v) = field(obj, "video") {
            s.video = v;
        }
        if let Some(v) = field(obj, "resolution") {
            s.resolution = v;
        }
        if let Some(v) = field(obj, "fps") {
            s.fps = v;
        }
        if let Some(v) = field(obj, "codec") {
            s.codec = v;
        }
        if let Some(v) = field(obj, "audio") {
            s.audio = v;
        }
        if let Some(v) = field(obj, "audioFormat") {
            s.audio_format = v;
        }
        if let Some(v) = field(obj, "micEnhance") {
            s.mic_enhance = v;
        }
        if let Some(v) = field(obj, "countdown") {
            s.countdown = v;
        }
        if let Some(v) = field(obj, "hideOnStart") {
            s.hide_on_start = v;
        }
        s.normalized()
    }

    /// The same settings with every number on one of the offered choices.
    pub fn normalized(mut self) -> Settings {
        if !FPS_CHOICES.contains(&self.fps) {
            self.fps = nearest(&FPS_CHOICES, self.fps);
        }
        if !COUNTDOWN_CHOICES.contains(&self.countdown) {
            self.countdown = nearest(&COUNTDOWN_CHOICES, self.countdown);
        }
        // Sound only needs a sound to record: the microphone first.
        if !self.video && self.audio == AudioSource::None {
            self.audio = AudioSource::Mic;
        }
        self
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string_pretty(self).expect("settings always serialize")
    }
}

fn nearest(choices: &[u32], v: u32) -> u32 {
    *choices.iter().min_by_key(|&&c| c.abs_diff(v)).expect("choices are not empty")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_round_trip() {
        let s = Settings::default();
        assert_eq!(Settings::from_json(&s.to_json()), s);
    }

    #[test]
    fn json_uses_camel_case_and_ui_names() {
        let s = Settings { resolution: Resolution::P720, audio: AudioSource::Both, ..Settings::default() };
        let v: serde_json::Value = serde_json::from_str(&s.to_json()).unwrap();
        assert_eq!(v["resolution"], "720");
        assert_eq!(v["audio"], "both");
        assert_eq!(v["codec"], "h264");
        assert_eq!(v["micEnhance"], true);
        assert_eq!(v["hideOnStart"], true);
    }

    #[test]
    fn broken_values_fall_back_one_by_one() {
        let s = Settings::from_json(r#"{"resolution":"4k","fps":"fast","audio":"mic","countdown":4}"#);
        assert_eq!(s.resolution, Resolution::Native);
        assert_eq!(s.fps, 30);
        assert_eq!(s.audio, AudioSource::Mic);
        assert_eq!(s.countdown, 3);
    }

    #[test]
    fn garbage_gives_defaults() {
        assert_eq!(Settings::from_json("not json"), Settings::default());
        assert_eq!(Settings::from_json("[1,2]"), Settings::default());
    }

    #[test]
    fn odd_numbers_snap_to_choices() {
        let s = Settings { fps: 50, countdown: 8, ..Settings::default() }.normalized();
        assert_eq!(s.fps, 60);
        assert_eq!(s.countdown, 10);
    }
}
