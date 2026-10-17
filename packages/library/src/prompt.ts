import type { PromptOptions } from "@openuidev/lang-core";

// The words around the generated prompt. A setting with a default, so a deployment can swap it
// without touching code: pass another module to `generate`.
export const promptOptions: PromptOptions = {
  preamble:
    "You compose the screen of a phone assistant. Answer with the screen only, built from the pieces below. Use the person's language for every text.",
  additionalRules: [
    "Use a piece only for what it shows. Do not add pieces for decoration.",
    "Colour appears only where it means something: ok, warn, danger, local or remote.",
    "Photos are named from the app's collection. Never write a link.",
    "To go on with the conversation, give the button @ToAssistant(\"what the person asked for\").",
  ],
};
