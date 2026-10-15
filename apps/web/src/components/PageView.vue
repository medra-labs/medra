<script setup lang="ts">
import type { Page } from "@medra/contract";
import PieceView from "./PieceView.vue";
import { vt } from "../motion";

defineProps<{ page: Page }>();
const emit = defineEmits<{ go: [step: number] }>();
</script>

<template>
  <!-- Blocks that keep their id between steps stay on screen and change in place. The rest fade out and in. -->
  <TransitionGroup name="blk" tag="div" class="page" :css="!vt">
    <PieceView
      v-for="(block, i) in page.blocks"
      :key="block.id ?? `i${i}`"
      :piece="block"
      :style="vt ? { viewTransitionName: block.type === 'ask' ? 'bar' : block.id ? `b-${block.id}` : undefined } : undefined"
      @go="emit('go', $event)"
    />
  </TransitionGroup>
</template>

<style scoped>
.page { --bleed: 18px; position: relative; display: flex; flex-direction: column; gap: 12px; }
.blk-enter-active { transition: opacity 0.4s var(--ease) 0.15s, filter 0.4s var(--ease) 0.15s, transform 0.4s var(--ease) 0.15s; }
.blk-leave-active { transition: opacity 0.2s, filter 0.2s; position: absolute; width: 100%; }
.blk-move { transition: transform 0.5s var(--ease); }
.blk-enter-from { opacity: 0; filter: blur(6px); transform: translateY(8px); }
.blk-leave-to { opacity: 0; filter: blur(6px); }
</style>
