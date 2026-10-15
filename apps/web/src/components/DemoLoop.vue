<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, provide, ref } from "vue";
import type { Piece } from "@medra/contract";
import Phone from "./Phone.vue";
import PageView from "./PageView.vue";
import { scenarios } from "../scenarios";

// The demo playing by itself, as a loop: a few scenes, their buttons pressed, a dissolve between them.
const plan = [
  { id: "rain", steps: [0, 1, 2] },
  { id: "hire", steps: [0, 1, 2, 3, 4] },
  { id: "genui", steps: [0, 1, 2, 3] },
  { id: "handoff", steps: [0, 2] },
  { id: "adapts", steps: [1, 3, 4] },
];

const sceneIdx = ref(0);
const stepIdx = ref(0);
const blank = ref<"idle" | "cover" | "uncover">("idle");
const tapTo = ref<number | null>(null);
provide("tapTo", tapTo);

const scenario = computed(() => scenarios.find((s) => s.id === plan[sceneIdx.value].id)!);
const step = computed(() => scenario.value.steps[stepIdx.value]);
const focus = computed(() => {
  const has = (blocks: Piece[], type: string): boolean => blocks.some((b) => b.type === type || ("children" in b && has(b.children, type)));
  const blocks = step.value.page.blocks;
  return has(blocks, "ask") ? "bar" : has(blocks, "chat") ? "chat" : undefined;
});

let alive = true;
const wait = (ms: number) =>
  new Promise<void>((resolve) => {
    const tick = () => (document.hidden ? setTimeout(tick, 400) : setTimeout(resolve, ms));
    tick();
  });
function pressing(blocks: Piece[], to: number): boolean {
  return blocks.some(
    (b) =>
      ("to" in b && b.to === to) ||
      ("children" in b && pressing(b.children, to)) ||
      ("actions" in b && b.actions?.some((a) => a.to === to)) ||
      (b.type === "chips" && b.options.some((o) => o.to === to)),
  );
}

async function run() {
  while (alive) {
    for (let s = 0; s < plan.length && alive; s++) {
      if (s > 0) {
        blank.value = "cover";
        await wait(380);
        sceneIdx.value = s;
        stepIdx.value = plan[s].steps[0];
        blank.value = "uncover";
        await wait(480);
        blank.value = "idle";
      } else {
        sceneIdx.value = 0;
        stepIdx.value = plan[0].steps[0];
      }
      for (let i = 0; i < plan[s].steps.length && alive; i++) {
        await wait(1200 + step.value.caption.length * 14);
        const next = plan[s].steps[i + 1];
        if (next === undefined) break;
        if (pressing(step.value.page.blocks, next)) {
          tapTo.value = next;
          await wait(380);
          tapTo.value = null;
        }
        stepIdx.value = next;
      }
    }
    if (alive) {
      blank.value = "cover";
      await wait(380);
      sceneIdx.value = 0;
      stepIdx.value = plan[0].steps[0];
      blank.value = "uncover";
      await wait(480);
      blank.value = "idle";
    }
  }
}
onMounted(run);
onBeforeUnmount(() => (alive = false));
</script>

<template>
  <div class="loop" aria-label="The demo, playing by itself">
    <Phone :time="step.time" :aurora="step.aurora ?? false" :blank="blank" fast :focus="focus" :badges="step.badges">
      <PageView :page="step.page" />
    </Phone>
    <p class="cap">{{ step.caption }}</p>
  </div>
</template>

<style scoped>
.loop { display: flex; flex-direction: column; align-items: center; gap: 14px; pointer-events: none; user-select: none; }
.loop :deep(.screen) { height: 600px; min-height: 0; }
.cap { margin: 0; min-height: 42px; max-width: 340px; font-size: 14px; line-height: 1.45; color: var(--fg2); text-align: center; text-wrap: balance; }
</style>
