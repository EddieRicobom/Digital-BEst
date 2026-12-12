// @vitest-environment happy-dom
import { describe, expect, it } from 'vitest'
import { isStaleBackgroundSync, normalizeBackgroundSyncState, normalizePendingHealthSync } from './background-health'

describe('sincronização em segundo plano', () => {
  it('ignora uma leitura anterior à última sincronização do mesmo dia', () => {
    const pending = normalizePendingHealthSync({ day: '2026-01-01', syncedAt: '2026-01-01T10:00:00Z' })!
    expect(isStaleBackgroundSync(pending, '2026-01-01', '2026-01-01T11:00:00Z')).toBe(true)
    expect(isStaleBackgroundSync(pending, '2026-01-01', '2026-01-01T09:00:00Z')).toBe(false)
    expect(isStaleBackgroundSync(pending, '2025-12-31', '2026-01-01T11:00:00Z')).toBe(false)
    expect(isStaleBackgroundSync(pending, '2026-01-01', 'invalid')).toBe(false)
  })
  it('normaliza o estado devolvido pelo Android', () => {
    expect(normalizeBackgroundSyncState({
      supported: true, scheduled: true, permissionGranted: true, pending: false,
      lastRun: '2026-01-01T10:00:00Z', lastError: '  ',
    })).toEqual({
      supported: true, scheduled: true, permissionGranted: true, pending: false,
      lastRun: '2026-01-01T10:00:00Z', lastError: null,
    })
    expect(normalizeBackgroundSyncState(null)).toMatchObject({ supported: false, scheduled: false, lastRun: null })
  })

  it('aceita apenas leituras com dia válido e números não negativos', () => {
    expect(normalizePendingHealthSync({
      day: '2026-01-01', steps: 1200, calories: 40, distanceMeters: 900, exerciseMinutes: 20,
      exerciseTypes: ['Caminhada', 3], sources: { steps: 'selected', calories: 'combined', distance: 'invalida' },
      syncedAt: '2026-01-01T10:00:00Z',
    })).toEqual({
      day: '2026-01-01', steps: 1200, calories: 40, distanceMeters: 900, exerciseMinutes: 20,
      exerciseTypes: ['Caminhada'], sources: { steps: 'selected', calories: 'combined', distance: null },
      syncedAt: '2026-01-01T10:00:00Z',
    })
    expect(normalizePendingHealthSync({ day: 'ontem', steps: 10 })).toBeNull()
    expect(normalizePendingHealthSync(null)).toBeNull()
    expect(normalizePendingHealthSync({ day: '2026-01-01', steps: -5, calories: Number.NaN })).toMatchObject({ steps: null, calories: null })
  })
})
