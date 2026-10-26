<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { ArrowLeft, Bell, Eye, MapPin, ScanText, Search } from "@lucide/vue";
import Logo from "./Logo.vue";
import { lang } from "../i18n";
import LangMenu from "./LangMenu.vue";
import { vReveal } from "../motion";

// "Each thing for what it does best", told in full: which job goes to which kind of model, each with a small scene and
// what state it is in today. Only what exists in the code is said to be built.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the header band is as wide as the window
  scrollTo(0, 0);
});
onUnmounted(() => (document.body.style.overflow = ""));

type Status = "built" | "trial" | "later";
const copy = {
  es: {
    back: "Medra",
    title: "Cada cosa para lo que mejor hace",
    lead: "Un LLM sirve para mucho, pero es caro y lento para tareas pequeñas. Medra da cada tarea al modelo que la hace bien, y el LLM entra donde aporta.",
    basics: {
      title: "Qué es cada cosa",
      items: [
        { term: "Modelo", text: "Un programa que aprende de ejemplos en vez de seguir reglas escritas a mano. Por ejemplo, ve qué avisos aceptas y cuáles descartas, y aprende a prever los siguientes." },
        { term: "LLM", text: "Un modelo de lenguaje grande, como el que hay detrás de un chat de IA. Entiende y escribe texto sobre casi cualquier tema, pero cada respuesta tarda y suele hacerse en la nube, con un coste por uso." },
        { term: "Modelo pequeño", text: "Un modelo entrenado para una sola tarea, como leer el texto de una foto. Responde al momento y cabe en el móvil o en tu servidor." },
      ],
    },
    status: { built: "Hecho", trial: "En prueba", later: "Pendiente" } as Record<Status, string>,
    items: [
      { key: "router", status: "built" as Status, title: "¿Para quién es este aviso?", text: "El router compara cada aviso con lo que hace cada agente, por palabras (BM25) y por significado (embeddings), y le da una nota de 0 a 1. Desde 0,6 el aviso es suyo; en la duda decide un LLM, si lo activas.", term: ["BM25 y embeddings", "BM25 es la fórmula de los buscadores clásicos: puntúa por las palabras en común y da más peso a las poco frecuentes. Un embedding es un vector que resume lo que significa un texto, y lo calcula un modelo pequeño en tu servidor."] },
      { key: "wake", status: "trial" as Status, title: "¿Merece la pena despertarlo?", text: "Antes de que un agente se ponga a trabajar por su cuenta, una regresión logística calcula si merece la pena. Aprende de lo que haces después: si abres o usas lo que hizo, o si lo descartas o lo ignoras. Por ahora solo observa: anota su apuesta y las reglas deciden.", term: ["Regresión logística", "un modelo sencillo que aprende de ejemplos y da una probabilidad entre 0 y 1."] },
      { key: "search", status: "built" as Status, title: "Buscar por lo que significa", text: "Un modelo pequeño convierte cada línea de tus notas en un vector, en tu servidor. Así encuentra la que buscas aunque no comparta ni una palabra con tu pregunta.", term: ["Vector", "una lista de números que resume lo que dice un texto. Dos textos que dicen algo parecido quedan cerca."] },
      { key: "places", status: "built" as Status, title: "Tus sitios, sin escribirlos", text: "Medra apunta dónde te quedas al menos 10 minutos, y HDBSCAN agrupa esas paradas en lugares. Los que repites varios días se vuelven habituales.", term: ["HDBSCAN", "un método que junta las paradas cercanas en grupos sin saber antes cuántos habrá."] },
      { key: "phone", status: "built" as Status, title: "En el propio móvil", text: "Leer el texto de una foto y traducir se hacen en el teléfono, con ML Kit. Lo que lees no sale de él.", term: ["ML Kit", "los modelos de Google que funcionan dentro del propio Android."] },
      { key: "special", status: "later" as Status, title: "Modelos hechos para una tarea", text: "Un modelo de pantallas, uno de iconos y adaptadores LoRA sobre un modelo base pequeño. Documentado; llega después.", term: ["LoRA", "una pieza pequeña que se acopla a un modelo base y lo especializa en una tarea, sin volver a entrenarlo entero."] },
    ],
    notif: "Aula virtual: entrega de Redes el viernes",
    agents: ["Estudios", "Boxeo", "Finanzas"],
    worth: "merece la pena",
    query: "¿cuándo entreno?",
    found: "Sáb: espalda, 40 min",
    placeNames: ["Casa", "Gimnasio", "Clase"],
    scanned: ["Examen de redes", "Viernes, 10:00"],
    adapters: ["Pantallas", "Iconos", "Títulos"],
    base: "Modelo base",
    where: "Cada tarea corre en el móvil, en tu servidor o en la nube, según privacidad, batería y coste. Y todas se pueden apagar.",
  },
  en: {
    back: "Medra",
    title: "Each thing for what it does best",
    lead: "An LLM does a lot, but it is costly and slow for small jobs. Medra gives each job to the model that does it well, and the LLM comes in where it adds something.",
    basics: {
      title: "What each thing is",
      items: [
        { term: "Model", text: "A program that learns from examples instead of following rules written by hand. For instance, it sees which notifications you accept and which you dismiss, and learns to predict the next ones." },
        { term: "LLM", text: "A large language model, like the one behind an AI chat. It understands and writes text on almost any subject, but each answer takes time and usually runs in the cloud, at a cost per use." },
        { term: "Small model", text: "A model trained for a single job, such as reading the text in a photo. It answers at once and fits on the phone or on your server." },
      ],
    },
    status: { built: "Built", trial: "On trial", later: "Later" } as Record<Status, string>,
    items: [
      { key: "router", status: "built" as Status, title: "Who is this notification for?", text: "The router compares each notification with what each agent does, by words (BM25) and by meaning (embeddings), and gives it a score from 0 to 1. From 0.6 it is theirs; in doubt an LLM decides, if you turn it on.", term: ["BM25 and embeddings", "BM25 is the formula of classic search engines: it scores by the words in common and gives more weight to rare ones. An embedding is a vector that sums up what a text means, worked out by a small model on your server."] },
      { key: "wake", status: "trial" as Status, title: "Is it worth waking it?", text: "Before an agent starts working on its own, a logistic regression works out whether it is worth it. It learns from what you do next: whether you open or use what it did, or dismiss or ignore it. For now it only watches: it notes its guess and the rules decide.", term: ["Logistic regression", "a simple model that learns from examples and gives a probability between 0 and 1."] },
      { key: "search", status: "built" as Status, title: "Search by meaning", text: "A small model turns each line of your notes into a vector, on your server. So it finds the one you want even with no word in common with your question.", term: ["Vector", "a list of numbers that sums up what a text says. Two texts that say something similar end up close."] },
      { key: "places", status: "built" as Status, title: "Your places, without typing them", text: "Medra notes where you stay for at least 10 minutes, and HDBSCAN groups those stops into places. The ones you return to on several days become usual.", term: ["HDBSCAN", "a method that gathers nearby stops into groups without knowing beforehand how many there will be."] },
      { key: "phone", status: "built" as Status, title: "On the phone itself", text: "Reading the text in a photo and translating happen on the phone, with ML Kit. What you read does not leave it.", term: ["ML Kit", "Google's models that run inside Android itself."] },
      { key: "special", status: "later" as Status, title: "Models made for one job", text: "A screen model, an icon model and LoRA adapters on a small base model. Documented; it comes later.", term: ["LoRA", "a small add-on that fits onto a base model and specialises it in one job, without training it all again."] },
    ],
    notif: "Classroom: Networks work due Friday",
    agents: ["Studies", "Boxing", "Money"],
    worth: "worth it",
    query: "when do I train?",
    found: "Sat: back, 40 min",
    placeNames: ["Home", "Gym", "Class"],
    scanned: ["Networks exam", "Friday, 10:00"],
    adapters: ["Screens", "Icons", "Titles"],
    base: "Base model",
    where: "Each job runs on the phone, on your server or in the cloud, by privacy, battery and cost. And every one can be turned off.",
  },
};
const c = computed(() => copy[lang.value]);
const scores = [0.82, 0.14, 0.06];
const history = [1, 1, 0, 1, 1, 1, 0, 1, 1, 0];
// Points of the search scene: notes scattered by meaning; the first is the one the question lands near.
const notes = [
  [62, 34], [70, 44], [56, 52], [18, 22], [26, 70], [84, 76], [40, 84], [12, 56], [88, 18], [34, 40],
];
// Location points that gather into three places.
const pts = Array.from({ length: 27 }, (_, i) => {
  const home = [[22, 30], [70, 26], [46, 72]][i % 3];
  const a = (i * 137.5 * Math.PI) / 180;
  const r = 6 + ((i * 7) % 16);
  return { x: home[0] + Math.cos(a) * r, y: home[1] + Math.sin(a) * r, g: i % 3 };
});

// A scene plays only while it is on screen.
const seen = ref<Record<string, boolean>>({});
let watch: IntersectionObserver | undefined;
onMounted(() => {
  watch = new IntersectionObserver(
    (es) => es.forEach((e) => (seen.value = { ...seen.value, [(e.target as HTMLElement).dataset.key!]: e.isIntersecting })),
    { threshold: 0.35 },
  );
  document.querySelectorAll<HTMLElement>(".models .scene").forEach((el) => watch!.observe(el));
});
onUnmounted(() => watch?.disconnect());
</script>

<template>
  <div class="models">
    <header class="top">
      <a class="back" href="#"><ArrowLeft :size="18" :stroke-width="2" /><Logo /><b>{{ c.back }}</b></a>
      <LangMenu />
    </header>

    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
    </section>

    <!-- The three words the rest of the page uses, defined before it uses them. -->
    <section class="basics">
      <h2 v-reveal>{{ c.basics.title }}</h2>
      <div class="cards">
        <div v-for="(b, k) in c.basics.items" :key="b.term" v-reveal="k" class="card">
          <h3>{{ b.term }}</h3>
          <p>{{ b.text }}</p>
        </div>
      </div>
    </section>

    <section v-for="(item, i) in c.items" :key="item.key" class="item" :class="{ flip: i % 2 === 1 }">
      <div v-reveal class="words">
        <h2>{{ item.title }}</h2>
        <p>{{ item.text }}</p>
        <p class="term"><dfn>{{ item.term[0] }}</dfn>: {{ item.term[1] }}</p>
      </div>
      <div v-reveal="1" class="scene" :data-key="item.key" :class="[item.key, { run: seen[item.key] }]" aria-hidden="true">
        <!-- The router: a notification, three agents scored, the one over the line takes it. -->
        <template v-if="item.key === 'router'">
          <span class="notif"><Bell :size="15" :stroke-width="2" />{{ c.notif }}</span>
          <div class="lanes">
            <div v-for="(name, k) in c.agents" :key="name" class="lane" :class="{ win: k === 0 }">
              <span class="who">{{ name }}<b v-if="k === 0" class="got"><Bell :size="12" :stroke-width="2.5" /></b></span>
              <span class="track"><i :style="{ '--s': scores[k] }" /></span>
              <span class="num">{{ scores[k].toFixed(2).replace('.', lang === 'es' ? ',' : '.') }}</span>
            </div>
            <span class="line"><em>0,6</em></span>
          </div>
        </template>

        <!-- The wake model: past decisions arrive, the needle settles, the eye says it only watches. -->
        <template v-else-if="item.key === 'wake'">
          <svg class="gauge" viewBox="0 0 200 110">
            <path class="arc" d="M20 100 A80 80 0 0 1 180 100" />
            <path class="arc fill" d="M20 100 A80 80 0 0 1 180 100" />
            <line class="needle" x1="100" y1="100" x2="100" y2="34" />
            <circle cx="100" cy="100" r="6" />
          </svg>
          <span class="p">0,78 · {{ c.worth }}</span>
          <div class="past"><i v-for="(h, k) in history" :key="k" :class="{ yes: h === 1 }" :style="{ animationDelay: k * 0.12 + 's' }" /></div>
          <span class="shadow"><Eye :size="15" :stroke-width="2" /></span>
        </template>

        <!-- Search by meaning: notes as points, the question lands, its nearest note lights. -->
        <template v-else-if="item.key === 'search'">
          <div class="space">
            <i v-for="(n, k) in notes" :key="k" class="pt" :class="{ near: k === 0 }" :style="{ left: n[0] + '%', top: n[1] + '%' }" />
            <span class="q" style="left: 66%; top: 26%"><Search :size="13" :stroke-width="2.25" />{{ c.query }}</span>
            <span class="hit" style="left: 62%; top: 34%">{{ c.found }}</span>
          </div>
        </template>

        <!-- Places: scattered points gather into three places with names. -->
        <template v-else-if="item.key === 'places'">
          <div class="map">
            <i v-for="(p, k) in pts" :key="k" class="loc" :style="{ '--x': p.x + '%', '--y': p.y + '%', '--hx': [22, 70, 46][p.g] + '%', '--hy': [30, 26, 72][p.g] + '%' }" />
            <span v-for="(name, g) in c.placeNames" :key="name" class="pin" :style="{ left: [22, 70, 46][g] + '%', top: [30, 26, 72][g] + '%', animationDelay: g * 0.15 + 's' }"><MapPin :size="14" :stroke-width="2.25" />{{ name }}</span>
          </div>
        </template>

        <!-- On the phone: a photo of a page is scanned and its lines come out as text. -->
        <template v-else-if="item.key === 'phone'">
          <div class="photo">
            <i v-for="k in 5" :key="k" class="ink" />
            <span class="beam" />
          </div>
          <div class="out">
            <span v-for="(line, k) in c.scanned" :key="line" :style="{ animationDelay: k * 0.2 + 's' }"><ScanText v-if="k === 0" :size="14" :stroke-width="2" />{{ line }}</span>
          </div>
        </template>

        <!-- Specialists: adapters slot onto a small base model. -->
        <template v-else>
          <div class="stack">
            <span v-for="(a, k) in c.adapters" :key="a" class="adapter" :style="{ animationDelay: k * 0.25 + 's' }">{{ a }}</span>
            <span class="base">{{ c.base }}</span>
          </div>
        </template>
      </div>
    </section>

    <p v-reveal class="where">{{ c.where }}</p>
  </div>
</template>

<style scoped>
.models { max-width: 1040px; margin: 0 auto; padding: 0 16px 80px; }
.top { position: sticky; top: 0; z-index: 10; height: 56px; display: flex; align-items: center; justify-content: space-between; }
.top::before { content: ""; position: absolute; inset: 0; left: 50%; width: 100vw; margin-left: -50vw; z-index: -1; background: color-mix(in srgb, var(--ground) 82%, transparent); backdrop-filter: blur(14px); }
.back { display: flex; align-items: center; gap: 10px; color: var(--fg); text-decoration: none; }
.back :deep(.logo) { width: 26px; height: 26px; }
.back b { font-weight: 600; }
.intro { padding: 72px 0 40px; }
.intro h1 { font-size: clamp(36px, 6vw, 64px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 20px; }
.intro p { font-size: 20px; line-height: 1.5; color: var(--fg2); margin: 0; }

.basics { padding: 8px 0 32px; }
.basics h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 0 0 20px; }
.cards { display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px; }
.card { padding: 24px; border-radius: 24px; background: var(--surface); }
.card h3 { font-size: 20px; line-height: 1.2; margin: 0 0 10px; }
.card p { font-size: 16px; line-height: 1.55; color: var(--fg2); margin: 0; }
.words .term { font-size: 15px; margin-top: 14px; padding-top: 14px; border-top: 1px solid color-mix(in srgb, var(--fg) 10%, transparent); }
.term dfn { font-style: normal; font-weight: 600; color: var(--fg); }
.item { display: grid; grid-template-columns: 1fr 1.1fr; gap: 48px; align-items: center; padding: 56px 0; }
.item.flip .words { order: 2; }
.words h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 12px 0 10px; }
.words p { font-size: 17px; line-height: 1.55; color: var(--fg2); margin: 0; }
.status { display: inline-block; font-size: 12px; font-weight: 600; padding: 4px 10px; border-radius: 999px; }
.status.built { background: color-mix(in srgb, #2f8f5b 16%, transparent); color: #2f8f5b; }
.status.trial { background: color-mix(in srgb, var(--logo-a) 16%, transparent); color: var(--logo-a); }
.status.later { background: color-mix(in srgb, var(--fg) 8%, transparent); color: var(--fg2); }
.where { font-size: 20px; line-height: 1.5; max-width: 760px; margin: 40px 0 0; }

/* Every scene: a soft panel, a 6 s loop that runs only while it is in view. */
.scene { --loop: 6s; --spring: cubic-bezier(0.2, 0.9, 0.3, 1.2); position: relative; height: 300px; border-radius: 24px; background: var(--surface); overflow: hidden; }
.scene * { animation-play-state: paused !important; }
.scene.run * { animation-play-state: running !important; }

/* Router */
.notif { position: absolute; top: 26px; left: 50%; display: flex; align-items: center; gap: 6px; padding: 8px 14px; border-radius: 999px; background: var(--fg); color: var(--ground); font-size: 14px; font-weight: 500; white-space: nowrap; animation: notif var(--loop) var(--spring) infinite; }
@keyframes notif { 0% { opacity: 0; transform: translate(-50%, -14px); } 8%, 50% { opacity: 1; transform: translate(-50%, 0); } 60%, 100% { opacity: 0; transform: translate(-50%, 18px) scale(0.92); } }
.lanes { position: absolute; left: 28px; right: 28px; top: 96px; display: flex; flex-direction: column; gap: 18px; }
.lane { display: grid; grid-template-columns: 96px 1fr 44px; align-items: center; gap: 12px; font-size: 14px; }
.who { display: flex; align-items: center; gap: 6px; font-weight: 500; }
/* The notification is now Boxeo's: a small bell pops beside its name as the notice leaves. */
.got { display: grid; place-items: center; flex: none; width: 20px; height: 20px; border-radius: 50%; background: var(--logo-a); color: #fff; transform: scale(0); animation: got var(--loop) var(--spring) infinite; }
@keyframes got { 0%, 56% { transform: scale(0); } 64%, 92% { transform: scale(1); } 100% { transform: scale(0); } }
.track { height: 12px; border-radius: 6px; background: color-mix(in srgb, var(--fg) 8%, transparent); overflow: hidden; }
.track i { display: block; height: 100%; width: calc(var(--s) * 100%); border-radius: 6px; background: color-mix(in srgb, var(--fg) 25%, transparent); transform-origin: left; animation: score var(--loop) ease-out infinite; }
.win .track i { background: var(--logo-a); }
@keyframes score { 0%, 14% { transform: scaleX(0); } 40%, 92% { transform: scaleX(1); } 100% { transform: scaleX(0); } }
.num { font-variant-numeric: tabular-nums; color: var(--fg2); text-align: right; }
.win .who, .win .num { animation: win var(--loop) ease-out infinite; }
@keyframes win { 0%, 42% { color: var(--fg2); } 48%, 92% { color: var(--logo-a); font-weight: 600; } 100% { color: var(--fg2); } }
.line { position: absolute; top: -10px; bottom: -10px; left: calc(108px + (100% - 164px) * 0.6); border-left: 2px dashed color-mix(in srgb, var(--fg) 30%, transparent); }
.line em { position: absolute; bottom: -22px; left: -10px; font-style: normal; font-size: 12px; color: var(--fg2); }

/* Wake */
.gauge { position: absolute; left: 50%; top: 34px; width: 240px; transform: translateX(-50%); overflow: visible; }
.arc { fill: none; stroke: color-mix(in srgb, var(--fg) 10%, transparent); stroke-width: 14; stroke-linecap: round; }
.arc.fill { stroke: var(--logo-a); stroke-dasharray: 252; stroke-dashoffset: 252; animation: gfill var(--loop) ease-in-out infinite; }
@keyframes gfill { 0%, 30% { stroke-dashoffset: 252; } 55%, 92% { stroke-dashoffset: 55; } 100% { stroke-dashoffset: 252; } }
.needle { stroke: var(--fg); stroke-width: 4; stroke-linecap: round; transform-origin: 100px 100px; animation: needle var(--loop) var(--spring) infinite; }
@keyframes needle { 0%, 30% { transform: rotate(-90deg); } 55%, 92% { transform: rotate(50deg); } 100% { transform: rotate(-90deg); } }
.gauge circle { fill: var(--fg); }
.p { position: absolute; top: 178px; left: 50%; transform: translateX(-50%); font-weight: 600; white-space: nowrap; animation: fadein var(--loop) ease-out infinite; }
@keyframes fadein { 0%, 52% { opacity: 0; } 60%, 92% { opacity: 1; } 100% { opacity: 0; } }
.past { position: absolute; bottom: 30px; left: 50%; transform: translateX(-50%); display: flex; gap: 8px; }
.past i { width: 14px; height: 14px; border-radius: 50%; border: 2px solid var(--logo-a); animation: drop var(--loop) var(--spring) infinite backwards; }
.past i.yes { background: var(--logo-a); }
@keyframes drop { 0% { opacity: 0; transform: translateY(-10px); } 6%, 92% { opacity: 1; transform: none; } 100% { opacity: 0; } }
.shadow { position: absolute; top: 18px; right: 18px; color: var(--fg2); }

/* Search */
.space { position: absolute; inset: 24px; }
.pt { position: absolute; width: 12px; height: 12px; margin: -6px; border-radius: 50%; background: color-mix(in srgb, var(--fg) 22%, transparent); animation: pt var(--loop) ease-out infinite; }
.pt.near { animation-name: near; }
@keyframes pt { 0%, 40% { opacity: 1; } 55%, 92% { opacity: 0.35; } 100% { opacity: 1; } }
@keyframes near { 0%, 40% { background: color-mix(in srgb, var(--fg) 22%, transparent); transform: scale(1); } 52%, 92% { background: var(--logo-a); transform: scale(1.8); } 100% { transform: scale(1); } }
.q { position: absolute; display: flex; align-items: center; gap: 5px; padding: 6px 11px; border-radius: 999px; background: var(--fg); color: var(--ground); font-size: 13px; font-weight: 500; white-space: nowrap; transform: translate(-50%, -150%); animation: q var(--loop) var(--spring) infinite; }
@keyframes q { 0% { opacity: 0; transform: translate(-50%, -300%); } 12%, 92% { opacity: 1; transform: translate(-50%, -150%); } 100% { opacity: 0; } }
.hit { position: absolute; padding: 6px 11px; border-radius: 10px; background: var(--ground); font-size: 13px; font-family: var(--mono); white-space: nowrap; transform: translate(-50%, 70%); animation: fadein var(--loop) ease-out infinite; }

/* Places */
.map { position: absolute; inset: 0; background-image: linear-gradient(color-mix(in srgb, var(--fg) 5%, transparent) 1px, transparent 1px), linear-gradient(90deg, color-mix(in srgb, var(--fg) 5%, transparent) 1px, transparent 1px); background-size: 32px 32px; }
.loc { position: absolute; width: 8px; height: 8px; margin: -4px; border-radius: 50%; background: var(--logo-a); left: var(--x); top: var(--y); animation: gather var(--loop) ease-in-out infinite; }
@keyframes gather { 0%, 20% { left: var(--x); top: var(--y); opacity: 0.8; } 50%, 92% { left: var(--hx); top: var(--hy); opacity: 0; } 100% { left: var(--x); top: var(--y); opacity: 0; } }
.pin { position: absolute; display: flex; align-items: center; gap: 4px; padding: 6px 10px; border-radius: 999px; background: var(--fg); color: var(--ground); font-size: 13px; font-weight: 600; transform: translate(-50%, -50%); animation: pin var(--loop) var(--spring) infinite backwards; }
@keyframes pin { 0%, 46% { opacity: 0; transform: translate(-50%, -50%) scale(0.5); } 54%, 92% { opacity: 1; transform: translate(-50%, -50%) scale(1); } 100% { opacity: 0; } }

/* On the phone */
.photo { position: absolute; left: 36px; top: 40px; width: 42%; height: 220px; border-radius: 14px; background: var(--ground); padding: 22px 18px; display: flex; flex-direction: column; gap: 14px; overflow: hidden; transform: rotate(-3deg); }
.ink { height: 9px; border-radius: 5px; background: color-mix(in srgb, var(--fg) 30%, transparent); }
.ink:nth-child(2) { width: 70%; } .ink:nth-child(4) { width: 85%; } .ink:nth-child(5) { width: 55%; }
.beam { position: absolute; left: 0; right: 0; height: 3px; background: var(--logo-a); box-shadow: 0 0 18px 4px color-mix(in srgb, var(--logo-a) 50%, transparent); animation: beam var(--loop) ease-in-out infinite; }
@keyframes beam { 0%, 8% { top: 0; opacity: 0; } 12% { opacity: 1; } 45% { top: 100%; opacity: 1; } 50%, 100% { top: 100%; opacity: 0; } }
.out { position: absolute; right: 32px; top: 50%; transform: translateY(-50%); width: 42%; display: flex; flex-direction: column; gap: 10px; }
.out span { display: flex; align-items: center; gap: 6px; padding: 10px 12px; border-radius: 12px; background: var(--ground); font-size: 14px; font-weight: 500; animation: line var(--loop) var(--spring) infinite backwards; }
@keyframes line { 0%, 46% { opacity: 0; transform: translateX(-16px); } 54%, 92% { opacity: 1; transform: none; } 100% { opacity: 0; } }

/* Specialists: dimmer, since they are later. */
.stack { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; }
.adapter { width: 52%; padding: 10px; border-radius: 12px; text-align: center; font-size: 14px; font-weight: 600; background: color-mix(in srgb, var(--logo-a) 18%, transparent); color: var(--logo-a); border: 1.5px dashed color-mix(in srgb, var(--logo-a) 50%, transparent); animation: slot var(--loop) var(--spring) infinite backwards; }
@keyframes slot { 0%, 10% { opacity: 0; transform: translateY(-30px); } 24%, 92% { opacity: 1; transform: none; } 100% { opacity: 0; } }
.base { width: 64%; padding: 18px; border-radius: 14px; text-align: center; font-weight: 600; background: var(--fg); color: var(--ground); }

@media (max-width: 760px) {
  .cards { grid-template-columns: 1fr; }
  .item { grid-template-columns: 1fr; gap: 20px; padding: 36px 0; }
  .item.flip .words { order: 0; }
  .scene { height: 260px; }
  .lane { grid-template-columns: 90px 1fr 40px; }
  .line { left: calc(102px + (100% - 154px) * 0.6); }
}
@media (prefers-reduced-motion: reduce) {
  .scene * { animation: none !important; }
}
</style>
