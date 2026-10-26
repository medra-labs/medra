<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import { Bell, BookOpen, Check, Dumbbell, Moon, Sparkles, Wallet } from "@lucide/vue";
import { lang } from "../i18n";

// One bet told as a short looping scene, so it reads at a glance: agents work while you are away, an app grows out of
// a request, and a week where Medra notices a habit and speaks first. Every scene shares one loop length.
const props = defineProps<{ kind: "agents" | "app" | "habit"; active?: boolean }>();

// At rest a scene holds its clearest frame, like a picture. It plays from the start while `active` (the card is
// hovered) and, on a screen with no hover, while it is in view. When it stops it finishes the loop and rests again.
const LOOP = 7000;
const POSTER = { agents: 5600, app: 5600, habit: 4900 } as const;
const root = ref<HTMLElement>();
const inView = ref(false);
let rest: number | undefined;
const anims = () => root.value?.getAnimations({ subtree: true }) ?? [];
function hold(at: number) {
  for (const a of anims()) {
    a.currentTime = at;
    a.pause();
  }
}
function play() {
  clearTimeout(rest);
  for (const a of anims()) {
    if (a.playState !== "running") a.currentTime = 0;
    a.play();
  }
}
// Leaving, the moving scene gives way at once: a quick fade, the picture back, and in again.
const swapping = ref(false);
function settle() {
  clearTimeout(rest);
  swapping.value = true;
  rest = window.setTimeout(() => {
    hold(POSTER[props.kind]);
    swapping.value = false;
  }, 340);
}
// A touch screen has no hover, so there the scene plays while it is in view.
const noHover = window.matchMedia("(pointer: coarse)").matches;
const playing = computed(() => (noHover ? inView.value : !!props.active));
watch(playing, (on) => (on ? play() : settle()));
let seen: IntersectionObserver | undefined;
onMounted(() => {
  // The CSS animations exist only once styles are applied, two frames in.
  requestAnimationFrame(() => requestAnimationFrame(() => { if (!playing.value) hold(POSTER[props.kind]); else play(); }));
  if (noHover && root.value) {
    seen = new IntersectionObserver(([e]) => (inView.value = e.isIntersecting), { threshold: 0.6 });
    seen.observe(root.value);
  }
});
onUnmounted(() => {
  clearTimeout(rest);
  seen?.disconnect();
});

const words = computed(() =>
  lang.value === "es"
    ? { done: "Hecho", ask: "Una app para mis entrenos", app: "Entrenos", days: ["L", "M", "X", "J", "V", "S", "D"], leave: "Sal en 15 min" }
    : { done: "Done", ask: "An app for my workouts", app: "Workouts", days: ["M", "T", "W", "T", "F", "S", "S"], leave: "Leave in 15 min" },
);
const bars = [0.55, 0, 0.8, 0, 0.6, 1, 0];
</script>

<template>
  <div ref="root" class="scene" :class="[kind, { swapping }]" aria-hidden="true">
    <div v-if="kind === 'agents'" class="phone">
      <span class="away"><Moon :size="16" :stroke-width="2" /></span>
      <span class="agent a1"><BookOpen :size="22" :stroke-width="1.75" /><i /></span>
      <span class="agent a2">
        <svg class="ring" viewBox="0 0 64 64"><circle cx="32" cy="32" r="29" /></svg>
        <Dumbbell :size="22" :stroke-width="1.75" /><i />
      </span>
      <span class="agent a3"><Wallet :size="22" :stroke-width="1.75" /><i /></span>
      <span class="toast"><Check :size="16" :stroke-width="2.25" />{{ words.done }}</span>
    </div>

    <div v-else-if="kind === 'app'" class="make">
      <span class="ask"><span v-for="(w, k) in words.ask.split(' ')" :key="k" class="word" :style="{ animationDelay: 0.3 + k * 0.16 + 's' }">{{ w }}</span></span>
      <span class="spark"><Sparkles :size="20" :stroke-width="1.75" /></span>
      <div class="mini">
        <b>{{ words.app }}</b>
        <div class="bars">
          <span v-for="(h, k) in bars" :key="k" :style="{ '--h': h, animationDelay: k * 0.07 + 's' }" />
        </div>
      </div>
    </div>

    <div v-else class="week">
      <svg class="link" viewBox="0 0 700 120" preserveAspectRatio="none"><path d="M150 100 C 190 30, 310 30, 350 100" /></svg>
      <span class="ping"><Bell :size="14" :stroke-width="2.25" />{{ words.leave }}</span>
      <div v-for="(d, k) in words.days" :key="k" class="day" :class="{ tue: k === 1, thu: k === 3 }">
        <i class="spot" />
        <b>{{ d }}</b>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* One loop for every scene; each beat is a share of it. */
.scene { transition: opacity 0.34s ease, filter 0.34s ease, transform 0.34s ease; }
.scene.swapping { opacity: 0; filter: blur(6px); transform: scale(0.97); }
.scene { --loop: 7s; --spring: cubic-bezier(0.2, 0.9, 0.3, 1.25); position: relative; width: 100%; height: 100%; display: grid; place-items: center; }

/* Agents: you leave (moon), one agent works (its ring fills), a "done" rises. */
.phone { position: relative; width: 150px; height: 250px; border-radius: 30px; border: 2px solid color-mix(in srgb, var(--fg) 14%, transparent); display: flex; flex-direction: column; align-items: center; justify-content: flex-start; padding-top: 52px; gap: 14px; overflow: hidden; }
.away { position: absolute; top: 12px; right: 14px; color: var(--fg2); animation: away var(--loop) ease-in-out infinite; }
@keyframes away { 0%, 6% { opacity: 0; transform: translateY(-6px); } 14%, 56% { opacity: 1; transform: none; } 62%, 100% { opacity: 0; } }
.agent { position: relative; width: 50px; height: 50px; border-radius: 50%; background: var(--logo-a); color: #fff; display: grid; place-items: center; }
.agent i { position: absolute; right: -4px; bottom: -4px; width: 19px; height: 19px; border-radius: 50%; background: var(--logo-b); }
.a1, .a3 { animation: rest var(--loop) ease-in-out infinite; }
@keyframes rest { 0%, 14% { opacity: 1; } 22%, 70% { opacity: 0.35; } 80%, 100% { opacity: 1; } }
.a2 { animation: work var(--loop) var(--spring) infinite; }
@keyframes work { 0%, 16% { transform: scale(1); } 22%, 62% { transform: scale(1.18); } 70%, 100% { transform: scale(1); } }
.ring { position: absolute; inset: -9px; width: calc(100% + 18px); height: calc(100% + 18px); transform: rotate(-90deg); }
.ring circle { fill: none; stroke: var(--logo-b); stroke-width: 4; stroke-linecap: round; stroke-dasharray: 183; stroke-dashoffset: 183; animation: fill var(--loop) ease-in-out infinite; }
@keyframes fill { 0%, 20% { stroke-dashoffset: 183; opacity: 0; } 25% { stroke-dashoffset: 160; opacity: 1; } 60% { stroke-dashoffset: 0; opacity: 1; } 68%, 100% { stroke-dashoffset: 0; opacity: 0; } }
.toast { position: absolute; top: 10px; display: flex; align-items: center; gap: 6px; padding: 7px 12px; border-radius: 999px; background: var(--fg); color: var(--ground); font-size: 13px; font-weight: 600; animation: toast var(--loop) var(--spring) infinite; }
@keyframes toast { 0%, 60% { opacity: 0; transform: translateY(-30px) scale(0.9); } 68%, 88% { opacity: 1; transform: none; } 96%, 100% { opacity: 0; transform: translateY(-10px); } }

/* An app from a request: the words type in, a spark, the app grows and its bars rise. */
.make { position: relative; width: 100%; height: 100%; display: grid; place-items: center; }
.ask { position: absolute; top: 22%; right: 6%; max-width: 88%; padding: 10px 14px; border-radius: 18px 18px 6px 18px; background: var(--logo-a); color: #fff; font-size: 14px; animation: ask var(--loop) var(--spring) infinite; }
/* The request arrives word by word, each one easing in from a soft blur; the bubble keeps its size from the start. */
.ask { white-space: nowrap; }
.word:last-child { margin-right: 0; }
.word { display: inline-block; margin-right: 0.28em; animation: word var(--loop) ease-out infinite backwards; }
@keyframes ask { 0% { opacity: 0; transform: translateY(10px) scale(0.95); } 4%, 36% { opacity: 1; transform: none; } 44%, 100% { opacity: 0; transform: translateY(-24px) scale(0.85); } }
@keyframes word { 0% { opacity: 0; filter: blur(6px); transform: translateY(4px); } 6%, 100% { opacity: 1; filter: blur(0); transform: none; } }
.spark { position: absolute; top: 46%; color: var(--logo-a); animation: spark var(--loop) ease-out infinite; }
@keyframes spark { 0%, 36% { opacity: 0; transform: scale(0.4) rotate(0); } 42% { opacity: 1; transform: scale(1.3) rotate(20deg); } 50%, 100% { opacity: 0; transform: scale(0.6) rotate(40deg); } }
.mini { width: 78%; padding: 16px; border-radius: 20px; background: var(--surface); box-shadow: 0 6px 22px rgb(0 0 0 / 0.08); animation: grow var(--loop) var(--spring) infinite; }
.mini b { font-size: 15px; }
@keyframes grow { 0%, 42% { opacity: 0; transform: scale(0.6); } 50%, 90% { opacity: 1; transform: none; } 97%, 100% { opacity: 0; transform: scale(0.96); } }
.bars { display: flex; align-items: flex-end; gap: 7px; height: 90px; margin-top: 12px; }
.bars span { flex: 1; height: max(4px, calc(var(--h) * 100%)); border-radius: 6px; background: var(--logo-a); transform-origin: bottom; animation: rise var(--loop) var(--spring) infinite backwards; }
.bars span:nth-child(6) { background: var(--logo-b); }
@keyframes rise { 0%, 46% { transform: scaleY(0); } 56%, 100% { transform: scaleY(1); } }

/* The notice hangs from Thursday by a thin stem, so it reads as that day's. */
.ping::after { content: ""; position: absolute; top: 100%; left: 50%; width: 2px; height: 50px; margin-left: -1px; background: color-mix(in srgb, var(--fg) 25%, transparent); }
/* A habit noticed: Tuesday lights, Thursday lights, the two join, and next Thursday Medra speaks first. */
.week { position: relative; display: grid; grid-template-columns: repeat(7, 1fr); width: 100%; height: 100%; align-items: end; }
.day { display: flex; flex-direction: column; align-items: center; gap: 10px; padding-bottom: 8px; }
.day b { font-size: 13px; font-weight: 500; color: var(--fg2); }
.spot { position: relative; width: 16px; height: 16px; border-radius: 50%; background: color-mix(in srgb, var(--fg) 10%, transparent); margin-bottom: 40px; }
.tue .spot { animation: light var(--loop) var(--spring) infinite; }
.thu .spot { animation: lightThu var(--loop) var(--spring) infinite; }
@keyframes lightThu { 0%, 21% { background: color-mix(in srgb, var(--fg) 10%, transparent); transform: scale(1); } 27% { background: var(--logo-a); transform: scale(1.35); } 33%, 88% { background: var(--logo-a); transform: scale(1.15); } 96%, 100% { background: color-mix(in srgb, var(--fg) 10%, transparent); transform: scale(1); } }
@keyframes light { 0%, 8% { background: color-mix(in srgb, var(--fg) 10%, transparent); transform: scale(1); box-shadow: 0 0 0 0 color-mix(in srgb, var(--logo-a) 40%, transparent); } 14% { background: var(--logo-a); transform: scale(1.35); box-shadow: 0 0 0 10px transparent; } 20%, 88% { background: var(--logo-a); transform: scale(1.15); } 96%, 100% { background: color-mix(in srgb, var(--fg) 10%, transparent); transform: scale(1); } }
.link { position: absolute; left: 0; bottom: 72px; width: 100%; height: 70px; overflow: visible; }
.link path { fill: none; stroke: var(--logo-b); stroke-width: 3; stroke-linecap: round; stroke-dasharray: 300; stroke-dashoffset: 300; animation: join var(--loop) ease-in-out infinite; vector-effect: non-scaling-stroke; }
@keyframes join { 0%, 32% { stroke-dashoffset: 300; opacity: 1; } 46%, 88% { stroke-dashoffset: 0; opacity: 1; } 96%, 100% { opacity: 0; } }
.ping { position: absolute; bottom: 150px; left: 50%; display: flex; align-items: center; gap: 5px; padding: 7px 12px; border-radius: 999px; background: var(--fg); color: var(--ground); font-size: 13px; font-weight: 600; white-space: nowrap; animation: ping var(--loop) var(--spring) infinite; }
@keyframes ping { 0%, 52% { opacity: 0; transform: translate(-50%, -16px) scale(0.9); } 60%, 88% { opacity: 1; transform: translate(-50%, 0); } 96%, 100% { opacity: 0; transform: translate(-50%, -6px); } }

@media (prefers-reduced-motion: reduce) {
  .scene * { animation: none !important; }
  .toast, .mini, .ping { opacity: 1; transform: none; }
  .ask, .spark { display: none; }
  .ring circle, .link path { stroke-dashoffset: 0; }
  .tue .spot, .thu .spot { background: var(--logo-a); }
  .bars span { transform: none; }
}
</style>
