<script setup lang="ts">
import { computed, inject, onBeforeUnmount, ref, watch } from "vue";
import type { Page, Piece } from "@medra/contract";
import PieceView from "./PieceView.vue";
import { vt } from "../motion";

const props = defineProps<{ page: Page }>();
const emit = defineEmits<{ go: [step: number] }>();
const sendBlock = inject("sendBlock", ref<string | null>(null));
const reduced = typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;

// A conversation scrolls. A shared-element transition draws what is scrolled out of view without the clip,
// so in a conversation only the header travels, and the rest fades in with its own transition.
const isConversation = (p: Page) => p.blocks.some((b) => b.type === "profile" && b.back !== undefined);
const conversation = computed(() => isConversation(props.page));
function shared(block: Piece): string | undefined {
  if (!vt) return undefined;
  if (block.type === "ask") return "bar";
  // the message that was just sent travels up from the bar to its place in the thread
  if (block.id && block.id === sendBlock.value) return "sendmsg";
  if (conversation.value && !(block.type === "profile" && block.back !== undefined)) return undefined;
  return block.id ? `b-${block.id}` : undefined;
}

// A new turn is not shown all at once. The person's message comes first, then a line of status, then the
// agent's text a word at a time, then the pieces one after another. Turns that were skipped show at once.
type Item = Piece | { type: "__working"; id: string };
const shown = ref<Item[]>(props.page.blocks.slice());
const streaming = ref(new Set<string>());
let timers: ReturnType<typeof setTimeout>[] = [];
const later = (ms: number, fn: () => void) => void timers.push(setTimeout(fn, ms));
const startsTurn = (b: Piece) => b.type === "chat" && b.messages[0]?.from === "you";
const words = (b: Piece) => (b.type === "chat" ? b.messages.reduce((n, m) => n + m.text.split(/\s+/).length, 0) : 0);
watch(
  () => props.page,
  (next, prev) => {
    timers.forEach(clearTimeout);
    timers = [];
    streaming.value = new Set();
    const old = new Set(prev.blocks.map((b) => b.id).filter(Boolean) as string[]);
    const fresh = next.blocks.filter((b) => !(b.id && old.has(b.id)));
    const from = fresh.map(startsTurn).lastIndexOf(true);
    if (reduced || !isConversation(next) || from < 0) {
      shown.value = next.blocks.slice();
      return;
    }
    const queue = fresh.slice(from);
    const held = new Set<Piece>(queue.slice(1));
    const compose = (working: boolean): Item[] => {
      const out: Item[] = [];
      for (const b of next.blocks) {
        if (held.has(b)) continue;
        out.push(b);
        if (working && b === queue[0]) out.push({ type: "__working", id: "__working" });
      }
      return out;
    };
    const release = (b: Piece) => {
      held.delete(b);
      if (b.type === "chat" && b.messages.some((m) => m.agent) && b.id) streaming.value = new Set([...streaming.value, b.id]);
      shown.value = compose(false);
    };
    shown.value = compose(false);
    const rest = queue.slice(1);
    later(420, () => (shown.value = compose(true)));
    let at = 1100;
    rest.forEach((b, i) => {
      later(at, () => release(b));
      at += (i === 0 ? words(b) * 28 + 200 : 0) + 260;
    });
    if (!rest.length) later(1100, () => (shown.value = compose(false)));
  },
);
onBeforeUnmount(() => timers.forEach(clearTimeout));
</script>

<template>
  <!-- Blocks that keep their id between steps stay on screen and change in place. The rest come into focus. -->
  <TransitionGroup name="blk" tag="div" class="page" :class="{ conv: conversation }" :css="!vt || conversation">
    <template v-for="(block, i) in shown" :key="block.id ?? `i${i}`">
      <p v-if="block.type === '__working'" class="working">Making the answer…</p>
      <PieceView
        v-else
        :piece="block"
        :stream="streaming.has(block.id ?? '')"
        :class="{ pinned: block.type === 'profile' && block.back !== undefined }"
        :style="{ viewTransitionName: shared(block) }"
        @go="emit('go', $event)"
      />
    </template>
  </TransitionGroup>
</template>

<style scoped>
.page { --bleed: 18px; position: relative; display: flex; flex-direction: column; gap: 12px; }
.blk-enter-active { transition: opacity 0.4s var(--ease) 0.15s, filter 0.4s var(--ease) 0.15s; }
.page.conv .blk-enter-active { transition: opacity 0.45s var(--ease), filter 0.45s var(--ease); }
.blk-leave-active { transition: opacity 0.2s, filter 0.2s; position: absolute; width: 100%; }
.pinned { position: sticky; top: -14px; z-index: 3; margin: -14px calc(var(--bleed) * -1) 0; padding: 14px var(--bleed) 10px; background: var(--ground); }
.blk-move { transition: transform 0.5s var(--ease); }
.blk-enter-from { opacity: 0; filter: blur(4px); }
.blk-leave-to { opacity: 0; filter: blur(6px); }
.working { margin: 0; font-size: 14px; color: var(--muted); background: linear-gradient(90deg, var(--muted) 30%, var(--fg) 50%, var(--muted) 70%) 0 0 / 220% 100%; -webkit-background-clip: text; background-clip: text; -webkit-text-fill-color: transparent; animation: shim 1.4s linear infinite; }
@keyframes shim { to { background-position: -220% 0; } }
@media (prefers-reduced-motion: reduce) { .working { animation: none; -webkit-text-fill-color: var(--muted); } }
</style>
