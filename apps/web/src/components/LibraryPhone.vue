<script setup lang="ts">
import PieceView from "./PieceView.vue";
import { screens } from "../libraryScreens";

// A phone showing the top of an entry's screen, cut off at the bottom the way store pages crop a capture.
const props = defineProps<{ id: string }>();
const pieces = screens[props.id] ?? [];
</script>

<template>
  <div class="ph" aria-hidden="true">
    <div class="screen">
      <div class="status"><span>9:41</span><i /></div>
      <div class="body"><PieceView v-for="(p, i) in pieces" :key="i" :piece="p" /></div>
    </div>
  </div>
</template>

<style scoped>
.ph { width: 300px; margin: 0 auto; padding: 8px 8px 0; border-radius: 38px 38px 0 0; background: #07080a; transform-origin: top center; pointer-events: none; }
.screen { height: 470px; border-radius: 31px 31px 0 0; overflow: hidden; background: var(--ground); display: flex; flex-direction: column; }
.status { display: flex; justify-content: space-between; align-items: center; padding: 12px 22px 6px; font-size: 12px; font-weight: 600; color: var(--fg); }
.status i { width: 52px; height: 14px; border-radius: 9px; background: #07080a; }
.body { display: flex; flex-direction: column; gap: 10px; padding: 8px 14px; }
</style>
