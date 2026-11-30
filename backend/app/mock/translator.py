"""mock 翻译：输出"〔模拟译文〕+ 原文"，每个绑定一条 matched=true 的使用声明，不产出疑点。

原文含 `MOCK_CONTENT_BLOCKED` 时抛 CONTENT_BLOCKED，方便客户端联调 `segment_error`。不调用模型。
"""

from app.contract.common import CourseContext
from app.contract.translate import TermUsage
from app.llm.errors import LlmError, LlmErrorCode
from app.mock.extractor import MOCK_MODEL_ID
from app.services.types import SegmentTranslation, TranslateInput

TRANSLATE_PROMPT_VERSION = "translate.mock"
MOCK_PREFIX = "〔模拟译文〕"
BLOCK_TRIGGER = "MOCK_CONTENT_BLOCKED"
MOCK_CONFIDENCE = 0.9


class MockTranslator:
    async def translate(
        self, course: CourseContext, target_lang: str, segment: TranslateInput
    ) -> SegmentTranslation:
        if BLOCK_TRIGGER in segment.text:
            raise LlmError(LlmErrorCode.CONTENT_BLOCKED, "mock 按触发词拒绝该段")
        usage = tuple(
            TermUsage(
                term_id=b.term_id,
                source=b.source,
                used_translation=b.translation or "",
                matched=True,
            )
            for b in segment.bindings
        )
        return SegmentTranslation(
            text=MOCK_PREFIX + segment.text,
            term_usage=usage,
            flags=(),
            confidence=MOCK_CONFIDENCE,
            model_id=MOCK_MODEL_ID,
            prompt_version=TRANSLATE_PROMPT_VERSION,
        )
