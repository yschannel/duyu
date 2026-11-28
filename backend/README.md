# 渡语后端

FastAPI 服务。接口契约见 `docs/api/backend-api.md`，agent 规则见本目录 `AGENTS.md`。

## 准备

- 安装 [uv](https://docs.astral.sh/uv/)。不用自己装 Python 3.12：uv 会按 `.python-version` 自动下载。
- 用 Docker 启动时，还需要 Docker Desktop（或 Docker Engine + Compose v2）。
- 配置全部来自环境变量，变量清单和示例值见仓库根目录 `.env.example`。应用本身**不读取** `.env` 文件。

## 本地直接运行（开发时用）

```bash
cd backend
uv sync                                   # 安装依赖（含开发依赖）
uv run uvicorn --factory app.main:create_app --log-config app/log_config.json --reload   # http://127.0.0.1:8000
curl http://127.0.0.1:8000/v1/health      # {"status":"ok","version":"dev"}
```

需要的变量请在 shell 里设置，例如 `DUYU_GIT_SHA=$(git rev-parse --short HEAD) uv run uvicorn --factory app.main:create_app`。

## mock 接口（T-06）

`POST /v1/terms/extract` 和 `POST /v1/translate` 目前是 mock，不调用模型，规则和黄金样例见 `docs/api/fixtures/README.md`。
两个接口都要内测令牌：启动前设置 `DUYU_BETA_TOKENS`（逗号分隔），请求头带 `X-Duyu-Token`；**没有配置任何令牌时一律 401**。

```bash
# 令牌自己取一个值，只放在环境变量里，不写进仓库文件
export DUYU_BETA_TOKENS="$MY_DUYU_TOKEN"
uv run uvicorn --factory app.main:create_app --log-config app/log_config.json
curl -s -H "X-Duyu-Token: $MY_DUYU_TOKEN" -H 'content-type: application/json' \
  --data @../docs/api/fixtures/translate/request.json http://127.0.0.1:8000/v1/translate
```

## 日志

- 统一配置在 `app/log_config.json`，由 uvicorn 的 `--log-config` 加载（Dockerfile 同样）。日志不记录用户原文（根目录 `AGENTS.md` 第 5 节），`tests/test_logging_privacy.py` 用同样的启动命令在 info 和 trace 级别下验证。
- `httpx`、`httpcore` 必须保持 WARNING：httpx 的 INFO 日志会原样带出上游可控的 reason phrase（可能回显原文）。导入网关（`app/llm/deepseek.py`）时会把它们压到 WARNING，`log_config.json` 里也显式写了 WARNING；显式配置的子 logger 会覆盖继承来的级别，所以**不要在任何日志配置里调低这两个 logger**，测试会在最终配置生效后检查。

## 契约 Schema

`docs/api/schemas/` 由 `app/contract/` 的 Pydantic 模型导出。改了模型就重新导出并一起提交（CI 会比对）：

```bash
cd backend
uv run python ../scripts/export-api-schemas.py           # 写入
uv run python ../scripts/export-api-schemas.py --check   # 只比较
```

## 用 Docker Compose 运行

```bash
cd backend
DUYU_GIT_SHA=$(git rev-parse --short HEAD) docker compose up --build
curl http://127.0.0.1:8000/v1/health      # {"status":"ok","version":"<git sha>"}
```

PowerShell 中：

```powershell
cd backend; $env:DUYU_GIT_SHA = git rev-parse --short HEAD; docker compose up --build
```

- 想用文件管理本地变量时：在仓库根目录 `cp .env.example .env` 后填写（`.env` 不进仓库），
  再用 `docker compose --env-file ../.env up --build`。Compose 读取这个文件后，把变量作为环境变量传进容器。
- `DUYU_GIT_SHA` 不设置或为空时，health 返回 `"version": "dev"`。

## 测试与检查

```bash
cd backend
uv run ruff check . && uv run ruff format --check . && uv run pytest
```

CI（`.github/workflows/backend.yml`）跑同样的检查，另外用 `docker compose up --wait` 起服务，确认 `/v1/health` 返回 200。

## 目录

| 路径 | 内容 |
|---|---|
| `app/main.py` | 应用入口 `create_app()`，路由统一挂在 `/v1` 下 |
| `app/config.py` | 环境变量配置 `Settings` |
| `app/api/` | 路由、鉴权（`auth.py`）、错误响应（`errors.py`）、线上 ↔ 内部偏移转换（`boundary.py`） |
| `app/contract/` | 接口契约的 Pydantic 模型与 Schema 导出 |
| `app/services/types.py` | 抽取、翻译实现的协议与内部类型（码点偏移） |
| `app/mock/` | mock 抽取与翻译（T-09 换成真实实现） |
| `app/text/offsets.py` | UTF-16 ↔ 码点偏移转换（只在 HTTP 边界用） |
| `app/log_config.json` | 日志配置 |
| `tests/contract/` | 契约测试（对照 `docs/api/backend-api.md`） |
| `tests/` | 其余单元测试 |
