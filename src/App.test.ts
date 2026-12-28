 // @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApp, nextTick, type App } from 'vue'
import { EGG_PRICE, newGame } from './game'
import { localDayKey } from './progression'
import AppView from './App.vue'

vi.mock('./Arena.vue', () => ({
  default: {
    name: 'ArenaStub', props: ['team', 'initialMemberId', 'adventure', 'areaLevel'], emits: ['finish'],
    template: '<div :data-team="JSON.stringify(team)"><button data-test-finish @click="$emit(&quot;finish&quot;, {won:true, participantIds: team.map(p => p.id), activeMemberId: team[team.length - 1].id})">Finalizar teste</button><button @click="$emit(&quot;finish&quot;, {won:true, participantIds: [team[0].id], activeMemberId: team[0].id})">Finalizar parcial</button></div>',
  },
}))
vi.mock('./AnimatedSprite.vue', () => ({ default: { name: 'AnimatedSpriteStub', template: '<span />' } }))
vi.mock('./VisualSettings.vue', () => ({ default: { name: 'VisualSettingsStub', template: '<div />' } }))

let app: App
let host: HTMLDivElement
const key = 'digital-companion-be-v1'
function click(label: string) {
  const button = [...host.querySelectorAll('button')].find(item => item.textContent?.includes(label))
  if (!button) throw new Error('Botão ausente: ' + label)
  button.click()
}
function saved() { return JSON.parse(localStorage.getItem(key)!) }
beforeEach(() => {
  vi.useFakeTimers()
  localStorage.clear()
  vi.stubGlobal('fetch', vi.fn(async () => ({ ok: true, json: async () => ({ name: '', images: [], levels: [], nextEvolutions: [], priorEvolutions: [] }) })))
  host = document.createElement('div'); document.body.appendChild(host)
})
afterEach(() => { app?.unmount(); host.remove(); vi.useRealTimers(); vi.unstubAllGlobals() })
async function mount() { app = createApp(AppView); app.mount(host); await nextTick() }

describe('parceiros e aventura na interface', () => {
  it('mostra métricas diárias de saúde e oculta leituras de ontem sem apagar progresso', async () => {
    vi.setSystemTime(new Date(2026, 0, 2, 12))
    const game = newGame()
    Object.assign(game, { lastDay: '2026-01-02', steps: 1200, calories: 80, healthDistanceMeters: 2500, exerciseMinutes: 45, exerciseTypes: ['Caminhada'], distance: 1200 })
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('ATIVIDADE'); await nextTick()
    expect(host.textContent).toContain('2,5 km')
    expect(host.textContent).toContain('45 min')
    expect(host.textContent).toContain('Tipos de exercício: Caminhada')
    vi.setSystemTime(new Date(2026, 0, 3, 12)); vi.advanceTimersByTime(1000); await nextTick()
    expect(host.textContent).not.toContain('2,5 km')
    expect(host.textContent).not.toContain('Tipos de exercício: Caminhada')
    expect(saved().distance).toBe(1200)
  })
  it('migra o parceiro antigo e permite chocar outro sem substituí-lo', async () => {
    localStorage.setItem(key, JSON.stringify({ partner:'Agumon', templateId:'', characterIndex:null, egg:false, vital:123, power:3, stamina:1, battles:2, wins:1, born:100, distance:500, history:[], bits:EGG_PRICE }))
    await mount()
    expect(host.textContent).toContain('Agumon')
    const slots = host.querySelectorAll<HTMLButtonElement>('.partner-slots button')
    expect(slots).toHaveLength(4)
    slots[1]!.click(); await nextTick()
    const before = saved().bits
    click('COMPRAR OVO'); await nextTick()
    expect(saved().bits).toBe(before - EGG_PRICE)
    expect(saved().partners[1].egg).toBe(true)
    click('CHOCAR OVO'); vi.advanceTimersByTime(2500); await nextTick()
    expect(saved().partners[1].partner).toBeTruthy()
    expect(saved().partners[0]).toMatchObject({partner:'Agumon', power:3, wins:1})
    expect(saved().vital).toBe(123)
  })
  it('oferece só o primeiro ovo grátis, mesmo após arquivar, e bloqueia compras sem saldo', async () => {
    await mount()
    const bits = saved().bits
    click('SORTEAR OVO · GRÁTIS'); await nextTick()
    expect(saved().bits).toBe(bits)
    click('Arquivar'); await nextTick()
    expect(saved().box[0].egg).toBe(true)
    expect(host.textContent).toContain(`Faltam ${EGG_PRICE - bits} bits`)
    click('COMPRAR OVO'); await nextTick()
    expect(saved().partners[0].egg).toBe(false)
    expect(saved().bits).toBe(bits)
    click('Caixa · 1'); await nextTick()
    click('Ovo misterioso'); await nextTick()
    click('3 · Vazio'); await nextTick()
    expect(saved().activePartnerIndex).toBe(2)
    expect(saved().partners[2].egg).toBe(true)
    expect(saved().box).toHaveLength(0)
  })
  it('compra pelo Núcleo com a equipe cheia e permite trocar sem perder quem saiu', async () => {
    const game = newGame()
    game.bits = EGG_PRICE
    game.partners.forEach((p, i) => Object.assign(p, { partner: 'Parceiro ' + i, xp: 34, resets: 2 }))
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    const before = saved()
    click('NÚCLEO'); await nextTick()
    click('COMPRAR OVO'); await nextTick()
    expect(saved().partners).toEqual(before.partners)
    expect(saved().bits).toBe(before.bits - EGG_PRICE)
    expect(saved().box[0]).toMatchObject({ egg: true, resets: 0 })
    click('Caixa · 1'); await nextTick()
    click('Ovo misterioso'); await nextTick()
    click('2 · Parceiro 1'); await nextTick()
    expect(saved().box[0]).toEqual(before.partners[1])
    expect(saved().partners[1].egg).toBe(true)
  })
  it('confirma o reset, mantém +5% por ciclo após chocar e aplica o bônus só ao dono na arena', async () => {
    const game = newGame()
    Object.assign(game.partners[0], { partner: 'V-mon', templateId: '2116391691469466', characterIndex: 2, resets: 1, power: 4 })
    game.partners[1].partner = 'Gabumon'
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    const before = saved()
    expect(host.textContent).toContain('945')
    expect(host.textContent).toContain('3675')
    expect(host.textContent).toContain('4725')
    click('Resetar'); await nextTick()
    expect(host.textContent).toContain('+5% → +10%')
    click('Cancelar'); await nextTick()
    expect(saved()).toEqual(before)
    click('Resetar'); await nextTick()
    click('Confirmar reset'); await nextTick()
    expect(saved().partners[0]).toMatchObject({ egg: true, resets: 2, power: 0, partner: '' })
    expect(saved().bits).toBe(before.bits)
    click('CHOCAR OVO'); await nextTick()
    expect(host.querySelector<HTMLButtonElement>('.manager button')?.disabled).toBe(true)
    vi.advanceTimersByTime(2500); await nextTick()
    expect(saved().partners[0]).toMatchObject({ resets: 2, egg: false })
    click('AVENTURA'); await nextTick(); click('EQUIPE'); await nextTick()
    click('TREINO GRÁTIS'); await nextTick()
    const team = JSON.parse(host.querySelector('[data-team]')!.getAttribute('data-team')!)
    expect(team[0].attackBonus).toBeCloseTo(.10)
    expect(team[0].hpBonus).toBeCloseTo(.10)
    expect(team[1]).toMatchObject({ attackBonus: 0, hpBonus: 0 })
  })
  it('consome VP compartilhados e modifica somente o parceiro treinado', async () => {
    const game = newGame(); game.vital = 100
    Object.assign(game.partners[0]!, {partner:'Agumon', power:2})
    Object.assign(game.partners[1]!, {partner:'Gabumon', power:1})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    const slots = host.querySelectorAll<HTMLButtonElement>('.partner-slots button')
    slots[1]!.click(); await nextTick()
    click('Treino de força'); await nextTick()
    expect(saved().vital).toBe(75)
    expect(saved().partners[0].power).toBe(2)
    expect(saved().partners[1].power).toBe(2)
  })
  it('mantém o ovo no mesmo espaço quando a eclosão é interrompida', async () => {
    const game = newGame()
    Object.assign(game.partners[1]!, {egg:true, templateId:'c8dacdf5b84f7f33', characterIndex:0})
    game.activePartnerIndex = 1
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('CHOCAR OVO'); await nextTick()
    const slots = host.querySelectorAll<HTMLButtonElement>('.partner-slots button')
    expect(slots[0]!.disabled).toBe(true)
    const hidden = vi.spyOn(document, 'hidden', 'get').mockReturnValue(true)
    document.dispatchEvent(new Event('visibilitychange'))
    vi.advanceTimersByTime(2500); await nextTick()
    expect(saved().partners[1]).toMatchObject({egg:true, partner:''})
    hidden.mockRestore()
  })
  it('treino de equipe não gasta VP nem altera batalhas ou vitórias', async () => {
    const game = newGame(); game.vital = 200
    Object.assign(game.partners[0]!, {partner:'Agumon', power:2, battles:3, wins:1})
    Object.assign(game.partners[1]!, {partner:'Gabumon', power:1, battles:2, wins:1})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('AVENTURA'); await nextTick()
    click('EQUIPE'); await nextTick()
    click('TREINO GRÁTIS'); await nextTick()
    click('Finalizar teste'); await nextTick()
    expect(saved()).toMatchObject({vital:200, activePartnerIndex:1})
    expect(saved().partners[0]).toMatchObject({battles:3, wins:1})
    expect(saved().partners[1]).toMatchObject({battles:2, wins:1})
  })
  it('não registra vitória para um membro que nunca entrou em campo', async () => {
    const game = newGame(); game.vital = 200
    Object.assign(game.partners[0]!, {partner:'Agumon', battles:3, wins:1})
    Object.assign(game.partners[1]!, {partner:'Gabumon', battles:2, wins:1})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('AVENTURA'); await nextTick(); click('EQUIPE'); await nextTick()
    click('BATALHA LIVRE'); await nextTick(); click('Finalizar parcial'); await nextTick()
    expect(saved().partners[0]).toMatchObject({battles:4, wins:2})
    expect(saved().partners[1]).toMatchObject({battles:2, wins:1})
  })
  it('não permite avançar a área de um parceiro que já está em outra etapa', async () => {
    const game = newGame(); game.vital = 200; game.distance = 1000
    Object.assign(game.partners[0]!, {partner:'Agumon', adventureLevel:-1, battles:3, wins:1})
    Object.assign(game.partners[1]!, {partner:'Gabumon', adventureLevel:0, battles:2, wins:1})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('AVENTURA'); await nextTick(); click('EQUIPE'); await nextTick()
    click('SURVIVOR'); await nextTick(); click('Finalizar teste'); await nextTick()
    expect(saved().partners[0]).toMatchObject({battles:4, wins:2, adventureLevel:0})
    expect(saved().partners[1]).toMatchObject({battles:3, wins:2, adventureLevel:0})
  })
  it('registra as formas e avisa antes de entrar em outra linha BEM', async () => {
    const game = newGame(); game.vital = 9999; game.distance = 100000
    Object.assign(game.partners[0]!, {partner:'V-mon', templateId:'2116391691469466', characterIndex:2, born:1, power:100, stamina:100, battles:100, wins:100, adventureLevel:100, forms:[{name:'V-mon', templateId:'2116391691469466', timestamp:1}]})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('EVOLUÇÃO'); await nextTick()
    expect(host.textContent).toContain('Formas alcançadas')
    const edge = [...host.querySelectorAll('.evolutions article')].find(item => item.textContent?.includes('D-3 White and Yellow'))
    expect(edge?.textContent).toContain('TROCA DE LINHA')
    const evolve = edge?.querySelector<HTMLButtonElement>('button')
    expect(evolve?.disabled).toBe(false)
    evolve!.click(); await nextTick()
    const updated = saved().partners[0]
    expect(updated.templateId).toBe('3087c980ed374ea7')
    expect(updated.forms).toHaveLength(2)
    expect(updated.forms[0].name).toBe('V-mon')
    expect(updated.forms[1].name).toBe(updated.partner)
  })
  it('recompensa a batalha com bits, vínculo, missão e resumo de resultados', async () => {
    const game = newGame(); game.vital = 200
    Object.assign(game.partners[0]!, {partner:'Agumon', power:2})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    const beforeBits = saved().bits
    click('AVENTURA'); await nextTick()
    click('BATALHA LIVRE'); await nextTick()
    click('Finalizar teste'); await nextTick()
    const after = saved()
    expect(after.bits).toBeGreaterThan(beforeBits)
    expect(after.vital).toBe(150)
    expect(after.partners[0].xp).toBeGreaterThan(0)
    expect(after.records).toMatchObject({ battles: 1, wins: 1 })
    expect(after.missions.progress.wins).toBe(1)
    expect(after.lastWinBonusDay).toBeTruthy()
    expect(host.querySelector('.reward-card')?.textContent).toContain('Vitória!')
    expect(host.querySelector('.reward-card')?.textContent).toMatch(/BITS\+\d+/i)
    click('CONTINUAR'); await nextTick()
    expect(host.querySelector('.reward-card')).toBeNull()
  })
  it('não repete a notificação de medalhas de sequência já conquistadas', async () => {
    const game = newGame(); game.vital = 200; game.streak = 7; game.lastActiveDay = localDayKey()
    Object.assign(game.partners[0]!, {partner:'Agumon'})
    game.records.wins = 3
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('AVENTURA'); await nextTick()
    click('BATALHA LIVRE'); await nextTick()
    click('Finalizar teste'); await nextTick()
    const summary = host.querySelector('.reward-card')?.textContent ?? ''
    expect(summary).toContain('Vitória!')
    expect(summary).not.toContain('Ritmo constante')
    expect(summary).not.toContain('Lenda diária')
  })
  it('treino rende vínculo e progresso de missão sem alterar o custo em VP', async () => {
    const game = newGame(); game.vital = 100
    Object.assign(game.partners[0]!, {partner:'Agumon', xp:0})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('Treino de força'); await nextTick()
    expect(saved().vital).toBe(75)
    expect(saved().partners[0]).toMatchObject({power:1, xp:12})
    expect(saved().missions.progress.training).toBe(1)
  })
  it('vitória de área debita VP uma vez e conta para os participantes', async () => {
    const game = newGame(); game.vital = 200; game.distance = 1000
    Object.assign(game.partners[0]!, {partner:'Agumon', battles:3, wins:1})
    Object.assign(game.partners[1]!, {partner:'Gabumon', battles:2, wins:1})
    localStorage.setItem(key, JSON.stringify(game)); await mount()
    click('AVENTURA'); await nextTick()
    click('EQUIPE'); await nextTick()
    click('SURVIVOR'); await nextTick()
    click('Finalizar teste'); await nextTick()
    expect(saved()).toMatchObject({vital:150, activePartnerIndex:1})
    expect(saved().partners[0]).toMatchObject({battles:4, wins:2, adventureLevel:0})
    expect(saved().partners[1]).toMatchObject({battles:3, wins:2, adventureLevel:0})
  })
})
