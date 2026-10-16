<script setup lang="ts">
import { computed } from "vue";
import type { Page, Piece } from "@medra/contract";
import PieceView from "./PieceView.vue";
import { vt } from "../motion";

const props = defineProps<{ page: Page }>();
// A conversation scrolls. A shared-element transition draws what is scrolled out of view without the clip,
// so in a conversation only the header travels, and the rest fades in with its own transition.
const conversation = computed(() => props.page.blocks.some((b) => b.type === "profile" && b.back !== undefined));
function shared(block: Piece): string | undefined {
  if (!vt) return undefined;
  if (block.type === "ask") return "bar";
  if (conversation.value && !(block.type === "profile" && block.back !== undefined)) return undefined;
  return block.id ? `b-${block.id}` : undefined;
}
const emit = defineEmits<{ go: [step: number] }>();
</script>

<template>
  <!-- Blocks that keep their id between steps stay on screen and change in place. The rest fade out and in. -->
  <TransitionGroup name="blk" tag="div" class="page" :css="!vt || conversation">
    <PieceView
      v-for="(block, i) in page.blocks"
      :key="block.id ?? `i${i}`"
      :piece="block"
      :class="{ pinned: block.type === 'profile' && block.back !== undefined }"
      :style="{ viewTransitionName: shared(block) }"
      @go="emit('go', $event)"
    />
  </TransitionGroup>
</template>

<style scoped>
.page { --bleed: 18px; position: relative; display: flex; flex-direction: column; gap: 12px; }
.blk-enter-active { transition: opacity 0.4s var(--ease) 0.15s, filter 0.4s var(--ease) 0.15s, transform 0.4s var(--ease) 0.15s; }
.blk-leave-active { transition: opacity 0.2s, filter 0.2s; position: absolute; width: 100%; }
.pinned { position: sticky; top: -14px; z-index: 3; margin: -14px calc(var(--bleed) * -1) 0; padding: 14px var(--bleed) 10px; background: var(--ground); }
.blk-move { transition: transform 0.5s var(--ease); }
.blk-enter-from { opacity: 0; filter: blur(6px); transform: translateY(8px); }
.blk-leave-to { opacity: 0; filter: blur(6px); }
</style>
