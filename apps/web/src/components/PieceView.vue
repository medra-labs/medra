<script setup lang="ts">
import { lang } from "../i18n";
import {
  barShares,
  columnKinds,
  compareBars,
  compareRow,
  leadIcon,
  pieceLook,
  scaleShares,
  statGroup,
  statMeasure,
  trendScale,
  type Piece,
  type StatShared,
  type StatTrend,
  type Tone,
} from "@medra/contract";
import AppLogo from "./AppLogo.vue";
import RemoteImage from "./RemoteImage.vue";
import AppPiece from "./AppPiece.vue";
import SandboxFrame from "./SandboxFrame.vue";
import StreamText from "./StreamText.vue";
import { icons } from "../icons";
import { computed, inject, ref } from "vue";
import { vt } from "../motion";
import { Check, ChevronDown, ChevronRight, Cloud, Info, OctagonAlert, Smartphone, TriangleAlert } from "@lucide/vue";

defineOptions({ name: "PieceView" });
// shared is what a stat takes from the stats drawn beside it (contract statGroup): one look and one sparkline scale.
const props = defineProps<{ piece: Piece; stream?: boolean; shared?: StatShared | null }>();
// What is tapped inside an answer (a day, an hour, a pin, a photo card) is picked in place, as a field would be.
const chosen = ref<number | null>(null);
const pickedOf = (selected?: number) => chosen.value ?? selected;
// The option shown as picked: the one tapped here, or else the one the piece names.
const optionOn = (p: { selected?: number; options: { selected?: boolean }[] }, i: number) =>
  chosen.value !== null ? i === chosen.value : p.selected !== undefined ? i === p.selected : !!p.options[i]?.selected;
function linePoints(values: number[]) {
  const lo = Math.min(...values);
  const hi = Math.max(...values);
  const span = hi - lo || 1;
  return values.map((v, i) => `${(i / (values.length - 1)) * 100},${34 - ((v - lo) / span) * 28}`).join(" ");
}
function minutes(t: string) {
  const [h, m] = t.split(":").map(Number);
  return h * 60 + m;
}
function place(from: string, to: string, at: string) {
  return ((minutes(at) - minutes(from)) / (minutes(to) - minutes(from))) * 100;
}
// A photo or a map is named in the scenario, and the client keeps the file. A picture from the web is an `image`
// link that fades in over the named photo, which stays under it as the fallback while it loads or if it fails.
// A `find` is a text the Android app resolves through the backend. The demo has no backend, so it resolves nothing
// and the named photo (or the plain tone) is what shows.
const photoUrl = (name: string) => `${import.meta.env.BASE_URL}photos/${name}.jpg`;
const photoStyle = (name?: string) => (name ? { backgroundImage: `url(${photoUrl(name)})` } : undefined);
const mapUrl = (name: string) => `${import.meta.env.BASE_URL}maps/${name}.jpg`;
// One scale for what is better or worse: 0 is coral, 1 is sage-emerald, mixed in a perceptual space.
function scaleColor(t: number) {
  const x = Math.max(0, Math.min(1, t)) * 3;
  const i = Math.min(2, Math.floor(x));
  return `color-mix(in oklab, var(--s${i + 1}) ${Math.round((1 - (x - i)) * 100)}%, var(--s${i + 2}))`;
}
const RING = 2 * Math.PI * 48;
// A table and a comparison read the figures in their cells with the contract's rules (figures.ts), as the phone does.
// Their look lives here as named values: the phone keeps the same ones in TableLook.
const TABLE = { cardsFrom: 3, charWidth: 7.4, room: 300, foldMinHidden: 2, compareFold: 5, compareFloor: 0.4, faintest: 0.45, scaleTint: 28, winnerTint: 26 };
const unfolded = ref(false);
const shownRows = (count: number, fold?: number) => (fold === undefined || fold < 1 || count - fold < TABLE.foldMinHidden ? count : fold);
type TablePiece = Extract<Piece, { type: "table" }>;
type ComparePiece = Extract<Piece, { type: "compare" }>;
function tableLook(t: TablePiece) {
  const kinds = columnKinds(t.columns.length, t.rows, t.kinds);
  const shares = kinds.map((k, j) => {
    const cells = t.rows.map((r) => r[j] ?? "");
    return k === "bar" ? barShares(cells) : k === "more" || k === "less" ? scaleShares(cells, k) : null;
  });
  // The phone measures the text; the demo estimates it from the longest cell of each column.
  const natural = t.columns.map((c, j) => Math.max(c.length, ...t.rows.map((r) => (r[j] ?? "").length)) * TABLE.charWidth + 16);
  const cards = t.cards ?? (kinds.filter((k) => k === "text").length >= TABLE.cardsFrom && natural.reduce((a, b) => a + b, 0) > TABLE.room);
  const shown = unfolded.value ? t.rows.length : shownRows(t.rows.length, t.fold);
  return { kinds, shares, cards, shown, scale: kinds.some((k) => k === "more" || k === "less") };
}
function compareLook(c: ComparePiece) {
  const figures = c.rows.map((r) => compareRow(r));
  const bars = figures.map((f) => (f ? compareBars(f.figures, f.better, TABLE.compareFloor) : null));
  const shown = unfolded.value ? c.rows.length : shownRows(c.rows.length, c.fold ?? TABLE.compareFold);
  return { figures, bars, shown, words: bars.some((b) => b === null), scale: bars.some((b) => b !== null) };
}
// A piece's variants (contract looks.ts) become classes: e-<emphasis>, s-<size>, t-<tone>, v-<variant>, l-<lead>. The colour of
// each tone is the piece's, set once in the styles below, so the model only ever names a variant.
const LOOK_PREFIX = { emphasis: "e", size: "s", tone: "t", variant: "v", lead: "l" } as const;
function lookClass(piece: Piece) {
  return Object.entries(pieceLook(piece)).map(([axis, value]) => `${LOOK_PREFIX[axis as keyof typeof LOOK_PREFIX]}-${value}`);
}
// The mark a callout carries for its tone.
const toneMark: Record<Tone, unknown> = { neutral: Info, ok: Check, warn: TriangleAlert, danger: OctagonAlert, local: Smartphone, remote: Cloud };
// The unit a stat's value is written with ("6.9 h" gives "h"), for its goal mark and its sparkline's start.
const unitOf = (value: string) => value.replace(/^[^\d−-]*[-−]?[\d.,]+\s*/, "");
// The words the pieces draw around a figure, in the page's language.
const FIGURE_WORDS_BY_LANG = {
  en: { goal: "goal", from: "from", worse: "worse", better: "better", trend: { up: "rising", down: "falling", steady: "steady" }, lowest: "lowest", highest: "highest", axisFrom: "axis starts at", more: "Show {n} more" },
  es: { goal: "meta", from: "desde", worse: "peor", better: "mejor", trend: { up: "subiendo", down: "bajando", steady: "estable" }, lowest: "mínimo", highest: "máximo", axisFrom: "el eje empieza en", more: "Ver {n} más" },
};
const FIGURE_WORDS = computed(() => FIGURE_WORDS_BY_LANG[lang.value]);
// A figure the piece writes (the goal, where an axis starts) follows how the model wrote the value beside it: "1.240 €" and
// "71,5 kg" group and mark decimals the Spanish way, so the goal reads "1.100 €", not "1,100 €".
const writtenAs = (like: string) => (/\d\.\d{3}(?!\d)|\d,\d{1,2}(?!\d)/.test(like) ? "es" : "en");
const num = (n: number, like = "") => n.toLocaleString(writtenAs(like), { maximumFractionDigits: 2, useGrouping: "always" as unknown as boolean }); // "always" groups 4 digits in Spanish too (ES2023, not in this lib)
const withUnit = (n: number, unit: string, like = "") => (unit ? `${num(n, like)} ${unit}` : num(n, like));
/** A stat as it is drawn: its own look, or the one it shares with the stats beside it. */
const statOf = (piece: Extract<Piece, { type: "stat" }>) => statMeasure(piece, props.shared ?? undefined);
// A sparkline in a 100 × 30 box, from the heights the contract worked out on its scale.
const sparkPoints = (t: StatTrend) => t.points.map((p, i) => [(i / Math.max(1, t.points.length - 1)) * 100, 28 - p * 26] as const);
/** What a sparkline shows, for people who cannot see it: the direction, where it went from and to, its extremes, and where its axis starts when not at zero. */
function trendLabel(label: string, t: StatTrend, unit: string) {
  const w = FIGURE_WORDS.value;
  const parts = [`${label}: ${w.trend[t.direction]}, ${w.from} ${withUnit(t.first, unit)} to ${withUnit(t.last, unit)}`, `${w.lowest} ${withUnit(t.min, unit)}`, `${w.highest} ${withUnit(t.max, unit)}`];
  if (!t.zero) parts.push(`${w.axisFrom} ${withUnit(t.lo, unit)}`);
  return parts.join(", ");
}
// A metric's history drawn as a line in a 100 × 40 box, on the same scale rule as a stat's sparkline (contract trendScale):
// from zero, unless the week would then barely move, and then the piece says where the axis starts. The goal sits on the same span.
function trend(values: number[], goal?: number) {
  const scale = trendScale(goal === undefined ? [values] : [values, [goal]]);
  const y = (v: number) => 36 - ((v - scale.lo) / (scale.hi - scale.lo || 1)) * 32;
  return { scale, points: values.map((v, i) => [(i / Math.max(1, values.length - 1)) * 100, y(v)] as const), goal: goal === undefined ? null : y(goal) };
}
function metricTrendLabel(m: Extract<Piece, { type: "metric" }>) {
  const t = trend(m.values, m.goal).scale;
  const first = m.values[0]!;
  const last = m.values.at(-1)!;
  const w = FIGURE_WORDS.value;
  const unit = m.unit ?? "";
  const dir = last > first ? w.trend.up : last < first ? w.trend.down : w.trend.steady;
  const parts = [`${m.label}: ${dir}, ${w.from} ${withUnit(first, unit)} to ${withUnit(last, unit)}`, `${w.lowest} ${withUnit(Math.min(...m.values), unit)}`, `${w.highest} ${withUnit(Math.max(...m.values), unit)}`];
  if (m.goal !== undefined) parts.push(`${w.goal} ${withUnit(m.goal, unit)}`);
  if (!t.zero) parts.push(`${w.axisFrom} ${withUnit(t.lo, unit)}`);
  return parts.join(", ");
}
// A ring's goal mark: a short tick across the ring at the goal's share of the whole.
function ringTick(at: number) {
  const a = at * 2 * Math.PI - Math.PI / 2;
  return { x1: 60 + 40 * Math.cos(a), y1: 60 + 40 * Math.sin(a), x2: 60 + 56 * Math.cos(a), y2: 60 + 56 * Math.sin(a) };
}
const emit = defineEmits<{ go: [step: number] }>();
// A photo card that is tapped lends its photo to the page that opens, which grows from it.
function tapCard(e: MouseEvent, to: number, photo: boolean) {
  const el = (e.currentTarget as HTMLElement).querySelector<HTMLElement>(".cphoto");
  if (photo && vt && el) {
    el.style.viewTransitionName = "sheetphoto";
    setTimeout(() => (el.style.viewTransitionName = ""), 900);
  }
  emit("go", to);
}
// A suggestion that is tapped becomes the message that is sent: the row travels up into the thread.
function tapRow(e: MouseEvent, to: number, travels: boolean) {
  const el = e.currentTarget as HTMLElement;
  if (travels && vt) {
    el.style.viewTransitionName = "sendmsg";
    setTimeout(() => (el.style.viewTransitionName = ""), 800);
  }
  emit("go", to);
}
const tapTo = inject("tapTo", ref<number | null>(null));
// A line fades at its end only when it runs past its room. One that fits keeps every letter.
function checkFade(el: HTMLElement) {
  el.classList.toggle("cut", el.scrollWidth > el.clientWidth + 1);
}
const vFade = {
  mounted(el: HTMLElement) {
    checkFade(el);
    document.fonts?.ready.then(() => checkFade(el));
  },
  updated: checkFade,
};
</script>

<template>
  <h2 v-if="piece.type === 'heading'" class="heading" :class="{ big: (piece.level ?? 1) === 1, center: piece.center }">{{ piece.text }}</h2>

  <p v-else-if="piece.type === 'text'" class="text" :class="{ muted: piece.muted, center: piece.center }">{{ piece.text }}</p>

  <div v-else-if="piece.type === 'stat'" class="stat" :class="[...lookClass(piece), 'm-' + statOf(piece).variant, { shared: !!shared }]">
    <span class="meta slabel">{{ piece.label }}</span>
    <div v-if="statOf(piece).variant === 'ring'" class="sring">
      <svg viewBox="0 0 120 120" aria-hidden="true">
        <circle cx="60" cy="60" r="48" class="rtrack" />
        <circle
          cx="60"
          cy="60"
          r="48"
          class="rfill"
          :style="{ stroke: statOf(piece).score !== null ? scaleColor(statOf(piece).score!) : 'var(--data)' }"
          :stroke-dasharray="`${RING * statOf(piece).share!} ${RING}`"
          transform="rotate(-90 60 60)"
        />
        <line v-if="statOf(piece).goalAt !== null" v-bind="ringTick(statOf(piece).goalAt!)" class="rgoal" />
      </svg>
      <b>{{ piece.value }}</b>
    </div>
    <b v-else class="sfig">{{ piece.value }}</b>
    <span v-if="piece.delta" class="sdelta">
      <i :style="statOf(piece).deltaScore !== null ? { color: scaleColor(statOf(piece).deltaScore!) } : undefined">{{ piece.delta }}</i>
      <span v-if="piece.vs">{{ piece.vs }}</span>
    </span>
    <div v-if="statOf(piece).variant === 'bar'" class="bullet">
      <span class="btrack" aria-hidden="true">
        <i class="bmeasure" :style="{ width: statOf(piece).share! * 100 + '%', background: scaleColor(statOf(piece).score!) }" />
        <i class="bgoal" :style="{ left: statOf(piece).goalAt! * 100 + '%' }" />
      </span>
      <span class="bgoallabel meta" :style="{ left: statOf(piece).goalAt! * 100 + '%' }">{{ FIGURE_WORDS.goal }} {{ withUnit(piece.goal!, unitOf(piece.value), piece.value) }}</span>
    </div>
    <span v-else-if="statOf(piece).variant === 'ring' && piece.goal !== undefined" class="meta">{{ FIGURE_WORDS.goal }} {{ withUnit(piece.goal, unitOf(piece.value), piece.value) }}</span>
    <div v-else-if="statOf(piece).variant === 'trend'" class="spark">
      <div class="splot">
      <svg viewBox="0 0 100 30" preserveAspectRatio="none" role="img" :aria-label="trendLabel(piece.label, statOf(piece).trend!, unitOf(piece.value))">
        <line v-if="statOf(piece).trend!.zero && statOf(piece).trend!.lo === 0" x1="0" x2="100" y1="28" y2="28" class="sbase" vector-effect="non-scaling-stroke" />
        <polyline :points="sparkPoints(statOf(piece).trend!).map((p) => p.join(',')).join(' ')" class="spath" vector-effect="non-scaling-stroke" />
      </svg>
      <i
        class="sdot"
        :style="{
          left: sparkPoints(statOf(piece).trend!).at(-1)![0] + '%',
          top: (sparkPoints(statOf(piece).trend!).at(-1)![1] / 30) * 100 + '%',
          background: statOf(piece).trend!.score !== null ? scaleColor(statOf(piece).trend!.score!) : 'var(--data)',
        }"
      />
      </div>
      <span v-if="!statOf(piece).trend!.zero" class="meta sfrom">{{ FIGURE_WORDS.axisFrom }} {{ withUnit(statOf(piece).trend!.lo, unitOf(piece.value), piece.value) }}</span>
    </div>
    <span v-if="piece.note" class="meta">{{ piece.note }}</span>
  </div>

  <span v-else-if="piece.type === 'badge'" class="badge" :class="piece.tone ?? 'neutral'">{{ piece.text }}</span>

  <button
    v-else-if="piece.type === 'button'"
    class="btn"
    :class="[piece.kind ?? 'solid', { tap: tapTo === piece.to }]"
    :disabled="piece.to === undefined"
    @click="piece.to !== undefined && emit('go', piece.to)"
  >{{ piece.label }}</button>

  <div v-else-if="piece.type === 'progress'" class="progress">
    <span class="meta">{{ piece.label }}</span>
    <div class="track"><i :style="{ width: piece.value * 100 + '%' }" /></div>
  </div>

  <component
    :is="piece.to !== undefined ? 'button' : 'div'"
    v-else-if="piece.type === 'row'"
    class="row"
    :class="[piece.tone ?? 'neutral', ...lookClass(piece), { tappable: piece.to !== undefined, tap: tapTo === piece.to }]"
    @click="piece.to !== undefined && tapRow($event, piece.to, !!(piece.photo || piece.image))"
  >
    <b v-if="pieceLook(piece).lead === 'figure' && piece.meta" class="rfigure">{{ piece.meta }}</b>
    <span v-else-if="pieceLook(piece).lead === 'picture' && (piece.photo || piece.image)" class="rphoto" :style="photoStyle(piece.photo)" aria-hidden="true"><RemoteImage v-if="piece.image" :src="piece.image" /></span>
    <AppLogo v-else-if="piece.app" :app="piece.app" class="lead" />
    <span v-else-if="leadIcon(piece.icon)" class="lead leadmark"><component :is="icons[leadIcon(piece.icon)!]" :size="16" :stroke-width="1.75" class="leadicon" /></span>
    <span class="rtext">
      <span class="rtitle">{{ piece.title }}</span>
      <span v-if="piece.text" class="meta">{{ piece.text }}</span>
    </span>
    <span v-if="piece.meta && !(pieceLook(piece).lead === 'figure')" class="meta rmeta">{{ piece.meta }}</span>
    <ChevronRight v-if="piece.to !== undefined" :size="18" :stroke-width="1.8" class="rgo" aria-hidden="true" />
  </component>

  <!-- The demo has none of the person's apps, so a shortcut shows the name it was given, as a row with the apps' glyph. -->
  <div v-else-if="piece.type === 'shortcut'" class="row neutral">
    <component :is="icons['layout-grid']" :size="16" :stroke-width="1.75" class="lead leadicon" />
    <span class="rtext">
      <span class="rtitle">{{ piece.app }}</span>
      <span v-if="piece.text" class="meta">{{ piece.text }}</span>
    </span>
  </div>

  <div v-else-if="piece.type === 'callout'" class="callout" :class="[piece.tone ?? 'neutral', ...lookClass(piece)]">
    <span v-if="pieceLook(piece).variant !== 'title' || pieceLook(piece).size === 'sm'" class="cmark" aria-hidden="true"><component :is="toneMark[pieceLook(piece).tone!]" :size="14" :stroke-width="2.2" /></span>
    <!-- The app it comes from leads, after its sign: the end of a card is kept for the marks of what a tap does. -->
    <AppLogo v-if="piece.app" :app="piece.app" class="capp" />
    <span class="ctext">
      <b>{{ piece.title }}</b>
      <span v-if="piece.text">{{ piece.text }}</span>
    </span>
  </div>

  <div v-else-if="piece.type === 'choice'" class="choice">
    <span class="meta">{{ piece.label }}</span>
    <div class="options" role="radiogroup" :aria-label="piece.label">
      <button
        v-for="(option, i) in piece.options"
        :key="option"
        role="radio"
        :aria-checked="i === pickedOf(piece.selected)"
        class="option"
        :class="{ on: i === pickedOf(piece.selected) }"
        @click="chosen = i"
      >{{ option }}</button>
    </div>
  </div>

  <div v-else-if="piece.type === 'chat'" class="chat">
    <div v-for="(m, i) in piece.messages" :key="i" class="line" :class="[m.from, { agent: m.agent }]">
      <div v-if="m.agent" class="atext">
        <span v-if="m.name" class="alabel">
          <span class="avatar tiny" aria-hidden="true"><component :is="icons[m.icon ?? 'bot']" :size="12" :stroke-width="1.9" /></span>
          {{ m.name }}
        </span>
        <span class="abody"><StreamText :text="m.text" :run="stream" /></span>
      </div>
      <div v-else class="msg" :class="[m.from, { draft: m.draft }]">
        <span v-if="m.name" class="who">{{ m.name }}</span>
        <span>{{ m.text }}</span>
        <span v-if="m.time || m.draft" class="stamp">{{ m.draft ? "Draft, not sent" : m.time }}</span>
      </div>
    </div>
  </div>

  <div v-else-if="piece.type === 'profile'" class="profile" :class="[piece.status ?? 'idle', { small: piece.small }]">
    <div class="phead">
      <button
        v-if="piece.back !== undefined"
        class="pact back"
        :class="{ tap: tapTo === piece.back }"
        aria-label="Back"
        title="Back"
        @click="emit('go', piece.back)"
      >
        <component :is="icons['arrow-left']" :size="18" :stroke-width="1.9" />
      </button>
      <span class="avatar" aria-hidden="true"><component :is="icons[piece.icon ?? 'bot']" :size="piece.small ? 15 : 19" :stroke-width="1.75" /></span>
      <span class="rtext">
        <span class="rtitle">{{ piece.name }}</span>
        <span class="meta">{{ piece.role }}</span>
      </span>
      <span v-if="piece.actions" class="pactions">
        <button
          v-for="a in piece.actions"
          :key="a.label"
          class="pact"
          :class="{ primary: a.primary, tap: tapTo === a.to }"
          :aria-label="a.label"
          :title="a.label"
          :disabled="a.to === undefined"
          @click="a.to !== undefined && emit('go', a.to)"
        >
          <component :is="icons[a.icon]" :size="16" :stroke-width="1.9" />
          <span v-if="a.primary">{{ a.label }}</span>
        </button>
      </span>
    </div>
    <span v-if="piece.facts" class="facts">
      <span v-for="f in piece.facts" :key="f.text" class="fact">
        <component :is="icons[f.icon]" :size="13" :stroke-width="1.75" />{{ f.text }}
      </span>
    </span>
    <span v-if="piece.voice" class="voice">{{ piece.voice }}</span>
    <span v-if="piece.text" class="ptext">{{ piece.text }}</span>
    <span v-if="piece.tags" class="tags"><i v-for="tag in piece.tags" :key="tag">{{ tag }}</i></span>
  </div>

  <div v-else-if="piece.type === 'table'" class="tblwrap">
    <span v-if="piece.caption" class="meta cap">{{ piece.caption }}</span>
    <div v-if="tableLook(piece).cards" class="tcards">
      <div v-for="(r, i) in piece.rows.slice(0, tableLook(piece).shown)" :key="i" class="tcard" :class="{ hl: piece.highlight === i }">
        <b>{{ r[0] }}</b>
        <div class="tkv">
          <template v-for="(c, j) in piece.columns.slice(1)" :key="j"><span class="meta">{{ c }}</span><span>{{ r[j + 1] }}</span></template>
        </div>
      </div>
    </div>
    <table v-else class="tbl">
      <thead><tr><th v-for="(c, j) in piece.columns" :key="j" class="meta" :class="{ num: tableLook(piece).kinds[j] !== 'text' }">{{ c }}</th></tr></thead>
      <tbody>
        <tr v-for="(r, i) in piece.rows.slice(0, tableLook(piece).shown)" :key="i" :class="{ alt: i % 2 === 0, hl: piece.highlight === i }">
          <td v-for="(c, j) in r" :key="j" :class="{ first: j === 0, num: tableLook(piece).kinds[j] !== 'text' }">
            <span v-if="tableLook(piece).kinds[j] === 'bar'" class="tbar">
              <span class="tline"><i :style="{ width: (tableLook(piece).shares[j]?.[i] ?? 0) * 100 + '%', opacity: TABLE.faintest + (1 - TABLE.faintest) * (tableLook(piece).shares[j]?.[i] ?? 0) }" /></span>{{ c }}
            </span>
            <span
              v-else-if="tableLook(piece).shares[j]?.[i] != null"
              class="tscale"
              :style="{ color: scaleColor(tableLook(piece).shares[j]![i]!) }"
            >{{ c }}</span>
            <template v-else>{{ c }}</template>
          </td>
        </tr>
      </tbody>
    </table>
    <button v-if="tableLook(piece).shown < piece.rows.length" class="more meta" @click="unfolded = true">{{ FIGURE_WORDS.more.replace("{n}", String(piece.rows.length - tableLook(piece).shown)) }}</button>
  </div>

  <div v-else-if="piece.type === 'line'" class="lchart">
    <span v-if="piece.label" class="meta">{{ piece.label }}</span>
    <svg viewBox="0 0 100 40" preserveAspectRatio="none" class="lsvg" aria-hidden="true">
      <polygon :points="`0,40 ${linePoints(piece.values)} 100,40`" class="larea" />
      <polyline :points="linePoints(piece.values)" class="lline" vector-effect="non-scaling-stroke" />
    </svg>
    <div class="lfoot meta">
      <span>{{ piece.labels?.[0] }}</span>
      <b>{{ piece.values[piece.values.length - 1] }}{{ piece.unit ?? "" }}</b>
      <span>{{ piece.labels?.[piece.labels.length - 1] }}</span>
    </div>
  </div>

  <div v-else-if="piece.type === 'tabs'" class="tabs" role="tablist">
    <button
      v-for="(o, oi) in piece.options"
      :key="o.label"
      class="tab"
      role="tab"
      :aria-selected="optionOn(piece, oi)"
      :class="{ on: optionOn(piece, oi), tap: tapTo === o.to }"
      @click="o.to !== undefined ? emit('go', o.to) : (chosen = oi)"
    >{{ o.label }}</button>
  </div>

  <div v-else-if="piece.type === 'carousel'" class="carousel" :class="[piece.variant, ...lookClass(piece), { choosing: chosen !== null || piece.selected !== undefined || piece.items.some((i) => i.selected) }]">
    <component
      :is="item.to !== undefined || item.photo || item.image ? 'button' : 'div'"
      v-for="(item, ci) in piece.items"
      :key="item.title"
      class="citem"
      :class="{ photo: item.photo || item.image, on: chosen !== null ? ci === chosen : piece.selected !== undefined ? ci === piece.selected : item.selected, tap: tapTo === item.to && item.to !== undefined }"
      @click="item.to !== undefined ? tapCard($event, item.to, !!(item.photo || item.image)) : (item.photo || item.image) && (chosen = ci)"
    >
      <span v-if="item.photo || item.image" class="cphoto" :style="photoStyle(item.photo)"><RemoteImage v-if="item.image" :src="item.image" /><Check v-if="chosen !== null ? ci === chosen : piece.selected !== undefined ? ci === piece.selected : item.selected" :size="14" :stroke-width="2.6" class="ctick" /><i v-else-if="item.to === undefined" class="cpick" aria-hidden="true" /><span v-if="item.meta && piece.variant && piece.variant !== 'list'" class="cchip">{{ item.meta }}</span><span v-if="piece.variant === 'steps'" class="cnum">{{ ci + 1 }}</span></span>
      <span v-else-if="piece.variant === 'steps'" class="cicon cnumplain">{{ ci + 1 }}</span>
      <component :is="icons[leadIcon(item.icon)!]" v-else-if="leadIcon(item.icon)" :size="18" :stroke-width="1.6" class="cicon" />
      <b>{{ item.title }}</b>
      <span v-if="item.text" class="meta">{{ item.text }}</span>
      <span v-if="item.meta && !item.photo && !item.image" class="ctag">{{ item.meta }}</span>
      <span v-else-if="item.meta && piece.variant === 'list'" class="cprice">{{ item.meta }}</span>
      <span v-else-if="item.meta && !piece.variant" class="meta">{{ item.meta }}</span>
    </component>
  </div>

  <div v-else-if="piece.type === 'checklist'" class="checklist">
    <div v-for="item in piece.items" :key="item.text" class="citemrow" :class="{ done: piece.ticked ? piece.ticked.includes(item.text) : item.done }">
      <span class="readmark"><Check v-if="piece.ticked ? piece.ticked.includes(item.text) : item.done" :size="14" :stroke-width="2.4" /><i v-else /></span>
      <span>{{ item.text }}</span>
    </div>
  </div>

  <div v-else-if="piece.type === 'compare'" class="compare">
    <div v-if="compareLook(piece).words" class="cmprow"><b v-for="c in piece.columns" :key="c" class="chead">{{ c }}</b></div>
    <template v-for="(r, ri) in piece.rows.slice(0, compareLook(piece).shown)" :key="r.label">
      <div v-if="compareLook(piece).bars[ri]" class="cbars">
        <div class="cbh"><b>{{ r.label }}</b><span v-if="compareLook(piece).figures[ri]!.better === 'less'" class="meta">less is better</span></div>
        <template v-for="(v, i) in compareLook(piece).figures[ri]!.figures" :key="i">
          <div class="pair">
            <span class="meta">{{ piece.columns[i] }}</span>
            <span class="cbar"><i :style="{ width: compareLook(piece).bars[ri]![i]!.width * 100 + '%', background: scaleColor(compareLook(piece).bars[ri]![i]!.score) }" /></span>
            <span class="meta pv">{{ v }}</span>
          </div>
          <span v-if="compareLook(piece).figures[ri]!.notes[i]" class="meta pnote">{{ compareLook(piece).figures[ri]!.notes[i] }}</span>
        </template>
      </div>
      <div v-else class="cwords">
        <span class="meta rl">{{ r.label }}</span>
        <div class="cmprow"><span v-for="(v, i) in r.values" :key="i" class="cv" :class="{ best: r.best === i }">{{ v }}</span></div>
      </div>
    </template>
    <button v-if="compareLook(piece).shown < piece.rows.length" class="more meta" @click="unfolded = true">{{ FIGURE_WORDS.more.replace("{n}", String(piece.rows.length - compareLook(piece).shown)) }}</button>
    <p v-if="piece.verdict?.length === 1" class="text">{{ piece.verdict[0] }}</p>
    <div v-else-if="piece.verdict" class="cmprow verdict">
      <span v-for="(v, i) in piece.verdict" :key="i" class="vd"><b v-if="piece.verdict.length === piece.columns.length">{{ piece.columns[i] }}</b><span class="meta">{{ v }}</span></span>
    </div>
  </div>

  <div v-else-if="piece.type === 'form'" class="form">
    <div v-for="f in piece.fields" :key="f.label" class="field">
      <template v-if="f.kind === 'switch'">
        <span class="flabel">{{ f.label }}</span>
        <span class="sw" :class="{ on: f.on }"><i /></span>
      </template>
      <template v-else>
        <span class="meta">{{ f.label }}</span>
        <span v-if="f.kind === 'select'" class="tray"><span>{{ f.value }}</span><ChevronDown :size="14" :stroke-width="1.75" /></span>
        <span v-else-if="f.kind === 'text'" class="tray"><span>{{ f.value }}</span></span>
        <span v-else class="slide">
          <span class="strack"><i :style="{ width: ((f.value - f.min) / (f.max - f.min)) * 100 + '%' }" /><b :style="{ left: ((f.value - f.min) / (f.max - f.min)) * 100 + '%' }" /></span>
          <span class="sval">{{ f.value }}{{ f.unit ?? "" }}</span>
        </span>
      </template>
    </div>
  </div>

  <div v-else-if="piece.type === 'ask'" class="ask">
    <span class="atext">{{ piece.text }}<i v-if="piece.typing" class="caret" /></span>
    <span class="asend" :class="{ ready: !piece.typing }"><component :is="icons['arrow-up']" :size="16" :stroke-width="2" /></span>
  </div>

  <div v-else-if="piece.type === 'chips'" class="chips">
    <button
      v-for="(o, oi) in piece.options"
      :key="o.label"
      class="chip"
      :class="{ on: optionOn(piece, oi), tap: tapTo === o.to }"
      @click="o.to !== undefined ? emit('go', o.to) : (chosen = oi)"
    >{{ o.label }}</button>
  </div>

  <div v-else-if="piece.type === 'hero'" class="hero" :class="piece.scene">
    <span v-if="piece.scene === 'rain'" class="drops" aria-hidden="true">
      <i v-for="(x, n) in [78, 84, 89, 93, 96, 99]" :key="n" :style="{ left: x + '%', animationDelay: [0, 0.9, 0.3, 1.5, 0.6, 1.2][n] + 's', animationDuration: [2.2, 2.6, 2.0, 2.8, 2.4, 2.1][n] + 's' }" />
    </span>
    <span class="orb" aria-hidden="true"><component :is="icons[piece.icon]" :size="30" :stroke-width="1.5" /></span>
    <span class="rtext">
      <span class="htitle">{{ piece.title }}</span>
      <span v-if="piece.text" class="ptext">{{ piece.text }}</span>
    </span>
  </div>

  <div v-else-if="piece.type === 'timeline'" class="timeline">
    <div class="axis meta"><span>{{ piece.from }}</span><span>{{ piece.to }}</span></div>
    <div v-for="lane in piece.lanes" :key="lane.label" class="lane">
      <span class="meta">{{ lane.label }}</span>
      <div class="rail">
        <i
          :class="lane.tone ?? 'neutral'"
          :style="{ left: place(piece.from, piece.to, lane.start) + '%', width: place(piece.from, piece.to, lane.end) - place(piece.from, piece.to, lane.start) + '%' }"
        />
      </div>
    </div>
  </div>

  <div v-else-if="piece.type === 'bars'" class="bars" :class="{ scored: piece.scores }">
    <span v-if="piece.label" class="meta">{{ piece.label }}</span>
    <div class="cols">
      <div v-for="(v, i) in piece.values" :key="i" class="col" :class="{ on: i === piece.highlight }" :style="piece.scores ? { '--c': scaleColor(piece.scores[i]) } : undefined">
        <template v-if="piece.scores">
          <span class="bv"><i :style="{ transform: `scaleY(${v / (piece.max ?? Math.max(...piece.values, 1))})` }" /></span>
        </template>
        <i v-else :style="{ height: Math.max(4, (v / (piece.max ?? Math.max(...piece.values, 1))) * 100) + '%' }" />
        <span v-if="piece.labels" class="meta">{{ piece.labels[i] }}</span>
      </div>
      <span v-if="piece.goal" class="goal" :style="{ top: `calc((1 - ${piece.goal / (piece.max ?? Math.max(...piece.values, 1))}) * var(--bar-h, 112px))` }"><em>{{ piece.goal }}{{ piece.unit ?? "" }}</em></span>
    </div>
  </div>

  <div v-else-if="piece.type === 'photo'" class="photo" :class="piece.ratio ?? 'wide'" :style="photoStyle(piece.name)" role="img" :aria-label="piece.alt ?? piece.name ?? piece.title">
    <RemoteImage v-if="piece.image" :src="piece.image" />
    <span v-if="piece.title" class="pcap"><b>{{ piece.title }}</b><em v-if="piece.sub">{{ piece.sub }}</em></span>
  </div>

  <div v-else-if="piece.type === 'meter'" class="meter">
    <div v-for="r in piece.rows" :key="r.label" class="mrow">
      <span class="mtitle">{{ r.label }}</span>
      <div v-for="it in r.items" :key="it.name" class="mitem">
        <span class="meta mname">{{ it.name }}</span>
        <span class="mtrack"><i :style="{ transform: `scaleX(${it.value / r.max})`, background: scaleColor(it.score ?? 1) }" /></span>
        <b class="mval">{{ it.text }}</b>
      </div>
    </div>
  </div>

  <div v-else-if="piece.type === 'search'" class="search">
    <component :is="icons.search" :size="16" :stroke-width="1.75" />
    <span>{{ piece.text }}</span>
  </div>

  <div v-else-if="piece.type === 'threads'" class="threads">
    <component
      :is="th.to !== undefined ? 'button' : 'div'"
      v-for="th in piece.items"
      :key="th.title"
      class="thread"
      :class="{ working: th.working, unread: th.unread, tap: th.to !== undefined && tapTo === th.to }"
      @click="th.to !== undefined && emit('go', th.to)"
    >
      <span class="avatar tavatar" aria-hidden="true"><component :is="icons[th.icon]" :size="20" :stroke-width="1.7" /></span>
      <span class="tbody">
        <span class="tline"><b v-fade class="ttitle">{{ th.title }}</b><span class="meta ttime">{{ th.time }}</span></span>
        <span class="tline"><span v-fade class="tprev"><em>{{ th.agent }}</em>{{ th.text }}</span><span v-if="th.unread" class="tbadge">{{ th.unread }}</span></span>
      </span>
    </component>
  </div>

  <div v-else-if="piece.type === 'metric'" class="metric" :class="lookClass(piece)">
    <span class="meta">{{ piece.label }}</span>
    <div class="mval2"><b>{{ piece.value }}</b><span v-if="piece.unit">{{ piece.unit }}</span></div>
    <span v-if="piece.note" class="mnote"><i :style="{ background: scaleColor(piece.score ?? 1) }" />{{ piece.note }}</span>
    <div v-if="pieceLook(piece).variant === 'line'" class="mline">
      <div class="mlplot">
      <svg viewBox="0 0 100 40" preserveAspectRatio="none" role="img" :aria-label="metricTrendLabel(piece)">
        <line v-if="trend(piece.values, piece.goal).goal !== null" x1="0" x2="100" :y1="trend(piece.values, piece.goal).goal!" :y2="trend(piece.values, piece.goal).goal!" class="mlgoal" vector-effect="non-scaling-stroke" />
        <polyline :points="trend(piece.values, piece.goal).points.map((p) => p.join(',')).join(' ')" class="mlpath" vector-effect="non-scaling-stroke" />
      </svg>
      <i
        v-for="(p, i) in trend(piece.values, piece.goal).points"
        v-show="i === piece.values.length - 1 || i === piece.highlight || i === piece.low"
        :key="i"
        class="mldot"
        :style="{ left: p[0] + '%', top: (p[1] / 40) * 100 + '%', background: scaleColor(piece.scores?.[i] ?? piece.score ?? 1) }"
      />
      </div>
      <span class="mlends meta"><span>{{ piece.labels?.[0] }}</span><span v-if="piece.goal">{{ FIGURE_WORDS.goal }} {{ withUnit(piece.goal, piece.unit ?? "", piece.value) }}</span><span>{{ piece.labels?.[piece.labels.length - 1] }}</span></span>
      <span v-if="!trend(piece.values, piece.goal).scale.zero" class="meta mlfrom">{{ FIGURE_WORDS.axisFrom }} {{ withUnit(trend(piece.values, piece.goal).scale.lo, piece.unit ?? "", piece.value) }}</span>
    </div>
    <div v-else class="mcols" :style="{ '--max': piece.max ?? Math.max(...piece.values, 1) }">
      <div v-for="(v, i) in piece.values" :key="i" class="mcol" :class="{ on: i === piece.highlight || i === piece.low }" :style="{ '--c': scaleColor(piece.scores?.[i] ?? 1) }">
        <em>{{ i === piece.highlight || i === piece.low ? v : "" }}</em>
        <span class="mbar"><i :style="{ transform: `scaleY(${v / (piece.max ?? Math.max(...piece.values, 1))})` }" /></span>
        <span v-if="piece.labels" class="meta">{{ piece.labels[i] }}</span>
      </div>
      <span v-if="piece.goal" class="mgoal" :style="{ bottom: `calc(20px + (100% - 40px) * ${piece.goal / (piece.max ?? Math.max(...piece.values, 1))})` }" />
    </div>
  </div>

  <AppPiece v-else-if="piece.type === 'calendar' || piece.type === 'tags'" :piece="piece" />

  <SandboxFrame v-else-if="piece.type === 'sandbox'" :piece="piece" />

  <div v-else-if="piece.type === 'ring'" class="ring">
    <svg viewBox="0 0 120 120" aria-hidden="true">
      <circle cx="60" cy="60" r="48" class="rtrack" :style="{ stroke: `color-mix(in srgb, ${scaleColor(piece.score ?? piece.value)} 16%, var(--raised))` }" />
      <circle cx="60" cy="60" r="48" class="rfill" :style="{ stroke: scaleColor(piece.score ?? piece.value) }" :stroke-dasharray="`${RING * piece.value} ${RING}`" transform="rotate(-90 60 60)" />
    </svg>
    <div class="ringc"><b>{{ piece.label }}</b><span v-if="piece.sub" class="meta">{{ piece.sub }}</span></div>
  </div>

  <div v-else-if="piece.type === 'scale'" class="scale">
    <i class="sbar" />
    <div class="slabels"><span v-for="l in piece.labels" :key="l" class="meta">{{ l }}</span></div>
  </div>

  <div v-else-if="piece.type === 'days'" class="days">
    <component
      :is="d.free ? 'button' : 'div'"
      v-for="(d, i) in piece.items"
      :key="d.day"
      class="day"
      :class="{ on: i === pickedOf(piece.selected), off: !d.free, tap: tapTo === d.to && d.to !== undefined }"
      :style="d.free ? { '--c': scaleColor(d.free / (piece.max ?? 6)) } : undefined"
      @click="d.to !== undefined ? emit('go', d.to) : d.free && (chosen = i)"
    >{{ d.label }}<b>{{ d.day }}</b></component>
  </div>

  <div v-else-if="piece.type === 'slots'" class="slots">
    <button
      v-for="(s, i) in piece.items"
      :key="s.label"
      class="slot"
      :class="{ on: i === pickedOf(piece.selected), off: s.taken, tap: tapTo === s.to && s.to !== undefined }"
      :disabled="s.taken"
      @click="s.to !== undefined ? emit('go', s.to) : (chosen = i)"
    >{{ s.label }}</button>
  </div>

  <div v-else-if="piece.type === 'map'" class="map" :style="{ backgroundImage: `url(${mapUrl(piece.image)})` }" role="img" aria-label="Map">
    <component
      :is="'button'"
      v-for="(p, i) in piece.pins"
      :key="p.label"
      class="mpin"
      :class="{ on: i === pickedOf(piece.selected), tap: tapTo === p.to && p.to !== undefined }"
      :style="{ left: p.x + '%', top: p.y + '%' }"
      :aria-label="p.label"
      @click="p.to !== undefined ? emit('go', p.to) : (chosen = i)"
    ><component :is="icons['map-pin']" :size="16" :stroke-width="1.8" /></component>
    <span v-if="piece.title" class="pcap top"><b>{{ piece.title }}</b><em v-if="piece.sub">{{ piece.sub }}</em></span>
    <span class="mattr">© OpenStreetMap contributors</span>
  </div>

  <div v-else-if="piece.type === 'note'" class="note">
    <span class="meta">{{ piece.title }}</span>
    <span v-for="(line, i) in piece.lines" :key="i" class="line" :class="{ changed: line.changed }">{{ line.text }}</span>
  </div>

  <ol v-else-if="piece.type === 'route'" class="route">
    <li v-for="hop in piece.hops" :key="hop.label">
      <span class="dot" :class="hop.where" />
      <span class="rtext">
        <span class="rtitle">{{ hop.label }}</span>
        <span class="meta">{{ hop.detail }}</span>
      </span>
      <span class="meta rmeta">{{ hop.where }}</span>
    </li>
  </ol>

  <TransitionGroup v-else-if="piece.type === 'card'" name="cin" tag="section" class="card" :css="!vt">
    <h3 v-if="piece.title || piece.app" key="__title"><AppLogo v-if="piece.app" :app="piece.app" />{{ piece.title }}</h3>
    <PieceView v-for="(child, i) in piece.children" :key="child.id ?? `i${i}-${child.type}`" :piece="child" @go="emit('go', $event)" />
  </TransitionGroup>

  <Transition v-else-if="piece.type === 'detail'" name="det" mode="out-in" :css="!vt">
    <PieceView v-if="piece.selected !== undefined && piece.children[piece.selected]" :key="piece.selected" :piece="piece.children[piece.selected]" @go="emit('go', $event)" />
  </Transition>

  <div v-else-if="piece.type === 'group'" class="group" :class="piece.layout ?? 'column'">
    <PieceView v-for="(child, i) in piece.children" :key="child.id ?? i" :piece="child" :shared="statGroup(piece.children)" @go="emit('go', $event)" />
  </div>
</template>

<style scoped>
.meta { font-size: 12px; line-height: 1.4; color: var(--muted); font-variant-numeric: tabular-nums; }
.heading { margin: 0; font-size: 20px; line-height: 1.25; letter-spacing: -0.01em; font-weight: 600; }
.heading.big { font-size: 28px; line-height: 1.15; letter-spacing: -0.02em; }
.text { margin: 0; font-size: 14px; line-height: 1.5; color: var(--fg); }
.text.muted { color: var(--fg2); }

/* The shared variants. Emphasis: ghost sits on the page, soft on the surface tone, solid in the fill tone (one per view).
   A tone is a colour the piece owns: the model names the tone, the piece picks the colour. Never the violet. */
.t-neutral { --tone: var(--muted); } .t-ok, .t-local { --tone: var(--ok); } .t-warn { --tone: var(--warn); }
.t-danger { --tone: var(--danger); } .t-remote { --tone: var(--remote); }
.e-soft { background: var(--surface); }
.e-solid { background: var(--fill); color: var(--fill-ink); --fg: var(--fill-ink); --muted: color-mix(in srgb, var(--fill-ink) 62%, transparent); --fg2: color-mix(in srgb, var(--fill-ink) 80%, transparent); --raised: color-mix(in srgb, var(--fill-ink) 14%, transparent); }

/* A stat: the figure is the largest thing, in even figures; the change says what it is compared with; a goal is a bullet
   bar (the measure in its colour and a mark at the goal, with nothing behind them) and a history a sparkline. */
.stat { display: flex; flex-direction: column; align-self: stretch; min-width: 0; --value: 28px; }
.stat.s-sm { --value: 20px; } .stat.s-lg { --value: 40px; }
.stat.e-soft, .stat.e-solid { padding: 14px 16px; border-radius: 20px; }
.stat b { font-size: var(--value); line-height: 1.1; letter-spacing: -0.02em; font-weight: 600; font-variant-numeric: tabular-nums; }
.sdelta { display: flex; flex-wrap: wrap; align-items: baseline; gap: 0 6px; margin-top: 2px; font-size: 13px; line-height: 1.4; color: var(--muted); }
.sdelta i { font-style: normal; font-weight: 600; color: var(--fg2); font-variant-numeric: tabular-nums; }
.bullet { position: relative; margin-top: 10px; padding-bottom: 18px; }
.btrack { position: relative; display: block; height: 14px; }
.bmeasure { position: absolute; left: 0; top: 4px; bottom: 4px; border-radius: 3px; }
.bgoal { position: absolute; top: 1px; bottom: 1px; width: 2px; margin-left: -1px; border-radius: 1px; background: var(--fg); }
.bgoallabel { position: absolute; top: 16px; transform: translateX(-50%); white-space: nowrap; }
.spark { display: flex; flex-direction: column; gap: 2px; margin-top: 8px; }
.splot { position: relative; height: calc(var(--value) * 1.3); }
.splot svg { display: block; width: 100%; height: 100%; overflow: visible; }
.spath { fill: none; stroke: var(--data); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
.sbase { stroke: var(--raised); stroke-width: 1; }
.sdot { position: absolute; width: 7px; height: 7px; border-radius: 50%; transform: translate(-50%, -50%); }
.sring { position: relative; width: calc(var(--value) * 4.4); aspect-ratio: 1; margin: 6px 0 4px; }
.sring svg { width: 100%; height: 100%; display: block; }
.sring .rtrack { stroke: var(--raised); }
.sring b { position: absolute; inset: 0; display: grid; place-items: center; font-size: calc(var(--value) * 0.8); }
.sring .rgoal { stroke: var(--fg); stroke-width: 2.5; stroke-linecap: round; }

.tblwrap { display: flex; flex-direction: column; gap: 6px; }
.cap { padding: 0 4px; }
.tbl { width: 100%; border-collapse: separate; border-spacing: 0; padding: 6px; border-radius: 18px; background: var(--surface); font-size: 14px; }
.tbl th { text-align: left; font-weight: 400; padding: 4px 8px 2px; white-space: nowrap; }
.tbl td { padding: 7px 8px; }
.tbl .num { text-align: right; font-variant-numeric: tabular-nums; }
.tbl tr.alt td { background: var(--raised); }
.tbl tr.hl td { background: color-mix(in oklab, var(--fill) 16%, transparent); font-weight: 600; }
.tbl td:first-child { border-radius: 10px 0 0 10px; }
.tbl td:last-child { border-radius: 0 10px 10px 0; }
.tbl .first { font-weight: 600; }
/* A bar is the coloured line in the room before its figure, with nothing behind it. */
.tbl td:has(> .tbar) { width: 55%; }
.tbar { display: flex; align-items: center; gap: 10px; white-space: nowrap; }
.tline { flex: 1; min-width: 56px; display: flex; }
.tline i { display: block; height: 6px; min-width: 3px; border-radius: 3px; background: var(--data); }
.tscale { font-weight: 600; white-space: nowrap; }
.tcards { display: flex; flex-direction: column; gap: 8px; }
.tcard { background: var(--surface); border-radius: 16px; padding: 10px 12px; font-size: 14px; }
.tcard.hl { background: color-mix(in oklab, var(--fill) 16%, var(--surface)); }
.tcard b { display: block; font-size: 15px; font-weight: 600; margin-bottom: 4px; }
.tkv { display: grid; grid-template-columns: auto 1fr; gap: 4px 12px; }
.tkv .meta { padding-top: 2px; }
.more { align-self: flex-start; padding: 6px 8px; }

.lchart { display: flex; flex-direction: column; gap: 6px; }
.lsvg { width: 100%; height: 72px; overflow: visible; }
.lline { fill: none; stroke: var(--fg); stroke-width: 1.8; stroke-linejoin: round; stroke-linecap: round; }
.larea { fill: var(--fg); opacity: 0.07; }
.lfoot { display: flex; justify-content: space-between; align-items: baseline; }
.lfoot b { font-size: 14px; color: var(--fg); font-weight: 600; }

.tabs { display: flex; gap: 18px; border-bottom: 1px solid var(--line); }
.tab { padding: 6px 0; font-size: 14px; font-weight: 500; color: var(--muted); border-bottom: 2px solid transparent; margin-bottom: -1px; transition: color 0.3s, border-color 0.3s; }
.tab.on { color: var(--fg); border-color: var(--fg); }
.tab:disabled { cursor: default; }
.tab.tap { color: var(--fg); }

.carousel { display: flex; gap: 10px; overflow-x: auto; scroll-snap-type: x mandatory; scroll-padding: 0 var(--bleed, 14px); scrollbar-width: none; margin: 0 calc(var(--bleed, 14px) * -1); padding: 2px var(--bleed, 14px); }
.carousel::-webkit-scrollbar { display: none; }
.citem { flex: none; width: 152px; scroll-snap-align: start; background: var(--surface); border-radius: 18px; padding: 14px; display: flex; flex-direction: column; gap: 4px; min-height: 150px; }
.citem b { font-size: 14px; font-weight: 600; margin-top: 8px; }
.cicon { width: 36px; height: 36px; padding: 9px; border-radius: 50%; background: var(--raised); color: var(--fg); box-sizing: border-box; }
.citem .meta { font-size: 12px; line-height: 1.35; }
.ctag { align-self: flex-start; margin-top: auto; font-size: 12px; padding: 2px 10px; border-radius: 999px; background: var(--raised); color: var(--fg2); }
.citem.photo { width: 128px; min-height: 0; padding: 0; background: none; border-radius: 0; gap: 2px; text-align: left; transition: opacity 0.4s; }
.citem.photo b { margin-top: 6px; line-height: 1.25; }
.cphoto { position: relative; overflow: hidden; display: block; height: 118px; border-radius: 20px; background: var(--surface) center / cover no-repeat; }
.ctick { position: absolute; right: 8px; top: 8px; width: 26px; height: 26px; padding: 6px; border-radius: 50%; background: var(--fill); color: var(--fill-ink); box-sizing: border-box; }
.carousel.choosing .citem.photo:not(.on) { opacity: 0.55; }

.checklist { display: flex; flex-direction: column; }
.citemrow { display: flex; align-items: center; gap: 10px; padding: 7px 0; font-size: 14px; }
.readmark { width: 18px; height: 18px; flex: none; display: grid; place-items: center; color: var(--muted); }
.readmark i { width: 6px; height: 6px; border-radius: 50%; background: var(--muted); }
.box { width: 18px; height: 18px; flex: none; border-radius: 50%; box-shadow: inset 0 0 0 1.5px var(--muted); display: grid; place-items: center; color: var(--ground); transition: background 0.3s; }
.citemrow.done .box { background: var(--fill); box-shadow: none; }
.citemrow.done > span:last-child { color: var(--muted); text-decoration: line-through; }

.compare { display: flex; flex-direction: column; gap: 2px; }
.cmprow { display: grid; grid-auto-flow: column; grid-auto-columns: 1fr; gap: 6px; }
.chead { font-size: 14px; font-weight: 600; padding: 0 8px; }
.cwords { display: flex; flex-direction: column; gap: 2px; padding-top: 10px; }
.rl { padding: 0 8px; }
.cv { font-size: 14px; font-variant-numeric: tabular-nums; padding: 6px 8px; border-radius: 12px; color: var(--fg2); }
.cv.best { background: color-mix(in oklab, var(--s4) 26%, var(--ground)); color: var(--fg); font-weight: 600; }
.cbars { display: flex; flex-direction: column; gap: 4px; padding: 8px 0; }
.cbh { display: flex; justify-content: space-between; align-items: baseline; font-size: 13px; }
.cbh b { font-weight: 600; }
.pair { display: grid; grid-template-columns: minmax(0, 72px) 1fr auto; gap: 8px; align-items: center; }
.pair .meta { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pair .pv { color: var(--fg); text-align: right; }
.pnote { padding-left: 80px; }
.cbar { height: 8px; border-radius: 4px; background: var(--raised); overflow: hidden; }
.cbar i { display: block; height: 100%; border-radius: 4px; }
.verdict { margin-top: 10px; gap: 8px; }
.vd { display: flex; flex-direction: column; gap: 2px; background: var(--surface); border-radius: 16px; padding: 12px; font-size: 14px; }

.form { display: flex; flex-direction: column; gap: 12px; }
.field { display: flex; flex-direction: column; gap: 4px; }
.field:has(.sw) { flex-direction: row; align-items: center; justify-content: space-between; }
.flabel { font-size: 14px; }
.tray { display: flex; align-items: center; justify-content: space-between; background: var(--raised); border-radius: 12px; padding: 9px 12px; font-size: 14px; }
.tray svg { color: var(--muted); }
.slide { display: flex; align-items: center; gap: 12px; padding: 6px 0; }
.strack { position: relative; flex: 1; height: 4px; border-radius: 2px; background: var(--raised); }
.strack i { position: absolute; left: 0; top: 0; bottom: 0; background: var(--fill); border-radius: 2px; }
.strack b { position: absolute; top: 50%; width: 16px; height: 16px; border-radius: 50%; background: var(--ground); box-shadow: 0 0 0 1.5px var(--fg), 0 1px 4px rgba(0, 0, 0, 0.15); transform: translate(-50%, -50%); }
.sval { font-size: 14px; font-variant-numeric: tabular-nums; min-width: 40px; text-align: right; }
.sw { width: 40px; height: 24px; border-radius: 12px; background: var(--raised); position: relative; transition: background 0.3s; flex: none; }
.sw i { position: absolute; top: 3px; left: 3px; width: 18px; height: 18px; border-radius: 50%; background: var(--muted); transition: transform 0.35s var(--ease), background 0.3s; }
.sw.on { background: var(--fill); }
.sw.on i { transform: translateX(16px); background: var(--fill-ink); }

.badge { align-self: center;  font-size: 12px; padding: 2px 10px; border-radius: 999px; background: var(--surface); color: var(--fg2); }
.badge.ok, .badge.local { color: var(--ok); }
.badge.remote { color: var(--remote); }
.badge.warn { color: var(--warn); }
.badge.danger { color: var(--danger); }

.btn { padding: 9px 16px; border-radius: 999px; font-size: 14px; font-weight: 500; transition: transform 0.2s var(--ease), opacity 0.2s; align-self: flex-start; }
.btn.solid { background: var(--fill); color: var(--fill-ink); }
.btn.solid:hover:not(:disabled) { background: color-mix(in srgb, var(--fg) 82%, var(--ground)); }
.btn.soft:hover:not(:disabled) { background: color-mix(in srgb, var(--raised) 70%, var(--fg) 10%); }
.btn.soft { background: var(--raised); color: var(--fg); }
.btn:disabled { opacity: 0.45; cursor: default; }
.btn:not(:disabled):active { transform: scale(0.97); }
.btn.tap { transform: scale(0.95); box-shadow: 0 0 0 4px color-mix(in srgb, var(--fg) 18%, transparent); transition: transform 0.2s var(--ease), box-shadow 0.3s; }

.progress { display: flex; flex-direction: column; gap: 6px; }
.track { height: 4px; border-radius: 2px; background: var(--raised); overflow: hidden; }
.track i { display: block; height: 100%; background: var(--fill); border-radius: 2px; transition: width 0.6s var(--ease); }

.row { display: flex; justify-content: flex-start; align-items: baseline; gap: 12px; padding: 8px 0; text-align: left; width: 100%; }
.row .rtext { flex: 1; }
.row .rmeta { margin-left: auto; }
.leadicon { color: var(--muted); }
.row.tappable { cursor: pointer; border-radius: 12px; }
.row.tap { background: var(--raised); box-shadow: -8px 0 0 var(--raised), 8px 0 0 var(--raised); }
.row.tappable:hover { background: var(--raised); box-shadow: -8px 0 0 var(--raised), 8px 0 0 var(--raised); }
.rtext { display: flex; flex-direction: column; min-width: 0; }
.rtitle { font-size: 14px; font-weight: 500; }
.rmeta { flex: none; }
.row.warn .rmeta { color: var(--warn); }
.row.local .rmeta { color: var(--ok); }
.row.remote .rmeta { color: var(--remote); }
/* A tone shows on the row's mark: the icon on a soft tint of its colour, so pros and cons read before the words. */
.row:not(.t-neutral) .leadmark { display: grid; place-items: center; width: 26px; height: 26px; margin-top: -3px; border-radius: 50%; background: color-mix(in oklab, var(--tone) 22%, transparent); }
.row:not(.t-neutral) .leadmark .leadicon { color: var(--tone); }
.row.e-soft, .row.e-solid { padding: 10px 12px; border-radius: 16px; }
.row.e-solid .rmeta { color: var(--fill-ink); }
.row.s-sm { padding-top: 4px; padding-bottom: 4px; gap: 10px; }
.row.s-sm .rtitle { font-size: 13px; }
.row.s-sm .rphoto { width: 32px; height: 32px; border-radius: 10px; }
.row.s-lg .rtitle { font-size: 16px; }
.row.s-lg .rphoto { width: 64px; height: 64px; border-radius: 18px; }
.row.s-lg .rfigure { font-size: 24px; min-width: 64px; }
.rfigure { flex: none; min-width: 52px; font-size: 18px; line-height: 1.2; font-weight: 600; font-variant-numeric: tabular-nums; letter-spacing: -0.01em; }

.callout { position: relative; display: flex; gap: 12px; padding: 14px; border-radius: 18px; font-size: 14px; }
.callout.e-ghost { padding: 4px 0; }
.ctext { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.corner { position: absolute; top: 14px; right: 14px; }
.capp { flex: none; margin-top: 1px; }
.row .lead { margin-top: 2px; align-self: flex-start; }
.row { align-items: flex-start; }
.callout b { font-weight: 600; }
.ctext span { color: var(--fg2); }
/* title: the tone colours the title, as before variants. quiet: the tone lives only in the mark. tinted: it also tints the ground. */
.callout.v-title.t-ok b, .callout.v-title.t-warn b, .callout.v-title.t-danger b, .callout.v-title.t-local b, .callout.v-title.t-remote b { color: var(--tone); }
.callout.e-solid.v-title b { color: var(--fill-ink); }
.cmark { flex: none; width: 26px; height: 26px; border-radius: 50%; display: grid; place-items: center; color: var(--tone); background: color-mix(in oklab, var(--tone) 22%, transparent); }
.callout.t-neutral .cmark { color: var(--fg2); background: var(--raised); }
.callout.v-tinted:not(.t-neutral):not(.e-solid) { background: color-mix(in oklab, var(--tone) 14%, var(--ground)); }
.callout.v-tinted.e-ghost:not(.t-neutral) { padding: 14px; }
.callout.s-sm { align-items: center; padding: 8px 12px; gap: 10px; }
.callout.s-sm.e-ghost { padding: 4px 0; }
.callout.s-sm .ctext { flex-direction: row; gap: 6px; align-items: baseline; flex-wrap: wrap; }
.callout.s-sm .cmark { width: 22px; height: 22px; }
.callout.s-lg { padding: 18px; font-size: 15px; }
.callout.s-lg b { font-size: 17px; }

.choice { display: flex; flex-direction: column; gap: 6px; }
.options { display: flex; background: var(--raised); border-radius: 999px; padding: 3px; align-self: flex-start; }
.option { font-size: 14px; padding: 6px 14px; border-radius: 999px; color: var(--muted); transition: background 0.4s var(--ease), color 0.3s; }
.option.on { background: var(--fill); color: var(--fill-ink); font-weight: 500; }

.chat { display: flex; flex-direction: column; gap: 12px; }
.line { display: flex; gap: 8px; align-items: flex-end; }
.line.you { justify-content: flex-end; }
.avatar.tiny { width: 20px; height: 20px; flex: none; }
.line.agent { display: block; }
.atext { display: flex; flex-direction: column; gap: 4px; }
.alabel { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; font-weight: 600; color: var(--fg2); }
.abody { font-size: 15px; line-height: 1.5; color: var(--fg); }

.ask { display: flex; align-items: center; gap: 10px; background: var(--raised); border-radius: 22px; padding: 6px 6px 6px 16px; }
.atext { flex: 1; font-size: 14px; line-height: 1.4; }
.caret { display: inline-block; width: 1.5px; height: 14px; background: var(--fg); margin-left: 2px; vertical-align: -2px; animation: blink 1s steps(1) infinite; }
@keyframes blink { 50% { opacity: 0; } }
.asend { width: 32px; height: 32px; border-radius: 50%; display: grid; place-items: center; background: var(--surface); color: var(--muted); transition: background 0.4s, color 0.4s; }
.asend.ready { background: var(--fill); color: var(--fill-ink); }

.chips { display: flex; flex-wrap: wrap; gap: 8px; }
.chip { padding: 8px 14px; border-radius: 999px; font-size: 14px; font-weight: 500; background: var(--raised); color: var(--fg); transition: background 0.3s, color 0.3s, transform 0.2s var(--ease); }
.chip:hover:not(:disabled) { background: color-mix(in srgb, var(--raised) 70%, var(--fg) 10%); }
.chip.on { background: var(--fill); color: var(--fill-ink); }
.chip.tap { transform: scale(0.95); box-shadow: 0 0 0 4px color-mix(in srgb, var(--fg) 18%, transparent); }
.chip:disabled { cursor: default; }
/* A press is a tone, as on the phone (motion/PressTone.kt): no ripple, no bounce. */
.chip:active { background: color-mix(in srgb, var(--raised) 70%, var(--fg) 14%); }
.chip.on:active { background: color-mix(in srgb, var(--fill) 88%, var(--ground)); }
.row.tappable:active { background: color-mix(in srgb, var(--raised) 80%, var(--fg) 8%); box-shadow: -8px 0 0 color-mix(in srgb, var(--raised) 80%, var(--fg) 8%), 8px 0 0 color-mix(in srgb, var(--raised) 80%, var(--fg) 8%); }
.btn:active:not(:disabled) { filter: brightness(0.92); }
.option { cursor: pointer; }
.option:active:not(.on) { color: var(--fg); }
.rgo { flex: none; color: var(--muted); }
.cpick { position: absolute; top: 8px; right: 8px; width: 26px; height: 26px; border-radius: 50%; background: color-mix(in srgb, var(--raised) 55%, transparent); backdrop-filter: blur(12px); -webkit-backdrop-filter: blur(12px); }
.msg { max-width: 82%; font-size: 14px; line-height: 1.4; padding: 8px 12px 6px; border-radius: 18px; display: flex; flex-direction: column; gap: 2px; }
.msg.other { align-self: flex-start; background: var(--raised); border-bottom-left-radius: 6px; }
.msg.you { align-self: flex-end; background: var(--fill); color: var(--fill-ink); border-bottom-right-radius: 6px; }
.msg.draft { background: none; color: var(--fg); box-shadow: inset 0 0 0 1.5px var(--muted); }
.who { font-size: 12px; font-weight: 600; color: var(--fg2); }
.stamp { align-self: flex-end; font-size: 11px; opacity: 0.6; font-variant-numeric: tabular-nums; }

.profile { display: flex; flex-direction: column; gap: 10px; padding: 2px 0; transition: opacity 0.4s; }
.phead { display: flex; flex-wrap: wrap; gap: 10px 12px; align-items: center; }
.phead .rtext { flex: 1 1 70px; min-width: 70px; }
.phead .rtitle, .phead .meta { white-space: nowrap; }
.pactions { margin-left: auto; display: flex; gap: 6px; align-items: center; flex: none; }
.pact { height: 34px; min-width: 34px; padding: 0 9px; border-radius: 999px; background: var(--raised); color: var(--fg2); display: inline-flex; align-items: center; justify-content: center; gap: 6px; font-size: 14px; font-weight: 500; transition: background 0.3s, color 0.3s, transform 0.2s var(--ease); }
.pact:hover:not(:disabled) { color: var(--fg); background: color-mix(in srgb, var(--raised) 60%, var(--fg) 12%); }
.pact:not(:disabled):active { transform: scale(0.96); }
.pact.back { background: none; margin: 0 -2px 0 -8px; color: var(--fg); }
.pact.back:hover:not(:disabled) { background: none; color: var(--fg); }
.pact.primary { background: var(--fill); color: var(--fill-ink); padding: 0 14px 0 11px; }
.pact.primary:hover:not(:disabled) { background: color-mix(in srgb, var(--fill) 82%, var(--ground)); color: var(--fill-ink); }
.pact.tap { transform: scale(0.94); box-shadow: 0 0 0 4px color-mix(in srgb, var(--fg) 18%, transparent); }
.facts { display: flex; flex-wrap: wrap; gap: 6px 12px; }
.fact { display: inline-flex; align-items: center; gap: 5px; font-size: 12px; color: var(--fg2); }
.fact svg { color: var(--muted); }
.avatar {
  border-radius: 50%;
  width: 40px; height: 40px; flex: none; background: var(--raised); display: grid; place-items: center;
  font-size: 16px; font-weight: 600; color: var(--fg2);
  transition: width 0.5s var(--ease), height 0.5s var(--ease), font-size 0.5s var(--ease), box-shadow 0.5s;
}
.profile.working .avatar { animation: breathe 3.2s ease-in-out infinite; box-shadow: 0 0 0 3px color-mix(in srgb, var(--logo-a) 45%, transparent); }
.profile.paused { opacity: 0.55; }
.profile.small .avatar { width: 28px; height: 28px; font-size: 12px; }
.voice { font-size: 14px; line-height: 1.45; color: var(--fg); }
.voice::before { content: "“"; } .voice::after { content: "”"; }
@keyframes breathe { 50% { transform: scale(1.06); } }

.hero { position: relative; display: flex; gap: 14px; align-items: center; padding: 4px 0; overflow: hidden; border-radius: 18px; }
.hero.rain, .hero.night { padding: 16px; background: var(--surface); }
.hero.rain .orb, .hero.night .orb { background: var(--raised); }
.hero > .rtext, .hero > .orb { position: relative; }
/* The weather is a hint inside the piece: a few faint drops, or a few faint stars. Nothing else changes. */
.drops { position: absolute; inset: 0; pointer-events: none; }
.drops i { position: absolute; top: -10px; width: 1.5px; height: 6px; border-radius: 1px; background: var(--fg); opacity: 0; animation: drip 2.4s linear infinite; }
@keyframes drip { 0% { opacity: 0; transform: translateY(0); } 15% { opacity: 0.16; } 85% { opacity: 0.16; } 100% { opacity: 0; transform: translateY(130px); } }
.hero.night::before {
  content: ""; position: absolute; inset: 0; pointer-events: none; opacity: 0.22;
  background: radial-gradient(1.5px 1.5px at 93% 20%, var(--fg) 98%, transparent), radial-gradient(1px 1px at 96% 54%, var(--fg) 98%, transparent), radial-gradient(1px 1px at 90% 80%, var(--fg) 98%, transparent), radial-gradient(1.5px 1.5px at 88% 10%, var(--fg) 98%, transparent);
}
.orb { width: 56px; height: 56px; flex: none; border-radius: 50%; background: var(--raised); display: grid; place-items: center; color: var(--fg); }
.htitle { font-size: 20px; line-height: 1.25; letter-spacing: -0.01em; font-weight: 600; }

.timeline { display: flex; flex-direction: column; gap: 8px; }
.axis { display: flex; justify-content: space-between; }
.lane { display: flex; flex-direction: column; gap: 4px; }
.rail { position: relative; height: 8px; border-radius: 4px; background: var(--raised); }
.rail i { position: absolute; top: 0; bottom: 0; border-radius: 4px; background: var(--muted); transition: left 0.6s var(--ease), width 0.6s var(--ease); }
.rail i.ok { background: var(--ok); }
.rail i.warn { background: var(--warn); }
.rail i.remote { background: var(--remote); }
.rail i.danger { background: var(--danger); }
.rail i.local { background: var(--local); }

.bars { display: flex; flex-direction: column; gap: 6px; }
.cols { display: flex; gap: 8px; align-items: flex-end; height: 76px; }
.col { flex: 1; height: 100%; display: flex; flex-direction: column; justify-content: flex-end; align-items: center; gap: 4px; }
.col i { display: block; width: 100%; border-radius: 6px; background: var(--fg); opacity: 0.16; transition: height 0.6s var(--ease), opacity 0.4s; }
.bars.scored .cols { --bar-h: 112px; position: relative; height: auto; align-items: flex-start; gap: 8px; }
.bars.scored .col { height: auto; justify-content: flex-start; gap: 6px; }
.bars.scored .bv { display: block; position: relative; width: 100%; height: var(--bar-h); border-radius: 10px; background: var(--raised); overflow: hidden; }
.bars.scored .bv i { position: absolute; inset: 0; height: auto; transform-origin: bottom; border-radius: 0; background: linear-gradient(180deg, color-mix(in srgb, var(--c) 82%, #fff), var(--c)); opacity: 0.66; animation: growy 0.7s var(--ease) backwards; transition: opacity 0.4s; }
.bars.scored .col.on i { opacity: 1; }
.bars.scored .col.on .meta { color: var(--fg); }
.goal { position: absolute; left: 0; right: 0; border-top: 1.5px dashed var(--muted); pointer-events: none; }
.goal em { position: absolute; right: 0; top: -17px; font-style: normal; font-size: 12px; color: var(--muted); background: var(--surface); padding: 0 4px; }
@keyframes growy { from { transform: scaleY(0); } }
.center { text-align: center; }
.rphoto { position: relative; overflow: hidden; width: 44px; height: 44px; flex: none; border-radius: 14px; background: var(--surface) center / cover no-repeat; }
.photo { border-radius: 20px; background: var(--raised) center / cover no-repeat; }
.photo { position: relative; overflow: hidden; }
.pcap { position: absolute; inset: auto 10px 10px 10px; display: flex; flex-direction: column; gap: 2px; padding: 10px 14px 11px; border-radius: 16px; color: #fff; background: rgb(16 18 20 / 0.55); backdrop-filter: blur(10px); pointer-events: none; }
.pcap.top { inset: 10px auto auto 10px; }
.pcap.top b { font-size: 16px; }
.pcap.top em { font-size: 12px; }
.pcap b { font-size: 20px; line-height: 1.2; font-weight: 600; letter-spacing: -0.01em; }
.pcap em { font-style: normal; font-size: 14px; opacity: 0.82; }
.cchip { position: absolute; left: 8px; bottom: 8px; font-size: 12px; font-weight: 500; line-height: 1; padding: 5px 9px; border-radius: 999px; color: var(--fg); background: color-mix(in srgb, var(--raised) 86%, transparent); backdrop-filter: blur(8px); }
.carousel.poster .citem.photo { width: 150px; }
.carousel.poster .cphoto { height: 214px; border-radius: 22px; }
.carousel.poster .citem .meta { color: var(--muted); }
.carousel.versus { display: grid; grid-template-columns: 1fr 1fr; overflow: visible; margin: 0; padding: 0; gap: 10px; }
.carousel.versus .citem.photo { width: auto; }
.carousel.versus .cphoto { height: 150px; border-radius: 22px; }
.carousel.versus.choosing .citem.photo:not(.on), .carousel.list.choosing .citem.photo:not(.on) { opacity: 1; }
.carousel.list { display: flex; flex-direction: column; overflow: visible; margin: 0; padding: 0; gap: 8px; }
.carousel.list .citem.photo { width: auto; display: grid; grid-template-columns: 68px 1fr auto; align-items: center; column-gap: 12px; row-gap: 1px; padding: 8px 14px 8px 8px; border-radius: 22px; background: var(--surface); box-shadow: inset 0 0 0 1.5px transparent; transition: box-shadow 0.3s, background 0.3s; }
.carousel.list .citem.photo.on { background: var(--raised); box-shadow: inset 0 0 0 1.5px var(--fill); }
.carousel.list .cphoto { grid-row: 1 / 3; width: 68px; height: 68px; border-radius: 16px; }
.carousel.list .citem b { margin: 0; align-self: end; }
.carousel.list .citem .meta { grid-column: 2; align-self: start; }
.carousel.list .cprice { grid-column: 3; grid-row: 1 / 3; font-size: 14px; font-weight: 600; font-variant-numeric: tabular-nums; }
.carousel.list .ctick { top: auto; bottom: 4px; right: 4px; width: 20px; height: 20px; }
/* Size scales what is browsed: sm fits more on the screen, lg gives each one more room. */
.carousel.s-sm:not(.list, .lead, .versus) .citem { width: 120px; min-height: 120px; }
.carousel.s-sm:not(.list, .lead, .versus) .citem.photo { width: 104px; }
.carousel.s-sm:not(.list, .lead, .versus) .cphoto { height: 92px; }
.carousel.s-sm:not(.list, .lead, .versus).poster .citem.photo { width: 118px; }
.carousel.s-sm:not(.list, .lead, .versus).poster .cphoto { height: 168px; }
.carousel.s-lg:not(.list, .lead, .versus) .citem { width: 196px; }
.carousel.s-lg:not(.list, .lead, .versus) .citem.photo { width: 176px; }
.carousel.s-lg:not(.list, .lead, .versus) .cphoto { height: 160px; }
.carousel.s-lg:not(.list, .lead, .versus).poster .citem.photo { width: 190px; }
.carousel.s-lg:not(.list, .lead, .versus).poster .cphoto { height: 270px; }
.carousel.s-sm.list .citem.photo { grid-template-columns: 52px 1fr auto; }
.carousel.s-sm.list .cphoto { width: 52px; height: 52px; border-radius: 14px; }
.carousel.s-lg.list .citem.photo { grid-template-columns: 88px 1fr auto; }
.carousel.s-lg.list .cphoto { width: 88px; height: 88px; border-radius: 18px; }
.carousel.s-sm.versus .cphoto { height: 110px; }
.carousel.s-lg.versus .cphoto { height: 200px; }
/* lead: the first in front, the others waiting below in small, for "which one do I get". */
.carousel.lead { display: flex; flex-direction: column; overflow: visible; margin: 0; padding: 0; gap: 8px; }
.carousel.lead .citem, .carousel.lead .citem.photo { width: 100%; }
.carousel.lead .citem:first-child .cphoto { width: 100%; height: 190px; }
.carousel.s-sm.lead .citem:first-child .cphoto { height: 140px; }
.carousel.s-lg.lead .citem:first-child .cphoto { height: 240px; }
.carousel.lead .citem:not(:first-child) { display: grid; grid-template-columns: 48px 1fr; column-gap: 12px; row-gap: 0; align-items: center; min-height: 0; padding: 0; background: none; }
.carousel.lead .citem:not(:first-child) .cphoto, .carousel.lead .citem:not(:first-child) .cicon { grid-row: 1 / 3; width: 48px; height: 48px; border-radius: 14px; }
.carousel.lead .citem:not(:first-child) b { margin: 0; align-self: end; }
.carousel.lead .citem:not(:first-child) .meta { grid-column: 2; align-self: start; }
.carousel.lead .citem:not(:first-child) .cchip, .carousel.lead .citem:not(:first-child) .ctag { display: none; }
.carousel.lead.choosing .citem.photo:not(.on) { opacity: 1; }
/* steps: in order, each with its number on the picture. */
.carousel.steps .citem.photo { width: 168px; }
.carousel.steps .cphoto { height: 140px; }
.carousel.steps .cchip { left: 8px; top: 8px; bottom: auto; }
.cnum { position: absolute; right: 8px; bottom: 8px; width: 26px; height: 26px; border-radius: 50%; display: grid; place-items: center; font-size: 13px; font-weight: 600; color: var(--fg); background: color-mix(in srgb, var(--raised) 86%, transparent); backdrop-filter: blur(8px); font-variant-numeric: tabular-nums; }
.cnumplain { display: grid; place-items: center; font-size: 14px; font-weight: 600; font-variant-numeric: tabular-nums; }

.photo.wide { aspect-ratio: 16 / 9; }
.photo.square { aspect-ratio: 1; }
.photo.cover { aspect-ratio: 4 / 3; }
.meter { display: flex; flex-direction: column; gap: 18px; }
.mrow { display: flex; flex-direction: column; gap: 6px; }
.mtitle { font-size: 12px; font-weight: 500; color: var(--muted); margin-bottom: 2px; }
.mitem { display: grid; grid-template-columns: 56px 1fr 56px; align-items: center; gap: 8px; }
.mname { font-size: 12px; }
.mtrack { height: 14px; border-radius: 7px; background: var(--raised); overflow: hidden; }
.mtrack i { display: block; width: 100%; height: 100%; border-radius: 7px; transform-origin: left; animation: growx 0.7s var(--ease) backwards; }
.mval { text-align: right; font-size: 14px; font-weight: 500; font-variant-numeric: tabular-nums; }
@keyframes growx { from { transform: scaleX(0); } }
.search { display: flex; align-items: center; gap: 10px; height: 44px; padding: 0 16px; border-radius: 999px; background: var(--surface); color: var(--muted); font-size: 14px; }
.threads { display: flex; flex-direction: column; margin: 0 -8px; }
.thread { display: flex; align-items: center; gap: 12px; padding: 10px 8px; border-radius: 18px; text-align: left; width: 100%; transition: background 0.3s; }
.thread:hover, .thread.tap { background: var(--surface); }
.tavatar { width: 48px; height: 48px; background: var(--surface); color: var(--fg2); }
.thread:hover .tavatar, .thread.tap .tavatar { background: var(--raised); }
.thread.working .tavatar { animation: breathe 3.2s ease-in-out infinite; box-shadow: 0 0 0 2.5px color-mix(in srgb, var(--logo-a) 55%, transparent); color: var(--logo-a); }
.tbody { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.tline { display: flex; align-items: center; justify-content: space-between; gap: 10px; min-width: 0; }
.ttitle { font-size: 16px; font-weight: 500; line-height: 1.25; white-space: nowrap; overflow: hidden; }
.thread.unread .ttitle { font-weight: 600; }
.ttime { flex: none; font-variant-numeric: tabular-nums; }
.tprev { font-size: 14px; line-height: 1.3; color: var(--muted); white-space: nowrap; overflow: hidden; }
.cut { mask-image: linear-gradient(to right, #000 calc(100% - 24px), transparent); }
.tprev em { font-style: normal; color: var(--fg2); margin-right: 6px; }
.thread.working .tprev { color: var(--logo-a); }
.tbadge { flex: none; min-width: 20px; height: 20px; padding: 0 6px; border-radius: 10px; background: var(--fill); color: var(--fill-ink); font-size: 12px; font-weight: 600; display: grid; place-items: center; box-sizing: border-box; }
.metric { position: relative; display: flex; flex-direction: column; gap: 6px; padding: 18px 16px 14px; border-radius: 24px; --value: 28px; --chart: 168px; }
.metric.e-ghost { padding: 4px 0; }
.metric.s-sm { --value: 22px; --chart: 112px; padding: 14px 14px 12px; }
.metric.s-lg { --value: 40px; --chart: 220px; }
.mval2 { display: flex; align-items: baseline; gap: 6px; margin-top: 2px; }
.mval2 b { font-size: var(--value); line-height: 1; font-weight: 600; letter-spacing: -0.03em; font-variant-numeric: tabular-nums; }
.mval2 span { font-size: calc(var(--value) * 0.7); color: var(--fg2); }
.mline { display: flex; flex-direction: column; gap: 6px; margin-top: 10px; }
.mlplot { position: relative; height: calc(var(--chart) * 0.5); }
.mlplot svg { width: 100%; height: 100%; display: block; overflow: visible; }
.mlpath { fill: none; stroke: var(--data); stroke-width: 2.5; stroke-linejoin: round; stroke-linecap: round; }
.mlgoal { stroke: color-mix(in srgb, var(--fg) 35%, transparent); stroke-width: 1.5; stroke-dasharray: 4 4; }
.mldot { position: absolute; width: 10px; height: 10px; border-radius: 50%; transform: translate(-50%, -50%); box-shadow: 0 0 0 2px var(--surface); }
.metric.e-ghost .mldot { box-shadow: 0 0 0 2px var(--ground); }
.metric.e-solid .mldot { box-shadow: 0 0 0 2px var(--fill); }
.mlends { display: flex; justify-content: space-between; }
.mlfrom { align-self: flex-start; }
.mnote { display: flex; align-items: center; gap: 8px; font-size: 14px; color: var(--fg2); }
.mnote i { width: 8px; height: 8px; border-radius: 50%; flex: none; }
.mcols { position: relative; display: grid; grid-auto-flow: column; grid-auto-columns: 1fr; gap: 8px; height: var(--chart); margin-top: 14px; }
.mcol { display: flex; flex-direction: column; align-items: stretch; gap: 4px; min-height: 0; }
.mcol em { height: 16px; font-style: normal; font-size: 12px; font-weight: 600; text-align: center; font-variant-numeric: tabular-nums; }
.mbar { position: relative; flex: 1; min-height: 0; border-radius: 12px; background: var(--raised); overflow: hidden; }
.mbar i { position: absolute; inset: 0; transform-origin: bottom; background: var(--c); opacity: 0.55; animation: growy 0.7s var(--ease) backwards; transition: opacity 0.4s; }
.mcol.on .mbar i { opacity: 1; }
.mcol .meta { height: 16px; text-align: center; }
.mcol.on .meta { color: var(--fg); }
.mgoal { position: absolute; left: 0; right: 0; border-top: 1.5px dashed color-mix(in srgb, var(--fg) 35%, transparent); pointer-events: none; }
.ring { position: relative; width: 136px; height: 136px; margin: 4px auto; }
.ring svg { width: 100%; height: 100%; display: block; }
.rtrack, .rfill { fill: none; stroke-width: 10; }
.rfill { stroke-linecap: round; }
.ringc { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; }
.ringc b { font-size: 28px; line-height: 1; font-weight: 600; letter-spacing: -0.02em; }
.ringc .meta { margin-top: 6px; }
.scale { display: flex; flex-direction: column; gap: 6px; }
.sbar { display: block; height: 6px; border-radius: 3px; background: linear-gradient(in oklab 90deg, var(--s1), var(--s2), var(--s3), var(--s4)); }
.slabels { display: flex; justify-content: space-between; font-variant-numeric: tabular-nums; }
.days { display: grid; grid-auto-flow: column; grid-auto-columns: 1fr; gap: 6px; }
.day { --c: var(--muted); padding: 8px 0 9px; border-radius: 14px; background: color-mix(in srgb, var(--c) 26%, var(--raised)); font-size: 12px; color: var(--fg2); text-align: center; transition: background 0.3s, color 0.3s; }
.day b { display: block; font-size: 14px; font-weight: 600; color: var(--fg); margin-top: 2px; font-variant-numeric: tabular-nums; }
.day.on { background: var(--fill); color: var(--fill-ink); }
.day.on b { color: var(--fill-ink); }
.day.off { opacity: 0.35; }
.day.tap, .slot.tap, .mpin.tap, .citem.tap { filter: brightness(0.94); }
.day:active, .slot:active:not(.off), .mpin:active, .citem.photo:active .cphoto { filter: brightness(0.94); }
.slots { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; }
.slot { padding: 11px 0; border-radius: 14px; background: var(--raised); font-size: 14px; font-variant-numeric: tabular-nums; transition: background 0.3s, color 0.3s; }
.slot.on { background: var(--fill); color: var(--fill-ink); }
.slot.off { opacity: 0.35; text-decoration: line-through; cursor: default; }
.map { position: relative; aspect-ratio: 640 / 460; border-radius: 20px; overflow: hidden; background: var(--raised) center / cover no-repeat; }
.mpin { position: absolute; width: 36px; height: 36px; border-radius: 50%; background: var(--raised); color: var(--fg); display: grid; place-items: center; transform: translate(-50%, -50%); box-shadow: 0 0 0 1px rgba(16, 18, 20, 0.14); transition: background 0.3s, color 0.3s, width 0.4s var(--ease), height 0.4s var(--ease); }
.mpin.on { background: var(--fill); color: var(--fill-ink); width: 44px; height: 44px; z-index: 2; }
.mattr { position: absolute; left: 8px; bottom: 6px; font-size: 12px; line-height: 1; color: #333; background: rgba(255, 255, 255, 0.75); padding: 3px 6px; border-radius: 6px; }
.col.on i { opacity: 0.85; }

.note { display: flex; flex-direction: column; gap: 2px; padding: 10px 12px; border-radius: 12px; background: var(--raised); font-family: var(--mono); }
.note .meta { font-family: var(--font); margin-bottom: 4px; }
.line { font-size: 12px; line-height: 1.6; color: var(--fg2); border-radius: 4px; padding: 0 4px; margin: 0 -4px; transition: background 0.5s; }
.line.changed { color: var(--fg); background: color-mix(in srgb, var(--logo-a) 18%, transparent); }
.ptext { font-size: 14px; line-height: 1.4; color: var(--fg2); margin-top: 4px; }
.tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.tags i { font-style: normal; font-size: 12px; padding: 2px 10px; border-radius: 999px; background: var(--raised); color: var(--fg2); }
.route { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 4px; }
.route li { display: flex; align-items: center; gap: 12px; padding: 6px 0; }
.dot { width: 8px; height: 8px; border-radius: 50%; flex: none; }
.dot.local { background: var(--local); }
.dot.remote { background: var(--remote); }

.card { --bleed: 14px; position: relative; background: var(--surface); border-radius: 18px; padding: 14px; display: flex; flex-direction: column; gap: 4px; }
.cin-enter-active { transition: opacity 0.4s var(--ease) 0.12s, transform 0.4s var(--ease) 0.12s, filter 0.4s var(--ease) 0.12s; }
.cin-leave-active { transition: opacity 0.15s; position: absolute; left: 14px; right: 14px; }
.cin-move { transition: transform 0.45s var(--ease); }
.det-enter-active { transition: opacity 0.4s var(--ease), filter 0.4s var(--ease); }
.det-leave-active { transition: opacity 0.15s; }
.det-enter-from { opacity: 0; filter: blur(4px); }
.det-leave-to { opacity: 0; }
.cin-enter-from { opacity: 0; transform: translateY(6px); filter: blur(4px); }
.cin-leave-to { opacity: 0; }
.card h3 { margin: 0 0 4px; font-size: 14px; font-weight: 600; color: var(--fg2); display: flex; align-items: center; gap: 8px; }
.card > .btn { margin-top: 6px; }
.group { display: flex; gap: 8px; margin-top: 6px; }
.group.column { flex-direction: column; align-items: flex-start; }
.group.row { flex-direction: row; flex-wrap: wrap; }
/* Stats side by side share the row; a bar or a sparkline needs the width to read. */
.group.row > .stat { flex: 1 1 96px; }
/* Their bars and sparklines line up along the bottom, whatever wraps above them; the transparent border keeps the gap. */
.group.row > .stat > :is(.bullet, .spark) { margin-top: auto; border-top: 10px solid transparent; }
</style>
