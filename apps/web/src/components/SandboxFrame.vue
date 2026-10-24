<script setup lang="ts">
import type { Piece } from "@medra/contract";
import { computed, onMounted, onUnmounted, ref } from "vue";
import shell from "../../../../packages/contract/sandbox/shell.html?raw";
import css from "../../../../packages/contract/sandbox/medra.css?raw";
import bridge from "../../../../packages/contract/sandbox/bridge.js?raw";

// A free-form part in the web demo: the same shell, stylesheet and bridge as on the phone, in an iframe sandboxed to
// scripts only (no same origin, so no storage, no cookies, no reach into this page; no forms, popups or navigation of
// the top). The demo has no backend and grants nothing, so its policy allows no host and every tool is refused; the
// screen's variables live here, in memory.
const props = defineProps<{ piece: Extract<Piece, { type: "sandbox" }> }>();
const frame = ref<HTMLIFrameElement | null>(null);
const vars: Record<string, unknown> = {};
const dark = typeof window !== "undefined" && window.matchMedia?.("(prefers-color-scheme: dark)").matches;
const reduced = typeof window !== "undefined" && window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
const lang = typeof navigator !== "undefined" ? navigator.language : "en";

const doc = computed(() =>
  shell
    .replace("{{theme}}", dark ? "dark" : "light")
    .replace("{{motion}}", reduced ? "reduced" : "full")
    .replace("{{lang}}", lang.replace(/[^\w-]/g, "").slice(0, 16))
    .replace("{{hosts}}", "")
    .replace("{{connect}}", "'none'")
    .replace("{{css}}", css)
    .replace("{{bridge}}", bridge)
    .replace("{{fragment}}", props.piece.html),
);
const height = computed(() => (props.piece.layout === "full" ? "min(640px, 82vh)" : `${props.piece.height ?? 240}px`));

function context() {
  return { app: null, params: {}, data: { summary: {}, entries: [] }, words: {}, vars, grants: [], theme: dark ? "dark" : "light", reducedMotion: reduced, sound: false, locale: lang, lang: lang.split("-")[0] };
}

function onMessage(e: MessageEvent) {
  if (!frame.value || e.source !== frame.value.contentWindow || typeof e.data !== "string" || e.data.length > 200_000) return;
  let msg: { id?: number; op?: string; args?: { name?: string; value?: unknown } };
  try {
    msg = JSON.parse(e.data);
  } catch {
    return;
  }
  if (typeof msg.id !== "number") return;
  const reply = (body: object) => frame.value?.contentWindow?.postMessage(JSON.stringify({ id: msg.id, ...body }), "*");
  switch (msg.op) {
    case "hello":
      return reply({ ok: true, context: context() });
    case "set":
      if (typeof msg.args?.name === "string") vars[msg.args.name] = msg.args.value;
      return reply({ ok: true });
    case "haptic":
    case "bell":
    case "awake":
    // The demo keeps no drafts: what is typed in a part lives as long as the part does.
    case "draft":
      return reply({ ok: true });
    case "image":
      // No backend to find a picture with: the part gets none and shows what it does without one.
      return reply({ ok: true, value: null });
    case "cap":
      // medra.ocr, medra.speak and the rest need a phone: in the demo they fail as unavailable (bridge.md).
      return reply({ ok: false, code: "unavailable", error: "the web demo has no phone to do this" });
    default:
      return reply({ ok: false, error: "the demo has no backend, so a part's tools are not there" });
  }
}
onMounted(() => window.addEventListener("message", onMessage));
onUnmounted(() => window.removeEventListener("message", onMessage));
</script>

<template>
  <iframe ref="frame" class="sandbox" :class="piece.layout ?? 'box'" sandbox="allow-scripts" referrerpolicy="no-referrer" :srcdoc="doc" :title="piece.title ?? ''" :style="{ height }" />
</template>

<style scoped>
.sandbox { display: block; width: 100%; border: 0; border-radius: 24px; background: transparent; color-scheme: normal; }
</style>
