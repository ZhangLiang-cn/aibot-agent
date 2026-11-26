# AIBOT Agent Windows 桌面端

Windows 桌面客户端使用 Electron 原生窗口承载本地控制台，并在后台启动内置 Java 服务端。窗口关闭默认隐藏到系统托盘；托盘菜单可打开、进入设置或明确退出。

## 本地开发

1. 安装 Node.js 22、Java 25 和 Maven 3.9+。
2. 在 `web` 目录执行 `npm install`，再执行 `npm run dev`。
3. 在仓库根目录执行 `mvn -pl aibot-agent-server -am spring-boot:run`。
4. 在 `desktop` 目录执行 `npm install`，再设置 `AIBOT_DEV_SERVER=1` 并运行 Electron。

## Windows 安装包

GitHub Actions 的 Windows 构建任务会：
- 构建 Vue 前端并嵌入 Spring Boot 静态资源。
- 构建服务端可执行 JAR。
- 使用 JDK 25 的 jlink 生成内置 Java 运行时。
- 使用 electron-builder 生成 x64 NSIS 安装程序。

安装包不要求用户另行安装 Java、Node.js、Maven、MySQL 或 Docker。应用数据保存在当前 Windows 用户的应用数据目录中，卸载时默认保留数据。
