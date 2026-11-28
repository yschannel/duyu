"""接口公共模型（backend-api.md 第 0 节）。字段一律 snake_case，枚举取值与 data-model.md 一致。

- 所有模型 `extra="forbid"`：多出的字段按 BAD_REQUEST 处理，样例里的拼写错误也会在解析时暴露；
- 数字字段用 strict：JSON 布尔值不能当作偏移、置信度或计数（Schema 声明的是 integer / number），
  整数仍可作为置信度；
- 字符串字段一律用 `Text`：拒绝单独的代理码元（JSON 转义 \\ud835），它无法编码成 UTF-8，
  放进响应会在序列化时失败（NDJSON 流会中途断开）。
"""

from enum import StrEnum
from typing import Annotated

from pydantic import AfterValidator, BaseModel, ConfigDict, Field

_SURROGATES = range(0xD800, 0xE000)


def _reject_lone_surrogates(value: str) -> str:
    if any(ord(char) in _SURROGATES for char in value):
        raise ValueError("字符串里有单独的代理码元，无法编码为 UTF-8")
    return value


class ContractModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)


Text = Annotated[str, AfterValidator(_reject_lone_surrogates)]
NonEmpty = Annotated[Text, Field(min_length=1)]
Confidence = Annotated[float, Field(ge=0, le=1, strict=True, description="0..1")]
Offset = Annotated[int, Field(ge=0, strict=True, description="UTF-16 码元偏移，左闭右开")]
Count = Annotated[int, Field(ge=0, strict=True)]


class Subject(StrEnum):
    CS = "CS"
    OTHER = "OTHER"


class SegmentRole(StrEnum):
    BODY = "BODY"
    HEADING = "HEADING"
    DEFINITION = "DEFINITION"
    THEOREM = "THEOREM"
    CAPTION = "CAPTION"
    CODE = "CODE"
    FORMULA = "FORMULA"
    FOOTNOTE = "FOOTNOTE"
    LIST_ITEM = "LIST_ITEM"


class Authority(StrEnum):
    PERSONAL = "PERSONAL"
    COURSE = "COURSE"
    STANDARD = "STANDARD"
    MODEL = "MODEL"


class SuspectKind(StrEnum):
    LOW_CONFIDENCE_TERM = "LOW_CONFIDENCE_TERM"
    TERM_MISMATCH = "TERM_MISMATCH"
    NUMBER = "NUMBER"
    UNIT = "UNIT"
    NEGATION = "NEGATION"
    MODAL = "MODAL"
    COMPARISON = "COMPARISON"
    FORMULA_ALTERED = "FORMULA_ALTERED"


class ErrorCode(StrEnum):
    BAD_REQUEST = "BAD_REQUEST"
    UNAUTHORIZED = "UNAUTHORIZED"
    RATE_LIMITED = "RATE_LIMITED"
    CONTENT_BLOCKED = "CONTENT_BLOCKED"
    UPSTREAM_UNAVAILABLE = "UPSTREAM_UNAVAILABLE"


class CourseContext(ContractModel):
    course_name: NonEmpty
    subject: Subject
    textbook: Text | None = None
    syllabus_keywords: list[Text]


class ErrorBody(ContractModel):
    code: ErrorCode
    message: Text


class ErrorResponse(ContractModel):
    """非流式错误响应。HTTP 状态见 backend-api.md 第 0 节；RATE_LIMITED 可另带 Retry-After 头。"""

    error: ErrorBody
