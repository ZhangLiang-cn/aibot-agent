# AIBOT Agent

AIBOT Agent 是面向个人与企业工作场景的智能体运行与协作平台。它不只是模型聊天界面，而是逐步构建智能体、模型、工具、任务、记忆、权限和执行记录的一体化运行环境。

当前版本：**V0.2.0 开发中**。本版本优先交付 Windows 桌面入口、中文控制台、模型配置、智能体管理和流式对话。任务引擎、MCP、Skills 与本地执行节点仍按路线图推进，不将规划功能描述为已完成。

## V0.2.0 当前功能

- 中文工作台与桌面端交互界面。
- 模型配置的新增、编辑、删除和连接测试。
- OpenAI 兼容 Chat Completions 接口。
- 智能体角色、职责、系统指令和默认模型配置。
- 基于 SSE 的模型流式对话。
- 本地 SQLite 数据存储，会话历史可持续保存。
- API 密钥使用 AES-GCM 加密后保存。
- Electron Windows x64 安装包，内置 Java 运行环境。

## 技术栈

| 层次 | 技术 |
|---|---|
| 后端 | Java 25、Spring Boot 4.2.0 |
| AI 集成边界 | Spring AI 2.1.0 |
| 前端 | Vue 3、Vite |
| 桌面容器 | Electron |
| 本地数据 | SQLite |
| 构建 | Maven、npm、GitHub Actions |

本地桌面版本采用 SQLite，安装后不要求用户安装 MySQL、Redis、Docker、Java 或 Node.js。后续服务端部署再提供 MySQL 等企业级持久化适配。

## Windows 安装包

每次向 `develop` 或 `feature/v0.2-desktop-ui` 推送代码，GitHub Actions 会尝试构建 Windows x64 NSIS 安装包。成功后可在对应工作流的 Artifacts 下载 `AIBOT-Agent-Windows-x64`。

安装后双击桌面快捷方式启动。卸载默认保留用户数据。

## 本地开发

环境要求：JDK 25、Maven 3.9+、Node.js 22。

```bash
cd web
npm install
npm run build
cd ..
mvn -B clean verify
mvn -pl aibot-agent-server -am spring-boot:run
```

前端开发模式：

```bash
cd web
npm run dev
```

开发服务器通过 Vite 代理访问本地 Spring Boot API。

## 数据与安全

桌面版数据默认保存在当前 Windows 用户的 Electron 应用数据目录下，包括 SQLite 数据库、AES 密钥和运行日志。请在备份时同时备份数据库与密钥文件。API 密钥不会通过模型配置查询接口返回。

桌面服务仅监听本机回环地址，不作为局域网服务开放。执行外部模型请求时，数据会按所配置的模型服务商接口发送。

## 项目结构

- `aibot-agent-kernel`：领域标识、任务契约和状态定义。
- `aibot-agent-spring-ai`：Spring AI 模型与 MCP 集成适配边界。
- `aibot-agent-server`：本地 API、模型配置、智能体管理、对话和数据持久化。
- `web`：中文 Vue 控制台。
- `desktop`：Windows 桌面启动器与安装包配置。

## 路线图

见 [docs/ROADMAP.md](docs/ROADMAP.md)。
