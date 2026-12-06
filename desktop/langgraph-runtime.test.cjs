const test = require('node:test')
const assert = require('node:assert/strict')
const { setTimeout: delay } = require('node:timers/promises')
const { backendRuntimeEnv, startRuntime } = require('./langgraph-runtime.cjs')
const path = require('node:path')

test('launcher never carries environment-supplied worker token into packaged Java', () => {
  const input = { aibot_langgraph_url: 'untrusted', AIBOT_LANGGRAPH_TOKEN: 'untrusted', KEEP: 'yes' }
  assert.deepEqual(backendRuntimeEnv(input, null), { KEEP: 'yes' })
  assert.deepEqual(backendRuntimeEnv(input, { url: 'loopback', token: 'fresh' }),
    { KEEP: 'yes', AIBOT_LANGGRAPH_URL: 'loopback', AIBOT_LANGGRAPH_TOKEN: 'fresh' })
})

test('standalone launcher announces a local socket and closes it when parent stops', async t => {
  const python = process.env.AIBOT_TEST_BUNDLED_PYTHON
  const script = process.env.AIBOT_TEST_BUNDLED_SCRIPT
  if (!python || !script) return t.skip('packaged worker and dependencies not provided')
  let unexpectedExit = false
  const worker = await startRuntime({ python: path.resolve(python), script: path.resolve(script), onExit: () => { unexpectedExit = true } })
  try {
    assert.match(worker.url, /^http:\/\/127\.0\.0\.1:\d+$/)
    assert.match(worker.token, /^[0-9a-f]{64}$/)
    const body = { endpoint: 'http://127.0.0.1:1/v1/chat/completions', payload: { model: 'test', messages: [{ role: 'user', content: 'check' }] }, provider_key: '' }
    const denied = await fetch(worker.url + '/internal/v1/model-round', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
    })
    assert.equal(denied.status, 401)
  } finally {
    worker.stop()
  }

  const deadline = Date.now() + 4000
  let down = false
  while (!down && Date.now() < deadline) {
    try { await fetch(worker.url + '/healthz', { signal: AbortSignal.timeout(350) }) }
    catch { down = true }
    if (!down) await delay(100)
  }
  assert.equal(down, true)
  assert.equal(unexpectedExit, false)
})

test('missing interpreter returns an explicit startup failure', async t => {
  await assert.rejects(startRuntime({ python: 'aibot-nonexistent-python', script: path.join(__dirname, 'runtime-launcher.py') }), /ENOENT/)
})
