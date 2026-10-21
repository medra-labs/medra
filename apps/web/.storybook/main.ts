import type { StorybookConfig } from "@storybook/vue3-vite";

// Set up as elastic-ui's Storybook is (packages/elastic-ui/.storybook), so the two catalogues behave alike.
const config: StorybookConfig = {
  stories: ["../src/**/*.stories.ts"],
  staticDirs: [
    // The demo's own photos, which the stories use where a real answer would have found a picture.
    "../public",
    // Medra's mark, for Storybook's own header and tab (manager.ts, manager-head.html).
    { from: "../../../assets", to: "/brand" },
  ],
  framework: {
    name: "@storybook/vue3-vite",
    options: { docgen: "vue-component-meta" },
  },
};

export default config;
