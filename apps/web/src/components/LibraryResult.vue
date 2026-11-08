<script setup lang="ts">
import { computed } from "vue";
import { lang } from "../i18n";
import LibraryPhone from "./LibraryPhone.vue";

// A prompt is judged by what it leaves behind, so it shows the home before and after, not the steps it takes.
const props = defineProps<{ id: string }>();
const words = computed(() => (lang.value === "es" ? { before: "Antes", after: "Después" } : { before: "Before", after: "After" }));
</script>

<template>
  <div class="pair" aria-hidden="true">
    <figure><LibraryPhone :id="`${props.id}-before`" class="mini" whole /><figcaption>{{ words.before }}</figcaption></figure>
    <figure><LibraryPhone :id="props.id" class="mini" whole /><figcaption>{{ words.after }}</figcaption></figure>
  </div>
</template>

<style scoped>
.pair { align-self: center; display: flex; justify-content: center; gap: 14px; align-items: flex-start; }
figure { margin: 0; display: grid; justify-items: center; gap: 10px; }
/* zoom, not a transform, so the two phones take the room they look like they take. */
.mini { zoom: 0.55; }
@media (max-width: 520px) { .pair { gap: 10px; } .mini { zoom: 0.42; } }
figcaption { font-size: 13px; font-weight: 600; color: var(--fg2); }
</style>
