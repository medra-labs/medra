import { addons } from "storybook/manager-api";
import { create } from "storybook/theming";

// Medra's mark at the top of Storybook's sidebar.
addons.setConfig({
  theme: create({
    base: "light",
    brandTitle: "Medra pieces",
    brandImage: "/brand/logo.svg",
    brandTarget: "_self",
  }),
});
