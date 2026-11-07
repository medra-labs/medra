import type { Piece } from "@medra/contract";

// The screen each library entry would show, composed from the same pieces the demo uses. The values are generic on purpose:
// the tile shows the shape of the screen, not somebody's data.
const week = ["M", "T", "W", "T", "F", "S", "S"];
const title = (text: string): Piece => ({ type: "heading", text });

export const screens: Record<string, Piece[]> = {
  "piece-image": [{ type: "photo", name: "glove1", find: "a photo", alt: "A photo of yours, placed on the home" }],
  "piece-clock": [{ type: "stat", label: "", value: "09:41" }],
  "piece-text": [title("Tuesday, slowly."), { type: "text", text: "Your own words on the home.", muted: true }],
  counter: [title("Read"), { type: "stat", label: "In a row", value: "12 days", delta: "+1", note: "best: 21" }, { type: "calendar", label: "This month", first: 2, today: 12, values: [1, 1, 0, 1, 1, 1, 0.5, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0] }, { type: "button", label: "Done today" }],
  checklist: [title("To buy"), { type: "checklist", items: [{ text: "Coffee" }, { text: "Bread" }, { text: "Batteries" }, { text: "Stamps" }], ticked: ["Coffee", "Stamps"] }, { type: "button", label: "Add", kind: "soft" }],
  countdown: [title("Trip"), { type: "ring", value: 0.7, label: "24", sub: "days to go" }, { type: "progress", label: "Planned", value: 0.4 }],
  hydration: [title("Water"), { type: "ring", value: 0.62, label: "5 / 8", sub: "glasses today" }, { type: "bars", label: "This week", values: [6, 8, 7, 5, 8, 4, 5], labels: week, highlight: 6 }, { type: "button", label: "+ 1 glass" }],
  weather: [{ type: "hero", icon: "cloud-rain", title: "Rain from 17:15", text: "Until 18:30.", scene: "rain" }, { type: "timeline", from: "16:00", to: "19:00", lanes: [{ label: "Rain", start: "17:15", end: "18:30", tone: "remote" }] }],
  meditation: [title("Breathe"), { type: "ring", value: 0.45, label: "4:30", sub: "of 10 min" }, { type: "button", label: "Start" }],
  mood: [title("How is today?"), { type: "scale", labels: ["Low", "So-so", "Good", "Great"] }, { type: "tags", options: ["Calm", "Tired", "Focused", "Social"], picked: ["Calm"] }],
  tracker: [title("Weight"), { type: "stat", label: "Now", value: "71.4 kg", delta: "-0.6", note: "this month" }, { type: "line", label: "Last 7 weeks", values: [73, 72.6, 72.4, 72, 71.9, 71.7, 71.4], labels: ["1 Oct", "7 Nov"], unit: " kg" }],
  workout: [title("Push day"), { type: "row", title: "Bench press", text: "4 × 8", meta: "60 kg" }, { type: "row", title: "Shoulder press", text: "3 × 10", meta: "30 kg" }, { type: "row", title: "Dips", text: "3 × 12", meta: "body" }],
  canvas: [title("Your own"), { type: "card", title: "Whatever it is", children: [{ type: "text", text: "A guide, a collection, a log. The screen is written for what it is." }] }, { type: "tags", options: ["Guide", "Log", "Collection"], picked: ["Guide"] }],
  live: [{ type: "hero", icon: "sparkles", title: "Made for today", text: "Fresh each time you open it.", scene: "night" }, { type: "row", title: "Your notes", text: "Read this morning", meta: "now" }],
  filled: [title("Morning"), { type: "row", title: "First", text: "Written by a routine", meta: "08:00" }, { type: "row", title: "Second", text: "Written by a routine", meta: "08:00" }],
};
