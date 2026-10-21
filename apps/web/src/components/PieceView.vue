<script setup lang="ts">
import { barShares, columnKinds, compareBars, compareRow, scaleShares, type Piece } from "@medra/contract";
import AppLogo from "./AppLogo.vue";
import RemoteImage from "./RemoteImage.vue";
import AppPiece from "./AppPiece.vue";
import SandboxFrame from "./SandboxFrame.vue";
import StreamText from "./StreamText.vue";
import { icons } from "../icons";
import { inject, ref } from "vue";
import { vt } from "../motion";
import { Check, ChevronDown } from "@lucide/vue";

defineOptions({ name: "PieceView" });
defineProps<{ piece: Piece; stream?: boolean }>();
// What is tapped inside an answer (a day, an hour, a pin, a photo card) is picked in place, as a field would be.
const chosen = ref<number | null>(null);
const pickedOf = (selected?: number) => chosen.value ?? selected;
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

  <div v-else-if="piece.type === 'stat'" class="stat">
    <span class="meta">{{ piece.label }}</span>
    <b>{{ piece.value }}<i v-if="piece.delta" class="delta">{{ piece.delta }}</i></b>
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
    :class="[piece.tone ?? 'neutral', { tappable: piece.to !== undefined, tap: tapTo === piece.to }]"
    @click="piece.to !== undefined && tapRow($event, piece.to, !!(piece.photo || piece.image))"
  >
    <span v-if="piece.photo || piece.image" class="rphoto" :style="photoStyle(piece.photo)" aria-hidden="true"><RemoteImage v-if="piece.image" :src="piece.image" /></span>
    <AppLogo v-else-if="piece.app" :app="piece.app" class="lead" />
    <component :is="icons[piece.icon]" v-else-if="piece.icon" :size="16" :stroke-width="1.75" class="lead leadicon" />
    <span class="rtext">
      <span class="rtitle">{{ piece.title }}</span>
      <span v-if="piece.text" class="meta">{{ piece.text }}</span>
    </span>
    <span v-if="piece.meta" class="meta rmeta">{{ piece.meta }}</span>
  </component>

  <!-- The demo has none of the person's apps, so a shortcut shows the name it was given, as a row with the apps' glyph. -->
  <div v-else-if="piece.type === 'shortcut'" class="row neutral">
    <component :is="icons['layout-grid']" :size="16" :stroke-width="1.75" class="lead leadicon" />
    <span class="rtext">
      <span class="rtitle">{{ piece.app }}</span>
      <span v-if="piece.text" class="meta">{{ piece.text }}</span>
    </span>
  </div>

  <div v-else-if="piece.type === 'callout'" class="callout" :class="piece.tone ?? 'neutral'">
    <AppLogo v-if="piece.app" :app="piece.app" class="corner" />
    <b>{{ piece.title }}</b>
    <span v-if="piece.text">{{ piece.text }}</span>
  </div>

  <div v-else-if="piece.type === 'choice'" class="choice">
    <span class="meta">{{ piece.label }}</span>
    <div class="options" role="radiogroup" :aria-label="piece.label">
      <span
        v-for="(option, i) in piece.options"
        :key="option"
        role="radio"
        :aria-checked="i === piece.selected"
        class="option"
        :class="{ on: i === piece.selected }"
      >{{ option }}</span>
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
              <span class="mini"><i :style="{ width: (tableLook(piece).shares[j]?.[i] ?? 0) * 100 + '%', opacity: TABLE.faintest + (1 - TABLE.faintest) * (tableLook(piece).shares[j]?.[i] ?? 0) }" /></span>{{ c }}
            </span>
            <span
              v-else-if="tableLook(piece).shares[j]?.[i] != null"
              class="tscale"
              :style="{ background: `color-mix(in oklab, ${scaleColor(tableLook(piece).shares[j]![i]!)} ${TABLE.scaleTint}%, transparent)` }"
            >{{ c }}</span>
            <template v-else>{{ c }}</template>
          </td>
        </tr>
      </tbody>
    </table>
    <button v-if="tableLook(piece).shown < piece.rows.length" class="more meta" @click="unfolded = true">Show {{ piece.rows.length - tableLook(piece).shown }} more</button>
    <span v-if="tableLook(piece).scale" class="legend meta"><span>worse</span><i /><span>better</span></span>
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
      :aria-selected="piece.selected !== undefined ? oi === piece.selected : !!o.selected"
      :class="{ on: piece.selected !== undefined ? oi === piece.selected : o.selected, tap: tapTo === o.to }"
      :disabled="o.to === undefined"
      @click="o.to !== undefined && emit('go', o.to)"
    >{{ o.label }}</button>
  </div>

  <div v-else-if="piece.type === 'carousel'" class="carousel" :class="[piece.variant, { choosing: chosen !== null || piece.selected !== undefined || piece.items.some((i) => i.selected) }]">
    <component
      :is="item.to !== undefined || item.photo || item.image ? 'button' : 'div'"
      v-for="(item, ci) in piece.items"
      :key="item.title"
      class="citem"
      :class="{ photo: item.photo || item.image, on: chosen !== null ? ci === chosen : piece.selected !== undefined ? ci === piece.selected : item.selected, tap: tapTo === item.to && item.to !== undefined }"
      @click="item.to !== undefined ? tapCard($event, item.to, !!(item.photo || item.image)) : (item.photo || item.image) && (chosen = ci)"
    >
      <span v-if="item.photo || item.image" class="cphoto" :style="photoStyle(item.photo)"><RemoteImage v-if="item.image" :src="item.image" /><Check v-if="chosen !== null ? ci === chosen : piece.selected !== undefined ? ci === piece.selected : item.selected" :size="14" :stroke-width="2.6" class="ctick" /><span v-if="item.meta && (piece.variant === 'poster' || piece.variant === 'tiles' || piece.variant === 'versus')" class="cchip">{{ item.meta }}</span></span>
      <component :is="icons[item.icon]" v-else-if="item.icon" :size="18" :stroke-width="1.6" class="cicon" />
      <b>{{ item.title }}</b>
      <span v-if="item.text" class="meta">{{ item.text }}</span>
      <span v-if="item.meta && !item.photo && !item.image" class="ctag">{{ item.meta }}</span>
      <span v-else-if="item.meta && piece.variant === 'list'" class="cprice">{{ item.meta }}</span>
      <span v-else-if="item.meta && !piece.variant" class="meta">{{ item.meta }}</span>
    </component>
  </div>

  <div v-else-if="piece.type === 'checklist'" class="checklist">
    <div v-for="item in piece.items" :key="item.text" class="citemrow" :class="{ done: piece.ticked ? piece.ticked.includes(item.text) : item.done }">
      <span class="box"><Check v-if="piece.ticked ? piece.ticked.includes(item.text) : item.done" :size="12" :stroke-width="3" /></span>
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
    <button v-if="compareLook(piece).shown < piece.rows.length" class="more meta" @click="unfolded = true">Show {{ piece.rows.length - compareLook(piece).shown }} more</button>
    <span v-if="compareLook(piece).scale" class="legend meta"><span>worse</span><i /><span>better</span></span>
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
      :class="{ on: piece.selected !== undefined ? oi === piece.selected : o.selected, tap: tapTo === o.to }"
      :disabled="o.to === undefined"
      @click="o.to !== undefined && emit('go', o.to)"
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

  <div v-else-if="piece.type === 'metric'" class="metric">
    <span class="meta">{{ piece.label }}</span>
    <div class="mval2"><b>{{ piece.value }}</b><span v-if="piece.unit">{{ piece.unit }}</span></div>
    <span v-if="piece.note" class="mnote"><i :style="{ background: scaleColor(piece.score ?? 1) }" />{{ piece.note }}</span>
    <div class="mcols" :style="{ '--max': piece.max ?? Math.max(...piece.values, 1) }">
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
    <PieceView v-for="(child, i) in piece.children" :key="child.id ?? i" :piece="child" @go="emit('go', $event)" />
  </div>
</template>

<style scoped>
.meta { font-size: 12px; line-height: 1.4; color: var(--muted); font-variant-numeric: tabular-nums; }
.heading { margin: 0; font-size: 20px; line-height: 1.25; letter-spacing: -0.01em; font-weight: 600; }
.heading.big { font-size: 28px; line-height: 1.15; letter-spacing: -0.02em; }
.text { margin: 0; font-size: 14px; line-height: 1.5; color: var(--fg); }
.text.muted { color: var(--fg2); }

.stat { display: flex; flex-direction: column; }
.stat b { font-size: 28px; line-height: 1.1; letter-spacing: -0.02em; font-weight: 600; }
.delta { font-style: normal; font-size: 12px; font-weight: 500; color: var(--ok); margin-left: 8px; letter-spacing: 0; }

.tblwrap { display: flex; flex-direction: column; gap: 6px; }
.cap { padding: 0 4px; }
.tbl { width: 100%; border-collapse: separate; border-spacing: 0; padding: 6px; border-radius: 18px; background: var(--surface); font-size: 14px; }
.tbl th { text-align: left; font-weight: 400; padding: 4px 8px 2px; }
.tbl td { padding: 7px 8px; }
.tbl .num { text-align: right; font-variant-numeric: tabular-nums; }
.tbl tr.alt td { background: var(--raised); }
.tbl tr.hl td { background: var(--fill); color: var(--fill-ink); }
.tbl td:first-child { border-radius: 10px 0 0 10px; }
.tbl td:last-child { border-radius: 0 10px 10px 0; }
.tbl .first { font-weight: 600; }
.tbar { display: flex; align-items: center; gap: 8px; justify-content: flex-end; white-space: nowrap; }
.mini { flex: 1; min-width: 40px; height: 6px; border-radius: 3px; background: var(--line); overflow: hidden; }
.mini i { display: block; height: 100%; border-radius: 3px; background: var(--data); }
.tscale { padding: 1px 6px; border-radius: 8px; white-space: nowrap; }
.tcards { display: flex; flex-direction: column; gap: 8px; }
.tcard { background: var(--surface); border-radius: 16px; padding: 10px 12px; font-size: 14px; }
.tcard.hl { background: var(--fill); color: var(--fill-ink); }
.tcard b { display: block; font-size: 15px; font-weight: 600; margin-bottom: 4px; }
.tkv { display: grid; grid-template-columns: auto 1fr; gap: 4px 12px; }
.tkv .meta { padding-top: 2px; }
.more { align-self: flex-start; padding: 6px 8px; }
.legend { display: flex; align-items: center; gap: 8px; padding: 0 4px; }
.legend i { flex: 1; height: 4px; border-radius: 2px; background: linear-gradient(in oklab 90deg, var(--s1), var(--s2), var(--s3), var(--s4)); }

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

.callout { position: relative; display: flex; flex-direction: column; gap: 2px; padding: 14px; border-radius: 18px; background: var(--surface); font-size: 14px; }
.corner { position: absolute; top: 14px; right: 14px; }
.callout:has(.corner) b { padding-right: 24px; }
.lead { margin-top: 2px; align-self: flex-start; }
.row { align-items: flex-start; }
.callout b { font-weight: 600; }
.callout span { color: var(--fg2); }
.callout.ok b { color: var(--ok); }
.callout.warn b { color: var(--warn); }
.callout.danger b { color: var(--danger); }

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
.metric { position: relative; display: flex; flex-direction: column; gap: 6px; padding: 18px 16px 14px; border-radius: 24px; background: var(--surface); }
.mval2 { display: flex; align-items: baseline; gap: 6px; margin-top: 2px; }
.mval2 b { font-size: 28px; line-height: 1; font-weight: 600; letter-spacing: -0.03em; font-variant-numeric: tabular-nums; }
.mval2 span { font-size: 20px; color: var(--fg2); }
.mnote { display: flex; align-items: center; gap: 8px; font-size: 14px; color: var(--fg2); }
.mnote i { width: 8px; height: 8px; border-radius: 50%; flex: none; }
.mcols { position: relative; display: grid; grid-auto-flow: column; grid-auto-columns: 1fr; gap: 8px; height: 168px; margin-top: 14px; }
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
</style>
