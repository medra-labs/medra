import {
  BellRing, CalendarClock, Check, Clock, CloudRain, Eye, Footprints, LayoutGrid, MapPin, Moon, NotebookText, Plug, Repeat, Sun, Umbrella, SlidersHorizontal, UserPlus, Watch,
  Bot, Cpu, Zap, FileText, Lock, Monitor, Pause, Play, X, UserMinus, Undo2, Smartphone,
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
  plug: Plug,
  watch: Watch,
  sliders: SlidersHorizontal,
  "file-text": FileText,
  monitor: Monitor,
  lock: Lock,
  pause: Pause,
  play: Play,
  x: X,
  "user-minus": UserMinus,
  undo: Undo2,
  smartphone: Smartphone,
  bot: Bot,
  zap: Zap,
  cpu: Cpu,
};
