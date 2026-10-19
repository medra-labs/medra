<script setup lang="ts">
import type { Piece } from "@medra/contract";
import { computed, ref } from "vue";

// The generic pieces apps brought to the catalogue: a month of days and tags to pick several of. The demo has no
// backend, so a tap changes the piece where it is.
type AppPieceType = Extract<Piece, { type: "calendar" | "tags" }>;
const props = defineProps<{ piece: AppPieceType }>();
const p = computed(() => props.piece);

function scaleColor(t: number) {
  const x = Math.max(0, Math.min(1, t)) * 3;
  const i = Math.min(2, Math.floor(x));
  return `color-mix(in oklab, var(--s${i + 1}) ${Math.round((1 - (x - i)) * 100)}%, var(--s${i + 2}))`;
}

const tagsOn = ref<Set<string> | null>(null);
const tagSet = computed(() => tagsOn.value ?? new Set(p.value.type === "tags" ? (p.value.picked ?? []) : []));
function toggleTag(t: string) {
  const next = new Set(tagSet.value);
  if (next.has(t)) next.delete(t);
  else next.add(t);
  tagsOn.value = next;
}

const cells = computed(() => {
  if (p.value.type !== "calendar") return [];
  return [...Array(p.value.first).fill(-1), ...p.value.values.map((_, i) => i)];
});
</script>

<template>
  <div v-if="p.type === 'calendar'" class="cal">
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

  <div v-else-if="p.type === 'tags'" class="tags">
    <button v-for="t in p.options" :key="t" type="button" :aria-pressed="tagSet.has(t)" :class="{ on: tagSet.has(t) }" @click="toggleTag(t)">{{ t }}</button>
  </div>
</template>

<style scoped>
.meta { font-size: 12px; color: var(--muted); font-variant-numeric: tabular-nums; }
button { font: inherit; color: var(--fg); border: 0; cursor: pointer; }
.tags { display: flex; flex-wrap: wrap; gap: 8px; }
.tags button { padding: 8px 15px; border-radius: 999px; background: var(--raised); font-size: 14px; font-weight: 500; transition: background 0.15s; }
.tags button.on { background: var(--fill, var(--fg)); color: var(--fill-ink); }
.cal { display: flex; flex-direction: column; gap: 6px; }
.cgrid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 4px; justify-items: center; }
.wd { text-align: center; }
.day { width: 32px; height: 32px; border-radius: 50%; display: flex; align-items: center; justify-content: center; font-size: 12px; background: var(--raised); color: var(--muted); font-variant-numeric: tabular-nums; }
.day.blank { background: none; }
.day.done { color: var(--fg); }
.day.off { opacity: 0.35; }
.day.today { font-weight: 700; }
</style>
