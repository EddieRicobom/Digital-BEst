import { Capacitor, registerPlugin } from '@capacitor/core'

export interface BackgroundSyncState {
  supported: boolean
  scheduled: boolean
  permissionGranted: boolean
  pending: boolean
  lastRun: string | null
  lastError: string | null
}

export interface PendingHealthSync {
  day: string
  steps: number | null
  calories: number | null
  distanceMeters: number | null
  exerciseMinutes: number | null
  exerciseTypes: string[]
  sources: { steps: 'selected' | 'combined' | null; calories: 'selected' | 'combined' | null; distance: 'selected' | 'combined' | null }
  syncedAt: string | null
}

/** Ignore an older background snapshot after a more recent sync of the same day. */
export function isStaleBackgroundSync(pending: PendingHealthSync, lastDay: string, updated: string | null): boolean {
  if (pending.day !== lastDay || !pending.syncedAt || !updated) return false
  const pendingTime = Date.parse(pending.syncedAt)
  const updatedTime = Date.parse(updated)
  return Number.isFinite(pendingTime) && Number.isFinite(updatedTime) && pendingTime <= updatedTime
}

interface BackgroundHealthPlugin {
  enable(): Promise<unknown>
  disable(): Promise<unknown>
  status(): Promise<unknown>
  consume(): Promise<{ data: unknown | null }>
}

const BackgroundHealth = registerPlugin<BackgroundHealthPlugin>('BackgroundHealth')

function isAndroid(): boolean {
  return Capacitor.getPlatform() === 'android'
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function activity(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) && value >= 0 ? value : null
}

function source(value: unknown): 'selected' | 'combined' | null {
  return value === 'selected' || value === 'combined' ? value : null
}

export function normalizeBackgroundSyncState(value: unknown): BackgroundSyncState {
  const saved = isRecord(value) ? value : {}
  return {
    supported: saved.supported === true,
    scheduled: saved.scheduled === true,
    permissionGranted: saved.permissionGranted === true,
    pending: saved.pending === true,
    lastRun: typeof saved.lastRun === 'string' ? saved.lastRun : null,
    lastError: typeof saved.lastError === 'string' && saved.lastError.trim() ? saved.lastError : null,
  }
}

export function normalizePendingHealthSync(value: unknown): PendingHealthSync | null {
  if (!isRecord(value)) return null
  const day = typeof value.day === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value.day) ? value.day : ''
  if (!day) return null
  const savedSources = isRecord(value.sources) ? value.sources : {}
  return {
    day,
    steps: activity(value.steps),
    calories: activity(value.calories),
    distanceMeters: activity(value.distanceMeters),
    exerciseMinutes: activity(value.exerciseMinutes),
    exerciseTypes: Array.isArray(value.exerciseTypes)
      ? value.exerciseTypes.filter((item): item is string => typeof item === 'string' && item.length <= 30).slice(0, 20)
      : [],
    sources: { steps: source(savedSources.steps), calories: source(savedSources.calories), distance: source(savedSources.distance) },
    syncedAt: typeof value.syncedAt === 'string' ? value.syncedAt : null,
  }
}

export async function readBackgroundSyncState(): Promise<BackgroundSyncState | null> {
  if (!isAndroid()) return null
  try {
    return normalizeBackgroundSyncState(await BackgroundHealth.status())
  } catch {
    return null
  }
}

export async function enableBackgroundSync(): Promise<BackgroundSyncState> {
  if (!isAndroid()) throw new Error('A sincronização em segundo plano está disponível apenas no aplicativo Android.')
  return normalizeBackgroundSyncState(await BackgroundHealth.enable())
}

export async function disableBackgroundSync(): Promise<BackgroundSyncState> {
  if (!isAndroid()) throw new Error('A sincronização em segundo plano está disponível apenas no aplicativo Android.')
  return normalizeBackgroundSyncState(await BackgroundHealth.disable())
}

export async function consumePendingHealthSync(): Promise<PendingHealthSync | null> {
  if (!isAndroid()) return null
  try {
    const result = await BackgroundHealth.consume()
    return normalizePendingHealthSync(result?.data)
  } catch {
    return null
  }
}
