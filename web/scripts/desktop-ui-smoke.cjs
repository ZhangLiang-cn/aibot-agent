const { chromium } = require('playwright')
const fs = require('node:fs/promises')
const path = require('node:path')

const baseURL = process.env.AIBOT_UI_URL || 'http://127.0.0.1:18765'
const outputDir = path.resolve(process.cwd(), '../artifacts/aibot-ui')
const cases = [
  { width: 1024, height: 768, dpr: 1 },
  { width: 1280, height: 720, dpr: 1 },
  { width: 1366, height: 768, dpr: 1 },
  { width: 1920, height: 1080, dpr: 1 },
  { width: 2560, height: 1440, dpr: 1 },
  { width: 820, height: 600, dpr: 1 },
  { width: 1366, height: 768, dpr: 1.25 },
  { width: 1366, height: 768, dpr: 1.5 }
]

async function inspectLayout(page, label, width) {
  const metrics = await page.evaluate(() => {
    const root = document.documentElement
    const app = document.querySelector('.app-shell')
    const main = document.querySelector('.main-area')
    const content = document.querySelector('.page-content')
    return {
      viewportWidth: window.innerWidth,
      rootScrollWidth: root.scrollWidth,
      appScrollWidth: app?.scrollWidth ?? 0,
      mainClientWidth: main?.clientWidth ?? 0,
      mainScrollWidth: main?.scrollWidth ?? 0,
      contentClientWidth: content?.clientWidth ?? 0,
      contentScrollWidth: content?.scrollWidth ?? 0,
      rootFontSize: getComputedStyle(root).fontSize,
      devicePixelRatio: window.devicePixelRatio
    }
  })
  const offenders = ['rootScrollWidth', 'appScrollWidth', 'mainScrollWidth']
    .filter(key => metrics[key] > width + 2)
  if (offenders.length) {
    throw new Error(`${label}: horizontal overflow at ${width}px: ${offenders.map(key => key + '=' + metrics[key]).join(', ')}`)
  }
  return metrics
}

async function main() {
  await fs.mkdir(outputDir, { recursive: true })
  const browser = await chromium.launch({ headless: true })
  const report = []
  try {
    for (const item of cases) {
      const context = await browser.newContext({
        viewport: { width: item.width, height: item.height },
        deviceScaleFactor: item.dpr
      })
      const page = await context.newPage()
      const suffix = `${item.width}x${item.height}-dpr${String(item.dpr).replace('.', '_')}`
      await page.goto(baseURL, { waitUntil: 'domcontentloaded', timeout: 30000 })
      await page.waitForSelector('.aibot-home', { timeout: 20000 })
      await page.evaluate(() => document.fonts?.ready)
      await page.screenshot({ path: path.join(outputDir, `home-${suffix}.png`) })
      const home = await inspectLayout(page, 'home', item.width)

      await page.locator('.sidebar-bottom .nav-item').click()
      await page.waitForSelector('.settings-layout', { timeout: 10000 })
      await page.locator('.settings-nav button').filter({ hasText: '外观与显示' }).click()
      await page.waitForSelector('.settings-section input[type="range"][min="12"][max="20"]', { timeout: 10000 })
      await page.screenshot({ path: path.join(outputDir, `settings-${suffix}.png`) })
      const settings = await inspectLayout(page, 'settings', item.width)

      const fontBefore = await page.evaluate(() => getComputedStyle(document.documentElement).fontSize)
      await page.locator('.settings-section input[type="range"][min="12"][max="20"]').evaluate(el => {
        el.value = '18'
        el.dispatchEvent(new Event('input', { bubbles: true }))
        el.dispatchEvent(new Event('change', { bubbles: true }))
      })
      await page.waitForFunction(() => getComputedStyle(document.documentElement).fontSize === '18px')
      const fontAfter = await page.evaluate(() => getComputedStyle(document.documentElement).fontSize)
      if (parseFloat(fontAfter) <= parseFloat(fontBefore)) {
        throw new Error(`font-size setting did not update root typography at ${suffix}: ${fontBefore} -> ${fontAfter}`)
      }

      report.push({
        viewport: `${item.width}x${item.height}`,
        deviceScaleFactor: item.dpr,
        home,
        settings,
        fontScaleBefore: fontBefore,
        fontScaleAfter: fontAfter,
        result: 'passed'
      })
      await context.close()
    }
  } finally {
    await browser.close()
  }
  await fs.writeFile(path.join(outputDir, 'ui-smoke-report.json'), JSON.stringify(report, null, 2), 'utf8')
  process.stdout.write(`AIBOT UI smoke passed: ${report.length} viewport/DPI cases. Screenshots: ${outputDir}\n`)
}

main().catch(error => {
  console.error(error)
  process.exitCode = 1
})
