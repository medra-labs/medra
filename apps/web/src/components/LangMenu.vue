<script setup lang="ts">
import { onMounted, onUnmounted, ref } from "vue";
import { Check, Languages } from "@lucide/vue";
import { lang, setLang } from "../i18n";

// The language is an icon that opens a short list, each language named in itself. Every page header uses this one.
const open = ref(false);
const langs = [
  { id: "es", name: "Español" },
  { id: "en", name: "English" },
] as const;
const root = ref<HTMLElement>();
function close(e: MouseEvent) {
  if (!root.value?.contains(e.target as Node)) open.value = false;
}
onMounted(() => document.addEventListener("click", close));
onUnmounted(() => document.removeEventListener("click", close));
</script>

<template>
  <div ref="root" class="langmenu">
    <button class="langbtn" :aria-label="lang === 'en' ? 'Language' : 'Idioma'" aria-haspopup="menu" :aria-expanded="open" @click="open = !open">
      <Languages :size="18" :stroke-width="1.75" />
    </button>
    <ul v-if="open" class="langlist" role="menu">
      <li v-for="o in langs" :key="o.id" role="menuitemradio" :aria-checked="lang === o.id" @click="setLang(o.id); open = false">
        {{ o.name }}<Check v-if="lang === o.id" :size="16" :stroke-width="2" />
      </li>
    </ul>
  </div>
</template>

<style scoped>
.langmenu { position: relative; }
.langlist { position: absolute; right: 0; top: calc(100% + 8px); min-width: 150px; margin: 0; padding: 6px; list-style: none; border-radius: 14px; background: var(--raised); box-shadow: 0 8px 24px rgb(0 0 0 / 0.18); }
.langlist li { display: flex; align-items: center; justify-content: space-between; padding: 8px 10px; border-radius: 10px; font-size: 14px; color: var(--fg); cursor: pointer; }
.langlist li:hover { background: var(--surface); }
.langbtn { display: grid; place-items: center; color: var(--fg2); padding: 7px; border-radius: 999px; background: var(--surface); transition: background 0.3s, color 0.3s; }
.langbtn:hover { background: var(--raised); color: var(--fg); }
</style>
