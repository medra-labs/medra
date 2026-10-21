import type { Meta, StoryObj } from "@storybook/vue3-vite";
import type { Piece } from "@medra/contract";
import { allVariants, draw, drawEach, radio } from "./story";

// Rows from Medra's visual eval (docs/local/piezas/fila.html). The photos are the demo's own, standing in for what find returns.
type Row = Extract<Piece, { type: "row" }>;
const row = (p: Omit<Row, "type">): Row => ({ type: "row", ...p });

const headphones = [
  row({ title: "Cancela mucho para lo que cuesta", text: "De los mejores en su franja", icon: "check", tone: "ok" }),
  row({ title: "App con ecualizador y modo transparencia", text: "Se ajusta a tu oído", icon: "check", tone: "ok" }),
  row({ title: "Almohadillas justas", text: "Cansan en sesiones muy largas", icon: "x", tone: "warn" }),
];
const vigo = [
  row({ title: "A Pedra y Rúa das Ostras", text: "Ostras y Albariño de pie", meta: "Casco Vello", photo: "sushi", icon: "map-pin" }),
  row({ title: "O Berbés", text: "Marisco junto al puerto, mejor temprano", meta: "Puerto", photo: "room", icon: "map-pin" }),
];
const films = [
  row({ title: "Ex Machina", text: "Tensa, en una casa", meta: "1h 48", photo: "film0", icon: "clock" }),
  row({ title: "Arrival", text: "Piensas al salir", meta: "1h 56", photo: "film1", icon: "clock" }),
  row({ title: "Blade Runner 2049", text: "Pura atmósfera", meta: "2h 44", photo: "film2", icon: "clock" }),
  row({ title: "Interestelar", text: "Grande y emocional", meta: "2h 49", photo: "film3", icon: "clock" }),
];

const meta = {
  title: "Pieces/Row",
  args: { title: "Almohadillas justas", text: "Cansan en sesiones muy largas", icon: "x" },
  argTypes: {
    lead: radio(["picture", "icon", "figure"]),
    emphasis: radio(["ghost", "soft", "solid"]),
    size: radio(["sm", "md", "lg"]),
    tone: radio(["neutral", "ok", "warn", "danger", "local", "remote"]),
  },
  render: draw("row"),
} satisfies Meta<Omit<Row, "type">>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = { args: { tone: "warn" } };

/** Pros and cons: the tone shows on the row's mark, so what adds and what takes away reads before the words. */
export const ProsAndCons: Story = { render: drawEach(headphones) };

/** A place carries its picture. */
export const WithPicture: Story = { args: { lead: "picture" }, render: drawEach(vigo) };

/** Times to compare at a glance lead the row as a figure. */
export const LeadingFigure: Story = { args: { lead: "figure" }, render: drawEach(films) };

/** The one Medra would pick, in the fill tone: one per screen. */
export const Picked: Story = {
  render: drawEach([
    row({ title: "QCY H3", text: "Lo más barato que aísla bien", meta: "Diadema" }),
    row({ title: "CMF Buds Pro 2", text: "ANC sorprendente de pequeños", meta: "In-ear" }),
    row({ title: "Si tuviera que elegir uno", text: "Space One en diadema; CMF Buds Pro 2 si los quieres de bolsillo", icon: "sparkles", emphasis: "solid" }),
  ]),
};

export const TodasLasVariantes: Story = {
  name: "Todas las variantes",
  ...allVariants(films.slice(0, 2), [
    { title: "lead × emphasis", axes: { lead: ["picture", "icon", "figure"], emphasis: ["ghost", "soft", "solid"] } },
    { title: "tone", axes: { tone: ["neutral", "ok", "warn", "danger", "local", "remote"] }, pieces: headphones.slice(1, 3).map((r) => ({ ...r, tone: undefined })) },
    { title: "size", axes: { size: ["sm", "md", "lg"] } },
  ]),
};
