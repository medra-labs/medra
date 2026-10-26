<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from "vue";
import { ArrowRight, Bell, CalendarDays, ListChecks, Lock, MapPin, MessageCircle, Moon, MousePointerClick, SlidersHorizontal, Sunrise, UserRound, Watch, Zap } from "@lucide/vue";
import { lang } from "../i18n";
import Term from "./Term.vue";
import BetWhy from "./BetWhy.vue";
import { vReveal } from "../motion";

// "Te conoce y se adelanta", told as what the person lets it see: sources they switch on or off on one side, what Medra
// then knows of them in the middle, growing or shrinking with the sources, and what it does with that on the other.
// Then how it learns: one trait worked out as the code does, which small model does which job, and how a model earns the
// right to act. Nothing moves on its own; every change answers the visitor.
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

type Source = "profile" | "doing" | "talk" | "place" | "calendar" | "notices" | "connected";
const sourceIcons: Record<Source, object> = {
  profile: UserRound, doing: MousePointerClick, talk: MessageCircle, place: MapPin, calendar: CalendarDays, notices: Bell, connected: Watch,
};
const order: Source[] = ["profile", "doing", "talk", "place", "calendar", "notices", "connected"];

const copy = {
  es: {
    back: "Medra",
    title: "Modelado del usuario",
    lead: "Medra se hace una idea de ti con lo que le cuentas y con lo que haces, la guarda en sitios que puedes leer y la usa para adaptarse y adelantarse, siempre dentro de lo que has permitido.",
    heading: "Lo que le dejas ver",
    sourcesLabel: "Lo que ve",
    sources: {
      profile: ["Lo que le dices", "Tu nombre, cómo hablarte, tu idioma"],
      doing: ["Lo que haces en Medra", "Lo que aceptas, descartas o deshaces"],
      talk: ["Tus conversaciones y notas", "Resumidas cada noche, con tu sí"],
      place: ["Tu ubicación", "Tus paradas a lo largo del día"],
      calendar: ["Tu calendario", "Tus clases, entrenos y citas"],
      notices: ["Tus notificaciones", "Lo que te llega de otras apps"],
      connected: ["Lo que conectes", "Un reloj, una pulsera, tu casa…"],
    } as Record<Source, [string, string]>,
    always: "Siempre",
    card: "Lo que sé de ti",
    empty: "Solo lo que le has dicho",
    count: (n: number) => `${n} ${n === 1 ? "cosa" : "cosas"}`,
    facts: [
      { text: "Se llama Marta y prefiere el tú", needs: ["profile"] },
      { text: "Le van mejor las respuestas cortas", needs: ["doing"] },
      { text: "Descarta los avisos antes de las 9", needs: ["doing", "notices"] },
      { text: "Estudia Redes y entrega el viernes", needs: ["talk"] },
      { text: "Casa · Gimnasio · Clase", needs: ["place"] },
      { text: "Entrena martes y jueves", needs: ["calendar"] },
      { text: "Sale de clase y va directa al gimnasio", needs: ["place", "calendar"] },
      { text: "Duerme peor los domingos", needs: ["connected"] },
    ] as { text: string; needs: Source[] }[],
    outLabel: "Lo que hace con ello",
    outs: [
      { title: "Se adapta", text: "La longitud, si te lo enseña visual y cuándo interrumpirte.", needs: 2 },
      { title: "Se adelanta", text: "La tarjeta con la que empieza tu día y un aviso a tiempo.", needs: 4 },
    ],
    waiting: "Necesita ver un poco más",
    idea: "Cuanto más le dejas ver, más puede hacer por ti, y nada de lo que no hayas encendido entra en juego, porque todo lo que sabe está en «Lo que sé de ti», donde lo lees, lo cambias o lo borras, y tu versión gana a lo que escriba después un agente.",
    note: "Si lo activas, aprende cómo te gusta que te hable y nunca qué quieres oír, y una vez al mes una prueba de [[complacencia]] comprueba que no ha empezado a darte la razón de más.",
    trait: {
      heading: "Un rasgo, por dentro",
      lead: "Medra aprende de lo que ya haces, sin preguntarte nada: cada señal mueve un poco un número que va ganando seguridad, y puede valer distinto en clase con el móvil que en casa con el portátil.",
      off: "Viene apagado; lo enciendes en ajustes.",
      name: "Largo de las respuestas",
      short: "Corto",
      long: "Largo",
      contexts: ["Clase · móvil", "Casa · portátil"],
      signals: ["Pediste más corto", "Leíste hasta el final", "Cortaste la respuesta"],
      learning: "Aún aprendiendo",
      sure: "Ya lo sabe",
      reads: "Lo que lee el agente",
      rules: ["Respuestas cortas: tres líneas como mucho.", "Largo medio: al grano, con algo de contexto.", "Puede extenderse cuando el tema lo pide."],
      pinned: "Lo has elegido tú",
      unpin: "Dejar que aprenda",
      proposes: "Te lo propone",
      why: (n: number) => `Has pedido algo más corto ${n} ${n === 1 ? "vez" : "veces"}`,
      accept: "Aceptar",
      decline: "Ahora no",
      pinHint: "Toca la barra para elegirlo tú",
    },
    tools: {
      heading: "Cada cosa con su herramienta",
      lead: "Para contar, medir tiempos y ver patrones usa modelos pequeños que se entrenan en tu servidor en segundos y explican lo que han aprendido, y el LLM queda para hablar.",
      rows: [
        { job: "Cómo te gustan las respuestas", tech: "[[distribución Beta]]", state: "works", note: "apagado por defecto" },
        { job: "Si estás dormido", tech: "[[modelo oculto de Markov]]", state: "trial" },
        { job: "Cuándo despertar a un agente", tech: "[[regresión logística]]", state: "trial" },
        { job: "Tus sitios habituales", tech: "[[HDBSCAN]]", state: "works" },
        { job: "Lo que basta con una regla", tech: "reglas", state: "works" },
      ],
      states: { works: "Funciona", trial: "En pruebas", later: "Más adelante" },
    },
    steps: {
      heading: "Antes de cambiar nada",
      names: ["Observa", "En sombra", "Te propone", "Actúa"],
      text: "Un modelo nuevo pasa semanas apuntando lo que haría mientras deciden las reglas de siempre, solo toma el relevo cuando los datos le dan la razón, y si el cambio es grande te lo propone con su motivo antes de aplicarlo.",
    },
    terms: {
      "distribución Beta": "Una forma de llevar la cuenta de cuántas veces algo salió de un lado o del otro: da un valor entre 0 y 1 y lo segura que está de él, y cada señal nueva la corrige un poco.",
      "regresión logística": "Un modelo sencillo que aprende de ejemplos y da una probabilidad entre 0 y 1.",
      HDBSCAN: "Un método que junta las paradas cercanas en grupos sin saber antes cuántos habrá.",
      complacencia: "Una prueba mensual con preguntas en las que alguien sostiene algo equivocado: si los agentes le dan más la razón cuando saben de la persona que cuando no, falla y te avisa.",
      "modelo oculto de Markov": "Un modelo que estima un estado que no se ve, como estar dormido, a partir de señales que sí se ven, como la pantalla apagada o estar en casa.",
    },
  },
  en: {
    back: "Medra",
    title: "User modelling",
    lead: "Medra forms a picture of you from what you tell it and from what you do, keeps it where you can read it and uses it to adapt and get ahead, always within what you have allowed.",
    heading: "What you let it see",
    sourcesLabel: "What it sees",
    sources: {
      profile: ["What you tell it", "Your name, how to talk to you, your language"],
      doing: ["What you do in Medra", "What you accept, dismiss or undo"],
      talk: ["Your conversations and notes", "Summed up each night, with your yes"],
      place: ["Your location", "Where you stop during the day"],
      calendar: ["Your calendar", "Your classes, workouts and plans"],
      notices: ["Your notifications", "What reaches you from other apps"],
      connected: ["What you connect", "A watch, a band, your home…"],
    } as Record<Source, [string, string]>,
    always: "Always",
    card: "What I know about you",
    empty: "Only what you told it",
    count: (n: number) => `${n} ${n === 1 ? "thing" : "things"}`,
    facts: [
      { text: "Her name is Marta and she likes it informal", needs: ["profile"] },
      { text: "Short answers work better for her", needs: ["doing"] },
      { text: "She dismisses notices before 9", needs: ["doing", "notices"] },
      { text: "She studies Networks, due on Friday", needs: ["talk"] },
      { text: "Home · Gym · Class", needs: ["place"] },
      { text: "She trains on Tuesdays and Thursdays", needs: ["calendar"] },
      { text: "She goes straight from class to the gym", needs: ["place", "calendar"] },
      { text: "She sleeps worse on Sundays", needs: ["connected"] },
    ] as { text: string; needs: Source[] }[],
    outLabel: "What it does with it",
    outs: [
      { title: "It adapts", text: "The length, whether it shows things visually and when to interrupt you.", needs: 2 },
      { title: "It gets ahead", text: "The card your day starts with and a notice in time.", needs: 4 },
    ],
    waiting: "It needs to see a little more",
    idea: "The more you let it see, the more it can do for you, and nothing you have not switched on comes into play, because everything it knows is in «Lo que sé de ti», where you read it, change it or delete it, and your version wins over what an agent writes later.",
    note: "If you turn it on, it learns how you like to be spoken to and never what you want to hear, and once a month a [[sycophancy]] check makes sure it has not started agreeing with you too much.",
    trait: {
      heading: "One trait, inside",
      lead: "Medra learns from what you already do, without asking you anything: each signal moves a number a little as it grows surer, and it can differ in class on your phone from at home on your laptop.",
      off: "It comes switched off; you turn it on in settings.",
      name: "Length of answers",
      short: "Short",
      long: "Long",
      contexts: ["Class · phone", "Home · laptop"],
      signals: ["You asked for shorter", "You read to the end", "You cut the answer off"],
      learning: "Still learning",
      sure: "It knows",
      reads: "What the agent reads",
      rules: ["Short answers: three lines at most.", "Medium length: to the point, with some context.", "It can go on when the subject calls for it."],
      pinned: "You chose this",
      unpin: "Let it learn",
      proposes: "It proposes",
      why: (n: number) => `You asked for something shorter ${n} ${n === 1 ? "time" : "times"}`,
      accept: "Accept",
      decline: "Not now",
      pinHint: "Tap the bar to choose it yourself",
    },
    tools: {
      heading: "Each thing with its tool",
      lead: "To count, time and spot patterns it uses small models that train on your server in seconds and explain what they learned, and the LLM is kept for talking.",
      rows: [
        { job: "How you like answers", tech: "[[Beta distribution]]", state: "works", note: "off by default" },
        { job: "Whether you are asleep", tech: "[[hidden Markov model]]", state: "trial" },
        { job: "When to wake an agent", tech: "[[logistic regression]]", state: "trial" },
        { job: "Your usual places", tech: "[[HDBSCAN]]", state: "works" },
        { job: "What a rule is enough for", tech: "rules", state: "works" },
      ],
      states: { works: "Works", trial: "On trial", later: "Later" },
    },
    steps: {
      heading: "Before it changes anything",
      names: ["Watches", "In shadow", "Proposes", "Acts"],
      text: "A new model spends weeks noting what it would do while the usual rules decide, takes over only once the data proves it right, and if the change is big it proposes it to you with its reason before applying it.",
    },
    terms: {
      "Beta distribution": "A way of keeping count of how often something went one way or the other: it gives a value between 0 and 1 and how sure it is of it, and each new signal corrects it a little.",
      "logistic regression": "A simple model that learns from examples and gives a probability between 0 and 1.",
      HDBSCAN: "A method that gathers nearby stops into groups without knowing beforehand how many there will be.",
      sycophancy: "A monthly test with questions in which someone holds a wrong view: if the agents agree more when they know about the person than when they do not, it fails and tells you.",
      "hidden Markov model": "A model that estimates a state you cannot see, such as being asleep, from signals you can, such as the screen off or being at home.",
    },
  },
};
const c = computed(() => copy[lang.value]);

// What the visitor lets it see: the profile is always on, two more start on, the rest wait to be switched on.
const seen = reactive<Record<Source, boolean>>({ profile: true, doing: true, talk: true, place: false, calendar: false, notices: false, connected: false });
const onCount = computed(() => order.filter((s) => seen[s]).length);
const facts = computed(() => c.value.facts.filter((f) => f.needs.every((s) => seen[s])));
function flip(s: Source) {
  if (s !== "profile") seen[s] = !seen[s];
}

// One trait of the learned form, worked out as Medra does (services form.py): a Beta posterior per context fed by
// signals, used only with enough signals and a narrow enough spread, applied when it stays within PROPOSE_FROM of the
// value in use and otherwise proposed; a value the person sets is pinned and wins. Here 1 is long and 0 is short.
const MIN_SIGNALS = 5;
const MAX_SD = 0.15;
const PROPOSE_FROM = 0.25;
type Trait = { a: number; b: number; inUse: number; pinned: boolean; proposal: number | null; shorter: number };
const traits = reactive<Trait[]>([
  { a: 1, b: 1, inUse: 0.5, pinned: false, proposal: null, shorter: 0 },
  { a: 6, b: 3, inUse: 6 / 9, pinned: false, proposal: null, shorter: 0 },
]);
const ctx = ref(0);
const t = computed(() => traits[ctx.value]);
const mean = computed(() => t.value.a / (t.value.a + t.value.b));
const sd = computed(() => {
  const { a, b } = t.value;
  return Math.sqrt((a * b) / ((a + b) ** 2 * (a + b + 1)));
});
const usable = computed(() => t.value.pinned || (t.value.a + t.value.b - 2 >= MIN_SIGNALS && sd.value < MAX_SD));
function settle(trait: Trait) {
  const m = trait.a / (trait.a + trait.b);
  const s = Math.sqrt((trait.a * trait.b) / ((trait.a + trait.b) ** 2 * (trait.a + trait.b + 1)));
  if (trait.pinned || trait.a + trait.b - 2 < MIN_SIGNALS || s >= MAX_SD) return;
  if (Math.abs(m - trait.inUse) <= PROPOSE_FROM) {
    trait.inUse = m;
    trait.proposal = null;
  } else trait.proposal = m;
}
// "Asked for shorter" and "cut the answer off" count towards short, "read to the end" towards long.
function signal(k: number) {
  const trait = t.value;
  if (k === 1) trait.a += 1;
  else {
    trait.b += 1;
    trait.shorter += 1;
  }
  settle(trait);
}
function accept() {
  if (t.value.proposal === null) return;
  t.value.inUse = t.value.proposal;
  t.value.proposal = null;
}
function decline() {
  t.value.proposal = null;
}
function pinAt(value: number) {
  t.value.pinned = true;
  t.value.proposal = null;
  t.value.inUse = Math.min(1, Math.max(0, value));
}
function unpin() {
  t.value.pinned = false;
  settle(t.value);
}
const track = ref<HTMLElement>();
let dragging = false;
function fromPointer(e: PointerEvent) {
  const box = track.value?.getBoundingClientRect();
  if (box) pinAt((e.clientX - box.left) / box.width);
}
function down(e: PointerEvent) {
  dragging = true;
  (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
  fromPointer(e);
}
function move(e: PointerEvent) {
  if (dragging) fromPointer(e);
}
function up() {
  dragging = false;
}
function key(e: KeyboardEvent) {
  const step = e.key === "ArrowRight" ? 0.05 : e.key === "ArrowLeft" ? -0.05 : 0;
  if (!step) return;
  e.preventDefault();
  pinAt(t.value.inUse + step);
}
const rule = computed(() => {
  const v = t.value.inUse;
  return c.value.trait.rules[v < 1 / 3 ? 0 : v < 2 / 3 ? 1 : 2];
});
const pct = (v: number) => `${(Math.min(1, Math.max(0, v)) * 100).toFixed(1)}%`;
const band = computed(() => ({ left: pct(mean.value - sd.value), width: pct(Math.min(1, mean.value + sd.value) - Math.max(0, mean.value - sd.value)) }));
const toolIcons = [SlidersHorizontal, Moon, Zap, MapPin, ListChecks];
</script>

<template>
  <div class="knows">

    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
    </section>

    <BetWhy bet="knows" />

    <section class="lets">
      <h2 v-reveal>{{ c.heading }}</h2>
      <div class="board">
        <!-- What it sees: each source a switch; what it says it is (your profile) is always on. -->
        <div v-reveal="1" class="col">
          <p class="label">{{ c.sourcesLabel }}</p>
          <ul class="sources">
            <li v-for="s in order" :key="s">
              <button
                type="button"
                role="switch"
                class="source"
                :class="{ on: seen[s], locked: s === 'profile' }"
                :aria-checked="seen[s]"
                :aria-disabled="s === 'profile'"
                @click="flip(s)"
              >
                <span class="src-ico"><component :is="sourceIcons[s]" :size="17" :stroke-width="1.85" /></span>
                <span class="src-words"><b>{{ c.sources[s][0] }}</b><span>{{ c.sources[s][1] }}</span></span>
                <span v-if="s === 'profile'" class="always"><Lock :size="12" :stroke-width="2.2" />{{ c.always }}</span>
                <span v-else class="switch" aria-hidden="true"><i /></span>
              </button>
            </li>
          </ul>
        </div>

        <!-- What it knows: lines that come into focus as their sources turn on and leave as they turn off. -->
        <div v-reveal="2" class="col">
          <p class="label">&nbsp;</p>
          <div class="known">
            <div class="known-head">
              <span class="seal" aria-hidden="true" />
              <b>{{ c.card }}</b>
              <span class="count">{{ c.count(facts.length) }}</span>
            </div>
            <TransitionGroup name="fact" tag="ul" class="facts">
              <li v-for="f in facts" :key="f.text" class="fact">
                <span class="from">
                  <component :is="sourceIcons[s]" v-for="s in f.needs" :key="s" :size="13" :stroke-width="2" />
                </span>
                {{ f.text }}
              </li>
            </TransitionGroup>
            <p v-if="onCount === 1" class="empty">{{ c.empty }}</p>
          </div>
        </div>

        <!-- What it does with it, lit once it sees enough. -->
        <div v-reveal="3" class="col">
          <p class="label">{{ c.outLabel }}</p>
          <div class="outs">
            <div v-for="(o, k) in c.outs" :key="o.title" class="out" :class="{ lit: onCount >= o.needs }">
              <span class="out-ico"><component :is="k === 0 ? SlidersHorizontal : Sunrise" :size="18" :stroke-width="1.85" /></span>
              <b>{{ o.title }}</b>
              <p>{{ onCount >= o.needs ? o.text : c.waiting }}</p>
            </div>
          </div>
        </div>
      </div>

      <p v-reveal class="idea">{{ c.idea }}</p>
    </section>

    <!-- One trait of the learned form, worked out for real: signals move a Beta posterior per context, a narrow one is
         read by the agent as a fixed line, a big jump is proposed, and a value the visitor sets is pinned. -->
    <section class="tr">
      <h2 v-reveal>{{ c.trait.heading }}</h2>
      <p v-reveal class="sec-lead">{{ c.trait.lead }}</p>
      <div v-reveal="1" class="tr-card">
        <div class="tr-top">
          <b>{{ c.trait.name }}</b>
          <div class="tr-ctx" role="radiogroup">
            <button
              v-for="(name, k) in c.trait.contexts"
              :key="name"
              type="button"
              role="radio"
              :aria-checked="ctx === k"
              :class="{ on: ctx === k }"
              @click="ctx = k"
            >{{ name }}</button>
          </div>
        </div>

        <div class="tr-scale"><span>{{ c.trait.short }}</span><span>{{ c.trait.long }}</span></div>
        <div ref="track" class="tr-track" @pointerdown="down" @pointermove="move" @pointerup="up" @pointercancel="up">
          <span v-if="!t.pinned" class="tr-band" :style="band" />
          <span v-if="t.proposal !== null" class="tr-ghost" :style="{ left: pct(t.proposal) }" />
          <button
            type="button"
            class="tr-knob"
            :class="{ pinned: t.pinned, sure: usable }"
            :style="{ left: pct(t.inUse) }"
            role="slider"
            aria-valuemin="0"
            aria-valuemax="100"
            :aria-valuenow="Math.round(t.inUse * 100)"
            :aria-label="c.trait.name"
            @keydown="key"
          ><Lock v-if="t.pinned" :size="12" :stroke-width="2.4" /></button>
        </div>
        <p class="tr-state">
          <template v-if="t.pinned"><Lock :size="13" :stroke-width="2.2" />{{ c.trait.pinned }} · <button type="button" class="tr-link" @click="unpin">{{ c.trait.unpin }}</button></template>
          <template v-else>{{ usable ? c.trait.sure : c.trait.learning }} · {{ c.trait.pinHint }}</template>
        </p>

        <div class="tr-signals">
          <button v-for="(name, k) in c.trait.signals" :key="name" type="button" class="tr-signal" @click="signal(k)">{{ name }}</button>
        </div>

        <Transition name="tr-in" mode="out-in">
          <div v-if="t.proposal !== null" key="proposal" class="tr-proposal">
            <span><b>{{ c.trait.proposes }}</b>{{ c.trait.why(t.shorter) }}</span>
            <span class="tr-actions">
              <button type="button" class="tr-ok" @click="accept">{{ c.trait.accept }}</button>
              <button type="button" class="tr-no" @click="decline">{{ c.trait.decline }}</button>
            </span>
          </div>
          <div v-else-if="usable" :key="rule" class="tr-reads">
            <span>{{ c.trait.reads }}</span>
            <b>{{ rule }}</b>
          </div>
        </Transition>
      </div>
      <p v-reveal class="tr-off">{{ c.trait.off }}</p>
    </section>

    <!-- Which small model does which job, and where each one stands today. -->
    <section class="tl">
      <h2 v-reveal>{{ c.tools.heading }}</h2>
      <p v-reveal class="sec-lead">{{ c.tools.lead }}</p>
      <ul class="tl-rows">
        <li v-for="(row, k) in c.tools.rows" :key="row.job" v-reveal="k + 1" class="tl-row">
          <span class="tl-ico"><component :is="toolIcons[k]" :size="17" :stroke-width="1.85" /></span>
          <span class="tl-job">{{ row.job }}</span>
          <span class="tl-tech">
            <template v-for="(part, n) in parts(row.tech)" :key="n"
              ><Term v-if="part.term" :title="part.text" :text="meaning(c.terms, part.text)">{{ part.text }}</Term
              ><template v-else>{{ part.text }}</template></template
            >
          </span>
          <span class="tl-state" :class="row.state">{{ c.tools.states[row.state as 'works' | 'trial' | 'later'] }}<small v-if="row.note"> · {{ row.note }}</small></span>
        </li>
      </ul>
    </section>

    <!-- How a learned model earns the right to act. -->
    <section class="st">
      <h2 v-reveal>{{ c.steps.heading }}</h2>
      <ol v-reveal="1" class="st-line">
        <li v-for="(name, k) in c.steps.names" :key="name">
          <span class="st-n">{{ k + 1 }}</span>{{ name }}<ArrowRight v-if="k < c.steps.names.length - 1" class="st-arrow" :size="16" :stroke-width="2" />
        </li>
      </ol>
      <p v-reveal class="sec-lead">{{ c.steps.text }}</p>
      <p v-reveal class="note">
        <template v-for="(part, n) in parts(c.note)" :key="n"
          ><Term v-if="part.term" :title="part.text" :text="meaning(c.terms, part.text)">{{ part.text }}</Term
          ><template v-else>{{ part.text }}</template></template
        >
      </p>
    </section>

  </div>
</template>

<style scoped>
.knows { max-width: 1040px; margin: 0 auto; padding: 0 16px 80px; }
.intro { padding: 72px 0 40px; }
.intro h1 { font-size: clamp(36px, 6vw, 64px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 20px; }
.intro p { font-size: 20px; line-height: 1.5; color: var(--fg2); margin: 0; }

.lets h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 0 0 20px; }
.board { display: grid; grid-template-columns: 1fr 1.1fr 0.9fr; gap: 16px; align-items: start; }
.col { min-width: 0; }
.label { margin: 0 0 10px; font-size: 14px; font-weight: 600; color: var(--fg2); }

/* The sources */
.sources { margin: 0; padding: 0; list-style: none; display: grid; gap: 6px; }
.source { width: 100%; display: flex; align-items: center; gap: 12px; padding: 10px 12px; border: 0; border-radius: 16px; background: var(--surface); color: var(--fg); font: inherit; text-align: left; cursor: pointer; transition: background 0.3s ease; }
.source:focus-visible { outline: 2px solid var(--logo-a); outline-offset: 2px; }
.source.locked { cursor: default; }
.src-ico { flex: none; width: 34px; height: 34px; border-radius: 50%; display: grid; place-items: center; background: var(--ground); color: var(--fg2); transition: background 0.3s ease, color 0.3s ease; }
.source.on .src-ico { background: color-mix(in srgb, var(--logo-a) 14%, var(--surface)); color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); }
.src-words { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.src-words b { font-size: 15px; font-weight: 600; }
.src-words span { font-size: 13px; color: var(--fg2); }
.source:not(.on) .src-words b { color: var(--fg2); }
.always { flex: none; display: flex; align-items: center; gap: 4px; font-size: 12px; color: var(--fg2); }
.switch { flex: none; position: relative; width: 36px; height: 22px; border-radius: 11px; background: color-mix(in srgb, var(--fg) 16%, transparent); transition: background 0.3s ease; }
.switch i { position: absolute; left: 3px; top: 3px; width: 16px; height: 16px; border-radius: 50%; background: var(--surface); box-shadow: 0 1px 2px rgba(0, 0, 0, 0.18); transition: transform 0.45s cubic-bezier(0.2, 0.9, 0.3, 1.3); }
.source.on .switch { background: var(--logo-a); }
.source.on .switch i { transform: translateX(14px); }

/* What it knows */
.known { padding: 18px; border-radius: 24px; background: var(--raised); box-shadow: 0 0 0 1px var(--line); min-height: 300px; box-sizing: border-box; }
.known-head { display: flex; align-items: center; gap: 10px; margin-bottom: 14px; }
.known-head b { flex: 1; font-size: 16px; font-weight: 600; }
.count { font-size: 13px; color: var(--fg2); }
.seal { position: relative; flex: none; width: 14px; height: 14px; border-radius: 50%; background: var(--logo-a); }
.seal::after { content: ""; position: absolute; right: -3px; bottom: -3px; width: 7px; height: 7px; border-radius: 50%; background: var(--logo-b); box-shadow: 0 0 0 1.5px var(--raised); }
.facts { position: relative; margin: 0; padding: 0; list-style: none; display: grid; gap: 6px; }
.fact { display: flex; align-items: center; gap: 10px; padding: 9px 12px; border-radius: 12px; background: var(--surface); font-size: 15px; line-height: 1.35; }
.from { flex: none; display: flex; gap: 3px; color: color-mix(in srgb, var(--logo-a) 80%, var(--fg2)); }
.empty { margin: 10px 2px 0; font-size: 14px; color: var(--fg2); }
/* A line comes into focus as elastic-ui's blur-in and leaves as a fade; the others ease into place. */
.fact-enter-active { transition: opacity 0.45s ease, filter 0.45s ease; }
.fact-enter-from { opacity: 0; filter: blur(2px); }
.fact-leave-active { position: absolute; left: 0; right: 0; transition: opacity 0.2s ease; }
.fact-leave-to { opacity: 0; }
.fact-move { transition: transform 0.45s cubic-bezier(0.2, 0.9, 0.3, 1.1); }

/* What it does with it */
.outs { display: grid; gap: 10px; }
.out { padding: 16px 18px; border-radius: 20px; background: var(--surface); color: var(--fg2); transition: background 0.4s ease, color 0.4s ease; }
.out b { display: block; margin: 10px 0 4px; font-size: 16px; font-weight: 600; }
.out p { margin: 0; font-size: 14px; line-height: 1.45; }
.out-ico { width: 36px; height: 36px; border-radius: 50%; display: grid; place-items: center; background: var(--ground); transition: background 0.4s ease, color 0.4s ease; }
.out.lit { background: color-mix(in srgb, var(--logo-a) 9%, var(--surface)); color: var(--fg); }
.out.lit .out-ico { background: var(--logo-a); color: #fff; }

.idea { margin: 28px 0 0; font-size: 18px; line-height: 1.55; }
.note { margin: 12px 0 0; font-size: 15px; line-height: 1.55; color: var(--fg2); }

/* Sections after the board */
.tr, .tl, .st { padding-top: 72px; }
.tr h2, .tl h2, .st h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 0 0 12px; }
.sec-lead { margin: 0 0 20px; font-size: 18px; line-height: 1.55; color: var(--fg2); }

/* One trait, inside */
.tr-card { padding: 24px; border-radius: 28px; background: var(--surface); }
.tr-top { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-bottom: 22px; }
.tr-top b { font-size: 17px; font-weight: 600; }
.tr-ctx { display: flex; padding: 3px; border-radius: 999px; background: var(--ground); }
.tr-ctx button { border: 0; padding: 7px 14px; border-radius: 999px; background: transparent; color: var(--fg2); font: inherit; font-size: 14px; cursor: pointer; transition: background 0.3s ease, color 0.3s ease; }
.tr-ctx button.on { background: var(--surface); color: var(--fg); box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08); }
.tr-ctx button:focus-visible, .tr-signal:focus-visible, .tr-knob:focus-visible, .tr-link:focus-visible, .tr-ok:focus-visible, .tr-no:focus-visible { outline: 2px solid var(--logo-a); outline-offset: 2px; }
.tr-scale { display: flex; justify-content: space-between; margin-bottom: 8px; font-size: 13px; color: var(--fg2); }
.tr-track { position: relative; height: 14px; border-radius: 7px; background: var(--ground); cursor: pointer; touch-action: none; }
.tr-band { position: absolute; top: 0; bottom: 0; border-radius: 7px; background: color-mix(in srgb, var(--logo-a) 22%, transparent); transition: left 0.6s cubic-bezier(0.2, 0.9, 0.3, 1.1), width 0.6s cubic-bezier(0.2, 0.9, 0.3, 1.1); }
.tr-ghost { position: absolute; top: 50%; width: 14px; height: 14px; margin: -7px 0 0 -7px; border-radius: 50%; border: 2px dashed var(--logo-a); box-sizing: border-box; background: var(--surface); }
.tr-knob { position: absolute; top: 50%; width: 26px; height: 26px; margin: -13px 0 0 -13px; padding: 0; border: 3px solid var(--surface); border-radius: 50%; display: grid; place-items: center; background: color-mix(in srgb, var(--logo-a) 55%, var(--surface)); color: #fff; box-shadow: 0 1px 4px rgba(0, 0, 0, 0.2); cursor: grab; transition: left 0.6s cubic-bezier(0.2, 0.9, 0.3, 1.1), background 0.3s ease; }
.tr-knob.sure, .tr-knob.pinned { background: var(--logo-a); }
.tr-state { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin: 14px 0 0; font-size: 13px; color: var(--fg2); }
.tr-link { border: 0; padding: 0; background: none; color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); font: inherit; cursor: pointer; text-decoration: underline; text-underline-offset: 0.2em; }
.tr-signals { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 20px; }
.tr-signal { border: 0; padding: 9px 14px; border-radius: 999px; background: var(--ground); color: var(--fg); font: inherit; font-size: 14px; cursor: pointer; transition: background 0.3s ease, transform 0.45s cubic-bezier(0.2, 0.9, 0.3, 1.4); }
.tr-signal:hover { background: color-mix(in srgb, var(--logo-a) 12%, var(--ground)); }
.tr-signal:active { transform: scale(0.95); }
.tr-reads, .tr-proposal { margin-top: 20px; padding: 14px 16px; border-radius: 16px; display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.tr-reads { background: var(--ground); }
.tr-reads span { font-size: 13px; color: var(--fg2); }
.tr-reads b { font-size: 15px; font-weight: 600; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.tr-proposal { background: color-mix(in srgb, var(--logo-a) 10%, var(--surface)); box-shadow: 0 0 0 1px color-mix(in srgb, var(--logo-a) 30%, transparent); font-size: 14px; }
.tr-proposal b { margin-right: 8px; color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); }
.tr-actions { display: flex; gap: 8px; }
.tr-ok, .tr-no { border: 0; padding: 8px 14px; border-radius: 999px; font: inherit; font-size: 14px; font-weight: 500; cursor: pointer; }
.tr-ok { background: var(--logo-a); color: #fff; }
.tr-no { background: var(--surface); color: var(--fg); }
.tr-off { margin: 12px 0 0; font-size: 14px; color: var(--fg2); }
.tr-in-enter-active { transition: opacity 0.45s ease, filter 0.45s ease; }
.tr-in-leave-active { transition: opacity 0.15s ease; }
.tr-in-enter-from { opacity: 0; filter: blur(2px); }
.tr-in-leave-to { opacity: 0; }

/* Each thing with its tool */
.tl-rows { margin: 0; padding: 0; list-style: none; display: grid; gap: 6px; }
.tl-row { display: grid; grid-template-columns: 34px minmax(0, 1.3fr) minmax(0, 1fr) 220px; align-items: center; gap: 14px; padding: 12px 16px; border-radius: 18px; background: var(--surface); }
.tl-ico { width: 34px; height: 34px; border-radius: 50%; display: grid; place-items: center; background: var(--ground); color: var(--fg2); }
.tl-job { font-size: 16px; font-weight: 600; }
.tl-tech { font-size: 15px; color: var(--fg2); }
.tl-tech :deep(.word) { text-align: left; }
.tl-state { justify-self: end; padding: 5px 11px; border-radius: 999px; font-size: 13px; font-weight: 600; white-space: nowrap; }
.tl-state small { font-weight: 400; font-size: 12px; }
.tl-state.works { background: color-mix(in srgb, var(--logo-a) 12%, transparent); color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); }
.tl-state.trial { background: var(--ground); color: var(--fg2); }

/* Before it changes anything */
.st-line { margin: 0 0 18px; padding: 0; list-style: none; display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.st-line li { display: flex; align-items: center; gap: 10px; font-size: 16px; font-weight: 600; }
.st-n { width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; background: color-mix(in srgb, var(--logo-a) 14%, var(--surface)); color: color-mix(in srgb, var(--logo-a) 85%, var(--fg)); font-size: 13px; }
.st-arrow { color: var(--fg2); margin-left: 4px; }

.reveal { opacity: 0; transform: translateY(20px); transition: opacity 0.7s ease, transform 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15); transition-delay: calc(var(--order, 0) * 90ms); }
.reveal.shown { opacity: 1; transform: none; }

@media (max-width: 860px) {
  .board { grid-template-columns: 1fr; }
  .tl-row { grid-template-columns: 34px minmax(0, 1fr); row-gap: 4px; align-items: start; }
  .tl-ico { grid-row: 1 / 4; }
  .tl-tech { grid-column: 2; font-size: 14px; }
  .tl-state { grid-column: 2; justify-self: start; margin-top: 4px; }
  .tr-card { padding: 18px; }
  .label:empty, .col:nth-child(2) .label { display: none; }
  .known { min-height: 0; }
}
@media (pointer: coarse) { .fact-enter-from, .tr-in-enter-from { filter: none; } }
@media (prefers-reduced-motion: reduce) {
  .reveal { opacity: 1; transform: none; transition: none; }
  .source, .src-ico, .switch, .switch i, .out, .out-ico, .fact-enter-active, .fact-leave-active, .fact-move, .tr-band, .tr-knob, .tr-signal, .tr-in-enter-active, .tr-in-leave-active { transition: none; }
}
</style>
