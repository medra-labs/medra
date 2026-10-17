import { createParser } from "@openuidev/lang-core";
import { medraLibrary } from "./library.ts";

// Reads a screen with OpenUI's own reference reader and prints what it found wrong, as JSON.
// Input on stdin: the program text. Output: { errors: [{ code, component, message }], unresolved: [...] }.
const parser = createParser(medraLibrary().toJSONSchema());
let text = "";
for await (const chunk of process.stdin) text += chunk;
const { meta } = parser.parse(text);
console.log(JSON.stringify({ errors: meta.errors.map((e) => ({ code: e.code, component: e.component, message: e.message })), unresolved: meta.unresolved }));
