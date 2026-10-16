<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";
import { Bookmark, X } from "@lucide/vue";
import type { Piece } from "@medra/contract";
import PieceView from "./PieceView.vue";
import { vt } from "../motion";

// A page made when something is tapped. It rises over the conversation, says it is being made, and then its
// parts come into focus one after another. The photo runs edge to edge, and its controls sit on glass.
const props = defineProps<{ sheet: { close: number; blocks: Piece[] } }>();
const emit = defineEmits<{ go: [step: number] }>();
const reduced = typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;
// The photo is there from the first frame, so the tapped one can grow into it. The rest follow.
const first = props.sheet.blocks[0]?.type === "photo" ? 1 : 0;
const shown = ref<Piece[]>(reduced ? props.sheet.blocks.slice() : props.sheet.blocks.slice(0, first));
const working = ref(!reduced);
const saved = ref(false);
let timers: ReturnType<typeof setTimeout>[] = [];
onMounted(() => {
  if (reduced) return;
  timers.push(setTimeout(() => (working.value = false), 520));
  props.sheet.blocks.slice(first).forEach((b, i) => timers.push(setTimeout(() => shown.value.push(b), 560 + i * 200)));
});
onBeforeUnmount(() => timers.forEach(clearTimeout));
</script>

<template>
  <div class="sheet" role="dialog" aria-label="Details" :style="vt ? { viewTransitionName: 'sheet' } : undefined">
    <button class="ctl x" aria-label="Close" @click="emit('go', sheet.close)"><X :size="16" :stroke-width="1.9" /></button>
    <button class="ctl bm" :class="{ on: saved }" aria-label="Save" @click="saved = !saved"><Bookmark :size="16" :stroke-width="1.9" /></button>
    <div class="content">
      <TransitionGroup name="blk" tag="div" class="stack">
        <PieceView v-for="(b, i) in shown" :key="b.id ?? `s${i}`" :piece="b" @go="emit('go', $event)" />
        <p v-if="working" key="working" class="working">Making this page…</p>
      </TransitionGroup>
    </div>
  </div>
</template>

<style scoped>
.sheet { position: absolute; left: 0; right: 0; bottom: 0; top: 64px; z-index: 6; background: var(--ground); border-radius: 26px 26px 0 0; box-shadow: 0 -1px 0 var(--line); overflow-y: auto; scrollbar-width: none; padding-bottom: 28px; }
.sheet::-webkit-scrollbar { display: none; }
.ctl { position: absolute; top: 12px; z-index: 3; width: 36px; height: 36px; border-radius: 50%; display: grid; place-items: center; color: var(--fg); background: color-mix(in srgb, var(--raised) 62%, transparent); -webkit-backdrop-filter: blur(14px); backdrop-filter: blur(14px); transition: background 0.3s; }
.x { left: 14px; }
.bm { right: 14px; }
.bm.on { background: var(--fill); color: var(--fill-ink); }
.content { padding: 0 18px; min-height: 100%; }
.stack { display: flex; flex-direction: column; gap: 12px; padding-top: 62px; }
.stack:has(> .photo:first-child) { padding-top: 0; }
.stack :deep(.photo:first-child) { margin: 0 -18px 6px; border-radius: 0; aspect-ratio: 4 / 3; view-transition-name: sheetphoto; }
.working { margin: 6px 0 0; text-align: center; font-size: 14px; color: var(--muted); background: linear-gradient(90deg, var(--muted) 30%, var(--fg) 50%, var(--muted) 70%) 0 0 / 220% 100%; -webkit-background-clip: text; background-clip: text; -webkit-text-fill-color: transparent; animation: shim 1.4s linear infinite; }
@keyframes shim { to { background-position: -220% 0; } }
.fade-enter-active, .fade-leave-active { transition: opacity 0.3s; }
.fade-enter-from, .fade-leave-to { opacity: 0; }
.blk-enter-active { transition: opacity 0.45s var(--ease), filter 0.45s var(--ease); }
.blk-enter-from { opacity: 0; filter: blur(4px); }
@media (prefers-reduced-motion: reduce) { .working { animation: none; -webkit-text-fill-color: var(--muted); } }
</style>
