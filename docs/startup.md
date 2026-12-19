# Enterprise QA Platform 本地启动说明

本文档用于在个人电脑上启动本项目的 Java 后端、Python LangGraph Agent、MySQL、Redis、RabbitMQ 和可选的 Streamlit 演示页。

> 安全边界：这是完全独立的个人项目。数据库只使用个人电脑的 `127.0.0.1`/`localhost`，推荐数据库名为 `ailll_agent_test`；Redis 和 RabbitMQ 只使用个人虚拟机；模型只使用个人百炼账号。不要填写任何不属于本人的地址、账号、数据或密钥。

## 1. 先理解项目由哪些服务组成

| 服务 | 作用 | 默认地址 |
| --- | --- | --- |
| MySQL 8 | 保存用户、工单、审计、Agent 幂等记录等业务数据 | `127.0.0.1:3306` |
| Redis 7 | 保存登录 Token、Agent 运行状态、事件和检查点 | `127.0.0.1:6379` |
| RabbitMQ | 原项目的异步消息基础设施 | `127.0.0.1:5672`；管理页 `http://127.0.0.1:15672` |
| Java API | 登录、用户、工单和受保护的内部工具网关 | `http://127.0.0.1:8080` |
| Python Agent API | LangGraph 编排、RAG、审批、运行状态和 SSE | `http://127.0.0.1:8001` |
| Streamlit | 面试演示用的轻量聊天页面，可选 | `http://127.0.0.1:8501` |

推荐按以下顺序启动：

```text
MySQL、Redis、RabbitMQ
        ↓
Java API（8080）
        ↓
Python Agent API（8001）
        ↓
Streamlit 演示页（8501，可选）
```

## 2. 密码和 Key 分别是什么

这些值用途不同，不要互相混用。

| 配置名 | 用途 | 如何获得或生成 | 是否需要 Java/Python 保持一致 |
| --- | --- | --- | --- |
| `MYSQL_PASSWORD` | 本机 MySQL 普通业务账号的密码 | 自己为本机数据库账号设置 | 仅 Java 使用 |
| `MYSQL_ROOT_PASSWORD` | Docker 首次初始化 MySQL 管理员时使用 | 自己生成；业务程序不应使用 root | 否 |
| 用户登录密码 | 调用 `/auth/register` 时由测试用户自己设置 | 例如本地演示账号的密码 | 不是环境变量 |
| `JWT_SECRET` | Java 签发 JWT，Python 验证 JWT 的 HMAC 密钥 | 本机随机生成，至少 32 字节 | **必须一致** |
| `AGENT_SERVICE_TOKEN` | Python 调用 Java 内部工具网关、文档入库时使用的内部共享令牌 | 本机随机生成，至少 32 字节 | **必须一致** |
| `DASHSCOPE_API_KEY` | Python 调用通义模型和 `text-embedding-v4` 向量模型 | 在个人阿里云百炼/DashScope 控制台创建 | Python 使用 |
| `LLM_API_KEY` | Java 调用 DashScope 兼容接口 | 可以使用同一个个人 DashScope Key | Java 使用 |
| `LLM_MODEL` | Java 使用的模型名 | 默认 `qwen-turbo` | 否 |

补充说明：

- `MYSQL_PASSWORD` 不是 GitHub 密码，也不是网站用户登录密码。
- `JWT_SECRET` 不是用户输入的登录密码。修改它会导致之前签发的 JWT 全部失效。
- `AGENT_SERVICE_TOKEN` 不是第三方 API Key，不能和 `JWT_SECRET` 使用同一个值。
- 本地使用同一家模型服务时，`DASHSCOPE_API_KEY` 和 `LLM_API_KEY` 可以填写同一个个人 DashScope Key；代码将它们分开，是为了后续可以分别轮换。
- 没有模型 Key 时，可以用 `AGENT_PLANNER_MODE=heuristic` 演示确定性工具路由，但真实 RAG 入库和检索仍需要 Embedding 服务，因此完整知识库问答仍需要 `DASHSCOPE_API_KEY`。
- 不要把真实 Key 发到聊天、截图、README 或 GitHub，也不要在文档中保存真实值。

### 2.1 在 PowerShell 生成随机密钥

以下命令只在本机内存中生成随机字符串：

```powershell
function New-LocalSecret {
    param([int]$ByteLength = 48)

    $bytes = New-Object byte[] $ByteLength
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($bytes)
        [Convert]::ToBase64String($bytes)
    }
    finally {
        $rng.Dispose()
    }
}

$JwtSecret = New-LocalSecret 48
$AgentServiceToken = New-LocalSecret 48
$MysqlPassword = New-LocalSecret 24
$MysqlRootPassword = New-LocalSecret 24
```

变量内容不会自动写入项目。需要把它们分别填入本机 `.env`，或者在启动窗口中设置为环境变量。不要把这些变量输出后截图或发送给别人。

## 3. 启动前检查

在 PowerShell 中进入项目根目录：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'
```

检查工具：

```powershell
java -version
python --version
py -0p
```

建议版本：

- Java 17；
- Python 3.12（当前系统默认的 Python 3.14 过新，不用于本项目虚拟环境）；
- MySQL 8.x；
- Redis 7.x；
- Docker 运行在个人虚拟机中，Windows 本机不要求安装 Docker Desktop。

Windows 中 `docker` 命令不存在是当前方案的正常现象，因为 Docker 在虚拟机中。Docker 命令应进入个人虚拟机后执行；Windows 通过 SSH 隧道访问虚拟机中的 Redis 和 RabbitMQ。

检查常用端口是否已被占用：

```powershell
Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
    Where-Object LocalPort -In 3306, 5672, 6379, 8001, 8080, 8501, 15672 |
    Select-Object LocalAddress, LocalPort, OwningProcess
```

端口已经被正确的本机服务占用并不一定是错误，例如本机 MySQL 正常监听 `3306`。当前项目只能有这一套 MySQL 数据源。

## 4. 当前唯一启动方式

本项目固定使用“本机数据库 + 个人虚拟机基础设施”的混合方式：

- DataGrip 中的 `localhost/ailll_agent_test` 保存业务数据；
- Java 和 Python 在 Windows PowerShell 中启动；
- Redis 和 RabbitMQ 运行在个人虚拟机 Docker 中；
- Windows 通过只绑定 `127.0.0.1` 的 SSH 隧道访问 Redis 和 RabbitMQ。

项目只保留以上这一套固定拓扑，后续启动和排错均以此为准。

---

## 5. 混合模式启动步骤

### 5.1 确认数据库绝对是本机库

在 DataGrip 连接 `localhost`，选择数据库 `ailll_agent_test`，新建查询控制台后执行：

```sql
SELECT
    DATABASE() AS db_name,
    CURRENT_USER() AS db_account,
    @@hostname AS mysql_host,
    VERSION() AS mysql_version;
```

必须满足：

- `db_name` 是 `ailll_agent_test`；
- DataGrip 连接地址是个人电脑的 `localhost` 或 `127.0.0.1`。

数据库已经创建过就不要重复创建。若从零开始，只需先创建空数据库：

```sql
CREATE DATABASE IF NOT EXISTS ailll_agent_test
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;
```

业务表由 Java 启动时的 Flyway 自动创建。不要手工逐张建表。

推荐使用本机专用普通账号，不要长期让应用使用 root。账号密码是你在本机 MySQL 中设置的密码，本文档不保存实际值。

### 5.2 准备本地配置文件

仍然可以使用被 Git 忽略的 `.env` 保存本机配置：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'
Copy-Item .env.example .env -ErrorAction SilentlyContinue
notepad .env
```

手动模式下至少确认：

```dotenv
MYSQL_DATABASE=ailll_agent_test
MYSQL_USERNAME=你的本机MySQL账号
MYSQL_PASSWORD=你的本机MySQL账号密码
MYSQL_ROOT_PASSWORD=NOT_USED_IN_HYBRID_MODE
JWT_SECRET=本机随机生成且至少32字节
AGENT_SERVICE_TOKEN=另一个本机随机令牌且至少32字节
DASHSCOPE_API_KEY=你的个人DashScopeKey
LLM_API_KEY=你的个人DashScopeKey
LLM_MODEL=qwen-turbo
RABBITMQ_USERNAME=ailll_agent
RABBITMQ_PASSWORD=虚拟机RabbitMQ专用随机密码
```

每个新 PowerShell 窗口都是独立进程，不会自动继承另一个窗口临时设置的 `$env:*`。可以在每个窗口使用下面的代码把 `.env` 加载到当前进程：

```powershell
Get-Content -LiteralPath '.env' |
    Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*=' } |
    ForEach-Object {
        $name, $value = $_ -split '=', 2
        [Environment]::SetEnvironmentVariable($name, $value, 'Process')
    }
```

该命令只设置当前 PowerShell 的进程环境变量，不会修改系统全局环境变量。

### 5.3 在个人虚拟机 Docker 中启动 Redis 和 RabbitMQ

此步骤只在个人虚拟机执行，不在 Windows PowerShell 执行。先检查虚拟机地址、Docker 和现有容器：

```bash
hostname -I
docker version
docker ps -a --format 'NAME={{.Names}} STATUS={{.Status}} IMAGE={{.Image}} PORTS={{.Ports}}'
```

记下个人虚拟机 IP，后文以 `VM_IP` 表示；SSH 用户名以 `VM_USER` 表示。必须确认它属于自己的虚拟机。

确认以下名称没有被其他项目占用后，创建 Redis：

```bash
docker run -d \
  --name enterprise-qa-redis \
  --restart unless-stopped \
  -p 127.0.0.1:6379:6379 \
  -v enterprise-qa-redis-data:/data \
  redis:7.4-alpine \
  redis-server --appendonly yes
```

RabbitMQ 使用 `.env` 中配置的专用账号 `ailll_agent`，不使用默认 `guest/guest`。在虚拟机终端输入以下命令，密码提示出现后粘贴 `.env` 中的 `RABBITMQ_PASSWORD`；输入过程不会显示：

```bash
read -rsp 'RabbitMQ local password: ' RABBIT_PASSWORD
echo

docker run -d \
  --name enterprise-qa-rabbitmq \
  --restart unless-stopped \
  -p 127.0.0.1:5672:5672 \
  -p 127.0.0.1:15672:15672 \
  -v enterprise-qa-rabbitmq-data:/var/lib/rabbitmq \
  -e RABBITMQ_DEFAULT_USER=ailll_agent \
  -e RABBITMQ_DEFAULT_PASS="$RABBIT_PASSWORD" \
  rabbitmq:4-management-alpine

unset RABBIT_PASSWORD
```

端口特意绑定在虚拟机的 `127.0.0.1`，不会直接暴露到虚拟机网卡或局域网。

检查容器：

```bash
docker ps --filter name=enterprise-qa \
  --format 'NAME={{.Names}} STATUS={{.Status}} PORTS={{.Ports}}'

docker exec enterprise-qa-redis redis-cli ping
docker exec enterprise-qa-rabbitmq rabbitmq-diagnostics -q ping
```

Redis 应返回 `PONG`，RabbitMQ 应返回 `Ping succeeded`。

如果容器已经创建过，不要再次执行 `docker run`，直接启动：

```bash
docker start enterprise-qa-redis enterprise-qa-rabbitmq
```

### 5.4 在 Windows 建立 SSH 隧道

先确认 Windows 本机的转发端口没有被其他程序占用：

```powershell
Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
    Where-Object LocalPort -In 5672, 6379, 15672 |
    Select-Object LocalAddress, LocalPort, OwningProcess
```

然后打开一个单独的 PowerShell 窗口，把 `VM_USER`、`VM_IP` 替换为个人虚拟机的 SSH 用户和 IP：

```powershell
ssh -N -o ExitOnForwardFailure=yes `
    -L 127.0.0.1:6379:127.0.0.1:6379 `
    -L 127.0.0.1:5672:127.0.0.1:5672 `
    -L 127.0.0.1:15672:127.0.0.1:15672 `
    VM_USER@VM_IP
```

命令正常时不会继续打印内容，这个窗口必须保持打开。关闭该窗口会断开 Redis/RabbitMQ 转发，但不会删除虚拟机容器。

在另一个 Windows PowerShell 验证：

```powershell
Test-NetConnection 127.0.0.1 -Port 6379
Test-NetConnection 127.0.0.1 -Port 5672
Test-NetConnection 127.0.0.1 -Port 15672
```

三次检查的 `TcpTestSucceeded` 都应为 `True`。RabbitMQ 管理页面为 `http://127.0.0.1:15672`，使用 `.env` 中的 `RABBITMQ_USERNAME` 和 `RABBITMQ_PASSWORD` 登录。

Java 的 `dev` 配置已关闭 RabbitMQ 监听器自动启动，因此同步接口不会依赖消费者启动；完整面试演示仍保留 RabbitMQ 基础设施。

### 5.5 启动 Java API

打开第一个 PowerShell 窗口：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'

# 从 .env 加载到当前窗口。
Get-Content -LiteralPath '.env' |
    Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*=' } |
    ForEach-Object {
        $name, $value = $_ -split '=', 2
        [Environment]::SetEnvironmentVariable($name, $value, 'Process')
    }

$env:MYSQL_URL = 'jdbc:mysql://127.0.0.1:3306/ailll_agent_test?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
$env:REDIS_HOST = '127.0.0.1'
$env:REDIS_PORT = '6379'
$env:RABBITMQ_HOST = '127.0.0.1'
$env:RABBITMQ_PORT = '5672'
$env:RAG_BASE_URL = 'http://127.0.0.1:8001'

Set-Location 'aiLLL'
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=dev'
```

成功标志包括：

- 日志显示 `Tomcat started on port(s): 8080`；
- Flyway 校验或迁移成功；
- 没有 `Access denied`、`Communications link failure` 或 JWT 密钥长度错误。

如果 Flyway 报 checksum 不一致，不要删除 `flyway_schema_history`，也不要直接修改数据库；先确认是否改动过已执行的迁移文件。

### 5.6 启动 Python Agent API

首次运行先在第二个 PowerShell 窗口创建虚拟环境和安装依赖：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'
py -0p
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install --upgrade pip
.\.venv\Scripts\python.exe -m pip install -r ragagent\requirements.txt
```

必须确认虚拟环境使用 Python 3.12，而不是系统默认的 Python 3.14：

```powershell
.\.venv\Scripts\python.exe --version
```

如果 `py -0p` 中没有 Python 3.12，先安装：

```powershell
winget install --exact --id Python.Python.3.12
```

之后每次启动执行：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'

Get-Content -LiteralPath '.env' |
    Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*=' } |
    ForEach-Object {
        $name, $value = $_ -split '=', 2
        [Environment]::SetEnvironmentVariable($name, $value, 'Process')
    }

$env:AGENT_ENV = 'dev'
$env:AGENT_CHECKPOINT_BACKEND = 'redis'
$env:REDIS_URL = 'redis://127.0.0.1:6379/1'
$env:JAVA_TOOL_BASE_URL = 'http://127.0.0.1:8080'
$env:AGENT_PLANNER_MODE = 'auto'
$env:AGENT_CORS_ORIGINS = 'http://localhost:8501,http://127.0.0.1:8501'
$env:RAG_ALLOW_INDEXING = 'false'

.\.venv\Scripts\python.exe -m uvicorn ragagent.main:app --host 127.0.0.1 --port 8001
```

成功后访问：

- 健康检查：`http://127.0.0.1:8001/health`；
- RAG 检查：`http://127.0.0.1:8001/api/rag/health`；
- FastAPI 文档：`http://127.0.0.1:8001/docs`。

如果只想验证 Agent 图和工具路由，不调用 LLM，可以设置：

```powershell
$env:AGENT_PLANNER_MODE = 'heuristic'
```

这只是 Planner 降级。真实知识库检索仍需 `DASHSCOPE_API_KEY` 来生成查询向量。

### 5.7 启动可选 Streamlit 演示页

打开第三个 PowerShell 窗口：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'
.\.venv\Scripts\python.exe -m streamlit run ragagent\app.py --server.address 127.0.0.1 --server.port 8501
```

浏览器打开 `http://127.0.0.1:8501`。当前页面已集成注册、登录和退出：在页面中使用本地演示账号登录即可，JWT 由 Streamlit 会话暂存并自动附加到 Agent 请求，不再需要手工复制或粘贴。不要在页面、截图或文档中展示 JWT，也不要填写 DashScope Key。

---

## 6. 首次注册、登录和调用 Agent

正常演示优先直接使用 Streamlit 页面完成注册和登录。以下 PowerShell 请求保留为接口调试方式，用于独立验证 Java 登录和 Agent API。

### 6.1 注册本地测试用户

以下密码只是示意。请在本机替换，不要使用真实常用密码：

```powershell
$registerBody = @{
    username = 'local_interview_user'
    password = 'REPLACE_WITH_LOCAL_LOGIN_PASSWORD'
    email = 'local@example.com'
} | ConvertTo-Json

Invoke-RestMethod `
    -Method Post `
    -Uri 'http://127.0.0.1:8080/auth/register' `
    -ContentType 'application/json' `
    -Body $registerBody
```

注册密码会在 Java 端使用 BCrypt 哈希后写入本地数据库。再次执行相同用户名会提示用户已存在。

### 6.2 登录并获取 JWT

```powershell
$loginBody = @{
    username = 'local_interview_user'
    password = 'REPLACE_WITH_LOCAL_LOGIN_PASSWORD'
} | ConvertTo-Json

$login = Invoke-RestMethod `
    -Method Post `
    -Uri 'http://127.0.0.1:8080/auth/login' `
    -ContentType 'application/json' `
    -Body $loginBody

$token = $login.token
$headers = @{ Authorization = "Bearer $token" }
```

JWT 有效期为一天，并在 Redis 中保存登录状态。不要把 `$token` 输出到截图或提交到 Git。

### 6.3 创建一个 Agent 运行

```powershell
$run = Invoke-RestMethod `
    -Method Post `
    -Uri 'http://127.0.0.1:8001/api/agent/runs' `
    -Headers $headers `
    -ContentType 'application/json' `
    -Body (@{ message = '请查询知识库并说明系统如何处理工单' } | ConvertTo-Json)

$run
```

返回状态为 `queued` 或 `running`，并包含 `runId`。查询运行结果：

```powershell
$result = Invoke-RestMethod `
    -Method Get `
    -Uri "http://127.0.0.1:8001/api/agent/runs/$($run.runId)" `
    -Headers $headers

$result
```

若返回 `waiting_approval`，表示 Agent 计划执行创建/修改工单等写操作。只有用户明确批准后才会执行：

```powershell
$approvalId = $result.pendingApproval.approvalId

Invoke-RestMethod `
    -Method Post `
    -Uri "http://127.0.0.1:8001/api/agent/runs/$($run.runId)/approvals/$approvalId" `
    -Headers $headers `
    -ContentType 'application/json' `
    -Body (@{ approved = $true; reason = '本地面试演示确认' } | ConvertTo-Json)
```

## 7. 导入自己的 RAG 文档

支持 `.txt` 和 `.pdf`。步骤如下：

1. 把自己编写或有权使用、且不含个人隐私的演示资料放入 `ragagent/data`；
2. 确认已设置个人 `DASHSCOPE_API_KEY`；
3. 临时设置 `RAG_ALLOW_INDEXING=true`；
4. 启动 Agent API；
5. 使用内部令牌调用一次入库接口；
6. 入库结束后重新设为 `false`。

手动启动模式示例：

```powershell
$env:RAG_ALLOW_INDEXING = 'true'
.\.venv\Scripts\python.exe -m uvicorn ragagent.main:app --host 127.0.0.1 --port 8001
```

在另一个已加载 `.env` 的 PowerShell 窗口执行：

```powershell
$indexHeaders = @{ 'X-Agent-Service-Token' = $env:AGENT_SERVICE_TOKEN }

Invoke-RestMethod `
    -Method Post `
    -Uri 'http://127.0.0.1:8001/api/rag/index' `
    -Headers $indexHeaders
```

成功后停止 Agent，再用以下值重新启动：

```powershell
$env:RAG_ALLOW_INDEXING = 'false'
```

检查文档数量：

```powershell
Invoke-RestMethod http://127.0.0.1:8001/api/rag/health
```

注意：

- Chroma 数据库位于本地 `ragagent/chroma_db`，已被 Git 忽略；
- 文档 MD5 用于避免重复入库；
- 删除源文件不会自动删除已经写入 Chroma 的向量；
- 不要导入他人资料、真实用户数据、个人隐私或含密钥的文件。

## 8. 停止和重新启动

在 Java、Agent 和 Streamlit 各自的 Windows 终端按 `Ctrl+C`，然后在 SSH 隧道窗口按 `Ctrl+C`。这些操作不会删除本机 MySQL 数据、Chroma 数据或虚拟机 Docker 卷。

如果暂时不再使用基础设施，可在个人虚拟机执行：

```bash
docker stop enterprise-qa-redis enterprise-qa-rabbitmq
```

下次先在个人虚拟机启动容器：

```bash
docker start enterprise-qa-redis enterprise-qa-rabbitmq
```

然后重新建立 SSH 隧道，再依次启动 Java、Python Agent 和可选的 Streamlit。

## 9. 运行测试

Python：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'
.\.venv\Scripts\python.exe -m pytest ragagent\tests -q
```

Java：

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform\aiLLL'
.\mvnw.cmd test
```

测试使用受控配置或替身，不代表真实 DashScope、Redis、MySQL 全链路已验证。面试演示前还应完成一次注册、登录、RAG 查询、工单查询和写操作审批流程。

## 10. 常见问题

### 10.1 Windows 提示 `docker` 不是命令

这是当前混合方案的正常现象。Docker 只安装在个人虚拟机中，所有 `docker` 命令都应通过 SSH 登录个人虚拟机后执行；Windows 只运行 Java、Python 和 SSH 隧道。

### 10.2 Java 报 `JWT_SECRET must contain at least 32 UTF-8 bytes`

`JWT_SECRET` 未设置或长度不足。重新生成至少 32 字节的随机值，并保证 Java 和 Python 使用完全相同的值。

### 10.3 Agent 返回 401

常见原因：

- 未传 `Authorization: Bearer <JWT>`；
- JWT 已过期；
- Java 与 Python 的 `JWT_SECRET` 不一致；
- Redis 中登录状态已经不存在。

重新登录并确认两个服务使用同一个 `JWT_SECRET`。

### 10.4 内部工具或入库接口返回 403

确认 Java 与 Python 的 `AGENT_SERVICE_TOKEN` 完全一致，且至少 32 字节。调用入库接口还必须显式设置 `RAG_ALLOW_INDEXING=true`。

### 10.5 RAG 报 Key、Embedding 或网络错误

确认：

- 使用个人有效的 `DASHSCOPE_API_KEY`；
- 当前网络能够访问 DashScope；
- 模型配置为 `qwen-plus` 和 `text-embedding-v4`。
- 没有把 `LLM_API_KEY` 误当作 JWT 或服务令牌。

### 10.6 Agent 启动时报 Redis 连接失败

先在 Windows 检查 SSH 隧道：

```powershell
Test-NetConnection 127.0.0.1 -Port 6379
```

如果 `TcpTestSucceeded` 不是 `True`，确认 SSH 隧道窗口仍然打开。然后进入个人虚拟机检查：

```bash
docker ps --filter name=enterprise-qa-redis
docker exec enterprise-qa-redis redis-cli ping
```

若只做单元测试，可以临时使用 `AGENT_CHECKPOINT_BACKEND=memory`；完整演示应使用 Redis。

### 10.7 Java 数据写入后 DataGrip 看不到

检查 Java 启动环境中的 `MYSQL_URL` 是否精确指向 `jdbc:mysql://127.0.0.1:3306/ailll_agent_test`，并确认 DataGrip 当前打开的也是同一个本机库。不要创建第二套 MySQL 来绕过配置错误。

### 10.8 Flyway 报迁移失败或 checksum 错误

不要删除表、不要清空历史记录。先停止 Java，检查：

- 是否手工创建过同名表；
- 是否修改过已经执行的 `V1`/`V2` 文件；
- Java 是否连接错数据库。

本项目数据库结构变更应通过新增迁移文件完成。

## 11. Docker 网关部署与数据恢复

生产模板使用仓库根目录作为构建上下文。构建时先生成 Vue 工作台，再将它和 Flyway 迁移打进 Spring Boot JAR。宿主机通过 Nginx 访问 `/workbench/index.html`，问答和工单 API 都先经过 Java。Compose 仅映射 Nginx 端口。默认监听宿主机回环地址，公开访问由同机 HTTPS 网关转发，`PUBLIC_ORIGIN` 使用实际访问来源。

Redis 使用带 Search 与 JSON 的 Redis 8 发行版。Agent 在 Redis 的 0 号库保存审批检查点。Chroma 卷同时存放索引和文档摘要清单。[Redis 官方说明](https://redis.io/docs/latest/operate/rs/installing-upgrading/modules-lifecycle/)

在仓库根目录准备部署专用环境文件，填写数据库口令、JWT 密钥、内部服务令牌以及模型密钥。启动后工作台默认可从宿主机访问 `http://127.0.0.1:8088/`。

```bash
docker compose --env-file .env -f deploy/docker-compose.yml config --quiet
docker compose --env-file .env -f deploy/docker-compose.yml up -d --build --wait
docker compose --env-file .env -f deploy/docker-compose.yml run --rm --no-deps agent-api \
  python -c "from ragagent.rag.vector_store import VectorStoreService; store = VectorStoreService(); store.load_document(); count = store.vector_store._collection.count(); print(count); assert count > 0"
```

以下命令从运行中的 MySQL 做一致性备份。另准备指向新环境的 `.env.restore`，其中的库名和端口使用测试值。先拉起隔离 MySQL，再恢复，最后使用同一恢复配置启动应用并检查工单历史与通知。

```bash
mkdir -p .runtime/backups
docker compose --env-file .env -f deploy/docker-compose.yml exec -T mysql sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump --single-transaction --no-tablespaces --set-gtid-purged=OFF -u"$MYSQL_USER" "$MYSQL_DATABASE"' > .runtime/backups/workbench.sql
docker compose --env-file .env.restore -p workbench-restore -f deploy/docker-compose.yml up -d --wait mysql
docker compose --env-file .env.restore -p workbench-restore -f deploy/docker-compose.yml exec -T mysql sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"' < .runtime/backups/workbench.sql
docker compose --env-file .env.restore -p workbench-restore -f deploy/docker-compose.yml up -d --wait
```

MySQL 备份覆盖工单、事件、用户和通知。Redis 与 Chroma 使用各自的持久卷。排练更换整机时，应分别验证 Redis 检查点卷以及 Chroma 索引卷或文档重建流程。[当前验收结果](implementation-progress.md)

## 12. 提交代码前的密钥检查

```powershell
Set-Location 'E:\个人\项目\enterprise-qa-platform'
git status --short
git check-ignore .env
git diff -- . ':!docs/startup.md'
```

必须满足：

- `.env` 没有进入待提交列表；
- 没有 `chroma_db`、`.venv`、日志或本机数据库文件；
- 没有真实密码、JWT、服务令牌或 DashScope Key；
- 没有任何非个人的远程地址、账号或数据源配置。

如怀疑密钥已经被提交过，仅从文件中删除还不够，应立即在对应平台撤销并轮换该密钥。

## 13. 当前电脑的最短推荐启动路径

已经在 DataGrip 的 `localhost` 下创建 `ailll_agent_test` 时，按以下顺序即可：

1. 在 `.env` 填写本机 MySQL 账号密码、两条随机共享密钥、RabbitMQ 专用账号密码和个人 DashScope Key；
2. 确认 `py -0p` 中存在 Python 3.12；
3. 按 5.3 节在个人虚拟机创建或启动 Redis、RabbitMQ；
4. 按 5.4 节建立 SSH 隧道，并保持隧道窗口打开；
5. 按 5.5 节启动 Java，明确连接 `127.0.0.1:3306/ailll_agent_test`；
6. 按 5.6 节使用 Python 3.12 虚拟环境启动 Agent；
7. 注册并登录本地账号，取得 JWT；
8. 按需启动 Streamlit；
9. 导入自己准备的演示文档并完成一次问答与工单审批演示。

这条路径只使用个人电脑、个人虚拟机和个人百炼账号，不依赖任何其他项目或外部组织资源。
