const { contextBridge, ipcRenderer } = require('electron')

contextBridge.exposeInMainWorld('aibotDesktop', Object.freeze({
  getSettings: () => ipcRenderer.invoke('aibot:desktop:get-settings'),
  saveSettings: patch => ipcRenderer.invoke('aibot:desktop:save-settings', patch),
  showNotification: payload => ipcRenderer.invoke('aibot:desktop:show-notification', payload),
  setWindowPreset: preset => ipcRenderer.invoke('aibot:desktop:set-window-preset', preset),
  getWindowState: () => ipcRenderer.invoke('aibot:desktop:window:get-state'),
  minimizeWindow: () => ipcRenderer.invoke('aibot:desktop:window:minimize'),
  toggleMaximize: () => ipcRenderer.invoke('aibot:desktop:window:toggle-maximize'),
  closeWindow: () => ipcRenderer.invoke('aibot:desktop:window:close'),
  onWindowStateChange: callback => {
    if (typeof callback !== 'function') return () => {}
    const listener = (_event, state) => callback(state)
    ipcRenderer.on('aibot:desktop:window-state', listener)
    return () => ipcRenderer.removeListener('aibot:desktop:window-state', listener)
  },
  openDataFolder: () => ipcRenderer.invoke('aibot:desktop:open-data-folder'),
  openLogsFolder: () => ipcRenderer.invoke('aibot:desktop:open-logs-folder'),
  getPaths: () => ipcRenderer.invoke('aibot:desktop:get-paths'),
  chooseWorkspace: () => ipcRenderer.invoke('aibot:desktop:choose-workspace')
}))
