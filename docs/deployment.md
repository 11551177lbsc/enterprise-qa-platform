# 独立部署基线

`deploy/` 提供个人项目的生产化模板，不包含任何公司服务器地址、证书或密钥。

Nginx 把工作台、登录、工单和 Agent 请求统一转发到 Java。Java 提供随 JAR 打包的 Vue 页面，校验登录会话后再把问答请求转给 Python。Compose 只发布 Nginx 回环端口，MySQL、Redis、Java 和 Agent 使用容器网络。

启动前需要：

- 在个人部署机准备 `.env`；
- 设置强随机 `JWT_SECRET` 和 `AGENT_SERVICE_TOKEN`；
- 设置 `PUBLIC_ORIGIN`、数据库密码和个人模型 Key；
- 首次启动后核对 Flyway V1–V9 迁移；
- 确认 ChromaDB 已完成受控入库或恢复。

```bash
cd deploy
docker compose config
docker compose build
docker compose up -d
docker compose ps
```

默认入口为 `http://127.0.0.1:8088/`。公网入口由个人服务器上的 HTTPS 网关提供，向本机 Nginx 转发，`PUBLIC_ORIGIN` 使用对外的 HTTPS 地址。部署到公网后，从另一个网络验证域名解析、证书链和有效期，检查 HTTP 跳转及 Vue 资源，再用隔离账号走完登录、问答审批、客服接单和用户确认。使用正常的证书校验访问。

## 持久卷恢复核对

- 如果需要恢复问答审批和对应工单，安排同一个维护窗口导出 MySQL、Redis 和 Chroma。先停止接收写请求，等写入完成后停止使用 Redis 和 Chroma 的应用，再停止 Redis。归档 Redis 的整个 `/data`、Chroma 的整个 `/app/chroma_db`，并为归档保存 SHA-256。Redis 多文件 AOF 的清单及配套文件必须一起传输。Chroma 的 SQLite、向量索引目录和 `md5.text` 一起保留。
- 在接收端核对校验和，解包至新卷。Redis 首次恢复使用相同镜像和模块，Chroma 使用相同版本与嵌入模型配置。保留卷内文件属主，确认 Agent 的 UID 10001 可以读写 Chroma 卷。
- 启动恢复栈后检查原审批编号、审批后只生成一单、拒绝重复审批。用相同的查询向量核对 Chroma 的片段数量和召回结果，核对文档摘要清单。MySQL 恢复步骤见[启动和恢复说明](startup.md#11-docker-网关部署与数据恢复)。
