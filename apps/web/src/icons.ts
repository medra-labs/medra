import {
  BellRing, CalendarClock, Check, Clock, CloudRain, Eye, Footprints, LayoutGrid, MapPin, Moon, NotebookText, Repeat, Sun, Umbrella, UserPlus,
} from "@lucide/vue";
import type { Component } from "vue";
import type { Icon } from "@medra/contract";

export const icons: Record<Icon, Component> = {
  "cloud-rain": CloudRain,
  "calendar-clock": CalendarClock,
  moon: Moon,
  "bell-ring": BellRing,
  repeat: Repeat,
  "layout-grid": LayoutGrid,
  "user-plus": UserPlus,
  "notebook-text": NotebookText,
  eye: Eye,
  sun: Sun,
  "map-pin": MapPin,
  umbrella: Umbrella,
  footprints: Footprints,
  clock: Clock,
  check: Check,
};
