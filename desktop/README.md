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

### 内置 LangGraph

Windows x64 安装包内置 CPython 和已锁定的 LangGraph Python 依赖；安装和启动不需要系统 Python，也不会在用户机器上下载依赖。Electron 使用随机回环端口及每次启动生成的进程内令牌启动 Python worker，然后由原 Java 后端通过本机连接调用。令牌不会写入配置、前端或日志。Java 仍保留本地数据和工具的权限控制。

安装资源缺失或启动失败时，窗口和托盘会说明进入 Java 兼容模式。已经启动的 worker 意外退出时，应用会提醒重启，不自动把正在执行的请求转给另一个引擎。仅为临时排查，可退出程序后设置 `AIBOT_DESKTOP_DISABLE_LANGGRAPH=1` 再重启，托盘会显示手动启用兼容模式；取消环境变量后重启可恢复。完全退出应用会关闭 worker；关闭窗口回到托盘则保持运行。

构建维护：`build-windows-runtime.ps1` 从 Python 官方下载 Windows x64 embeddable ZIP，并验证固定 SHA-256；`runtime-requirements.lock` 锁定实际使用的 Windows wheel。更新锁文件时，先用 `uv pip compile aibot-runtime/requirements.txt --python-version 3.14 --python-platform x86_64-pc-windows-msvc --generate-hashes -o <候选锁>`；再用 `pip download --only-binary=:all: --require-hashes --no-deps --platform win_amd64 --python-version 3.14 --implementation cp -r <候选锁>` 下载实际选择的 wheel，保留已核对的版本和 wheel SHA-256。CI 对内置解释器、本地 worker 生命周期、全新安装和覆盖升级后的实际聊天 SSE 分别验收，不使用真实模型密钥。主分支和手动运行通过后，安装程序可从对应 Actions 运行的 Artifacts 下载，保留 7 天。未通过前不把安装包标为已验证。

## 融合版候选包（Windows / Linux / macOS）

手动执行 GitHub Actions 的“统一桌面候选包”，在通过的运行中下载对应架构的产物。普通 v0.7.2 安装包和融合候选包不是同一版。Linux x64 产物必须在目标 UOS 1017 本机验收后才能称为 UOS 安装包；Ubuntu runner 不能替代 UOS 实机。Linux 候选完整解压后，在普通桌面账户双击 launch-linux.sh；缺少用户命名空间时请管理员核查，不关闭 Chromium 沙箱。macOS 目前是未签名候选，不代表通过 Gatekeeper 公证。各候选包的 CI 先检查实际随包办公服务的启动、授权和退出，仍需安装界面与真实办公功能的验收，未通过前不改为正式下载。

融合候选包同时启动 Agent 的本地 Java 服务、LangGraph 推理运行时和办公服务。办公运行时使用独立回环端口和临时令牌，并将工作区保存到 Agent 用户数据下的 data/office，不覆盖原 Agent 数据，也不自动导入 WorkStation 的私有办公文件。桌面凭据库不可用时 Key 仅当前会话有效。Web/Docker 不能接管浏览器访问者的电脑。电脑操作受 Windows 已有授权流程约束；Linux/macOS 不把 Windows 专属控制标成可用。OCR/格式转换能力以对应平台安装与运行检测结果为准。
