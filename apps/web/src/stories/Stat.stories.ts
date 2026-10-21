import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw, radio } from "./story";

// Figures from Medra's visual eval (docs/local/piezas/cifras.html): the week's sleep against a goal of 8 h, what 100 € buy
// after 20 years at 3 %, and the calories in a medium egg, apple and banana.
type Stat = Extract<Piece, { type: "stat" }>;
const stat = (p: Omit<Stat, "type">): Stat => ({ type: "stat", ...p });
const sleep = stat({ label: "Media semanal", value: "6.9 h", delta: "-1.1 h", goal: 8, better: "more" });

const meta = {
  title: "Pieces/Stat",
  args: { label: "Media semanal", value: "6.9 h", delta: "-1.1 h", note: "frente a la meta de 8 h", goal: 8, better: "more" },
  argTypes: {
    variant: radio(["plain", "bar", "ring"]),
    emphasis: radio(["ghost", "soft", "solid"]),
    size: radio(["sm", "md", "lg"]),
    better: radio(["more", "less"]),
    goal: { control: { type: "number", min: 1 } },
  },
  render: draw("stat"),
} satisfies Meta<Omit<Stat, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};
/** Against the goal: the piece draws the bar to it and colours it on the worse-to-better scale. */
export const Bar: Story = { args: { variant: "bar", delta: undefined, note: undefined } };
export const Ring: Story = { args: { variant: "ring", delta: undefined, note: undefined } };
/** The change with a direction: the model says whether more is better, and the piece colours only the change. */
export const ChangeTheWrongWay: Story = {
  args: { label: "Lo que compran 100 € en 20 años, al 3 %", value: "55 €", delta: "−45 €", note: "frente a hoy", goal: undefined, better: "more" },
};
/** Several figures, the one that matters in the fill tone. */
export const OneOfSeveral: Story = {
  render: () => ({
    ...draw("group")({
      layout: "row",
      children: [
        stat({ label: "Huevo", value: "70 kcal", emphasis: "soft", size: "sm" }),
        stat({ label: "Manzana", value: "72 kcal", emphasis: "soft", size: "sm" }),
        stat({ label: "Plátano", value: "95 kcal", emphasis: "solid", size: "sm" }),
      ],
    }),
  }),
};

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([sleep], [
    { title: "variant × emphasis", axes: { variant: ["plain", "bar", "ring"], emphasis: ["ghost", "soft", "solid"] } },
    { title: "variant × size", axes: { variant: ["plain", "bar", "ring"], size: ["sm", "md", "lg"] } },
    {
      title: "better: the change coloured by direction",
      axes: { better: ["more", "less"] },
      pieces: [stat({ label: "Lo que compran 100 € en 20 años, al 3 %", value: "55 €", delta: "−45 €", note: "frente a hoy" })],
    },
  ]),
};
