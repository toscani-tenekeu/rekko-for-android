// Calls into the Rust commands (src-tauri/src/commands.rs).

import { invoke } from "@tauri-apps/api/core";

export type Resolution = "native" | "1080" | "720" | "480";
export type Codec = "h264" | "hevc" | "vp8";
export type AudioFormat = "aac" | "opus";
export type AudioSource = "none" | "mic" | "device" | "both";

export type Settings = {
  /** false: sound only (an .m4a or .ogg in Music/Rekko). */
  video: boolean;
  resolution: Resolution;
  fps: number;
  codec: Codec;
  audio: AudioSource;
  audioFormat: AudioFormat;
  micEnhance: boolean;
  countdown: number;
  hideOnStart: boolean;
};

export type DeviceInfo = {
  width: number;
  height: number;
  densityDpi: number;
  sdk: number;
  hevc: boolean;
  vp8?: boolean;
  opus?: boolean;
  model: string;
};

export type Phase = "idle" | "preparing" | "ready" | "recording" | "paused" | "stopping";

export type Saved = { id: number; name: string; durationMs: number; size: number };

export type Status = {
  phase: Phase;
  elapsedMs: number;
  audioDenied?: boolean;
  lastSaved?: Saved;
  error?: string;
  launchAction?: string;
};

export type Recording = {
  id: number;
  name: string;
  size: number;
  durationMs: number;
  width: number;
  height: number;
  dateMs: number;
  audio?: boolean;
};

/** The message of a failed command, for showing to the user. */
export function errorText(e: unknown): string {
  if (typeof e === "string") return e;
  if (e && typeof e === "object" && "message" in e) return String((e as { message: unknown }).message);
  return String(e);
}

export const api = {
  getSettings: () => invoke<Settings>("get_settings"),
  setSettings: (settings: Settings) => invoke<Settings>("set_settings", { settings }),
  resetSettings: () => invoke<Settings>("reset_settings"),
  deviceInfo: () => invoke<DeviceInfo>("device_info"),
  prepare: () => invoke<{ audioDenied?: boolean }>("prepare"),
  begin: () => invoke<Status>("begin"),
  cancel: () => invoke<Status>("cancel"),
  restart: () => invoke<Status>("restart"),
  openSource: () => invoke("open_source"),
  levels: () => invoke<{ mic: number; device: number }>("levels"),
  pause: () => invoke<Status>("pause"),
  resume: () => invoke<Status>("resume"),
  stop: () => invoke<Saved>("stop"),
  status: () => invoke<Status>("status"),
  list: () => invoke<{ items: Recording[] }>("list_recordings").then((r) => r.items ?? []),
  thumbnail: (id: number) => invoke<{ url: string }>("thumbnail", { id }).then((r) => r.url),
  open: (id: number) => invoke("open_recording", { id }),
  share: (ids: number[]) => invoke("share_recording", { ids }),
  checkUpdate: () => invoke<{ tag: string; available: boolean }>("check_update"),
  openUpdate: () => invoke("open_update"),
  remove: (ids: number[]) => invoke<{ deleted: number; confirmed?: boolean }>("delete_recordings", { ids }),
};
