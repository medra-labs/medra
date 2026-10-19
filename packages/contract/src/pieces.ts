import { z } from "zod";
import { Icon } from "./icon.ts";

// The catalogue of pieces a client knows how to draw. A page is a tree of these.
// Photos and maps are named: the client keeps the files, so a scenario can play with no network.
// A picture from the web is an `image`, an https link. Where both are given `image` wins and `photo` is what shows
// while it loads or if it fails. A `find` is a short text naming the exact thing to see: the client asks the backend for
// a picture, so the model never writes a link. The order is image, then find, then photo.
// Colour appears only where it means something: ok, warn, danger, local or remote.

export const Tone = z.enum(["neutral", "ok", "warn", "danger", "local", "remote"]);
export type Tone = z.infer<typeof Tone>;

// Apps the person already has. Their mark shows where something comes from, in one tone.
export const App = z.enum(["whatsapp", "gmail", "calendar", "maps", "moodle", "telegram"]);
export type App = z.infer<typeof App>;

export type Piece =
  | { type: "text"; id?: string; text: string; muted?: boolean; center?: boolean }
  | { type: "heading"; id?: string; text: string; level?: 1 | 2; center?: boolean }
  | { type: "stat"; id?: string; label: string; value: string; note?: string; delta?: string }
  | { type: "badge"; id?: string; text: string; tone?: Tone }
  | { type: "button"; id?: string; label: string; to?: number; kind?: "solid" | "soft" }
  | { type: "progress"; id?: string; label: string; value: number }
  | { type: "row"; id?: string; title: string; text?: string; meta?: string; tone?: Tone; to?: number; app?: App; icon?: Icon; photo?: string; image?: string; find?: string }
  | { type: "callout"; id?: string; title: string; text?: string; tone?: Tone; app?: App }
  | { type: "choice"; id?: string; label: string; options: string[]; selected: number }
  | { type: "chat"; id?: string; messages: { from: "you" | "other"; name?: string; text: string; time?: string; draft?: boolean; agent?: boolean; icon?: Icon }[] }
  | { type: "hero"; id?: string; icon: Icon; title: string; text?: string; scene?: "rain" | "night" }
  | { type: "timeline"; id?: string; from: string; to: string; lanes: { label: string; start: string; end: string; tone?: Tone }[] }
  | { type: "bars"; id?: string; label?: string; values: number[]; labels?: string[]; highlight?: number; goal?: number; max?: number; unit?: string; scores?: number[] }
  | { type: "note"; id?: string; title: string; lines: { text: string; changed?: boolean }[] }
  | { type: "table"; id?: string; columns: string[]; rows: string[][]; caption?: string }
  | { type: "line"; id?: string; label?: string; values: number[]; labels?: string[]; unit?: string }
  | { type: "tabs"; id?: string; options: { label: string; to?: number; selected?: boolean }[]; selected?: number }
  | { type: "carousel"; id?: string; variant?: "poster" | "tiles" | "list" | "versus"; selected?: number; items: { title: string; text?: string; meta?: string; icon?: Icon; photo?: string; image?: string; find?: string; selected?: boolean; to?: number }[] }
  | { type: "checklist"; id?: string; items: { text: string; done?: boolean }[]; ticked?: string[] }
  | { type: "compare"; id?: string; columns: string[]; rows: { label: string; values: string[]; best?: number }[] }
  | {
      type: "form";
      id?: string;
      fields: (
        | { kind: "select"; label: string; value: string }
        | { kind: "text"; label: string; value: string }
        | { kind: "slider"; label: string; value: number; min: number; max: number; unit?: string }
        | { kind: "switch"; label: string; on: boolean }
      )[];
    }
  | { type: "ask"; id?: string; text: string; typing?: boolean }
  | { type: "chips"; id?: string; options: { label: string; to?: number; selected?: boolean }[]; selected?: number }
  | { type: "profile"; id?: string; name: string; role: string; icon?: Icon; back?: number; voice?: string; text?: string; tags?: string[]; facts?: { icon: Icon; text: string }[]; actions?: { icon: Icon; label: string; to?: number; primary?: boolean }[]; status?: "working" | "paused" | "idle"; small?: boolean }
  | { type: "route"; id?: string; hops: { label: string; detail: string; where: "local" | "remote" }[] }
  | { type: "photo"; id?: string; name?: string; image?: string; find?: string; alt?: string; ratio?: "wide" | "square" | "cover"; title?: string; sub?: string }
  | { type: "meter"; id?: string; rows: { label: string; max: number; items: { name: string; value: number; text: string; score?: number }[] }[] }
  | { type: "metric"; id?: string; label: string; value: string; unit?: string; note?: string; score?: number; values: number[]; labels?: string[]; scores?: number[]; max?: number; goal?: number; highlight?: number; low?: number }
  | { type: "search"; id?: string; text: string }
  | { type: "threads"; id?: string; items: { title: string; text: string; agent: string; icon: Icon; time: string; unread?: number; working?: boolean; to?: number }[] }
  | { type: "ring"; id?: string; value: number; label: string; sub?: string; score?: number }
  | { type: "scale"; id?: string; labels: string[] }
  | { type: "days"; id?: string; items: { label: string; day: string; free: number; to?: number }[]; selected?: number; max?: number }
  | { type: "slots"; id?: string; items: { label: string; taken?: boolean; to?: number }[]; selected?: number }
  | { type: "map"; id?: string; image: string; pins: { x: number; y: number; label: string; to?: number }[]; selected?: number; title?: string; sub?: string }
  | { type: "timer"; id?: string; lengths: number[]; label?: string; selected?: number; inhale?: number; hold?: number; exhale?: number; rest?: number; bell?: boolean }
  | { type: "fill"; id?: string; value: number; label: string; sub?: string; vessel?: "glass" | "bottle" | "ring" }
  | { type: "presets"; id?: string; options: { label: string; value: number }[]; selected?: number }
  | { type: "calendar"; id?: string; values: number[]; first: number; label?: string; weekdays?: string[]; today?: number; scores?: number[]; off?: number[] }
  | { type: "faces"; id?: string; options: { label: string; score: number }[]; selected?: number }
  | { type: "tags"; id?: string; options: string[]; picked?: string[] }
  | { type: "list"; id?: string; items: { title: string; text?: string; meta?: string; icon?: Icon }[]; empty?: string; undo?: string }
  | { type: "sets"; id?: string; exercises: { name: string; weight: number; reps: number; last?: string }[]; unit?: string; selected?: number; weight?: number; reps?: number; log?: string }
  | { type: "card"; id?: string; title?: string; app?: App; children: Piece[] }
  | { type: "group"; id?: string; layout?: "column" | "row"; children: Piece[] }
  | { type: "detail"; id?: string; children: Piece[]; selected?: number };

const id = z.string().min(1).optional();
const time = z.string().regex(/^\d{2}:\d{2}$/);
const to = z.number().int().nonnegative().optional();
// A picture from the web. Only https, so nothing travels in the clear and nothing like file: or data: gets in.
export const ImageUrl = z.url({ protocol: /^https$/ }).max(2048);
const image = ImageUrl.optional();
// What to look for: the exact, recognisable subject. Kept short; the backend cuts and cleans it again.
export const FIND_MAX = 120;
const find = z.string().min(1).max(FIND_MAX).optional();

export const Piece: z.ZodType<Piece> = z.lazy(() =>
  z.discriminatedUnion("type", [
    z.object({ type: z.literal("text"), id, text: z.string(), muted: z.boolean().optional(), center: z.boolean().optional() }),
    z.object({ type: z.literal("heading"), id, text: z.string(), level: z.union([z.literal(1), z.literal(2)]).optional(), center: z.boolean().optional() }),
    z.object({ type: z.literal("stat"), id, label: z.string(), value: z.string(), note: z.string().optional(), delta: z.string().optional() }),
    z.object({ type: z.literal("badge"), id, text: z.string(), tone: Tone.optional() }),
    z.object({ type: z.literal("button"), id, label: z.string(), to, kind: z.enum(["solid", "soft"]).optional() }),
    z.object({ type: z.literal("progress"), id, label: z.string(), value: z.number().min(0).max(1) }),
    z.object({ type: z.literal("row"), id, title: z.string(), text: z.string().optional(), meta: z.string().optional(), tone: Tone.optional(), to, app: App.optional(), icon: Icon.optional(), photo: z.string().optional(), image, find }),
    z.object({ type: z.literal("callout"), id, title: z.string(), text: z.string().optional(), tone: Tone.optional(), app: App.optional() }),
    z.object({ type: z.literal("choice"), id, label: z.string(), options: z.array(z.string()).min(2), selected: z.number().int().nonnegative() }),
    z.object({
      type: z.literal("chat"),
      id,
      messages: z
        .array(z.object({ from: z.enum(["you", "other"]), name: z.string().optional(), text: z.string(), time: z.string().optional(), draft: z.boolean().optional(), agent: z.boolean().optional(), icon: Icon.optional() }))
        .min(1),
    }),
    z.object({ type: z.literal("hero"), id, icon: Icon, title: z.string(), text: z.string().optional(), scene: z.enum(["rain", "night"]).optional() }),
    z.object({
      type: z.literal("timeline"),
      id,
      from: time,
      to: time,
      lanes: z.array(z.object({ label: z.string(), start: time, end: time, tone: Tone.optional() })).min(1),
    }),
    z.object({
      type: z.literal("bars"),
      id,
      label: z.string().optional(),
      values: z.array(z.number().min(0)).min(1),
      labels: z.array(z.string()).optional(),
      highlight: z.number().int().nonnegative().optional(),
      goal: z.number().positive().optional(),
      max: z.number().positive().optional(),
      unit: z.string().optional(),
      scores: z.array(z.number().min(0).max(1)).optional(),
    }),
    z.object({ type: z.literal("note"), id, title: z.string(), lines: z.array(z.object({ text: z.string(), changed: z.boolean().optional() })).min(1) }),
    z.object({ type: z.literal("table"), id, columns: z.array(z.string()).min(1), rows: z.array(z.array(z.string())), caption: z.string().optional() }),
    z.object({
      type: z.literal("line"),
      id,
      label: z.string().optional(),
      values: z.array(z.number()).min(2),
      labels: z.array(z.string()).optional(),
      unit: z.string().optional(),
    }),
    z.object({
      type: z.literal("tabs"),
      id,
      options: z.array(z.object({ label: z.string(), to, selected: z.boolean().optional() })).min(2),
      selected: to,
    }),
    z.object({
      type: z.literal("carousel"),
      id,
      variant: z.enum(["poster", "tiles", "list", "versus"]).optional(),
      items: z.array(z.object({ title: z.string(), text: z.string().optional(), meta: z.string().optional(), icon: Icon.optional(), photo: z.string().optional(), image, find, selected: z.boolean().optional(), to })).min(2),
      selected: to,
    }),
    z.object({ type: z.literal("checklist"), id, items: z.array(z.object({ text: z.string(), done: z.boolean().optional() })).min(1), ticked: z.array(z.string()).optional() }),
    z.object({
      type: z.literal("compare"),
      id,
      columns: z.array(z.string()).min(2).max(3),
      rows: z.array(z.object({ label: z.string(), values: z.array(z.string()), best: z.number().int().nonnegative().optional() })).min(1),
    }),
    z.object({
      type: z.literal("form"),
      id,
      fields: z
        .array(
          z.discriminatedUnion("kind", [
            z.object({ kind: z.literal("select"), label: z.string(), value: z.string() }),
            z.object({ kind: z.literal("text"), label: z.string(), value: z.string() }),
            z.object({ kind: z.literal("slider"), label: z.string(), value: z.number(), min: z.number(), max: z.number(), unit: z.string().optional() }),
            z.object({ kind: z.literal("switch"), label: z.string(), on: z.boolean() }),
          ]),
        )
        .min(1),
    }),
    z.object({ type: z.literal("ask"), id, text: z.string(), typing: z.boolean().optional() }),
    z.object({
      type: z.literal("chips"),
      id,
      options: z.array(z.object({ label: z.string(), to, selected: z.boolean().optional() })).min(2),
      selected: to,
    }),
    z.object({
      type: z.literal("profile"),
      id,
      name: z.string(),
      role: z.string(),
      icon: Icon.optional(),
      back: to,
      voice: z.string().optional(),
      text: z.string().optional(),
      tags: z.array(z.string()).optional(),
      facts: z.array(z.object({ icon: Icon, text: z.string() })).optional(),
      actions: z.array(z.object({ icon: Icon, label: z.string(), to, primary: z.boolean().optional() })).optional(),
      status: z.enum(["working", "paused", "idle"]).optional(),
      small: z.boolean().optional(),
    }),
    z.object({
      type: z.literal("route"),
      id,
      hops: z.array(z.object({ label: z.string(), detail: z.string(), where: z.enum(["local", "remote"]) })).min(1),
    }),
    z
      .object({ type: z.literal("photo"), id, name: z.string().min(1).optional(), image, find, alt: z.string().optional(), ratio: z.enum(["wide", "square", "cover"]).optional(), title: z.string().optional(), sub: z.string().optional() })
      .refine((p) => p.name !== undefined || p.image !== undefined || p.find !== undefined, { message: "A photo needs a name, an image or a find", path: ["name"] }),
    z.object({
      type: z.literal("meter"),
      id,
      rows: z
        .array(
          z.object({
            label: z.string(),
            max: z.number().positive(),
            items: z.array(z.object({ name: z.string(), value: z.number().min(0), text: z.string(), score: z.number().min(0).max(1).optional() })).min(1),
          }),
        )
        .min(1),
    }),
    z.object({
      type: z.literal("metric"),
      id,
      label: z.string(),
      value: z.string(),
      unit: z.string().optional(),
      note: z.string().optional(),
      score: z.number().min(0).max(1).optional(),
      values: z.array(z.number().min(0)).min(2),
      labels: z.array(z.string()).optional(),
      scores: z.array(z.number().min(0).max(1)).optional(),
      max: z.number().positive().optional(),
      goal: z.number().positive().optional(),
      highlight: z.number().int().nonnegative().optional(),
      low: z.number().int().nonnegative().optional(),
    }),
    z.object({ type: z.literal("search"), id, text: z.string() }),
    z.object({
      type: z.literal("threads"),
      id,
      items: z.array(z.object({ title: z.string(), text: z.string(), agent: z.string(), icon: Icon, time: z.string(), unread: z.number().int().positive().optional(), working: z.boolean().optional(), to })).min(1),
    }),
    z.object({ type: z.literal("ring"), id, value: z.number().min(0).max(1), label: z.string(), sub: z.string().optional(), score: z.number().min(0).max(1).optional() }),
    z.object({ type: z.literal("scale"), id, labels: z.array(z.string()).min(2).max(5) }),
    z.object({
      type: z.literal("days"),
      id,
      items: z.array(z.object({ label: z.string(), day: z.string(), free: z.number().int().nonnegative(), to })).min(2),
      selected: z.number().int().nonnegative().optional(),
      max: z.number().int().positive().optional(),
    }),
    z.object({
      type: z.literal("slots"),
      id,
      items: z.array(z.object({ label: z.string(), taken: z.boolean().optional(), to })).min(2),
      selected: z.number().int().nonnegative().optional(),
    }),
    z.object({
      type: z.literal("map"),
      id,
      image: z.string().min(1),
      pins: z.array(z.object({ x: z.number().min(0).max(100), y: z.number().min(0).max(100), label: z.string(), to })).min(1),
      selected: z.number().int().nonnegative().optional(),
      title: z.string().optional(),
      sub: z.string().optional(),
    }),
    z.object({
      type: z.literal("timer"),
      id,
      lengths: z.array(z.number().int().positive()).min(1).max(8),
      label: z.string().optional(),
      selected: z.number().int().nonnegative().optional(),
      inhale: z.number().min(0).max(60).optional(),
      hold: z.number().min(0).max(60).optional(),
      exhale: z.number().min(0).max(60).optional(),
      rest: z.number().min(0).max(60).optional(),
      bell: z.boolean().optional(),
    }),
    z.object({ type: z.literal("fill"), id, value: z.number().min(0).max(1), label: z.string(), sub: z.string().optional(), vessel: z.enum(["glass", "bottle", "ring"]).optional() }),
    z.object({
      type: z.literal("presets"),
      id,
      options: z.array(z.object({ label: z.string(), value: z.number() })).min(1).max(6),
      selected: z.number().int().nonnegative().optional(),
    }),
    z.object({
      type: z.literal("calendar"),
      id,
      values: z.array(z.number().min(0).max(1)).min(28).max(31),
      first: z.number().int().min(0).max(6),
      label: z.string().optional(),
      weekdays: z.array(z.string()).length(7).optional(),
      today: z.number().int().nonnegative().optional(),
      scores: z.array(z.number().min(0).max(1)).optional(),
      off: z.array(z.number().int().nonnegative()).optional(),
    }),
    z.object({
      type: z.literal("faces"),
      id,
      options: z.array(z.object({ label: z.string(), score: z.number().min(0).max(1) })).min(2).max(7),
      selected: z.number().int().nonnegative().optional(),
    }),
    z.object({ type: z.literal("tags"), id, options: z.array(z.string()).min(1), picked: z.array(z.string()).optional() }),
    z.object({
      type: z.literal("list"),
      id,
      items: z.array(z.object({ title: z.string(), text: z.string().optional(), meta: z.string().optional(), icon: Icon.optional() })),
      empty: z.string().optional(),
      undo: z.string().optional(),
    }),
    z.object({
      type: z.literal("sets"),
      id,
      exercises: z.array(z.object({ name: z.string(), weight: z.number().min(0), reps: z.number().int().nonnegative(), last: z.string().optional() })).min(1),
      unit: z.string().optional(),
      selected: z.number().int().nonnegative().optional(),
      weight: z.number().min(0).optional(),
      reps: z.number().int().nonnegative().optional(),
      log: z.string().optional(),
    }),
    z.object({ type: z.literal("card"), id, title: z.string().optional(), app: App.optional(), children: z.array(Piece) }),
    z.object({ type: z.literal("group"), id, layout: z.enum(["column", "row"]).optional(), children: z.array(Piece) }),
    z.object({ type: z.literal("detail"), id, children: z.array(Piece), selected: to }),
  ]),
);

export const Page = z.object({
  type: z.literal("page"),
  title: z.string().optional(),
  blocks: z.array(Piece),
});
export type Page = z.infer<typeof Page>;
