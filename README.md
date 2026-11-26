# AIBOT Agent

AIBOT Agent 是面向个人与企业工作场景的本地智能体工作台。当前发布 **V0.5.0 预览版**，优先完善 Windows 桌面体验、模型接入、资料管理、扩展安装和可恢复的本地任务执行。

## V0.5.0 已纳入版本的能力

- Windows x64 桌面客户端，内置 Java 25 运行环境；关闭窗口默认收纳到系统托盘，可从托盘重新打开或明确退出。
- 中文工作台与对话界面，模型服务商配置集中在系统设置中，支持 OpenAI 兼容接口和连接测试。
- 本地会话、模型配置、记忆、资料库与扩展数据持久化保存。
- 专家、技能与连接器扩展管理；技能包可从开源来源下载并安装，支持本地扩展管理。
- 资料库展示上传文件和任务生成的文本产物。
- 工作模式可创建本地后台任务；支持单次、每小时、每天、每周调度、暂停和立即执行。
- 任务调用已配置模型生成文本结果，并把 Markdown 产物写入资料库；异常退出的运行记录会标记为中断，用户可手动重新执行。
- 模型 API 密钥在本地加密保存；桌面服务默认只监听本机回环地址。

## 当前边界

V0.5.0 的后台任务目前是模型驱动的文本任务，不等同于完整的电脑使用 Agent。它不会在后台自动控制浏览器、Office、邮件或任意第三方桌面软件，也不会执行任意下载脚本。多智能体自主组队、通用 MCP 客户端运行时、技能沙箱、音视频生成和企业级组织治理仍需后续版本实现。不要将路线图中的目标视为已交付能力。

定时任务依赖 AIBOT Agent 本机进程运行；电脑关机或应用完全退出期间不会执行。应用重新启动后会将上次遗留的 RUNNING 记录标记为中断，不会擅自重复执行可能产生副作用的任务。

## Windows 安装

从 GitHub Releases 下载 `AIBOT-Agent-Setup-0.5.0-x64.exe`。安装包内置 Java 运行环境，无需另行安装 Java、Node.js、Maven、MySQL 或 Docker。首次启动后，在系统设置中配置模型服务商、API 地址、模型名称和密钥。

应用数据保存在当前 Windows 用户的应用数据目录；卸载默认不删除用户数据。升级前仍建议备份整个 AIBOT Agent 数据目录。

## 本地开发

环境要求：JDK 25、Maven 3.9+、Node.js 22。

```bash
cd web
npm install
npm run build
cd ..
mvn --batch-mode clean verify
mvn -pl aibot-agent-server -am spring-boot:run
```

桌面端开发和打包说明见 [desktop/README.md](desktop/README.md)。

## 技术结构

- `aibot-agent-kernel`：任务契约、领域标识和状态定义。
- `aibot-agent-spring-ai`：模型与 AI 集成边界。
- `aibot-agent-server`：本地 API、模型配置、扩展、记忆、资料库和任务调度。
- `web`：Vue 3 中文桌面工作台。
- `desktop`：Electron Windows 启动器、系统托盘和 NSIS 安装程序。

产品版本与 Maven 内部模块版本独立管理；运行状态接口返回桌面产品版本。
