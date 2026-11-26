const { app, BrowserWindow, dialog, Menu, Tray, nativeImage, shell } = require('electron')
const { spawn } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')

const PORT = 18765
const BASE_URL = `http://127.0.0.1:${PORT}`
let mainWindow = null
let backendProcess = null
let backendLog = null
let isQuitting = false
let tray = null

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

  const javaExecutable = app.isPackaged
    ? resourcePath('jre', 'bin', 'java.exe')
    : (process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java.exe') : 'java')
  const jarPath = resourcePath('backend', 'aibot-agent-server.jar')

  if (app.isPackaged && (!fs.existsSync(javaExecutable) || !fs.existsSync(jarPath))) {
    throw new Error('安装目录中的 Java 运行环境或服务端程序不完整，请重新安装。')
  }

  backendProcess = spawn(javaExecutable, [
    '-Dfile.encoding=UTF-8',
    '-Djava.net.useSystemProxies=true',
    `-Dserver.port=${PORT}`,
    '-jar',
    jarPath
  ], {
    windowsHide: true,
    env: {
      ...process.env,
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

function createTray() {
  if (tray) return
  const iconPath = resourcePath('aibot-tray.png')
  const icon = fs.existsSync(iconPath)
    ? nativeImage.createFromPath(iconPath)
    : nativeImage.createFromDataURL('data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAYAAAAf8/9hAAAAIUlEQVQ4T2NkYGD4z0AEYBxVSFUBCjAqQ0YwGg0AAE0AAf3f3n0AAAAASUVORK5CYII=')
  tray = new Tray(icon)
  tray.setToolTip('AIBOT Agent')
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: '打开 AIBOT Agent', click: showWindow },
    { label: '设置', click: openSettingsFromTray },
    { type: 'separator' },
    { label: '退出 AIBOT Agent', click: () => { isQuitting = true; app.quit() } }
  ]))
  tray.on('click', showWindow)
  tray.on('double-click', showWindow)
}

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 920,
    minWidth: 1024,
    minHeight: 700,
    show: false,
    title: 'AIBOT Agent',
    icon: resourcePath('aibot.ico'),
    backgroundColor: '#f4f7fb',
    autoHideMenuBar: true,
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  })

  mainWindow.once('ready-to-show', () => mainWindow.show())
  mainWindow.on('close', event => {
    if (!isQuitting) {
      event.preventDefault()
      mainWindow.hide()
    }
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
    createTray()
    if (process.env.AIBOT_DEV_SERVER === '1' && !app.isPackaged) {
      createWindow()
      mainWindow.loadURL('http://127.0.0.1:5173')
      return
    }
    startBackend()
    await waitForBackend()
    createWindow()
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
  backendLog?.end()
})

app.on('window-all-closed', () => {
  // The process remains alive in the Windows notification area until the user exits explicitly.
})
