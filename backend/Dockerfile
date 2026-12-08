# 渡语后端镜像：Python 3.12 + uv，按 uv.lock 安装依赖（不含开发依赖）
FROM python:3.12-slim

COPY --from=ghcr.io/astral-sh/uv:0.11 /uv /usr/local/bin/uv

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PROJECT_ENVIRONMENT=/opt/venv \
    PATH="/opt/venv/bin:$PATH"

WORKDIR /srv
# 先只复制依赖清单，依赖不变时这一层可复用缓存
COPY pyproject.toml uv.lock .python-version ./
RUN uv sync --frozen --no-dev --no-install-project

COPY app ./app
# 提示词模板（app/translate/prompt.py 按 /srv/prompts 读取）；配置密钥时启动就会加载 translate.v1、extract.v1
COPY prompts ./prompts
# 学科种子词库（app/terms/seed.py 按 /srv/data 读取）；不论是否配置密钥，启动时都加载，缺了或坏了就起不来
COPY data ./data

RUN useradd --system --uid 10001 duyu
USER duyu

EXPOSE 8000
# 健康检查写在镜像里：不经 compose 单独 docker run 时也生效
HEALTHCHECK --interval=5s --timeout=3s --start-period=5s --retries=10 \
    CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/v1/health', timeout=2)"

# 日志配置见 app/log_config.json（backend/README.md"日志"一节）
CMD ["uvicorn", "--factory", "app.main:create_app", "--host", "0.0.0.0", "--port", "8000", \
     "--log-config", "app/log_config.json"]
