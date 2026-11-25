"""运行配置：只从环境变量读取，不读取 .env 文件。

本地开发时可以用 `docker compose --env-file ../.env up` 或在 shell 里 export，
由调用方把变量放进进程环境；应用本身从不打开 .env。
"""

from typing import Annotated

from pydantic import Field, SecretStr, field_validator
from pydantic_settings import BaseSettings, NoDecode, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=None, extra="ignore", frozen=True)

    deepseek_api_key: SecretStr = Field(default=SecretStr(""), alias="DEEPSEEK_API_KEY")
    llm_default_model: str = Field(default="", alias="LLM_DEFAULT_MODEL")
    beta_tokens: Annotated[list[str], NoDecode] = Field(
        default_factory=list, alias="DUYU_BETA_TOKENS"
    )
    weekly_token_limit: int = Field(default=400_000, ge=0, alias="WEEKLY_TOKEN_LIMIT")
    git_sha: str = Field(default="dev", alias="DUYU_GIT_SHA")

    @field_validator("beta_tokens", mode="before")
    @classmethod
    def _split_tokens(cls, value: object) -> object:
        if isinstance(value, str):
            return [token.strip() for token in value.split(",") if token.strip()]
        return value

    @field_validator("git_sha", mode="before")
    @classmethod
    def _blank_sha_is_dev(cls, value: object) -> object:
        if isinstance(value, str) and not value.strip():
            return "dev"
        return value
