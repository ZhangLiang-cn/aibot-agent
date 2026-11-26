# AIBOT Agent Server

AIBOT Agent 本地服务端，负责模型配置、智能体管理、流式对话与本地数据存储。

## 本地运行

```bash
cd web
npm install
npm run build
cd ..
mvn -pl aibot-agent-server -am spring-boot:run
```

## API

- `GET /api/v1/system/status`：服务状态
- `GET|POST /api/v1/models`：模型配置查询与新增
- `PUT|DELETE /api/v1/models/{id}`：模型配置更新与删除
- `POST /api/v1/models/{id}/test`：测试模型连接
- `GET|POST /api/v1/agents`：智能体查询与新增
- `PUT|DELETE /api/v1/agents/{id}`：智能体更新与删除
- `POST /api/v1/chat/stream`：流式对话
- `GET /api/v1/conversations`：会话列表
- `GET /api/v1/conversations/{id}/messages`：会话消息

本地桌面安装包使用 SQLite；服务默认绑定本机回环地址。
