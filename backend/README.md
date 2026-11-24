# 渡语后端

FastAPI 服务。接口契约见 `docs/api/backend-api.md`，agent 规则见本目录 `AGENTS.md`。

## 准备

- 安装 [uv](https://docs.astral.sh/uv/)。不需要自己装 Python 3.12，uv 会按 `.python-version` 自动下载到项目环境里。
- 用 Docker 启动时，还需要 Docker Desktop（或 Docker Engine + Compose v2.24 以上）。
- 配置全部来自环境变量。在仓库根目录 `cp .env.example .env` 后填写；`.env` 不进仓库。

## 本地直接运行（开发时用）

```bash
cd backend
uv sync                                   # 安装依赖（含开发依赖）
uv run uvicorn app.main:app --reload      # http://127.0.0.1:8000
curl http://127.0.0.1:8000/v1/health      # {"status":"ok","version":"dev"}
```

本地运行不会读取 `.env` 文件，需要的变量请在 shell 里设置。

## 用 Docker Compose 运行

```bash
cd backend
GIT_SHA=$(git rev-parse --short HEAD) docker compose up --build
curl http://127.0.0.1:8000/v1/health      # {"status":"ok","version":"<git sha>"}
```

PowerShell 中：

```powershell
cd backend; $env:GIT_SHA = git rev-parse --short HEAD; docker compose up --build
```

- 版本号：容器里没有 `.git`，所以构建时用 `GIT_SHA` 传入，写进环境变量 `APP_VERSION`。不传时为 `dev`。
- Compose 会把根目录 `.env` 中的变量注入容器（文件不存在也能启动）。不要在 `.env` 里设置 `APP_VERSION`，否则会覆盖构建时写入的版本号。

## 测试与检查

```bash
cd backend
uv run ruff check . && uv run ruff format --check . && uv run pytest
```

## 目录

| 路径 | 内容 |
|---|---|
| `app/main.py` | 应用入口 `create_app()` |
| `app/config.py` | 环境变量配置 `Settings` |
| `app/api/` | 路由，统一挂在 `/v1` 下 |
| `tests/` | pytest 测试 |
