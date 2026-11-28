"""HTTP 边界的偏移转换（backend-api.md 第 0 节，ADR-0003 D5）。

接口里的偏移是 UTF-16 码元、左闭右开；Python 内部按码点下标处理。收到请求时转成码点、
发出响应前转回，统一由本模块完成，业务代码不自行换算。
补充平面字符（码点 > U+FFFF）占 2 个码元；单独出现的代理码元（JSON 转义 \\ud835）占 1 个。
"""

from bisect import bisect_left

_BMP_MAX = 0xFFFF


class OffsetError(ValueError):
    """偏移越界，或落在一个补充平面字符的两个码元之间。"""


def _boundaries(text: str) -> list[int]:
    """第 i 项是码点下标 i 对应的 UTF-16 偏移，共 len(text) + 1 项。"""
    bounds = [0]
    for char in text:
        bounds.append(bounds[-1] + (2 if ord(char) > _BMP_MAX else 1))
    return bounds


def utf16_length(text: str) -> int:
    return len(text) + sum(1 for char in text if ord(char) > _BMP_MAX)


def utf16_to_index(text: str, offset: int) -> int:
    bounds = _boundaries(text)
    index = bisect_left(bounds, offset)
    if offset < 0 or index >= len(bounds) or bounds[index] != offset:
        raise OffsetError(f"UTF-16 偏移 {offset} 不在字符边界上（文本 {bounds[-1]} 个码元）")
    return index


def index_to_utf16(text: str, index: int) -> int:
    if not 0 <= index <= len(text):
        raise OffsetError(f"码点下标 {index} 越界（文本 {len(text)} 个码点）")
    return _boundaries(text)[index]
