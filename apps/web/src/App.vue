<script setup lang="ts">
import { computed, nextTick, shallowReactive, onBeforeUnmount, onMounted, provide, reactive, ref, watch } from "vue";
import type { Component } from "vue";
import type { Piece } from "@medra/contract";
import Phone from "./components/Phone.vue";
import SheetView from "./components/SheetView.vue";
import PageView from "./components/PageView.vue";
import { ChevronDown, LayoutGrid, Moon, Sun } from "@lucide/vue";
import Catalogue from "./components/Catalogue.vue";
import Landing from "./components/Landing.vue";
import LandingBets from "./components/LandingBets.vue";
import SiteHeader from "./components/SiteHeader.vue";
// The bets landing is the main one; the earlier landing stays at ?antes.
const earlierLanding = new URLSearchParams(location.search).has("antes");
import Logo from "./components/Logo.vue";
import { scenarios } from "./scenarios";
import { icons } from "./icons";
import { morph, vt } from "./motion";

// A link opens a scenario and a step: /#rain/1
const [wantId, wantStep] = location.hash.slice(1).split("/");
const startAt = Math.max(0, scenarios.findIndex((s) => s.id === wantId));
const scenarioIndex = ref(startAt);
const stepIndex = ref(Math.min(Number(wantStep) || 0, scenarios[startAt].steps.length - 1));
const playing = ref(false);
const show = ref(false);
// The screen goes dark while the menu folds and the next scenario is swapped in, then comes back.
const blank = ref<"idle" | "cover" | "uncover">("idle");
const fast = ref(false);
const showWhy = ref(false);
// The paths off the tour are tucked behind a count, so a long scenario stays one short row of dots.
const showBranches = ref(false);
const menu = ref(false);
// Three pages share the address: the landing at the root, the demo at #demo or at a scene, and the catalogue.
// The landing's "See more" pages each have a hash of their own, and are loaded when one is opened.
type Route = "landing" | "demo" | "catalogue" | "detail";
const landingAnchors = ["#what", "#how", "#try", "#where"];
const detailFiles = import.meta.glob("./components/*Page.vue");
const detailNames: Record<string, string> = { "#modelos": "ModelsPage", "#agentes": "AgentsPage", "#software": "SoftwarePage", "#te-conoce": "KnowsPage", "#biblioteca": "LibraryPage" };
// While the old page is gone and the new one not yet in, the window jumps to the top, so no scroll is seen.
function toTop() {
  scrollTo({ top: 0, behavior: "instant" });
}
// Each page is loaded the first time it is opened and kept, so the move to it shows the page itself.
const detailPages = shallowReactive<Record<string, Component>>({});
function loadDetail(hash: string): Promise<void> {
  const file = detailFiles[`./components/${detailNames[hash]}.vue`];
  if (!file || detailPages[hash]) return Promise.resolve();
  return (file() as Promise<{ default: Component }>).then((m) => void (detailPages[hash] = m.default));
}
function routeOf(): Route {
  const h = location.hash;
  return h === "#catalogue" ? "catalogue" : detailFiles[`./components/${detailNames[h]}.vue`] ? "detail" : h === "" || h === "#" || landingAnchors.includes(h) ? "landing" : "demo";
}
const route = ref<Route>(routeOf());
const detailHash = ref(location.hash);
void loadDetail(location.hash);
// The button the show is about to press, so it can be seen being pressed.
const tapTo = ref<number | null>(null);
provide("tapTo", tapTo);
let timer: ReturnType<typeof setTimeout> | undefined;

// The menu groups the scenarios by what they show, two to a line, so it stays short as it grows.
const groupNames: [string, string[]][] = [
  ["Conversations", ["conversations", "answers", "tap", "offers"]],
  ["Talk to it", ["ask", "genui", "clarify", "handoff", "steer", "cant"]],
  ["It helps", ["rain", "deadline", "bedtime", "morning", "away"]],
  ["It makes things", ["habit", "miniapp", "makeapp", "inapp", "hire", "library"]],
  ["You decide", ["memory", "connections", "adapts"]],
];
const groups = computed(() =>
  groupNames.map(([name, ids]) => ({
    name,
    items: ids.map((id) => ({ i: scenarios.findIndex((s) => s.id === id), s: scenarios.find((s) => s.id === id)! })).filter((x) => x.i >= 0),
  })),
);
const scenario = computed(() => scenarios[scenarioIndex.value]);
const step = computed(() => scenario.value.steps[stepIndex.value]);
const branches = computed(() => scenario.value.steps.map((s, i) => ({ s, i })).filter(({ i }) => !scenario.value.tour.includes(i)));
const branchesOpen = computed(() => showBranches.value || branches.value.some(({ i }) => i === stepIndex.value));
const tourPos = computed(() => scenario.value.tour.indexOf(stepIndex.value));
function has(blocks: Piece[], type: string): boolean {
  return blocks.some((b) => b.type === type || ("children" in b && has(b.children, type)));
}
const focus = computed(() => {
  const blocks = step.value.page.blocks;
  return has(blocks, "ask") ? "bar" : has(blocks, "chat") ? "chat" : undefined;
});
const hasWhy = computed(() => Boolean(step.value.why || step.value.trace));

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));
async function switchTo(i: number) {
  // In the show the dark between scenarios is brief.
  const quick = show.value;
  fast.value = quick;
  blank.value = "cover";
  await wait(quick ? 380 : 650);
  scenarioIndex.value = i;
  stepIndex.value = 0;
  showWhy.value = false;
  await nextTick();
  blank.value = "uncover";
  await wait(quick ? 480 : 780);
  blank.value = "idle";
}
function pick(i: number) {
  menu.value = false;
  stop();
  switchTo(i);
}
function open(i: number) {
  morph(async () => {
    scenarioIndex.value = i;
    stepIndex.value = 0;
    showWhy.value = false;
    await nextTick();
    settle();
  });
}
// A new answer opens at its first line, with the person's message just above it. The thread keeps room at its
// end so a short answer can sit at the top too. A list opens at the top.
const phoneBody = () => document.querySelector<HTMLElement>(".phone .body");
function threadTop(body: HTMLElement) {
  const mine = body.querySelectorAll<HTMLElement>(".line.you");
  const last = mine[mine.length - 1];
  const top = last ? last.getBoundingClientRect().top - body.getBoundingClientRect().top + body.scrollTop : body.scrollHeight;
  return Math.max(0, top - 58);
}
function settle() {
  const body = phoneBody();
  if (!body) return;
  if (focus.value !== "chat") {
    body.style.paddingBottom = "";
    body.scrollTo({ top: 0 });
    return;
  }
  body.style.paddingBottom = `${Math.round(body.clientHeight * 0.7)}px`;
  body.scrollTo({ top: threadTop(body) });
}
// A new message first lands in view, well down the screen, and then the thread glides up to put it at the top.
function lead() {
  const body = phoneBody();
  if (!body) return;
  body.style.paddingBottom = `${Math.round(body.clientHeight * 0.7)}px`;
  body.scrollTop = Math.max(body.scrollTop, threadTop(body) - body.clientHeight * 0.55);
}
function glide() {
  const body = phoneBody();
  if (body) body.scrollTo({ top: threadTop(body), behavior: calm ? "auto" : "smooth" });
}
// A link into the middle of a conversation opens at its newest message.
onMounted(() => nextTick(settle));
// The bar at the bottom is where a message is written. In a conversation a step forward is a person typing,
// pressing send, and the message travelling up into the thread, and then the answer arrives.
const composer = reactive({ text: "", sending: false });
const sendBlock = ref<string | null>(null);
provide("sendBlock", sendBlock);
const calm = typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches;
function newTurn(i: number) {
  if (i <= stepIndex.value) return null;
  const here = new Set(step.value.page.blocks.map((b) => b.id).filter(Boolean));
  const fresh = scenario.value.steps[i].page.blocks.filter((b) => !(b.id && here.has(b.id)) && b.type === "chat" && b.messages[0]?.from === "you");
  const last = fresh[fresh.length - 1];
  return last && last.type === "chat" ? { id: last.id ?? "", text: last.messages[0].text } : null;
}
async function typeIn(text: string) {
  composer.text = "";
  await wait(260);
  for (let n = 1; n <= text.length; n++) {
    composer.text = text.slice(0, n);
    await wait(22 + (text[n - 1] === " " ? 38 : 0) + Math.random() * 26);
  }
  await wait(340);
  composer.sending = true;
  await wait(260);
}
let busy = false;
async function go(i: number, how: "typed" | "tapped" = "typed") {
  if (busy) return;
  busy = true;
  try {
    const turn = newTurn(i);
    const inChat = focus.value === "chat" && step.value.page.blocks.some((b) => b.type === "profile" && b.back !== undefined);
    if (turn && how === "typed" && inChat && !calm) await typeIn(turn.text);
    if (turn) sendBlock.value = turn.id;
    let finished: Promise<void> = Promise.resolve();
    let changed = false;
    await new Promise<void>((resolve) => {
      finished = morph(async () => {
        composer.text = "";
        composer.sending = false;
        const before = step.value.page.blocks.map((b) => b.id).join();
        stepIndex.value = i;
        await nextTick();
        changed = step.value.page.blocks.map((b) => b.id).join() !== before;
        if (changed && turn) lead();
        else if (changed) settle();
        resolve();
      });
    });
    if (turn && changed) {
      await finished;
      glide();
    }
  } finally {
    sendBlock.value = null;
    busy = false;
  }
}
function next() {
  const tour = scenario.value.tour;
  const pos = tourPos.value;
  if (pos >= 0 && pos < tour.length - 1) go(tour[pos + 1]);
  else if (pos < 0) go(tour[0]);
  else stop();
}
function back() {
  const pos = tourPos.value;
  if (pos > 0) go(scenario.value.tour[pos - 1]);
}
function stop() {
  playing.value = false;
  show.value = false;
  tapTo.value = null;
}
// The show plays every step of every scenario: the main path first, then the other paths.
function showPath() {
  const s = scenario.value;
  return [...s.tour, ...s.steps.map((_, i) => i).filter((i) => !s.tour.includes(i))];
}
function pressing(blocks: Piece[], to: number): boolean {
  return blocks.some(
    (b) => ("to" in b && b.to === to) || ("children" in b && pressing(b.children, to)) || ("actions" in b && b.actions?.some((a) => a.to === to)) || ("back" in b && b.back === to) || ("items" in b && Array.isArray(b.items) && b.items.some((x: { to?: number }) => x && x.to === to)) || ("pins" in b && b.pins.some((x) => x.to === to)) ||
      (b.type === "chips" && b.options.some((o) => o.to === to)),
  );
}
function tick() {
  if (!show.value) {
    const tour = scenario.value.tour;
    const pos = tourPos.value;
    if (pos >= 0 && pos < tour.length - 1) {
      go(tour[pos + 1]).then(schedule);
      return;
    }
    return stop();
  }
  const path = showPath();
  const pos = path.indexOf(stepIndex.value);
  if (pos < 0 || pos === path.length - 1) {
    switchTo((scenarioIndex.value + 1) % scenarios.length).then(schedule);
    return;
  }
  const target = path[pos + 1];
  if (pressing(step.value.page.blocks, target)) {
    tapTo.value = target;
    timer = setTimeout(() => {
      tapTo.value = null;
      go(target, "tapped").then(schedule);
    }, 380);
  } else {
    go(target).then(schedule);
  }
}
function schedule() {
  clearTimeout(timer);
  if (!playing.value) return;
  // A turn of a conversation takes a few seconds to arrive, so the show waits for it.
  const arriving = step.value.sheet ? 2400 : step.value.page.blocks.some((b) => b.type === "profile" && b.back !== undefined) ? 3600 : 0;
  timer = setTimeout(tick, 1000 + step.value.caption.length * 13 + arriving);
}
function startShow() {
  if (show.value) return stop();
  switchTo(0).then(() => {
    show.value = true;
    playing.value = true;
  });
}
function toggle() {
  if (playing.value) return stop();
  if (tourPos.value === scenario.value.tour.length - 1) go(scenario.value.tour[0]);
  playing.value = true;
}

watch(playing, (on) => {
  clearTimeout(timer);
  if (on) schedule();
});
watch(
  [scenarioIndex, stepIndex],
  () => {
    if (route.value === "demo" && location.hash !== "#demo") history.replaceState(null, "", `#${scenario.value.id}/${stepIndex.value}`);
  },
  { immediate: true },
);

function key(e: KeyboardEvent) {
  if (e.key === "ArrowRight") next();
  else if (e.key === "ArrowLeft") back();
  else if (e.key === " ") {
    e.preventDefault();
    toggle();
  } else if (e.key === "Escape") menu.value = false;
}
// A click anywhere outside the picker closes the menu.
function outside(e: MouseEvent) {
  if (menu.value && !(e.target as Element).closest(".picker")) menu.value = false;
}
function readHash() {
  // Moving between the landing, the demo and the catalogue dissolves from one page to the next.
  const next = routeOf();
  // A "See more" page is loaded before the change, so the transition goes to the page and not to an empty one.
  const loading = next === "detail" ? loadDetail(location.hash) : undefined;
  if (next !== route.value || (next === "detail" && location.hash !== detailHash.value))
    void Promise.resolve(loading).then(() => {
      const apply = () => {
        route.value = next;
        detailHash.value = location.hash;
      };
      // Between the landing and its pages the content fades by itself (the page transition in the template), in any
      // browser; everything else still dissolves from one page to the next.
      const pages = ["landing", "detail"];
      if (pages.includes(route.value) && pages.includes(next) && !earlierLanding) apply();
      else void morph(apply);
    });
  if (next !== "demo") stop();
  const [id, st] = location.hash.slice(1).split("/");
  const i = scenarios.findIndex((s) => s.id === id);
  if (i < 0) return;
  scenarioIndex.value = i;
  stepIndex.value = Math.min(Number(st) || 0, scenarios[i].steps.length - 1);
}
window.addEventListener("hashchange", readHash);
window.addEventListener("keydown", key);
window.addEventListener("click", outside);
onBeforeUnmount(() => {
  clearTimeout(timer);
  window.removeEventListener("keydown", key);
  window.removeEventListener("click", outside);
  window.removeEventListener("hashchange", readHash);
});

// It starts with the system's theme, and the button flips it between light and dark.
const system = matchMedia("(prefers-color-scheme: dark)");
const systemDark = ref(system.matches);
system.addEventListener("change", (e) => (systemDark.value = e.matches));
const chosen = ref<"light" | "dark" | null>(null);
const isDark = computed(() => (chosen.value ? chosen.value === "dark" : systemDark.value));
function toggleTheme() {
  chosen.value = isDark.value ? "light" : "dark";
  document.documentElement.setAttribute("data-theme", chosen.value);
}
</script>

<template>
  <Landing v-if="route === 'landing' && earlierLanding" />
  <!-- The landing and its "See more" pages share one header that stays put; only the content below it fades. -->
  <template v-else-if="route === 'landing' || route === 'detail'">
    <div class="site-head"><SiteHeader :back="route === 'detail'" /></div>
    <Transition name="page" mode="out-in" @after-leave="toTop">
      <component :is="detailPages[detailHash]" v-if="route === 'detail'" :key="detailHash" />
      <LandingBets v-else key="landing" />
    </Transition>
  </template>
  <Catalogue v-else-if="route === 'catalogue'" />
  <main v-else>
    <a class="brand" href="#" aria-label="Medra"><Logo /></a>
    <nav class="picker" aria-label="Scenarios">
      <button class="current" :aria-expanded="menu" @click="menu = !menu">
        <component :is="icons[scenario.icon]" :size="16" :stroke-width="1.75" />
        {{ scenario.title }}
        <ChevronDown class="chev" :size="14" :stroke-width="1.75" />
      </button>
      <button class="showbtn" :aria-pressed="show" @click="startShow">{{ show ? "Stop" : "Show" }}</button>
      <button class="themebtn" :aria-label="isDark ? 'Switch to the light theme' : 'Switch to the dark theme'" :title="isDark ? 'Light theme' : 'Dark theme'" @click="toggleTheme">
        <Sun v-if="isDark" :size="16" :stroke-width="1.75" />
        <Moon v-else :size="16" :stroke-width="1.75" />
      </button>
      <Transition name="fold">
        <ul v-if="menu" class="menu">
          <li v-for="g in groups" :key="g.name" class="mgroup">
            <p class="mh">{{ g.name }}</p>
            <div class="mgrid">
              <button v-for="item in g.items" :key="item.s.id" :aria-current="item.i === scenarioIndex" @click="pick(item.i)">
                <component :is="icons[item.s.icon]" :size="16" :stroke-width="1.75" />
                <b>{{ item.s.title }}</b>
              </button>
              <a v-if="g.name === 'You decide'" class="entry" href="#catalogue" @click="menu = false">
                <LayoutGrid :size="16" :stroke-width="1.75" />
                <b>Pieces</b>
              </a>
            </div>
          </li>
        </ul>
      </Transition>
    </nav>

    <Phone :time="step.time" :aurora="step.aurora ?? false" :blank="blank" :fast="fast" :focus="focus" :badges="step.badges" :composer="composer">
      <PageView :page="step.page" @go="(i: number) => go(i, 'tapped')" />
      <template #overlay>
        <Transition name="sheet" :css="!vt">
          <SheetView v-if="step.sheet" :key="stepIndex" :sheet="step.sheet" @go="(i: number) => go(i, 'tapped')" />
        </Transition>
      </template>
    </Phone>

    <section class="under">
      <p class="caption">{{ step.caption }}</p>

      <div class="bar">
        <button class="ic" aria-label="Previous" :disabled="tourPos <= 0" @click="back">‹</button>
        <button class="ic" :aria-label="playing ? 'Pause' : 'Play'" @click="toggle">{{ playing ? "❚❚" : "▶" }}</button>
        <button class="ic" aria-label="Next" :disabled="tourPos === scenario.tour.length - 1" @click="next">›</button>
        <span class="dots">
          <button
            v-for="i in scenario.tour"
            :key="i"
            class="dot"
            :class="{ on: i === stepIndex }"
            :aria-label="`${scenario.steps[i].time} ${scenario.steps[i].caption}`"
            :aria-current="i === stepIndex ? 'step' : undefined"
            @click="go(i)"
          />
          <button v-if="branches.length" class="more" :aria-expanded="branchesOpen" :aria-label="`${branches.length} more paths`" @click="showBranches = !branchesOpen">+{{ branches.length }}</button>
        </span>
        <button v-if="hasWhy" class="why" :aria-expanded="showWhy" @click="showWhy = !showWhy">Why</button>
      </div>

      <Transition name="fold">
        <span v-if="branchesOpen" class="dots branchdots">
          <button
            v-for="{ s, i } in branches"
            :key="i"
            class="dot alt"
            :class="{ on: i === stepIndex }"
            :aria-label="`${s.time} ${s.caption}`"
            :aria-current="i === stepIndex ? 'step' : undefined"
            @click="go(i)"
          />
        </span>
      </Transition>

      <Transition name="fold">
        <div v-if="showWhy && hasWhy" class="whybox">
          <p v-if="step.why">{{ step.why }}</p>
          <ul v-if="step.trace">
            <li v-for="line in step.trace" :key="line">{{ line }}</li>
          </ul>
        </div>
      </Transition>
    </section>

  </main>
</template>
