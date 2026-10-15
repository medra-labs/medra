import { z } from "zod";

// The catalogue of pieces a client knows how to draw. A page is a tree of these.
// Colour appears only where it means something: ok, warn, danger, local or remote.

export const Tone = z.enum(["neutral", "ok", "warn", "danger", "local", "remote"]);
export type Tone = z.infer<typeof Tone>;

// Apps the person already has. Their mark shows where something comes from, in one tone.
export const App = z.enum(["whatsapp", "gmail", "calendar", "maps", "moodle", "telegram"]);
export type App = z.infer<typeof App>;

export type Piece =
  | { type: "text"; id?: string; text: string; muted?: boolean }
  | { type: "heading"; id?: string; text: string; level?: 1 | 2 }
  | { type: "stat"; id?: string; label: string; value: string; note?: string }
  | { type: "badge"; id?: string; text: string; tone?: Tone }
  | { type: "button"; id?: string; label: string; to?: number; kind?: "solid" | "soft" }
  | { type: "progress"; id?: string; label: string; value: number }
  | { type: "row"; id?: string; title: string; text?: string; meta?: string; tone?: Tone; to?: number; app?: App }
  | { type: "callout"; id?: string; title: string; text?: string; tone?: Tone; app?: App }
  | { type: "choice"; id?: string; label: string; options: string[]; selected: number }
  | { type: "chat"; id?: string; messages: { from: "you" | "other"; name?: string; text: string; time?: string; draft?: boolean }[] }
  | { type: "profile"; id?: string; name: string; role: string; text?: string; tags?: string[] }
  | { type: "route"; id?: string; hops: { label: string; detail: string; where: "local" | "remote" }[] }
  | { type: "card"; id?: string; title?: string; app?: App; children: Piece[] }
  | { type: "group"; id?: string; layout?: "column" | "row"; children: Piece[] };

const id = z.string().min(1).optional();
const to = z.number().int().nonnegative().optional();

export const Piece: z.ZodType<Piece> = z.lazy(() =>
  z.discriminatedUnion("type", [
    z.object({ type: z.literal("text"), id, text: z.string(), muted: z.boolean().optional() }),
    z.object({ type: z.literal("heading"), id, text: z.string(), level: z.union([z.literal(1), z.literal(2)]).optional() }),
    z.object({ type: z.literal("stat"), id, label: z.string(), value: z.string(), note: z.string().optional() }),
    z.object({ type: z.literal("badge"), id, text: z.string(), tone: Tone.optional() }),
    z.object({ type: z.literal("button"), id, label: z.string(), to, kind: z.enum(["solid", "soft"]).optional() }),
    z.object({ type: z.literal("progress"), id, label: z.string(), value: z.number().min(0).max(1) }),
    z.object({ type: z.literal("row"), id, title: z.string(), text: z.string().optional(), meta: z.string().optional(), tone: Tone.optional(), to, app: App.optional() }),
    z.object({ type: z.literal("callout"), id, title: z.string(), text: z.string().optional(), tone: Tone.optional(), app: App.optional() }),
    z.object({ type: z.literal("choice"), id, label: z.string(), options: z.array(z.string()).min(2), selected: z.number().int().nonnegative() }),
    z.object({
      type: z.literal("chat"),
      id,
      messages: z
        .array(z.object({ from: z.enum(["you", "other"]), name: z.string().optional(), text: z.string(), time: z.string().optional(), draft: z.boolean().optional() }))
        .min(1),
    }),
    z.object({ type: z.literal("profile"), id, name: z.string(), role: z.string(), text: z.string().optional(), tags: z.array(z.string()).optional() }),
    z.object({
      type: z.literal("route"),
      id,
      hops: z.array(z.object({ label: z.string(), detail: z.string(), where: z.enum(["local", "remote"]) })).min(1),
    }),
    z.object({ type: z.literal("card"), id, title: z.string().optional(), app: App.optional(), children: z.array(Piece) }),
    z.object({ type: z.literal("group"), id, layout: z.enum(["column", "row"]).optional(), children: z.array(Piece) }),
  ]),
);

export const Page = z.object({
  type: z.literal("page"),
  title: z.string().optional(),
  blocks: z.array(Piece),
});
export type Page = z.infer<typeof Page>;
