// Draws hero.png from hero.html and the screens in shots/. The screens are 3x captures of the web demo phone
// (pnpm demo, then ?novt#rain/1, #deadline/1, #conversations/0 and #connections/1 at 900x800).
// Needs a Chromium-based browser (set BROWSER, default brave-browser).
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const here = (p) => fileURLToPath(new URL(p, import.meta.url));
execFileSync(process.env.BROWSER ?? "brave-browser", ["--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--virtual-time-budget=5000", "--window-size=2400,1200", `--screenshot=${here("hero.png")}`, `file://${here("hero.html")}`], { stdio: "ignore" });
console.log("wrote hero.png");
