<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import Phone from "./components/Phone.vue";
import PageView from "./components/PageView.vue";
import { scenarios } from "./scenarios";

const scenarioIndex = ref(0);
const stepIndex = ref(0);
const playing = ref(false);
const showWhy = ref(false);
let timer: ReturnType<typeof setInterval> | undefined;

const scenario = computed(() => scenarios[scenarioIndex.value]);
const step = computed(() => scenario.value.steps[stepIndex.value]);
const tourPos = computed(() => scenario.value.tour.indexOf(stepIndex.value));
const hasWhy = computed(() => Boolean(step.value.why || step.value.trace));

function pick(i: number) {
  stop();
  scenarioIndex.value = i;
  stepIndex.value = 0;
  showWhy.value = false;
}
function go(i: number) {
  stepIndex.value = i;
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
}
function toggle() {
  if (playing.value) return stop();
  if (tourPos.value === scenario.value.tour.length - 1) go(scenario.value.tour[0]);
  playing.value = true;
}

watch(playing, (on) => {
  clearInterval(timer);
  if (on) timer = setInterval(next, 4500);
});
onBeforeUnmount(() => clearInterval(timer));

const theme = ref<"auto" | "light" | "dark">("auto");
function cycleTheme() {
  theme.value = theme.value === "auto" ? "light" : theme.value === "light" ? "dark" : "auto";
  if (theme.value === "auto") document.documentElement.removeAttribute("data-theme");
  else document.documentElement.setAttribute("data-theme", theme.value);
}
</script>

<template>
  <main>
    <nav class="tabs" aria-label="Scenarios">
      <button
        v-for="(s, i) in scenarios"
        :key="s.id"
        :aria-selected="i === scenarioIndex"
        @click="pick(i)"
      >{{ s.title }}</button>
    </nav>

    <Phone :time="step.time" :aurora="step.aurora ?? false" :badges="step.badges">
      <PageView :page="step.page" @go="go" />
    </Phone>

    <section class="under">
      <p class="caption">{{ step.caption }}</p>

      <div class="bar">
        <button class="ic" aria-label="Previous" :disabled="tourPos <= 0" @click="back">‹</button>
        <button class="ic" :aria-label="playing ? 'Pause' : 'Play'" @click="toggle">{{ playing ? "❚❚" : "▶" }}</button>
        <button class="ic" aria-label="Next" :disabled="tourPos === scenario.tour.length - 1" @click="next">›</button>
        <span class="dots">
          <button
            v-for="(s, i) in scenario.steps"
            :key="i"
            class="dot"
            :class="{ on: i === stepIndex, alt: !scenario.tour.includes(i) }"
            :aria-label="`${s.time} ${s.caption}`"
            :aria-current="i === stepIndex ? 'step' : undefined"
            @click="go(i)"
          />
        </span>
        <button v-if="hasWhy" class="why" :aria-expanded="showWhy" @click="showWhy = !showWhy">Why</button>
      </div>

      <Transition name="fold">
        <div v-if="showWhy && hasWhy" class="whybox">
          <p v-if="step.why">{{ step.why }}</p>
          <ul v-if="step.trace">
            <li v-for="line in step.trace" :key="line">{{ line }}</li>
          </ul>
        </div>
      </Transition>
    </section>

    <footer>
      <span>Simulation with sample data. No model runs behind it.</span>
      <button class="theme" aria-label="Change theme" @click="cycleTheme">{{ theme }}</button>
    </footer>
  </main>
</template>
