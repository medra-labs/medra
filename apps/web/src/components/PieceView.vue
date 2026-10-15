<script setup lang="ts">
import type { Piece } from "@medra/contract";
import AppLogo from "./AppLogo.vue";

defineOptions({ name: "PieceView" });
defineProps<{ piece: Piece }>();
const emit = defineEmits<{ go: [step: number] }>();
</script>

<template>
  <h2 v-if="piece.type === 'heading'" class="heading" :class="{ big: (piece.level ?? 1) === 1 }">{{ piece.text }}</h2>

  <p v-else-if="piece.type === 'text'" class="text" :class="{ muted: piece.muted }">{{ piece.text }}</p>

  <div v-else-if="piece.type === 'stat'" class="stat">
    <span class="meta">{{ piece.label }}</span>
    <b>{{ piece.value }}</b>
    <span v-if="piece.note" class="meta">{{ piece.note }}</span>
  </div>

  <span v-else-if="piece.type === 'badge'" class="badge" :class="piece.tone ?? 'neutral'">{{ piece.text }}</span>

  <button
    v-else-if="piece.type === 'button'"
    class="btn"
    :class="piece.kind ?? 'solid'"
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
    :class="[piece.tone ?? 'neutral', { tappable: piece.to !== undefined }]"
    @click="piece.to !== undefined && emit('go', piece.to)"
  >
    <AppLogo v-if="piece.app" :app="piece.app" class="lead" />
    <span class="rtext">
      <span class="rtitle">{{ piece.title }}</span>
      <span v-if="piece.text" class="meta">{{ piece.text }}</span>
    </span>
    <span v-if="piece.meta" class="meta rmeta">{{ piece.meta }}</span>
  </component>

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
    <div v-for="(m, i) in piece.messages" :key="i" class="msg" :class="[m.from, { draft: m.draft }]">
      <span v-if="m.name" class="who">{{ m.name }}</span>
      <span>{{ m.text }}</span>
      <span v-if="m.time || m.draft" class="stamp">{{ m.draft ? "Draft, not sent" : m.time }}</span>
    </div>
  </div>

  <div v-else-if="piece.type === 'profile'" class="profile">
    <span class="avatar" aria-hidden="true">{{ piece.name.charAt(0) }}</span>
    <span class="rtext">
      <span class="rtitle">{{ piece.name }}</span>
      <span class="meta">{{ piece.role }}</span>
      <span v-if="piece.text" class="ptext">{{ piece.text }}</span>
      <span v-if="piece.tags" class="tags"><i v-for="tag in piece.tags" :key="tag">{{ tag }}</i></span>
    </span>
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

  <section v-else-if="piece.type === 'card'" class="card">
    <h3 v-if="piece.title || piece.app"><AppLogo v-if="piece.app" :app="piece.app" />{{ piece.title }}</h3>
    <PieceView v-for="(child, i) in piece.children" :key="child.id ?? i" :piece="child" @go="emit('go', $event)" />
  </section>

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

.badge { align-self: flex-start; font-size: 12px; padding: 2px 10px; border-radius: 999px; background: var(--surface); color: var(--fg2); }
.badge.ok, .badge.local { color: var(--ok); }
.badge.remote { color: var(--remote); }
.badge.warn { color: var(--warn); }
.badge.danger { color: var(--danger); }

.btn { padding: 9px 16px; border-radius: 999px; font-size: 14px; font-weight: 500; transition: transform 0.2s var(--ease), opacity 0.2s; align-self: flex-start; }
.btn.solid { background: var(--fg); color: var(--ground); }
.btn.soft { background: var(--raised); color: var(--fg); }
.btn:disabled { opacity: 0.45; cursor: default; }
.btn:not(:disabled):active { transform: scale(0.97); }

.progress { display: flex; flex-direction: column; gap: 6px; }
.track { height: 4px; border-radius: 2px; background: var(--raised); overflow: hidden; }
.track i { display: block; height: 100%; background: var(--fg); border-radius: 2px; transition: width 0.6s var(--ease); }

.row { display: flex; justify-content: space-between; align-items: baseline; gap: 12px; padding: 8px 0; text-align: left; width: 100%; }
.row.tappable { cursor: pointer; border-radius: 12px; }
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
.option.on { background: var(--fg); color: var(--ground); font-weight: 500; }

.chat { display: flex; flex-direction: column; gap: 8px; }
.msg { max-width: 86%; font-size: 14px; line-height: 1.4; padding: 8px 12px 6px; border-radius: 18px; display: flex; flex-direction: column; gap: 2px; }
.msg.other { align-self: flex-start; background: var(--raised); border-bottom-left-radius: 6px; }
.msg.you { align-self: flex-end; background: var(--fg); color: var(--ground); border-bottom-right-radius: 6px; }
.msg.draft { background: none; color: var(--fg); box-shadow: inset 0 0 0 1.5px var(--muted); }
.who { font-size: 12px; font-weight: 600; color: var(--fg2); }
.stamp { align-self: flex-end; font-size: 11px; opacity: 0.6; font-variant-numeric: tabular-nums; }

.profile { display: flex; gap: 12px; align-items: flex-start; padding: 4px 0; }
.avatar { width: 36px; height: 36px; flex: none; border-radius: 50%; background: var(--raised); display: grid; place-items: center; font-size: 14px; font-weight: 600; color: var(--fg2); }
.ptext { font-size: 14px; line-height: 1.4; color: var(--fg2); margin-top: 4px; }
.tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.tags i { font-style: normal; font-size: 12px; padding: 2px 10px; border-radius: 999px; background: var(--raised); color: var(--fg2); }
.route { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 4px; }
.route li { display: flex; align-items: center; gap: 12px; padding: 6px 0; }
.dot { width: 8px; height: 8px; border-radius: 50%; flex: none; }
.dot.local { background: var(--local); }
.dot.remote { background: var(--remote); }

.card { background: var(--surface); border-radius: 18px; padding: 14px; display: flex; flex-direction: column; gap: 4px; }
.card h3 { margin: 0 0 4px; font-size: 14px; font-weight: 600; color: var(--fg2); display: flex; align-items: center; gap: 8px; }
.card > .btn { margin-top: 6px; }
.group { display: flex; gap: 8px; margin-top: 6px; }
.group.column { flex-direction: column; align-items: flex-start; }
.group.row { flex-direction: row; flex-wrap: wrap; }
</style>
