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

逐条格式（推荐，由 `--write-baseline` 生成）：

```json
{"suite": "terms", "accuracy_pct": 66.66,
 "passed_ids": ["os-0001", "os-0002"], "failed_ids": ["la-0001"],
 "model": "deepseek-chat", "prompt_version": "translate.v1"}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `suite` | 是 | 必须和 `--suite` 一致 |
| `accuracy_pct` | 是 | 正确率，百分数（0–100），例如 81.5 表示 81.5% |
| `passed_ids` / `failed_ids` | 要么都给，要么都不给 | 基线里答对 / 答错的条目 id；元素是非空字符串，列表内不重复，两个列表不能有交集，也不能都为空；`accuracy_pct` 必须等于 `passed_ids` 数 ÷ 两个列表总数（允许 0.01 的取整误差），例如上面 2 / 3 = 66.66% |
| 其他 | 否 | 例如 `model`、`prompt_version`、`benchmark`、`created_at`，用来追溯这份基线从哪里来，脚本不读这些字段 |

两个列表要同时记录：如果只记 `failed_ids`，基准集里新加的条目会被当成"基线通过"，一答错就被误报为新增失败。

旧格式（只有 `accuracy_pct`，没有两个列表）仍能读：报告照常显示与基线的差值，并注明"基线没有逐条结果，无法列出新增失败项"。

与逐条基线比较时，报告分三节：

| 小节 | 含义 | 展示的列 |
|---|---|---|
| 新增失败 | 本次答错、基线答对 | id、课程、术语、模型输出 |
| 已修复 | 本次答对、基线答错 | id、课程、术语 |
| 基线中没有记录的条目 | 基线的两个列表里都没有这个 id（多半是新加的条目） | id、课程、术语 |

**新增失败项不影响退出码**。提示词或模型改动的 PR 要逐条复核新增失败项，写明接受或拒绝这次回退的理由（AGENTS.md 第 6 节"测试"）。

## 运行

```bash
# 对假模型跑样例数据（tests/fixtures 中的合成样例，不是真基准集）
uv run scripts/run-eval.py --suite terms --model fake \
  --benchmark eval/tests/fixtures/terms.sample.jsonl \
  --predictions eval/tests/fixtures/fake-predictions.sample.jsonl \
  --baseline eval/tests/fixtures/baseline.sample.json --report eval/reports/terms.md

# 真基准集（T-08 标注完成后）：默认读 eval/benchmark/terms.jsonl
uv run scripts/run-eval.py --suite terms --model <模型> \
  --baseline eval/baselines/latest.json --report eval/reports/terms.md

# 把本次结果存成新的基线
uv run scripts/run-eval.py --suite terms --model <模型> --write-baseline eval/baselines/latest.json

# 跑脚本自身的测试（CI 的 eval 工作流也跑这一条）
uv run --no-project --python 3.12 python -m unittest discover -s eval/tests -v
```

| 参数 | 说明 |
|---|---|
| `--suite` | 基准子集，目前只有 `terms` |
| `--model` | 模型，必填。目前只有 `fake`：从 `--predictions` 文件读取答案，每行 `{"id": ..., "output": ...}`；缺失的 id 视为空输出（判错） |
| `--benchmark` | 基准集路径，默认 `eval/benchmark/<suite>.jsonl` |
| `--baseline` | 基线文件。不给时只出报告，不做比较 |
| `--report` | 报告输出路径。不给时报告打印到标准输出 |
| `--write-baseline` | 把本次逐条结果写成新格式的基线（不含标准译法）；只写基线、不出报告，不能和 `--report` 同时用 |

报告是 Markdown，包括正确率、答对数和总数、基线、与基线的差值（仅供参考）、结论、上面三节逐条比较，以及全部答错条目的 id、课程、术语和模型输出。**报告和基线都不展示标准译法**，免得有人借报告读测试集答案来调提示词。

实现在 `scripts/evallib/`：`terms.py`（基准集、判对、假模型）、`baseline.py`（基线读取与逐条比较）、`report.py`（85% 门槛与报告）、`output.py`（输出文件的安全写入）。

### 输出文件的安全规则

- **一条命令只写一个文件**：`--report` 和 `--write-baseline` 不能同时用（退出码 2）。两个文件没法一起原子替换，第二个写失败时第一个已经被换掉了，所以不支持同时写。用 `--write-baseline` 时只写基线、打印一行摘要，不出报告；要看报告就再跑一次。
- 输出路径不能指向任何输入文件（`--benchmark`、`--predictions`、`--baseline`），违反时退出码 2，不写任何文件。路径比较会考虑 Windows 去掉末尾点和空格的规则（`out.json.` 等同 `out.json`）。
- **唯一例外**：`--write-baseline` 可以和 `--baseline` 相同，用来原地更新基线（旧基线先读进内存再比较，然后才替换）。
- 先编码再写文件：编码失败（如 id 是孤立代理项 `\ud800`）时不动任何文件。
- 先写到同目录的临时文件，再原子替换：写失败时旧文件保持原样。
- **已知限制**：覆盖已有文件后，新文件使用所在目录的继承权限，不保留旧文件单独设置的权限（Python 标准库无法复制 Windows ACL）。输出只有报告和基线，都不含用户原文和密钥；基线在 git 里可以恢复。

### 退出码

| 退出码 | 含义 |
|---|---|
| 0 | 正确率 ≥ 85%（正好 85.00% 也算通过） |
| 1 | 正确率 < 85%，不得合并 |
| 2 | 用法、数据或写入错误：文件不存在、不是 UTF-8、JSON 不合法或数字超长、缺字段、id 重复、基线格式不对或正确率与列表不符、suite 不一致、同时给 `--report` 和 `--write-baseline`、输出路径指向输入文件、写入失败、未知参数等。出错时不会替换已有的文件 |

门槛用整数比较 `答对数 × 100 ≥ 85 × 总数`，不受浮点误差影响。报告里的正确率**向下截断**到两位小数（84.996% 显示为 84.99%），显示值和结论不会互相矛盾。与基线的差值和新增失败项都**不影响**退出码。旧版的 `--threshold`（"比基线下降超过 1 个百分点"）已删除。

## 纪律（AGENTS.md 第 7 节）

- `benchmark/` 是测试集，**只能用来测，不能用来调提示词**；调优用 `dev/`。
- 不要读取测试集答案来"修"提示词。
