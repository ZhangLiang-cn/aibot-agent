function createWindowOptions({ bounds, minWidth, minHeight, iconPath, preloadPath }) {
  return {
    ...bounds,
    minWidth,
    minHeight,
    show: false,
    title: 'AIBOT Agent',
    icon: iconPath,
    frame: false,
    transparent: true,
    backgroundColor: '#00000000',
    hasShadow: true,
    resizable: true,
    maximizable: true,
    minimizable: true,
    closable: true,
    autoHideMenuBar: true,
    webPreferences: {
      preload: preloadPath,
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  }
}

module.exports = { createWindowOptions }
