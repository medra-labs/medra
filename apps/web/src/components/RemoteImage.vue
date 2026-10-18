<script setup lang="ts">
import { ref, watch } from "vue";

// A picture from the web that comes into focus when it has loaded: it fades in out of a blur, over whatever the
// parent already shows (the named photo, or the plain tone). If it cannot be loaded it is removed, and the parent's
// own background is what stays. A link that is not https is never requested.
const props = defineProps<{ src: string }>();
const state = ref<"loading" | "loaded" | "failed">("loading");
watch(() => props.src, () => (state.value = "loading"));
const ok = (src: string) => /^https:\/\/[^\s/]+/i.test(src);
</script>

<template>
  <img
    v-if="ok(src) && state !== 'failed'"
    :src="src"
    alt=""
    aria-hidden="true"
    class="rimg"
    :class="{ in: state === 'loaded' }"
    loading="lazy"
    decoding="async"
    referrerpolicy="no-referrer"
    @load="state = 'loaded'"
    @error="state = 'failed'"
  />
</template>

<style scoped>
.rimg { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; opacity: 0; filter: blur(12px); transition: opacity 0.5s ease, filter 0.5s ease; }
.rimg.in { opacity: 1; filter: none; }
@media (prefers-reduced-motion: reduce) { .rimg { transition: none; filter: none; } }
</style>
