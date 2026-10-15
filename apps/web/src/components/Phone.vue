<script setup lang="ts">
import type { App } from "@medra/contract";
import AppLogo from "./AppLogo.vue";

defineProps<{ time: string; aurora: boolean; mood?: "day" | "rain" | "night"; badges?: Partial<Record<App, number>> }>();
const dock: App[] = ["whatsapp", "gmail", "maps", "calendar"];
</script>

<template>
  <div class="phone">
    <div class="screen" :class="mood ?? 'day'">
      <div v-if="mood === 'rain'" class="rainfall" aria-hidden="true" />
      <div class="aurora" :class="{ on: aurora }" aria-hidden="true"><i /><i /><i /><i /></div>
      <div class="status"><span>{{ time }}</span></div>
      <div class="body"><slot /></div>
      <div class="foot">
        <div class="tray">Ask</div>
        <div class="dock" aria-label="Your apps stay where they are">
          <span v-for="app in dock" :key="app" class="app">
            <AppLogo :app="app" class="mark" />
            <Transition name="pop"><i v-if="badges?.[app]" class="badge">{{ badges[app] }}</i></Transition>
          </span>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.phone { width: 340px; max-width: 100%; background: #07080a; border-radius: 44px; padding: 10px; }
.screen { position: relative; height: min(660px, calc(100dvh - 190px)); min-height: 500px; border-radius: 35px; overflow: hidden; background: var(--ground); isolation: isolate; display: flex; flex-direction: column; }
.aurora { position: absolute; inset: auto -20% -10% -20%; height: 60%; z-index: -1; filter: blur(46px); opacity: 0; transition: opacity 0.8s; pointer-events: none; }
.aurora.on { opacity: var(--aurora); }
.aurora i { position: absolute; width: 55%; height: 70%; border-radius: 50%; }
.aurora i:nth-child(1) { background: var(--a1); left: 0; top: 20%; animation: drift 14s ease-in-out infinite alternate; }
.aurora i:nth-child(2) { background: var(--a2); left: 30%; top: 0; animation: drift 17s ease-in-out infinite alternate-reverse; }
.aurora i:nth-child(3) { background: var(--a3); left: 55%; top: 30%; animation: drift 19s ease-in-out infinite alternate; }
.aurora i:nth-child(4) { background: var(--a4); left: 15%; top: 45%; animation: drift 21s ease-in-out infinite alternate-reverse; }
@keyframes drift { to { transform: translate(14%, -12%) scale(1.15); } }
.screen { transition: background 0.8s; }
.screen.rain {
  --surface: rgba(255, 255, 255, 0.58); --raised: rgba(255, 255, 255, 0.85); --fg2: #3d4a5e; --muted: #67758a;
  background: linear-gradient(180deg, #b9d3f0 0%, #d6e5f5 45%, #e9eff6 100%);
}
.screen.night {
  --ground: #11152c; --surface: rgba(255, 255, 255, 0.07); --raised: rgba(255, 255, 255, 0.13); --line: rgba(255, 255, 255, 0.08);
  --fg: #eef0ff; --fg2: #b7bcdb; --muted: #838aaf;
  color: var(--fg);
  background: linear-gradient(180deg, #1a2050 0%, #11152c 60%, #0c0f22 100%);
}
.rainfall {
  position: absolute; inset: 0; z-index: -1; pointer-events: none; opacity: 0.35;
  background: repeating-linear-gradient(104deg, transparent 0 18px, rgba(70, 110, 170, 0.35) 18px 19px, transparent 19px 41px);
  background-size: 120px 200px; animation: fall 1.1s linear infinite;
  mask-image: linear-gradient(180deg, #000, transparent 85%); -webkit-mask-image: linear-gradient(180deg, #000, transparent 85%);
}
@keyframes fall { to { background-position: -30px 200px; } }
.status { display: flex; justify-content: center; padding: 14px 24px 0; font: 500 12px var(--mono); }
.body { flex: 1; min-height: 0; padding: 14px 18px 8px; overflow-y: auto; scrollbar-width: none; }
.body::-webkit-scrollbar { display: none; }
.foot { padding: 6px 18px 16px; display: flex; flex-direction: column; gap: 10px; }
.tray { background: var(--surface); border-radius: 26px; padding: 12px 16px; font-size: 14px; color: var(--muted); }
.dock { display: flex; justify-content: space-between; padding: 0 6px; }
.app { position: relative; width: 52px; height: 52px; border-radius: 15px; background: var(--surface); display: grid; place-items: center; }
.mark { width: 22px !important; height: 22px !important; color: var(--fg2) !important; }
.badge { position: absolute; top: -4px; right: -4px; min-width: 18px; height: 18px; padding: 0 5px; border-radius: 9px; background: var(--danger); color: #fff; font: 500 11px/18px var(--font); font-style: normal; text-align: center; }
.pop-enter-active { transition: transform 0.4s var(--ease), opacity 0.3s; }
.pop-enter-from { transform: scale(0.4); opacity: 0; }
.pop-leave-active { transition: opacity 0.2s; }
.pop-leave-to { opacity: 0; }
</style>
