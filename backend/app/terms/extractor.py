"""经网关的术语抽取：实现 `TermExtractor` 协议（backend-api.md 第 2 节）。

1. 种子词库匹配（`matcher.py`），命中的义项 `authority = STANDARD`；
2. 其余交给模型（提示词 `extract.v1`），每 `CHUNK_SIZE` 段调用一次，并发（输出上限要给推理
   留余量）；回答不合约定格式时同一批再调用一次修复，仍不合格式就抛
   `LlmError(UPSTREAM_UNAVAILABLE)`——不退回"只给词库结果"：客户端收到结果就把段落记为
   已抽取，缺的模型术语以后补不回来；
3. 合并规则见 `resolve.py`。`CODE`、`FORMULA` 段落不匹配、不送模型（公式和变量名不翻译）。

`model_id` 取上游实际返回的型号（可核查）；没有调用模型时为配置的型号。
日志只记段落数、术语数、丢弃数、是否修复（backend/AGENTS.md），不记原文和模型回答。
"""

import asyncio
import logging
from collections.abc import Sequence
from dataclasses import dataclass

from app.contract.common import CourseContext, SegmentRole, Subject
from app.llm.errors import LlmError, LlmErrorCode
from app.llm.gateway import LlmGateway
from app.llm.types import LlmRequest, LlmResult, Message, SamplingParams
from app.services.types import Extraction, SourceSegment
from app.terms.matcher import SeedHit, SeedMatcher
from app.terms.model_output import ModelTerm, parse_model_terms
from app.terms.prompt import render_messages, render_repair
from app.terms.resolve import SEED_CONFIDENCE, SPLIT_CONFIDENCE_CAP, resolve
from app.terms.seed import SeedLexicon
from app.translate.prompt import PromptTemplate

__all__ = ["CHUNK_SIZE", "SEED_CONFIDENCE", "SPLIT_CONFIDENCE_CAP", "LlmTermExtractor"]

logger = logging.getLogger("duyu.terms")

# deepseek-flash 先推理再作答：一批太多时推理用光输出额度，正文为空（实测 10 段 + 4096 必失败）
CHUNK_SIZE = 5
MAX_OUTPUT_TOKENS = 16384
SKIPPED_ROLES = frozenset({SegmentRole.CODE, SegmentRole.FORMULA})
# Beta 0.1 只有数据结构词库（seed_cs.json，subject_tag = ds）；其他学科只走模型
SUBJECT_TAGS = {Subject.CS: "ds"}
GENERAL_TAG = "general"


_FINISH_REASONS = frozenset({"stop", "length", ""})


def _known_finish(reason: str) -> str:
    return reason if reason in _FINISH_REASONS else "other"


def subject_tag(course: CourseContext) -> str:
    return SUBJECT_TAGS.get(course.subject, GENERAL_TAG)


@dataclass(frozen=True)
class _ChunkAnswer:
    terms: tuple[ModelTerm, ...]
    model_id: str
    repaired: bool
    stray: int  # 写到本批以外段落上的术语，已丢弃


def _own(
    terms: tuple[ModelTerm, ...], chunk: Sequence[SourceSegment], model_id: str, *, repaired: bool
) -> _ChunkAnswer:
    """只收本批段落上的术语：别批的段落由别批的回答负责，跨批收下会让错的义项抢先占位。"""
    ids = {s.id for s in chunk}
    own = tuple(t for t in terms if t.segment_id in ids)
    return _ChunkAnswer(own, model_id, repaired=repaired, stray=len(terms) - len(own))


def _known_terms(chunk: Sequence[SourceSegment], hits: dict[str, list[SeedHit]]) -> list[str]:
    seen: dict[str, None] = {}
    for segment in chunk:
        for hit in hits[segment.id]:
            seen.setdefault(hit.entry.lemma)
    return list(seen)


class LlmTermExtractor:
    def __init__(
        self,
        gateway: LlmGateway,
        *,
        lexicon: SeedLexicon,
        model_id: str,
        template: PromptTemplate,
    ) -> None:
        if not model_id:
            raise ValueError("model_id 不能为空")
        self._gateway = gateway
        self._lexicon = lexicon
        self._matcher = SeedMatcher(lexicon)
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

    async def _ask(
        self, course: CourseContext, chunk: Sequence[SourceSegment], known: list[str]
    ) -> _ChunkAnswer:
        messages = render_messages(self._template, course, chunk, known)
        first = await self._complete(messages)
        terms = parse_model_terms(first.text)
        if terms is not None:
            return _own(terms, chunk, first.model_id, repaired=False)
        second = await self._complete(render_repair(self._template, messages, first.text))
        terms = parse_model_terms(second.text)
        if terms is None:
            # 只记本方能枚举的值：finish_reason 映射到固定集合，回答只记长度（可能回显原文）
            logger.warning(
                "extract chunk_segments=%d invalid_answers=2 finish_reasons=%s answer_chars=%s",
                len(chunk),
                [_known_finish(r.finish_reason) for r in (first, second)],
                [len(r.text) for r in (first, second)],
            )
            raise LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "模型两次回答都不合约定格式")
        return _own(terms, chunk, second.model_id, repaired=True)

    async def extract(self, course: CourseContext, segments: Sequence[SourceSegment]) -> Extraction:
        tag = subject_tag(course)
        eligible = [s for s in segments if s.role not in SKIPPED_ROLES]
        hits = {s.id: self._matcher.find(tag, s.text) for s in eligible}
        chunks = [eligible[i : i + CHUNK_SIZE] for i in range(0, len(eligible), CHUNK_SIZE)]
        answers = await asyncio.gather(
            *(self._ask(course, chunk, _known_terms(chunk, hits)) for chunk in chunks)
        )
        model_terms = [term for answer in answers for term in answer.terms]
        resolved = resolve(eligible, hits, model_terms, self._lexicon, tag)
        logger.info(
            "extract segments=%d model_segments=%d chunks=%d repaired=%d terms=%d "
            "model_terms=%d dropped=%d stray=%d",
            len(segments),
            len(eligible),
            len(chunks),
            sum(a.repaired for a in answers),
            len(resolved.terms),
            len(model_terms),
            resolved.dropped,
            sum(a.stray for a in answers),
        )
        served = len({a.model_id for a in answers})
        if served > 1:
            # 接口只有一个 model_id，取第一批的；不一致时留日志备查。只记种数：上游给的
            # 型号字符串可能回显原文，与网关一样不进日志（PR #74 第 2 轮 P1-02）
            logger.warning("extract served_model_count=%d", served)
        return Extraction(
            terms=resolved.terms,
            model_id=answers[0].model_id if answers else self._model_id,
            prompt_version=self._template.version,
        )
