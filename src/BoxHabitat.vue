<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import AnimatedSprite from './AnimatedSprite.vue'
import type { Partner } from './game'

const props = defineProps<{ entries: Partner[]; selected: number | null }>()
const emit = defineEmits<{ select: [index: number]; drop: [index: number, slot: number] }>()
const field = ref<HTMLElement>()
const name = (p: Partner) => p.egg ? 'Ovo misterioso' : p.partner
const sheet = (p: Partner) => `${import.meta.env.BASE_URL}assets/sprites/${p.templateId}/${p.egg ? 'egg' : p.characterIndex}.png`
// Reserve each destination before walking so another partner cannot enter it.
const cells = ref([5, 10, 3, 12, 0, 7, 9, 14, 2].slice(0, props.entries.length))
const facingRight = ref(cells.value.map(cell => cell % 4 < 2))
const drag = ref<{ id: number; index: number; x: number; y: number; startX: number; startY: number; moving: boolean }>()
const motion = window.matchMedia('(prefers-reduced-motion: reduce)')
let timer: ReturnType<typeof setInterval>
onMounted(() => {
  timer = setInterval(() => {
    if (document.hidden || drag.value || motion.matches) return
    const walkers = cells.value.map((_, i) => i).filter(i => !props.entries[i].egg && props.selected !== i)
    if (!walkers.length) return
    const i = walkers[Math.floor(Math.random() * walkers.length)]
    const from = cells.value[i]
    const free = [from - 4, from + 4, from - 1, from + 1].filter(to =>
      to >= 0 && to < 16 && Math.abs(to % 4 - from % 4) <= 1 && !cells.value.includes(to))
    if (!free.length) return
    const to = free[Math.floor(Math.random() * free.length)]
    if (to % 4 !== from % 4) facingRight.value[i] = to > from
    cells.value[i] = to
  }, 1300)
})
onUnmounted(() => clearInterval(timer))

function position(i: number) {
  const d = drag.value
  if (d?.index === i && d.moving) return { left: d.x + 'px', top: d.y + 'px', zIndex: 10 }
  const cell = cells.value[i]
  return { left: 17 + 22 * (cell % 4) + '%', top: 18 + 21 * Math.floor(cell / 4) + '%' }
}
function grab(event: PointerEvent, index: number) {
  if (event.button !== 0 || drag.value) return
  const el = event.currentTarget as HTMLElement
  el.setPointerCapture(event.pointerId)
  drag.value = { id: event.pointerId, index, startX: event.clientX, startY: event.clientY, x: 0, y: 0, moving: false }
  emit('select', index)
}
function follow(event: PointerEvent) {
  const d = drag.value
  if (!d || d.id !== event.pointerId || !field.value) return
  if (!d.moving && Math.hypot(event.clientX - d.startX, event.clientY - d.startY) < 6) return
  const rect = field.value.getBoundingClientRect()
  d.moving = true
  d.x = event.clientX - rect.left
  d.y = event.clientY - rect.top
}
function release(event: PointerEvent) {
  const d = drag.value
  if (!d || d.id !== event.pointerId) return
  drag.value = undefined
  if (!d.moving || !field.value) return
  const slot = document.elementFromPoint(event.clientX, event.clientY)?.closest<HTMLElement>('[data-team-slot]')
  if (slot) return emit('drop', d.index, Number(slot.dataset.teamSlot))
  const { width, height } = field.value.getBoundingClientRect()
  if (d.x < 0 || d.x > width || d.y < 0 || d.y > height) return
  const clamp = (v: number) => Math.max(0, Math.min(3, Math.round(v)))
  const cell = clamp((d.x * 100 / width - 17) / 22) + 4 * clamp((d.y * 100 / height - 18) / 21)
  const other = cells.value.indexOf(cell)
  if (other >= 0) cells.value[other] = cells.value[d.index]
  cells.value[d.index] = cell
}
</script>

<template>
  <div ref="field" class="habitat" role="group" aria-label="Campo dos parceiros">
    <button v-for="(entry, i) in entries" :key="i" type="button" :style="position(i)"
      :aria-pressed="selected === i" :class="{ held: drag?.index === i && drag.moving }"
      @pointerdown="grab($event, i)" @pointermove="follow" @pointerup="release"
      @pointercancel="drag = undefined" @click="emit('select', i)">
      <span v-if="entry.templateId && (entry.egg || entry.characterIndex !== null)" aria-hidden="true"
        class="actor" :class="{ flip: !entry.egg && facingRight[i], egg: entry.egg }">
        <AnimatedSprite :sheet="sheet(entry)" :label="name(entry)" :interval="380"
          :frame-width="entry.egg ? 32 : 64" :frame-height="entry.egg ? 40 : 56" :frame-count="entry.egg ? 8 : 12" />
      </span>
      <span class="label" :class="{ visible: !entry.templateId || (!entry.egg && entry.characterIndex === null) }">{{ name(entry) }}</span>
    </button>
    <p v-if="!entries.length">Arquive um parceiro ou ovo para trazê-lo ao campo.</p>
  </div>
</template>

<style scoped>
.habitat { position: relative; width: min(100%, 45dvh); aspect-ratio: 1; margin: auto; border-radius: 12px; background: #8fd846 url('/assets/habitat.png') center/cover; image-rendering: pixelated; }
button { position: absolute; transform: translate(-50%, -50%); width: 22%; height: 21%; min-width: 40px; min-height: 40px; border: none; padding: 0; background: transparent; display: grid; place-items: center; touch-action: none; user-select: none; cursor: grab; -webkit-tap-highlight-color: transparent; }
.habitat button:active { transform: translate(-50%, -50%); }
.habitat button:not(.held) { transition: left 1.05s linear, top 1.05s linear; }
.actor { height: 93%; display: grid; place-items: center; pointer-events: none; filter: drop-shadow(0 3px 1px #21461766); }
.flip { transform: scaleX(-1); }
.egg { height: 65%; }
button[aria-pressed=true], button:focus-visible { outline: 2px solid #fff; border-radius: 35%; box-shadow: 0 0 0 4px #165763; background: #ffffee52; }
.held { pointer-events: none; filter: drop-shadow(0 10px 4px #17253477); }
.label:not(.visible) { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
.visible, p { font-size: 11px; color: white; background: #102b39e6; border-radius: 6px; padding: 4px; overflow-wrap: anywhere; }
p { position: absolute; inset: 40% 10% auto; text-align: center; padding: 12px; font-size: 14px; }
@media (prefers-reduced-motion: reduce) { .habitat button:not(.held) { transition: none; } }
</style>
