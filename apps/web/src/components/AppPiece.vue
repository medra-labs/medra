<script setup lang="ts">
import type { Piece } from "@medra/contract";
import { computed, onUnmounted, ref } from "vue";
import { Minus, Pause, Play, Plus, RotateCcw, Undo2 } from "@lucide/vue";
import { icons } from "../icons";

// The pieces the apps are made of: a vessel that fills, quick adds, a session timer that breathes, a month of days,
// faces, tags, a list with an undo and a set logger. The demo has no backend, so a tap changes the piece where it is.
type AppPieceType = Extract<Piece, { type: "timer" | "fill" | "presets" | "calendar" | "faces" | "tags" | "list" | "sets" }>;
const props = defineProps<{ piece: AppPieceType }>();
const p = computed(() => props.piece);

function scaleColor(t: number) {
  const x = Math.max(0, Math.min(1, t)) * 3;
  const i = Math.min(2, Math.floor(x));
  return `color-mix(in oklab, var(--s${i + 1}) ${Math.round((1 - (x - i)) * 100)}%, var(--s${i + 2}))`;
}

// --- picks ---
const picked = ref<number | null>(null);
const pickedOf = (selected?: number) => picked.value ?? selected ?? -1;
const tagsOn = ref<Set<string> | null>(null);
const tagSet = computed(() => tagsOn.value ?? new Set(p.value.type === "tags" ? (p.value.picked ?? []) : []));
function toggleTag(t: string) {
  const next = new Set(tagSet.value);
  if (next.has(t)) next.delete(t);
  else next.add(t);
  tagsOn.value = next;
}

// --- fill ---
const added = ref(0);

// --- timer ---
const elapsed = ref(0);
const running = ref(false);
let started = 0;
let banked = 0;
let frame = 0;
const length = computed(() => (p.value.type === "timer" ? p.value.lengths[Math.max(0, Math.min(p.value.lengths.length - 1, pickedOf(p.value.selected) < 0 ? 0 : pickedOf(p.value.selected)))]! : 0));
function tick() {
  elapsed.value = Math.min(length.value, banked + (performance.now() - started) / 1000);
  if (elapsed.value >= length.value) {
    running.value = false;
    banked = length.value;
    return;
  }
  frame = requestAnimationFrame(tick);
}
function startPause() {
  if (running.value) {
    banked = elapsed.value;
    running.value = false;
    cancelAnimationFrame(frame);
    return;
  }
  if (elapsed.value >= length.value) banked = 0;
  started = performance.now();
  running.value = true;
  frame = requestAnimationFrame(tick);
}
function reset() {
  cancelAnimationFrame(frame);
  running.value = false;
  banked = 0;
  elapsed.value = 0;
}
onUnmounted(() => cancelAnimationFrame(frame));
const reduced = typeof window !== "undefined" && window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
const breath = computed(() => {
  if (p.value.type !== "timer") return null;
  const parts = ([["Breathe in", p.value.inhale ?? 0], ["Hold", p.value.hold ?? 0], ["Breathe out", p.value.exhale ?? 0], ["Rest", p.value.rest ?? 0]] as [string, number][]).filter(([, s]) => s > 0);
  if (!(p.value.inhale ?? 0) && !(p.value.exhale ?? 0)) return null;
  const cycle = parts.reduce((a, [, s]) => a + s, 0);
  let t = elapsed.value % cycle;
  for (const [word, s] of parts) {
    if (t < s) {
      const e = (1 - Math.cos((Math.PI * t) / s)) / 2;
      const scale = word === "Breathe in" ? 0.55 + 0.45 * e : word === "Breathe out" ? 1 - 0.45 * e : word === "Hold" ? 1 : 0.55;
      return { word, scale };
    }
    t -= s;
  }
  return null;
});
const clock = (s: number) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`;
const lengthLabel = (s: number) => (s < 60 ? `${s} s` : `${Math.round(s / 60)} min`);

// --- calendar ---
const cells = computed(() => {
  if (p.value.type !== "calendar") return [];
  return [...Array(p.value.first).fill(-1), ...p.value.values.map((_, i) => i)];
});

// --- sets ---
const weight = ref<number | null>(null);
const reps = ref<number | null>(null);
const exercise = computed(() => (p.value.type === "sets" ? p.value.exercises[Math.max(0, pickedOf(p.value.selected))] ?? p.value.exercises[0]! : null));
const shownWeight = computed(() => weight.value ?? (p.value.type === "sets" ? p.value.weight : undefined) ?? exercise.value?.weight ?? 0);
const shownReps = computed(() => reps.value ?? (p.value.type === "sets" ? p.value.reps : undefined) ?? exercise.value?.reps ?? 0);
function pickExercise(i: number) {
  picked.value = i;
  weight.value = null;
  reps.value = null;
  if (p.value.type === "sets") {
    weight.value = p.value.exercises[i]!.weight;
    reps.value = p.value.exercises[i]!.reps;
  }
}
</script>

<template>
  <div v-if="p.type === 'fill'" class="fill" :class="p.vessel ?? 'glass'" role="img" :aria-label="[p.label, p.sub].filter(Boolean).join(', ')" @click="added = Math.min(1, added + 0.1)">
    <div class="vessel">
      <svg v-if="p.vessel === 'ring'" viewBox="0 0 120 120" aria-hidden="true">
        <circle cx="60" cy="60" r="50" class="ftrack" />
        <circle cx="60" cy="60" r="50" class="fring" :stroke-dasharray="`${2 * Math.PI * 50 * Math.min(1, p.value + added)} 400`" transform="rotate(-90 60 60)" />
      </svg>
      <i v-else class="water" :style="{ transform: `translateY(${(1 - Math.min(1, p.value + added)) * 100}%)` }" />
      <b>{{ p.label }}</b>
    </div>
    <span v-if="p.sub" class="meta">{{ p.sub }}</span>
  </div>

  <div v-else-if="p.type === 'presets'" class="presets">
    <button v-for="(o, i) in p.options" :key="o.label" type="button" :aria-label="`Add ${o.label}`" @click="picked = i"><Plus :size="16" /><span>{{ o.label }}</span></button>
  </div>

  <div v-else-if="p.type === 'timer'" class="timer">
    <span v-if="p.label" class="meta">{{ p.label }}</span>
    <div class="breath">
      <i class="air" :style="{ transform: `scale(${running && breath && !reduced ? breath.scale : breath && elapsed === 0 ? 0.55 : 1})` }" />
      <div class="tclock" aria-live="polite"><b>{{ clock(Math.ceil(length - elapsed)) }}</b><span class="meta">{{ running && breath ? breath.word : elapsed >= length ? "Done" : " " }}</span></div>
    </div>
    <div v-if="!running && elapsed === 0 && p.lengths.length > 1" class="lengths">
      <button v-for="(s, i) in p.lengths" :key="s" type="button" :class="{ on: i === Math.max(0, pickedOf(p.selected)) }" :aria-pressed="i === Math.max(0, pickedOf(p.selected))" @click="picked = i">{{ lengthLabel(s) }}</button>
    </div>
    <div class="tbtns">
      <button type="button" class="solid" @click="startPause"><component :is="running ? Pause : Play" :size="16" />{{ running ? "Pause" : elapsed > 0 && elapsed < length ? "Resume" : "Start" }}</button>
      <button v-if="elapsed > 0" type="button" @click="reset"><RotateCcw :size="16" />Reset</button>
    </div>
  </div>

  <div v-else-if="p.type === 'calendar'" class="cal">
    <span v-if="p.label" class="meta">{{ p.label }}</span>
    <div class="cgrid">
      <span v-for="(w, i) in p.weekdays ?? ['M', 'T', 'W', 'T', 'F', 'S', 'S']" :key="`w${i}`" class="meta wd">{{ w }}</span>
      <span
        v-for="(d, i) in cells"
        :key="i"
        class="day"
        :class="{ blank: d < 0, off: p.off?.includes(d), today: d === p.today, done: d >= 0 && p.values[d]! > 0 }"
        :style="d >= 0 && p.values[d]! > 0 ? { background: p.scores ? `color-mix(in srgb, ${scaleColor(p.scores[d] ?? 0)} ${25 + 75 * p.values[d]!}%, transparent)` : `color-mix(in srgb, var(--fg) ${12 + 68 * p.values[d]!}%, transparent)` } : undefined"
        >{{ d >= 0 ? d + 1 : "" }}</span
      >
    </div>
  </div>

  <div v-else-if="p.type === 'faces'" class="faces">
    <button v-for="(o, i) in p.options" :key="o.label" type="button" :aria-pressed="i === pickedOf(p.selected)" :class="{ on: i === pickedOf(p.selected) }" @click="picked = i">
      <svg viewBox="0 0 52 52" aria-hidden="true">
        <circle cx="26" cy="26" r="26" :style="{ fill: i === pickedOf(p.selected) ? scaleColor(o.score) : 'var(--raised)' }" />
        <circle cx="18" cy="21" r="3" class="ink" /><circle cx="34" cy="21" r="3" class="ink" />
        <path :d="`M17 ${33 - (o.score * 2 - 1) * 3} Q26 ${33 + (o.score * 2 - 1) * 6} 35 ${33 - (o.score * 2 - 1) * 3}`" class="mouth" />
      </svg>
      <span class="meta">{{ o.label }}</span>
    </button>
  </div>

  <div v-else-if="p.type === 'tags'" class="tags">
    <button v-for="t in p.options" :key="t" type="button" :aria-pressed="tagSet.has(t)" :class="{ on: tagSet.has(t) }" @click="toggleTag(t)">{{ t }}</button>
  </div>

  <div v-else-if="p.type === 'list'" class="list">
    <p v-if="!p.items.length" class="meta">{{ p.empty }}</p>
    <div v-for="(it, i) in p.items" :key="i" class="li">
      <component :is="icons[it.icon]" v-if="it.icon" :size="18" class="lic" />
      <div class="lt"><span>{{ it.title }}</span><span v-if="it.text" class="meta">{{ it.text }}</span></div>
      <span v-if="it.meta" class="meta">{{ it.meta }}</span>
      <button v-if="i === 0 && p.undo" type="button" class="undo"><Undo2 :size="14" />{{ p.undo }}</button>
    </div>
  </div>

  <div v-else-if="p.type === 'sets'" class="sets">
    <div v-if="p.exercises.length > 1" class="tags">
      <button v-for="(e, i) in p.exercises" :key="e.name" type="button" :class="{ on: e === exercise }" :aria-pressed="e === exercise" @click="pickExercise(i)">{{ e.name }}</button>
    </div>
    <span v-if="exercise?.last" class="meta">Last time: {{ exercise.last }}</span>
    <div class="steppers">
      <div class="stepper">
        <span class="meta">Weight</span>
        <div><button type="button" aria-label="Less weight" @click="weight = Math.max(0, shownWeight - 2.5)"><Minus :size="16" /></button><b>{{ shownWeight }}{{ p.unit ? ` ${p.unit}` : "" }}</b><button type="button" aria-label="More weight" @click="weight = shownWeight + 2.5"><Plus :size="16" /></button></div>
      </div>
      <div class="stepper">
        <span class="meta">Reps</span>
        <div><button type="button" aria-label="Fewer reps" @click="reps = Math.max(0, shownReps - 1)"><Minus :size="16" /></button><b>{{ shownReps }}</b><button type="button" aria-label="More reps" @click="reps = shownReps + 1"><Plus :size="16" /></button></div>
      </div>
    </div>
    <button type="button" class="log">{{ p.log ?? "Log set" }}</button>
  </div>
</template>

<style scoped>
.meta { font-size: 12px; color: var(--muted); font-variant-numeric: tabular-nums; }
button { font: inherit; color: var(--fg); border: 0; cursor: pointer; }
.fill { display: flex; flex-direction: column; align-items: center; gap: 8px; cursor: pointer; }
.vessel { position: relative; width: 144px; height: 200px; overflow: hidden; background: var(--raised); display: flex; align-items: center; justify-content: center;
  clip-path: polygon(0 0, 100% 0, 88% 100%, 12% 100%); border-radius: 0 0 18px 18px; }
.fill.bottle .vessel { clip-path: none; border-radius: 40px 40px 26px 26px; }
.fill.ring .vessel { clip-path: none; background: none; width: 160px; height: 160px; }
.fill.ring svg { position: absolute; inset: 0; width: 100%; height: 100%; }
.ftrack { fill: none; stroke: var(--raised); stroke-width: 12; }
.fring { fill: none; stroke: var(--fg); stroke-width: 12; stroke-linecap: round; transition: stroke-dasharray 0.5s cubic-bezier(0.32, 0.72, 0, 1); }
.water { position: absolute; inset: 0; background: color-mix(in srgb, #4a9bd1 85%, transparent); transition: transform 0.5s cubic-bezier(0.32, 0.72, 0, 1); }
.vessel b { position: relative; font-size: 28px; font-weight: 600; letter-spacing: -0.02em; font-variant-numeric: tabular-nums; }
.presets { display: flex; gap: 8px; }
.presets button { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 14px 0; border-radius: 18px; background: var(--raised); font-weight: 500; font-size: 14px; }
.timer { display: flex; flex-direction: column; align-items: center; gap: 16px; }
.breath { position: relative; width: 220px; height: 220px; border-radius: 50%; background: var(--raised); display: flex; align-items: center; justify-content: center; }
.air { position: absolute; inset: 0; border-radius: 50%; background: color-mix(in srgb, var(--fg) 10%, transparent); }
.tclock { position: relative; display: flex; flex-direction: column; align-items: center; }
.tclock b { font-size: 28px; font-weight: 600; font-variant-numeric: tabular-nums; }
.lengths, .tags { display: flex; flex-wrap: wrap; gap: 8px; justify-content: center; }
.tags { justify-content: flex-start; }
.lengths button, .tags button { padding: 8px 15px; border-radius: 999px; background: var(--raised); font-size: 14px; font-weight: 500; transition: background 0.15s; }
.lengths button.on, .tags button.on { background: var(--fill, var(--fg)); color: var(--fill-ink); }
.tbtns { display: flex; gap: 10px; }
.tbtns button { display: flex; align-items: center; gap: 8px; padding: 11px 20px; border-radius: 999px; background: var(--raised); font-size: 14px; font-weight: 500; }
.tbtns .solid, .log { background: var(--fill, var(--fg)); color: var(--fill-ink); }
.cal { display: flex; flex-direction: column; gap: 6px; }
.cgrid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 4px; justify-items: center; }
.wd { text-align: center; }
.day { width: 32px; height: 32px; border-radius: 50%; display: flex; align-items: center; justify-content: center; font-size: 12px; background: var(--raised); color: var(--muted); font-variant-numeric: tabular-nums; }
.day.blank { background: none; }
.day.done { color: var(--fg); }
.day.off { opacity: 0.35; }
.day.today { font-weight: 700; }
.faces { display: flex; justify-content: space-evenly; }
.faces button { background: none; display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 4px; }
.faces svg { width: 52px; height: 52px; }
.faces .ink { fill: var(--muted); }
.faces .mouth { fill: none; stroke: var(--muted); stroke-width: 3; stroke-linecap: round; }
.faces button.on .ink { fill: #1f2328; }
.faces button.on .mouth { stroke: #1f2328; }
.list { display: flex; flex-direction: column; }
.li { display: flex; align-items: center; gap: 12px; padding: 8px 0; }
.lic { color: var(--muted); }
.lt { flex: 1; display: flex; flex-direction: column; }
.undo { display: flex; align-items: center; gap: 4px; padding: 6px 12px; border-radius: 999px; background: var(--raised); font-size: 12px; }
.sets { display: flex; flex-direction: column; gap: 14px; }
.steppers { display: flex; gap: 10px; }
.stepper { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 6px; padding: 12px; border-radius: 18px; background: var(--surface); }
.stepper div { display: flex; align-items: center; gap: 6px; }
.stepper b { width: 76px; text-align: center; font-size: 20px; font-variant-numeric: tabular-nums; }
.stepper button { width: 36px; height: 36px; border-radius: 50%; background: var(--raised); display: flex; align-items: center; justify-content: center; }
.log { padding: 13px; border-radius: 999px; font-size: 14px; font-weight: 500; }
@media (prefers-reduced-motion: reduce) {
  .water, .fring { transition: none; }
}
</style>
