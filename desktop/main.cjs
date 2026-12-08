const { app, BrowserWindow, dialog, Menu, Tray, nativeImage, shell, screen, ipcMain, Notification, safeStorage } = require('electron')
const { spawn } = require('node:child_process')
const { createWindowOptions } = require('./window-options.cjs')
const { startRuntime, backendRuntimeEnv } = require('./langgraph-runtime.cjs')
const { startOffice, backendOfficeEnv } = require('./office-runtime.cjs')
const { createVault, openVaultBroker } = require('./credential_vault.cjs')
const fs = require('node:fs')
const path = require('node:path')

const PORT = 18765
const BASE_URL = `http://127.0.0.1:${PORT}`
let mainWindow = null
let backendProcess = null
let backendLog = null
let isQuitting = false
let tray = null
let windowSaveTimer = null
let exitDialogOpen = false
let modelRuntime = null
let modelRuntimeReason = ''
let officeRuntime = null
let officeVault = null
let officeRuntimeReason = ''
const JAVA = process.platform === 'win32' ? 'java.exe' : 'java'


function settingsFile() {
  return path.join(app.getPath('userData'), 'desktop-settings.json')
}

function readDesktopSettings() {
  const defaults = {
    fontSize: 15,
    uiScale: 100,
    density: 'comfortable',
    theme: 'system',
    fontFamily: 'system',
    highContrast: false,
    reduceMotion: false,
    notificationsEnabled: true,
    taskNotifications: true,
    errorNotifications: true,
    defaultPage: 'home',
    confirmBeforeQuit: true,
    windowPreset: 'auto',
    rememberWindowSize: true,
    closeToTray: true,
    startOnLogin: false,
    workspacePath: ''
  }
  try {
    const saved = JSON.parse(fs.readFileSync(settingsFile(), 'utf8'))
    return { ...defaults, ...saved }
  } catch {
    return defaults
  }
}

function writeDesktopSettings(patch) {
  const current = readDesktopSettings()
  const allowed = ['fontSize', 'uiScale', 'density', 'theme', 'fontFamily', 'highContrast', 'reduceMotion', 'notificationsEnabled', 'taskNotifications', 'errorNotifications', 'defaultPage', 'confirmBeforeQuit', 'windowPreset', 'rememberWindowSize', 'closeToTray', 'startOnLogin', 'workspacePath', 'windowBounds']
  for (const key of allowed) {
    if (Object.prototype.hasOwnProperty.call(patch || {}, key)) current[key] = patch[key]
  }
  current.fontSize = Math.max(12, Math.min(20, Number(current.fontSize) || 15))
  current.uiScale = Math.max(80, Math.min(120, Number(current.uiScale) || 100))
  if (!['compact', 'comfortable'].includes(current.density)) current.density = 'comfortable'
  if (!['system', 'light', 'dark'].includes(current.theme)) current.theme = 'system'
  if (!['system', 'microsoft', 'segoe'].includes(current.fontFamily)) current.fontFamily = 'system'
  if (!['home', 'chat', 'tools', 'tasks', 'library', 'memory'].includes(current.defaultPage)) current.defaultPage = 'home'
  current.highContrast = !!current.highContrast
  current.reduceMotion = !!current.reduceMotion
  current.notificationsEnabled = current.notificationsEnabled !== false
  current.taskNotifications = current.taskNotifications !== false
  current.errorNotifications = current.errorNotifications !== false
  current.confirmBeforeQuit = current.confirmBeforeQuit !== false
  fs.mkdirSync(path.dirname(settingsFile()), { recursive: true })
  fs.writeFileSync(settingsFile(), JSON.stringify(current, null, 2), 'utf8')
  if (process.platform !== 'linux') app.setLoginItemSettings({ openAtLogin: !!current.startOnLogin })
  return current
}

function initialWindowBounds() {
  const area = screen.getPrimaryDisplay().workArea
  const settings = readDesktopSettings()
  const defaults = {
    width: Math.min(1440, Math.round(area.width * 0.92)),
    height: Math.min(920, Math.round(area.height * 0.90))
  }
  let bounds = { ...defaults }
  const presets = {
    '1024x768': [1024, 768],
    '1280x800': [1280, 800],
    '1440x900': [1440, 900],
    '1600x900': [1600, 900]
  }
  if (settings.rememberWindowSize && settings.windowBounds && settings.windowPreset === 'auto') {
    bounds = { ...bounds, ...settings.windowBounds }
  } else if (presets[settings.windowPreset]) {
    bounds = { width: Math.min(presets[settings.windowPreset][0], area.width), height: Math.min(presets[settings.windowPreset][1], area.height) }
  }
  const minWidth = Math.min(760, area.width)
  const minHeight = Math.min(520, area.height)
  bounds.width = Math.max(minWidth, Math.min(area.width, Math.round(bounds.width)))
  bounds.height = Math.max(minHeight, Math.min(area.height, Math.round(bounds.height)))
  bounds.x = Math.max(area.x, Math.min(area.x + area.width - bounds.width, Math.round(bounds.x ?? area.x + (area.width - bounds.width) / 2)))
  bounds.y = Math.max(area.y, Math.min(area.y + area.height - bounds.height, Math.round(bounds.y ?? area.y + (area.height - bounds.height) / 2)))
  return bounds
}

function saveWindowBounds() {
  if (!mainWindow || mainWindow.isDestroyed() || mainWindow.isMaximized() || mainWindow.isMinimized()) return
  const settings = readDesktopSettings()
  if (!settings.rememberWindowSize || settings.windowPreset !== 'auto') return
  const bounds = mainWindow.getBounds()
  writeDesktopSettings({ windowBounds: bounds })
}

function setWindowPreset(preset) {
  const settings = writeDesktopSettings({ windowPreset: preset })
  if (!mainWindow || mainWindow.isDestroyed()) return settings
  if (preset === 'maximized') {
    mainWindow.maximize()
  } else {
    if (mainWindow.isMaximized()) mainWindow.unmaximize()
    const area = screen.getPrimaryDisplay().workArea
    const presets = {
      '1024x768': [1024, 768],
      '1280x800': [1280, 800],
      '1440x900': [1440, 900],
      '1600x900': [1600, 900]
    }
    const sizes = presets[preset] || [Math.min(1440, Math.round(area.width * 0.92)), Math.min(920, Math.round(area.height * 0.90))]
    const minWidth = Math.min(760, area.width)
    const minHeight = Math.min(520, area.height)
    const width = Math.max(minWidth, Math.min(area.width, sizes[0]))
    const height = Math.max(minHeight, Math.min(area.height, sizes[1]))
    mainWindow.setBounds({ x: Math.round(area.x + (area.width - width) / 2), y: Math.round(area.y + (area.height - height) / 2), width, height })
  }
  return settings
}

ipcMain.handle('aibot:desktop:get-settings', () => readDesktopSettings())
ipcMain.handle('aibot:desktop:save-settings', (_event, patch) => writeDesktopSettings(patch))
ipcMain.handle('aibot:desktop:show-notification', (_event, payload) => {
  const settings = readDesktopSettings()
  if (!settings.notificationsEnabled || !Notification.isSupported()) return false
  const title = String(payload?.title || 'AIBOT Agent').replace(/[\\r\\n]+/g, ' ').slice(0, 80)
  const body = String(payload?.body || '').replace(/[\\r\\n]+/g, ' ').slice(0, 220)
  const notification = new Notification({ title, body })
  notification.on('click', showWindow)
  notification.show()
  return true
})
ipcMain.handle('aibot:desktop:set-window-preset', (_event, preset) => setWindowPreset(preset))
ipcMain.handle('aibot:desktop:window:get-state', () => ({ isMaximized: !!mainWindow?.isMaximized() }))
ipcMain.handle('aibot:desktop:window:minimize', () => { if (!mainWindow || mainWindow.isDestroyed()) return false; mainWindow.minimize(); return true })
ipcMain.handle('aibot:desktop:window:toggle-maximize', () => { if (!mainWindow || mainWindow.isDestroyed()) return { isMaximized: false }; if (mainWindow.isMaximized()) mainWindow.unmaximize(); else mainWindow.maximize(); return { isMaximized: mainWindow.isMaximized() } })
ipcMain.handle('aibot:desktop:window:close', () => { if (!mainWindow || mainWindow.isDestroyed()) return false; mainWindow.close(); return true })
ipcMain.handle('aibot:desktop:open-data-folder', () => shell.openPath(path.join(app.getPath('userData'), 'data')))
ipcMain.handle('aibot:desktop:open-logs-folder', () => shell.openPath(path.join(app.getPath('userData'), 'logs')))
ipcMain.handle('aibot:desktop:get-paths', () => ({
  userData: app.getPath('userData'),
  data: path.join(app.getPath('userData'), 'data'),
  logs: path.join(app.getPath('userData'), 'logs'),
  workspace: readDesktopSettings().workspacePath
}))
ipcMain.handle('aibot:desktop:choose-workspace', async () => {
  const result = await dialog.showOpenDialog(mainWindow, { properties: ['openDirectory', 'createDirectory'] })
  if (result.canceled || !result.filePaths[0]) return null
  return writeDesktopSettings({ workspacePath: result.filePaths[0] }).workspacePath
})

app.setName('AIBOT Agent')
app.setAppUserModelId('com.aibot.agent')
const hasLock = app.requestSingleInstanceLock()
if (!hasLock) app.quit()

app.on('second-instance', showWindow)

function resourcePath(...parts) {
  return app.isPackaged
    ? path.join(process.resourcesPath, ...parts)
    : path.join(__dirname, ...parts)
}

function writeBackendLog(chunk) {
  if (backendLog && !backendLog.destroyed && !backendLog.writableEnded) {
    backendLog.write(chunk)
  }
}

function startBackend() {
  const dataDir = path.join(app.getPath('userData'), 'data')
  const logDir = path.join(app.getPath('userData'), 'logs')
  fs.mkdirSync(dataDir, { recursive: true })
  fs.mkdirSync(logDir, { recursive: true })
  backendLog = fs.createWriteStream(path.join(logDir, 'backend.log'), { flags: 'a' })
  backendLog.on('error', error => console.error('[launcher] Log stream error:', error))
  if (app.isPackaged) writeBackendLog(modelRuntime ? '[launcher] LangGraph ready\n' : `[launcher] Java compatibility: ${modelRuntimeReason}\n`)

  const javaExecutable = app.isPackaged
    ? resourcePath('jre', 'bin', JAVA)
    : (process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', JAVA) : 'java')
  const jarPath = resourcePath('backend', 'aibot-agent-server.jar')

  if (app.isPackaged && (!fs.existsSync(javaExecutable) || !fs.existsSync(jarPath))) {
    throw new Error('安装目录中的 Java 运行环境或服务端程序不完整，请重新安装。')
  }

  backendProcess = spawn(javaExecutable, [
    '-Dfile.encoding=UTF-8',
    '-Djava.net.useSystemProxies=true',
    '-Djava.awt.headless=false',
    `-Dserver.port=${PORT}`,
    '-jar',
    jarPath
  ], {
    windowsHide: true,
    env: {
      ...backendOfficeEnv(app.isPackaged ? backendRuntimeEnv(process.env, modelRuntime) : process.env, officeRuntime),
      AIBOT_DATA_DIR: dataDir,
      SERVER_PORT: String(PORT),
      JAVA_TOOL_OPTIONS: '-Dfile.encoding=UTF-8'
    },
    // Spawn only accepts stdio modes/file descriptors here. Keep the log WriteStream
    // in the parent process and forward child output through ordinary pipes.
    stdio: ['ignore', 'pipe', 'pipe']
  })

  backendProcess.stdout?.on('data', chunk => writeBackendLog(chunk))
  backendProcess.stderr?.on('data', chunk => writeBackendLog(chunk))

  backendProcess.on('error', error => {
    writeBackendLog(`\n[launcher] Backend process error: ${error.message}\n`)
  })
  backendProcess.on('exit', (code, signal) => {
    writeBackendLog(`\n[launcher] Backend exited: code=${code}, signal=${signal}\n`)
    if (!isQuitting && mainWindow && !mainWindow.isDestroyed()) {
      dialog.showErrorBox('AIBOT Agent 服务已停止', '本地服务意外退出。可以查看应用数据目录中的 logs/backend.log。')
    }
  })
}

async function waitForBackend() {
  const deadline = Date.now() + 90000
  let lastError = null
  while (Date.now() < deadline) {
    if (backendProcess && backendProcess.exitCode !== null) {
      throw new Error('本地服务启动失败，请查看 logs/backend.log。')
    }
    try {
      const response = await fetch(`${BASE_URL}/api/v1/system/status`, { signal: AbortSignal.timeout(1800) })
      if (response.ok) {
        const data = await response.json()
        if (data.product === 'AIBOT Agent') return
      }
    } catch (error) {
      lastError = error
    }
    await new Promise(resolve => setTimeout(resolve, 650))
  }
  throw new Error(`等待本地服务启动超时。 ${lastError?.message || ''} 请查看 logs/backend.log。`)
}

function sendWindowState() {
  if (!mainWindow || mainWindow.isDestroyed()) return
  const contents = mainWindow.webContents
  if (!contents.isDestroyed()) contents.send('aibot:desktop:window-state', { isMaximized: mainWindow.isMaximized() })
}

function showWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) {
    createWindow()
    return
  }
  if (mainWindow.isMinimized()) mainWindow.restore()
  mainWindow.show()
  mainWindow.focus()
}

function openSettingsFromTray() {
  showWindow()
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.executeJavaScript(
      "window.dispatchEvent(new CustomEvent('aibot:navigate', { detail: 'settings' }))"
    ).catch(() => {})
  }
}

function appIconPath() {
  if (process.platform === 'win32') return app.isPackaged ? resourcePath('aibot.ico') : resourcePath('assets', 'aibot-app-icon.ico')
  return app.isPackaged ? resourcePath('aibot-tray.png') : resourcePath('assets','aibot-tray.png')
}

function requestQuit() {
  if (isQuitting || exitDialogOpen) return
  const settings = readDesktopSettings()
  if (!settings.confirmBeforeQuit) {
    isQuitting = true
    app.quit()
    return
  }
  exitDialogOpen = true
  const options = {
    type: 'question',
    title: '退出 AIBOT Agent',
    message: '确定完全退出 AIBOT Agent？',
    detail: '退出后，本地任务调度和电脑控制服务也会停止。',
    buttons: ['退出程序', '继续使用'],
    defaultId: 1,
    cancelId: 1,
    noLink: true
  }
  const owner = mainWindow && !mainWindow.isDestroyed() && mainWindow.isVisible() ? mainWindow : null
  const prompt = owner ? dialog.showMessageBox(owner, options) : dialog.showMessageBox(options)
  prompt.then(({ response }) => {
    exitDialogOpen = false
    if (response === 0) {
      isQuitting = true
      app.quit()
    }
  }).catch(() => { exitDialogOpen = false })
}

function setTrayMenu() {
  if (!tray) return
  tray.setToolTip(modelRuntimeReason ? 'AIBOT Agent · 运行时异常或兼容模式' : 'AIBOT Agent')
  const reasons = [modelRuntimeReason, officeRuntimeReason].filter(Boolean)
  const modeItems = reasons.length ? [...reasons.map(label=>({label,enabled:false})),{type:'separator'}] : []
  tray.setContextMenu(Menu.buildFromTemplate([
    ...modeItems,
    { label: '打开 AIBOT Agent', click: showWindow },
    { label: '设置', click: openSettingsFromTray },
    { type: 'separator' },
    { label: '退出 AIBOT Agent', click: requestQuit }
  ]))
}

async function startOfficeRuntime() {
  const root = app.isPackaged ? resourcePath('office') : path.resolve(__dirname,'..','office-workstation')
  if (!fs.existsSync(path.join(root,'app','main.py'))) return
  const bundled = process.platform==='win32' ? path.join(root,'python','python.exe') : path.join(root,'python','bin','python3')
  if (app.isPackaged && !fs.existsSync(bundled)) {
    officeRuntimeReason = '办公运行时未随此安装包提供'
    return
  }
  const python = app.isPackaged ? bundled : process.env.AIBOT_OFFICE_PYTHON || (process.platform==='win32'?'python':'python3')
  const script = app.isPackaged ? path.join(root,'office-launcher.py') : path.join(__dirname,'office-launcher.py')
  const dataDir = path.join(app.getPath('userData'),'data','office')
  try {
    officeVault = await openVaultBroker(createVault(path.join(app.getPath('userData'),'office-model-credentials'),safeStorage)).catch(()=>null)
    officeRuntime = await startOffice({python,script,root,dataDir,vault:officeVault,nodeExecutable:process.execPath,onExit(){
      if(isQuitting)return
      officeRuntimeReason='办公运行时已停止，请重启应用'
      setTrayMenu()
    }})
  } catch {
    officeVault?.close()
    officeVault=null
    officeRuntimeReason='办公运行时启动失败，请检查完整安装包'
  }
}

async function startPackagedRuntime() {
  if (!app.isPackaged) return
  if (process.env.AIBOT_DESKTOP_DISABLE_LANGGRAPH === '1') {
    modelRuntimeReason = '已手动启用 Java 兼容模式'
    return
  }
  let python = process.platform==='win32' ? resourcePath('langgraph', 'python.exe') : resourcePath('langgraph','bin','python3')
  let script = resourcePath('langgraph', 'runtime-launcher.py')
  if (!fs.existsSync(python)) {
    python = process.platform==='win32' ? resourcePath('office','python','python.exe') : resourcePath('office','python','bin','python3')
    script = resourcePath('office','agent-runtime','runtime-launcher.py')
  }
  if (!fs.existsSync(python) || !fs.existsSync(script)) {
    modelRuntimeReason = '安装包缺少 LangGraph，已启用 Java 兼容模式'
    return
  }
  try {
    modelRuntime = await startRuntime({ python, script, onExit() {
      if (isQuitting) return
      modelRuntimeReason = 'LangGraph 已停止，请重启应用'
      setTrayMenu()
      writeBackendLog('[launcher] LangGraph stopped after startup; no automatic retry or fallback\n')
      dialog.showMessageBox({
        type: 'warning', title: 'LangGraph 已停止',
        message: '请退出并重启 AIBOT Agent 后再发起新对话。未自动切换或重试本轮请求。'
      }).catch(() => {})
    } })
  } catch (error) {
    const reasons = {
      START_TIMEOUT: '启动超时', START_EXIT: '进程启动时退出',
      START_HEALTH: '本地健康检查失败', ENOENT: '运行文件不可用', EACCES: '进程无法启动'
    }
    modelRuntimeReason = `LangGraph ${reasons[error.code] || '启动失败'}，已启用 Java 兼容模式`
  }
}

function createTray() {
  if (tray) return
  const iconPath = appIconPath()
  const icon = fs.existsSync(iconPath)
    ? nativeImage.createFromPath(iconPath)
    : nativeImage.createFromDataURL('data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAYAAAAf8/9hAAAAIUlEQVQ4T2NkYGD4z0AEYBxVSFUBCjAqQ0YwGg0AAE0AAf3f3n0AAAAASUVORK5CYII=')
  tray = new Tray(icon)
  setTrayMenu()
  tray.on('click', showWindow)
  tray.on('double-click', showWindow)
}

function createWindow() {
  const bounds = initialWindowBounds()
  mainWindow = new BrowserWindow(createWindowOptions({
    bounds,
    minWidth: Math.min(760, screen.getPrimaryDisplay().workArea.width),
    minHeight: Math.min(520, screen.getPrimaryDisplay().workArea.height),
    iconPath: appIconPath(),
    preloadPath: path.join(__dirname, 'preload.cjs')
  }))

  mainWindow.once('ready-to-show', () => {
    if (readDesktopSettings().windowPreset === 'maximized') mainWindow.maximize()
    mainWindow.show()
    sendWindowState()
  })
  mainWindow.on('maximize', sendWindowState)
  mainWindow.on('unmaximize', sendWindowState)
  mainWindow.on('restore', sendWindowState)
  mainWindow.webContents.on('did-finish-load', sendWindowState)
  mainWindow.on('resize', () => { clearTimeout(windowSaveTimer); windowSaveTimer = setTimeout(saveWindowBounds, 350) })
  mainWindow.on('move', () => { clearTimeout(windowSaveTimer); windowSaveTimer = setTimeout(saveWindowBounds, 350) })
  mainWindow.on('close', event => {
    if (isQuitting) return
    const settings = readDesktopSettings()
    if (settings.closeToTray && tray) {
      event.preventDefault()
      mainWindow.hide()
      return
    }
    if (settings.confirmBeforeQuit) {
      event.preventDefault()
      requestQuit()
      return
    }
    isQuitting = true
    app.quit()
  })
  mainWindow.on('closed', () => { mainWindow = null })
  mainWindow.webContents.setWindowOpenHandler(({url}) => {
    try {
      const target = new URL(url)
      if (target.protocol === 'https:' && ['github.com','skills.sh','www.skills.sh','registry.modelcontextprotocol.io'].includes(target.hostname) && !target.username && !target.password) {
        shell.openExternal(target.href).catch(error => console.error('打开来源失败', error))
      }
    } catch {}
    return { action: 'deny' }
  })
  mainWindow.loadURL(BASE_URL)
}

app.whenReady().then(async () => {
  try {
    try { createTray() } catch { tray = null }
    if (process.env.AIBOT_DEV_SERVER === '1' && !app.isPackaged) {
      createWindow()
      mainWindow.loadURL('http://127.0.0.1:5173')
      return
    }
    await Promise.all([startPackagedRuntime(), startOfficeRuntime()])
    if (isQuitting) return
    setTrayMenu()
    startBackend()
    await waitForBackend()
    createWindow()
    if (modelRuntimeReason && !process.env.AIBOT_DESKTOP_DISABLE_LANGGRAPH) {
      dialog.showMessageBox({
        type: 'warning', title: 'AIBOT Agent 运行时',
        message: modelRuntimeReason,
        detail: '现有会话和配置不会更改。可重新安装完整安装包后重试。'
      }).catch(() => {})
    }
  } catch (error) {
    dialog.showErrorBox('AIBOT Agent 启动失败', error.message)
    app.quit()
  }
})

app.on('activate', showWindow)

app.on('before-quit', () => {
  isQuitting = true
  tray?.destroy()
  tray = null
  if (backendProcess && !backendProcess.killed) {
    backendProcess.kill()
  }
  modelRuntime?.stop()
  officeRuntime?.stop()
  officeVault?.close()
  backendLog?.end()
})

app.on('window-all-closed', () => {
  if (!tray && process.platform !== 'darwin') app.quit()
})
