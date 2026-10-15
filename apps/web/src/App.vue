<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import Phone from "./components/Phone.vue";
import PageView from "./components/PageView.vue";
import { scenarios } from "./scenarios";

const scenarioIndex = ref(0);
const stepIndex = ref(0);
const playing = ref(false);
let timer: ReturnType<typeof setInterval> | undefined;

const scenario = computed(() => scenarios[scenarioIndex.value]);
const step = computed(() => scenario.value.steps[stepIndex.value]);
const tourPos = computed(() => scenario.value.tour.indexOf(stepIndex.value));

function pick(i: number) {
  stop();
  scenarioIndex.value = i;
  stepIndex.value = 0;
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
  <div class="wrap">
    <header>
      <div>
        <h1>Medra demo</h1>
        <p>
          A phone simulated in the browser. Each scenario is a scripted moment of a day, shown the
          way the real app would draw it.
        </p>
      </div>
      <button class="theme" @click="cycleTheme">Theme: {{ theme }}</button>
    </header>

    <p class="note">
      This is a simulation with sample data. The steps are written by hand and no model runs behind them.
    </p>

    <nav class="tabs" aria-label="Scenarios">
      <button
        v-for="(s, i) in scenarios"
        :key="s.id"
        :aria-selected="i === scenarioIndex"
        @click="pick(i)"
      >{{ s.title }}</button>
    </nav>

    <div class="stage">
      <Phone :time="step.time" :aurora="step.aurora ?? false">
        <PageView :page="step.page" @go="go" />
      </Phone>

      <div class="side">
        <div>
          <h2>{{ scenario.title }}</h2>
          <p>{{ scenario.summary }}</p>
        </div>

        <div>
          <div class="label">What is happening</div>
          <div class="caption">{{ step.caption }}</div>
        </div>

        <div v-if="step.why">
          <div class="label">Why the agent shows this</div>
          <div class="caption">{{ step.why }}</div>
          <ul v-if="step.trace" class="trace">
            <li v-for="line in step.trace" :key="line">{{ line }}</li>
          </ul>
        </div>

        <div class="controls">
          <button class="pill soft" :disabled="tourPos <= 0" @click="back">Back</button>
          <button class="pill" @click="toggle">{{ playing ? "Pause" : "Play" }}</button>
          <button class="pill soft" :disabled="tourPos === scenario.tour.length - 1" @click="next">Next</button>
        </div>

        <div>
          <div class="label">Steps</div>
          <div class="steps">
            <button
              v-for="(s, i) in scenario.steps"
              :key="i"
              :aria-current="i === stepIndex ? 'step' : undefined"
              @click="go(i)"
            >
              <b>{{ s.time }}</b>
              <span>{{ s.caption }}</span>
              <span v-if="!scenario.tour.includes(i)" class="alt">other path</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
