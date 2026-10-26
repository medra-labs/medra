<script setup lang="ts">
import { computed, onMounted, onUnmounted, provide, ref } from "vue";
import { Play } from "@lucide/vue";
import Phone from "./Phone.vue";
import PageView from "./PageView.vue";
import { scenarios } from "../scenarios";
import { lang } from "../i18n";

// The demo's screens as a sideways walk: the section holds still while the page scrolls, and the scroll moves a row of
// phones across. The one in the middle is full size, the others step back. Where people ask for less motion the row is
// a plain sideways scroll instead.
const shots = [
  { id: "rain", step: 1, es: "Te avisa de la lluvia antes de salir", en: "It warns you about the rain before you leave" },
  { id: "hire", step: 2, es: "Contratas un agente para una tarea", en: "You hire an agent for one job" },
  { id: "genui", step: 3, es: "Una pantalla hecha para cada petición", en: "A screen made for each request" },
  { id: "miniapp", step: 2, es: "Una app tuya, hecha al pedirla", en: "An app of your own, made on request" },
];
const screens = computed(() =>
  shots.map((s) => {
    const scenario = scenarios.find((x) => x.id === s.id)!;
    return { ...s, at: scenario.steps[Math.min(s.step, scenario.steps.length - 1)], label: lang.value === "es" ? s.es : s.en };
  }),
);
const words = computed(() =>
  lang.value === "es"
    ? { title: "Así podría ser", cta: "Pruébala tú", note: "Una demo con datos de ejemplo" }
    : { title: "How it could be", cta: "Try it yourself", note: "A demo with sample data" },
);
// The walk ends on one more stop: the invitation to the demo.
const stops = shots.length + 1;

provide("tapTo", ref<number | null>(null));

const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
const section = ref<HTMLElement>();
const track = ref<HTMLElement>();
const progress = ref(0);
const shift = ref(0);
let frame = 0;
function measure() {
  frame = 0;
  const box = section.value?.getBoundingClientRect();
  const row = track.value;
  if (!box || !row) return;
  const span = box.height - innerHeight;
  progress.value = span > 0 ? Math.min(1, Math.max(0, -box.top / span)) : 0;
  shift.value = Math.max(0, row.scrollWidth - innerWidth);
}
const onScroll = () => (frame ||= requestAnimationFrame(measure));
onMounted(() => {
  if (calm) return;
  measure();
  addEventListener("scroll", onScroll, { passive: true });
  addEventListener("resize", onScroll);
});
onUnmounted(() => {
  removeEventListener("scroll", onScroll);
  removeEventListener("resize", onScroll);
  cancelAnimationFrame(frame);
});

// How far each phone is from the middle, in phones: 0 is centred.
function away(i: number) {
  return Math.abs(progress.value * (stops - 1) - i);
}
function look(i: number) {
  if (calm) return {};
  const d = Math.min(1, away(i));
  return { transform: `scale(${1 - d * 0.14})`, opacity: String(1 - d * 0.55) };
}
</script>

<template>
  <section ref="section" class="screens" :class="{ calm }" :style="{ height: calm ? 'auto' : `${stops * 45 + 60}vh` }">
    <div class="stick">
      <header class="head">
        <h2>{{ words.title }}</h2>
      </header>
      <div ref="track" class="row" :style="calm ? {} : { transform: `translateX(${-progress * shift}px)` }">
        <figure v-for="(s, i) in screens" :key="s.id" class="shot" :style="look(i)">
          <div class="frame">
            <Phone :time="s.at.time" :aurora="s.at.aurora ?? false" fast :badges="s.at.badges"><PageView :page="s.at.page" /></Phone>
          </div>
          <figcaption>{{ s.label }}</figcaption>
        </figure>
        <figure class="shot try" :style="look(shots.length)">
          <a class="invite" href="#demo">
            <span class="play"><Play :size="34" :stroke-width="1.75" /></span>
            <b>{{ words.cta }}</b>
            <span>{{ words.note }}</span>
          </a>
        </figure>
      </div>
      <div class="dots" aria-hidden="true">
        <i v-for="i in stops" :key="i" :class="{ on: away(i - 1) < 0.5 }" />
      </div>
    </div>
  </section>
</template>

<style scoped>
.screens { position: relative; margin: 40px 0; }
.stick { position: sticky; top: 0; height: 100vh; display: flex; flex-direction: column; justify-content: center; gap: 18px; overflow: hidden; }
.head { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 0 4px; }
.head h2 { margin: 0; }
/* The row starts with its first phone in the middle and ends with the last one there. */
.row { display: flex; gap: 40px; padding: 0 calc(50vw - 160px); width: max-content; will-change: transform; }
.shot { margin: 0; width: 320px; display: flex; flex-direction: column; align-items: center; gap: 14px; transform-origin: center 40%; transition: transform 0.25s ease-out, opacity 0.25s ease-out; pointer-events: none; user-select: none; }
.frame { width: 100%; }
.frame :deep(.phone) { width: 100%; }
.frame :deep(.screen) { height: min(540px, 60vh); min-height: 0; }
figcaption { font-size: 16px; font-weight: 500; text-align: center; text-wrap: balance; max-width: 280px; }
.try { pointer-events: auto; }
.invite { width: 100%; height: min(560px, calc(60vh + 20px)); border-radius: 44px; border: 2px dashed color-mix(in srgb, var(--fg) 22%, transparent); display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; color: var(--fg); text-decoration: none; transition: background 0.3s, border-color 0.3s; }
.invite:hover { background: var(--surface); border-color: var(--logo-a); }
.invite .play { width: 84px; height: 84px; border-radius: 50%; display: grid; place-items: center; background: var(--logo-a); color: #fff; margin-bottom: 8px; transition: transform 0.4s cubic-bezier(0.2, 0.9, 0.3, 1.25); }
.invite .play :deep(svg) { margin-left: 4px; }
.invite:hover .play { transform: scale(1.08); }
.invite b { font-size: 20px; font-weight: 600; }
.invite > span:last-child { font-size: 14px; color: var(--fg2); }
.pill { display: inline-flex; align-items: center; gap: 8px; padding: 9px 16px; border-radius: 999px; font-size: 14px; font-weight: 500; text-decoration: none; background: var(--surface); color: var(--fg); transition: background 0.3s; }
.pill:hover { background: var(--raised); }
.dots { display: flex; justify-content: center; gap: 8px; }
.dots i { width: 7px; height: 7px; border-radius: 50%; background: color-mix(in srgb, var(--fg) 18%, transparent); transition: width 0.3s, background 0.3s; }
.dots i.on { width: 22px; border-radius: 4px; background: var(--fg); }
/* The row lives inside the landing's column, so it breaks out to the full width of the window. */
.stick { width: 100vw; margin-left: calc(50% - 50vw); padding: 0 max(16px, calc(50vw - 520px)); box-sizing: border-box; }
.row { margin-left: calc(-1 * max(16px, calc(50vw - 520px))); }
.calm .stick { position: static; height: auto; }
.calm .row { overflow-x: auto; scroll-snap-type: x mandatory; width: auto; padding-bottom: 12px; }
.calm .shot { scroll-snap-align: center; }
.calm .dots { display: none; }
@media (max-width: 640px) {
  .row { gap: 20px; padding: 0 calc(50vw - 130px); }
  .shot { width: 260px; }
  .invite { height: min(480px, calc(56vh + 20px)); }
  .frame :deep(.screen) { height: min(460px, 56vh); }
}
</style>
