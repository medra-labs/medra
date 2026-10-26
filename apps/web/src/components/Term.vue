<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from "vue";

// A word that explains itself where it is read, after elastic-ui's Term: apart from the text it stays a plain
// word, and pointing at it or pressing it opens a small card with the meaning.
defineProps<{ title: string; text: string }>();
const open = ref(false);
const above = ref(false);
const root = ref<HTMLElement>();
const card = ref<HTMLElement>();
// How far the card moves sideways to keep the screen's 16px margin, near either edge.
const shift = ref(0);
let timer: ReturnType<typeof setTimeout> | undefined;

async function show() {
  clearTimeout(timer);
  open.value = true;
  await nextTick();
  const r = root.value?.getBoundingClientRect();
  above.value = !!r && window.innerHeight - r.bottom < 190;
  shift.value = 0;
  await nextTick();
  const box = card.value?.getBoundingClientRect();
  if (box) shift.value = Math.max(16 - box.left, Math.min(0, window.innerWidth - 16 - box.right));
}
function hide(delay = 120) {
  clearTimeout(timer);
  timer = setTimeout(() => (open.value = false), delay);
}
function toggle() {
  open.value ? hide(0) : show();
}
function away(e: Event) {
  if (!root.value?.contains(e.target as Node)) open.value = false;
}
function key(e: KeyboardEvent) {
  if (e.key === "Escape") open.value = false;
}
onMounted(() => {
  document.addEventListener("click", away);
  document.addEventListener("keydown", key);
});
onBeforeUnmount(() => {
  document.removeEventListener("click", away);
  document.removeEventListener("keydown", key);
  clearTimeout(timer);
});
</script>

<template>
  <span ref="root" class="term" @mouseenter="show" @mouseleave="hide()">
    <button type="button" class="word" :aria-expanded="open" @click="toggle" @focus="show" @blur="hide()"><slot /></button>
    <Transition name="glance">
      <span v-if="open" ref="card" class="glance" :class="{ above }" :style="{ left: `${shift}px` }" role="note"
        ><b><i class="seal" aria-hidden="true" />{{ title }}</b><span>{{ text }}</span></span
      >
    </Transition>
  </span>
</template>

<style scoped>
.term { position: relative; display: inline; }
.word {
  font: inherit; color: inherit; cursor: help; padding: 0 0.15em; margin: 0 -0.15em; border-radius: 4px;
  text-decoration: underline; text-decoration-color: color-mix(in srgb, var(--muted) 55%, transparent); text-decoration-thickness: 1px; text-underline-offset: 0.25em;
  transition: background 0.2s, text-decoration-color 0.2s;
}
.word:hover { background: color-mix(in srgb, var(--logo-a) 14%, transparent); text-decoration-color: transparent; }
.word[aria-expanded="true"] { background: color-mix(in srgb, var(--logo-a) 28%, transparent); text-decoration-color: transparent; }
.glance {
  position: absolute; z-index: 30; left: 0; top: calc(100% + 8px); width: min(280px, calc(100vw - 32px)); padding: 14px 16px 15px; border-radius: 16px;
  display: flex; flex-direction: column; gap: 6px; background: var(--raised); color: var(--fg); text-align: left;
  font-size: 14px; line-height: 1.45; font-weight: 400; letter-spacing: 0;
  box-shadow: 0 0 0 1px var(--line), 0 12px 32px rgba(0, 0, 0, 0.12);
}
.glance.above { top: auto; bottom: calc(100% + 8px); }
.glance b { display: flex; align-items: center; gap: 9px; font-size: 15px; font-weight: 600; }
.glance > span { color: var(--fg2); }
/* The logo's two circles, small, as the card's seal. */
.seal { position: relative; flex: none; width: 12px; height: 12px; border-radius: 50%; background: var(--logo-a); }
.seal::after { content: ""; position: absolute; right: -3px; bottom: -3px; width: 6px; height: 6px; border-radius: 50%; background: var(--logo-b); box-shadow: 0 0 0 1.5px var(--raised); }
/* It comes into focus as elastic-ui's blur-in, and leaves as a plain fade; on a touch screen, a fade both ways. */
.glance-enter-active { transition: opacity 0.35s ease, filter 0.35s ease; }
.glance-leave-active { transition: opacity 0.2s ease; }
.glance-enter-from { opacity: 0; filter: blur(2px); }
.glance-leave-to { opacity: 0; }
@media (pointer: coarse) { .glance-enter-from { filter: none; } }
</style>
