import { siGmail, siGooglecalendar, siGooglemaps, siMoodle, siTelegram, siWhatsapp } from "simple-icons";
import type { App } from "@medra/contract";

// The marks of apps the person already has, from simple-icons (CC0). They are drawn in one tone,
// so colour stays for outcomes.
export const logos: Record<App, { title: string; path: string }> = {
  whatsapp: siWhatsapp,
  gmail: siGmail,
  calendar: siGooglecalendar,
  maps: siGooglemaps,
  moodle: siMoodle,
  telegram: siTelegram,
};
