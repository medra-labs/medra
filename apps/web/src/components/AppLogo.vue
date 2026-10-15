<script setup lang="ts">
import type { App } from "@medra/contract";
import { logos } from "../logos";

defineProps<{ app: App }>();
</script>

<template>
  <svg class="logo" viewBox="0 0 24 24" role="img" :aria-label="logos[app].title">
    <path :d="logos[app].path" fill="currentColor" />
  </svg>
</template>

<style scoped>
.logo { width: 16px; height: 16px; flex: none; color: var(--muted); }
</style>
