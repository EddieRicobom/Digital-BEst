<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { Archive, Boxes, ChevronLeft, ChevronRight, RotateCcw, X } from '@lucide/vue'
import BoxHabitat from './BoxHabitat.vue'
import { RESET_PERCENT, activePartner, type Game, type Partner } from './game'
import { bondLevel } from './progression'
import templates from './templates.json'

const props = defineProps<{ game: Game; busy: boolean }>()
const emit = defineEmits<{
  archive: []
  restore: [boxIndex: number, slotIndex: number]
  reset: []
}>()
const selected = computed(() => activePartner(props.game))
const dialog = ref<HTMLDialogElement>()
const mode = ref<'box' | 'reset' | null>(null)
const pageSize = 9
const page = ref(0)
const pageCount = computed(() => Math.ceil(props.game.box.length / pageSize))
const entries = computed(() => props.game.box.slice(page.value * pageSize, (page.value + 1) * pageSize))
const choice = ref<number | null>(null)
const picked = computed(() => choice.value === null ? undefined : props.game.box[choice.value])
const line = computed(() => templates.find(t => t.id === picked.value?.templateId))
const name = (p: Partner) => p.egg ? 'Ovo misterioso' : p.partner
async function open(view: 'box' | 'reset') {
  if (props.busy) return
  page.value = 0
  choice.value = null
  mode.value = view
  await nextTick()
  dialog.value?.showModal()
}
function close() {
  dialog.value?.close()
  mode.value = null
}
function choose(index: number) { choice.value = page.value * pageSize + index }
function changePage(delta: number) { choice.value = null; page.value += delta }
function move(slot: number) {
  if (choice.value === null || props.busy) return
  emit('restore', choice.value, slot)
  close()
}
</script>

<template>
  <div class="manager">
    <div class="tools">
      <button type="button" :disabled="busy" @click="open('box')"><Boxes :size="17" /> Caixa · {{ game.box.length }}</button>
      <button v-if="selected.partner || selected.egg" type="button" :disabled="busy" @click="emit('archive')"><Archive :size="16" /> Arquivar</button>
      <button v-if="selected.partner" type="button" class="reset" :disabled="busy" @click="open('reset')"><RotateCcw :size="16" /> Resetar</button>
    </div>
    <p v-if="selected.resets" class="legacy">
      <strong>+{{ selected.resets * RESET_PERCENT }}% AP · HP · BP</strong>
      {{ selected.resets }} {{ selected.resets === 1 ? 'reset' : 'resets' }} · permanente
    </p>
    <dialog ref="dialog" aria-labelledby="manager-heading" @cancel.prevent="close">
      <template v-if="mode">
        <div class="title">
          <div>
            <span class="eyebrow">{{ mode === 'box' ? 'ARQUIVO DIGITAL' : 'NOVO CICLO' }}</span>
            <h2 id="manager-heading">{{ mode === 'box' ? 'Caixa · ' + game.box.length : 'Resetar ' + selected.partner + '?' }}</h2>
          </div>
          <button type="button" aria-label="Fechar" @click="close"><X :size="20" /></button>
        </div>
        <template v-if="mode === 'reset'">
          <p class="gain">AP, HP e BP <strong>+{{ selected.resets * RESET_PERCENT }}% → +{{ (selected.resets + 1) * RESET_PERCENT }}%</strong></p>
          <p>Um ovo aleatório ocupará esta vaga. Cada reset soma {{ RESET_PERCENT }}% aos atributos deste parceiro, inclusive após evoluir.</p>
          <p><strong>Esta ação é definitiva.</strong> Você perde a forma atual, os treinos, o vínculo, as batalhas, a expedição e o histórico deste parceiro. Os recursos compartilhados ficam com você.</p>
          <p>Para manter o parceiro como está, use Arquivar.</p>
          <div class="tools">
            <button type="button" @click="close">Cancelar</button>
            <button type="button" class="confirm" @click="emit('reset'); close()">Confirmar reset</button>
          </div>
        </template>
        <template v-else>
          <div class="pages">
            <button type="button" :disabled="!page" aria-label="Página anterior" @click="changePage(-1)"><ChevronLeft :size="18" /></button>
            <strong>Campo {{ page + 1 }} / {{ pageCount || 1 }}</strong>
            <button type="button" :disabled="page + 1 >= pageCount" aria-label="Próxima página" @click="changePage(1)"><ChevronRight :size="18" /></button>
          </div>
          <BoxHabitat :key="page" :entries="entries" :selected="choice === null ? null : choice % pageSize"
            @select="choose" @drop="(i, slot) => { choose(i); move(slot) }" />
          <div class="readout" aria-live="polite">
            <template v-if="picked">
              <strong>{{ name(picked) }} <span v-if="picked.resets">· +{{ picked.resets * RESET_PERCENT }}%</span></strong>
              <small v-if="!picked.egg">{{ line?.name }} · Vínculo {{ bondLevel(picked.xp) }} · {{ picked.wins }} vitórias<br>
                Força {{ picked.power }} · Resistência {{ picked.stamina }} · Área {{ picked.adventureLevel + 1 }}</small>
              <small v-else>Leve o ovo à equipe para chocá-lo.</small>
            </template>
            <template v-else>Toque em um parceiro para ver os dados ou arraste até uma vaga da equipe.</template>
          </div>
          <div class="destinations" role="group" aria-label="Equipe">
            <button v-for="(slot, i) in game.partners" :key="i" type="button" :data-team-slot="i" :disabled="!picked" @click="move(i)">
              <span>{{ i + 1 }} · {{ name(slot) || 'Vazio' }}</span>
              <strong>{{ slot.partner || slot.egg ? 'Trocar' : 'Mover' }}</strong>
            </button>
          </div>
          <small class="hint">Ao trocar, o ocupante da vaga vai para a caixa.</small>
        </template>
      </template>
    </dialog>
  </div>
</template>

<style scoped>
.manager { margin: -7px 0 15px; }
.tools, .pages, .title, .gain, .legacy { display: flex; align-items: center; justify-content: space-between; gap: 7px; }
button { display: flex; align-items: center; justify-content: center; gap: 6px; min-height: 44px; min-width: 44px; padding: 7px; border: 1px solid #344b46; border-radius: 10px; background: #15232b; color: #d3e1e2; font-size: 13px; font-weight: 700; }
.tools button { flex: 1; }
.tools button:first-child, .destinations strong, .gain strong, .legacy strong { color: #c7f56b; }
.reset { color: #ffc59b; }
.confirm { background: #ffbf90; color: #321b0b; }
dialog { width: min(450px, 94vw); max-height: 94dvh; padding: 14px; border-radius: 20px; border: 1px solid #3b535d; color: #e7edf7; background: #101b25; overscroll-behavior: contain; }
dialog::backdrop { background: #030810d9; }
h2, h3 { margin: 5px 0 0; font: 700 23px 'Space Grotesk', sans-serif; overflow-wrap: anywhere; }
p, .pages { color: #b1c3cd; font-size: 14px; line-height: 1.5; }
p strong { color: #fff; }
.legacy, .gain { flex-wrap: wrap; margin: 9px 0 0; padding: 9px 11px; border-radius: 10px; background: #20362f; color: #cce7ce; font-size: 12px; }
.gain { font-size: 15px; margin-top: 16px; }
.pages { margin: 6px 0 10px; }
.pages strong { font-size: 13px; color: #cbf88c; }
.readout { display: flex; flex-direction: column; justify-content: center; text-align: center; background: #20362f; border-radius: 9px; font-size: 13px; color: #daefde; min-height: 68px; padding: 6px; margin: 10px 0; overflow-wrap: anywhere; }
.readout strong { color: #d3fc77; font-size: 15px; }
.readout small { font-size: 12px; line-height: 1.4; }
.destinations { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 5px; }
.destinations button { flex-direction: column; min-width: 0; padding: 8px 3px; font-size: 11px; }
.destinations span { width: 100%; text-overflow: ellipsis; white-space: nowrap; overflow: hidden; }
.hint { display: block; text-align: center; margin-top: 8px; font-size: 11px; color: #b1c3cd; }
@media (max-width: 360px) {
  .tools button { padding: 4px; gap: 4px; font-size: 12px; }
  dialog { padding: 10px; }
}
</style>