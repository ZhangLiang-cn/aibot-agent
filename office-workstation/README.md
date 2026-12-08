# AIBOT Agent 办公运行时

这是 WorkStation 0.8.6 的办公内核和前端发行资源，通过 Agent 的同源办公网关运行。启动和 Docker 配置见 docs/DEPLOY-UNIFIED.md。

- Python 代码供维护；web/assets/index-086.js 为已发行的办公界面编译资产，包含融合时的草稿/附件交接和成果入库。原版 Vue 工作台仍在本仓库的 web/src。
- app/original_document_center、app/original_gongwen 保留上游资料、原始规则和许可信息。没有提交运行数据、企业内网地址、凭据或本机 Python/Electron 二进制。
- AIBOT_OFFICE_ENTERPRISE_BASE 和 AIBOT_OFFICE_ENTERPRISE_MODEL 可在可信启动配置中启用 HTTPS 兼容的内网预设。未配置时隐藏该预设。密钥不写进代码。
- 不要把办公后台直接暴露到互联网。预设模型仍须满足单次明确选中的附件处理范围；网页模式不接管系统界面。
