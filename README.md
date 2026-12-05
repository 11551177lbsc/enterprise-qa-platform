# Enterprise QA Agent：企业知识库与工单执行智能体

这是一个可运行的企业支持解决中心：Python + LangGraph 负责知识检索、问题分流、状态恢复、人工审批和流式事件；Java Spring Boot 负责用户鉴权、工单规则、MySQL 与内部工具网关；ChromaDB 提供企业文档语义检索。

它解决的不是“和大模型聊天”，而是企业支持中的完整闭环：先从受控知识中给出有证据的解决方案；证据不足时拒绝猜测并生成工单草稿；用户批准后再写入业务系统；后续继续查询、更新和通知工单。项目同时展示身份传递、工具权限、写操作审批、幂等执行、故障恢复、审计记录和可回归评测。

## 核心能力

Vue 3 工作台在同一登录会话中提供智能问答、我的工单和客服队列。用户可以提问、查看参考资料、提单、退回和确认关闭，接单客服可以回复、调整优先级并提交处理结果。工作台的构建步骤见下文的[本机 Vue 工作台](#本机-vue-工作台)。

角色为 `ADMIN` 的账号可进入独立的[管理后台](http://127.0.0.1:8080/workbench/index.html#/admin)。后台提供账号和工单统计、按用户名或邮箱搜索账号、新增账号、调整角色、停用和恢复账号。管理员可代用户建单，并从工作台删除已关闭的工单。删除会保留数据库中的工单历史和操作者记录。停用账号会结束当前工作台会话。

知识问答结束后，点击回答下方的「转人工提单」，核对故障、设备型号和已尝试的步骤，并选择是否附上参考资料。提交后，原问答和工单详情可以双向打开。重新登录后，「智能问答」页也可以查看最近转出的工单及状态。同一次问答只关联一张工单。

- 显式 `StateGraph`：输入校验 → 规划 → 工具路由 → 人工审批 → 执行 → 汇总。
- RAG 检索：保留原有文档切分、DashScope Embedding 与 ChromaDB 检索链路。
- 置信度分流：低于可配置阈值时不直接回答，返回升级原因、下一步和结构化工单草稿。
- 支持工作台：页面内完成注册、登录、知识问答、证据查看、工单升级和审批，不再复制 JWT。
- 支持运营闭环：工单自动分类、按优先级计算 SLA、记录处理时间线，并汇总用户未解决反馈。
- 知识治理入口：具备角色的支持人员可以查看高频知识缺口并更新治理状态。
- Human-in-the-loop：创建/修改工单、生成通知必须经过 LangGraph `interrupt`。
- 可恢复运行：生产模式使用 Redis checkpointer，运行元数据和 SSE 事件同样写入 Redis。
- 双重认证：Python 校验用户 JWT；Java 内部工具网关再次校验 JWT 和独立服务令牌。
- 身份不可伪造：Java 只使用 JWT 解析出的 `userId`，拒绝模型在工具参数中传入身份或令牌。
- 幂等与审计：每次 Java 工具调用携带唯一 `invocationId`，数据库阻止重复副作用并保存结果。
- 并发终态保护：Redis Run Store 使用 WATCH/CAS，取消、完成和失败不会相互覆盖。
- 向后兼容：原 Java 同步/异步问答接口和 Python `/api/rag/*` 接口继续保留。
- Agent 评测：数据集覆盖知识查询、用户信息、工单查询、创建、更新、通知及审批策略。

## 系统架构

```mermaid
flowchart LR
    UI["企业支持解决中心"] -->|"登录"| JAVA
    UI -->|"JWT"| AGENT["Python FastAPI + LangGraph"]
    AGENT -->|"向量检索"| CHROMA["ChromaDB"]
    AGENT -->|"JWT + Service Token + Invocation ID"| JAVA["Java Tool Gateway"]
    AGENT -->|"Checkpoint / Run / SSE"| REDIS["Redis"]
    JAVA -->|"用户、工单、Outbox、审计"| MYSQL["MySQL + Flyway"]
    JAVA --> REDIS
    JAVA -.->|"可选异步问答"| MQ["RabbitMQ"]
```

### LangGraph 执行路径

```text
validate_input
      ↓
   planner ───────────────→ finalize
      │                         ↑
      ├─ 读取工具 → execute_read ┘
      │
      └─ 写入工具 → interrupt/approval
                         ├─ 拒绝 → finalize
                         └─ 批准 → execute_write → planner
```

模型只负责生成受约束的规划结果。实际工具名必须位于白名单，工具参数不能包含 `userId`、Token、SQL、Shell 或动态 URL。访问令牌通过 LangGraph runtime context 传递，不写入 checkpoint。

## 技术栈

| 层 | 技术 |
|---|---|
| Agent | Python 3.11、LangGraph 1.2、LangChain 1.3、FastAPI、Pydantic |
| 状态与事件 | Redis Checkpointer、Redis Run Store、Redis Streams、SSE |
| RAG | ChromaDB、DashScope Embeddings、PDF/TXT 文档加载 |
| 业务后端 | Java 17、Spring Boot 4、MyBatis、JWT、Flyway |
| 数据与消息 | MySQL 8、Redis、RabbitMQ |
| 工程验证 | pytest、JUnit、策略评测集、Docker Compose |

## 目录

```text
enterprise-qa-platform/
├─ ragagent/
│  ├─ agent/                 # StateGraph、planner、policy、checkpoint、events
│  ├─ api/                   # Agent API 与兼容 RAG API
│  ├─ clients/               # Java Tool Gateway 客户端
│  ├─ persistence/           # Memory/Redis Run Store
│  ├─ security/              # Java 兼容的 HS256 JWT 校验
│  ├─ evals/                 # Agent 路由与审批评测集
│  └─ tests/                 # 单元与图集成测试
├─ aiLLL/
│  └─ src/main/
│     ├─ java/.../controller/internal/AgentToolController.java
│     └─ resources/db/migration/  # Flyway V1/V2
├─ docker-compose.yml
└─ docs/
```

## 一键启动

前置条件：Docker Desktop / Docker Engine + Compose。

```powershell
Copy-Item .env.example .env
# 编辑 .env，至少填写 MySQL 密码、JWT_SECRET、AGENT_SERVICE_TOKEN；
# 需要真实模型和向量检索时再填写 DASHSCOPE_API_KEY / LLM_API_KEY。

docker compose up --build
```

启动后：

- Java API：`http://127.0.0.1:8080`
- LangGraph Agent：`http://127.0.0.1:8001`
- Agent OpenAPI：`http://127.0.0.1:8001/docs`
- 支持中心：`http://127.0.0.1:8501`
- RabbitMQ 管理页：`http://127.0.0.1:15672`

Spring Boot 启动时通过 Flyway 检查并执行 V1 到 V5 的数据库迁移。

详细步骤见 [本地启动指南](docs/startup.md)，数据库升级见 [V3 升级说明](docs/database-upgrade-v3.md)，产品路线见 [产品规划](docs/product-roadmap.md)，评测见 [评测基线](docs/evaluation.md)，接口见 [API 文档](docs/api.md)。

### 本机 Vue 工作台

从仓库根目录安装并构建 Vue，再打包 Spring Boot。Maven 会将前端产物放入 JAR。

```powershell
npm --prefix frontend ci
npm --prefix frontend run build
mvn -f aiLLL/pom.xml package
```

按本地启动指南配置并启动 MySQL、Redis、LangGraph Agent 和 Java API 后，可以打开[智能问答](http://127.0.0.1:8080/workbench/index.html#/ask)或[我的工单](http://127.0.0.1:8080/workbench/index.html#/tickets)。角色为 `SUPPORT_AGENT` 或 `ADMIN` 的账号会看到「客服队列」。

## 测试

```powershell
# Python Agent、HITL、策略和鉴权
.\.venv\Scripts\python.exe -m pytest ragagent\tests -q

# Java JWT 与构建测试
Set-Location aiLLL
.\mvnw.cmd test
```

当前自动化覆盖：读取工具无需审批、写工具暂停与恢复、拒绝不产生副作用、JWT 兼容、身份参数防篡改、API 401 边界、工单 SLA/时间线、知识缺口权限、失败审计和并发终态保护。

## 安全设计

- 仓库不保存 `.env`、数据库密码、JWT 密钥或 DashScope Key。
- Python 和 Java 都验证用户 JWT；内部接口还要求 32 字节以上的服务令牌。
- Java 不相信 Agent 传入的用户身份，只读取拦截器写入的认证上下文。
- 写工具默认暂停；通知只进入 `notification_outbox`，当前版本不会擅自发送外部邮件。
- `agent_tool_execution.invocation_id` 是主键；相同调用无法重复创建工单。
- `/api/rag/index` 默认关闭，需要明确设置 `RAG_ALLOW_INDEXING=true` 才可写向量库。
- 只输出执行摘要和工具事件，不保存或展示模型隐藏推理过程。

## 当前边界

- 本项目未提供生产邮件消费者；Outbox 仅用于展示安全的异步副作用边界。
- 本地无 DashScope Key 时，Agent 使用确定性规划降级，便于测试；配置 Key 后 `auto` 模式优先使用结构化模型规划。
- Streamlit 是当前可用的支持工作台；若进入正式生产，应再替换为独立 Web 前端和 HttpOnly Cookie/BFF 鉴权。
- 当前置信度阈值是基于本地知识库样本设置的工程基线，不代表已完成真实企业数据标定。
