// Renders the built UI (dist/) in Chrome with a stand-in for the Android side,
// and saves screenshots of each tab at common phone widths into screens/.
// Usage: node scripts/screens.mjs [path-to-chrome]   (needs playwright-core)
import { createServer } from "node:http";
import { readFile, mkdir } from "node:fs/promises";
import { extname, join, normalize } from "node:path";
import { chromium } from "playwright-core";

const root = new URL("../dist/", import.meta.url).pathname;
const types = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".woff2": "font/woff2", ".woff": "font/woff", ".svg": "image/svg+xml" };
const server = createServer(async (req, res) => {
  const path = normalize(decodeURIComponent(new URL(req.url, "http://x").pathname)).replace(/^\/+/, "") || "index.html";
  try {
    const body = await readFile(join(root, path));
    res.writeHead(200, { "content-type": types[extname(path)] ?? "application/octet-stream" }).end(body);
  } catch {
    res.writeHead(404).end();
  }
}).listen(0);
const url = `http://127.0.0.1:${server.address().port}/`;

/** The Android side, faked: settings, a phone, two recordings and a phase. */
const fake = (phase) => `
  const settings = { resolution: "native", fps: 30, codec: "h264", audio: "device", micEnhance: true, countdown: 3, hideOnStart: true };
  const pixel = "data:image/svg+xml," + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="9" height="16"><rect width="9" height="16" fill="#2b3a4a"/></svg>');
  const items = [
    { id: 2, name: "Rekko 2026-12-14 18-10-02.mp4", durationMs: 74000, size: 48200000, dateMs: Date.now() - 600000 },
    { id: 1, name: "Rekko 2026-12-13 09-41-55.mp4", durationMs: 12500, size: 8100000, dateMs: Date.now() - 90000000 },
  ];
  const answers = {
    get_settings: () => settings,
    set_settings: (a) => a.settings,
    reset_settings: () => settings,
    device_info: () => ({ width: 1220, height: 2712, densityDpi: 440, sdk: 35, hevc: true, model: "Xiaomi 25078RA3EA" }),
    status: () => ({ phase: "${phase}", elapsedMs: ${phase === "idle" ? 0 : 42000}, audioDenied: false, lastSaved: { id: 2, name: items[0].name, durationMs: 74000, size: 48200000 } }),
    list_recordings: () => ({ items }),
    thumbnail: () => ({ url: pixel }),
    "plugin:app|version": () => "0.2.0",
  };
  window.__TAURI_INTERNALS__ = {
    invoke: async (cmd, args) => (answers[cmd] ? answers[cmd](args ?? {}) : null),
    transformCallback: () => 0,
    metadata: { currentWindow: { label: "main" }, currentWebview: { label: "main" } },
  };
`;

const browser = await chromium.launch({ executablePath: process.argv[2] || undefined });
await mkdir("screens", { recursive: true });
for (const width of [360, 412]) {
  for (const [tab, phase, label] of [["Settings", "idle", "settings"], ["Record", "recording", "recording"], ["Recordings", "idle", "recordings"]]) {
    const page = await browser.newPage({ viewport: { width, height: tab === "Settings" ? 1500 : 800 }, deviceScaleFactor: 2 });
    await page.addInitScript(fake(phase));
    await page.goto(url);
    await page.getByRole("button", { name: tab, exact: true }).click();
    await page.waitForTimeout(600);
    await page.screenshot({ path: `screens/${label}-${width}.png` });
    // A small copy in the log too, for when the artifact store can't be reached.
    if (process.env.SCREENS_LOG) {
      const jpg = await page.screenshot({ type: "jpeg", quality: 60 });
      console.log(`SCREEN ${label}-${width} ${jpg.toString("base64")}`);
    }
    await page.close();
  }
}
await browser.close();
server.close();
console.log("screens/ written");
