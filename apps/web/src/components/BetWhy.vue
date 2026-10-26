<script setup lang="ts">
import { computed } from "vue";
import { Bell, BookOpen, Activity, Wallet } from "@lucide/vue";
import { lang } from "../i18n";
import { vReveal } from "../motion";
import { betLabels, betStories, type BetKey } from "../bets";

// A bet's why, the same on each bet's page: at the top a drawing of how it is today beside one of what we bet on, each
// with its line. The drawings are still: the page's own part moves.
const props = defineProps<{ bet: BetKey }>();
const story = computed(() => betStories[lang.value][props.bet]);
const labels = computed(() => betLabels[lang.value]);
const words = computed(() =>
  lang.value === "es"
    ? { ready: "Listos", ask: "Una app para beber agua", water: "Agua", leave: "Sal en 15 min" }
    : { ready: "Ready", ask: "An app to drink more water", water: "Water", leave: "Leave in 15 min" },
);
</script>

<template>
  <section class="bet-why">
    <figure v-reveal="1" class="side now">
      <div class="art" aria-hidden="true">
        <!-- Today: a computer, set up by hand. -->
        <div v-if="bet !== 'knows'" class="laptop">
          <div class="lid">
            <template v-if="bet === 'agents'">
              <code><b>$</b> pip install agent-kit</code>
              <code><b>$</b> nano config.yaml</code>
              <code><b>$</b> export API_KEY=…</code>
              <code class="dim"><b>$</b> agent run --memory</code>
            </template>
            <template v-else>
              <i class="code" style="--w: 60%" /><i class="code k" style="--w: 42%; --x: 12%" /><i class="code" style="--w: 70%; --x: 12%" />
              <i class="code s" style="--w: 36%; --x: 24%" /><i class="code" style="--w: 54%; --x: 12%" /><i class="code k" style="--w: 30%" />
            </template>
          </div>
          <div class="base" />
        </div>
        <!-- Today, for knowing you: a feed that goes on. -->
        <div v-else class="phone feed">
          <i v-for="k in 4" :key="k" class="post" />
        </div>
      </div>
      <figcaption><b>{{ labels.now }}</b>{{ story.now }}</figcaption>
    </figure>

    <figure v-reveal="2" class="side ours">
      <div class="art" aria-hidden="true">
        <div class="phone">
          <template v-if="bet === 'agents'">
            <span v-for="(icon, k) in [BookOpen, Activity, Wallet]" :key="k" class="agent"><component :is="icon" :size="18" :stroke-width="2" /></span>
            <span class="pill">{{ words.ready }}</span>
          </template>
          <template v-else-if="bet === 'software'">
            <span class="bubble">{{ words.ask }}</span>
            <span class="app"><b>{{ words.water }}</b><span class="glasses"><i v-for="k in 6" :key="k" :class="{ on: k < 5 }" /></span></span>
          </template>
          <template v-else>
            <span class="seal" />
            <span class="notice"><Bell :size="14" :stroke-width="2" />{{ words.leave }}</span>
          </template>
        </div>
      </div>
      <figcaption><b>{{ labels.bet }}</b>{{ story.bet }}</figcaption>
    </figure>
  </section>

</template>

<style scoped>
.bet-why { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; padding: 8px 0 64px; }
.side { margin: 0; border-radius: 28px; background: var(--surface); overflow: hidden; display: flex; flex-direction: column; }
.ours { background: color-mix(in srgb, var(--logo-a) 8%, var(--surface)); }
.art { position: relative; height: 240px; display: grid; place-items: center; }
figcaption { padding: 0 24px 24px; font-size: 17px; line-height: 1.5; color: var(--fg); }
figcaption b { display: block; margin-bottom: 4px; font-size: 14px; font-weight: 600; color: var(--fg2); }

/* The computer */
.laptop { width: 260px; }
.lid { height: 150px; border-radius: 12px 12px 4px 4px; border: 6px solid color-mix(in srgb, var(--fg) 82%, transparent); background: #16181c; padding: 14px; box-sizing: border-box; display: flex; flex-direction: column; gap: 8px; overflow: hidden; }
.lid code { font: 500 11px/1.2 ui-monospace, SFMono-Regular, Menlo, monospace; color: #d6d9de; white-space: nowrap; }
.lid code b { color: #8f96a3; font-weight: 500; }
.lid code.dim { opacity: 0.45; }
.code { display: block; height: 7px; width: var(--w); margin-left: var(--x, 0); border-radius: 4px; background: #5b616c; }
.code.k { background: #8b74f0; }
.code.s { background: #4f9e78; }
.base { height: 10px; margin: 0 -18px; border-radius: 0 0 10px 10px; background: color-mix(in srgb, var(--fg) 70%, transparent); }

/* The phone */
.phone { width: 126px; height: 196px; border-radius: 26px; border: 3px solid color-mix(in srgb, var(--fg) 22%, transparent); background: var(--surface); box-sizing: border-box; padding: 16px 12px; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; }
.agent { width: 40px; height: 40px; border-radius: 50%; display: grid; place-items: center; background: var(--logo-a); color: #fff; }
.pill { margin-top: 2px; padding: 4px 10px; border-radius: 999px; background: var(--fg); color: var(--surface); font-size: 11px; font-weight: 600; }
.bubble { align-self: flex-end; max-width: 92px; padding: 7px 9px; border-radius: 12px 12px 4px 12px; background: var(--logo-a); color: #fff; font-size: 10.5px; line-height: 1.3; }
.app { width: 100%; padding: 9px; border-radius: 12px; background: var(--ground); box-sizing: border-box; display: flex; flex-direction: column; gap: 6px; font-size: 11px; }
.glasses { display: flex; gap: 3px; }
.glasses i { flex: 1; height: 16px; border-radius: 3px; background: color-mix(in srgb, var(--fg) 12%, transparent); }
.glasses i.on { background: var(--logo-b); }
.feed { justify-content: flex-start; gap: 8px; overflow: hidden; }
.post { width: 100%; height: 52px; flex: none; border-radius: 10px; background: color-mix(in srgb, var(--fg) 12%, transparent); }
.post:nth-child(2) { height: 70px; }
.seal { position: relative; width: 26px; height: 26px; border-radius: 50%; background: var(--logo-a); }
.seal::after { content: ""; position: absolute; right: -4px; bottom: -4px; width: 12px; height: 12px; border-radius: 50%; background: var(--logo-b); box-shadow: 0 0 0 2px var(--surface); }
.notice { display: flex; align-items: center; gap: 5px; padding: 7px 10px; border-radius: 999px; background: var(--fg); color: var(--surface); font-size: 11px; font-weight: 600; white-space: nowrap; }

.reveal { opacity: 0; transform: translateY(20px); transition: opacity 0.7s ease, transform 0.9s cubic-bezier(0.2, 0.9, 0.3, 1.15); transition-delay: calc(var(--order, 0) * 90ms); }
.reveal.shown { opacity: 1; transform: none; }
@media (max-width: 760px) { .bet-why { grid-template-columns: 1fr; } .art { height: 220px; } }
@media (prefers-reduced-motion: reduce) { .reveal { opacity: 1; transform: none; transition: none; } }
</style>
