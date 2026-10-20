import { z } from "zod";
import { App, Page } from "./pieces.ts";
import { Icon } from "./icon.ts";

// A scenario is a scripted moment of someone's day. Each step is one page the agent
// could put in front of the person, with the reason it did. Nothing here runs a model.

export const Step = z.object({
  time: z.string().regex(/^\d{2}:\d{2}$/),
  caption: z.string().min(1),
  why: z.string().optional(),
  trace: z.array(z.string()).optional(),
  aurora: z.boolean().optional(),
  // Unread counts on the apps in the dock: the apps are still there, and Medra can point at them.
  badges: z.partialRecord(App, z.number().int().positive()).optional(),
  page: Page,
  // A page made when something is tapped. It rises over the page and closes back to the step it names.
  sheet: z.object({ close: z.number().int().nonnegative(), blocks: Page.shape.blocks.min(1) }).optional(),
});
export type Step = z.infer<typeof Step>;

export { Icon } from "./icon.ts";

export const Scenario = z.object({
  id: z.string().min(1),
  title: z.string().min(1),
  icon: Icon,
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
  const checkBlocks = (i: number, blocks: Page["blocks"]) => {
    const seen = new Set<string>();
    for (const p of pieces(blocks)) {
      if (p.id) {
        if (seen.has(p.id)) problems.push(`step ${i}: id "${p.id}" appears twice`);
        seen.add(p.id);
      }
      if (p.type === "table" && p.rows.some((r) => r.length !== p.columns.length)) problems.push(`step ${i}: a table row does not match its ${p.columns.length} columns`);
      if (p.type === "table" && p.kinds && p.kinds.length > p.columns.length) problems.push(`step ${i}: a table has more kinds than its ${p.columns.length} columns`);
      if (p.type === "table" && p.highlight !== undefined && p.highlight >= p.rows.length) problems.push(`step ${i}: a table highlights row ${p.highlight} of ${p.rows.length}`);
      if (p.type === "compare" && p.rows.some((r) => r.values.length !== p.columns.length)) problems.push(`step ${i}: a compare row does not match its ${p.columns.length} columns`);
      if (p.type === "compare" && p.verdict && p.verdict.length > 1 && p.verdict.length !== p.columns.length) problems.push(`step ${i}: a compare verdict is one line or one per column`);
      if (p.type === "line" && p.labels && p.labels.length !== 2) problems.push(`step ${i}: a line takes two labels, its start and its end`);
      if (p.type === "bars" && p.labels && p.labels.length !== p.values.length) problems.push(`step ${i}: bars has ${p.values.length} values and ${p.labels.length} labels`);
      if (p.type === "bars" && p.scores && p.scores.length !== p.values.length) problems.push(`step ${i}: bars has ${p.values.length} values and ${p.scores.length} scores`);
      if (p.type === "meter" && p.rows.some((r) => r.items.some((x) => x.value > r.max))) problems.push(`step ${i}: a meter value is above its max`);
      if ((p.type === "days" || p.type === "slots" || p.type === "map") && p.selected !== undefined) {
        const n = p.type === "map" ? p.pins.length : p.items.length;
        if (p.selected >= n) problems.push(`step ${i}: ${p.type} selects ${p.selected}, there are ${n}`);
      }
      const targets: (number | undefined)[] = [(p as { to?: number }).to];
      if (p.type === "profile") targets.push(p.back, ...(p.actions ?? []).map((a) => a.to));
      if (p.type === "chips" || p.type === "tabs") targets.push(...p.options.map((o) => o.to));
      if (p.type === "days" || p.type === "slots" || p.type === "carousel") targets.push(...p.items.map((o) => o.to));
      if (p.type === "map") targets.push(...p.pins.map((o) => o.to));
      for (const target of targets) {
        if (target !== undefined && target > last) problems.push(`step ${i}: a piece jumps to step ${target}, there are ${s.steps.length}`);
      }
    }
  };
  for (const t of s.tour) if (t > last) problems.push(`tour points to step ${t}, there are ${s.steps.length}`);
  s.steps.forEach((step, i) => {
    checkBlocks(i, step.page.blocks);
    if (step.sheet) {
      checkBlocks(i, step.sheet.blocks);
      if (step.sheet.close > last) problems.push(`step ${i}: the sheet closes to step ${step.sheet.close}, there are ${s.steps.length}`);
    }
  });
  return problems;
}
