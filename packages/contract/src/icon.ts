import { z } from "zod";

export const Icon = z.enum([
  "cloud-rain", "calendar-clock", "moon", "bell-ring", "repeat", "layout-grid", "user-plus", "notebook-text", "eye",
  "sun", "map-pin", "umbrella", "footprints", "clock", "check", "plug", "watch", "sliders",
  "file-text", "monitor", "lock", "pause", "play", "x", "user-minus", "undo", "smartphone", "bot", "zap", "cpu",
  "message-circle", "circle-help", "users", "compass", "arrow-up", "sparkles",
  "mic", "image", "git-branch", "list-filter", "arrow-left", "hand-fist", "plane", "graduation-cap", "search",
  "droplet", "wind", "smile", "dumbbell", "flame", "glass-water",
]);
export type Icon = z.infer<typeof Icon>;
