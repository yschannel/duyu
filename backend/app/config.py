"""服务配置：全部来自环境变量，不读 .env 文件，不在代码里写死。

变量清单与示例值见仓库根目录 `.env.example`。
"""

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore")

    # 构建时注入的 git sha；本地直接运行时为 "dev"
    app_version: str = "dev"
