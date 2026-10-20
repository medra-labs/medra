import { mkdirSync, writeFileSync } from "node:fs";
import { medraLibrary } from "./library.ts";
import { medraPrompt, promptOptions } from "./prompt.ts";

// Writes what the clients and the backend read: the library spec and the system prompt.
const out = new URL("../generated/", import.meta.url);
mkdirSync(out, { recursive: true });
const library = medraLibrary();
writeFileSync(new URL("library.json", out), JSON.stringify(library.toSpec(), null, 2) + "\n");
writeFileSync(new URL("prompt.txt", out), medraPrompt(library.prompt(promptOptions)) + "\n");
console.log("wrote", out.pathname);
