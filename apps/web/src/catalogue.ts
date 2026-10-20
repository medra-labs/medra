import type { Piece } from "@medra/contract";

// One example of every piece in the contract, so the catalogue can be seen and so that adding a piece
// to the contract without an example here fails the type check.
export const examples: { [K in Piece["type"]]: Extract<Piece, { type: K }> } = {
  heading: { type: "heading", text: "Good morning" },
  text: { type: "text", text: "A line of plain text. It can be muted.", muted: true },
  stat: { type: "stat", label: "Average", value: "7.0 h", delta: "+0.3", note: "this month" },
  badge: { type: "badge", text: "Made from a template", tone: "ok" },
  button: { type: "button", label: "Book it" },
  progress: { type: "progress", label: "Reading notes", value: 0.6 },
  row: { type: "row", title: "Databases", text: "Room 4", meta: "11:30", app: "calendar" },
  callout: { type: "callout", title: "Due tomorrow at 23:59", text: "It is not in your calendar yet.", tone: "warn", app: "moodle" },
  choice: { type: "choice", label: "On its own", options: ["Ask first", "Act and tell me"], selected: 0 },
  chat: {
    type: "chat",
    messages: [
      { from: "other", name: "Marta", text: "Can we move the meeting?", time: "18:20" },
      { from: "you", text: "Thursday works for me.", draft: true },
    ],
  },
  route: {
    type: "route",
    hops: [
      { label: "Understand", detail: "Small model on the phone", where: "local" },
      { label: "Compare prices", detail: "Hosted model, no personal data", where: "remote" },
    ],
  },
  card: { type: "card", title: "Today", children: [{ type: "row", title: "Web design", meta: "09:00" }] },
  detail: {
    type: "detail",
    selected: 1,
    children: [
      { type: "text", text: "Everlast Elite 2: padded, 12 oz." },
      { type: "group", children: [{ type: "text", text: "Venum Challenger: holds the wrist, 14 oz." }, { type: "badge", text: "Good for starting", tone: "ok" }] },
      { type: "text", text: "Bag gloves: light." },
    ],
  },
  group: { type: "group", layout: "row", children: [{ type: "button", label: "Yes", to: 0 }, { type: "button", label: "Not now", kind: "soft", to: 0 }] },
  hero: { type: "hero", icon: "cloud-rain", title: "Rain from 17:15", text: "Until 18:30.", scene: "rain" },
  timeline: {
    type: "timeline",
    from: "16:00",
    to: "19:00",
    lanes: [
      { label: "Rain", start: "17:15", end: "18:30", tone: "remote" },
      { label: "Your walk", start: "17:05", end: "17:23", tone: "ok" },
    ],
  },
  bars: { type: "bars", label: "Study hours", values: [2, 3, 3, 4, 3, 0, 0], labels: ["M", "T", "W", "T", "F", "S", "S"], highlight: 4 },
  line: { type: "line", label: "Hours slept", values: [6.8, 7.1, 6.2, 5.9, 7.4, 7, 7.6], labels: ["1 Oct", "7 Oct"], unit: " h" },
  table: {
    type: "table",
    columns: ["Subject", "Hours", "Grade"],
    rows: [["Databases", "42 h", "7.5"], ["Web design", "30 h", "8.9"], ["Networks", "18 h", "6.1"]],
    kinds: ["text", "bar", "more"],
    highlight: 1,
  },
  tabs: { type: "tabs", options: [{ label: "Mon", selected: true }, { label: "Tue" }, { label: "Wed" }] },
  carousel: {
    type: "carousel",
    selected: 0,
    items: [
      { title: "Coastal walk", text: "2 h", meta: "free", icon: "footprints" },
      { title: "Museum", text: "Rain on Sunday", meta: "€8", icon: "umbrella" },
    ],
  },
  checklist: { type: "checklist", items: [{ text: "Joins: 20 questions", done: true }, { text: "Deploy the site" }, { text: "Send the link" }], ticked: ["Joins: 20 questions", "Send the link"] },
  compare: {
    type: "compare",
    columns: ["Air 13", "Pro 14"],
    rows: [
      { label: "Price", values: ["€1,090", "€1,250"], better: "less" },
      { label: "Battery", values: ["15 h", "18 h"], better: "more" },
      { label: "Screen", values: ["Bright enough", "Brighter, 120 Hz"], best: 1 },
    ],
    verdict: ["if it goes everywhere with you", "if you edit video"],
  },
  form: {
    type: "form",
    fields: [
      { kind: "select", label: "Day", value: "Thursday" },
      { kind: "slider", label: "Length", value: 60, min: 30, max: 120, unit: " min" },
      { kind: "switch", label: "Remind me", on: true },
    ],
  },
  ask: { type: "ask", text: "Move my study to the mornings" },
  chips: { type: "chips", options: [{ label: "Thu 16:00", selected: true }, { label: "Fri 10:00" }, { label: "Neither" }] },
  profile: {
    type: "profile",
    name: "Quizzer",
    role: "Study help",
    icon: "graduation-cap",
    status: "working",
    facts: [{ icon: "file-text", text: "Your notes" }, { icon: "lock", text: "Stays here" }],
    actions: [{ icon: "user-plus", label: "Hire", primary: true }, { icon: "x", label: "Not now" }],
  },
  photo: { type: "photo", name: "glove1", find: "Everlast Elite 2 12 oz boxing gloves", alt: "A picture the app finds from the find text; the demo has no backend, so the named photo shows" },
  meter: {
    type: "meter",
    rows: [
      { label: "Battery", max: 20, items: [{ name: "Air 13", value: 15, text: "15 h", score: 0.55 }, { name: "Pro 14", value: 18, text: "18 h", score: 1 }] },
      { label: "Weight", max: 2.2, items: [{ name: "Air 13", value: 1.24, text: "1.24 kg", score: 1 }, { name: "Pro 14", value: 1.55, text: "1.55 kg", score: 0.55 }] },
    ],
  },
  metric: { type: "metric", label: "Last 7 nights", value: "6.9", unit: "h", note: "1.1 h under your goal", score: 0.58, values: [6.8, 7.1, 6.2, 5.9, 7.4, 7, 7.8], labels: ["M", "T", "W", "T", "F", "S", "S"], scores: [0.52, 0.64, 0.28, 0.16, 0.76, 0.6, 0.92], max: 9, goal: 8, highlight: 6, low: 3 },
  search: { type: "search", text: "Search conversations" },
  threads: { type: "threads", items: [{ title: "Exam week", text: "Moved two blocks", agent: "Planner", icon: "calendar-clock", time: "09:40", unread: 2 }, { title: "Reading notes", text: "Writing questions…", agent: "Quizzer", icon: "graduation-cap", time: "now", working: true }] },
  ring: { type: "ring", value: 0.86, label: "6.9 h", sub: "of 8 h a night", score: 0.58 },
  scale: { type: "scale", labels: ["5.5 h or less", "6.5", "7.5", "8 h or more"] },
  days: {
    type: "days",
    items: [{ label: "Mon", day: "13", free: 0 }, { label: "Tue", day: "14", free: 6 }, { label: "Wed", day: "15", free: 4 }, { label: "Thu", day: "16", free: 6 }, { label: "Fri", day: "17", free: 2 }],
    selected: 3,
  },
  slots: { type: "slots", items: [{ label: "16:00" }, { label: "16:45", taken: true }, { label: "17:30" }, { label: "18:15" }], selected: 2 },
  map: { type: "map", image: "porto", pins: [{ x: 52, y: 84, label: "Miyake" }, { x: 75, y: 19, label: "Nori Bar" }, { x: 23, y: 47, label: "Hana" }], selected: 0 },
  calendar: {
    type: "calendar",
    label: "October",
    first: 2,
    today: 18,
    values: [1, 1, 0, 1, 1, 1, 0.5, 0, 0, 1, 1, 1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
    off: [3, 4, 10, 11],
  },
  tags: { type: "tags", options: ["Work", "Sport", "Friends", "Reading"], picked: ["Sport"] },
  shortcut: { type: "shortcut", app: "Water", text: "Three glasses so far today" },
  sandbox: {
    type: "sandbox",
    title: "A breathing circle drawn as a free-form part",
    height: 220,
    html: '<style>.c{width:150px;height:150px;margin:24px auto;border-radius:50%;background:radial-gradient(circle,color-mix(in srgb,var(--data) 55%,var(--raised)),transparent);animation:b 10s var(--ease) infinite}@keyframes b{0%,100%{transform:scale(.6)}40%{transform:scale(1)}}.t{text-align:center;color:var(--fg2);font-size:var(--t14)}</style><div class="c"></div><p class="t">Free-form part: HTML, CSS and JS in a sandbox</p>',
  },
  note: { type: "note", title: "Memory / study.md", lines: [{ text: "# Study" }, { text: "- Studies in the morning", changed: true }] },
};
