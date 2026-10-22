import { z } from "zod";

// The actions of Medra's own that a screen can carry, besides OpenUI's (@ToAssistant, @OpenUrl, @Set, @Reset, @Run).
// Each is a name and its params in positional order; the library turns them into `@Name(...)` steps and the clients act
// on the event a tap sends with the same names (docs/DECISIONS.md, "Tapping opens a page").

// Opens a page about one thing over the conversation: a new screen written for it, with back. `title` names the thing
// ("Alfama"), `what` says what the page shows, with the thing's own details, and `context` carries the facts it needs (a
// name, a price, a date) so the page keeps the same figures as the screen it came from. It does not send a message:
// asking the agent something is @ToAssistant.
export const OpenParams = z.object({
  title: z.string().min(1),
  what: z.string().min(1),
  context: z.unknown().optional(),
});
export type OpenParams = z.infer<typeof OpenParams>;

export const Actions = {
  Open: OpenParams,
} as const;
export type ActionName = keyof typeof Actions;
