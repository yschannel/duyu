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
uv run uvicorn --factory app.main:create_app --reload   # http://127.0.0.1:8000
curl http://127.0.0.1:8000/v1/health      # {"status":"ok","version":"dev"}
```

需要的变量请在 shell 里设置，例如 `DUYU_GIT_SHA=$(git rev-parse --short HEAD) uv run uvicorn --factory app.main:create_app`。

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
| `app/api/` | 路由 |
| `tests/contract/` | 契约测试（对照 `docs/api/backend-api.md`） |
| `tests/` | 其余单元测试 |
