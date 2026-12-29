import { api, API_BASE_URL } from '../api/client'

export type JobState =
  | 'QUEUED'
  | 'VALIDATING'
  | 'PROFILING'
  | 'CLEANING'
  | 'ANALYZING'
  | 'AI_PROCESSING'
  | 'GENERATING_VISUALIZATIONS'
  | 'COMPLETED'
  | 'FAILED'
  | 'CANCELLED'

export type JobType = 'EDA' | 'PROJECT_INSIGHTS' | 'AUTO_CLEAN' | 'FULL_PIPELINE'

export interface JobStatus {
  jobId: string
  datasetId: number
  ownerUserId?: string
  jobType: JobType | string
  state: JobState
  progress: number
  currentStage: string
  priority?: number
  attemptCount?: number
  maxAttempts?: number
  duplicateCoalesced?: boolean
  errorMessage?: string | null
  createdAt?: string
  startedAt?: string | null
  completedAt?: string | null
  updatedAt?: string
}

export interface JobResultEnvelope<T = unknown> {
  jobId: string
  datasetId: number
  resultType: string
  validated: boolean
  createdAt: string
  result: T
}

export function isTerminalJobState(state?: string | null): boolean {
  return state === 'COMPLETED' || state === 'FAILED' || state === 'CANCELLED'
}

export const jobService = {
  async submitJob(payload: {
    datasetId: number
    jobType: JobType
    priority?: number
    idempotencyKey?: string
    options?: Record<string, unknown>
  }): Promise<JobStatus> {
    const res = await api.post<JobStatus>('/jobs', payload)
    return res.data
  },

  async getStatus(jobId: string): Promise<JobStatus> {
    const res = await api.get<JobStatus>(`/jobs/${jobId}`)
    return res.data
  },

  async cancelJob(jobId: string): Promise<JobStatus> {
    const res = await api.post<JobStatus>(`/jobs/${jobId}/cancel`)
    return res.data
  },

  async retryJob(jobId: string): Promise<JobStatus> {
    const res = await api.post<JobStatus>(`/jobs/${jobId}/retry`)
    return res.data
  },

  async getResult<T = unknown>(jobId: string): Promise<JobResultEnvelope<T>> {
    const res = await api.get<JobResultEnvelope<T>>(`/jobs/${jobId}/result`)
    return res.data
  },

  /**
   * Streams real-time job state updates over SSE, automatically falling back
   * to adaptive polling if EventSource closes prematurely or is unsupported.
   */
  watchJob(
    jobId: string,
    onUpdate: (status: JobStatus) => void,
    onComplete: (status: JobStatus) => void,
    onError: (message: string, lastStatus?: JobStatus) => void
  ): () => void {
    let closed = false
    let pollTimer: number | null = null
    let source: EventSource | null = null

    const cleanup = () => {
      closed = true
      if (source) {
        source.close()
        source = null
      }
      if (pollTimer !== null) {
        window.clearTimeout(pollTimer)
        pollTimer = null
      }
    }

    const startPolling = (delayMs = 800) => {
      if (closed) return
      pollTimer = window.setTimeout(async () => {
        if (closed) return
        try {
          const st = await jobService.getStatus(jobId)
          if (closed) return
          onUpdate(st)
          if (st.state === 'COMPLETED') {
            cleanup()
            onComplete(st)
            return
          }
          if (st.state === 'FAILED' || st.state === 'CANCELLED') {
            cleanup()
            onError(st.errorMessage || `Job ${st.state.toLowerCase()}`, st)
            return
          }
          startPolling(Math.min(2500, delayMs + 250))
        } catch {
          if (!closed) startPolling(2500)
        }
      }, delayMs)
    }

    if (typeof EventSource !== 'undefined') {
      try {
        source = new EventSource(`${API_BASE_URL}/jobs/${jobId}/events`, { withCredentials: true })
        source.addEventListener('job_update', (evt) => {
          if (closed) return
          try {
            const parsed = JSON.parse((evt as MessageEvent).data) as JobStatus
            onUpdate(parsed)
            if (parsed.state === 'COMPLETED') {
              cleanup()
              onComplete(parsed)
            } else if (parsed.state === 'FAILED' || parsed.state === 'CANCELLED') {
              cleanup()
              onError(parsed.errorMessage || `Job ${parsed.state.toLowerCase()}`, parsed)
            }
          } catch {
            // Ignore malformed SSE event chunks
          }
        })
        source.onerror = () => {
          if (closed) return
          source?.close()
          source = null
          startPolling(600)
        }
      } catch {
        startPolling(600)
      }
    } else {
      startPolling(600)
    }

    return cleanup
  },
}
