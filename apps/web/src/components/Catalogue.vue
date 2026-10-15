<script setup lang="ts">
import { onMounted, onUnmounted } from "vue";
import { examples } from "../catalogue";
import PieceView from "./PieceView.vue";

const entries = Object.entries(examples);
// The demo page never scrolls, this one does.
onMounted(() => (document.body.style.overflow = "auto"));
onUnmounted(() => (document.body.style.overflow = ""));
</script>

<template>
  <main class="cat">
    <header>
      <h1>Pieces</h1>
      <p>{{ entries.length }} pieces. A model composes a screen from these and writes no code.</p>
      <a href="#">Back to the demo</a>
    </header>
    <div class="grid">
      <section v-for="[name, piece] in entries" :key="name" class="sample">
        <p class="name">{{ name }}</p>
        <div class="stage"><PieceView :piece="piece" /></div>
      </section>
    </div>
  </main>
</template>

<style scoped>
.cat { max-width: 1040px; margin: 0 auto; height: auto; min-height: 0; align-items: stretch; }
header { display: flex; flex-wrap: wrap; align-items: baseline; gap: 6px 16px; margin-bottom: 20px; }
h1 { margin: 0; font-size: 28px; line-height: 1.15; letter-spacing: -0.02em; font-weight: 600; }
header p { margin: 0; flex: 1; font-size: 14px; color: var(--fg2); }
header a { font-size: 14px; color: var(--fg2); padding: 6px 14px; border-radius: 999px; background: var(--surface); text-decoration: none; }
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 16px; align-items: start; }
.sample { min-width: 0; }
.name { margin: 0 0 6px; font-size: 12px; font-weight: 500; color: var(--muted); font-family: var(--mono); }
.stage { background: var(--ground); border-radius: 18px; padding: 14px; box-shadow: inset 0 0 0 1px var(--line); display: flex; flex-direction: column; gap: 8px; }
</style>
