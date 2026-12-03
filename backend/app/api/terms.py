"""POST /v1/terms/extract，契约见 docs/api/backend-api.md 第 2 节。

抽取实现从 `app.state.term_extractor` 取（默认 mock，T-09 换成经网关的真实实现）。
实现抛出的 `LlmError` 由 `app/api/errors.py` 映射成错误响应。
"""

from typing import Annotated

from fastapi import APIRouter, Depends, Request

from app.api.auth import TOKEN_SECURITY, TokenProtectedRoute
from app.api.boundary import extract_inputs, extraction_to_wire
from app.contract.extract import ExtractRequest, ExtractResponse
from app.services.types import TermExtractor

router = APIRouter(route_class=TokenProtectedRoute, dependencies=TOKEN_SECURITY)


def get_term_extractor(request: Request) -> TermExtractor:
    return request.app.state.term_extractor


@router.post("/terms/extract", response_model=ExtractResponse)
async def extract_terms(
    body: ExtractRequest,
    extractor: Annotated[TermExtractor, Depends(get_term_extractor)],
) -> ExtractResponse:
    extraction = await extractor.extract(body.course, extract_inputs(body))
    return extraction_to_wire(extraction, body)
