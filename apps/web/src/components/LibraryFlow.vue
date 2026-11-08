<script setup lang="ts">
import { icons } from "../icons";
import { lang } from "../i18n";

// A prompt is a way of working, not a screen, so it is drawn as the conversation it starts: what the person does on the
// right, what the assistant does on the left, joined by one line, the last step standing out.
type Step = { by: string; icon: string; text: Record<string, string> };
defineProps<{ steps: Step[] }>();
</script>

<template>
  <ol class="flow" aria-hidden="true">
    <li v-for="(s, i) in steps" :key="i" :class="[s.by, { last: i === steps.length - 1 }]">
      <span class="card">
        <component :is="icons[s.icon]" :size="18" class="ico" />
        <span class="t">{{ s.text[lang] ?? s.text.en }}</span>
      </span>
      <i class="dot" />
    </li>
  </ol>
</template>

<style scoped>
.flow { list-style: none; margin: 0 auto; padding: 0; width: min(330px, 92%); position: relative; display: flex; flex-direction: column; gap: 12px; }
.flow::before { content: ""; position: absolute; left: 50%; top: 18px; bottom: 18px; width: 2px; margin-left: -1px; border-radius: 2px; background: color-mix(in srgb, var(--pv) 45%, transparent); }
.flow li { position: relative; display: flex; }
.flow li.you { justify-content: flex-end; }
.card { width: calc(50% - 14px); display: flex; align-items: center; gap: 8px; padding: 10px 12px; border-radius: 16px; font-size: 13px; font-weight: 600; line-height: 1.25; color: var(--fg); background: color-mix(in srgb, var(--pv) 20%, var(--surface)); }
.you .card { background: var(--pv); color: #fff; }
.ico { flex: none; opacity: 0.85; }
.dot { position: absolute; top: 50%; left: 50%; width: 12px; height: 12px; margin: -6px 0 0 -6px; border-radius: 50%; background: var(--pv); box-shadow: 0 0 0 4px color-mix(in srgb, var(--pv) 22%, var(--surface)); }
.last .card { background: color-mix(in srgb, var(--pv) 34%, var(--surface)); }
</style>
