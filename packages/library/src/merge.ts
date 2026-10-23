import { mergeStatements } from "@openuidev/lang-core";

// Merges a patch into a screen with OpenUI's own mergeStatements: a statement of the patch replaces the one of the same
// name, a new name is added, `name = null` removes one, and what the root no longer reaches is dropped. The backend uses
// it when the model corrects only the statements the reader found faults in (services/src/medra/check.py).
// Input on stdin: { existing, patch } as JSON, both program text without the fence. Output: { text }.
let input = "";
for await (const chunk of process.stdin) input += chunk;
const { existing, patch } = JSON.parse(input) as { existing: string; patch: string };
console.log(JSON.stringify({ text: mergeStatements(existing, patch) }));
