import { For, Show, createEffect, createMemo, createResource, createSignal, onCleanup, onMount, type JSX } from "solid-js";
import { getVersion } from "@tauri-apps/api/app";
import { api, errorText, type CropPreview, type DeviceInfo, type Phase, type Recording, type Saved, type Settings } from "./api";
import {
  AUDIO,
  CODECS,
  COUNTDOWNS,
  DEFAULT_SETTINGS,
  FPS,
  RESOLUTIONS,
  formatDuration,
  formatSize,
  formatWhen,
  normalizeSettings,
  androidName,
  shortName,
  savedTo,
  isNewer,
  soundShort,
  qualityShort,
  summary,
  toggle,
} from "./model";

type Tab = "record" | "library" | "settings";

/** Starting over a take longer than this asks first, as on the desktop. */
const RESTART_CONFIRM_MS = 60_000;

/* ---------- icons (1.6px strokes, 20px box, as in Rekko for Windows) ---------- */

const Icon = (props: { children: JSX.Element; size?: number }) => (
  <svg viewBox="0 0 20 20" width={props.size ?? 22} height={props.size ?? 22} fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
    {props.children}
  </svg>
);
const IconRec = () => (
  <Icon>
    <circle cx="10" cy="10" r="7" />
    <circle cx="10" cy="10" r="3" fill="currentColor" stroke="none" />
  </Icon>
);
const IconList = () => (
  <Icon>
    <rect x="2.5" y="4" width="6" height="5" rx="1.2" />
    <rect x="2.5" y="11" width="6" height="5" rx="1.2" />
    <path d="M11 5.5h6.5M11 8h4M11 12.5h6.5M11 15h4" />
  </Icon>
);
const IconGear = () => (
  <Icon>
    <path d="M3 6h8M15 6h2M3 14h2M9 14h8" />
    <circle cx="13" cy="6" r="2" />
    <circle cx="7" cy="14" r="2" />
  </Icon>
);
const IconPause = () => (
  <Icon>
    <path d="M7.5 5v10M12.5 5v10" />
  </Icon>
);
const IconPlay = (p: { size?: number }) => (
  <Icon size={p.size}>
    <path d="M7 4.5v11l8.5-5.5z" fill="currentColor" stroke-linejoin="round" />
  </Icon>
);
const IconShare = () => (
  <Icon>
    <path d="M10 3v9.5M6.5 6.5L10 3l3.5 3.5" />
    <path d="M5.5 9.5H4.5v7h11v-7h-1" />
  </Icon>
);
const IconTrash = () => (
  <Icon>
    <path d="M4 6h12M8 6V4h4v2M5.5 6l.8 10h7.4l.8-10" />
  </Icon>
);
const IconClose = () => (
  <Icon>
    <path d="M5 5l10 10M15 5L5 15" />
  </Icon>
);
const IconCheck = () => (
  <Icon size={16}>
    <path d="M4.5 10.5l3.5 3.5 7.5-8" stroke-width="2" />
  </Icon>
);
const IconMic = () => (
  <Icon>
    <rect x="7.5" y="2.5" width="5" height="9" rx="2.5" />
    <path d="M4.5 9.5a5.5 5.5 0 0 0 11 0M10 15v2.5" />
  </Icon>
);
const IconSpeaker = () => (
  <Icon>
    <path d="M3.5 7.5h3l4-3.5v12l-4-3.5h-3z" />
    <path d="M13.5 7.2a3.5 3.5 0 0 1 0 5.6M15.6 5a6.5 6.5 0 0 1 0 10" />
  </Icon>
);
const IconScreen = () => (
  <Icon>
    <rect x="5.5" y="2.5" width="9" height="15" rx="2" />
    <path d="M9 15h2" />
  </Icon>
);
const IconGitHub = () => (
  <svg width="18" height="18" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
    <path d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27.68 0 1.36.09 2 .27 1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.013 8.013 0 0016 8c0-4.42-3.58-8-8-8z" />
  </svg>
);
const IconWave = () => (
  <Icon>
    <path d="M3 9v2M6 6.5v7M9 4v12M12 7v6M15 5.5v9M18 9v2" />
  </Icon>
);
const IconRestart = () => (
  <Icon>
    <path d="M4.5 10a5.5 5.5 0 1 0 1.7-4" />
    <path d="M5.5 2.8v3.6h3.6" />
  </Icon>
);
const IconMute = () => (
  <Icon>
    <path d="M3.5 7.5h3l4-3.5v12l-4-3.5h-3z" />
    <path d="M13.5 8l4 4M17.5 8l-4 4" />
  </Icon>
);
const IconCamera = () => (
  <Icon>
    <path d="M2.5 6.5h3l1.5-2h6l1.5 2h3v9h-15z" />
    <circle cx="10" cy="10.8" r="2.8" />
  </Icon>
);
const IconCrop = () => (
  <Icon>
    <path d="M5.5 2.5v12h12M2.5 5.5h12v12" />
  </Icon>
);
const IconDownload = () => (
  <Icon>
    <path d="M10 3v9.5M6.5 9L10 12.5 13.5 9M4 16.5h12" />
  </Icon>
);
const IconReset = () => (
  <Icon>
    <path d="M4 10a6 6 0 1 0 2-4.5M4 3.5v3h3" />
  </Icon>
);

/* ---------- small pieces ---------- */

function Switch(props: { on: boolean; onChange: (v: boolean) => void; label: string; disabled?: boolean }) {
  return (
    <button type="button" role="switch" class="switch" aria-checked={props.on} aria-label={props.label} disabled={props.disabled} onClick={() => props.onChange(!props.on)} />
  );
}

function Segments<T extends string | number>(props: { value: T; options: readonly { id: T; label: string; disabled?: boolean }[]; onChange: (v: T) => void; label: string }) {
  return (
    <div class="segments" role="radiogroup" aria-label={props.label}>
      <For each={props.options}>
        {(o) => (
          <button type="button" role="radio" aria-checked={props.value === o.id} classList={{ on: props.value === o.id }} disabled={o.disabled} onClick={() => props.onChange(o.id)}>
            {o.label}
          </button>
        )}
      </For>
    </div>
  );
}

/** One live level: a bar on a loudness scale (about -50 dB to 0 dB). */
function Level(props: { icon: JSX.Element; value: number; label: string }) {
  const pct = () => {
    const v = Math.max(props.value, 1e-5);
    return Math.max(0, Math.min(100, ((20 * Math.log10(v) + 50) / 50) * 100));
  };
  return (
    <div class="level" title={props.label}>
      <span class="level-ic">{props.icon}</span>
      <span class="level-bar">
        <span class="level-fill" classList={{ hot: props.value > 0.9 }} style={{ width: `${pct()}%` }} />
      </span>
    </div>
  );
}

function Thumb(props: { id: number; name?: string }) {
  const sound = () => props.name?.toLowerCase().endsWith(".m4a") ?? false;
  const [url] = createResource(() => (sound() ? null : props.id), (id) => api.thumbnail(id).catch(() => ""));
  return (
    <div class="thumb" classList={{ sound: sound() }}>
      <Show when={sound()}>
        <IconWave />
      </Show>
      <Show when={!sound() && url()}>
        <img src={url()} alt="" draggable={false} />
      </Show>
      <Show when={!props.name?.toLowerCase().endsWith(".png")}>
        <span class="thumb-play">
          <IconPlay size={16} />
        </span>
      </Show>
    </div>
  );
}

type Rect = { x: number; y: number; w: number; h: number };
const MIN = 0.04;
const clamp01 = (v: number) => Math.max(0, Math.min(1, v));

/** Choosing the part of a screenshot to keep: drag the frame, its corners, or draw a new one. */
function Cropper(props: { shot: CropPreview; busy: boolean; onSave: (r: Rect) => void; onCancel: () => void }) {
  const [r, setR] = createSignal<Rect>({ x: 0.08, y: 0.2, w: 0.84, h: 0.4 });
  const [size, setSize] = createSignal({ w: 0, h: 0 });
  let stage!: HTMLDivElement;
  let frame!: HTMLDivElement;
  const fit = () => {
    const ar = props.shot.width / props.shot.height;
    const sw = stage.clientWidth;
    const sh = stage.clientHeight;
    const w = Math.min(sw, sh * ar);
    setSize({ w, h: w / ar });
  };
  onMount(() => {
    fit();
    window.addEventListener("resize", fit);
    onCleanup(() => window.removeEventListener("resize", fit));
  });

  let drag: { mode: string; px: number; py: number; start: Rect } | null = null;
  const point = (e: PointerEvent) => {
    const b = frame.getBoundingClientRect();
    return { x: clamp01((e.clientX - b.left) / b.width), y: clamp01((e.clientY - b.top) / b.height) };
  };
  const down = (e: PointerEvent) => {
    e.preventDefault();
    frame.setPointerCapture(e.pointerId);
    const p = point(e);
    const handle = (e.target as HTMLElement).dataset.h;
    const cur = r();
    const inside = p.x > cur.x && p.x < cur.x + cur.w && p.y > cur.y && p.y < cur.y + cur.h;
    if (handle) drag = { mode: handle, px: p.x, py: p.y, start: cur };
    else if (inside) drag = { mode: "move", px: p.x, py: p.y, start: cur };
    else {
      const fresh = { x: p.x, y: p.y, w: MIN, h: MIN };
      setR(fresh);
      drag = { mode: "se", px: p.x, py: p.y, start: fresh };
    }
  };
  const move = (e: PointerEvent) => {
    if (!drag) return;
    const p = point(e);
    const s = drag.start;
    if (drag.mode === "move") {
      const x = Math.max(0, Math.min(1 - s.w, s.x + p.x - drag.px));
      const y = Math.max(0, Math.min(1 - s.h, s.y + p.y - drag.py));
      setR({ ...s, x, y });
      return;
    }
    let left = s.x, top = s.y, right = s.x + s.w, bottom = s.y + s.h;
    if (drag.mode.includes("w")) left = Math.min(p.x, right - MIN);
    if (drag.mode.includes("e")) right = Math.max(p.x, left + MIN);
    if (drag.mode.includes("n")) top = Math.min(p.y, bottom - MIN);
    if (drag.mode.includes("s")) bottom = Math.max(p.y, top + MIN);
    setR({ x: clamp01(left), y: clamp01(top), w: clamp01(right) - clamp01(left), h: clamp01(bottom) - clamp01(top) });
  };
  const up = () => (drag = null);
  const pct = (v: number) => `${v * 100}%`;

  return (
    <div class="cropper">
      <div class="crop-top">
        <span>Drag to choose the area</span>
        <button type="button" class="link-btn" onClick={() => setR({ x: 0, y: 0, w: 1, h: 1 })}>
          Whole screen
        </button>
      </div>
      <div class="crop-stage" ref={stage}>
        <div class="crop-frame" ref={frame} style={{ width: `${size().w}px`, height: `${size().h}px` }} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}>
          <img src={props.shot.url} alt="" draggable={false} />
          <div class="crop-sel" style={{ left: pct(r().x), top: pct(r().y), width: pct(r().w), height: pct(r().h) }}>
            <For each={["nw", "ne", "sw", "se"]}>{(h) => <span class={`crop-h ${h}`} data-h={h} />}</For>
          </div>
        </div>
      </div>
      <div class="sheet-btns crop-btns">
        <button type="button" class="btn" disabled={props.busy} onClick={props.onCancel}>
          Cancel
        </button>
        <button type="button" class="btn primary" disabled={props.busy} onClick={() => props.onSave(r())}>
          <IconCrop /> Save
        </button>
      </div>
    </div>
  );
}

/* ---------- app ---------- */

export default function App() {
  const [tab, setTab] = createSignal<Tab>("record");
  const [settings, setSettings] = createSignal<Settings>(DEFAULT_SETTINGS);
  const [device, setDevice] = createSignal<DeviceInfo | null>(null);
  const [version, setVersion] = createSignal("");
  const [phase, setPhase] = createSignal<Phase>("idle");
  const [elapsed, setElapsed] = createSignal(0);
  const [countdown, setCountdown] = createSignal(0);
  const [busy, setBusy] = createSignal(false);
  const [last, setLast] = createSignal<Saved | null>(null);
  const [toast, setToast] = createSignal<{ text: string; bad?: boolean } | null>(null);
  const [selected, setSelected] = createSignal<number[]>([]);
  const [confirmDelete, setConfirmDelete] = createSignal(false);
  const [confirmReset, setConfirmReset] = createSignal(false);
  const [confirmRestart, setConfirmRestart] = createSignal(false);
  const [recordings, { refetch: reloadList, mutate: setRecordings }] = createResource(() => api.list().catch(() => [] as Recording[]));

  let toastTimer: number | undefined;
  const say = (text: string, bad = false) => {
    setToast({ text, bad });
    clearTimeout(toastTimer);
    toastTimer = window.setTimeout(() => setToast(null), bad ? 6000 : 3200);
  };

  const recording = () => phase() === "recording" || phase() === "paused";
  const idle = () => phase() === "idle" && countdown() === 0;
  const [sheet, setSheet] = createSignal<"sound" | "quality" | "shot" | null>(null);
  const [crop, setCrop] = createSignal<CropPreview | null>(null);
  const [cropBusy, setCropBusy] = createSignal(false);
  const [update, setUpdate] = createSignal<string | null>(null);
  const paused = () => phase() === "paused";

  // Status: the service can stop by itself (notification, tile, Android), so ask often while recording.
  let statusAt = 0;
  const applyStatus = (s: Awaited<ReturnType<typeof api.status>>) => {
    const was = phase();
    if (countdown() === 0 && !busy()) setPhase(s.phase);
    setElapsed(s.elapsedMs);
    statusAt = performance.now();
    if (s.lastSaved && s.lastSaved.id !== last()?.id) {
      setLast(s.lastSaved);
      if (was === "recording" || was === "paused" || was === "stopping") say(savedTo(s.lastSaved.name));
      void reloadList();
    }
    if (s.error) say(s.error, true);
    if (s.launchAction === "record" && s.phase === "idle") void record();
    if (s.lastShot) {
      setLast(s.lastShot);
      say("Screenshot saved to Pictures/Rekko");
      void reloadList();
    }
    if (s.crop && !crop() && !cropBusy()) void openCrop();
  };

  // ---------- screenshots ----------

  async function takeShot(area: boolean) {
    setSheet(null);
    try {
      await api.screenshot(area);
    } catch (e) {
      const msg = errorText(e);
      if (!/wasn't allowed/.test(msg)) say(msg, true);
    }
  }

  async function openCrop() {
    setCropBusy(true);
    try {
      setCrop(await api.cropPreview());
    } catch {
      setCrop(null);
    } finally {
      setCropBusy(false);
    }
  }

  async function saveCrop(r: { x: number; y: number; w: number; h: number }) {
    setCropBusy(true);
    try {
      const saved = await api.cropSave(r);
      setCrop(null);
      setLast(saved);
      setTab("record");
      say("Screenshot saved to Pictures/Rekko");
      void reloadList();
    } catch (e) {
      say(errorText(e), true);
    } finally {
      setCropBusy(false);
    }
  }

  async function cancelCrop() {
    setCrop(null);
    await api.cropDiscard().catch(() => {});
  }

  // ---------- updates ----------

  async function checkUpdate(manual = false) {
    try {
      const u = await api.checkUpdate();
      const current = version() || (await getVersion().catch(() => ""));
      if (u.available && isNewer(u.tag, current)) {
        if (manual || localStorage.getItem("rekko.skipUpdate") !== u.tag) setUpdate(u.tag);
      } else if (manual) say("Rekko is up to date");
    } catch (e) {
      if (manual) say(`Couldn't check for updates: ${errorText(e)}`, true);
    }
  }

  async function downloadUpdate() {
    setUpdate(null);
    try {
      await api.openUpdate();
    } catch (e) {
      say(errorText(e), true);
    }
  }
  const poll = async () => {
    try {
      applyStatus(await api.status());
    } catch {
      // Not on Android (a desktop preview): nothing to ask.
    }
  };

  // Live sound levels while recording on the Record tab, as on the desktop.
  const [levels, setLevels] = createSignal<{ mic: number; device: number }>({ mic: -1, device: -1 });
  createEffect(() => {
    if (tab() !== "record" || phase() !== "recording") {
      setLevels({ mic: -1, device: -1 });
      return;
    }
    const t = window.setInterval(async () => {
      if (document.hidden) return;
      try {
        const l = await api.levels();
        // Rise at once, fall gently.
        setLevels((p) => ({
          mic: l.mic < 0 ? -1 : Math.max(l.mic, p.mic * 0.8),
          device: l.device < 0 ? -1 : Math.max(l.device, p.device * 0.8),
        }));
      } catch {}
    }, 120);
    onCleanup(() => clearInterval(t));
  });

  // A smooth clock between status answers.
  const [now, setNow] = createSignal(performance.now());
  const shownMs = createMemo(() => (phase() === "recording" ? elapsed() + Math.max(0, now() - statusAt) : elapsed()));

  onMount(async () => {
    try {
      setSettings(normalizeSettings(await api.getSettings()));
    } catch {}
    try {
      setDevice(await api.deviceInfo());
    } catch {}
    getVersion().then(setVersion, () => {});
    await poll();
    void checkUpdate();
    const tick = window.setInterval(() => setNow(performance.now()), 250);
    const timer = window.setInterval(() => {
      if (!document.hidden) void poll();
    }, 1000);
    const onVisible = () => {
      if (!document.hidden) {
        void poll();
        void reloadList();
      }
    };
    document.addEventListener("visibilitychange", onVisible);
    onCleanup(() => {
      clearInterval(tick);
      clearInterval(timer);
      document.removeEventListener("visibilitychange", onVisible);
    });
  });

  async function save(patch: Partial<Settings>) {
    const next = normalizeSettings({ ...settings(), ...patch });
    setSettings(next);
    try {
      setSettings(normalizeSettings(await api.setSettings(next)));
    } catch (e) {
      say(errorText(e), true);
    }
  }

  // ---------- recording ----------

  let cancelCountdown: (() => void) | null = null;

  async function record() {
    if (busy() || phase() !== "idle") return;
    setBusy(true);
    setPhase("preparing");
    try {
      const r = await api.prepare();
      if (r?.audioDenied) say("No microphone permission: recording without sound.", true);
      await countAndBegin();
    } catch (e) {
      setPhase("idle");
      const msg = errorText(e);
      if (!/wasn't allowed/.test(msg)) say(msg, true);
    } finally {
      setBusy(false);
    }
  }

  /** Starting over: throws the take away and records again with the same capture, as on the desktop. */
  async function restart(confirmed = false) {
    if (busy() || !recording()) return;
    if (!confirmed && shownMs() > RESTART_CONFIRM_MS) {
      setConfirmRestart(true);
      return;
    }
    setConfirmRestart(false);
    setBusy(true);
    setPhase("ready");
    try {
      await api.restart();
      setElapsed(0);
      await countAndBegin();
    } catch (e) {
      say(errorText(e), true);
      await poll();
    } finally {
      setBusy(false);
    }
  }

  /** The countdown (tap to cancel), then the take. Under busy(). */
  async function countAndBegin() {
    const n = settings().countdown;
    if (n > 0) {
      const go = await new Promise<boolean>((resolve) => {
        let left = n;
        setCountdown(left);
        const t = window.setInterval(() => {
          left -= 1;
          if (left <= 0) {
            clearInterval(t);
            setCountdown(0);
            resolve(true);
          } else setCountdown(left);
        }, 1000);
        cancelCountdown = () => {
          clearInterval(t);
          setCountdown(0);
          resolve(false);
        };
      });
      cancelCountdown = null;
      if (!go) {
        await api.cancel().catch(() => {});
        setPhase("idle");
        return;
      }
    }
    const s = await api.begin();
    setPhase(s.phase);
    setElapsed(s.elapsedMs);
    statusAt = performance.now();
  }

  async function stop() {
    if (busy()) return;
    setBusy(true);
    setPhase("stopping");
    try {
      const saved = await api.stop();
      setLast(saved);
      setPhase("idle");
      say(savedTo(saved?.name));
      void reloadList();
    } catch (e) {
      say(errorText(e), true);
      await poll();
    } finally {
      setBusy(false);
      setPhase((await api.status().catch(() => null))?.phase ?? "idle");
    }
  }

  async function togglePause() {
    try {
      const s = paused() ? await api.resume() : await api.pause();
      applyStatus(s);
    } catch (e) {
      say(errorText(e), true);
    }
  }

  const onMainButton = () => (recording() ? void stop() : void record());

  // ---------- recordings ----------

  const selecting = () => selected().length > 0;

  async function share(ids: number[]) {
    try {
      await api.share(ids);
    } catch (e) {
      say(errorText(e), true);
    }
  }

  async function play(id: number) {
    try {
      await api.open(id);
    } catch (e) {
      say(errorText(e), true);
    }
  }

  async function removeSelected() {
    const ids = selected();
    setConfirmDelete(false);
    try {
      const r = await api.remove(ids);
      setSelected([]);
      setRecordings((list) => (list ?? []).filter((x) => !ids.includes(x.id)));
      if (last() && ids.includes(last()!.id)) setLast(null);
      say(r.deleted === 1 ? "1 recording deleted" : `${r.deleted} recordings deleted`);
    } catch (e) {
      say(errorText(e), true);
    }
    void reloadList();
  }

  // Leaving the list ends the selection.
  createEffect(() => {
    if (tab() !== "library") setSelected([]);
  });

  let pressTimer: number | undefined;
  const longPress = (id: number) => ({
    onPointerDown: () => {
      clearTimeout(pressTimer);
      pressTimer = window.setTimeout(() => {
        pressTimer = undefined;
        setSelected((s) => (s.includes(id) ? s : [...s, id]));
        navigator.vibrate?.(12);
      }, 450);
    },
    onPointerUp: () => clearTimeout(pressTimer),
    onPointerLeave: () => clearTimeout(pressTimer),
    onPointerCancel: () => clearTimeout(pressTimer),
  });
  const tapItem = (id: number) => {
    if (selecting()) setSelected((s) => toggle(s, id));
    else void play(id);
  };

  // ---------- view ----------

  const caption = () => {
    switch (phase()) {
      case "preparing":
        return settings().video || settings().audio !== "mic" ? "Allow Rekko to record your screen" : "Getting the microphone ready";
      case "ready":
        return "Starting…";
      case "recording":
        return settings().video ? "Recording" : "Recording sound";
      case "paused":
        return "Paused";
      case "stopping":
        return "Saving…";
      default:
        return "Tap to record";
    }
  };

  return (
    <div class="app">
      <main class="page">
        <Show when={tab() === "record"}>
          <section class="record" classList={{ rec: recording(), paused: paused(), starting: phase() === "preparing" || phase() === "stopping" }}>
            <header class="brand">
              <span class="dot" />
              Rekko
            </header>

            <div class="deck">
              <div class="time">{formatDuration(shownMs())}</div>
              <div class="caption">{caption()}</div>
              <div class="deck-row">
                <button type="button" class="side-btn" classList={{ hidden: !recording() }} aria-label="Start over" disabled={busy()} onClick={() => void restart()}>
                  <IconRestart />
                </button>
                <button type="button" class="rec-btn" aria-label={recording() ? "Stop and save" : "Start recording"} disabled={busy() && !recording()} onClick={onMainButton}>
                  <span class="core" />
                </button>
                <button type="button" class="side-btn" classList={{ hidden: !recording(), on: paused() }} aria-label={paused() ? "Resume" : "Pause"} onClick={togglePause}>
                  <Show when={paused()} fallback={<IconPause />}>
                    <IconPlay />
                  </Show>
                </button>
              </div>
              <Show when={levels().mic >= 0 || levels().device >= 0}>
                <div class="levels" aria-label="Sound levels">
                  <Show when={levels().device >= 0}>
                    <Level icon={<IconSpeaker />} value={levels().device} label="Phone sound" />
                  </Show>
                  <Show when={levels().mic >= 0}>
                    <Level icon={<IconMic />} value={levels().mic} label="Microphone" />
                  </Show>
                </div>
              </Show>
            </div>

            <Show when={idle() && last()}>
              {(l) => (
                <div class="take">
                  <button type="button" class="take-main" onClick={() => play(l().id)}>
                    <Thumb id={l().id} name={l().name} />
                    <span class="take-info">
                      <span class="take-name">{shortName(l().name)}</span>
                      <small>{l().name.toLowerCase().endsWith(".png") ? formatSize(l().size) : `${formatDuration(l().durationMs)} · ${formatSize(l().size)}`}</small>
                    </span>
                  </button>
                  <button type="button" class="icon-btn" aria-label="Share" onClick={() => share([l().id])}>
                    <IconShare />
                  </button>
                </div>
              )}
            </Show>

            <Show when={idle()}>
              <div class="dock">
                <div class="mode" role="radiogroup" aria-label="What to record">
                  <span class="mode-pill" classList={{ right: !settings().video }} />
                  <button type="button" role="radio" aria-checked={settings().video} classList={{ on: settings().video }} onClick={() => save({ video: true })}>
                    <IconScreen /> Video
                  </button>
                  <button type="button" role="radio" aria-checked={!settings().video} classList={{ on: !settings().video }} onClick={() => save({ video: false })}>
                    <IconWave /> Audio
                  </button>
                </div>
                <div class="chips">
                  <button type="button" class="chip" aria-label="Sound" onClick={() => setSheet("sound")}>
                    <span class="chip-ic">{settings().audio === "device" ? <IconSpeaker /> : settings().audio === "none" ? <IconMute /> : <IconMic />}</span>
                    <span class="chip-text">{soundShort(settings().audio)}</span>
                  </button>
                  <Show when={settings().video}>
                    <button type="button" class="chip" aria-label="Quality" onClick={() => setSheet("quality")}>
                      <span class="chip-ic">
                        <IconGear />
                      </span>
                      <span class="chip-text">{qualityShort(settings())}</span>
                    </button>
                  </Show>
                  <button type="button" class="chip" aria-label="Screenshot" onClick={() => setSheet("shot")}>
                    <span class="chip-ic">
                      <IconCamera />
                    </span>
                    <span class="chip-text">Shot</span>
                  </button>
                </div>
              </div>
            </Show>
          </section>
        </Show>

        <Show when={tab() === "library"}>
          <section class="library">
            <header class="page-head">
              <Show when={selecting()} fallback={<h1>Recordings</h1>}>
                <button type="button" class="icon-btn" aria-label="Cancel selection" onClick={() => setSelected([])}>
                  <IconClose />
                </button>
                <h1>{selected().length} selected</h1>
                <button type="button" class="icon-btn" aria-label="Share" onClick={() => share(selected())}>
                  <IconShare />
                </button>
                <button type="button" class="icon-btn danger" aria-label="Delete" onClick={() => setConfirmDelete(true)}>
                  <IconTrash />
                </button>
              </Show>
            </header>
            <Show when={(recordings() ?? []).length > 0} fallback={<p class="empty">{recordings.loading ? "" : "Your recordings will show here: videos in Movies/Rekko, sound in Music/Rekko and screenshots in Pictures/Rekko."}</p>}>
              <ul class="items">
                <For each={recordings()}>
                  {(r) => (
                    <li classList={{ sel: selected().includes(r.id) }}>
                      <button type="button" class="item" {...longPress(r.id)} onClick={() => tapItem(r.id)}>
                        <Thumb id={r.id} name={r.name} />
                        <span class="item-info">
                          <span class="take-name">{formatWhen(r.dateMs)}</span>
                          <small>
                            {r.image ? "Screenshot" : formatDuration(r.durationMs)} · {formatSize(r.size)}
                            <Show when={r.width && r.height}>{` · ${r.width}×${r.height}`}</Show>
                          </small>
                        </span>
                        <Show when={selecting()}>
                          <span class="check" classList={{ on: selected().includes(r.id) }}>
                            <Show when={selected().includes(r.id)}>
                              <IconCheck />
                            </Show>
                          </span>
                        </Show>
                      </button>
                      <Show when={!selecting()}>
                        <button type="button" class="icon-btn" aria-label="Share" onClick={() => share([r.id])}>
                          <IconShare />
                        </button>
                      </Show>
                    </li>
                  )}
                </For>
              </ul>
              <p class="hint">Touch and hold to select several.</p>
            </Show>
          </section>
        </Show>

        <Show when={tab() === "settings"}>
          <section class="settings">
            <header class="page-head">
              <h1>Settings</h1>
              <button type="button" class="icon-btn" aria-label="Reset all settings" disabled={recording()} onClick={() => setConfirmReset(true)}>
                <IconReset />
              </button>
            </header>

            <h2>Video</h2>
            <div class="group">
              <div class="row">
                <span class="text">
                  Record the screen
                  <small>{settings().video ? "Video with sound, saved in Movies/Rekko." : "Off: sound only, saved as .m4a in Music/Rekko."}</small>
                </span>
                <Switch label="Record the screen" on={settings().video} disabled={recording()} onChange={(v) => save({ video: v })} />
              </div>
              <div class="row col" classList={{ off: !settings().video }}>
                <span class="label">Size</span>
                <Segments label="Size" value={settings().resolution} options={RESOLUTIONS} onChange={(v) => save({ resolution: v })} />
                <small>{settings().resolution === "native" ? (device() ? `Your screen's own size: ${device()!.width} × ${device()!.height}.` : "Your screen's own size.") : "Smaller files; text stays readable at 720p."}</small>
              </div>
              <div class="row col" classList={{ off: !settings().video }}>
                <span class="label">Frame rate</span>
                <Segments label="Frame rate" value={settings().fps} options={FPS.map((f) => ({ id: f, label: `${f} fps` }))} onChange={(v) => save({ fps: v })} />
              </div>
              <div class="row col" classList={{ off: !settings().video }}>
                <span class="label">Format</span>
                <Segments label="Format" value={settings().codec} options={CODECS.map((c) => ({ ...c, disabled: c.id === "hevc" && device()?.hevc === false }))} onChange={(v) => save({ codec: v })} />
                <small>{device()?.hevc === false ? "This phone has no HEVC encoder, so videos are H.264." : CODECS.find((c) => c.id === settings().codec)?.note}</small>
              </div>
            </div>

            <h2>Sound</h2>
            <div class="group">
              <For each={AUDIO}>
                {(a) => (
                  <button type="button" class="row choice" classList={{ on: settings().audio === a.id }} disabled={a.id === "none" && !settings().video} onClick={() => save({ audio: a.id })}>
                    <span class="text">
                      {a.label}
                      <small>{a.note}</small>
                    </span>
                    <span class="tick">
                      <Show when={settings().audio === a.id}>
                        <IconCheck />
                      </Show>
                    </span>
                  </button>
                )}
              </For>
              <div class="row" classList={{ off: settings().audio !== "mic" && settings().audio !== "both" }}>
                <span class="text">
                  Clean up the microphone
                  <small>Noise reduction and automatic level, where the phone has them.</small>
                </span>
                <Switch label="Clean up the microphone" on={settings().micEnhance} onChange={(v) => save({ micEnhance: v })} />
              </div>
            </div>

            <h2>Recording</h2>
            <div class="group">
              <div class="row col">
                <span class="label">Countdown</span>
                <Segments label="Countdown" value={settings().countdown} options={COUNTDOWNS.map((c) => ({ id: c, label: c === 0 ? "Off" : `${c} s` }))} onChange={(v) => save({ countdown: v })} />
              </div>
              <div class="row">
                <span class="text">
                  Go to the home screen
                  <small>When recording starts, so Rekko isn't in the video.</small>
                </span>
                <Switch label="Go to the home screen" on={settings().hideOnStart} onChange={(v) => save({ hideOnStart: v })} />
              </div>
            </div>

            <p class="about">
              Stop from the notification, or add the Rekko tile to Quick Settings.
            </p>

            <h2>About</h2>
            <div class="group">
              <div class="row info">
                <span class="label">Version</span>
                <span class="value">{version() || "…"}</span>
              </div>
              <div class="row info">
                <span class="label">License</span>
                <span class="value">AGPL-3.0</span>
              </div>
              <button type="button" class="row info choice" onClick={() => void checkUpdate(true)}>
                <span class="label">Updates</span>
                <span class="value link">
                  <IconDownload />
                  Check now
                </span>
              </button>
              <button type="button" class="row info choice" onClick={() => api.openSource().catch((e) => say(errorText(e), true))}>
                <span class="label">Source code</span>
                <span class="value link">
                  <IconGitHub />
                  GitHub
                </span>
              </button>
            </div>

            <Show when={device()}>
              {(d) => (
                <>
                  <h2>This phone</h2>
                  <div class="group">
                    <div class="row info">
                      <span class="label">Model</span>
                      <span class="value">{d().model}</span>
                    </div>
                    <div class="row info">
                      <span class="label">Android</span>
                      <span class="value">{androidName(d().sdk).replace("Android ", "")}</span>
                    </div>
                    <div class="row info">
                      <span class="label">Screen</span>
                      <span class="value">
                        {d().width} × {d().height}
                      </span>
                    </div>
                    <div class="row info">
                      <span class="label">HEVC encoder</span>
                      <span class="value">{d().hevc ? "Yes" : "No"}</span>
                    </div>
                  </div>
                </>
              )}
            </Show>
          </section>
        </Show>
      </main>

      <nav class="tabbar" aria-label="Rekko">
        <button type="button" classList={{ on: tab() === "record" }} onClick={() => setTab("record")}>
          <span class="tab-ic" classList={{ live: recording() }}>
            <IconRec />
          </span>
          Record
        </button>
        <button type="button" classList={{ on: tab() === "library" }} onClick={() => setTab("library")}>
          <IconList />
          Recordings
        </button>
        <button type="button" classList={{ on: tab() === "settings" }} onClick={() => setTab("settings")}>
          <IconGear />
          Settings
        </button>
      </nav>

      <Show when={countdown() > 0}>
        <div class="countdown" onClick={() => cancelCountdown?.()}>
          <div class="count">{countdown()}</div>
          <div class="caption">Tap to cancel</div>
        </div>
      </Show>

      <Show when={sheet() === "sound"}>
        <div class="sheet-wrap" onClick={() => setSheet(null)}>
          <div class="sheet" onClick={(e) => e.stopPropagation()}>
            <h3 class="sheet-title">Sound</h3>
            <div class="group">
              <For each={AUDIO}>
                {(a) => (
                  <button type="button" class="row choice" classList={{ on: settings().audio === a.id }} disabled={a.id === "none" && !settings().video} onClick={() => { void save({ audio: a.id }); setSheet(null); }}>
                    <span class="ic">{a.id === "mic" ? <IconMic /> : a.id === "device" ? <IconSpeaker /> : a.id === "none" ? <IconMute /> : <IconScreen />}</span>
                    <span class="text">
                      {a.label}
                      <small>{a.note}</small>
                    </span>
                    <span class="tick">
                      <Show when={settings().audio === a.id}>
                        <IconCheck />
                      </Show>
                    </span>
                  </button>
                )}
              </For>
            </div>
          </div>
        </div>
      </Show>

      <Show when={sheet() === "quality"}>
        <div class="sheet-wrap" onClick={() => setSheet(null)}>
          <div class="sheet" onClick={(e) => e.stopPropagation()}>
            <h3 class="sheet-title">Quality</h3>
            <div class="sheet-field">
              <span>Size</span>
              <Segments label="Size" value={settings().resolution} options={RESOLUTIONS} onChange={(v) => save({ resolution: v })} />
            </div>
            <div class="sheet-field">
              <span>Frame rate</span>
              <Segments label="Frame rate" value={settings().fps} options={FPS.map((f) => ({ id: f, label: `${f} fps` }))} onChange={(v) => save({ fps: v })} />
            </div>
            <button type="button" class="link-btn more" onClick={() => { setSheet(null); setTab("settings"); }}>
              More settings
            </button>
          </div>
        </div>
      </Show>

      <Show when={sheet() === "shot"}>
        <div class="sheet-wrap" onClick={() => setSheet(null)}>
          <div class="sheet" onClick={(e) => e.stopPropagation()}>
            <h3 class="sheet-title">Screenshot</h3>
            <div class="tiles">
              <button type="button" class="tile" onClick={() => void takeShot(false)}>
                <IconScreen />
                Full screen
              </button>
              <button type="button" class="tile" onClick={() => void takeShot(true)}>
                <IconCrop />
                Area
              </button>
            </div>
            <p class="sheet-note">Rekko steps aside and captures what's behind it. Saved in Pictures/Rekko.</p>
          </div>
        </div>
      </Show>

      <Show when={crop()}>{(c) => <Cropper shot={c()} busy={cropBusy()} onSave={(r) => void saveCrop(r)} onCancel={() => void cancelCrop()} />}</Show>

      <Show when={update()}>
        {(tag) => (
          <div class="sheet-wrap" onClick={() => setUpdate(null)}>
            <div class="sheet" onClick={(e) => e.stopPropagation()}>
              <h3 class="sheet-title">Rekko {tag().replace(/^v/i, "")} is out</h3>
              <p>You have {version()}. Download the new version and open it to update.</p>
              <div class="sheet-btns">
                <button type="button" class="btn" onClick={() => { localStorage.setItem("rekko.skipUpdate", tag()); setUpdate(null); }}>
                  Later
                </button>
                <button type="button" class="btn primary" onClick={() => void downloadUpdate()}>
                  <IconDownload /> Download
                </button>
              </div>
            </div>
          </div>
        )}
      </Show>

      <Show when={confirmDelete()}>
        <div class="sheet-wrap" onClick={() => setConfirmDelete(false)}>
          <div class="sheet" onClick={(e) => e.stopPropagation()}>
            <p>{selected().length === 1 ? "Delete this recording?" : `Delete ${selected().length} recordings?`} They're removed from your phone and gallery.</p>
            <div class="sheet-btns">
              <button type="button" class="btn" onClick={() => setConfirmDelete(false)}>
                Cancel
              </button>
              <button type="button" class="btn danger" onClick={removeSelected}>
                Delete
              </button>
            </div>
          </div>
        </div>
      </Show>

      <Show when={confirmRestart()}>
        <div class="sheet-wrap" onClick={() => setConfirmRestart(false)}>
          <div class="sheet" onClick={(e) => e.stopPropagation()}>
            <p>Start over? This recording ({formatDuration(shownMs())}) will be thrown away.</p>
            <div class="sheet-btns">
              <button type="button" class="btn" onClick={() => setConfirmRestart(false)}>
                Cancel
              </button>
              <button type="button" class="btn danger" onClick={() => void restart(true)}>
                Start over
              </button>
            </div>
          </div>
        </div>
      </Show>

      <Show when={confirmReset()}>
        <div class="sheet-wrap" onClick={() => setConfirmReset(false)}>
          <div class="sheet" onClick={(e) => e.stopPropagation()}>
            <p>Put every setting back to its default? Your recordings are kept.</p>
            <div class="sheet-btns">
              <button type="button" class="btn" onClick={() => setConfirmReset(false)}>
                Cancel
              </button>
              <button
                type="button"
                class="btn primary"
                onClick={async () => {
                  setConfirmReset(false);
                  try {
                    setSettings(normalizeSettings(await api.resetSettings()));
                    say("Settings reset");
                  } catch (e) {
                    say(errorText(e), true);
                  }
                }}
              >
                Reset
              </button>
            </div>
          </div>
        </div>
      </Show>

      <Show when={toast()}>
        {(t) => (
          <div class="toast" classList={{ bad: t().bad }} role="status">
            {t().text}
          </div>
        )}
      </Show>
    </div>
  );
}
