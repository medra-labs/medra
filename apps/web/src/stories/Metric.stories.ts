import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw, radio } from "./story";

// The week's sleep from Medra's visual eval (docs/local/piezas/cifras.html): 6.5, 7.2, 7, 6.1 and 7.8 h against a goal of 8.
type Metric = Extract<Piece, { type: "metric" }>;
const values = [6.5, 7.2, 7, 6.1, 7.8];
const sleep: Metric = {
  type: "metric",
  label: "Sueño esta semana",
  value: "6.9",
  unit: "h",
  note: "Media, meta 8 h",
  score: 0.6,
  values,
  labels: ["Lun", "Mar", "Mié", "Jue", "Vie"],
  scores: values.map((v) => Math.max(0, Math.min(1, (v - 5.5) / 2.5))),
  max: 9,
  goal: 8,
  low: 3,
};

const stepValues = [7800, 7400, 5800, 8100, 8900, 7600, 9100];
const steps: Metric = {
  type: "metric",
  label: "Pasos esta semana",
  value: "7.814",
  unit: "pasos",
  note: "Media, meta 8.000",
  score: 0.9,
  values: stepValues,
  labels: ["L", "M", "X", "J", "V", "S", "D"],
  scores: stepValues.map((v) => Math.max(0, Math.min(1, v / 8000))),
  goal: 8000,
  highlight: 6,
  low: 2,
};

const meta = {
  title: "Pieces/Metric",
  args: { ...sleep },
  argTypes: {
    variant: radio(["bars", "line"]),
    emphasis: radio(["ghost", "soft", "solid"]),
    size: radio(["sm", "md", "lg"]),
  },
  render: draw("metric"),
} satisfies Meta<Omit<Metric, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};
/** The history as one thin line in the data hue, the goal marked, and only the points that matter on the scale. A week of
 * sleep would barely move from zero, so the line starts lower and says where under it. */
export const Line: Story = { args: { variant: "line" } };
/** Steps over a week: a line that moves enough starts at zero, so it says nothing more. */
export const LineFromZero: Story = { args: { ...steps, variant: "line" } };
/** The same week as bars, which always start at zero. */
export const Steps: Story = { args: { ...steps } };

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([sleep], [
    { title: "variant × emphasis", axes: { variant: ["bars", "line"], emphasis: ["ghost", "soft", "solid"] } },
    { title: "variant × size", axes: { variant: ["bars", "line"], size: ["sm", "md", "lg"] } },
    { title: "variant (steps: the line starts at zero)", axes: { variant: ["bars", "line"] }, pieces: [steps] },
  ]),
};
