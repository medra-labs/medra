<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { AlarmClock, AlarmClockPlus, Bell, CalendarClock, CalendarDays, Check, ChevronRight, LayoutGrid, NotebookText, Plus, Repeat, Settings, Undo2, X, Zap } from "@lucide/vue";
import { lang } from "../i18n";
import Term from "./Term.vue";
import BetWhy from "./BetWhy.vue";
import { vReveal } from "../motion";

// "Agents on the phone, within everyone's reach", told through one agent of your own: a card with its real controls
// (instructions, tools, routines, autonomy, term) beside a few lines that explain each part. Pointing at a line lights
// its part of the card, and changing a control lights its line. Only what exists in the code is told as built.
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
    title: "Agentes",
    lead: "Un agente de Medra es un ayudante con un encargo, sus herramientas y su memoria, que contratas desde el móvil sin montar nada y que trabaja contigo de tres maneras: le pides algo, te propone o lo hace solo.",
    yours: "Tu agente, a tu manera",
    agent: { name: "Entrenador", job: "Tu plan de entrenos, semana a semana" },
    labels: { instr: "Instrucciones", tools: "Puede usar", routines: "Rutinas", mode: "Por su cuenta", term: "Plazo" },
    instr: "Planifica mis entrenos y ajústalos si duermo mal",
    tools: ["Notas", "Avisos", "Calendario", "Poner alarmas", "Tus apps"],
    connection: "Conexión",
    routines: [
      ["Plan del día", "Cada día · 07:30"],
      ["Revisar el plan", "L–V · cada 3 h, de 9 a 21"],
      ["Tras un entreno", "Al apuntar uno en Entrenos"],
    ],
    addRoutine: "Añadir rutina",
    modes: ["Preguntar antes", "Actuar y avisarme"],
    actNote: "Sigue preguntando antes de lo que sale de tu servidor",
    days: "14 días",
    more: "Pausar o despedir",
    away: {
      title: "Mientras no estabas",
      change: { who: "Entrenador", at: "08:12", line: "Cambiar las instrucciones de Entrenador", from: "Planifica mis entrenos", to: "Planifica mis entrenos y ajústalos si duermo mal" },
      done: { who: "Plan del día", at: "07:30", line: "Hecho: tu plan de hoy está listo" },
      waited: { who: "Revisar el plan", at: "12:00", line: "Esperó tu sí" },
      approve: "Aprobar",
      decline: "Ahora no",
      approved: "Aprobado",
      declined: "Descartado",
      undo: "Deshacer",
      say: "No hace falta abrir una conversación: lo que tus agentes hicieron mientras no estabas te espera en el inicio, primero lo que necesita tu sí, y lo que te proponen cambiar lo ves antes de aceptarlo, con un botón para deshacer.",
    },
    parts: [
      { key: "instr", title: "Su encargo, con tus palabras", text: "Le escribes qué quieres que haga, y como trabaja en una copia tuya puedes cambiarlo cuando quieras sin tocar la plantilla del catálogo.", terms: {} },
      { key: "tools", title: "Lo que puede usar", text: "Eliges qué herramientas tiene, como tus notas, una conexión como tu calendario o acciones del móvil como poner alarmas, y lo que no le das no lo toca.", terms: {} },
      { key: "routines", title: "Cuándo se despierta", text: "Sus [[rutinas]] lo despiertan a una hora, cada pocas horas entre dos horas o cuando pasa algo, como apuntar un entreno o terminar una conversación, fuera de tus horas de silencio y como mucho 12 veces al día.", terms: { rutinas: "Tareas que un agente hace solo, cada una con su propio encargo y con lo que la dispara: una hora, un intervalo o algo que pasa en tu servidor." } },
      { key: "mode", title: "Cuánto hace solo", text: "Empieza preguntando antes de cada cambio, y si lo pasas a actuar hace solo lo que queda dentro de Medra y sigue preguntando antes de lo que sale de tu servidor.", terms: {} },
      { key: "term", title: "Por cuánto tiempo", text: "Lo contratas por un plazo, 14 días si no dices otra cosa, y puedes pausarlo o despedirlo cuando quieras.", terms: {} },
    ],
  },
  en: {
    title: "Agents",
    lead: "A Medra agent is a helper with a job, its tools and its memory, which you hire from your phone without setting anything up and which works with you in three ways: you ask it, it proposes, or it does it on its own.",
    yours: "Your agent, your way",
    agent: { name: "Coach", job: "Your training plan, week by week" },
    labels: { instr: "Instructions", tools: "It can use", routines: "Routines", mode: "On its own", term: "Term" },
    instr: "Plan my training and adjust it if I sleep badly",
    tools: ["Notes", "Notices", "Calendar", "Set alarms", "Your apps"],
    connection: "Connection",
    routines: [
      ["Plan for the day", "Every day · 07:30"],
      ["Check the plan", "Mon–Fri · every 3 h, 9 to 21"],
      ["After a workout", "When you log one in Workouts"],
    ],
    addRoutine: "Add routine",
    modes: ["Ask first", "Act and tell me"],
    actNote: "It still asks before anything that leaves your server",
    days: "14 days",
    more: "Pause or let go",
    away: {
      title: "While you were away",
      change: { who: "Coach", at: "08:12", line: "Change Coach's instructions", from: "Plan my training", to: "Plan my training and adjust it if I sleep badly" },
      done: { who: "Plan for the day", at: "07:30", line: "Done: today's plan is ready" },
      waited: { who: "Check the plan", at: "12:00", line: "Waited for your yes" },
      approve: "Approve",
      decline: "Not now",
      approved: "Approved",
      declined: "Dismissed",
      undo: "Undo",
      say: "There is no need to open a conversation: what your agents did while you were away waits for you on the home screen, what needs your yes first, and what they propose to change you see before accepting it, with a button to undo.",
    },
    parts: [
      { key: "instr", title: "Its job, in your words", text: "You write what you want it to do, and since it works as your own copy you can change that whenever you like without touching the catalogue's template.", terms: {} },
      { key: "tools", title: "What it can use", text: "You choose which tools it has, such as your notes, a connection like your calendar or phone actions like setting alarms, and what you don't give it, it doesn't touch.", terms: {} },
      { key: "routines", title: "When it wakes", text: "Its [[routines]] wake it at a time, every few hours between two times or when something happens, such as logging a workout or ending a conversation, outside your quiet hours and at most 12 times a day.", terms: { routines: "Jobs an agent does on its own, each with its own brief and with what sets it off: a time, an interval or something that happens on your server." } },
      { key: "mode", title: "How much it does alone", text: "It starts by asking before every change, and if you move it to acting it does on its own what stays inside Medra and still asks before anything that leaves your server.", terms: {} },
      { key: "term", title: "For how long", text: "You hire it for a term, 14 days unless you say otherwise, and you can pause it or let it go whenever you like.", terms: {} },
    ],
  },
};
const c = computed(() => copy[lang.value]);

// The card's state, all of it the visitor's to play with; nothing moves by itself.
type Part = "instr" | "tools" | "routines" | "mode" | "term";
const tools = ref([true, true, true, false, true]);
const toolIcons = [NotebookText, Bell, CalendarDays, AlarmClockPlus, LayoutGrid];
// The row that is a connection added from the catalogue rather than one of Medra's own tools.
const connectionRow = 2;
const routineIcons = [AlarmClock, Repeat, Zap];
const mode = ref(0);
// The part lit on the card and its line: the one pointed at, or the one just changed for a moment.
const pointed = ref<Part | null>(null);
const changed = ref<Part | null>(null);
let fade: ReturnType<typeof setTimeout> | undefined;
function touched(part: Part) {
  changed.value = part;
  clearTimeout(fade);
  fade = setTimeout(() => (changed.value = null), 1600);
}
const lit = computed(() => pointed.value ?? changed.value);
function toggle(k: number) {
  tools.value[k] = !tools.value[k];
  touched("tools");
}
function setMode(k: number) {
  mode.value = k;
  touched("mode");
}
onUnmounted(() => clearTimeout(fade));
// The proposal in "While you were away": waiting, approved (with undo) or dismissed.
const answer = ref<"waiting" | "approved" | "declined">("waiting");
</script>

<template>
  <div class="agents">

    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
    </section>

    <BetWhy bet="agents" />

    <section class="yours">
      <h2 v-reveal>{{ c.yours }}</h2>
      <div class="split">
        <!-- One agent of your own, with its real controls. -->
        <div v-reveal class="ag-card" :class="lit && `lit-${lit}`">
          <!-- The agent as the app draws it: the logo's violet head with two eyes and its small light bubble. -->
          <div class="ag-head">
            <svg class="ag-avatar" viewBox="0 0 100 100" aria-hidden="true">
              <defs>
                <mask :id="'ag-cut'">
                  <rect width="100" height="100" fill="#fff" />
                  <circle cx="78" cy="76" r="24" fill="#000" />
                </mask>
              </defs>
              <circle cx="46" cy="46" r="40" class="head" mask="url(#ag-cut)" />
              <circle cx="34" cy="42" r="5" class="eye" />
              <circle cx="56" cy="42" r="5" class="eye" />
              <circle cx="78" cy="76" r="17" class="bubble" />
            </svg>
            <div class="ag-name">
              <b>{{ c.agent.name }}</b>
              <span>{{ c.agent.job }}</span>
            </div>
            <button type="button" class="ag-gear" :aria-label="c.more" :title="c.more" @click="touched('term')"><Settings :size="18" :stroke-width="1.75" /></button>
          </div>

          <div class="ag-part instr" @mouseenter="pointed = 'instr'" @mouseleave="pointed = null">
            <label class="ag-label" for="ag-instr">{{ c.labels.instr }}</label>
            <textarea id="ag-instr" class="ag-tray" rows="1" :value="c.instr" @input="touched('instr')" @focus="pointed = 'instr'" @blur="pointed = null" />
          </div>

          <div class="ag-part tools" @mouseenter="pointed = 'tools'" @mouseleave="pointed = null">
            <span class="ag-label">{{ c.labels.tools }}</span>
            <!-- A yes or no is a switch in its row, applied at once (the app's standard controls). -->
            <button v-for="(t, k) in c.tools" :key="t" type="button" role="switch" class="ag-row" :aria-checked="tools[k]" @click="toggle(k)">
              <component :is="toolIcons[k]" class="ag-ic" :size="18" :stroke-width="1.75" />
              <span class="ag-title">{{ t }}<em v-if="k === connectionRow" class="ag-tag">{{ c.connection }}</em></span>
              <span class="ag-switch" :class="{ on: tools[k] }"><i /></span>
            </button>
          </div>

          <div class="ag-part routines" @mouseenter="pointed = 'routines'" @mouseleave="pointed = null">
            <span class="ag-label">{{ c.labels.routines }}</span>
            <!-- Each routine as a row: its name, and when it wakes in grey. -->
            <button v-for="(r, k) in c.routines" :key="r[0]" type="button" class="ag-row two" @click="touched('routines')">
              <component :is="routineIcons[k]" class="ag-ic" :size="18" :stroke-width="1.75" />
              <span class="ag-title">{{ r[0] }}<small>{{ r[1] }}</small></span>
              <ChevronRight class="ag-chev" :size="16" :stroke-width="2" />
            </button>
            <button type="button" class="ag-add" @click="touched('routines')"><Plus :size="16" :stroke-width="2" />{{ c.addRoutine }}</button>
          </div>

          <div class="ag-part mode" @mouseenter="pointed = 'mode'" @mouseleave="pointed = null">
            <span class="ag-label">{{ c.labels.mode }}</span>
            <!-- Two short options: a segmented button in one row. -->
            <div class="ag-seg" role="radiogroup" :aria-label="c.labels.mode">
              <span class="thumb" :style="{ transform: `translateX(${mode * 100}%)` }" />
              <button v-for="(m, k) in c.modes" :key="m" type="button" role="radio" :aria-checked="mode === k" :class="{ on: mode === k }" @click="setMode(k)">{{ m }}</button>
            </div>
            <Transition name="ag-note"><p v-if="mode === 1" class="ag-note">{{ c.actNote }}</p></Transition>
          </div>

          <div class="ag-part term" @mouseenter="pointed = 'term'" @mouseleave="pointed = null">
            <button type="button" class="ag-row" @click="touched('term')">
              <CalendarClock class="ag-ic" :size="18" :stroke-width="1.75" />
              <span class="ag-title">{{ c.labels.term }}</span>
              <span class="ag-value">{{ c.days }}</span>
              <ChevronRight class="ag-chev" :size="16" :stroke-width="2" />
            </button>
          </div>
        </div>

        <!-- What each part of the card means; pointing at a line lights its part. -->
        <ol class="lines">
          <li
            v-for="(p, k) in c.parts"
            :key="p.key"
            v-reveal="k + 1"
            tabindex="0"
            class="line"
            :class="{ on: lit === p.key }"
            @mouseenter="pointed = p.key as Part"
            @mouseleave="pointed = null"
            @focus="pointed = p.key as Part"
            @blur="pointed = null"
            @click="touched(p.key as Part)"
          >
            <h3>{{ p.title }}</h3>
            <p>
              <template v-for="(part, n) in parts(p.text)" :key="n"
                ><Term v-if="part.term" :title="part.text" :text="meaning(p.terms, part.text)">{{ part.text }}</Term
                ><template v-else>{{ part.text }}</template></template
              >
            </p>
          </li>
        </ol>
      </div>
    </section>

    <!-- "While you were away" as the home screen shows it: rows on a tone, each with the agent, when, and its line; what
         waits takes the round actions, what was done can be undone. -->
    <section class="away">
      <h2 v-reveal>{{ c.away.title }}</h2>
      <div v-reveal="1" class="ag-away">
        <div class="ag-entry wait" :class="answer">
          <span class="ag-dot" aria-hidden="true" />
          <div class="ag-entry-body">
            <small>{{ c.away.change.who }} · {{ c.away.change.at }}<Transition name="ag-note"><b v-if="answer !== 'waiting'" :key="answer"> · {{ answer === "approved" ? c.away.approved : c.away.declined }}</b></Transition></small>
            <span>{{ c.away.change.line }}</span>
            <span class="ag-diff"><i class="minus">− {{ c.away.change.from }}</i><i class="plus">+ {{ c.away.change.to }}</i></span>
          </div>
          <Transition name="ag-note" mode="out-in">
            <span v-if="answer === 'waiting'" key="ask" class="ag-acts">
              <button type="button" class="ag-act solid" :aria-label="c.away.approve" :title="c.away.approve" @click="answer = 'approved'"><Check :size="16" :stroke-width="2.25" /></button>
              <button type="button" class="ag-act" :aria-label="c.away.decline" :title="c.away.decline" @click="answer = 'declined'"><X :size="16" :stroke-width="2.25" /></button>
            </span>
            <span v-else key="undo" class="ag-acts">
              <button type="button" class="ag-act" :aria-label="c.away.undo" :title="c.away.undo" @click="answer = 'waiting'"><Undo2 :size="16" :stroke-width="2.25" /></button>
            </span>
          </Transition>
        </div>
        <div class="ag-entry">
          <span class="ag-dot" aria-hidden="true" />
          <div class="ag-entry-body"><small>{{ c.away.done.who }} · {{ c.away.done.at }}</small><span>{{ c.away.done.line }}</span></div>
        </div>
        <div class="ag-entry">
          <span class="ag-dot" aria-hidden="true" />
          <div class="ag-entry-body"><small>{{ c.away.waited.who }} · {{ c.away.waited.at }}</small><span class="late">{{ c.away.waited.line }}</span></div>
        </div>
      </div>
      <p v-reveal="2" class="away-say">{{ c.away.say }}</p>
    </section>
  </div>
</template>

<style scoped>
.agents { max-width: 1040px; margin: 0 auto; padding: 0 16px 80px; }
.intro { padding: 72px 0 40px; }
.intro h1 { font-size: clamp(36px, 6vw, 64px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 20px; }
.intro p { font-size: 20px; line-height: 1.5; color: var(--fg2); margin: 0; }


/* The page's way of arriving: a small rise with the spring, one after another. */
.reveal { opacity: 0; transform: translateY(24px); transition: opacity 0.7s ease, transform 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15); transition-delay: calc(var(--order, 0) * 90ms); }
.reveal.shown { opacity: 1; transform: none; }

/* Your agent: the card with its controls on one side, the lines that explain them on the other. */
.yours h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 24px 0 28px; }
.split { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 40px; align-items: start; }
/* The card follows the app's agent card and its standard controls: rows of icon, short title, grey value and a chevron
   or a switch; few boxes, depth from tones, quiet at rest. */
.ag-card { position: sticky; top: 80px; padding: 18px 14px 14px; border-radius: 28px; background: var(--surface); display: flex; flex-direction: column; gap: 4px; }
.ag-head { display: flex; align-items: center; gap: 14px; padding: 0 8px 12px; }
.ag-avatar { flex: none; width: 52px; height: 52px; }
.ag-avatar .head { fill: var(--logo-a); }
.ag-avatar .eye { fill: #fff; }
.ag-avatar .bubble { fill: var(--logo-b); }
.ag-name { flex: 1; min-width: 0; }
.ag-name b { display: block; font-size: 18px; font-weight: 600; }
.ag-name span { font-size: 14px; color: var(--fg2); }
.ag-gear { flex: none; width: 40px; height: 40px; border: 0; border-radius: 50%; display: grid; place-items: center; background: transparent; color: var(--fg2); cursor: pointer; }
.ag-gear:hover { background: var(--ground); color: var(--fg); }
.ag-part { padding: 10px 8px; border-radius: 18px; transition: background 0.35s ease, box-shadow 0.35s ease; }
.ag-label { display: block; margin: 0 6px 6px; font-size: 13px; font-weight: 600; color: var(--fg2); }
.lit-instr .instr, .lit-tools .tools, .lit-routines .routines, .lit-mode .mode, .lit-term .term {
  background: color-mix(in srgb, var(--logo-a) 6%, var(--surface)); box-shadow: 0 0 0 2px color-mix(in srgb, var(--logo-a) 30%, transparent);
}
/* A field as a tray: a tone off the card and no line at rest, a deeper tone while it is being typed in. */
.ag-tray { display: block; width: 100%; box-sizing: border-box; padding: 11px 12px; border: 0; border-radius: 14px; background: var(--ground); color: var(--fg); font: inherit; font-size: 15px; line-height: 1.45; resize: none; field-sizing: content; transition: background 0.25s ease; }
.ag-tray:focus { outline: none; background: color-mix(in srgb, var(--fg) 9%, var(--ground)); }
.ag-row { display: flex; align-items: center; gap: 12px; width: 100%; min-height: 48px; padding: 0 6px; border: 0; border-radius: 14px; background: transparent; color: var(--fg); font: inherit; font-size: 15px; text-align: left; cursor: pointer; transition: background 0.2s ease; }
.ag-row:hover { background: color-mix(in srgb, var(--fg) 4%, transparent); }
.ag-ic { flex: none; color: var(--fg2); }
.ag-title { flex: 1; min-width: 0; font-weight: 500; }
.ag-value { flex: none; max-width: 55%; color: var(--fg2); font-size: 14px; text-align: right; }
.ag-row.two { min-height: 56px; padding-top: 6px; padding-bottom: 6px; }
.ag-title small { display: block; margin-top: 1px; font-size: 13.5px; font-weight: 400; color: var(--fg2); }
.ag-chev { flex: none; color: color-mix(in srgb, var(--fg) 30%, transparent); }
.ag-switch { flex: none; position: relative; width: 44px; height: 26px; border-radius: 13px; background: color-mix(in srgb, var(--fg) 16%, transparent); transition: background 0.3s ease; }
.ag-switch i { position: absolute; top: 3px; left: 3px; width: 20px; height: 20px; border-radius: 50%; background: #fff; box-shadow: 0 1px 2px rgba(0, 0, 0, 0.18); transition: transform 0.45s cubic-bezier(0.2, 0.9, 0.3, 1.25); }
.ag-switch.on { background: var(--logo-a); }
.ag-switch.on i { transform: translateX(18px); }
.ag-add { display: inline-flex; align-items: center; gap: 8px; margin: 6px 0 0 6px; padding: 8px 14px; border: 0; border-radius: 999px; background: color-mix(in srgb, var(--logo-a) 12%, var(--surface)); color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); font: inherit; font-size: 14px; font-weight: 500; cursor: pointer; }
.ag-seg { position: relative; display: grid; grid-template-columns: 1fr 1fr; padding: 3px; border-radius: 999px; background: var(--ground); }
.ag-seg .thumb { position: absolute; top: 3px; bottom: 3px; left: 3px; width: calc(50% - 3px); border-radius: 999px; background: var(--raised); box-shadow: 0 1px 3px rgba(0, 0, 0, 0.08); transition: transform 0.5s cubic-bezier(0.2, 0.9, 0.3, 1.2); }
.ag-seg button { position: relative; z-index: 1; padding: 9px 10px; border: 0; border-radius: 999px; background: transparent; color: var(--fg2); font: inherit; font-size: 14px; font-weight: 500; white-space: nowrap; cursor: pointer; transition: color 0.3s ease; }
.ag-seg button.on { color: var(--fg); }
.ag-note { margin: 10px 6px 0; font-size: 14px; color: var(--fg2); }
.ag-note-enter-active { transition: opacity 0.45s ease, filter 0.45s ease; }
.ag-note-leave-active { transition: opacity 0.2s ease; }
.ag-note-enter-from { opacity: 0; filter: blur(2px); }
.ag-note-leave-to { opacity: 0; }
.ag-card button:focus-visible, .ag-tray:focus-visible, .line:focus-visible { outline: 2px solid var(--logo-a); outline-offset: 2px; }
.lines { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
.line { padding: 16px 18px; border-radius: 20px; cursor: default; transition: background 0.35s ease; }
.line.on { background: color-mix(in srgb, var(--logo-a) 7%, var(--surface)); }
.line h3 { font-size: 18px; line-height: 1.3; margin: 0 0 4px; }
.line p { font-size: 16px; line-height: 1.55; color: var(--fg2); margin: 0; }

/* While you were away: the home block, its rows on a tone with the agent's mark, when, and the line. */
.away h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 72px 0 28px; }
.ag-away { padding: 14px; border-radius: 28px; background: var(--surface); display: flex; flex-direction: column; gap: 8px; }
.ag-entry { display: flex; align-items: center; gap: 12px; min-height: 56px; padding: 8px 8px 8px 12px; border-radius: 16px; background: var(--ground); }
.ag-dot { flex: none; position: relative; width: 26px; height: 26px; border-radius: 50%; background: var(--logo-a); }
.ag-dot::after { content: ""; position: absolute; right: -3px; bottom: -3px; width: 11px; height: 11px; border-radius: 50%; background: var(--logo-b); box-shadow: 0 0 0 2px var(--ground); }
.ag-entry-body { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; font-size: 15px; }
.ag-entry-body small { font-size: 12.5px; color: var(--fg2); }
.ag-entry-body small b { font-weight: 600; color: var(--logo-a); }
.ag-entry.wait.waiting .ag-entry-body > span:first-of-type { color: color-mix(in srgb, var(--logo-a) 80%, var(--fg)); }
.ag-diff { display: flex; flex-direction: column; gap: 2px; margin-top: 4px; font: 500 12.5px/1.35 ui-monospace, SFMono-Regular, Menlo, monospace; }
.ag-diff i { font-style: normal; padding: 2px 6px; border-radius: 6px; overflow-wrap: anywhere; }
.ag-diff .minus { color: var(--fg2); background: color-mix(in srgb, var(--fg) 6%, transparent); text-decoration: line-through; text-decoration-color: color-mix(in srgb, var(--fg) 30%, transparent); }
.ag-diff .plus { color: var(--fg); background: color-mix(in srgb, var(--logo-a) 12%, transparent); }
.ag-entry.declined .ag-diff { opacity: 0.5; }
.late { color: var(--fg2); }
.ag-acts { flex: none; display: flex; align-items: center; }
.ag-act { width: 40px; height: 40px; border: 0; border-radius: 50%; display: grid; place-items: center; background: transparent; color: var(--fg2); cursor: pointer; }
.ag-act:hover { background: color-mix(in srgb, var(--fg) 6%, transparent); }
.ag-act.solid { color: #fff; }
.ag-act.solid :deep(svg) { width: 28px; height: 28px; padding: 6px; box-sizing: border-box; border-radius: 50%; background: var(--logo-a); }
.ag-act:focus-visible { outline: 2px solid var(--logo-a); outline-offset: 2px; }
.ag-tag { margin-left: 8px; padding: 2px 8px; border-radius: 999px; font-style: normal; font-size: 12px; font-weight: 500; color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); background: color-mix(in srgb, var(--logo-a) 12%, transparent); vertical-align: 1px; }
.away-say { margin: 20px 0 0; font-size: 18px; line-height: 1.55; color: var(--fg2); }
@media (pointer: coarse) { .ag-note-enter-from { filter: none; } }

@media (max-width: 760px) {
  .split { grid-template-columns: 1fr; gap: 20px; }
  .ag-card { position: static; padding: 14px 8px 10px; }
  .ag-value { max-width: 50%; }
  .line { cursor: pointer; }
  .ag-entry.wait { flex-wrap: wrap; align-items: flex-start; }
  .ag-entry.wait .ag-entry-body { flex-basis: calc(100% - 38px); }
  .ag-entry.wait .ag-acts { margin-left: auto; }
}
@media (prefers-reduced-motion: reduce) {
  .reveal { opacity: 1; transform: none; transition: none; }
  .ag-switch, .ag-switch i, .ag-seg .thumb, .ag-note-enter-active, .ag-note-leave-active { transition: none; }
}
</style>
