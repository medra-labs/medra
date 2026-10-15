import { z } from "zod";

export const Icon = z.enum([
  "cloud-rain", "calendar-clock", "moon", "bell-ring", "repeat", "layout-grid", "user-plus", "notebook-text", "eye",
  "sun", "map-pin", "umbrella", "footprints", "clock", "check", "plug", "watch", "sliders",
]);
export type Icon = z.infer<typeof Icon>;
