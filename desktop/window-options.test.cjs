const test = require('node:test')
const assert = require('node:assert/strict')
const { createWindowOptions } = require('./window-options.cjs')

test('Windows desktop window uses a transparent frameless surface', () => {
  const options = createWindowOptions({
    bounds: { x: 20, y: 30, width: 1280, height: 800 },
    minWidth: 760, minHeight: 520, iconPath: 'assets/aibot.ico', preloadPath: 'preload.cjs'
  })
  assert.equal(options.frame, false)
  assert.equal(options.transparent, true)
  assert.equal(options.backgroundColor, '#00000000')
  assert.equal(options.hasShadow, true)
  assert.equal(options.resizable, true)
  assert.equal(options.maximizable, true)
  assert.deepEqual({ x: options.x, y: options.y, width: options.width, height: options.height }, { x: 20, y: 30, width: 1280, height: 800 })
})

test('frameless renderer retains isolated and sandboxed preload context', () => {
  const options = createWindowOptions({
    bounds: { width: 1024, height: 768 },
    minWidth: 760, minHeight: 520, iconPath: 'assets/aibot.ico', preloadPath: 'preload.cjs'
  })
  assert.equal(options.webPreferences.preload, 'preload.cjs')
  assert.equal(options.webPreferences.contextIsolation, true)
  assert.equal(options.webPreferences.nodeIntegration, false)
  assert.equal(options.webPreferences.sandbox, true)
})
