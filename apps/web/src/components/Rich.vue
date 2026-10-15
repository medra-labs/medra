<script setup lang="ts">
import { computed } from "vue";
import Term from "./Term.vue";
import { lang } from "../i18n";
import { landing } from "../landing";

// Text with words that explain themselves: [[key]] shows the term as named, [[key|shown]] shows another form of it.
const props = defineProps<{ text: string }>();
const terms = computed(() => landing[lang.value].terms);
type Part = { kind: "plain"; text: string } | { kind: "term"; shown: string; title: string; def: string };
const parts = computed<Part[]>(() =>
  props.text.split(/(\[\[[^\]]+\]\])/).filter(Boolean).map((part): Part => {
    const m = part.match(/^\[\[([^|\]]+)(?:\|([^\]]+))?\]\]$/);
    if (!m) return { kind: "plain", text: part };
    const t = terms.value[m[1]];
    return t ? { kind: "term", shown: m[2] ?? t.title, title: t.title, def: t.text } : { kind: "plain", text: m[2] ?? m[1] };
  }),
);
</script>

<template>
  <template v-for="(p, i) in parts" :key="i">
    <Term v-if="p.kind === 'term'" :title="p.title" :text="p.def">{{ p.shown }}</Term>
    <template v-else>{{ p.text }}</template>
  </template>
</template>
