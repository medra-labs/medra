<script setup lang="ts">
import { nextTick, ref, watch } from "vue";
import { ArrowUp } from "@lucide/vue";
import type { App } from "@medra/contract";
import AppLogo from "./AppLogo.vue";
import { vt } from "../motion";

const props = defineProps<{ time: string; aurora: boolean; blank?: "idle" | "cover" | "uncover"; fast?: boolean; focus?: "bar" | "chat"; badges?: Partial<Record<App, number>>; composer?: { text: string; sending: boolean } }>();
// What is being written shows its end, as a field does.
const ctext = ref<HTMLElement | null>(null);
watch(() => props.composer?.text, () => nextTick(() => ctext.value && (ctext.value.scrollLeft = ctext.value.scrollWidth)));
// While you talk to it the apps step aside. A tap on the bottom edge brings them back, another sends them away.
const apps = ref(false);
watch(() => props.focus, () => (apps.value = false));
const dock: App[] = ["whatsapp", "gmail", "maps", "calendar"];
</script>

<template>
  <div class="phone">
    <div class="screen">
      <div class="aurora" :class="{ on: aurora }" aria-hidden="true"><i /><i /><i /><i /></div>
      <div class="status"><span>{{ time }}</span></div>
      <div class="body"><slot /></div>
      <slot name="overlay" />
      <div class="blank" :class="[blank, { fast }]" aria-hidden="true" />
      <div class="foot" :class="[focus, { apps }]">
        <div class="tray" :class="{ typing: composer?.text }" :style="vt && focus !== 'bar' ? { viewTransitionName: 'bar' } : undefined">
          <template v-if="composer?.text">
            <span ref="ctext" class="ctext" :style="vt && composer.sending ? { viewTransitionName: 'sendmsg' } : undefined">{{ composer.text }}<i v-if="!composer.sending" class="caret" /></span>
            <span class="csend" :class="{ press: composer.sending }"><ArrowUp :size="16" :stroke-width="2" /></span>
          </template>
          <template v-else>Ask</template>
        </div>
        <div class="dock" aria-label="Your apps stay where they are">
          <span v-for="(app, i) in dock" :key="app" class="app" :style="{ '--i': i }">
            <AppLogo :app="app" class="mark" />
            <Transition name="pop"><i v-if="badges?.[app]" class="badge">{{ badges[app] }}</i></Transition>
          </span>
        </div>
        <button v-if="focus" class="handle" :aria-label="apps ? 'Hide apps' : 'Show apps'" :aria-expanded="apps" @click="apps = !apps"><i /></button>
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
/* The classic video fade: the screen dissolves to black, and the next one dissolves in. */
.blank { position: absolute; inset: 0; z-index: 8; background: #000; pointer-events: none; opacity: 0; visibility: hidden; }
.blank.cover { visibility: visible; animation: fade-in 0.6s ease-in-out both; }
.blank.uncover { visibility: visible; animation: fade-out 0.75s ease-in-out both; }
.blank.fast.cover { animation-duration: 0.35s; }
.blank.fast.uncover { animation-duration: 0.45s; }
@keyframes fade-in { from { opacity: 0; } to { opacity: 1; } }
@keyframes fade-out { from { opacity: 1; } to { opacity: 0; } }
.status { display: flex; justify-content: center; padding: 14px 24px 0; font: 500 12px var(--mono); }
.body { flex: 1; min-height: 0; padding: 14px 18px 8px; overflow-y: auto; scrollbar-width: none; }
.body::-webkit-scrollbar { display: none; }
.foot { padding: 6px 18px 20px; display: flex; flex-direction: column; gap: 10px; }
/* The bar and the apps fold away while you talk to it, and the apps come back with a tap on the handle. */
.foot { position: relative; transition: gap 0.5s var(--ease), padding 0.5s var(--ease); }
.tray, .dock { max-height: 80px; transition: max-height 0.55s var(--ease), opacity 0.4s, margin 0.55s var(--ease); }
.foot.bar { gap: 0; }
.foot.bar .tray { max-height: 0; opacity: 0; padding-block: 0; overflow: hidden; }
.foot.bar:not(.apps) .dock, .foot.chat:not(.apps) .dock { max-height: 0; opacity: 0; overflow: hidden; }
.tray.typing { display: flex; align-items: center; gap: 10px; padding: 6px 6px 6px 16px; color: var(--fg); }
.ctext { flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; }
.caret { display: inline-block; width: 1.5px; height: 14px; background: var(--fg); margin-left: 2px; vertical-align: -2px; animation: blink 1s steps(1) infinite; }
@keyframes blink { 50% { opacity: 0; } }
.csend { flex: none; width: 32px; height: 32px; border-radius: 50%; display: grid; place-items: center; background: var(--fill); color: var(--fill-ink); transition: transform 0.2s var(--ease), opacity 0.3s; }
.csend.press { transform: scale(0.88); }
.tray { background: var(--surface); border-radius: 26px; padding: 12px 16px; font-size: 14px; color: var(--muted); }
.dock { display: flex; justify-content: space-between; padding: 0 6px; }
.app { position: relative; width: 52px; height: 52px; border-radius: 15px; background: var(--surface); display: grid; place-items: center; transition: transform 0.5s var(--ease), opacity 0.35s; transition-delay: calc(var(--i) * 45ms); }
.foot.bar:not(.apps) .app, .foot.chat:not(.apps) .app { opacity: 0; transform: translateY(14px) scale(0.9); transition-delay: 0ms; }
.handle { position: absolute; left: 50%; bottom: 3px; transform: translateX(-50%); width: 120px; height: 18px; display: grid; place-items: center; }
.handle i { width: 36px; height: 4px; border-radius: 2px; background: var(--muted); opacity: 0.45; transition: opacity 0.3s, width 0.4s var(--ease); }
.handle:hover i { opacity: 0.8; width: 44px; }
.mark { width: 22px !important; height: 22px !important; color: var(--fg2) !important; }
.badge { position: absolute; top: -4px; right: -4px; min-width: 18px; height: 18px; padding: 0 5px; border-radius: 9px; background: var(--danger); color: #fff; font: 500 11px/18px var(--font); font-style: normal; text-align: center; }
.pop-enter-active { transition: transform 0.4s var(--ease), opacity 0.3s; }
.pop-enter-from { transform: scale(0.4); opacity: 0; }
.pop-leave-active { transition: opacity 0.2s; }
.pop-leave-to { opacity: 0; }
</style>
