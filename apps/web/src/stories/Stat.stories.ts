import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw, radio } from "./story";

// A figure says little alone, so each story gives it a reference: a goal (a bullet bar), the previous period (the change and
// what it is compared with) or its history (a sparkline). The figures are a week as Medra would show it: sleep against 8 h,
// October's spending against its budget, steps over seven days, and a reading plan as a share of the whole.
type Stat = Extract<Piece, { type: "stat" }>;
const stat = (p: Omit<Stat, "type">): Stat => ({ type: "stat", ...p });
const group = (layout: "row" | "column", children: Piece[]): Piece => ({ type: "group", layout, children });

const sleep = stat({ label: "Sueño, media semanal", value: "6.9 h", delta: "−0.4 h", vs: "frente a la semana pasada", goal: 8, better: "more" });
const spending = stat({ label: "Gasto de octubre", value: "1.240 €", delta: "+90 €", vs: "frente a septiembre", goal: 1100, better: "less" });
const steps = stat({
  label: "Pasos al día",
  value: "9.100 pasos",
  delta: "+1.300",
  vs: "frente al lunes",
  values: [7800, 7400, 5800, 8100, 8900, 7600, 9100],
  better: "more",
  variant: "trend",
});
const weight = stat({ label: "Peso", value: "71,5 kg", delta: "−0,9 kg", vs: "en 7 días", values: [72.4, 72.3, 72.1, 71.9, 71.8, 71.6, 71.5], better: "less", variant: "trend" });
const reading = stat({ label: "Plan de lectura", value: "73 %", note: "11 de 15 capítulos", goal: 80, variant: "ring" });
const money = stat({ label: "Lo que compran 100 € en 20 años, al 3 %", value: "55 €", delta: "−45 €", vs: "frente a hoy", better: "more" });

// A story's args are merged over the default story's, so each one names every prop it leaves out.
const only = (p: Stat) => ({ note: undefined, delta: undefined, vs: undefined, goal: undefined, better: undefined, values: undefined, variant: undefined, ...p });

const meta = {
  title: "Pieces/Stat",
  args: { ...sleep },
  argTypes: {
    variant: radio(["plain", "bar", "ring", "trend"]),
    emphasis: radio(["ghost", "soft", "solid"]),
    size: radio(["sm", "md", "lg"]),
    better: radio(["more", "less"]),
    goal: { control: { type: "number", min: 1 } },
  },
  render: draw("stat"),
} satisfies Meta<Omit<Stat, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

/** A stat with a goal is a bullet bar: three muted bands (short, close, there), the measure, and a mark at the goal. */
export const Default: Story = {};
/** Less is better: the bands turn round, and a bar past the goal sits in the worse bands. */
export const Budget: Story = { args: only(spending) };
/** The week's history as a sparkline from zero; the last point takes the colour of the direction, read with better. */
export const Trend: Story = { args: only(steps) };
/** A history that would barely move from zero starts at its lowest, and the piece says so under it. */
export const TrendNotFromZero: Story = { args: only(weight) };
/** A ring only for a share of a whole: a value in % or a figure from 0 to 1, with the goal marked on it. */
export const Ring: Story = { args: only(reading) };
/** A ring asked for hours is not a share of a whole, so the piece draws the bar. */
export const RingFallsBackToBar: Story = { args: only({ ...sleep, variant: "ring" }) };
/** No goal and no history: the change and what it is compared with carry the meaning, coloured by better. */
export const ChangeOnly: Story = { args: only(money) };
/** Stats side by side take one look together: these two have goals, so both are bars. */
export const GroupOfBars: Story = { render: () => draw("group")({ layout: "row", children: [sleep, spending] }) };
/** One stat without a goal makes the whole group plain, so a bar never sits beside a bare figure. */
export const GroupFallsBackToPlain: Story = {
  render: () => draw("group")({ layout: "row", children: [sleep, stat({ label: "Siestas", value: "2", delta: "+1", vs: "frente a la semana pasada" })] }),
};
/** Sparklines in one unit share one scale, so the heights compare. */
export const SharedSparklineScale: Story = {
  render: () =>
    draw("group")({
      layout: "row",
      children: [
        stat({ label: "Tus pasos", value: "9.100 pasos", values: [7800, 7400, 5800, 8100, 8900, 7600, 9100], better: "more", variant: "trend" }),
        stat({ label: "Pasos de Lucía", value: "4.200 pasos", values: [5200, 4800, 5100, 3900, 4400, 4600, 4200], better: "more", variant: "trend" }),
      ],
    }),
};

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([sleep], [
    {
      title: "variant, each with the reference it needs",
      cells: [
        { label: "plain: a change and what it is compared with", pieces: [money] },
        { label: "bar: against a goal (more is better)", pieces: [sleep] },
        { label: "bar: against a budget (less is better)", pieces: [spending] },
        { label: "ring: a share of a whole, goal marked", pieces: [reading] },
        { label: "trend: from zero", pieces: [steps] },
        { label: "trend: not from zero, said under it", pieces: [weight] },
      ],
    },
    { title: "emphasis × size (bar)", axes: { emphasis: ["ghost", "soft", "solid"], size: ["sm", "md", "lg"] } },
    { title: "emphasis (trend)", axes: { emphasis: ["ghost", "soft", "solid"] }, pieces: [steps] },
    {
      title: "fallbacks: what a stat draws when it cannot draw what it was given",
      cells: [
        { label: "ring on hours → bar", pieces: [{ ...sleep, variant: "ring" }] },
        { label: "bar with no goal → plain", pieces: [{ ...money, variant: "bar" }] },
        { label: "trend with no history → plain", pieces: [{ ...money, variant: "trend" }] },
        { label: "default with a history, no goal → trend", pieces: [{ ...steps, variant: undefined }] },
      ],
    },
    {
      title: "stats together take one look",
      cells: [
        { label: "two goals → bars", pieces: [group("row", [sleep, spending])] },
        { label: "a goal beside a bare figure → plain", pieces: [group("row", [sleep, stat({ label: "Siestas", value: "2", delta: "+1", vs: "frente a la semana pasada" })])] },
        { label: "a bar beside a trend → plain", pieces: [group("row", [sleep, steps])] },
        {
          label: "trends in one unit → one scale",
          pieces: [
            group("row", [
              stat({ label: "Tus pasos", value: "9.100 pasos", values: [7800, 7400, 5800, 8100, 8900, 7600, 9100], better: "more", variant: "trend" }),
              stat({ label: "Pasos de Lucía", value: "4.200 pasos", values: [5200, 4800, 5100, 3900, 4400, 4600, 4200], better: "more", variant: "trend" }),
            ]),
          ],
        },
        { label: "three goals in a column → bars", pieces: [group("column", [sleep, spending, { ...sleep, label: "Sueño, fin de semana", value: "8.3 h", delta: "+0.6 h" }])] },
      ],
    },
  ]),
};
