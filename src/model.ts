// Settings choices and text formatting. Pure functions (no Tauri, no DOM)
// so they can be unit-tested with `npm test`.

import type { AudioFormat, AudioSource, Codec, Resolution, Settings } from "./api";

export const DEFAULT_SETTINGS: Settings = {
  video: true,
  resolution: "native",
  fps: 30,
  codec: "h264",
  audio: "device",
  audioFormat: "aac",
  micEnhance: true,
  countdown: 3,
  hideOnStart: true,
};

export const RESOLUTIONS: readonly { id: Resolution; label: string }[] = [
  { id: "native", label: "Screen" },
  { id: "1080", label: "1080p" },
  { id: "720", label: "720p" },
  { id: "480", label: "480p" },
];

export const FPS = [24, 30, 60] as const;
export const COUNTDOWNS = [0, 3, 5, 10] as const;

export const CODECS: readonly { id: Codec; label: string; note: string }[] = [
  { id: "h264", label: "MP4 · H.264", note: "Best choice: plays everywhere." },
  { id: "hevc", label: "MP4 · HEVC", note: "About half the size; some older players can't open it." },
  { id: "vp8", label: "WebM · VP8", note: "Open format for the web; larger files." },
];

export const AUDIO_FORMATS: readonly { id: AudioFormat; label: string; note: string }[] = [
  { id: "aac", label: "M4A · AAC", note: "Best choice: plays everywhere." },
  { id: "opus", label: "Ogg · Opus", note: "Smaller files at the same quality." },
];

export const AUDIO: readonly { id: AudioSource; label: string; note: string }[] = [
  { id: "mic", label: "Microphone", note: "Your voice and the room." },
  { id: "device", label: "Phone sound", note: "Sound from apps and games. Some apps don't allow it." },
  { id: "both", label: "Phone + mic", note: "App sound and your voice together." },
  { id: "none", label: "No sound", note: "Video only." },
];

export function audioLabel(a: AudioSource): string {
  return AUDIO.find((x) => x.id === a)?.label ?? a;
}

export function resolutionLabel(r: Resolution): string {
  return RESOLUTIONS.find((x) => x.id === r)?.label ?? r;
}

/** The codec a recording really uses: HEVC needs a hardware encoder, WebM needs VP8 and Opus. */
export function usableCodec(c: Codec, hevcOk: boolean | undefined, webmOk?: boolean): Codec {
  if (c === "hevc" && hevcOk === false) return "h264";
  if (c === "vp8" && webmOk === false) return "h264";
  return c;
}

/** The audio format a sound-only recording really uses: Opus needs an encoder. */
export function usableAudioFormat(f: AudioFormat, opusOk: boolean | undefined): AudioFormat {
  return f === "opus" && opusOk === false ? "aac" : f;
}

export function codecLabel(c: Codec): string {
  return CODECS.find((x) => x.id === c)?.label ?? c;
}

export function audioFormatLabel(f: AudioFormat): string {
  return AUDIO_FORMATS.find((x) => x.id === f)?.label ?? f;
}

/** One line under the record button: "Screen · 30 fps · H.264 · Phone sound". */
export function summary(s: Settings, hevcOk?: boolean): string {
  const codec = codecLabel(usableCodec(s.codec, hevcOk));
  if (!s.video) return ["Sound only", audioLabel(s.audio)].join(" · ");
  return [resolutionLabel(s.resolution), `${s.fps} fps`, codec, audioLabel(s.audio)].join(" · ");
}

/** 00:07, 12:34 or 1:02:03. */
export function formatDuration(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const two = (n: number) => String(n).padStart(2, "0");
  return h > 0 ? `${h}:${two(m)}:${two(s)}` : `${two(m)}:${two(s)}`;
}

/** 950 KB, 12.4 MB, 1.2 GB. */
export function formatSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 KB";
  const kb = bytes / 1024;
  if (kb < 1000) return `${Math.max(1, Math.round(kb))} KB`;
  const mb = kb / 1024;
  if (mb < 1000) return `${mb < 10 ? mb.toFixed(1) : Math.round(mb)} MB`;
  return `${(mb / 1024).toFixed(1)} GB`;
}

/** "Today 15:48", "Yesterday 09:02" or "12 Dec 15:48" (in the phone's language). */
export function formatWhen(ms: number, now: number = Date.now(), locale?: string): string {
  const d = new Date(ms);
  const time = d.toLocaleTimeString(locale, { hour: "2-digit", minute: "2-digit" });
  const day = (t: number) => {
    const x = new Date(t);
    return new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  };
  const diff = Math.round((day(now) - day(ms)) / 86_400_000);
  if (diff === 0) return `Today ${time}`;
  if (diff === 1) return `Yesterday ${time}`;
  const sameYear = d.getFullYear() === new Date(now).getFullYear();
  const date = d.toLocaleDateString(locale, sameYear ? { day: "numeric", month: "short" } : { day: "numeric", month: "short", year: "numeric" });
  return `${date} ${time}`;
}

/** A recording's title without "Rekko " and its extension: "2026-12-14 15-48-46". */
export function shortName(name: string): string {
  return name.replace(/^Rekko\s+/, "").replace(/\.(mp4|webm|m4a|ogg)$/i, "");
}

/** True for a sound-only file (.m4a or .ogg). */
export function isSound(name: string | undefined): boolean {
  return /\.(m4a|ogg)$/i.test(name ?? "");
}

/** Settings from anything (an old or broken value falls back to its default). */
export function normalizeSettings(raw: Partial<Settings> | null | undefined): Settings {
  const r = raw ?? {};
  const pick = <T,>(v: unknown, ok: readonly T[], d: T): T => (ok.includes(v as T) ? (v as T) : d);
  const s: Settings = {
    video: typeof r.video === "boolean" ? r.video : DEFAULT_SETTINGS.video,
    resolution: pick(r.resolution, RESOLUTIONS.map((x) => x.id), DEFAULT_SETTINGS.resolution),
    fps: pick(r.fps, FPS, DEFAULT_SETTINGS.fps as (typeof FPS)[number]),
    codec: pick(r.codec, CODECS.map((x) => x.id), DEFAULT_SETTINGS.codec),
    audio: pick(r.audio, AUDIO.map((x) => x.id), DEFAULT_SETTINGS.audio),
    audioFormat: pick(r.audioFormat, AUDIO_FORMATS.map((x) => x.id), DEFAULT_SETTINGS.audioFormat),
    micEnhance: typeof r.micEnhance === "boolean" ? r.micEnhance : DEFAULT_SETTINGS.micEnhance,
    countdown: pick(r.countdown, COUNTDOWNS, DEFAULT_SETTINGS.countdown as (typeof COUNTDOWNS)[number]),
    hideOnStart: typeof r.hideOnStart === "boolean" ? r.hideOnStart : DEFAULT_SETTINGS.hideOnStart,
  };
  // Sound only needs a sound to record.
  if (!s.video && s.audio === "none") s.audio = "mic";
  return s;
}

/** Toggles one id in a selection. */
export function toggle(ids: readonly number[], id: number): number[] {
  return ids.includes(id) ? ids.filter((x) => x !== id) : [...ids, id];
}

/** "Android 15" for API level 35. */
export function androidName(sdk: number): string {
  const names: Record<number, string> = { 29: "10", 30: "11", 31: "12", 32: "12L", 33: "13", 34: "14", 35: "15", 36: "16" };
  return names[sdk] ? `Android ${names[sdk]}` : `Android (API ${sdk})`;
}

/** Where a finished recording went: sound only lands in Music, like on the PC. */
export function savedTo(name: string | undefined): string {
  return isSound(name) ? "Saved to Music/Rekko" : "Saved to Movies/Rekko";
}

/** True when `latest` (like "v0.5.1") is a newer version than `current` (like "0.5.0"). */
export function isNewer(latest: string, current: string): boolean {
  const parts = (v: string) => v.trim().replace(/^v/i, "").split(/[.-]/).slice(0, 3).map((n) => parseInt(n, 10) || 0);
  const a = parts(latest);
  const b = parts(current);
  if (!latest.trim() || !current.trim()) return false;
  for (let i = 0; i < 3; i++) {
    if ((a[i] ?? 0) !== (b[i] ?? 0)) return (a[i] ?? 0) > (b[i] ?? 0);
  }
  return false;
}

/** A word or two for the sound choice, for the home screen. */
export function soundShort(a: AudioSource): string {
  return { device: "Phone", mic: "Mic", both: "Phone + mic", none: "Muted" }[a] ?? a;
}

/** Size and frame rate in a few characters, for the home screen. */
export function qualityShort(s: Settings): string {
  const size = RESOLUTIONS.find((r) => r.id === s.resolution)?.label ?? s.resolution;
  return `${size} · ${s.fps}`;
}

/** The sound each mode remembers: phone sound for video, the microphone for sound only. */
export type ModeSound = { video?: AudioSource; sound?: AudioSource };

/** The sound to select when switching to a mode: its last choice, or that mode's default. */
export function soundForMode(video: boolean, remembered: ModeSound | null | undefined): AudioSource {
  const ok = (a: unknown): a is AudioSource => AUDIO.some((x) => x.id === a);
  if (video) return ok(remembered?.video) ? remembered!.video! : "device";
  return ok(remembered?.sound) && remembered!.sound !== "none" ? remembered!.sound! : "mic";
}
