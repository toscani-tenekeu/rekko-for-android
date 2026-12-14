import { test } from "node:test";
import assert from "node:assert/strict";
import {
  androidName,
  savedTo,
  isNewer,
  soundShort,
  qualityShort,
  DEFAULT_SETTINGS,
  formatDuration,
  formatSize,
  formatWhen,
  normalizeSettings,
  shortName,
  summary,
  toggle,
  usableCodec,
  usableAudioFormat,
  soundForMode,
} from "./model.ts";

test("durations", () => {
  assert.equal(formatDuration(0), "00:00");
  assert.equal(formatDuration(7_900), "00:07");
  assert.equal(formatDuration(754_000), "12:34");
  assert.equal(formatDuration(3_723_000), "1:02:03");
  assert.equal(formatDuration(-5), "00:00");
});

test("sizes", () => {
  assert.equal(formatSize(0), "0 KB");
  assert.equal(formatSize(300), "1 KB");
  assert.equal(formatSize(950 * 1024), "950 KB");
  assert.equal(formatSize(12.4 * 1024 * 1024), "12 MB");
  assert.equal(formatSize(3.25 * 1024 * 1024), "3.3 MB");
  assert.equal(formatSize(1.2 * 1024 * 1024 * 1024), "1.2 GB");
});

test("dates say today and yesterday", () => {
  const now = new Date(2026, 11, 14, 16, 0).getTime();
  assert.match(formatWhen(new Date(2026, 11, 14, 9, 5).getTime(), now, "en-GB"), /^Today 09:05$/);
  assert.match(formatWhen(new Date(2026, 11, 13, 23, 59).getTime(), now, "en-GB"), /^Yesterday 23:59$/);
  assert.match(formatWhen(new Date(2026, 10, 2, 8, 0).getTime(), now, "en-GB"), /^2 Nov 08:00$/);
  assert.match(formatWhen(new Date(2025, 10, 2, 8, 0).getTime(), now, "en-GB"), /2025/);
});

test("short names", () => {
  assert.equal(shortName("Rekko 2026-12-14 15-48-46.mp4"), "2026-12-14 15-48-46");
  assert.equal(shortName("Rekko 2026-12-14 15-48-46 (1).mp4"), "2026-12-14 15-48-46 (1)");
  assert.equal(shortName("clip.MP4"), "clip");
});

test("HEVC falls back to H.264 without an encoder", () => {
  assert.equal(usableCodec("hevc", false), "h264");
  assert.equal(usableCodec("hevc", true), "hevc");
  assert.equal(usableCodec("hevc", undefined), "hevc");
  assert.equal(summary({ ...DEFAULT_SETTINGS, codec: "hevc" }, false), "Screen · 30 fps · MP4 · H.264 · Phone sound");
});

test("summary", () => {
  assert.equal(summary({ ...DEFAULT_SETTINGS, resolution: "720", fps: 60, audio: "both" }, true), "720p · 60 fps · MP4 · H.264 · Phone + mic");
});

test("broken settings fall back one by one", () => {
  assert.deepEqual(normalizeSettings(null), DEFAULT_SETTINGS);
  const s = normalizeSettings({ resolution: "4k" as never, fps: 50, audio: "mic", hideOnStart: false });
  assert.equal(s.resolution, "native");
  assert.equal(s.fps, 30);
  assert.equal(s.audio, "mic");
  assert.equal(s.hideOnStart, false);
});

test("defaults match the Rust defaults", () => {
  // Same as rekko-core's Settings::default (src-tauri/core/src/settings.rs).
  assert.deepEqual(DEFAULT_SETTINGS, {
    video: true,
    resolution: "native",
    fps: 30,
    codec: "h264",
    audio: "device",
    audioFormat: "aac",
    micEnhance: true,
    countdown: 3,
    hideOnStart: true,
  });
});

test("toggle", () => {
  assert.deepEqual(toggle([1, 2], 2), [1]);
  assert.deepEqual(toggle([1], 3), [1, 3]);
});

test("androidName names the version", () => {
  assert.equal(androidName(35), "Android 15");
  assert.equal(androidName(32), "Android 12L");
  assert.equal(androidName(40), "Android (API 40)");
});

test("savedTo names the folder by file type", () => {
  assert.equal(savedTo("Rekko 2026.m4a"), "Saved to Music/Rekko");
  assert.equal(savedTo("Rekko 2026.mp4"), "Saved to Movies/Rekko");
  assert.equal(savedTo("Rekko 2026.ogg"), "Saved to Music/Rekko");
  assert.equal(savedTo("Rekko 2026.webm"), "Saved to Movies/Rekko");
});

test("formats fall back when the phone can't encode them", () => {
  assert.equal(usableCodec("vp8", true, false), "h264");
  assert.equal(usableCodec("vp8", true, true), "vp8");
  assert.equal(usableAudioFormat("opus", false), "aac");
  assert.equal(usableAudioFormat("opus", true), "opus");
  assert.equal(shortName("Rekko 2026-12-14 15-48-46.ogg"), "2026-12-14 15-48-46");
});

test("sound only starts with the microphone", () => {
  assert.equal(normalizeSettings({ video: false, audio: "none" }).audio, "mic");
});

test("isNewer compares release tags with the app version", () => {
  assert.equal(isNewer("v0.5.1", "0.5.0"), true);
  assert.equal(isNewer("v0.5.0", "0.5.0"), false);
  assert.equal(isNewer("v0.4.9", "0.5.0"), false);
  assert.equal(isNewer("v1.0.0", "0.9.12"), true);
  assert.equal(isNewer("", "0.5.0"), false);
});

test("short labels for the home screen", () => {
  assert.equal(soundShort("mic"), "Mic");
  assert.equal(qualityShort({ ...DEFAULT_SETTINGS, resolution: "1080", fps: 30 }), "1080p · 30");
});

test("each mode keeps its own sound", () => {
  assert.equal(soundForMode(true, null), "device");
  assert.equal(soundForMode(false, null), "mic");
  assert.equal(soundForMode(true, { video: "both", sound: "mic" }), "both");
  assert.equal(soundForMode(false, { video: "device", sound: "both" }), "both");
  assert.equal(soundForMode(false, { sound: "none" }), "mic");
});
