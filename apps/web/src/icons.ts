import { icons as all } from "@lucide/vue";
import type { Component } from "vue";
import { lucideName } from "@medra/contract";

const pascal = (name: string) => name.replace(/(^|-)([a-z0-9])/g, (_, __, c: string) => c.toUpperCase());

const lucide = all as unknown as Record<string, Component>;

/**
 * The component for any Lucide icon a piece names, as the phone draws it: an old name is the icon it still means, and a
 * name this build of Lucide does not have draws the grid, the same fallback as an app's icon.
 */
export function iconOf(name: string | undefined): Component {
  const found = lucideName(name);
  return (found && lucide[pascal(found)]) || (name && lucide[pascal(name)]) || lucide.LayoutGrid!;
}

/** `icons[name]` for the templates: any name, through [iconOf]. */
export const icons: Record<string, Component> = new Proxy({} as Record<string, Component>, { get: (_, name) => iconOf(String(name)) });
