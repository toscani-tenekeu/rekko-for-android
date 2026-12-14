import { defineConfig } from "vite";
import solid from "vite-plugin-solid";

// https://v2.tauri.app/start/frontend/vite/
// On a phone `tauri android dev` sets TAURI_DEV_HOST to this computer's address.
const host = process.env.TAURI_DEV_HOST;

export default defineConfig({
  plugins: [solid()],
  clearScreen: false,
  server: {
    port: 1420,
    strictPort: true,
    host: host || false,
    hmr: host ? { protocol: "ws", host, port: 1421 } : undefined,
  },
  envPrefix: ["VITE_", "TAURI_ENV_*"],
  build: {
    // Android System WebView is Chromium-based and updated through Play.
    target: "chrome105",
    sourcemap: false,
  },
});
