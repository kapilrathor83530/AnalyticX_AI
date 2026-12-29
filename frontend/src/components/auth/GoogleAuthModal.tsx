import {
  ExternalLink,
  ShieldAlert,
  X,
} from 'lucide-react'

interface Props {
  isOpen: boolean
  onClose: () => void
  isConfigured?: boolean
  clientId?: string | null
}

export default function GoogleAuthModal({ isOpen, onClose, isConfigured, clientId }: Props) {
  if (!isOpen) return null

  function handleGoogleOAuthRedirect() {
    if (clientId) {
      const redirectUri = window.location.origin + '/login'
      window.location.href = `https://accounts.google.com/o/oauth2/v2/auth?client_id=${clientId}&response_type=code&scope=openid%20email%20profile&redirect_uri=${encodeURIComponent(
        redirectUri
      )}`
    }
  }

  const redirectUri = window.location.origin + '/login'
  const originUri = window.location.origin

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/80 backdrop-blur-md p-4">
      <div className="relative w-full max-w-lg rounded-3xl border border-slate-800 bg-slate-950 p-6 shadow-2xl overflow-hidden">
        {/* Close Button */}
        <button
          onClick={onClose}
          className="absolute right-4 top-4 rounded-xl p-1.5 text-slate-400 hover:bg-slate-800 hover:text-slate-200 transition"
        >
          <X size={18} />
        </button>

        {/* Header */}
        <div className="flex items-center gap-3 border-b border-slate-800/80 pb-4 mb-5">
          <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-white shadow-md">
            {/* Google G Logo SVG */}
            <svg viewBox="0 0 24 24" className="h-6 w-6">
              <path
                fill="#4285F4"
                d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"
              />
              <path
                fill="#34A853"
                d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"
              />
              <path
                fill="#FBBC05"
                d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.06H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.94l2.85-2.22.81-.63z"
              />
              <path
                fill="#EA4335"
                d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.06l3.66 2.84c.87-2.6 3.3-4.52 6.16-4.52z"
              />
            </svg>
          </div>
          <div>
            <h3 className="text-base font-bold text-slate-100 flex items-center gap-1.5">
              Google Cloud Sign-In
              {isConfigured ? (
                <span className="text-[10px] bg-emerald-500/10 text-emerald-300 border border-emerald-500/30 px-2 py-0.5 rounded-full font-semibold">
                  OAuth Active
                </span>
              ) : (
                <span className="text-[10px] bg-amber-500/10 text-amber-300 border border-amber-500/30 px-2 py-0.5 rounded-full font-semibold">
                  Setup Required
                </span>
              )}
            </h3>
            <p className="text-xs text-slate-400">Official OpenID Connect & OAuth 2.0 Integration</p>
          </div>
        </div>

        {/* If Google is configured on server */}
        {isConfigured && clientId ? (
          <div className="space-y-4 text-center py-2">
            <p className="text-xs text-slate-300 leading-relaxed">
              Google OAuth is active. Click below to authenticate via your Google account (and your 2-Step Verification if enabled).
            </p>

            <button
              onClick={handleGoogleOAuthRedirect}
              className="w-full flex items-center justify-center gap-3 rounded-2xl bg-white hover:bg-slate-100 text-slate-900 font-bold py-3 px-4 text-xs shadow-lg transition"
            >
              <svg viewBox="0 0 24 24" className="h-4 w-4">
                <path
                  fill="#4285F4"
                  d="M22.56 12.25c0-.78-.07-1.53-.2-2.25H12v4.26h5.92c-.26 1.37-1.04 2.53-2.21 3.31v2.77h3.57c2.08-1.92 3.28-4.74 3.28-8.09z"
                />
                <path
                  fill="#34A853"
                  d="M12 23c2.97 0 5.46-.98 7.28-2.66l-3.57-2.77c-.98.66-2.23 1.06-3.71 1.06-2.86 0-5.29-1.93-6.16-4.53H2.18v2.84C3.99 20.53 7.7 23 12 23z"
                />
                <path
                  fill="#FBBC05"
                  d="M5.84 14.09c-.22-.66-.35-1.36-.35-2.09s.13-1.43.35-2.09V7.06H2.18C1.43 8.55 1 10.22 1 12s.43 3.45 1.18 4.94l2.85-2.22.81-.63z"
                />
                <path
                  fill="#EA4335"
                  d="M12 5.38c1.62 0 3.06.56 4.21 1.64l3.15-3.15C17.45 2.09 14.97 1 12 1 7.7 1 3.99 3.47 2.18 7.06l3.66 2.84c.87-2.6 3.3-4.52 6.16-4.52z"
                />
              </svg>
              <span>Continue to Google Accounts</span>
            </button>
          </div>
        ) : (
          /* When Google Cloud credentials are NOT yet set on server */
          <div className="space-y-4">
            <div className="rounded-2xl border border-amber-500/30 bg-amber-950/20 p-3.5 text-xs text-amber-200">
              <div className="flex items-center gap-2 font-bold mb-1">
                <ShieldAlert size={16} className="text-amber-400 shrink-0" />
                <span>Google OAuth Server Configuration Required</span>
              </div>
              <p className="text-[11px] text-slate-300 leading-relaxed">
                Google Sign-In validates tokens securely on the backend. Add{' '}
                <span className="font-mono text-cyan-300">GOOGLE_CLIENT_ID</span> and{' '}
                <span className="font-mono text-cyan-300">GOOGLE_CLIENT_SECRET</span> in your Render backend Environment Variables.
              </p>
            </div>

            {/* Quick Setup Instructions */}
            <div className="rounded-2xl border border-slate-800 bg-slate-900/60 p-3.5 text-[11px] space-y-2 text-slate-300">
              <div className="flex items-center justify-between text-slate-200 font-semibold border-b border-slate-800 pb-1.5">
                <span>Google Cloud Console Configuration</span>
                <a
                  href="https://console.cloud.google.com/apis/credentials"
                  target="_blank"
                  rel="noreferrer"
                  className="text-cyan-400 hover:text-cyan-300 flex items-center gap-1 text-[10px]"
                >
                  <span>Open Console</span>
                  <ExternalLink size={11} />
                </a>
              </div>
              <p>1. Create an <strong>OAuth 2.0 Client ID</strong> (Web application) in Google Cloud Console:</p>
              <div className="space-y-1 font-mono text-[10px] bg-slate-950 p-2 rounded-xl border border-slate-800">
                <div className="text-slate-400">Authorized JavaScript origin:</div>
                <div className="text-cyan-300">{originUri}</div>
                <div className="text-slate-400 pt-1">Authorized redirect URI:</div>
                <div className="text-cyan-300">{redirectUri}</div>
              </div>
              <p>2. Paste <span className="font-mono text-cyan-300">GOOGLE_CLIENT_ID</span> &amp; <span className="font-mono text-cyan-300">GOOGLE_CLIENT_SECRET</span> into Render Environment Variables and redeploy.</p>
            </div>

            <div className="flex justify-end pt-1">
              <button
                type="button"
                onClick={onClose}
                className="rounded-xl bg-slate-800 hover:bg-slate-700 text-slate-200 font-semibold px-4 py-2 text-xs transition"
              >
                Close & Use Email / Password
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  )
}
