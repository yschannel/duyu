# translate.v0 — 最简基线（只用于 T-09 可行性试验，线上不用）

用来测模型在不加任何术语指导时的原始水平：只说明输入输出格式，不给翻译要求。
线上与评测的正式版本是 `translate.v1`。

## system

Translate the "text" field of the user's JSON into Simplified Chinese. Terms are marked as <term n="k">…</term>; do not keep the tags in your translation.
Reply with a JSON object: {"translation": "<the translation>", "terms": [{"n": <k>, "used_translation": "<the Chinese you used for term k>"}]}.

## repair

Your previous reply did not follow the required JSON format, or did not use the given translation for the terms listed below. Reply again with the full JSON object.
