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
    const context = document.querySelector('.context-panel')
    return {
      viewportWidth: window.innerWidth,
      rootScrollWidth: root.scrollWidth,
      appScrollWidth: app?.scrollWidth ?? 0,
      mainClientWidth: main?.clientWidth ?? 0,
      mainScrollWidth: main?.scrollWidth ?? 0,
      contentClientWidth: content?.clientWidth ?? 0,
      contentScrollWidth: content?.scrollWidth ?? 0,
      contextVisible: !!context,
      contextWidth: context?.getBoundingClientRect().width ?? 0,
      rootFontSize: getComputedStyle(root).fontSize,
      devicePixelRatio: window.devicePixelRatio
    }
  })
  const offenders = ['rootScrollWidth', 'appScrollWidth', 'mainScrollWidth', 'contentScrollWidth']
    .filter(key => metrics[key] > (key === 'contentScrollWidth' ? metrics.contentClientWidth : width) + 2)
  if (offenders.length) {
    throw new Error(`${label}: horizontal overflow at ${width}px: ${offenders.map(key => key + '=' + metrics[key]).join(', ')}`)
  }
  return metrics
}

async function goTo(page, id, selector, width) {
  await page.locator(`.sidebar [data-page="${id}"]`).click()
  await page.waitForSelector(selector, { timeout: 12000 })
  return inspectLayout(page, id, width)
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

      const autoCollapsed = item.width <= 1180
      if (autoCollapsed) {
        await page.waitForFunction(() => document.querySelector('.app-shell')?.classList.contains('sidebar-collapsed'))
      } else {
        await page.locator('.sidebar-toggle').click()
        if (!(await page.locator('.app-shell').evaluate(el => el.classList.contains('sidebar-collapsed')))) {
          throw new Error(`sidebar collapse did not apply at ${suffix}`)
        }
        await page.locator('.sidebar-toggle').click()
      }

      await page.locator('.context-panel-toggle').click()
      await page.waitForSelector('.context-panel', { timeout: 8000 })
      await page.screenshot({ path: path.join(outputDir, `context-${suffix}.png`) })
      const contextPanel = await inspectLayout(page, 'context panel', item.width)
      await page.locator('.context-panel-close').click()
      await page.waitForSelector('.context-panel', { state: 'detached', timeout: 8000 })

      const chat = await goTo(page, 'chat', '.chat-layout', item.width)
      const tasks = await goTo(page, 'tasks', '.task-history', item.width)
      const tools = await goTo(page, 'tools', '.capability-tabs', item.width)
      const library = await goTo(page, 'library', '.library-list', item.width)
      const memory = await goTo(page, 'memory', '.memory-list', item.width)
      const settings = await goTo(page, 'settings', '.settings-layout', item.width)

      await page.locator('.settings-nav button').filter({ hasText: '通知与提醒' }).click()
      await page.waitForSelector('.settings-section input[type="checkbox"]', { timeout: 8000 })
      const notificationSettingsVisible = await page.locator('.settings-section').innerText()
      if (!notificationSettingsVisible.includes('系统通知') || !notificationSettingsVisible.includes('任务成功完成')) {
        throw new Error(`notification settings are incomplete at ${suffix}`)
      }

      await page.locator('.settings-nav button').filter({ hasText: '外观与显示' }).click()
      await page.waitForSelector('.settings-section input[type="range"][min="12"][max="20"]', { timeout: 8000 })
      await page.screenshot({ path: path.join(outputDir, `settings-${suffix}.png`) })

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

      const themeSelect = page.locator('.settings-section select').nth(1)
      await themeSelect.selectOption('dark')
      await page.waitForFunction(() => document.body.dataset.theme === 'dark')
      await page.screenshot({ path: path.join(outputDir, `settings-dark-${suffix}.png`) })
      await page.locator('.context-panel-toggle').click()
      await page.waitForSelector('.context-panel', { timeout: 8000 })
      await page.screenshot({ path: path.join(outputDir, `context-dark-${suffix}.png`) })
      const darkContext = await inspectLayout(page, 'dark context panel', item.width)
      await page.locator('.context-panel-close').click()
      await themeSelect.selectOption('light')
      await page.waitForFunction(() => document.body.dataset.theme === 'light')

      report.push({
        viewport: `${item.width}x${item.height}`,
        deviceScaleFactor: item.dpr,
        home,
        contextPanel,
        routes: { chat, tasks, tools, library, memory, settings },
        fontScaleBefore: fontBefore,
        fontScaleAfter: fontAfter,
        notificationSettingsVisible: true,
        themeToggle: 'passed',
        darkContext,
        result: 'passed'
      })
      await context.close()
    }
  } finally {
    await browser.close()
  }
  await fs.writeFile(path.join(outputDir, 'ui-smoke-report.json'), JSON.stringify(report, null, 2), 'utf8')
  process.stdout.write(`AIBOT UI smoke passed: ${report.length} viewport/DPI cases and 6 application routes. Screenshots: ${outputDir}\\n`)
}

main().catch(error => {
  console.error(error)
  process.exitCode = 1
})
