import net from 'node:net'
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

function isPortOpen(port: number, host = '127.0.0.1', timeoutMs = 250): Promise<boolean> {
  return new Promise((resolve) => {
    const socket = new net.Socket()
    let settled = false
    const done = (up: boolean) => {
      if (settled) return
      settled = true
      socket.destroy()
      resolve(up)
    }
    socket.setTimeout(timeoutMs)
    socket.once('connect', () => done(true))
    socket.once('timeout', () => done(false))
    socket.once('error', () => done(false))
    socket.connect(port, host)
  })
}

async function resolveBackendTarget(): Promise<string> {
  if (process.env.VITE_API_TARGET) {
    return process.env.VITE_API_TARGET
  }
  if (await isPortOpen(8080)) {
    return 'http://127.0.0.1:8080'
  }
  if (await isPortOpen(8000)) {
    return 'http://127.0.0.1:8000'
  }
  return 'http://127.0.0.1:8000'
}

export default defineConfig(async () => {
  const backendHttp = await resolveBackendTarget()
  const backendWs = backendHttp.replace(/^http/, 'ws')

  return {
    plugins: [react()],
    server: {
      port: 5173,
      proxy: {
        '/api': {
          target: backendHttp,
          changeOrigin: true,
          timeout: 180000,
          proxyTimeout: 180000,
          configure: (proxy) => {
            proxy.on('error', (_err, _req, res) => {
              if (res && 'writeHead' in res && !res.headersSent) {
                res.writeHead(503, { 'Content-Type': 'application/json' })
                res.end(
                  JSON.stringify({
                    detail: `Backend unreachable at ${backendHttp}. Start Analyticx AI backend (port 8080 gateway or port 8000 FastAPI).`,
                  })
                )
              }
            })
          },
        },
        '/ws': {
          target: backendWs,
          ws: true,
          changeOrigin: true,
        },
        '/actuator': {
          target: backendHttp,
          changeOrigin: true,
        },
      },
    },
    build: {
      chunkSizeWarningLimit: 3000,
      rollupOptions: {
        output: {
          manualChunks: {
            'vendor-react': ['react', 'react-dom', 'react-router-dom'],
            'vendor-charts': ['plotly.js-dist-min', 'react-plotly.js'],
            'vendor-three': ['three', '@react-three/fiber', '@react-three/drei'],
            'vendor-icons': ['lucide-react'],
          },
        },
      },
    },
  }
})
