<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { ArrowRight, ArrowUpRight, Bell, Eye, MapPin, NotebookPen, Search, Smartphone, UserRound, GitBranch, Image, LayoutGrid, ListFilter, Mic, NotebookText, MessageCircle, Plug, SlidersHorizontal, Sparkles } from "@lucide/vue";
import PieceView from "./PieceView.vue";
import BetScene from "./BetScene.vue";
import ScreensScroll from "./ScreensScroll.vue";
import Logo from "./Logo.vue";
import DemoLoop from "./DemoLoop.vue";
import Rich from "./Rich.vue";
import { lang } from "../i18n";
import { siGithub } from "simple-icons";
import { landing, repo } from "../landing";
import { vReveal } from "../motion";

// A shorter landing: the question, the three bets with a piece each, what Medra is, where it stands. The main landing; the earlier one is at ?antes.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the fixed header band is as wide as the window
});
onUnmounted(() => (document.body.style.overflow = ""));

const c = computed(() => landing[lang.value]);


// Which bet card the pointer is over; its scene plays while it is.
const hovered = ref(-1);

// The way ahead as a curve through a few points, with no dates. The first one is where it is now.
const xs = [
  { x: 160, y: 200 },
  { x: 500, y: 165 },
  { x: 840, y: 50 },
];
function smooth(pts: { x: number; y: number }[]) {
  let d = `M${pts[0].x},${pts[0].y}`;
  for (let i = 0; i < pts.length - 1; i++) {
    const p0 = pts[i - 1] ?? pts[i];
    const p1 = pts[i];
    const p2 = pts[i + 1];
    const p3 = pts[i + 2] ?? p2;
    d += ` C${p1.x + (p2.x - p0.x) / 6},${p1.y + (p2.y - p0.y) / 6} ${p2.x - (p3.x - p1.x) / 6},${p2.y - (p3.y - p1.y) / 6} ${p2.x},${p2.y}`;
  }
  return d;
}
const path = smooth(xs);
const stops = computed(() => c.value.stands.stops.map((s, i) => ({ ...xs[i], ...s })));

const holdIcons = [GitBranch, SlidersHorizontal, Plug, LayoutGrid];
// The page each bet opens, in the order of the bets.
const betPages = ["#agentes", "#software", "#te-conoce"];
const seeMore = computed(() => (lang.value === "es" ? "Ver más" : "See more"));
const termIcons = [Bell, SlidersHorizontal, Plug, Sparkles, LayoutGrid];
const adapterIcons = [GitBranch, ListFilter, Eye, NotebookText, MessageCircle, LayoutGrid];
const smallIcons = [Mic, Image, GitBranch, ListFilter, Sparkles];
const todayIcons = [NotebookPen, UserRound, MapPin, Search, SlidersHorizontal, Smartphone];
</script>

<template>
  <div class="landing">

    <section class="hero intro">
      <Logo class="mark" />
      <h1>{{ c.hero.question }}</h1>
      <p class="sub">{{ c.hero.sub }}</p>
    </section>

    <section id="how" class="block">
      <h2 v-reveal>{{ c.bets.title }}</h2>
      <div class="bento">
        <!-- Each bet opens its own page: the card is the link, with an arrow at its foot that "See more" comes out of. -->
        <a
          v-for="(bet, i) in c.bets.items"
          :key="bet[0]"
          v-reveal="i + 1"
          :href="betPages[i]"
          class="cell c2 link"
          @mouseenter="hovered = i"
          @mouseleave="hovered = -1"
        >
          <div class="vis"><BetScene :kind="(['agents', 'app', 'habit'] as const)[i]" :active="hovered === i" /></div>
          <h3>{{ bet[0] }}</h3>
          <p>{{ bet[1] }}</p>
          <span class="go foot"><span class="go-text">{{ seeMore }}</span><ArrowUpRight :size="16" :stroke-width="2" /></span>
        </a>
      </div>
    </section>

    <section class="block">
      <h2 v-reveal>{{ c.holds.title }}</h2>
      <div class="bento">
        <!-- Each card wears the logo: its icon in the larger circle, the small companion on its edge.
             A card with a page of its own is a link as a whole, marked by "See more" in its corner. -->
        <component
          :is="i === 0 ? 'a' : 'article'"
          v-for="(item, i) in c.holds.items"
          :key="item[0]"
          v-reveal="i + 1"
          :href="i === 0 ? '#modelos' : undefined"
          class="cell term"
          :class="['c3', { link: i === 0 }]"
        >
          <span class="mark" aria-hidden="true">
            <span class="big"><component :is="holdIcons[i]" :size="17" :stroke-width="1.85" /></span>
            <i class="small" />
          </span>
          <h3>{{ item[0] }}</h3>
          <p>{{ item[1] }}</p>
          <span v-if="i === 0" class="go"><span class="go-text">{{ seeMore }}</span><ArrowUpRight :size="16" :stroke-width="2" /></span>
        </component>
      </div>
    </section>

    <section id="what" class="block prose">
      <h2 v-reveal>{{ c.what.title }}</h2>
      <p v-for="(para, i) in c.what.p" :key="para" v-reveal="i + 1">{{ para }}</p>
    </section>

    <ScreensScroll id="try" />

    <section class="block">
      <a v-reveal class="gcard" :href="repo" target="_blank" rel="noopener">
        <span class="gtext">
          <b>{{ c.github.title }}</b>
          <span>{{ c.github.text }}</span>
          <span class="gcta">{{ c.github.cta }} <ArrowRight :size="16" :stroke-width="2" /></span>
        </span>
        <span class="gmark" aria-hidden="true"><svg viewBox="0 0 24 24"><path :d="siGithub.path" fill="currentColor" /></svg></span>
      </a>
    </section>

    <section id="where" class="block">
      <h2 v-reveal>{{ c.stands.title }}</h2>
      <div v-reveal="1" class="timeline" role="list">
        <svg viewBox="0 0 1000 330" aria-hidden="true">
          <path :d="path" class="ahead" />
        </svg>
        <div
          v-for="(s, i) in stops"
          :key="s.text"
          class="stop"
          :class="{ now: i === 0 }"
          role="listitem"
          :style="{ left: s.x / 10 + '%', top: (s.y / 330) * 100 + '%' }"
        >
          <i class="dot" />
          <span class="when">{{ s.when }}</span>
          <span class="what">{{ s.text }}</span>
        </div>
      </div>
      <ol class="tlist">
        <li v-for="(s, i) in stops" :key="s.text" :class="{ now: i === 0 }"><span class="when">{{ s.when }}</span><span class="what">{{ s.text }}</span></li>
      </ol>
    </section>

    <section class="block name">
      <p v-reveal>{{ c.name[0] }}<em>{{ c.name[1] }}</em>{{ c.name[2] }}</p>
    </section>

    <footer class="foot">
      <Logo class="mini" />
      <p>{{ c.foot }}</p>
    </footer>
  </div>
</template>

<style scoped>
.landing { max-width: 1040px; margin: 0 auto; padding: 0 16px 56px; }


.ghmark { width: 16px; height: 16px; }
.pill { display: inline-flex; align-items: center; gap: 8px; padding: 9px 16px; border-radius: 999px; font-size: 14px; font-weight: 500; text-decoration: none; background: var(--surface); color: var(--fg); transition: background 0.3s; }
.pill:hover { background: var(--raised); }
.pill.solid { background: var(--fill); color: var(--fill-ink); }
.pill.solid:hover { background: color-mix(in srgb, var(--fg) 82%, var(--ground)); }

.hero { display: flex; flex-direction: column; align-items: flex-start; justify-content: center; gap: 24px; min-height: calc(100dvh - 56px); padding-bottom: 56px; }
.mark { width: 64px; height: 64px; }
h1 { margin: 0; font-size: clamp(34px, 6.4vw, 76px); line-height: 1.04; letter-spacing: -0.035em; font-weight: 600; }
.sub { margin: 0; font-size: clamp(18px, 2.2vw, 24px); line-height: 1.3; color: var(--fg2); }
.more { display: inline-flex; align-items: center; gap: 8px; margin-top: 8px; font-size: 14px; font-weight: 500; color: var(--fg); text-decoration: none; }
.more svg { transition: transform 0.4s var(--ease); }
.more:hover svg { transform: translateY(2px) rotate(90deg); }

.block { padding: 72px 0; scroll-margin-top: 72px; }
h2 { margin: 0 0 22px; font-size: 28px; line-height: 1.15; letter-spacing: -0.02em; font-weight: 600; }
.prose p { margin: 0 0 20px; font-size: 20px; line-height: 1.55; color: var(--fg2); }
.prose p:last-child { margin-bottom: 0; }
.note { margin: 24px 0 0; font-size: 14px; color: var(--muted); }

.ico { width: 38px; height: 38px; margin-bottom: 18px; border-radius: 12px; background: var(--ground); display: grid; place-items: center; color: var(--fg2); }
.bento { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 16px; }
.cell { background: var(--surface); border-radius: 24px; padding: 20px; display: flex; flex-direction: column; min-width: 0; }
.c3 { grid-column: span 3; }
.c2 { grid-column: span 2; }
.vis { background: var(--ground); border-radius: 16px; padding: 16px; min-height: 210px; display: flex; flex-direction: column; justify-content: center; gap: 8px; margin-bottom: 20px; pointer-events: none; user-select: none; }
.cell h3 { margin: 0 0 6px; font-size: 20px; line-height: 1.25; letter-spacing: -0.01em; font-weight: 600; }
.cell p { margin: 0; font-size: 16px; line-height: 1.5; color: var(--fg2); }
.split { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 56px; align-items: center; }
.splittext p { margin: 0 0 18px; font-size: 20px; line-height: 1.55; color: var(--fg2); }
.splittext h3 { margin: 26px 0 8px; font-size: 18px; font-weight: 600; letter-spacing: -0.01em; }
.splittext p:last-child { margin-bottom: 0; }
.wide { margin-bottom: 0; padding: 20px; background: var(--surface); }
.flip .wide { order: -1; }
.c2 .vis { height: 280px; overflow: hidden; }
.smalls { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; }
.smalls li { display: grid; grid-template-columns: 18px auto minmax(0, 1fr); gap: 10px; align-items: center; padding: 9px 12px; border-radius: 12px; background: var(--surface); font-size: 13px; }
.smalls svg { color: var(--muted); }
.smalls b { font-weight: 600; }
.smalls span { color: var(--fg2); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.lora { align-items: stretch; gap: 14px; }
.base { background: var(--surface); border-radius: 14px; padding: 16px; display: flex; flex-direction: column; gap: 2px; text-align: center; }
.base b { font-size: 16px; font-weight: 600; }
.base span { font-size: 12px; color: var(--muted); }
.adapters { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; }
.adapters li { display: flex; align-items: center; gap: 6px; padding: 7px 9px; border-radius: 999px; background: var(--surface); font-size: 12px; font-weight: 500; color: var(--fg2); white-space: nowrap; }
.adapters svg { flex: none; color: var(--muted); }


.try { display: grid; grid-template-columns: minmax(0, 1fr) 340px; gap: 64px; align-items: center; }
.trytext p { margin: 0 0 24px; font-size: 20px; line-height: 1.55; color: var(--fg2); }
.stage { display: flex; justify-content: center; }


.short { margin: 0 0 28px; font-size: 20px; line-height: 1.55; color: var(--fg2); }
.timeline { position: relative; width: 100%; aspect-ratio: 1000 / 330; }
.timeline svg { position: absolute; inset: 0; width: 100%; height: 100%; overflow: visible; }
.ahead { fill: none; stroke: var(--muted); stroke-width: 2; stroke-dasharray: 3 7; stroke-linecap: round; opacity: 0.7; }
.stop { position: absolute; transform: translate(-50%, -7px); width: 190px; display: flex; flex-direction: column; align-items: center; gap: 4px; text-align: center; }
.dot { width: 14px; height: 14px; border-radius: 50%; background: var(--ground); box-shadow: inset 0 0 0 2px var(--muted); position: relative; z-index: 1; margin-bottom: 8px; }
.stop.now .dot { background: var(--logo-a); box-shadow: none; animation: here 2.4s ease-out infinite; }
@keyframes here { from { box-shadow: 0 0 0 0 color-mix(in srgb, var(--logo-a) 45%, transparent); } to { box-shadow: 0 0 0 14px transparent; } }
.when { font: 500 12px var(--mono); color: var(--muted); }
.what { font-size: 16px; line-height: 1.35; color: var(--fg2); }
.stop.now .when, .stop.now .what { color: var(--fg); }
.tlist { display: none; list-style: none; margin: 0; padding: 0; }
.tlist li { display: grid; grid-template-columns: 64px minmax(0, 1fr); gap: 12px; padding: 8px 0; }
.tlist .what { font-size: 18px; }
.tlist .now .what, .tlist .now .when { color: var(--fg); }

.name p { margin: 0; font-size: clamp(26px, 4vw, 44px); line-height: 1.18; letter-spacing: -0.025em; font-weight: 500; }
.name em { font-style: italic; color: var(--fg); }

.gcard { display: flex; align-items: center; justify-content: space-between; gap: 32px; padding: 40px 44px; border-radius: 28px; background: var(--surface); color: var(--fg); text-decoration: none; transition: background 0.4s, transform 0.5s var(--ease); }
.gcard:hover { background: var(--raised); transform: translateY(-3px); }
.gtext { display: flex; flex-direction: column; gap: 10px; min-width: 0; }
.gtext b { font-size: clamp(24px, 3.4vw, 36px); line-height: 1.15; letter-spacing: -0.02em; font-weight: 600; }
.gtext > span:not(.gcta) { font-size: 20px; line-height: 1.5; color: var(--fg2); }
.gcta { display: inline-flex; align-items: center; gap: 8px; margin-top: 8px; font-size: 14px; font-weight: 500; }
.gcta svg { transition: transform 0.4s var(--ease); }
.gcard:hover .gcta svg { transform: translateX(4px); }
.gmark { flex: none; width: 132px; height: 132px; border-radius: 50%; background: var(--ground); display: grid; place-items: center; color: var(--fg); }
.gmark svg { width: 64px; height: 64px; }
.foot { display: flex; flex-wrap: wrap; align-items: center; gap: 14px; padding: 32px 0 0; }
.mini { width: 24px; height: 24px; }
.foot p { margin: 0; flex: 1; min-width: 220px; font-size: 14px; color: var(--fg2); }

@media (max-width: 860px) {
  .hero { padding-bottom: 32px; }
  .c3, .c2 { grid-column: span 6; }
  .split { grid-template-columns: minmax(0, 1fr); gap: 32px; }
  .flip .wide { order: 0; }
  .timeline { display: none; }
  .tlist { display: block; }
  .gcard { flex-direction: column-reverse; align-items: flex-start; padding: 28px; }
  .gmark { width: 88px; height: 88px; }
  .gmark svg { width: 44px; height: 44px; }
    .try { grid-template-columns: minmax(0, 1fr); gap: 40px; }
  .today .bento { gap: 10px; }
  .today .cell { grid-column: span 3; padding: 16px; border-radius: 20px; }
  .today .ico { width: 34px; height: 34px; margin-bottom: 12px; border-radius: 10px; }
  .today .cell h3 { margin: 0; font-size: 16px; }
  .today .cell p { display: none; }
}


/* Growing into the page: each piece rises a little and settles with a spring, in its order. */
.reveal { opacity: 0; transform: translateY(28px) scale(0.98); transition: opacity 0.7s ease, transform 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15); transition-delay: calc(var(--order, 0) * 90ms); }
.reveal.shown { opacity: 1; transform: none; }

/* The hero arrives on load: the mark, then the question, then the rest. */
.intro > * { animation: arrive 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15) both; }
.intro > :nth-child(1) { animation-delay: 0.05s; }
.intro > :nth-child(2) { animation-delay: 0.18s; }
.intro > :nth-child(3) { animation-delay: 0.34s; }
.intro > :nth-child(4) { animation-delay: 0.46s; }
@keyframes arrive { from { opacity: 0; transform: translateY(24px); } to { opacity: 1; transform: none; } }

/* Leaving the hero, it fades and shrinks a little as the page moves on, where the browser ties animation to scroll. */
@supports (animation-timeline: view()) {
  .hero h1, .hero .mark { animation: arrive 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15) both, leave linear both; animation-timeline: auto, view(); animation-range: normal, exit 0% exit 90%; }
  @keyframes leave { to { opacity: 0.15; transform: translateY(-40px) scale(0.96); } }
}

/* Cards answer the pointer with a change of tone, not a shadow. */
.cell { transition: background 0.35s ease; }
.cell.reveal { transition: background 0.35s ease, opacity 0.7s ease, transform 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15); transition-delay: 0s, calc(var(--order, 0) * 90ms), calc(var(--order, 0) * 90ms); }

@media (prefers-reduced-motion: reduce) {
  .intro > *, .hero h1, .hero .mark { animation: none !important; }
}
/* The holds cards wear the logo: the icon in the larger circle and the small companion on its edge. The card that has a page of its
   own carries an arrow, and hovering it brings out "See more"; nothing else moves. */
.term { position: relative; color: inherit; text-decoration: none; }

.mark { position: relative; width: 46px; height: 46px; margin-bottom: 16px; }
.mark .big { width: 40px; height: 40px; border-radius: 50%; display: grid; place-items: center; background: color-mix(in srgb, var(--logo-a) 14%, var(--surface)); color: color-mix(in srgb, var(--logo-a) 80%, var(--fg2)); }
/* The small companion sits on the larger circle's edge, with a ring in the card's colour cutting into it, as in the logo. */
.mark .small { position: absolute; right: 5px; bottom: 5px; width: 11px; height: 11px; border-radius: 50%; background: color-mix(in srgb, var(--logo-b) 45%, var(--surface)); box-shadow: 0 0 0 2px var(--surface); }
.go { position: absolute; top: 22px; right: 20px; display: flex; align-items: center; color: color-mix(in srgb, var(--logo-a) 80%, var(--fg)); }
/* "See more" comes into focus as elastic-ui's blur-in: opacity and a 2px blur, no offset; the arrow stays put. */
.go-text { position: absolute; right: 21px; font-size: 14px; font-weight: 500; white-space: nowrap; opacity: 0; filter: blur(2px); transition: opacity 0.45s ease, filter 0.45s ease; }
.link:hover .go-text, .link:focus-visible .go-text { opacity: 1; filter: none; }
/* On a bet the arrow sits at the card's foot, under the scene and the words. */
.go.foot { position: relative; top: auto; right: auto; align-self: flex-end; margin-top: auto; padding-top: 10px; }
a.cell { color: inherit; text-decoration: none; }
.link:focus-visible { outline: 2px solid var(--logo-a); outline-offset: 3px; }
@media (hover: none) { .go-text { opacity: 1; filter: none; } }
</style>
