<script setup lang="ts">
import { computed, h, onMounted, onUnmounted, ref, type FunctionalComponent } from "vue";
import { Check, Dumbbell, GlassWater, Square, Undo2, Wind } from "@lucide/vue";
import type { Piece } from "@medra/contract";
import { lang } from "../i18n";
import Term from "./Term.vue";
import BetWhy from "./BetWhy.vue";
import PieceView from "./PieceView.vue";

// "Software made for each person": first an answer that is a screen made for its question, then one app's life: a phone stays beside the steps while the page scrolls, and
// its screen turns into the step being read. On a phone each step carries its own small screen instead. Only what
// exists in the code is told as done.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the header band is as wide as the window
  scrollTo({ top: 0, behavior: "instant" });
});
onUnmounted(() => (document.body.style.overflow = ""));

// A text with its terms marked as [[word]], cut into the plain runs and the terms.
function parts(text: string) {
  return text.split(/\[\[(.+?)\]\]/).map((t, n) => ({ text: t, term: n % 2 === 1 }));
}

function meaning(terms: object, word: string) {
  return (terms as Record<string, string | undefined>)[word] ?? "";
}

const copy = {
  es: {
    back: "Medra",
    title: "Software a medida",
    lead: "Pides una app con tus palabras y Medra la hace para lo que necesitas, con sus datos en tu servidor y abierta a cambios cada vez que se lo pidas.",
    steps: [
      { key: "ask", title: "La pides con tus palabras", text: "También te la puede ofrecer Medra cuando ve que llevas algo a mano, y en los dos casos un [[planificador]] te pregunta solo lo que te toca decidir antes de que se haga nada.", terms: { planificador: "El modelo que lee lo que Medra sabe de ti, te pregunta lo que solo tú puedes decidir y propone un plan antes de que se construya nada." } },
      { key: "template", title: "Parte de una plantilla", text: "Cada app parte de una [[plantilla]] sacada de lo que hacen bien las mejores apps de su tipo, o de un lienzo en blanco cuando ninguna encaja.", terms: { plantilla: "Un punto de partida para un tipo de app, con sus pantallas y sus partes, que el constructor cambia o deja de lado según lo que pidas." } },
      { key: "ready", title: "Te llega probada", text: "El constructor la prueba con datos de ejemplo en claro y en oscuro, y te la entrega cuando ha pasado sus comprobaciones.", terms: {} },
      { key: "widget", title: "Su widget en el inicio", text: "Cada app puede tener su [[widget]] en el inicio de Medra o en el del móvil, en tres tamaños, junto a las apps que ya usas.", terms: { widget: "Una vista pequeña de una app que vive en la pantalla de inicio y se actualiza sola." } },
      { key: "versions", title: "La cambias cuando quieras", text: "Para cambiarla se lo pides con tus palabras y cada cambio guarda una [[versión]], así que puedes volver atrás sin tocar [[sus datos]].", terms: { versión: "El aspecto y la configuración de la app después de cada cambio, sin sus datos, que se quedan como estaban.", "sus datos": "Cada app guarda lo que apuntas en un almacén propio en tu servidor, que puedes leer o copiar, y una versión nueva de la app no lo toca." } },
      { key: "agents", title: "Tus agentes la usan", text: "Tus agentes también usan tus apps: pueden apuntar y leer en ellas, y tú eliges a cuáles llega cada uno.", terms: {} },
    ],
    ask: "Una app para beber agua",
    question: "¿Cuántos vasos al día quieres beber?",
    answers: ["6", "8", "10"],
    tiles: ["Agua", "Meditar", "Entreno", "Lienzo"],
    app: "Agua",
    tested: "Probada",
    liters: "1,2 L",
    of: "de 2 L",
    glasses: "6 vasos",
    versions: ["Inicial", "Más grande", "Con racha"],
    wants: "Medra quiere apuntar 250 ml en Agua",
    grant: ["Solo esta vez", "Siempre en Agua", "No"],
    gq: "¿Cómo voy con el agua esta semana?",
    gline: "No todo tiene que ser una app: si preguntas algo, la respuesta puede llegar como una pantalla hecha para esa pregunta, y lo que toques se abre en su propia página.",
    piece: { type: "compare", columns: ["Esta semana", "La pasada"], rows: [{ label: "Al día", values: ["1,6 L", "1,1 L"], better: "more" }, { label: "Días a tope", values: ["4", "2"], better: "more" }], verdict: ["Vas mejor que la semana pasada"] } as Piece,
  },
  en: {
    back: "Medra",
    title: "Software made to fit",
    lead: "You ask for an app in your own words and Medra makes it for what you need, with its data on your server and open to change whenever you ask.",
    steps: [
      { key: "ask", title: "You ask in your own words", text: "Medra can also offer it when it sees you keep track of something by hand, and either way a [[planner]] asks only what is yours to decide before anything is made.", terms: { planner: "The model that reads what Medra knows about you, asks what only you can decide and proposes a plan before anything is built." } },
      { key: "template", title: "It starts from a template", text: "Each app starts from a [[template]] drawn from what the best apps of its kind do well, or from a blank canvas when none fits.", terms: { template: "A starting point for a kind of app, with its screens and parts, which the builder changes or sets aside depending on what you ask." } },
      { key: "ready", title: "It arrives tested", text: "The builder tries it with sample data in light and dark, and hands it over once it has passed its checks.", terms: {} },
      { key: "widget", title: "Its widget on the home screen", text: "Each app can have its [[widget]] on Medra's home or on the phone's, in three sizes, next to the apps you already use.", terms: { widget: "A small view of an app that lives on the home screen and keeps itself up to date." } },
      { key: "versions", title: "You change it whenever you like", text: "To change it you ask in your own words and each change keeps a [[version]], so you can go back without touching [[its data]].", terms: { version: "The app's look and settings after each change, without its data, which stays as it was.", "its data": "Each app keeps what you log in a store of its own on your server, which you can read or copy, and a new version of the app does not touch it." } },
      { key: "agents", title: "Your agents use it", text: "Your agents use your apps too: they can log and read in them, and you choose which ones each agent reaches.", terms: {} },
    ],
    ask: "An app for drinking water",
    question: "How many glasses a day do you want to drink?",
    answers: ["6", "8", "10"],
    tiles: ["Water", "Meditate", "Workout", "Canvas"],
    app: "Water",
    tested: "Tested",
    liters: "1.2 L",
    of: "of 2 L",
    glasses: "6 glasses",
    versions: ["First", "Bigger", "With a streak"],
    wants: "Medra wants to log 250 ml in Water",
    grant: ["Just this once", "Always in Water", "No"],
    gq: "How am I doing with water this week?",
    gline: "Not everything has to be an app: when you ask something, the answer can come as a screen made for that question, and what you tap opens in a page of its own.",
    piece: { type: "compare", columns: ["This week", "Last week"], rows: [{ label: "Per day", values: ["1.6 L", "1.1 L"], better: "more" }, { label: "Days on target", values: ["4", "2"], better: "more" }], verdict: ["Better than last week"] } as Piece,
  },
};
const c = computed(() => copy[lang.value]);
const tileIcons = [GlassWater, Wind, Dumbbell, Square];

// One quiet screen per step, drawn once and used both in the phone that stays and above each step on a phone.
const Screen: FunctionalComponent<{ k: string }> = ({ k }) => {
  const w = c.value;
  const glasses = (filled: number) => h("div", { class: "cups" }, Array.from({ length: 8 }, (_, n) => h("i", { class: { on: n < filled } })));
  if (k === "ask")
    return h("div", { class: "scr ask" }, [
      h("span", { class: "bub me" }, w.ask),
      h("span", { class: "bub it" }, w.question),
      h("div", { class: "chips" }, w.answers.map((a, n) => h("span", { class: { on: n === 1 } }, a))),
    ]);
  if (k === "template")
    return h("div", { class: "scr tpl" }, [
      h("div", { class: "grid" }, w.tiles.map((t, n) => h("span", { class: { tile: true, pick: n === 0, blank: n === 3 } }, [h(tileIcons[n], { size: 22, "stroke-width": 1.75 }), t]))),
    ]);
  if (k === "ready")
    return h("div", { class: "scr app" }, [
      h("div", { class: "head" }, [h("b", w.app), h("span", { class: "ok" }, [h(Check, { size: 12, "stroke-width": 3 }), w.tested])]),
      h("div", { class: "amount" }, [h("b", w.liters), h("span", w.of)]),
      h("div", { class: "bar" }, [h("i")]),
      glasses(6),
      h("div", { class: "modes" }, [h("i", { class: "light" }), h("i", { class: "dark" })]),
    ]);
  if (k === "widget")
    return h("div", { class: "scr home" }, [
      h("div", { class: "widget" }, [h("span", [h(GlassWater, { size: 14, "stroke-width": 2 }), w.app]), h("b", w.liters), h("div", { class: "bar" }, [h("i")])]),
      h("div", { class: "icons" }, Array.from({ length: 12 }, () => h("i"))),
    ]);
  if (k === "agents")
    return h("div", { class: "scr ask" }, [
      h("span", { class: "bub it" }, w.wants),
      h("div", { class: "chips grant" }, w.grant.map((a, n) => h("span", { class: { on: n === 1 } }, a))),
    ]);
  return h("div", { class: "scr versions" }, [
    h("div", { class: "pills" }, w.versions.map((v, n) => h("span", { class: { on: n === 1 } }, [n === 1 ? h(Undo2, { size: 12, "stroke-width": 2.25 }) : null, v]))),
    h("div", { class: "card" }, [h("b", w.app), h("div", { class: "amount" }, [h("b", w.liters)]), glasses(6), h("span", { class: "kept" }, w.glasses)]),
  ]);
};

// The step being read is the one crossing the middle of the window.
const active = ref(0);
let watch: IntersectionObserver | undefined;
onMounted(() => {
  watch = new IntersectionObserver(
    (es) => es.forEach((e) => e.isIntersecting && (active.value = Number((e.target as HTMLElement).dataset.n))),
    { rootMargin: "-45% 0px -45% 0px" },
  );
  document.querySelectorAll<HTMLElement>(".software .step").forEach((el) => watch!.observe(el));
});
onUnmounted(() => watch?.disconnect());
</script>

<template>
  <div class="software">

    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
    </section>

    <BetWhy bet="software" />

    <!-- Before any app: an answer that is a screen made for the question, drawn with the demo's own piece. -->
    <section class="gen">
      <div class="gen-chat" aria-hidden="true">
        <span class="gen-q">{{ c.gq }}</span>
        <div class="gen-piece"><PieceView :piece="c.piece" /></div>
      </div>
      <p>{{ c.gline }}</p>
    </section>

    <div class="flow">
      <ol class="steps">
        <li v-for="(step, i) in c.steps" :key="step.key" class="step" :class="{ on: active === i }" :data-n="i">
          <div class="mini" aria-hidden="true"><Screen :k="step.key" /></div>
          <span class="num">{{ i + 1 }}</span>
          <h2>{{ step.title }}</h2>
          <!-- Each technical word explains itself where it is read (Term, after elastic-ui's). -->
          <p>
            <template v-for="(part, n) in parts(step.text)" :key="n"
              ><Term v-if="part.term" :title="part.text" :text="meaning(step.terms, part.text)">{{ part.text }}</Term
              ><template v-else>{{ part.text }}</template></template
            >
          </p>
        </li>
      </ol>
      <!-- The phone that stays: its screen comes into focus as the step changes (elastic-ui's blur-in). -->
      <div class="stay" aria-hidden="true">
        <div class="phone">
          <Transition name="swap" mode="out-in"><Screen :key="c.steps[active].key" :k="c.steps[active].key" /></Transition>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.software { max-width: 1040px; margin: 0 auto; padding: 0 16px 80px; }
.intro { padding: 72px 0 40px; }
.intro h1 { font-size: clamp(36px, 6vw, 64px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 20px; }
.intro p { font-size: 20px; line-height: 1.5; color: var(--fg2); margin: 0; }

/* The answer that is a screen: a question and its piece, with one line beside them. */
.gen { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 40px; align-items: center; padding: 8px 0 72px; }
.gen-chat { display: flex; flex-direction: column; gap: 12px; padding: 24px; border-radius: 28px; background: var(--surface); }
.gen-q { align-self: flex-end; max-width: 80%; padding: 10px 14px; border-radius: 18px 18px 6px 18px; background: var(--logo-a); color: #fff; font-size: 15px; line-height: 1.4; }
.gen-piece { padding: 16px; border-radius: 20px; background: var(--ground); pointer-events: none; }
.gen p { margin: 0; font-size: 20px; line-height: 1.5; color: var(--fg); }

/* The steps on one side, the phone held in the middle of the window on the other. */
.flow { display: grid; grid-template-columns: 1fr 320px; gap: 72px; align-items: start; }
.steps { list-style: none; margin: 0; padding: 0; }
.step { min-height: 62vh; display: flex; flex-direction: column; justify-content: center; opacity: 0.32; transition: opacity 0.45s ease; }
.step.on { opacity: 1; }
.step:last-child { min-height: 80vh; }
.num { width: 30px; height: 30px; border-radius: 50%; display: grid; place-items: center; font-size: 14px; font-weight: 600; background: var(--surface); color: var(--fg2); margin-bottom: 14px; transition: background 0.45s, color 0.45s; }
.step.on .num { background: var(--logo-a); color: #fff; }
.step h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 0 0 10px; }
.step p { font-size: 18px; line-height: 1.55; color: var(--fg2); margin: 0; max-width: 520px; }
.mini { display: none; }
.stay { position: sticky; top: calc(50vh - 290px + 28px); }
.phone { height: 580px; border-radius: 44px; padding: 14px; box-sizing: border-box; background: var(--surface); box-shadow: inset 0 0 0 1.5px color-mix(in srgb, var(--fg) 12%, transparent); }

/* The screens: quiet mock ups of one water app, on the phone's own ground. */
:deep(.scr) { height: 100%; box-sizing: border-box; border-radius: 32px; background: var(--ground); padding: 28px 18px; display: flex; flex-direction: column; gap: 12px; font-size: 14px; color: var(--fg); }
:deep(.ask) { justify-content: flex-end; }
:deep(.bub) { max-width: 82%; padding: 10px 14px; border-radius: 18px; line-height: 1.4; }
:deep(.bub.me) { align-self: flex-end; background: var(--logo-a); color: #fff; border-bottom-right-radius: 6px; }
:deep(.bub.it) { align-self: flex-start; background: var(--surface); border-bottom-left-radius: 6px; }
:deep(.chips) { display: flex; gap: 8px; }
:deep(.chips span) { padding: 7px 16px; border-radius: 999px; background: var(--surface); font-weight: 500; }
:deep(.chips span.on) { background: var(--fg); color: var(--ground); }
:deep(.chips.grant) { flex-wrap: wrap; }
:deep(.chips.grant span) { padding: 7px 12px; font-size: 13px; }
:deep(.tpl) { justify-content: center; }
:deep(.tpl .grid) { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
:deep(.tile) { aspect-ratio: 1; border-radius: 20px; background: var(--surface); display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; font-weight: 500; color: var(--fg2); }
:deep(.tile.pick) { background: color-mix(in srgb, var(--logo-a) 14%, var(--surface)); color: var(--logo-a); box-shadow: inset 0 0 0 2px var(--logo-a); }
:deep(.tile.blank) { background: transparent; box-shadow: inset 0 0 0 1.5px color-mix(in srgb, var(--fg) 18%, transparent); }
:deep(.head) { display: flex; align-items: center; justify-content: space-between; font-size: 18px; }
:deep(.ok) { display: inline-flex; align-items: center; gap: 4px; padding: 4px 9px; border-radius: 999px; font-size: 12px; font-weight: 600; background: color-mix(in srgb, #2f8f5b 16%, transparent); color: #2f8f5b; }
:deep(.amount) { display: flex; align-items: baseline; gap: 6px; margin-top: 18px; }
:deep(.amount b) { font-size: 40px; letter-spacing: -0.02em; }
:deep(.amount span) { color: var(--fg2); }
:deep(.bar) { height: 10px; border-radius: 5px; background: var(--surface); overflow: hidden; }
:deep(.bar i) { display: block; height: 100%; width: 60%; border-radius: 5px; background: var(--logo-a); }
:deep(.cups) { display: grid; grid-template-columns: repeat(8, 1fr); gap: 6px; }
:deep(.cups i) { aspect-ratio: 3 / 4; border-radius: 4px 4px 7px 7px; background: var(--surface); }
:deep(.cups i.on) { background: color-mix(in srgb, var(--logo-a) 70%, var(--surface)); }
:deep(.modes) { margin-top: auto; display: flex; gap: 8px; justify-content: center; }
:deep(.modes i) { width: 44px; height: 70px; border-radius: 10px; box-shadow: inset 0 0 0 1.5px color-mix(in srgb, var(--fg) 15%, transparent); }
:deep(.modes .light) { background: #f4f5f7; }
:deep(.modes .dark) { background: #16181b; }
:deep(.home) { gap: 16px; }
:deep(.widget) { padding: 14px; border-radius: 20px; background: var(--surface); display: flex; flex-direction: column; gap: 8px; }
:deep(.widget span) { display: flex; align-items: center; gap: 6px; color: var(--fg2); font-weight: 500; }
:deep(.widget b) { font-size: 24px; }
:deep(.icons) { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px 12px; }
:deep(.icons i) { aspect-ratio: 1; border-radius: 14px; background: color-mix(in srgb, var(--fg) 12%, transparent); }
:deep(.pills) { display: flex; flex-wrap: wrap; gap: 6px; }
:deep(.pills span) { display: inline-flex; align-items: center; gap: 4px; padding: 6px 11px; border-radius: 999px; background: var(--surface); color: var(--fg2); font-size: 12px; font-weight: 500; }
:deep(.pills span.on) { background: var(--fg); color: var(--ground); }
:deep(.card) { margin-top: 8px; padding: 16px; border-radius: 22px; background: var(--surface); display: flex; flex-direction: column; gap: 10px; }
:deep(.card .amount) { margin-top: 0; }
:deep(.card .cups i) { background: var(--ground); }
:deep(.card .cups i.on) { background: color-mix(in srgb, var(--logo-a) 70%, var(--surface)); }
:deep(.kept) { align-self: flex-start; padding: 4px 10px; border-radius: 999px; font-size: 12px; font-weight: 600; background: color-mix(in srgb, var(--logo-a) 14%, transparent); color: var(--logo-a); }

/* A new screen comes into focus as elastic-ui's blur-in; the old one fades out first. */
.swap-enter-active { transition: opacity 0.45s ease, filter 0.45s ease; }
.swap-leave-active { transition: opacity 0.2s ease; }
.swap-enter-from { opacity: 0; filter: blur(2px); }
.swap-leave-to { opacity: 0; }

/* On a phone there is no room beside the words: each step shows its own small screen above them. */
@media (max-width: 760px) {
  .gen { grid-template-columns: minmax(0, 1fr); gap: 20px; padding-bottom: 40px; }
  .gen-chat { padding: 16px; }
  .gen p { font-size: 18px; }
  .flow { display: block; }
  .stay { display: none; }
  .step, .step:last-child { min-height: 0; opacity: 1; padding: 28px 0; }
  .mini { display: block; height: 360px; max-width: 280px; margin-bottom: 20px; padding: 10px; box-sizing: border-box; border-radius: 36px; background: var(--surface); }
  .mini :deep(.scr) { border-radius: 28px; padding: 22px 14px; }
  .step h2 { font-size: 24px; }
  .step p { font-size: 17px; }
}
@media (pointer: coarse) { .swap-enter-from { filter: none; } }
@media (prefers-reduced-motion: reduce) {
  .swap-enter-active, .swap-leave-active, .step, .num { transition: none; }
  .swap-enter-from { filter: none; }
}
</style>
