import { z } from "zod";
import { LUCIDE_ALIASES, LUCIDE_ICONS } from "./lucide.ts";

// Every icon of the Lucide release Medra draws (packages/contract/src/lucide.ts, written by scripts/lucide-index.py from
// the same release as the phone's drawings and the server's index), and the old names that still mean one.
const KNOWN = new Set<string>([...LUCIDE_ICONS, ...Object.keys(LUCIDE_ALIASES)]);

// Names the contract used before Lucide renamed them, which the clients still draw as the icon they meant.
const RENAMED: Readonly<Record<string, string>> = { sliders: "sliders-horizontal", "circle-help": "circle-question-mark" };

/** The name Lucide draws [name] under ("smile" is "face-slightly-smiling"), or undefined for a name it does not have. */
export function lucideName(name: string | undefined): string | undefined {
  if (!name) return undefined;
  const wanted = RENAMED[name] ?? name;
  if ((LUCIDE_ICONS as readonly string[]).includes(wanted)) return wanted;
  const alias = LUCIDE_ALIASES[wanted];
  return alias && (LUCIDE_ICONS as readonly string[]).includes(alias) ? alias : undefined;
}

export function isIcon(name: string): boolean {
  return KNOWN.has(name) || name in RENAMED;
}

export const Icon = z
  .string()
  .refine(isIcon, { message: "not a Lucide icon name (lucide.dev/icons)" })
  .describe("any Lucide icon name (lucide.dev/icons) that says what it is about, such as cloud-sun, snowflake or glass-water");
export type Icon = z.infer<typeof Icon>;

// Icons a row or a card cannot lead with (docs/DECISIONS.md, "Arrows on rows and the group after a choice"). `arrow-up` is
// the send glyph Medra draws on what asks the agent, so on a row it reads as a button that sends; `trending-up` says
// "rising" instead. Arrows stay allowed in figures and charts.
const NOT_LEADING = ["arrow-up"] as const;

// The icon that leads a row or a carousel card: any icon but the ones above.
export const LeadIcon = z
  .string()
  .refine((name) => isIcon(name) && !(NOT_LEADING as readonly string[]).includes(name), { message: "not a Lucide icon a row can lead with (not arrow-up)" })
  .describe("any Lucide icon name (lucide.dev/icons) but arrow-up, such as cloud-sun or dumbbell");
export type LeadIcon = z.infer<typeof LeadIcon>;

// What a client draws for an icon a row or a card leads with: the icon, or nothing when it is one a lead cannot take (an
// older screen written before the rule). Nothing is guessed: an up arrow may mean "send", "up" or "rising".
export function leadIcon<T extends string>(name: T | undefined): T | undefined {
  return name && !(NOT_LEADING as readonly string[]).includes(name) ? name : undefined;
}
