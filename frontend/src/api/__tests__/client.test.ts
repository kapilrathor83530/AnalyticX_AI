import { describe, expect, it } from 'vitest'
import { resolveApiBaseUrl } from '../client'

describe('resolveApiBaseUrl', () => {
  it('defaults cleanly to relative /api/v1 for local dev proxy', () => {
    expect(resolveApiBaseUrl(undefined)).toBe('/api/v1')
    expect(resolveApiBaseUrl('')).toBe('/api/v1')
  })

  it('appends /api/v1 automatically when Render root URL is provided', () => {
    expect(resolveApiBaseUrl('https://analyticx-backend.onrender.com')).toBe(
      'https://analyticx-backend.onrender.com/api/v1'
    )
    expect(resolveApiBaseUrl('https://analyticx-backend.onrender.com/')).toBe(
      'https://analyticx-backend.onrender.com/api/v1'
    )
  })

  it('preserves explicit /api/v1 or /api suffix without duplication', () => {
    expect(resolveApiBaseUrl('https://analyticx-backend.onrender.com/api/v1')).toBe(
      'https://analyticx-backend.onrender.com/api/v1'
    )
    expect(resolveApiBaseUrl('https://analyticx-backend.onrender.com/api/v1/')).toBe(
      'https://analyticx-backend.onrender.com/api/v1'
    )
  })
})
