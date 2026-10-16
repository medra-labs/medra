<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from "vue";

// An agent's text arrives a word at a time. Every word is already in place, so the line never reflows;
// each one comes into focus as its turn comes.
const props = defineProps<{ text: string; run?: boolean }>();
const parts = props.text.split(/(\s+)/);
const shown = ref(props.run ? 0 : parts.length);
let timer: ReturnType<typeof setInterval> | undefined;
onMounted(() => {
  if (!props.run) return;
  timer = setInterval(() => {
    shown.value += 2;
    if (shown.value >= parts.length) clearInterval(timer);
  }, 28);
});
onBeforeUnmount(() => clearInterval(timer));
</script>

<template>
  <template v-if="!run">{{ text }}</template>
  <template v-else><span v-for="(p, i) in parts" :key="i" class="w" :class="{ in: i < shown }">{{ p }}</span></template>
</template>

<style scoped>
.w { opacity: 0; filter: blur(2px); transition: opacity 0.35s var(--ease), filter 0.35s var(--ease); }
.w.in { opacity: 1; filter: none; }
@media (prefers-reduced-motion: reduce) { .w { opacity: 1; filter: none; transition: none; } }
</style>
