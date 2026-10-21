import type { Preview } from "@storybook/vue3-vite";
import { frame } from "../src/stories/story";
import "./preview.css";
import { setLang } from "../src/i18n";

// The stories are written in Spanish, so the words the pieces draw around a figure are too.
setLang("es");

// The same toolbar and decorators as elastic-ui's preview: a theme switch that sets data-theme on the page, anchored stories.
// Medra adds one more: the width a piece is drawn at, a phone's by default, because every piece lives on a phone.
const preview: Preview = {
  globalTypes: {
    theme: {
      description: "Color theme",
      toolbar: {
        icon: "mirror",
        items: [
          { value: "light", title: "Light" },
          { value: "dark", title: "Dark" },
        ],
        dynamicTitle: true,
      },
    },
    frame: {
      description: "Width the piece is drawn at",
      toolbar: {
        icon: "mobile",
        items: [
          { value: "phone", title: "Phone (360)" },
          { value: "wide", title: "Wide" },
        ],
        dynamicTitle: true,
      },
    },
  },
  initialGlobals: { theme: "dark", frame: "phone" },
  decorators: [
    frame,
    (story, context) => {
      document.documentElement.dataset.theme = context.globals.theme;
      return story();
    },
  ],
  parameters: {
    // Anchored at the top left, as on a page, rather than centred, as in elastic-ui.
    layout: "padded",
    backgrounds: { disable: true },
    controls: { sort: "none" },
    options: {
      storySort: { order: ["Pieces", ["Row", "Carousel", "Stat", "Metric", "Callout", "Table", "Compare"]] },
    },
  },
};

export default preview;
