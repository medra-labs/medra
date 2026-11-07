<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from "vue";
import { Check, Copy, Search, X } from "@lucide/vue";
import index from "@medra/contract/library/index.json";
import { icons } from "../icons";
import { lang } from "../i18n";
import LibraryPhone from "./LibraryPhone.vue";

// The library of what Medra can add (docs/plans/library.md), read from the same index the agent reads. It is not linked from
// the landing: it is reached at #biblioteca while the web is not published.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the header band is as wide as the window
  scrollTo({ top: 0, behavior: "instant" });
});
onUnmounted(() => (document.body.style.overflow = ""));

type Entry = (typeof index)["entries"][number];

const copy = {
  es: {
    title: "Biblioteca",
    lead: "Lo que Medra puede añadir a tu móvil. Cada cosa se hace con lo que tú nombras y se queda en tu servidor.",
    search: "Buscar",
    unlocks: "Qué te da",
    slots: "Eliges",
    needs: "Necesita",
    empty: "Nada con esa palabra.",
    close: "Cerrar",
    reads: "Lee",
    copied: "Copiado",
    copy: "Copiar",
    count: (n: number) => (n === 1 ? "1 cosa" : `${n} cosas`),
  },
  en: {
    title: "Library",
    lead: "What Medra can add to your phone. Each one is made from what you name and stays on your server.",
    search: "Search",
    unlocks: "What you get",
    slots: "You choose",
    needs: "Needs",
    empty: "Nothing with that word.",
    close: "Close",
    reads: "Reads",
    copied: "Copied",
    copy: "Copy",
    count: (n: number) => (n === 1 ? "1 thing" : `${n} things`),
  },
};
const c = computed(() => copy[lang.value]);

const query = ref("");
const openId = ref("");
const current = computed(() => index.entries.find((e) => e.id === openId.value));
const askFor = (e: Entry) => (lang.value === "es" ? `Hazme: ${nameOf(e).toLowerCase()}` : `Make me: ${nameOf(e).toLowerCase()}`);
const copied = ref(false);
const copyText = async (text: string) => {
  await navigator.clipboard?.writeText(text).catch(() => {});
  copied.value = true;
  setTimeout(() => (copied.value = false), 1600);
};

// The sheet is born from its tile (elastic-ui's DialogMorph): its box travels from the tile's edges to the centre and takes
// the dialog's size, its real size and not a scale; the content is laid out at the final size from the start and uncovered
// by the box's edge. Closing goes back to the tile, the shorter way.
type Box = { left: number; top: number; width: number; height: number; radius: number };
const tileBox = ref<Box>({ left: 0, top: 0, width: 0, height: 0, radius: 28 });
const box = ref<Box>(tileBox.value);
const live = ref(false); // the box has reached its place
const final = (): Box => {
  const narrow = innerWidth <= 720;
  const width = Math.min(900, innerWidth - 40);
  const height = narrow ? Math.min(innerHeight - 40, 760) : 520;
  return { left: (innerWidth - width) / 2, top: (innerHeight - height) / 2, width, height, radius: 32 };
};
const finalSize = ref({ width: 900, height: 520 });
let tileEl: HTMLElement | null = null;
const measureTile = (): Box => {
  const r = tileEl!.getBoundingClientRect();
  return { left: r.left, top: r.top, width: r.width, height: r.height, radius: 28 };
};
const openSheet = async (id: string, ev: Event) => {
  tileEl = ev.currentTarget as HTMLElement;
  tileBox.value = measureTile();
  box.value = tileBox.value;
  live.value = false;
  openId.value = id;
  document.body.style.overflow = "hidden";
  await nextTick();
  requestAnimationFrame(() =>
    requestAnimationFrame(() => {
      box.value = final();
      finalSize.value = { width: box.value.width, height: box.value.height };
      live.value = true;
    }),
  );
};
const closeSheet = () => {
  if (!openId.value || !live.value) return;
  live.value = false;
  if (tileEl) box.value = measureTile();
  setTimeout(() => {
    openId.value = "";
    document.body.style.overflow = "auto";
  }, 300);
};
const onKey = (ev: KeyboardEvent) => ev.key === "Escape" && closeSheet();
onMounted(() => addEventListener("keydown", onKey));
onUnmounted(() => removeEventListener("keydown", onKey));
const hues = [265, 200, 150, 25, 330, 80, 230, 10];
const nameOf = (e: Entry) => (e.name as Record<string, string>)[lang.value] ?? e.name.en;
const shown = computed(() => {
  const words = query.value.toLowerCase().split(/\s+/).filter(Boolean);
  if (!words.length) return index.entries;
  return index.entries.filter((e) => {
    const text = [...Object.values(e.name), e.summary, ...e.unlocks, ...e.fits].join(" ").toLowerCase();
    return words.every((w) => text.includes(w));
  });
});
</script>

<template>
  <div class="library">
    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
      <label class="find">
        <Search :size="18" />
        <input v-model="query" type="search" :placeholder="c.search" :aria-label="c.search" />
        <span class="n">{{ c.count(shown.length) }}</span>
      </label>
    </section>

    <p v-if="!shown.length" class="empty">{{ c.empty }}</p>
    <ul v-else class="grid">
      <li v-for="(e, i) in shown" :key="e.id" class="piece" :style="{ '--pv': `oklch(0.7 0.14 ${hues[i % hues.length]})` }">
        <button class="stage" type="button" @click="openSheet(e.id, $event)">
          <LibraryPhone :id="e.id" class="shot" />
        </button>
        <div class="meta">
          <span class="ic"><component :is="icons[e.icon]" :size="16" /></span>
          <h2>{{ nameOf(e) }}</h2>
        </div>
        <p class="sum">{{ e.summary }}</p>
      </li>
    </ul>

    <div v-if="current" class="veil" :class="{ on: live }" @click.self="closeSheet">
      <section
        class="sheet" :class="{ live }" role="dialog" aria-modal="true" :aria-label="nameOf(current)"
        :style="{ left: box.left + 'px', top: box.top + 'px', width: box.width + 'px', height: box.height + 'px', borderRadius: box.radius + 'px' }"
      >
        <div class="inner" :style="{ width: finalSize.width + 'px', height: finalSize.height + 'px' }">
          <div class="art" :style="{ '--pv': `oklch(0.7 0.14 ${hues[index.entries.indexOf(current) % hues.length]})` }"><LibraryPhone :id="current.id" /></div>
          <div class="info">
            <div class="head"><span class="mark"><component :is="icons[current.icon]" :size="24" /></span><h2>{{ nameOf(current) }}</h2></div>
            <p class="lede">{{ current.summary }}</p>
            <ul class="facts">
              <li v-if="current.slots.length">{{ c.slots }}: {{ current.slots.map((s) => s.label.toLowerCase()).join(", ") }}</li>
              <li v-if="current.reads.length && current.reads.join() !== 'Its own data'">{{ c.reads }}: {{ current.reads.join(", ").toLowerCase() }}</li>
              <li v-if="current.keeps.length">{{ current.keeps.join(", ") }}</li>
              <li v-if="current.needs.length">{{ c.needs }}: {{ current.needs.join(", ") }}</li>
            </ul>
            <div class="say">
              <span class="phrase">{{ askFor(current) }}</span>
              <button class="copy" type="button" :aria-label="copied ? c.copied : c.copy" :title="copied ? c.copied : c.copy" @click="copyText(askFor(current))">
                <Transition name="swap" mode="out-in"><Check v-if="copied" key="ok" :size="18" /><Copy v-else key="copy" :size="18" /></Transition>
              </button>
            </div>
          </div>
        </div>
        <button class="x" type="button" :aria-label="c.close" @click="closeSheet"><X :size="20" /></button>
      </section>
    </div>
  </div>
</template>

<style scoped>
.library { max-width: 1120px; margin: 0 auto; padding: 0 16px 96px; }
.intro { padding: 40px 0 32px; }
.intro h1 { font-size: clamp(36px, 6vw, 60px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 16px; }
.intro p { font-size: 19px; line-height: 1.5; color: var(--fg2); margin: 0 0 28px; max-width: 620px; }
.find { display: flex; align-items: center; gap: 10px; max-width: 460px; padding: 12px 16px; border-radius: 999px; background: var(--surface); color: var(--fg2); }
.find input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font: inherit; font-size: 16px; color: var(--fg); }
.find input::placeholder { color: var(--muted); }
.n { font-size: 13px; color: var(--muted); white-space: nowrap; }
.empty { color: var(--fg2); padding: 40px 0; }
.grid { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 32px 20px; align-items: start; }
.piece { display: flex; flex-direction: column; gap: 10px; }
.stage { display: block; width: 100%; height: 440px; overflow: hidden; padding: 28px 0 0; border: 0; border-radius: 28px; cursor: pointer; background: color-mix(in srgb, var(--pv) 13%, var(--surface)); transition: transform 0.18s ease; }
.stage:hover { transform: translateY(-3px); }
.stage:focus-visible { outline: 2px solid var(--pv); outline-offset: 3px; }
.shot { transform: scale(0.82); }
.meta { display: flex; align-items: center; gap: 8px; padding: 0 6px; }
.ic { display: grid; place-items: center; color: var(--pv); }
.meta h2 { font-size: 17px; line-height: 1.2; letter-spacing: -0.01em; margin: 0; }
.sum { font-size: 14px; line-height: 1.45; color: var(--fg2); margin: 0; padding: 0 6px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
@media (max-width: 520px) { .grid { grid-template-columns: 1fr 1fr; gap: 22px 12px; } .stage { border-radius: 22px; height: 330px; } .shot { transform: scale(0.66); } }
.veil { position: fixed; inset: 0; z-index: 50; background: transparent; transition: background-color 0.3s ease; }
.veil.on { background: color-mix(in srgb, #000 40%, transparent); }
.sheet { position: fixed; overflow: hidden; background: var(--ground); transition: left 0.48s var(--ease), top 0.48s var(--ease), width 0.48s var(--ease), height 0.48s var(--ease), border-radius 0.48s var(--ease); }
.sheet:not(.live) { transition-duration: 0.28s; }
.inner { position: absolute; left: 0; top: 0; display: grid; grid-template-columns: minmax(0, 380px) minmax(0, 1fr); opacity: 0; filter: blur(2px); transition: opacity 0.2s ease, filter 0.2s ease; }
.sheet.live .inner { opacity: 1; filter: none; transition: opacity 0.35s ease 0.18s, filter 0.35s ease 0.18s; }
.x { position: absolute; top: 14px; right: 14px; z-index: 1; display: grid; place-items: center; width: 38px; height: 38px; border: 0; border-radius: 50%; background: transparent; color: var(--fg2); cursor: pointer; opacity: 0; transition: opacity 0.3s ease 0.2s, background-color 0.15s ease; }
.sheet.live .x { opacity: 1; }
.x:hover { background: var(--surface); }
.art { display: flex; align-items: flex-end; justify-content: center; padding: 36px 0 0; background: color-mix(in srgb, var(--pv) 16%, var(--surface)); overflow: hidden; }
.info { padding: 44px 36px 32px; display: flex; flex-direction: column; gap: 22px; min-width: 0; }
.head { display: flex; align-items: center; gap: 14px; padding-right: 44px; }
.mark { display: grid; place-items: center; flex: none; width: 52px; height: 52px; border-radius: 16px; background: color-mix(in srgb, var(--pv) 22%, var(--surface)); color: var(--pv); }
.head h2 { font-size: 28px; letter-spacing: -0.03em; line-height: 1.1; margin: 0; }
.lede { font-size: 16px; line-height: 1.55; color: var(--fg2); margin: 0; }
.facts { list-style: none; margin: 0; padding: 0; display: grid; gap: 8px; }
.facts li { font-size: 14px; line-height: 1.45; color: var(--fg2); }
.say { margin-top: auto; display: flex; align-items: center; gap: 8px; padding: 6px 6px 6px 18px; border-radius: 999px; background: var(--surface); }
.phrase { flex: 1; min-width: 0; font-size: 14px; color: var(--fg); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.copy { display: grid; place-items: center; flex: none; width: 38px; height: 38px; border: 0; border-radius: 50%; background: transparent; color: var(--fg2); cursor: pointer; transition: background-color 0.15s ease; }
.copy:hover { background: color-mix(in srgb, var(--fg) 8%, transparent); }
.swap-enter-active, .swap-leave-active { transition: opacity 0.18s ease, filter 0.18s ease; }
.swap-enter-from, .swap-leave-to { opacity: 0; filter: blur(2px); }
@media (max-width: 720px) { .inner { grid-template-columns: 1fr; grid-template-rows: 300px 1fr; } .art { padding-top: 24px; } .info { padding: 24px; } }
@media (prefers-reduced-motion: reduce) { .sheet, .inner, .veil { transition-duration: 0.01s; } }
</style>
