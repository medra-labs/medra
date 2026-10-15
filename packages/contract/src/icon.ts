import { z } from "zod";

export const Icon = z.enum([
  "cloud-rain", "calendar-clock", "moon", "bell-ring", "repeat", "layout-grid", "user-plus", "notebook-text", "eye",
  "sun", "map-pin", "umbrella", "footprints", "clock", "check", "plug", "watch", "sliders",
  "file-text", "monitor", "lock", "pause", "play", "x", "user-minus", "undo", "smartphone", "bot", "zap", "cpu",
]);
export type Icon = z.infer<typeof Icon>;
