<script setup lang="ts">
import { computed } from "vue";

// A drawn miniature of what a library entry looks like on the phone. The shapes are generic (no real names or data), so the
// tile says "this is the kind of thing" without pretending to be somebody's screen.
const props = defineProps<{ id: string; fits: string[] }>();

const byId: Record<string, string> = {
  counter: "week", checklist: "rows", countdown: "big", hydration: "fill", weather: "sun", meditation: "ring",
  mood: "face", tracker: "line", workout: "bars", workouts: "bars", sleep: "moon", correlations: "dots", home: "tiles",
  code: "code", canvas: "canvas", live: "live", filled: "rows", "alarm-clock": "alarm",
};
const kind = computed(() => byId[props.id] ?? "rows");
</script>

<template>
  <svg viewBox="0 0 160 120" class="pv" aria-hidden="true">
    <g v-if="kind === 'week'">
      <text x="80" y="54" text-anchor="middle" class="big">12</text>
      <g v-for="i in 7" :key="i"><circle :cx="26 + (i - 1) * 18" cy="84" r="6" :class="i < 6 ? 'on' : 'off'" /></g>
    </g>
    <g v-else-if="kind === 'rows'">
      <g v-for="i in 4" :key="i">
        <circle cx="30" :cy="26 + (i - 1) * 24" r="7" :class="i < 3 ? 'on' : 'off'" />
        <rect x="46" :y="22 + (i - 1) * 24" :width="[84, 66, 76, 50][i - 1]" height="8" rx="4" class="line" />
      </g>
    </g>
    <g v-else-if="kind === 'big'">
      <text x="80" y="70" text-anchor="middle" class="huge">24</text>
      <rect x="40" y="88" width="80" height="6" rx="3" class="off" /><rect x="40" y="88" width="52" height="6" rx="3" class="on" />
    </g>
    <g v-else-if="kind === 'fill'">
      <path d="M80 18 C58 46 52 58 52 72 a28 28 0 0 0 56 0 C108 58 102 46 80 18Z" class="off" />
      <clipPath id="dr"><path d="M80 18 C58 46 52 58 52 72 a28 28 0 0 0 56 0 C108 58 102 46 80 18Z" /></clipPath>
      <rect x="40" y="68" width="80" height="50" class="on" clip-path="url(#dr)" />
    </g>
    <g v-else-if="kind === 'sun'">
      <circle cx="56" cy="46" r="18" class="on" />
      <text x="116" y="58" text-anchor="middle" class="mid">21°</text>
      <g v-for="i in 5" :key="i"><rect :x="28 + (i - 1) * 24" :y="104 - [12, 20, 16, 26, 18][i - 1]" width="14" :height="[12, 20, 16, 26, 18][i - 1]" rx="4" class="off" /></g>
    </g>
    <g v-else-if="kind === 'ring'">
      <circle cx="80" cy="60" r="34" class="ring off" /><circle cx="80" cy="60" r="34" class="ring on" stroke-dasharray="150 214" transform="rotate(-90 80 60)" />
      <circle cx="80" cy="60" r="12" class="on soft" />
    </g>
    <g v-else-if="kind === 'face'">
      <circle cx="80" cy="60" r="36" class="on" />
      <circle cx="68" cy="52" r="4" class="dark" /><circle cx="92" cy="52" r="4" class="dark" />
      <path d="M64 72 Q80 88 96 72" class="stroke" />
    </g>
    <g v-else-if="kind === 'line'">
      <path d="M16 90 L44 66 L68 76 L96 40 L124 52 L148 28" class="stroke on" />
      <circle cx="148" cy="28" r="5" class="on" />
    </g>
    <g v-else-if="kind === 'bars'">
      <g v-for="i in 6" :key="i"><rect :x="18 + (i - 1) * 22" :y="104 - [30, 52, 40, 72, 48, 62][i - 1]" width="14" :height="[30, 52, 40, 72, 48, 62][i - 1]" rx="5" :class="i === 4 ? 'on' : 'off'" /></g>
    </g>
    <g v-else-if="kind === 'moon'">
      <path d="M96 30 a34 34 0 1 0 22 54 a28 28 0 0 1 -22 -54Z" class="on" />
      <circle cx="40" cy="36" r="3" class="off" /><circle cx="54" cy="94" r="2.5" class="off" /><circle cx="126" cy="38" r="2.5" class="off" />
    </g>
    <g v-else-if="kind === 'dots'">
      <g v-for="(p, i) in [[28,90],[44,76],[58,80],[72,62],[88,58],[100,44],[116,48],[132,30]]" :key="i"><circle :cx="p[0]" :cy="p[1]" r="6" :class="i % 3 === 0 ? 'on' : 'off'" /></g>
    </g>
    <g v-else-if="kind === 'tiles'">
      <rect x="22" y="22" width="52" height="34" rx="10" class="on" /><rect x="84" y="22" width="52" height="34" rx="10" class="off" />
      <rect x="22" y="64" width="52" height="34" rx="10" class="off" /><rect x="84" y="64" width="52" height="34" rx="10" class="on soft" />
    </g>
    <g v-else-if="kind === 'code'">
      <path d="M58 40 L38 60 L58 80" class="stroke on" /><path d="M102 40 L122 60 L102 80" class="stroke on" /><path d="M88 34 L72 86" class="stroke off" />
    </g>
    <g v-else-if="kind === 'canvas'">
      <rect x="26" y="24" width="64" height="44" rx="10" class="on" /><rect x="98" y="40" width="36" height="52" rx="10" class="off" />
      <rect x="26" y="76" width="64" height="16" rx="8" class="off" />
    </g>
    <g v-else-if="kind === 'live'">
      <path d="M80 22 L88 50 L116 58 L88 66 L80 94 L72 66 L44 58 L72 50Z" class="on" />
      <circle cx="124" cy="30" r="4" class="off" /><circle cx="36" cy="88" r="3" class="off" />
    </g>
    <g v-else-if="kind === 'alarm'">
      <circle cx="80" cy="64" r="34" class="off" /><path d="M80 44 V64 L94 72" class="stroke on" />
      <circle cx="52" cy="28" r="8" class="on" /><circle cx="108" cy="28" r="8" class="on" />
    </g>
  </svg>
</template>

<style scoped>
.pv { width: 100%; height: 100%; }
.on { fill: var(--pv, var(--logo-a)); }
.off { fill: color-mix(in srgb, var(--pv, var(--logo-a)) 22%, transparent); }
.soft { opacity: 0.55; }
.line { fill: color-mix(in srgb, var(--fg) 16%, transparent); }
.dark { fill: color-mix(in srgb, var(--bg) 88%, black); }
.ring { fill: none; stroke-width: 12; stroke-linecap: round; }
.ring.on { stroke: var(--pv, var(--logo-a)); }
.ring.off { stroke: color-mix(in srgb, var(--pv, var(--logo-a)) 22%, transparent); }
.stroke { fill: none; stroke: color-mix(in srgb, var(--bg) 88%, black); stroke-width: 5; stroke-linecap: round; stroke-linejoin: round; }
.stroke.on { stroke: var(--pv, var(--logo-a)); }
.stroke.off { stroke: color-mix(in srgb, var(--pv, var(--logo-a)) 40%, transparent); }
.big { font: 700 40px/1 system-ui, sans-serif; fill: var(--fg); }
.huge { font: 700 56px/1 system-ui, sans-serif; fill: var(--fg); letter-spacing: -0.04em; }
.mid { font: 700 26px/1 system-ui, sans-serif; fill: var(--fg); }
</style>
