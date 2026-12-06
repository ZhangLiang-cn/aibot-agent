/* CI fixture: test the installed Electron -> Java -> LangGraph -> provider chain. */
const assert = require('node:assert/strict')
const { createServer } = require('node:http')
const { once } = require('node:events')

async function main() {
  let calls = 0
  const fixture = createServer(async (req, res) => {
    if (req.method !== 'POST' || req.url !== '/v1/chat/completions') {
      res.writeHead(404).end()
      return
    }
    // This header is set by aibot-runtime/app.py. Java's old direct path deliberately
    // does not set it (which would make the success test fail).
    if (req.headers.accept !== 'text/event-stream' || req.headers.authorization !== 'Bearer installed-smoke-key') {
      res.writeHead(403).end()
      return
    }
    try {
      let buffer = ''
      for await (const piece of req) {
        buffer += piece
        if (buffer.length > 200_000) { res.writeHead(413).end(); return }
      }
      const { model, stream } = JSON.parse(buffer)
      assert.equal(stream, true)
      calls++
      res.writeHead(200, { 'Content-Type': 'text/event-stream' })
      const payload = { choices: [{ index: 0, delta: { content: 'installed chain ' + model }, finish_reason: null }] }
      res.write(`data: ${JSON.stringify(payload)}\n\n`)
      if (model !== 'truncated') {
        const finish = { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] }
        res.write(`data: ${JSON.stringify(finish)}\n\n`)
        res.write('data: [DONE]\n\n')
      }
      res.end()
    } catch {
      res.destroy()
    }
  })
  fixture.listen(0, '127.0.0.1')
  await once(fixture, 'listening')
  const api = 'http://127.0.0.1:18765'
  const provider = `http://127.0.0.1:${fixture.address().port}/v1`
  const created = []
  const eventPattern = name => new RegExp(`^event:\\s*${name}\\s*$`, 'm')
  async function post(route, body) {
    const response = await fetch(api + route, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body), signal: AbortSignal.timeout(30000)
    })
    const output = await response.text()
    assert.equal(response.ok, true, `${route}: ${response.status} ${output.slice(0, 300)}`)
    return route.endsWith('/stream') ? output : JSON.parse(output)
  }
  try {
    for (const model of ['expected', 'truncated']) {
      const modelRow = await post('/api/v1/models', {
        name: `Windows engine fixture ${model}`, provider: 'OpenAI 兼容接口',
        baseUrl: provider, model, apiKey: 'installed-smoke-key',
        temperature: 0.1, maxTokens: 20, enabled: true
      })
      created.push('/api/v1/models/' + modelRow.id)
      const agent = await post('/api/v1/agents', {
        name: `Windows verification ${model}`,
        systemPrompt: 'Reply to the Windows runtime test.',
        modelProfileId: modelRow.id
      })
      created.push('/api/v1/agents/' + agent.id)
      const stream = await post('/api/v1/chat/stream', { agentId: agent.id, message: 'verify installed runtime', mode: 'chat' })
      if (model === 'expected') {
        assert.match(stream, eventPattern('done'))
        assert.match(stream, /installed chain expected/)
        assert.doesNotMatch(stream, eventPattern('error'))
      } else {
        assert.match(stream, eventPattern('error'))
        assert.doesNotMatch(stream, eventPattern('done'))
      }
    }
    assert.equal(calls, 2)
    console.log('Installed LangGraph roundtrip and incomplete stream rejection passed.')
  } finally {
    for (const addr of created.reverse()) {
      await fetch(api + addr, { method: 'DELETE', signal: AbortSignal.timeout(3000) }).catch(() => {})
    }
    fixture.close()
  }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
