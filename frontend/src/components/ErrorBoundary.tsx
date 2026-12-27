import React from 'react'

interface ErrorBoundaryState {
  hasError: boolean
  message: string
}

export default class ErrorBoundary extends React.Component<
  { children: React.ReactNode },
  ErrorBoundaryState
> {
  constructor(props: { children: React.ReactNode }) {
    super(props)
    this.state = { hasError: false, message: '' }
  }

  static getDerivedStateFromError(error: Error): ErrorBoundaryState {
    return {
      hasError: true,
      message: error?.message || 'Unexpected rendering error occurred.',
    }
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="mx-auto max-w-2xl rounded-2xl border border-red-500/30 bg-red-950/20 p-6 text-slate-100">
          <h2 className="text-lg font-semibold text-red-300">Dashboard Component Recovery</h2>
          <p className="mt-2 text-sm text-slate-300">{this.state.message}</p>
          <button
            type="button"
            onClick={() => this.setState({ hasError: false, message: '' })}
            className="mt-4 rounded-xl bg-cyan-400 px-4 py-2 text-xs font-semibold text-slate-950 hover:bg-cyan-300 transition"
          >
            Reload View
          </button>
        </div>
      )
    }
    return this.props.children
  }
}
