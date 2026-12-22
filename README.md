<div align="center">

<img src="assets/repository-cover.svg" width="100%" alt="AIBOT 开源项目封面" />

# AIBOT Agent

**本地优先的 AI 工作台**

把模型、知识、记忆、任务与电脑权限放进一个可管理、可追踪的桌面工作环境。

[![Source Version](https://img.shields.io/badge/source-v0.7.2%20Preview-2563EB?style=flat-square)](https://github.com/ZhangLiang-cn/aibot-agent/tree/main)
[![CI](https://github.com/ZhangLiang-cn/aibot-agent/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ZhangLiang-cn/aibot-agent/actions/workflows/ci.yml)
[![Platform](https://img.shields.io/badge/platform-Windows%20x64-2563EB?style=flat-square)](https://github.com/ZhangLiang-cn/aibot-agent/releases/tag/v0.7.1)
[![License](https://img.shields.io/badge/license-MIT-16A34A?style=flat-square)](LICENSE)

</div>

> [!IMPORTANT]
> **项目状态：持续研发中（Development Preview）**
>
> AIBOT Agent 仍在逐步完善和迭代更新，当前公开版本并非最终全功能版本。部分功能、跨平台兼容性及性能优化仍在开发或等待验收；路线图中的规划不代表已经交付。请根据下方的版本状态选择已发布版本或研发候选版。

## 下载与部署 · Agent × WorkStation 融合候选版

融合版在 Agent 内加入办公工作台，可从对话转交任务和附件，完成 PDF OCR、表格回填及文档交付，再把产物存回资料库。

| 平台 | 下载 / 部署 | 当前状态 |
| --- | --- | --- |
| **Windows x64** | [下载安装包](https://github.com/ZhangLiang-cn/aibot-agent/actions/runs/48007049627/artifacts/16144780005) | 候选包，已通过随包服务启动测试 |
| **统信 UOS / Linux x64** | [下载 Linux x64 候选包](https://github.com/ZhangLiang-cn/aibot-agent/actions/runs/48007049627/artifacts/16144685919) | 通过 Linux 构建与运行测试；UOS 1017 真机待验 |
| **macOS** | [Apple 芯片](https://github.com/ZhangLiang-cn/aibot-agent/actions/runs/48007049627/artifacts/16144520120) · [Intel 芯片](https://github.com/ZhangLiang-cn/aibot-agent/actions/runs/48007049627/artifacts/16143513570) | 两种架构已打包；尚未签名公证 |
| **网页版** | [本地启动说明](https://github.com/ZhangLiang-cn/aibot-agent/blob/e60eb567896e5da7b7def1bf0588f289c7532570/docs/DEPLOY-UNIFIED.md) | 网页端逐项点测 26/26 |
| **Docker** | [Docker Compose 部署说明](https://github.com/ZhangLiang-cn/aibot-agent/blob/e60eb567896e5da7b7def1bf0588f289c7532570/docs/DEPLOY-UNIFIED.md) | 容器实测：扫描 PDF → 生成并下载 Word |

候选包需登录 GitHub 下载，本批产物于 2026 年 12 月 29 日到期。[查看构建和产物列表](https://github.com/ZhangLiang-cn/aibot-agent/actions/runs/48007049627) · [查看候选源码](https://github.com/ZhangLiang-cn/aibot-agent/tree/e60eb567896e5da7b7def1bf0588f289c7532570) · [验收记录](https://github.com/ZhangLiang-cn/aibot-agent/blob/e60eb567896e5da7b7def1bf0588f289c7532570/docs/UNIFIED-ACCEPTANCE.md)

**当前已发布版本：** [Windows V0.7.1 安装包](https://github.com/ZhangLiang-cn/aibot-agent/releases/download/v0.7.1/AIBOT-Agent-Setup-0.7.1-x64.exe) · [发布说明](https://github.com/ZhangLiang-cn/aibot-agent/releases/tag/v0.7.1) · [问题反馈](https://github.com/ZhangLiang-cn/aibot-agent/issues)。下文介绍主分支现有版本；融合候选代码尚未合入主分支。

[全部开源作品](https://github.com/ZhangLiang-cn?tab=repositories) · [品牌官网](https://www.aibotcn.com) · [技术交流](mailto:578069230zl@gmail.com)

---

## 项目定位

AIBOT Agent 是面向个人与企业工作场景的本地 AI 工作台。它将模型接入、智能对话、资料管理、长期记忆、专家与技能扩展、任务调度及受控电脑操作整合在一个 Windows 桌面应用中。

系统采用本地优先架构：桌面端承载交互界面，本地 Java 服务负责业务 API 与任务执行，用户自行配置云端或本地模型。模型密钥加密保存在本机，桌面服务默认仅监听本机回环地址。

## 核心能力

| 模块 | 能力 |
| --- | --- |
| 模型中心 | 集中管理模型服务商、API 地址、模型名称与密钥；支持 OpenAI 兼容接口和连接测试 |
| 智能对话 | 流式对话、会话持久化与工作模式切换 |
| 资料库与记忆 | 管理用户上传资料、任务生成的文本产物及可复用记忆 |
| 专家、技能与连接器 | 统一管理扩展；支持技能包下载、安装与本地扩展管理 |
| 任务中心 | 创建本地后台任务，查看执行记录；支持单次、每小时、每天和每周调度 |
| 电脑控制 | 默认关闭；按权限授权截图、鼠标和键盘操作，默认逐次确认 |
| 桌面设置 | 中文界面、窗口尺寸与位置、字体、字号、缩放、主题、内容密度和辅助功能设置 |

## 运行架构

```text
Windows 桌面客户端（Electron）
          │
          ├── Vue 3 中文工作台
          │
          └── 本地 API 服务（Spring Boot / Java 25）
                    │
                    ├── 模型接入与流式对话
                    ├── 会话、资料库与记忆
                    ├── 专家、技能与连接器
                    ├── 任务调度与执行记录
                    └── 受控电脑操作
                              │
                    云端模型 / 本地模型
```

## 安装与首次使用

1. 下载 [AIBOT Agent V0.7.1 Windows x64 安装包](https://github.com/ZhangLiang-cn/aibot-agent/releases/download/v0.7.1/AIBOT-Agent-Setup-0.7.1-x64.exe)。
2. 运行安装程序，按向导选择安装目录。
3. 首次启动后，进入系统设置中的模型配置，填写服务商、API 地址、模型名称和 API Key。
4. 使用模型连接测试确认配置有效，再开始对话或创建任务。

安装包内置 Java 25 运行环境，普通使用不需要另行安装 JDK、Node.js、Maven、MySQL 或 Docker。应用数据保存在当前 Windows 用户的数据目录；卸载默认保留用户数据。升级前建议备份 AIBOT Agent 数据目录。

## 电脑控制与安全边界

- 电脑控制默认关闭，必须由用户主动开启。
- 截图、鼠标和键盘权限分别授权；默认逐次询问，可按单次或当前任务剩余操作授权。
- 模型 API Key 在本地加密保存；桌面服务默认绑定本机回环地址。
- 定时任务依赖 AIBOT Agent 本机进程运行；应用完全退出或电脑关机期间不会执行。
- 应用重启时会把遗留的运行中任务标记为中断，不会擅自重复执行可能产生副作用的任务。

## 当前版本边界

V0.7.2 当前为源码预览版本，不应将路线图目标视为已交付能力。该版本重点补充模型错误中文映射、模型健康状态、连接测试与模型发现、桌面无边框窗口及自定义控件。当前电脑控制仅覆盖当前 Windows 桌面会话中的截图、鼠标和键盘基础操作；浏览器 DOM 自动化、Office 深度集成、邮件操作、任意脚本执行、技能沙箱、多智能体自主组队和企业级组织治理仍需后续研发与验收。

V0.7.1 已完成 CI、Windows 全新安装、覆盖升级、用户数据保留、电脑控制权限默认关闭及 UI 视口/DPI 回归。V0.7.2 的自动化验收目前受 GitHub Actions Runner 未分配影响，尚未发布新的 Windows 安装包；在完整 CI 和 Windows 安装/升级验收通过前，请继续使用 V0.7.1 已验收安装包。

## 从源码运行

**环境要求：** JDK 25、Maven 3.9+、Node.js 22。

```bash
cd web
npm install
npm run build
cd ..
mvn --batch-mode clean verify
mvn -pl aibot-agent-server -am spring-boot:run
```

桌面端开发、打包与安装验收说明见 [desktop/README.md](desktop/README.md)。项目模块说明见 [CONTRIBUTING.md](CONTRIBUTING.md)，安全问题请阅读 [SECURITY.md](SECURITY.md)。

## 项目结构

| 路径 | 职责 |
| --- | --- |
| `aibot-agent-kernel` | 任务契约、领域标识和状态定义 |
| `aibot-agent-spring-ai` | 模型与 AI 集成边界 |
| `aibot-agent-server` | 本地 API、模型配置、扩展、记忆、资料库和任务调度 |
| `web` | Vue 3 中文桌面工作台 |
| `desktop` | Electron 启动器、系统托盘与 Windows 安装程序 |
| `docs` | 设计、验证和维护文档 |

## AIBOT 项目生态

- [ACX 自适应认知增强平台](https://github.com/ZhangLiang-cn/acx-platform)
- [ACX Skill 通用认知增强插件](https://github.com/ZhangLiang-cn/ACX-Skill)
- [AIBOT 文档中心](https://github.com/ZhangLiang-cn/AIBOT-Document-Center)
- [公文助手专业版](https://github.com/ZhangLiang-cn/AIBOT-Gongwen-Pro)
- [论文助手专业版](https://github.com/ZhangLiang-cn/AIBOT-Thesis-Pro)
- [全球股票研究](https://github.com/ZhangLiang-cn/AIBOT-Global-Stock-Research)
- [天机阁 · 紫微斗数](https://github.com/ZhangLiang-cn/AIBOT-Ziwei-Doushu)
- [天机阁 · 四柱八字](https://github.com/ZhangLiang-cn/AIBOT-Bazi)
- [岗位自动投递助手](https://github.com/ZhangLiang-cn/job-apply-assistant)

## 联系作者

**张亮｜AIBOT 研发与探索**

- 邮箱：[578069230zl@gmail.com](mailto:578069230zl@gmail.com)
- 官网：[www.aibotcn.com](https://www.aibotcn.com)
- GitHub：[ZhangLiang-cn](https://github.com/ZhangLiang-cn)

问题反馈请优先提交 [GitHub Issues](https://github.com/ZhangLiang-cn/aibot-agent/issues)。提交日志或截图前，请先删除 API Key、个人信息和业务敏感数据。

## 许可证

本仓库原创代码采用 [MIT License](LICENSE)。第三方依赖、字体、图标及其他组件仍按各自许可证和版权声明使用；本仓库许可证不改变第三方授权条件。

### LangGraph + Python 推理运行时

AIBOT 的聊天界面、`/api/v1/chat/stream`、历史记录、资料库、模型配置以及本地电脑权限仍走原有入口。配置 Python 运行时后，每轮模型调用由 LangGraph 的参数准备节点和流式推理节点执行，Java 继续负责存储、SSE 转发与受权限控制的本地工具。此版本迁移聊天推理，不是全量移除 Java。

1. 使用 Python 3.11+（CI 用 3.12），执行 `python -m pip install -r aibot-runtime/requirements.txt`。
2. 用 `python -c "import secrets; print(secrets.token_urlsafe(32))"` 生成运行时令牌，并在 Python、Java 两个进程的环境变量中设置相同的 `AIBOT_LANGGRAPH_TOKEN`。不要提交令牌。
3. 执行 `python -m uvicorn --app-dir aibot-runtime app:app --host 127.0.0.1 --port 8782 --no-access-log --limit-concurrency 32`。也支持通过 `docker compose --profile langgraph up -d --build langgraph` 启动。对 Ollama 等本机模型建议使用宿主机启动 Python，容器内的回环地址不是宿主机。
4. Java 启动时设置 `AIBOT_LANGGRAPH_URL=http://127.0.0.1:8782`，然后照原方式启动。模型支持 HTTPS 或运行时同机的 HTTP 回环地址。已配置的运行时故障会返回报错而不自动重复模型请求。取消此变量并重启 Java 可回到原链路，不改已有数据。

在 GitHub Actions 的 **AIBOT LangGraph end-to-end** 中验证：启动本地测试模型和 Python 运行时及现有 Java API，通过原聊天 SSE 发请求，检查完整事件、拒绝未授权请求、拒绝不安全的模型地址，以及截断时明确报错。CI 的模型为测试用，不代表任何第三方模型已线上联网验证。
