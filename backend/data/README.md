# backend/data：学科种子词库

服务端抽取术语时先查这里（`backend-api.md` 第 2 节），命中的义项标 `authority = STANDARD`，查不到的才交给模型（T-14 接入）。
加载与校验代码在 `app/terms/seed.py`，测试在 `tests/test_seed_lexicon.py`。

> 这份格式目前只有后端读，**不是接口契约**，所以写在这里，没有放进 `docs/api/`。等 T-25（客户端离线降级）也要读它时，再走契约流程提升过去。

## 文件

| 文件 | 学科 | `subject_tag` | 版本 |
|---|---|---|---|
| `seed_cs.json` | 数据结构与算法 | `ds` | v0（T-13，218 条） |

## 格式（`version = 1`）

UTF-8 JSON，不带 BOM，同一个对象里不能有重复的键；`version` 必须是整数 1（`true`、`1.0` 都不行）。顶层只有两个字段：

```json
{
  "version": 1,
  "entries": [
    {"lemma": "binary search tree", "subject_tag": "ds", "topic": "tree", "translation": "二叉查找树", "gloss": "……", "aliases": ["BST", "binary sort tree"]}
  ]
}
```

每行写一条，方便看 diff，也方便人工抽检。

| 字段 | 必填 | 规则 |
|---|---|---|
| `lemma` | 是 | 英文词形，见下面"公式和变量名不收"；首尾不能有空白，中间不能有连续空白 |
| `subject_tag` | 是 | 小写字母开头，只含小写字母、数字、`_`；与 `ExtractedSense.subject_tag` 是同一个值 |
| `topic` | 是 | `general`、`complexity`、`linear_list`、`stack_queue`、`tree`、`heap`、`hash`、`graph`、`sort`、`search` 之一（只用来检查覆盖面和分层抽检） |
| `translation` | 是 | 中文译名，至少含一个汉字，首尾不能有空白 |
| `gloss` | 是 | 中文释义，至少含一个汉字，不超过 60 个字符（`GLOSS_MAX_LEN`），首尾不能有空白 |
| `aliases` | 否 | 同一术语的其他写法（复数、连字符写法、缩写等），每一项都按 `lemma` 的规则校验 |

多出未知字段一律报错。

## 唯一性

- lemmaKey 的算法与 `data-model.md` 第 1 节一致：转小写、合并连续空白（包括 U+00A0）、去首尾空白。"空白"与 Kotlin `Char.isWhitespace()` 对齐：Python 的 `str.isspace()` 把 U+0085 也算作空白，这里把它排除掉。lemma 限定为 ASCII，所以 Python 的 `str.lower()` 和 Kotlin 的 `lowercase(Locale.ROOT)` 算出的结果相同。
- 在同一个 `subject_tag` 下，所有条目的 `lemma` 和 `aliases` 合在一起，按 lemmaKey 两两不能相同：别名不能与其他条目的 lemma 或别名撞，也不能与自己的 lemma 撞。
- 不同 `subject_tag` 下可以有相同的 lemma（例如 `key`）。

## 公式和变量名不收

按 AGENTS.md 第 5 节，词库只收术语，不收单个变量（`n`、`x`）、符号（`Θ`）或公式（`O(n log n)`、`x+y`、`a-b`、`log n`）。`lemma` 和每个别名都按下面三条规则校验：

1. **词形**：按空格切成词。每个词由若干段字母、数字（可以带撇号）用 `-` 连接而成，`+` 只能出现在某一段的末尾（`B+ tree`、`B+-tree` 可以；`x+y`、`x - y`、`O(n)` 不行）。
2. **必须有核心词**：按空格和 `-` 切出的各段里，至少有一段是"核心词"：纯字母（可以带撇号）、含至少 3 个连续英文字母，并且不是数学函数名（`log`、`lg`、`ln`、`exp`、`sin`、`cos`、`tan`、`max`、`min`、`mod`、`sqrt`、`gcd`、`lcm`）。`k-d tree`、`s-t cut`、`2-3 tree`、`max-heap`、`BST` 都有核心词；`a-b`、`x2-y2`、`log n`、`log2 n`、`max` 没有。两个字母的缩写（如 `DP`）单独作为别名也会被拒绝，需要时写全称或配上普通词。
3. 单独的单字母词最多一个（`B tree` 可以，`n log n tree` 不行）。

这几条规则只是挡住明显公式的护栏，不是数学表达式解析器。真正的术语不会只由变量和函数名组成，所以第 2 条是主要的判据；词条内容对不对，最终靠人工抽检。

## 出错时

加载时只要有一处不合规（JSON 写错、不是 UTF-8、缺字段、空值、重复、冲突、超长），就抛 `SeedLexiconError`，错误信息里带文件路径、`entries[i]` 和 lemma，不会跳过任何一条。条目内部有重复的 JSON 键时，同样指出是哪一条。默认词库（`load_default_seed_lexicon`）还要求至少 150 条（`MIN_DEFAULT_ENTRIES`），防止被误清空。

## 来源与审校

- 词条由 agent 起草（2026-12-06，本人决定）。译名尽量对齐通行的审定译名，以国内数据结构教材的常用叫法为准，例如"结点""查找""散列表"；有两种常见叫法的，在释义里写"也称……"。
- 释义是自己写的，没有照抄现成的词典或教材；起草时没有读 `eval/benchmark/`。
- 叫法有分歧的条目在释义里写明了。例如 `full binary tree`：国内教材指各层都填满的二叉树，部分英文教材指每个结点有 0 或 2 个孩子的二叉树。
- 人工抽检：用固定种子抽 30 条，正确率要求 ≥ 95%。命令：

```bash
uv run --no-project --python 3.12 python -X utf8 -c "import json,random; e=json.load(open('backend/data/seed_cs.json',encoding='utf-8'))['entries']; [print(i+1, x['lemma'], '|', x['translation'], '|', x['gloss']) for i,x in enumerate(random.Random(13).sample(e,30))]"
```
