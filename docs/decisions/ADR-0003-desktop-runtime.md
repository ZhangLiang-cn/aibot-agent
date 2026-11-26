# ADR-0003：桌面版运行时与本地数据

- 状态：Accepted for V0.2
- 日期：2026-11-26

## 背景

桌面用户不应为了运行 AIBOT Agent 而单独部署 Java、Node.js、MySQL、Redis 或 Docker。个人版还需要在断网、重启和升级后保留本地配置与会话数据。

## 决策

- Vue 3 构建控制台静态资源，由 Spring Boot 本地服务提供。
- Electron 负责 Windows 桌面窗口、进程启动与生命周期管理。
- Windows 安装包内置 Java 25 jlink 运行时和 Spring Boot 可执行 JAR。
- 个人桌面版采用 SQLite，数据保存在当前 Windows 用户的应用数据目录。
- API 密钥使用 AES-GCM 加密后写入 SQLite；密钥文件与数据库一起备份。
- 本地 HTTP 服务仅监听 127.0.0.1，避免默认暴露到局域网。
- 卸载默认保留用户数据。

## 后果

- Windows 安装包体积会高于纯 Web 应用，因为包含 Java 运行时和 Electron。
- 桌面版与企业服务端的数据库部署策略分开；后续企业版可以接入 MySQL。
- 当前密钥加密用于本地静态数据保护，不等同于 Windows DPAPI 或硬件密钥隔离。
