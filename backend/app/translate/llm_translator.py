"""经网关的术语约束翻译：实现 `Translator` 协议（backend-api.md 第 3 节）。

每段先调用一次模型；回答不合约定格式，或有指定译法的术语没用上时，同一段再调用一次修复
（第二次调用带上第一次的对话和回答）。修复后仍没用上的术语输出 `TERM_MISMATCH` 疑点；
修复调用本身失败（`LlmError`）时，首稿可用就降级为首稿并输出疑点，首稿也不可用就照原错误抛出；
两次回答都不合格式时抛 `LlmError(UPSTREAM_UNAVAILABLE)`，接口层输出 `segment_error`。

两次调用都走网关缓存，缓存键只由网关按 messages 计算；同一段第二次请求时两次调用都命中，
得到同样的修复结果。`cached` 表示本次请求这一段没有任何出站调用（`done.cached_segments`
按它计数）；token 只算本次真正打到上游且成功的调用。
`confidence` 按核对结果由规则算出，不是模型自报，也不进提示词。
日志只记段落 ID、术语数、是否修复、疑点数（backend/AGENTS.md）。
"""

import logging
from dataclasses import replace

from app.contract.common import CourseContext
from app.llm.errors import LlmError, LlmErrorCode
from app.llm.gateway import LlmGateway
from app.llm.types import LlmRequest, LlmResult, Message, SamplingParams
from app.services.types import SegmentTranslation, TranslateInput
from app.translate.check import TermCheck, check_terms, mismatch_flags
from app.translate.output import ModelAnswer, parse_answer
from app.translate.prompt import PromptTemplate, render_messages, render_repair

logger = logging.getLogger("duyu.translate")

CONFIDENCE_MATCHED = 1.0  # 第一次就全部用上指定译法
CONFIDENCE_REPAIRED = 0.8  # 经过一次修复才合格
CONFIDENCE_MISMATCH = 0.4  # 修复后仍有 TERM_MISMATCH
MAX_OUTPUT_TOKENS = 4096


class LlmTranslator:
    def __init__(self, gateway: LlmGateway, *, model_id: str, template: PromptTemplate) -> None:
        if not model_id:
            raise ValueError("model_id 不能为空")
        self._gateway = gateway
        self._model_id = model_id
        self._template = template
        self._params = SamplingParams(
            temperature=0.0, max_tokens=MAX_OUTPUT_TOKENS, json_output=True
        )

    @property
    def prompt_version(self) -> str:
        return self._template.version

    async def _complete(self, messages: tuple[Message, ...]) -> LlmResult:
        request = LlmRequest(model_id=self._model_id, messages=messages, params=self._params)
        return await self._gateway.complete(request)

    async def translate(
        self, course: CourseContext, target_lang: str, segment: TranslateInput
    ) -> SegmentTranslation:
        messages = render_messages(self._template, course, target_lang, segment)
        first = await self._complete(messages)
        answer = parse_answer(first.text)
        check = None if answer is None else check_terms(segment.bindings, answer)
        if answer is not None and check is not None and not check.unmatched:
            return self._result(segment, answer, check, (first,), first, CONFIDENCE_MATCHED)

        unmatched = None if check is None else check.unmatched
        repair = render_repair(self._template, messages, first.text, segment, unmatched=unmatched)
        try:
            second = await self._complete(repair)
        except LlmError:
            if answer is None or check is None:
                raise
            # 修复调用失败但首稿可用：降级为首稿，照常输出疑点，不丢掉整段。
            # 修复调用已经出站过，这一段不算缓存命中
            result = self._result(segment, answer, check, (first,), first, CONFIDENCE_MISMATCH)
            return replace(result, cached=False)
        repaired = parse_answer(second.text)
        if repaired is not None:
            answer, check, source = repaired, check_terms(segment.bindings, repaired), second
        elif answer is not None and check is not None:
            source = first  # 修复的回答不合格式：保留第一次的译文
        else:
            self._log(segment, repaired=True, flags=-1)
            raise LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "模型两次回答都不合约定格式")
        confidence = CONFIDENCE_MISMATCH if check.unmatched else CONFIDENCE_REPAIRED
        return self._result(segment, answer, check, (first, second), source, confidence)

    def _result(
        self,
        segment: TranslateInput,
        answer: ModelAnswer,
        check: TermCheck,
        calls: tuple[LlmResult, ...],
        source: LlmResult,
        confidence: float,
    ) -> SegmentTranslation:
        flags = mismatch_flags(segment.bindings, check, answer.translation)
        self._log(segment, repaired=len(calls) > 1, flags=len(flags))
        return SegmentTranslation(
            text=answer.translation,
            term_usage=check.usage,
            flags=flags,
            confidence=confidence,
            model_id=source.model_id,
            prompt_version=self._template.version,
            # 只算本次真正打到上游的调用：命中缓存的没有消耗 token
            input_tokens=sum(c.usage.input_tokens for c in calls if not c.cached),
            output_tokens=sum(c.usage.output_tokens for c in calls if not c.cached),
            cached=all(c.cached for c in calls),
        )

    def _log(self, segment: TranslateInput, *, repaired: bool, flags: int) -> None:
        # flags = -1 表示两次回答都不合格式
        logger.info(
            "translate segment=%s chars=%d terms=%d repaired=%s mismatch_flags=%d",
            segment.id,
            len(segment.text),
            len(segment.bindings),
            repaired,
            flags,
        )
