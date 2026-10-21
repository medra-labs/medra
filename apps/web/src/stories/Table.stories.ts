import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw } from "./story";

// The two tables from Medra's tests (docs/local/piezas/tabla.html): the planets (figures) and "ser y estar" (words).
// A table's options are per column (kinds) and per table (highlight, cards, fold), so its controls are those.
type Table = Extract<Piece, { type: "table" }>;

const planets: Omit<Table, "type"> = {
  caption: "Diámetro y lo que tarda la luz del Sol",
  columns: ["Planeta", "Diámetro", "Luz del Sol"],
  rows: [
    ["Mercurio", "4.879 km", "3,2 min"],
    ["Venus", "12.104 km", "6 min"],
    ["Tierra", "12.742 km", "8,3 min"],
    ["Marte", "6.779 km", "12,7 min"],
    ["Júpiter", "139.820 km", "43,3 min"],
    ["Saturno", "116.460 km", "79,7 min"],
    ["Urano", "50.724 km", "159,6 min"],
    ["Neptuno", "49.244 km", "249,9 min"],
  ],
};
// A scale only where there is a better and a worse: spending against each category's budget.
const spending: Omit<Table, "type"> = {
  caption: "Gasto de octubre por categoría",
  columns: ["Categoría", "Gastado", "Del presupuesto"],
  rows: [
    ["Comida", "312 €", "78 %"],
    ["Transporte", "64 €", "53 %"],
    ["Ocio", "145 €", "121 %"],
    ["Gimnasio", "35 €", "100 %"],
    ["Ropa", "90 €", "150 %"],
  ],
};
const serEstar: Omit<Table, "type"> = {
  caption: "Cambian de significado",
  columns: ["Adjetivo", "Con ser", "Con estar"],
  rows: [
    ["listo", "inteligente", "preparado"],
    ["vivo", "astuto", "con vida"],
    ["aburrido", "pesado, soso", "cansado del plan"],
    ["verde", "de color verde", "sin madurar"],
  ],
};
const table = (t: Omit<Table, "type">, more: Partial<Table> = {}): Table => ({ type: "table", ...t, ...more });

const meta = {
  title: "Pieces/Table",
  args: { ...spending, kinds: ["text", "bar", "less"], highlight: undefined },
  argTypes: {
    kinds: { control: "object" },
    highlight: { control: { type: "number", min: 0, max: 7 } },
    cards: { control: "boolean" },
    fold: { control: { type: "number", min: 1, max: 8 } },
  },
  render: draw("table"),
} satisfies Meta<Omit<Table, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};
/** An old call: no kinds, so a column of figures reads as numbers and the rest as text. */
export const Plain: Story = { args: { kinds: undefined, highlight: undefined } };
/** A column of amounts as bars in the one data hue. */
export const Bars: Story = { args: { columns: ["Planeta", "Diámetro"], rows: planets.rows.map((r) => r.slice(0, 2)), kinds: ["text", "bar"], highlight: undefined } };
/** Three text columns that would not fit become cards. */
export const Cards: Story = { args: { ...serEstar, kinds: undefined, highlight: undefined } };
export const Folded: Story = { args: { fold: 4 } };

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([], [
    {
      title: "column kinds",
      cells: [
        { label: "kinds: none (read from the cells)", pieces: [table(planets)] },
        { label: "kinds: text, bar", pieces: [table(planets, { columns: ["Planeta", "Diámetro"], rows: planets.rows.map((r) => r.slice(0, 2)), kinds: ["text", "bar"] })] },
        { label: "kinds: text, bar, less (spending against budget)", pieces: [table(spending, { kinds: ["text", "bar", "less"] })] },
      ],
    },
    {
      title: "per table",
      cells: [
        { label: "highlight: 2", pieces: [table(planets, { highlight: 2 })] },
        { label: "fold: 4", pieces: [table(planets, { fold: 4 })] },
        { label: "cards: true", pieces: [table(planets, { cards: true, fold: 3 })] },
      ],
    },
    {
      title: "words",
      cells: [
        { label: "cards: default (three text columns)", pieces: [table(serEstar)] },
        { label: "cards: false", pieces: [table(serEstar, { cards: false })] },
      ],
    },
  ]),
};
