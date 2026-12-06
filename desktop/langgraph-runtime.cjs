const { randomBytes } = require('node:crypto')
const { spawn } = require('node:child_process')
const { createInterface } = require('node:readline')
const { setTimeout: delay } = require('node:timers/promises')

function cleanEnv(source, allowed = []) {
  const wanted = new Set(allowed.map(s => s.toUpperCase()))
  return Object.fromEntries(Object.entries(source).filter(([k]) => wanted.has(k.toUpperCase())))
}

function backendRuntimeEnv(source, runtime) {
  const env = Object.fromEntries(Object.entries(source).filter(([k]) => !/^AIBOT_LANGGRAPH_(URL|TOKEN)$/i.test(k)))
  if (runtime) Object.assign(env, { AIBOT_LANGGRAPH_URL: runtime.url, AIBOT_LANGGRAPH_TOKEN: runtime.token })
  return env
}

function startupError(code, message) {
  return Object.assign(new Error(message), { code })
}

function waitForAnnouncement(child, signal) {
  return new Promise((resolve, reject) => {
    const lines = createInterface({ input: child.stdout, crlfDelay: Infinity })
    function cleanup() {
      signal.removeEventListener('abort', abort)
      child.removeListener('error', fail)
      child.removeListener('exit', exited)
      lines.close()
      child.stdout.resume()
    }
    function fail(error) { cleanup(); reject(error) }
    function abort() { fail(startupError('START_TIMEOUT', '运行时启动超时')) }
    function exited() { fail(startupError('START_EXIT', '运行时启动时退出')) }
    child.once('error', fail)
    child.once('exit', exited)
    signal.addEventListener('abort', abort, { once: true })
    lines.on('line', line => {
      const match = /^AIBOT_LANGGRAPH_PORT=(\d{1,5})$/.exec(line)
      const port = Number(match?.[1])
      if (!Number.isInteger(port) || port < 1 || port > 65535) return
      cleanup()
      resolve(port)
    })
  })
}

async function startRuntime({ python, script, env = process.env, onExit = () => {}, timeout = 25000 }) {
  const token = randomBytes(32).toString('hex')
  const child = spawn(python, ['-I', '-B', '-u', script], {
    cwd: require('node:path').dirname(script),
    stdio: ['pipe', 'pipe', 'ignore'],
    windowsHide: true,
    env: {
      ...cleanEnv(env, ['SYSTEMROOT', 'WINDIR', 'TEMP', 'TMP', 'TMPDIR', 'LOCALAPPDATA', 'APPDATA', 'USERPROFILE', 'HOME']),
      AIBOT_LANGGRAPH_TOKEN: token
    }
  })
  // No child logs go through Electron, so the launch handshake cannot expose provider secrets.
  child.stdin.on('error', () => {})
  let ready = false
  let stopping = false
  let closed = false
  child.on('error', () => {})
  child.once('exit', () => {
    closed = true
    if (ready && !stopping) onExit()
  })
  function stop() {
    if (stopping) return
    stopping = true
    child.stdin.destroy()
    const timer = setTimeout(() => { if (!closed && child.pid) child.kill() }, 1800)
    timer.unref()
    child.once('exit', () => clearTimeout(timer))
  }
  const signal = AbortSignal.timeout(timeout)
  try {
    const port = await waitForAnnouncement(child, signal)
    const url = `http://127.0.0.1:${port}`
    while (!signal.aborted && !closed) {
      try {
        const response = await fetch(`${url}/healthz`, { signal: AbortSignal.any([signal, AbortSignal.timeout(700)]) })
        const data = response.ok ? await response.json() : null
        if (data?.status === 'ok' && data?.engine === 'langgraph' && !closed) {
          ready = true
          return { url, token, stop }
        }
      } catch {}
      await delay(100)
    }
    throw startupError('START_HEALTH', '运行时未通过本地健康检查')
  } catch (error) {
    stop()
    throw error
  }
}

module.exports = { backendRuntimeEnv, startRuntime }
