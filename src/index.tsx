/* @refresh reload */
import { render } from "solid-js/web";
import "@fontsource-variable/archivo/standard.css";
import "@fontsource/martian-mono/400.css";
import "@fontsource/martian-mono/600.css";
import "./styles.css";
import App from "./App";

// Feel like a native app: no long-press menu or text selection.
window.addEventListener("contextmenu", (e) => e.preventDefault());

render(() => <App />, document.getElementById("root")!);
