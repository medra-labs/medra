import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw, radio } from "./story";

// Carousels from Medra's visual eval and the prompt's examples (docs/local/piezas/carrusel.html). The photos are the demo's
// own, standing in for what each find returns.
type Carousel = Extract<Piece, { type: "carousel" }>;
type Item = Carousel["items"][number];

const films: Item[] = [
  { title: "Ex Machina", text: "Tensa, en una casa", meta: "1h 48", photo: "film0" },
  { title: "Arrival", text: "Piensas al salir", meta: "1h 56", photo: "film1" },
  { title: "Blade Runner 2049", text: "Pura atmósfera", meta: "2h 44", photo: "film2" },
  { title: "Interestelar", text: "Grande y emocional", meta: "2h 49", photo: "film3" },
];
const gloves: Item[] = [
  { title: "Everlast Elite 2", text: "12 oz", meta: "49 €", photo: "glove0" },
  { title: "Venum Challenger", text: "14 oz", photo: "glove1" },
  { title: "Guantes de saco", text: "10 oz", meta: "19 €", photo: "glove2" },
];
const porto: Item[] = [
  { title: "Livraria Lello", text: "Sube temprano o habrá cola", meta: "9:00", photo: "museum" },
  { title: "Torre dos Clérigos", text: "225 escalones, la mejor vista", photo: "coast" },
  { title: "Estação de São Bento", text: "Los azulejos del vestíbulo", photo: "cinema" },
];
const dinners: Item[] = [
  { title: "Huevo revuelto con tomate sobre arroz", text: "15 min · lo más rápido", meta: "1 persona", photo: "breakfast" },
  { title: "Arroz a la cubana", text: "Huevo frito, tomate y arroz blanco", photo: "sushi2" },
];
const measures: Item[] = [
  { title: "Recuperación", text: "Cada mañana", icon: "zap" },
  { title: "Esfuerzo", text: "Del día", icon: "footprints" },
  { title: "Sueño", text: "Y su calidad", icon: "moon" },
  { title: "Variabilidad", text: "Del pulso", icon: "watch" },
];
const carousel = (items: Item[], variant?: Carousel["variant"]): Carousel => ({ type: "carousel", items, variant });

const meta = {
  title: "Pieces/Carousel",
  args: { items: films, variant: "poster" },
  argTypes: {
    variant: radio(["poster", "tiles", "list", "versus", "lead", "steps"]),
    size: radio(["sm", "md", "lg"]),
    selected: { control: { type: "number", min: 0, max: 3 } },
  },
  render: draw("carousel"),
} satisfies Meta<Omit<Carousel, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Poster: Story = {};
/** What is picked carries a tick in the fill tone; the rest dim without going away. */
export const Picked: Story = { args: { selected: 1 } };
export const Tiles: Story = { args: { items: measures, variant: "tiles" } };
/** The first one in front, the others waiting below, for "which one do I get". */
export const Lead: Story = { args: { items: gloves, variant: "lead" } };
/** A route in order: each picture carries its number. */
export const Steps: Story = { args: { items: porto, variant: "steps" } };
export const List: Story = { args: { items: dinners, variant: "list" } };
export const Versus: Story = { args: { items: gloves.slice(0, 2), variant: "versus" } };

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([], [
    { title: "poster", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(films, "poster")] },
    { title: "tiles", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(measures, "tiles")] },
    { title: "lead", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(gloves, "lead")] },
    { title: "steps", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(porto, "steps")] },
    { title: "list", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(dinners, "list")] },
    { title: "versus", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(gloves.slice(0, 2), "versus")] },
    { title: "no variant (as before variants)", axes: { size: ["sm", "md", "lg"] }, pieces: [carousel(films)] },
  ]),
};
