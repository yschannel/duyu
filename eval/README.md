# eval/ — 渡语学科语言基准

本目录存放评测集和评测脚本的测试。基准集总体设计见 `docs/plan/project-plan-v1.2.md` 附录 C。

## 目录

| 路径 | 内容 |
|---|---|
| `benchmark/` | **测试集**：只用来测，不能用来调提示词（见下方"纪律"） |
| `dev/` | 开发集：调提示词只用这里的数据（尚未建立） |
| `baselines/` | 基线成绩，`latest.json` 是当前要对比的基线（尚未建立） |
| `reports/` | 评测报告输出目录，已被 git 忽略 |
| `tests/` | `scripts/run-eval.py` 的测试和样例数据（样例不是基准集） |

## `benchmark/terms.jsonl` 格式（术语翻译子集）

JSONL：每行一个 JSON 对象，代表一条"带上下文的术语"。UTF-8 编码，空行会被忽略。

```json
{"id": "la-0001", "term": "kernel", "context": "The kernel of a linear map T is the set of vectors v with T(v) = 0.", "course": "线性代数", "accepted": ["核", "零空间"], "tags": ["ambiguous"]}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `id` | 字符串 | 是 | 全文件唯一。建议 `<课程缩写>-<四位序号>`，如 `os-0001`、`la-0001` |
| `term` | 字符串 | 是 | 原文术语，按原文大小写书写 |
| `context` | 字符串 | 是 | 术语出现的原文句子或短段落，模型据此判断词义 |
| `accepted` | 字符串列表 | 是 | 在**这条语境下**可接受的中文译法，至少一项；两名标注者都认可的才放进来，分歧由仲裁决定 |
| `course` | 字符串 | 否 | 课程，如 `操作系统`、`数据结构`、`计算机组成`、`线性代数`、`机器学习` |
| `tags` | 字符串列表 | 否 | 标签。`ambiguous` 表示跨学科歧义术语（如 *kernel*、*page*、*moment*） |

同一个英文术语在不同课程中可以出现多条，各自带不同的 `context` 和 `accepted`，这正是歧义术语要考的内容。

### 判对规则

模型输出和 `accepted` 中**任意一项**在规范化后完全相等，就算答对。规范化包括：

1. Unicode NFKC，例如全角 `Ｃａｃｈｅ` 会变成半角 `Cache`；
2. 去掉首尾空白，中间的连续空白合并成一个空格；
3. 英文字母不区分大小写。

只"包含"正确译法不算对，比如 `哈希表结构` 不等于 `哈希表`。空输出算错。

## 基线格式：`baselines/*.json`

```json
{"suite": "terms", "accuracy_pct": 81.5, "model": "deepseek-chat", "prompt_version": "translate.v1"}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `suite` | 是 | 必须和 `--suite` 一致 |
| `accuracy_pct` | 是 | 正确率，用百分数表示（0–100），例如 81.5 表示 81.5% |
| 其他 | 否 | 例如 `model`、`prompt_version`、日期，用来追溯这份基线从哪里来，脚本不读这些字段 |

## 运行

```bash
# 对假模型跑样例数据（tests/fixtures 中的样例，不是真基准集）
uv run scripts/run-eval.py --suite terms --model fake \
  --benchmark eval/tests/fixtures/terms.sample.jsonl \
  --predictions eval/tests/fixtures/fake-predictions.sample.jsonl \
  --baseline eval/baselines/latest.json --report eval/reports/terms.md

# 跑脚本自身的测试
uv run --no-project --python 3.12 python -m unittest discover -s eval/tests -v
```

| 参数 | 说明 |
|---|---|
| `--suite` | 基准子集，目前只有 `terms` |
| `--model` | 模型。目前只有 `fake`：从 `--predictions` 文件读取答案，每行 `{"id": ..., "output": ...}` |
| `--benchmark` | 基准集路径，默认 `eval/benchmark/<suite>.jsonl` |
| `--baseline` | 基线文件。不给时只出报告，不做比较 |
| `--report` | 报告输出路径。不给时报告打印到标准输出 |
| `--threshold` | 允许的最大下降幅度（百分点），默认 1.0 |

报告是 Markdown，内容包括正确率、答对数和总数、基线、与基线的差值、结论，以及答错条目的 id、课程、术语和模型输出。**报告不展示标准译法**，免得有人借报告读测试集答案来调提示词。

### 退出码

| 退出码 | 含义 |
|---|---|
| 0 | 通过：没有基线，或者与基线的差值 ≥ -1.0 个百分点（正好 -1.00 也算通过） |
| 1 | 退步：差值 < -1.0 个百分点，不得合并 |
| 2 | 用法或数据错误：文件不存在、JSON 不合法、缺字段、id 重复等 |

正确率和差值都先四舍五入到两位小数再比较，避免出现 `80.0 - 81.0 = -1.0000000000000009` 这类浮点误差。

## 纪律（AGENTS.md 第 7 节）

- `benchmark/` 是测试集，**只能用来测，不能用来调提示词**；调优用 `dev/`。
- 不要读取测试集答案来"修"提示词。
