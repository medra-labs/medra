<script setup lang="ts">
import { computed } from "vue";
import { ArrowLeft } from "@lucide/vue";
import { siGithub } from "simple-icons";
import Logo from "./Logo.vue";
import LangMenu from "./LangMenu.vue";
import { landing, repo } from "../landing";
import { lang } from "../i18n";

// The one header of the landing and its "See more" pages. It is the same on all of them and carries a view transition
// name of its own, so moving between pages leaves it still and only the content below it changes. On a "See more" page
// an arrow before the mark goes back to the landing.
defineProps<{ back?: boolean }>();
const c = computed(() => landing[lang.value].nav);
const backLabel = computed(() => (lang.value === "es" ? "Volver" : "Back"));
</script>

<template>
  <header class="site-top">
    <a class="wordmark" href="#" :aria-label="back ? backLabel : 'Medra'"
      ><Transition name="back"><span v-if="back" class="arrow"><ArrowLeft :size="18" :stroke-width="2" /></span></Transition><Logo /><b>Medra</b></a
    >
    <nav>
      <a href="#how">{{ c.how }}</a>
      <a href="#where">{{ c.where }}</a>
      <a href="#biblioteca">{{ c.library }}</a>
      <a class="gh" :href="repo" target="_blank" rel="noopener" aria-label="GitHub">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="siGithub.path" fill="currentColor" /></svg><span class="label">GitHub</span>
      </a>
      <LangMenu />
      <a class="pill" href="#demo">{{ c.demo }}</a>
    </nav>
  </header>
</template>

<style scoped>
.site-top { position: relative; display: flex; align-items: center; justify-content: space-between; height: 56px; }
.site-top::before { content: ""; position: absolute; top: 0; bottom: 0; left: 50%; width: 100vw; margin-left: -50vw; z-index: -1; background: color-mix(in srgb, var(--ground) 82%, transparent); backdrop-filter: blur(14px); }
.wordmark { display: flex; align-items: center; gap: 0; color: var(--fg); text-decoration: none; }
.wordmark :deep(.logo) { width: 28px; height: 28px; }
.arrow { display: grid; place-items: center start; width: 30px; flex: none; height: 32px; color: var(--fg); overflow: hidden; }
/* The arrow opens its own room and the mark slides over with the page's spring; it slips in from the left as it fades. */
.back-enter-active { transition: width 0.5s cubic-bezier(0.2, 0.9, 0.3, 1.1), opacity 0.3s ease 0.12s, transform 0.5s cubic-bezier(0.2, 0.9, 0.3, 1.1); }
.back-leave-active { transition: width 0.4s cubic-bezier(0.4, 0, 0.2, 1) 0.05s, opacity 0.15s ease, transform 0.3s ease; }
.back-enter-from, .back-leave-to { width: 0; opacity: 0; transform: translateX(-8px); }
.wordmark b { margin-left: 10px; font-size: 16px; font-weight: 600; letter-spacing: -0.01em; }
nav { display: flex; align-items: center; gap: 22px; }
nav a:not(.pill) { font-size: 14px; color: var(--fg2); text-decoration: none; }
nav a:not(.pill):hover { color: var(--fg); }
.gh { display: inline-flex; align-items: center; gap: 6px; }
.gh svg { width: 16px; height: 16px; }
.pill { display: inline-flex; align-items: center; gap: 8px; padding: 9px 16px; border-radius: 999px; font-size: 14px; font-weight: 500; text-decoration: none; background: var(--surface); color: var(--fg); transition: background 0.3s; }
.pill:hover { background: var(--raised); }
@media (max-width: 860px) { nav a:not(.pill):not(.gh) { display: none; } }
@media (max-width: 520px) { nav { gap: 14px; } .gh .label { display: none; } .gh svg { width: 20px; height: 20px; } }
</style>
