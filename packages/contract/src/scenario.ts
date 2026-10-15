import { z } from "zod";
import { App, Page } from "./pieces.ts";
import { Icon } from "./icon.ts";

// A scenario is a scripted moment of someone's day. Each step is one page the agent
// could put in front of the person, with the reason it did. Nothing here runs a model.

// The feel of the screen. Colour is for things that mean something: weather and the night.
export const Mood = z.enum(["day", "rain", "night"]);
export type Mood = z.infer<typeof Mood>;

export const Step = z.object({
  mood: Mood.optional(),
  time: z.string().regex(/^\d{2}:\d{2}$/),
  caption: z.string().min(1),
  why: z.string().optional(),
  trace: z.array(z.string()).optional(),
  aurora: z.boolean().optional(),
  // Unread counts on the apps in the dock: the apps are still there, and Medra can point at them.
  badges: z.partialRecord(App, z.number().int().positive()).optional(),
  page: Page,
});
export type Step = z.infer<typeof Step>;

export { Icon } from "./icon.ts";

export const Scenario = z.object({
  id: z.string().min(1),
  title: z.string().min(1),
  icon: Icon,
  mood: Mood.default("day"),
  summary: z.string().min(1),
  // The path the autoplay follows. Steps outside it are branches reached by tapping.
  tour: z.array(z.number().int().nonnegative()).min(1),
  steps: z.array(Step).min(1),
});
export type Scenario = z.infer<typeof Scenario>;

function* pieces(list: Page["blocks"]): Generator<Page["blocks"][number]> {
  for (const p of list) {
    yield p;
    if (p.type === "card" || p.type === "group") yield* pieces(p.children);
  }
}

/** Problems a schema alone cannot see: jumps out of range, repeated ids on one page. */
export function checkScenario(s: Scenario): string[] {
  const problems: string[] = [];
  const last = s.steps.length - 1;
  for (const t of s.tour) if (t > last) problems.push(`tour points to step ${t}, there are ${s.steps.length}`);
  s.steps.forEach((step, i) => {
    const seen = new Set<string>();
    for (const p of pieces(step.page.blocks)) {
      if (p.id) {
        if (seen.has(p.id)) problems.push(`step ${i}: id "${p.id}" appears twice`);
        seen.add(p.id);
      }
      if (p.type === "bars" && p.labels && p.labels.length !== p.values.length) problems.push(`step ${i}: bars has ${p.values.length} values and ${p.labels.length} labels`);
      const target = (p as { to?: number }).to;
      if (target !== undefined && target > last) problems.push(`step ${i}: a piece jumps to step ${target}, there are ${s.steps.length}`);
    }
  });
  return problems;
}
