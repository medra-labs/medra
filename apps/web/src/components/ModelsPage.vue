<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { Bell, Eye, Languages, MapPin, Mic, ScanText, Search, Smartphone, Volume2 } from "@lucide/vue";
import { lang } from "../i18n";
import Term from "./Term.vue";
import { vReveal } from "../motion";

// "Specialised models", told in full: which job goes to which kind of model, each with a small scene and
// what state it is in today. Only what exists in the code is said to be built.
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

const capIcons = [ScanText, Languages, Volume2, Mic];

type Status = "built" | "trial" | "later";
const copy = {
  es: {
    back: "Medra",
    title: "Modelos específicos",
    lead: "Para cada tarea buscamos un modelo de machine learning específico, el que mejor la resuelve, en vez de recurrir a un LLM para todo. Conocer a la persona o personalizar el sistema son problemas distintos de escribir un texto, y cada uno tiene su propio modelo, mientras el LLM se ocupa de lo que pide lenguaje.",
    status: { built: "Hecho", trial: "En prueba", later: "Pendiente" } as Record<Status, string>,
    items: [
      { key: "router", status: "built" as Status, title: "¿Para quién es este aviso?", text: "Cada aviso se compara con lo que hace cada agente, por las palabras ([[BM25]]) y por lo que significan ([[embeddings]]), y se lo queda el que pase de 0,6, o lo decide un LLM si lo activas y hay duda.", terms: {"BM25": "La fórmula de los buscadores clásicos: puntúa por las palabras en común y da más peso a las poco frecuentes.", "embeddings": "Una lista de números que resume lo que significa un texto, de modo que dos textos parecidos quedan cerca."} },
      { key: "wake", status: "trial" as Status, title: "¿Merece la pena despertarlo?", text: "Una [[regresión logística]] estima si merece la pena que un agente se ponga a trabajar por su cuenta y aprende de si luego usas lo que hizo o lo descartas, aunque por ahora solo observa mientras deciden las reglas.", terms: {"regresión logística": "Un modelo sencillo que aprende de ejemplos y da una probabilidad entre 0 y 1."} },
      { key: "search", status: "trial" as Status, title: "Buscar por palabras y por significado", text: "Si activas la [[búsqueda híbrida]], tus notas se buscan de dos formas a la vez, por las palabras que comparten con tu pregunta y por lo que significan, y las dos listas se juntan en una, así que encuentras la línea que buscas aunque no use tus mismas palabras.", terms: {"búsqueda híbrida": "Combina BM25, que puntúa por palabras en común, con embeddings, que comparan significados, y fusiona los dos rankings con RRF."} },
      { key: "places", status: "built" as Status, title: "Tus sitios, sin escribirlos", text: "Medra apunta dónde pasas al menos 10 minutos y [[HDBSCAN]] agrupa esas paradas en lugares, que se vuelven habituales cuando vuelves varios días.", terms: {"HDBSCAN": "Un método que junta las paradas cercanas en grupos sin saber antes cuántos habrá."} },
      { key: "phone", status: "built" as Status, title: "Modelos dentro del móvil", text: "El teléfono trae sus propios modelos y Medra los ofrece como recursos que das a cada app o agente: leer el texto de una foto y traducirlo con [[ML Kit]], reconocer el idioma, leer en voz alta con la voz del sistema y escucharte con su dictado. La foto y lo que traduces no salen del teléfono, y más adelante se sumarán otros, como reconocer imágenes o quitar el fondo de una foto.", terms: {"ML Kit": "Los modelos de Google que funcionan dentro del propio Android, para leer texto, traducir o reconocer un idioma sin conexión."} },
      { key: "special", status: "later" as Status, title: "Lo que viene", text: "Modelos entrenados para una sola cosa, como diseñar pantallas o dibujar iconos, con adaptadores [[LoRA]] sobre un modelo base, que llegarán más adelante.", terms: {"LoRA": "Una pieza pequeña que se acopla a un modelo base y lo especializa en una tarea sin volver a entrenarlo entero."} },
    ],
    notif: "Aula virtual: entrega de Redes el viernes",
    agents: ["Estudios", "Boxeo", "Finanzas"],
    worth: "merece la pena",
    query: "¿cuándo entreno?",
    found: "Sáb: espalda, 40 min",
    placeNames: ["Casa", "Gimnasio", "Clase"],
    caps: ["Leer una foto", "Traducir", "Leer en voz alta", "Escucharte"],
    adapters: ["Pantallas", "Iconos", "Títulos"],
    base: "Modelo base",
  },
  en: {
    back: "Medra",
    title: "Specialised models",
    lead: "For each job we look for a specific machine learning model, the one that solves it best, instead of turning to an LLM for everything. Getting to know the person or personalising the system are different problems from writing a text, and each has its own model, while the LLM takes care of what calls for language.",
    status: { built: "Built", trial: "On trial", later: "Later" } as Record<Status, string>,
    items: [
      { key: "router", status: "built" as Status, title: "Who is this notification for?", text: "Each notification is compared with what each agent does, by its words ([[BM25]]) and by what they mean ([[embeddings]]), and the agent that scores above 0.6 takes it, or an LLM decides when it is unclear, if you turn that on.", terms: {"BM25": "The formula of classic search engines: it scores by the words in common and gives more weight to rare ones.", "embeddings": "A list of numbers that sums up what a text means, so two similar texts end up close."} },
      { key: "wake", status: "trial" as Status, title: "Is it worth waking it?", text: "A [[logistic regression]] estimates whether it is worth an agent starting work on its own and learns from whether you then use what it did or dismiss it, though for now it only watches while the rules decide.", terms: {"logistic regression": "A simple model that learns from examples and gives a probability between 0 and 1."} },
      { key: "search", status: "trial" as Status, title: "Search by words and by meaning", text: "If you turn on [[hybrid search]], your notes are searched in two ways at once, by the words they share with your question and by what they mean, and the two lists are merged into one, so you find the line you want even when it does not use your words.", terms: {"hybrid search": "It combines BM25, which scores by shared words, with embeddings, which compare meanings, and fuses the two rankings with RRF."} },
      { key: "places", status: "built" as Status, title: "Your places, without typing them", text: "Medra notes where you spend at least 10 minutes and [[HDBSCAN]] groups those stops into places, which become usual when you return on several days.", terms: {"HDBSCAN": "A method that gathers nearby stops into groups without knowing beforehand how many there will be."} },
      { key: "phone", status: "built" as Status, title: "Models inside the phone", text: "The phone has its own models and Medra offers them as resources you give each app or agent: reading the text in a photo and translating it with [[ML Kit]], recognising the language, reading aloud with the system's voice and listening to you with its dictation. The photo and what you translate never leave the phone, and others will join later, such as recognising images or removing a photo's background.", terms: {"ML Kit": "Google's models that run inside Android itself, to read text, translate or recognise a language offline."} },
      { key: "special", status: "later" as Status, title: "What comes next", text: "Models trained for a single thing, such as designing screens or drawing icons, with [[LoRA]] adapters on a base model, which will come later.", terms: {"LoRA": "A small add-on that fits onto a base model and specialises it in one job without training it all again."} },
    ],
    notif: "Classroom: Networks work due Friday",
    agents: ["Studies", "Boxing", "Money"],
    worth: "worth it",
    query: "when do I train?",
    found: "Sat: back, 40 min",
    placeNames: ["Home", "Gym", "Class"],
    caps: ["Read a photo", "Translate", "Read aloud", "Listen to you"],
    adapters: ["Screens", "Icons", "Titles"],
    base: "Base model",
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

    <section class="intro">
      <h1>{{ c.title }}</h1>
      <p>{{ c.lead }}</p>
    </section>

    <section v-for="(item, i) in c.items" :key="item.key" class="item" :class="{ flip: i % 2 === 1 }">
      <div v-reveal class="words">
        <h2>{{ item.title }}</h2>
        <!-- Each technique is a word that explains itself where it is read (Term, after elastic-ui's). -->
        <p>
          <template v-for="(part, n) in parts(item.text)" :key="n"
            ><Term v-if="part.term" :title="part.text" :text="meaning(item.terms, part.text)">{{ part.text }}</Term
            ><template v-else>{{ part.text }}</template></template
          >
        </p>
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

        <!-- On the phone: its own models, lit one after another, each working inside the phone. -->
        <template v-else-if="item.key === 'phone'">
          <div class="device"><span class="pulse" /><Smartphone :size="30" :stroke-width="1.5" /></div>
          <span v-for="(cap, k) in c.caps" :key="cap" class="cap" :class="`c${k}`" :style="{ animationDelay: k * 1.5 + 's' }"
            ><component :is="capIcons[k]" :size="15" :stroke-width="2" />{{ cap }}</span
          >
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

  </div>
</template>

<style scoped>
.models { max-width: 1040px; margin: 0 auto; padding: 0 16px 80px; }
.intro { padding: 72px 0 40px; }
.intro h1 { font-size: clamp(36px, 6vw, 64px); line-height: 1.04; letter-spacing: -0.03em; margin: 0 0 20px; }
.intro p { font-size: 20px; line-height: 1.5; color: var(--fg2); margin: 0; }

.item { display: grid; grid-template-columns: 1fr 1.1fr; gap: 48px; align-items: center; padding: 56px 0; }
.item.flip .words { order: 2; }
.words h2 { font-size: 28px; line-height: 1.2; letter-spacing: -0.01em; margin: 12px 0 10px; }
.words p { font-size: 17px; line-height: 1.55; color: var(--fg2); margin: 0; }
.status { display: inline-block; font-size: 12px; font-weight: 600; padding: 4px 10px; border-radius: 999px; }
.status.built { background: color-mix(in srgb, #2f8f5b 16%, transparent); color: #2f8f5b; }
.status.trial { background: color-mix(in srgb, var(--logo-a) 16%, transparent); color: var(--logo-a); }
.status.later { background: color-mix(in srgb, var(--fg) 8%, transparent); color: var(--fg2); }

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

/* On the phone: four of its models around it, lit in turn, each with a pulse inside the phone. */
.device { position: absolute; left: 50%; top: 50%; width: 76px; height: 76px; margin: -38px 0 0 -38px; border-radius: 50%; display: grid; place-items: center; background: var(--ground); color: var(--fg); }
.pulse { position: absolute; inset: 0; border-radius: 50%; border: 2px solid var(--logo-a); opacity: 0; animation: pulse 1.5s ease-out infinite; }
@keyframes pulse { 0%, 30% { transform: scale(1); opacity: 0; } 40% { opacity: 0.7; } 100% { transform: scale(1.7); opacity: 0; } }
.cap { position: absolute; display: flex; align-items: center; gap: 7px; padding: 9px 13px; border-radius: 999px; background: var(--ground); color: var(--fg2); font-size: 14px; font-weight: 500; white-space: nowrap; animation: cap var(--loop) ease infinite backwards; }
.c0 { left: 7%; top: 22%; } .c1 { right: 7%; top: 22%; } .c2 { right: 7%; bottom: 22%; } .c3 { left: 7%; bottom: 22%; }
@keyframes cap { 0%, 22%, 100% { background: var(--ground); color: var(--fg2); transform: none; } 4%, 18% { background: var(--logo-a); color: #fff; transform: scale(1.06); } }
/* Specialists: dimmer, since they are later. */
.stack { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; }
.adapter { width: 52%; padding: 10px; border-radius: 12px; text-align: center; font-size: 14px; font-weight: 600; background: color-mix(in srgb, var(--logo-a) 18%, transparent); color: var(--logo-a); border: 1.5px dashed color-mix(in srgb, var(--logo-a) 50%, transparent); animation: slot var(--loop) var(--spring) infinite backwards; }
@keyframes slot { 0%, 10% { opacity: 0; transform: translateY(-30px); } 24%, 92% { opacity: 1; transform: none; } 100% { opacity: 0; } }
.base { width: 64%; padding: 18px; border-radius: 14px; text-align: center; font-weight: 600; background: var(--fg); color: var(--ground); }

@media (max-width: 760px) {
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
