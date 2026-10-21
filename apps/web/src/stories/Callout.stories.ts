import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw, drawEach, radio } from "./story";

// Callouts from Medra's visual eval (docs/local/piezas/aviso.html): changing a wheel, the trip to Lisbon, a strength plan.
type Callout = Extract<Piece, { type: "callout" }>;
const callout = (p: Omit<Callout, "type">): Callout => ({ type: "callout", ...p });

const wheel = callout({ title: "Lo primero", text: "Aparta el coche del tráfico, pon las luces de emergencia y el chaleco. Señaliza con el triángulo o la baliza V-16.", tone: "danger" });
const trip = callout({ title: "El transporte es lo que más se mueve", text: "70 € suele dar para bus o un vuelo barato desde España; desde más lejos el resto se aprieta.", tone: "warn" });
const lift = callout({ title: "Cómo subir", text: "Si sacas todas las reps de la última serie con buena técnica, sube 2,5 kg la próxima vez. Si no, repite el peso.", tone: "ok" });
const rain = callout({ title: "Mañana, 1 mm: lleva una chaqueta fina", tone: "neutral" });

const meta = {
  title: "Pieces/Callout",
  args: { title: wheel.title, text: wheel.text, tone: "danger" },
  argTypes: {
    variant: radio(["title", "quiet", "tinted"]),
    emphasis: radio(["ghost", "soft", "solid"]),
    size: radio(["sm", "md", "lg"]),
    tone: radio(["neutral", "ok", "warn", "danger", "local", "remote"]),
  },
  render: draw("callout"),
} satisfies Meta<Omit<Callout, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};
/** The tone lives only in the mark; the text stays in ink. */
export const Quiet: Story = { args: { tone: undefined }, render: drawEach([wheel, trip, lift]) };
/** The tone also tints the ground, for what is at stake. */
export const Tinted: Story = { args: { tone: undefined, variant: "tinted" }, render: drawEach([wheel, trip, lift]) };
/** Something small fits in one line with its mark. */
export const OneLine: Story = { args: { tone: undefined, size: "sm", variant: "quiet" }, render: drawEach([rain, { ...trip, text: undefined }]) };

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants([wheel, lift], [
    { title: "variant × emphasis", axes: { variant: ["title", "quiet", "tinted"], emphasis: ["ghost", "soft", "solid"] } },
    { title: "tone (quiet)", axes: { tone: ["neutral", "ok", "warn", "danger", "local", "remote"], variant: ["quiet"] }, pieces: [rain] },
    { title: "variant × size", axes: { variant: ["title", "quiet", "tinted"], size: ["sm", "md", "lg"] }, pieces: [trip] },
  ]),
};
