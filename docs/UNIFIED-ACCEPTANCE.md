# AIBOT Agent 融合验收

本清单仅覆盖 AIBOT Agent 与 AIBOT WorkStation 的融合，不含小荷助手。区分四种证据：能打开入口、功能执行且产物校验、打包产物、对应系统实机。前一项不等于后一项。

## 可重复执行的 Web / 本地服务验收

先构建 Agent Web 和 Spring JAR，并按部署说明准备 Office Python 环境。测试必须使用隔离数据，不指向已有正式工作区：

```sh
(cd web && npm ci && npm run build)
mvn -B -ntp -DskipTests package
# 安装 Playwright 和 Chromium 后，PLAYWRIGHT_MODULE 指向 playwright 安装目录。
AIBOT_QA_OFFICE_PYTHON=/path/to/office-venv/bin/python \
AIBOT_QA_OUTPUT=/tmp/aibot-unified-browser \
bash tests/unified/run-local-browser.sh
```

也可对已经启动、且可丢弃测试数据的本地 Web/Docker 实例运行 `AIBOT_UI_URL=http://127.0.0.1:8080 node tests/unified/browser-acceptance.cjs`。脚本逐项输出通过/失败并保留 `result.json`、实际截图和可二次打开的测试交付文件。测试目录下有样例文件不会上传到生产或远端模型。

## 单项验收矩阵

| 区域 | 实际验收点 | 不能据此声称 |
|---|---|---|
| Agent 工作台 | 新对话与设置入口、消息编辑、专家/技能/连接器选择；任务、资料、长期记忆、能力中心、商店点开各页 | 真实外部 API/商店可用，不等于页面可打开 |
| Agent 本机权限 | 默认未许可；网页仅显示权限说明；取消后不执行 | 浏览器内嵌 Office 有桌面控制能力 |
| 双向融合 | 从 Agent 对话显式交接草稿和已选附件；打开 Office；生成真实交付物；点「存入 Agent 资料库」并在资料库查见 | 两套历史、定时任务、账号设置或模型 Key 已共用同一数据库 |
| 办公界面 | 逐个点开对话、项目、专家/技能/连接器、定时、资料、发现、设置；能力引用可展开 | 每个第三方插件或外部模型皆可执行 |
| 办公交付物 | 浏览器点发送生成 DOCX，点击下载后二次解包核对正文；上传两份 PDF，点发送合并并核对页数、内容 | 中文 OCR、两份大扫描 PDF 的 6,000 页耗时、模型填表准确率 |
| 扫描、填表和失败恢复 | 分开查真实扫描 PDF、公式与样式、原件不变、字段来源、OCR 进度与日志去重、断流和恢复 | 企业内网实机、所有扫描版式或配额 |
| Web 与 Docker | 健康检查、同源 Office、上传/下载/SSE 以及卷数据重启后保留，宿主机只监听回环地址 | 公网部署已完成、多人隔离已实现 |
| Windows 桌面 | 新装、覆盖升级、模型 Key 重启、权限默认关闭、托盘、实际办公文件产出 | Linux/Chromium 点击与编译不能代替 Windows 实机 |
| UOS 桌面 | UOS x86_64 1017 免安装启动、中文 OCR、权限提示、已有数据保留；UOS 非授权脚本不放开桌面沙箱 | 标准 Linux 构建不等于 UOS 1017 实机兼容 |
| macOS 桌面 | 分别验证 Apple Silicon/Intel 启动、Keychain、菜单、中文 OCR、产物；如未签名/公证必须明示 | 构建成功不等于 Gatekeeper 放行或 Intel 已测试 |

发布前应按平台、架构写明构建状态、测试环境和限制；没有可下载的已验证产物，不应放假下载链接。

## 本次已观察结果

Linux 云端使用真实 Chromium、编译后的 Spring JAR 和 WorkStation 随包 Python，待服务健康后从导航逐项点击：**26/26 项通过**。包含九个 Agent 管理入口、长期记忆保存和检索、能力菜单、本机权限默认关闭，以及两个融合方向（传入草稿和附件，传回 Word 成果）；Office 七个入口检查标题或输入框，运行真实 Word 交付与两份 PDF 合并，下载并检查文件内容。浏览器没有未捕获 JavaScript 异常。

独立 Office HTTP 验收（`python tests/unified/office-fill-acceptance.py`）使用两份合成 PDF 和 Excel 原表：本机 OCR 命中第 82 页和另一份第 1 页的字段，填入下载副本，缺证项留空，公式、格式和原件均保留。模型是确定性的本地测试响应，OCR、写入、落盘、下载是真实操作。它不算入上面的 26 项，也不证明用户单位内网模型或 UOS 实机已通过。

未执行的任意应用操控、第三方联网功能、对应系统签名/公证、安装实机验收和 Docker 运行结果，必须结合各自运行记录确认。此报告不是三端安装包的发行验收证明。
