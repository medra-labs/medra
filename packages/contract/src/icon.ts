import { z } from "zod";

export const Icon = z.enum([
  "cloud-rain", "calendar-clock", "moon", "bell-ring", "repeat", "layout-grid", "user-plus", "notebook-text", "eye",
  "sun", "map-pin", "umbrella", "footprints", "clock", "check", "plug", "watch", "sliders",
  "file-text", "monitor", "lock", "pause", "play", "x", "user-minus", "undo", "smartphone", "bot", "zap", "cpu",
  "message-circle", "circle-help", "users", "compass", "arrow-up", "sparkles",
  "mic", "image", "git-branch", "list-filter", "arrow-left", "hand-fist", "plane", "graduation-cap", "search",
  "droplet", "wind", "smile", "dumbbell", "flame", "glass-water", "trending-up",
]);
export type Icon = z.infer<typeof Icon>;

// Icons a row or a card cannot lead with (docs/DECISIONS.md, "Arrows on rows and the group after a choice"). `arrow-up` is
// the send glyph Medra draws on what asks the agent, so on a row it reads as a button that sends; `trending-up` says
// "rising" instead. Arrows stay allowed in figures and charts.
const NOT_LEADING = ["arrow-up"] as const;

// The icon that leads a row or a carousel card: any icon but the ones above.
export const LeadIcon = Icon.exclude(NOT_LEADING);
export type LeadIcon = z.infer<typeof LeadIcon>;

// What a client draws for an icon a row or a card leads with: the icon, or nothing when it is one a lead cannot take (an
// older screen written before the rule). Nothing is guessed: an up arrow may mean "send", "up" or "rising".
export function leadIcon<T extends string>(name: T | undefined): T | undefined {
  return name && !(NOT_LEADING as readonly string[]).includes(name) ? name : undefined;
}
