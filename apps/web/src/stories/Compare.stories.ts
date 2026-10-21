import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw } from "./story";

// iPhone 15 or Pixel 8, from Medra's tests (docs/local/piezas/comparar.html). A comparison's options are per row (better,
// best) and per piece (verdict, fold), so its controls are those.
type Compare = Extract<Piece, { type: "compare" }>;

const phones: Omit<Compare, "type"> = {
  columns: ["iPhone 15", "Pixel 8"],
  rows: [
    { label: "Batería", values: ["3.349 mAh", "4.575 mAh"], better: "more" },
    { label: "Pantalla", values: ["60 Hz", "120 Hz"], better: "more" },
    { label: "Años de actualizaciones", values: ["6", "7"], better: "more" },
    { label: "Precio", values: ["800 €", "600 €"], better: "less" },
    { label: "Vídeo", values: ["El mejor en un móvil", "Correcto"], best: 0 },
    { label: "Fotos de noche", values: ["Buenas", "Las mejores"], best: 1 },
  ],
  verdict: ["grabas mucho vídeo o vives en Apple", "quieres batería, fotos de noche y gastar menos"],
};
const compare = (more: Partial<Compare> = {}): Compare => ({ type: "compare", ...phones, ...more });

const meta = {
  title: "Pieces/Compare",
  args: { ...phones },
  argTypes: {
    fold: { control: { type: "number", min: 1, max: 6 } },
    verdict: { control: "object" },
    rows: { control: "object" },
  },
  render: draw("compare"),
} satisfies Meta<Omit<Compare, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};
/** Only words: each row marks its winner with best. */
export const Words: Story = { args: { rows: phones.rows.slice(4), verdict: undefined } };
/** One verdict line instead of one per option. */
export const OneVerdict: Story = { args: { verdict: ["Si grabas mucho, el iPhone. En casi todo lo demás, el Pixel."] } };

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([], [
    {
      title: "rows and verdict",
      cells: [
        { label: "figures and words, verdict per option", pieces: [compare()] },
        { label: "fold: 3", pieces: [compare({ fold: 3 })] },
        { label: "words only, one verdict", pieces: [compare({ rows: phones.rows.slice(4), verdict: ["Si grabas mucho, el iPhone. En casi todo lo demás, el Pixel."] })] },
        { label: "figures only, no verdict", pieces: [compare({ rows: phones.rows.slice(0, 4), verdict: undefined })] },
      ],
    },
  ]),
};
