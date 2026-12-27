import { AlertTriangle, CheckCircle2, Loader2, RefreshCw, XCircle } from 'lucide-react'
import type { JobStatus } from '../services/jobService'

interface AsyncJobProgressBarProps {
  job: JobStatus | null
  title?: string
  onCancel?: () => void
  onRetry?: () => void
}

export default function AsyncJobProgressBar({
  job,
  title = 'Background Processing',
  onCancel,
  onRetry,
}: AsyncJobProgressBarProps) {
  if (!job) return null

  const state = job.state
  const isFailed = state === 'FAILED'
  const isCancelled = state === 'CANCELLED'
  const isDone = state === 'COMPLETED'
  const isRunning = !isFailed && !isCancelled && !isDone
  const pct = Math.max(0, Math.min(100, job.progress ?? (isDone ? 100 : 10)))

  return (
    <div
      className={`rounded-2xl border p-4 transition-all ${
        isFailed
          ? 'border-red-500/40 bg-red-950/20'
          : isCancelled
          ? 'border-amber-500/40 bg-amber-950/20'
          : isDone
          ? 'border-emerald-500/40 bg-emerald-950/20'
          : 'border-cyan-500/30 bg-slate-900/70'
      }`}
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          {isFailed ? (
            <AlertTriangle size={16} className="text-red-400 shrink-0" />
          ) : isDone ? (
            <CheckCircle2 size={16} className="text-emerald-400 shrink-0" />
          ) : isCancelled ? (
            <XCircle size={16} className="text-amber-400 shrink-0" />
          ) : (
            <Loader2 size={16} className="text-cyan-400 animate-spin shrink-0" />
          )}
          <div>
            <div className="flex items-center gap-2">
              <span className="text-xs font-semibold text-slate-100">{title}</span>
              <span className="rounded-md border border-slate-700 bg-slate-800 px-1.5 py-0.5 text-[10px] font-mono text-cyan-300">
                {state}
              </span>
            </div>
            <p className="mt-0.5 text-xs text-slate-400">
              {job.currentStage || 'Processing...'}
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <span className="font-mono text-xs font-bold text-slate-300">{pct}%</span>
          {isRunning && onCancel && (
            <button
              type="button"
              onClick={onCancel}
              className="rounded-lg border border-slate-700 bg-slate-800 px-2.5 py-1 text-[11px] font-semibold text-slate-300 hover:border-red-400 hover:text-red-300 transition"
            >
              Cancel
            </button>
          )}
          {(isFailed || isCancelled) && onRetry && (
            <button
              type="button"
              onClick={onRetry}
              className="inline-flex items-center gap-1 rounded-lg bg-cyan-500 px-2.5 py-1 text-[11px] font-semibold text-slate-950 hover:bg-cyan-400 transition"
            >
              <RefreshCw size={11} />
              Retry
            </button>
          )}
        </div>
      </div>

      <div className="mt-3 h-1.5 w-full overflow-hidden rounded-full bg-slate-800">
        <div
          className={`h-full transition-all duration-300 ${
            isFailed
              ? 'bg-red-500'
              : isCancelled
              ? 'bg-amber-400'
              : isDone
              ? 'bg-emerald-400'
              : 'bg-gradient-to-r from-cyan-400 to-blue-500'
          }`}
          style={{ width: `${pct}%` }}
        />
      </div>

      {isFailed && job.errorMessage && (
        <p className="mt-2 text-xs text-red-300">{job.errorMessage}</p>
      )}
    </div>
  )
}
