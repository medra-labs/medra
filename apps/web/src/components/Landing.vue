<script setup lang="ts">
import { computed, onMounted, onUnmounted } from "vue";
import { ArrowRight, Bell, Eye, MapPin, NotebookPen, Search, Smartphone, UserRound, GitBranch, Image, LayoutGrid, ListFilter, Mic, NotebookText, MessageCircle, Plug, SlidersHorizontal, Sparkles } from "@lucide/vue";
import PieceView from "./PieceView.vue";
import Logo from "./Logo.vue";
import DemoLoop from "./DemoLoop.vue";
import Rich from "./Rich.vue";
import { lang, setLang } from "../i18n";
import { siGithub } from "simple-icons";
import { landing, repo } from "../landing";

// The landing tells the idea in words, the way the README does. The demo is one section of it, a way to try how it could be.
onMounted(() => {
  document.body.style.overflow = "auto";
  document.body.style.overflowX = "clip"; // the fixed header band is as wide as the window
});
onUnmounted(() => (document.body.style.overflow = ""));

const c = computed(() => landing[lang.value]);
const adaptPieces = computed(() => [c.value.pieces.adaptsWhat, c.value.pieces.adaptsLearn, c.value.pieces.adaptsCheck]);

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

const termIcons = [Bell, SlidersHorizontal, Plug, Sparkles, LayoutGrid];
const adapterIcons = [GitBranch, ListFilter, Eye, NotebookText, MessageCircle, LayoutGrid];
const smallIcons = [Mic, Image, GitBranch, ListFilter, Sparkles];
const todayIcons = [NotebookPen, UserRound, MapPin, Search, SlidersHorizontal, Smartphone];
</script>

<template>
  <div class="landing">
    <header class="top">
      <a class="wordmark" href="#" aria-label="Medra"><Logo /><b>Medra</b></a>
      <nav>
        <a href="#how">{{ c.nav.how }}</a>
        <a href="#where">{{ c.nav.where }}</a>
        <a class="gh" :href="repo" target="_blank" rel="noopener" aria-label="GitHub">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="siGithub.path" fill="currentColor" /></svg>GitHub
        </a>
        <button class="langbtn" :aria-label="lang === 'en' ? 'Leer en español' : 'Read in English'" @click="setLang(lang === 'en' ? 'es' : 'en')">{{ c.nav.other }}</button>
        <a class="pill" href="#demo">{{ c.nav.demo }}</a>
      </nav>
    </header>

    <section class="hero">
      <Logo class="mark" />
      <h1>{{ c.hero.question }}</h1>
      <p class="sub">{{ c.hero.sub }}</p>
      <a class="more" href="#what">{{ c.hero.more }} <ArrowRight :size="16" :stroke-width="2" /></a>
    </section>

    <section id="what" class="block prose">
      <h2>{{ c.what.title }}</h2>
      <p v-for="para in c.what.p" :key="para">{{ para }}</p>
    </section>

    <section id="how" class="block">
      <h2>{{ c.how.title }}</h2>
      <div class="bento">
        <article v-for="(step, i) in c.how.steps" :key="i" class="cell term" :class="i < 3 ? 'c2' : 'c3'">
          <span class="ico"><component :is="termIcons[i]" :size="18" :stroke-width="1.75" /></span>
          <h3>{{ step[0] }}</h3>
          <p>{{ step[1] }}</p>
        </article>
      </div>
    </section>

    <section class="block">
      <h2>{{ c.works.title }}</h2>
      <div class="bento">
        <article class="cell c2">
          <div class="vis lora">
            <div class="base"><b>{{ c.works.base[0] }}</b><span>{{ c.works.base[1] }}</span></div>
            <ul class="adapters">
              <li v-for="(name, i) in c.works.adapters" :key="name"><component :is="adapterIcons[i]" :size="15" :stroke-width="1.75" />{{ name }}</li>
            </ul>
          </div>
          <h3>{{ c.works.models[0] }}</h3>
          <p><Rich :text="c.works.models[1]" /></p>
        </article>
        <article class="cell c2">
          <div class="vis">
            <ul class="smalls">
              <li v-for="(row, i) in c.works.smallRows" :key="row[0]">
                <component :is="smallIcons[i]" :size="16" :stroke-width="1.75" />
                <b>{{ row[0] }}</b><span>{{ row[1] }}</span>
              </li>
            </ul>
          </div>
          <h3>{{ c.works.small[0] }}</h3>
          <p><Rich :text="c.works.small[1]" /></p>
        </article>
        <article class="cell c2">
          <div class="vis"><PieceView :piece="c.pieces.where" /></div>
          <h3>{{ c.works.where[0] }}</h3>
          <p><Rich :text="c.works.where[1]" /></p>
        </article>
        <article class="cell c2">
          <div class="vis"><PieceView :piece="c.pieces.agent" /></div>
          <h3>{{ c.works.agents[0] }}</h3>
          <p><Rich :text="c.works.agents[1]" /></p>
        </article>
        <article class="cell c2">
          <div class="vis"><PieceView :piece="c.pieces.skill" /></div>
          <h3>{{ c.works.skills[0] }}</h3>
          <p><Rich :text="c.works.skills[1]" /></p>
        </article>
        <article class="cell c2">
          <div class="vis"><PieceView :piece="c.pieces.team" /></div>
          <h3>{{ c.works.teams[0] }}</h3>
          <p><Rich :text="c.works.teams[1]" /></p>
        </article>
        <article class="cell c3">
          <div class="vis"><PieceView :piece="c.pieces.miniapp" /></div>
          <h3>{{ c.works.mini[0] }}</h3>
          <p><Rich :text="c.works.mini[1]" /></p>
        </article>
        <article class="cell c3">
          <div class="vis"><PieceView :piece="c.pieces.connections" /></div>
          <h3>{{ c.works.connections[0] }}</h3>
          <p><Rich :text="c.works.connections[1]" /></p>
        </article>
      </div>
    </section>

    <section class="block">
      <h2>{{ c.adapts.title }}</h2>
      <div class="bento">
        <article v-for="(h, i) in c.adapts.h" :key="h" class="cell c2">
          <div class="vis"><PieceView :piece="adaptPieces[i]" /></div>
          <h3>{{ h }}</h3>
          <p><Rich :text="c.adapts.p[i]" /></p>
        </article>
      </div>
    </section>

    <section class="block split">
      <div class="splittext">
        <h2>{{ c.setting.title }}</h2>
        <p v-for="para in c.setting.p" :key="para">{{ para }}</p>
      </div>
      <div class="vis wide"><PieceView :piece="c.pieces.settings" /></div>
    </section>

    <section id="today" class="block today">
      <h2>{{ c.today.title }}</h2>
      <div class="bento">
        <article v-for="(card, i) in c.today.cards" :key="card[0]" class="cell term c2">
          <span class="ico"><component :is="todayIcons[i]" :size="18" :stroke-width="1.75" /></span>
          <h3>{{ card[0] }}</h3>
          <p>{{ card[1] }}</p>
        </article>
      </div>
    </section>

    <section id="try" class="block try">
      <div class="trytext">
        <h2>{{ c.demo.title }}</h2>
        <p>{{ c.demo.text }}</p>
        <a class="pill solid" href="#demo">{{ c.demo.cta }} <ArrowRight :size="16" :stroke-width="2" /></a>
      </div>
      <div class="stage"><DemoLoop /></div>
    </section>

    <section class="block">
      <a class="gcard" :href="repo" target="_blank" rel="noopener">
        <span class="gtext">
          <b>{{ c.github.title }}</b>
          <span>{{ c.github.text }}</span>
          <span class="gcta">{{ c.github.cta }} <ArrowRight :size="16" :stroke-width="2" /></span>
        </span>
        <span class="gmark" aria-hidden="true"><svg viewBox="0 0 24 24"><path :d="siGithub.path" fill="currentColor" /></svg></span>
      </a>
    </section>

    <section id="where" class="block">
      <h2>{{ c.stands.title }}</h2>
      <div class="timeline" role="list">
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
      <p>{{ c.name[0] }}<em>{{ c.name[1] }}</em>{{ c.name[2] }}</p>
    </section>

    <footer class="foot">
      <Logo class="mini" />
      <p>{{ c.foot }}</p>
    </footer>
  </div>
</template>

<style scoped>
.landing { max-width: 1040px; margin: 0 auto; padding: 0 4px 56px; }

.top { position: sticky; top: 0; z-index: 20; display: flex; align-items: center; justify-content: space-between; height: 56px; }
.top::before { content: ""; position: absolute; top: 0; bottom: 0; left: 50%; width: 100vw; margin-left: -50vw; z-index: -1; background: color-mix(in srgb, var(--ground) 82%, transparent); backdrop-filter: blur(14px); }
.wordmark { display: flex; align-items: center; gap: 10px; color: var(--fg); text-decoration: none; }
.wordmark :deep(.logo) { width: 28px; height: 28px; }
.wordmark b { font-size: 16px; font-weight: 600; letter-spacing: -0.01em; }
.top nav { display: flex; align-items: center; gap: 22px; }
.top nav a:not(.pill) { font-size: 14px; color: var(--fg2); text-decoration: none; }
.top nav a:not(.pill):hover { color: var(--fg); }

.gh { display: inline-flex; align-items: center; gap: 6px; }
.gh svg { width: 16px; height: 16px; }
.ghmark { width: 16px; height: 16px; }
.langbtn { font: 500 12px var(--mono); color: var(--fg2); padding: 6px 10px; border-radius: 999px; background: var(--surface); transition: background 0.3s, color 0.3s; }
.langbtn:hover { background: var(--raised); color: var(--fg); }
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
  .top nav a:not(.pill):not(.gh) { display: none; }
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
</style>
