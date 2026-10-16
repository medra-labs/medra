// Writes the brand pieces as SVG and PNG into ./svg and ./png.
// The logo pieces are plain SVG. The pieces with text are drawn in pieces.html and photographed with a headless browser.
// Needs node 22, a Chromium-based browser (set BROWSER, default brave-browser) and ImageMagick for the .ico.
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

const here = (p) => fileURLToPath(new URL(p, import.meta.url));
const browser = process.env.BROWSER ?? "brave-browser";
mkdirSync(here("svg"), { recursive: true });
mkdirSync(here("png"), { recursive: true });

const light = { a: "#7c5cf0", b: "#c4b5fa" };
const dark = { a: "#9d86f5", b: "#d9cffb" };
const A = "M192.5 458.3A212.0 212.0 0 1 1 446.9 163.7A44.0 44.0 0 0 1 390.1 223.4A118.0 118.0 0 0 0 243.2 393.4A44.0 44.0 0 0 1 192.5 458.3Z";
const B = "M252.7 361.7A96 90 -18 1 1 435.3 302.3A96 90 -18 1 1 252.7 361.7Z";
const mark = ({ a, b }, attrs = "") => `<g ${attrs}><path fill="${a}" d="${A}"/><path fill="${b}" d="${B}"/></g>`;
const white = (attrs = "") => `<path ${attrs} fill="#fff" d="${A}${B}"/>`;
const svg = (size, body, label) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${size} ${size}" role="img" aria-label="${label}">\n  ${body}\n</svg>\n`;
const centred = (inner, scale) => `<g transform="translate(${(512 - 512 * scale) / 2} ${(512 - 512 * scale) / 2}) scale(${scale})">${inner}</g>`;

// name, svg source, png sizes
const logoPieces = {
  "mark-light": [svg(512, mark(light), "Medra"), [512, 256, 128]],
  "mark-dark": [svg(512, mark(dark), "Medra"), [512, 256, 128]],
  "avatar-square": [svg(512, `<rect width="512" height="512" fill="#7c5cf0"/>${centred(white(), 0.58)}`, "Medra"), [512, 400]],
  "avatar-circle": [svg(512, `<circle cx="256" cy="256" r="256" fill="#0b0c0e"/>${centred(mark(dark), 0.54)}`, "Medra"), [512, 400]],
  "app-icon": [svg(512, `<rect width="512" height="512" rx="112" fill="#f5f6f8"/>${centred(mark(light), 0.62)}`, "Medra"), [512, 192]],
};
for (const [name, [src, sizes]] of Object.entries(logoPieces)) {
  writeFileSync(here(`svg/${name}.svg`), src);
  for (const s of sizes) shot(`file://${here(`svg/${name}.svg`)}`, `${name}-${s}`, s, s, 1);
}
// The favicon takes three sizes of the app icon.
execFileSync("magick", ["-background", "none", here("svg/app-icon.svg"), "-define", "icon:auto-resize=16,32,48", here("png/favicon.ico")]);

// Pieces with text: name, width, height.
const textPieces = [["cover-github", 1500, 500], ["cover-linkedin", 1584, 396], ["card-light", 1200, 630], ["card-dark", 1200, 630], ["card-violet", 1200, 630], ["question", 1080, 1080]];
for (const [name, w, h] of textPieces) shot(`file://${here("pieces.html")}#${name}`, name, w, h, 2);

function shot(url, name, w, h, scale) {
  execFileSync(browser, ["--headless=new", "--disable-gpu", "--hide-scrollbars", "--virtual-time-budget=4000", "--default-background-color=00000000", `--force-device-scale-factor=${scale}`, `--window-size=${w},${h}`, `--screenshot=${here(`png/${name}.png`)}`, url], { stdio: "ignore" });
  console.log("wrote", `png/${name}.png`);
}
