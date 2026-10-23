import { s as mergeStatements } from "./dist-Bc5P4Lyv.js";
//#region src/merge.ts
let input = "";
for await (const chunk of process.stdin) input += chunk;
const { existing, patch } = JSON.parse(input);
console.log(JSON.stringify({ text: mergeStatements(existing, patch) }));
//#endregion
export {};
