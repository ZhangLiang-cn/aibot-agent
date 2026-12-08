# AIBOT Agent 网页版与 Docker 部署

Vue 工作台与 Spring Boot 对外提供同一个本机入口。LangGraph 和 WorkStation 是两项内部服务：Java 可以调用，浏览器不需要知道它们的地址和访问令牌。网页和 Docker 都不控制宿主机桌面，也不是多人公网服务。

## Docker Compose（推荐）

需要 Docker Engine / Desktop、Docker Compose v2.20+，以及可下载基础镜像和依赖的网络。旧 `docker-compose.yml` 保持原有开发用途；融合版请明确选择 `docker-compose.unified.yml`。

从仓库根目录执行：

```bash
umask 077
if [ ! -e .env.unified.local ]; then
  {
    printf 'AIBOT_LANGGRAPH_TOKEN=%s\n' "$(openssl rand -hex 32)"
    printf 'AIBOT_OFFICE_TOKEN=%s\n' "$(openssl rand -hex 32)"
    printf 'AIBOT_WEB_PORT=8080\n'
  } > .env.unified.local
fi
docker compose --env-file .env.unified.local -f docker-compose.unified.yml up -d --build --wait
```

仅在第一次部署时生成令牌文件，升级时沿用。不要提交令牌文件，也不要使用真实模型 Key 代替内部令牌。基础端口冲突可修改 `AIBOT_WEB_PORT`，然后在本机浏览器打开对应的 `http://127.0.0.1:8080`。浏览器只需要访问此端口。两个内部服务监听共享容器网络空间的回环地址，不能从宿主机直接访问。

```bash
docker compose --env-file .env.unified.local -f docker-compose.unified.yml ps
curl --fail http://127.0.0.1:8080/actuator/health
curl --fail http://127.0.0.1:8080/api/office/status
```

常用操作：

| 操作 | 命令 |
| --- | --- |
| 升级 | 拉取经核验的新版本；沿用相同令牌文件，再执行上面的 `up -d --build --wait` |
| 看日志 | `docker compose --env-file .env.unified.local -f docker-compose.unified.yml logs --tail=100 agent office langgraph` |
| 停止、保留数据 | `docker compose --env-file .env.unified.local -f docker-compose.unified.yml down` |

`agent-data` 保存 Agent 的数据库和文件，`office-data` 保存办公工作区的任务、附件和产物。不加 `-v` 的 `down` 不会删除它们。升级前关闭服务并备份两个卷。不要把桌面用户目录、系统凭据目录或 Docker 守护进程套接字映射进容器。网页/Docker 不调用桌面专用的系统密钥库；不要期待这里沿用桌面 WorkStation 已保存的凭据。前台如提示某个办公模型 Key 仅当前会话有效，应遵从提示。

如从另一台机器操作，使用 `ssh -L 8080:127.0.0.1:8080 <your-host>` 打开当前单用户部署，**不要**将端口改为对公网监听，也不要直接把这套未做多租户和登录控制的应用挂在公开反代后面。

## 从源码启动本机网页版（不使用 Docker）

需要 Java 25、Maven、Node.js 22、Python 3.12，并安装 Tesseract 的 `eng` / `chi_sim` / `chi_tra` 语言包和 LibreOffice（如使用格式转换）。文件级 OCR 和公文处理安装本机运行时，不需要给浏览器操作系统的权限。

1. 在仓库根目录执行 `npm --prefix web install` 和 `npm --prefix web run build`；然后执行 `mvn --batch-mode --no-transfer-progress clean verify`。
2. 创建两个不同的 Python 虚拟环境，分别从 `aibot-runtime/requirements.txt`、`office-workstation/requirements.txt` 安装依赖。推荐将虚拟环境放在仓库之外。
3. 在当前登录用户下生成两条独立的随机令牌：`openssl rand -hex 32` 两次。分别命名为 `AIBOT_LANGGRAPH_TOKEN` 和 `AIBOT_OFFICE_TOKEN`，不要将令牌提交到 Git。
4. 在 `aibot-runtime` 目录启动 LangGraph：确保进程环境中有 `AIBOT_LANGGRAPH_TOKEN`，然后运行相应虚拟环境的 `python -m uvicorn app:app --host 127.0.0.1 --port 8782 --no-access-log`。
5. 在 `office-workstation` 目录启动办公后台：将 `AIBOT_WS_TOKEN` 设置为同一条办公令牌，`AIBOT_WS_DESKTOP=0`，`AIBOT_WS_NODE` 为本机 Node.js 可执行文件的可信绝对路径。运行相应虚拟环境的 `python -m uvicorn app.main:app --host 127.0.0.1 --port 8783 --no-access-log`。
6. 回到仓库根目录，为 Java 进程设置两条令牌及 `AIBOT_LANGGRAPH_URL=http://127.0.0.1:8782`、`AIBOT_OFFICE_ORIGIN=http://127.0.0.1:8783` 与 `JAVA_TOOL_OPTIONS=-Djava.awt.headless=true`。执行 `java -jar aibot-agent-server/target/aibot-agent-server-0.2.0.jar`，打开 [本机网页](http://127.0.0.1:8080)。

Java 本机模式默认只监听回环地址；不要手动改为公网监听。日志不等价于功能通过：部署后打开工作台，点进办公视图，用本机测试文件执行一次 OCR、导出一次 Word 或 Excel，再检查两边状态与下载。配有模型时再验证模型输出；没有真实凭据不应声称已连接。
