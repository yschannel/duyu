# eval/ — 渡语学科语言基准

本目录存放评测集和评测脚本的测试。基准集总体设计见 `docs/plan/project-plan-v1.2.md` 附录 C。

## 目录

| 路径 | 内容 |
|---|---|
| `benchmark/` | **测试集**：只用来测，不能用来调提示词（见下方"纪律"） |
| `dev/` | **开发集**：调提示词只用这里的数据（`dev/terms.jsonl`、`dev/extract-segments.jsonl`，格式与 benchmark 相同） |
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
| `accepted` | 字符串列表 | 是 | 在**这条语境下**可接受的中文译法，至少一项；两名标注者都给出的才放进来，分歧由仲裁决定（认定方式见下方"标注规则"） |
| `course` | 字符串 | 否 | 课程，如 `操作系统`、`数据结构`、`计算机组成`、`线性代数`、`机器学习` |
| `tags` | 字符串列表 | 否 | 标签。`ambiguous` 表示跨学科歧义术语（如 *kernel*、*page*、*moment*） |

同一个英文术语在不同课程中可以出现多条，各自带不同的 `context` 和 `accepted`，这正是歧义术语要考的内容。

### 判对规则

模型输出和 `accepted` 中**任意一项**在规范化后完全相等，就算答对。规范化包括：

1. Unicode NFKC，例如全角 `Ｃａｃｈｅ` 会变成半角 `Cache`；
2. 去掉首尾空白，中间的连续空白合并成一个空格；
3. 英文字母不区分大小写。

只"包含"正确译法不算对，比如 `哈希表结构` 不等于 `哈希表`。空输出算错。

## 标注规则（T-08，第一版：benchmark 50 条 + dev 20 条）

**教材来源**：*Open Data Structures (in Java)*，Edition 0.1G，Creative Commons Attribution 许可（书中未注明版本），opendatastructures.org。`context` 只取原文中含术语的一整句（≤ 200 字符），不含代码、引用编号和人名。课程全部为 `数据结构`。PDF 文本抽取会丢掉上下标和行尾断开的连字符，这些按原书补回：上下标用 TeX 记法（如 `L_0`、`L_{r−1}`、`n^2`、`n/2^i`），连字符照原文（如 `B-tree`）。

**候选与分组**（标注之前完成）：

1. 用 DeepSeek（经 `backend/app/llm/gateway.py`，返回的模型 ID 为 `deepseek-flash`）从正文中按章随机取段，只抽英文术语和原句，**不要译法**；原句必须能在原文中原样找到，否则丢弃。跳过前言、代码和各章 "Discussion and Exercises"。
2. 术语按规范化形式合并（NFKC、连字符视为空格、小写、简单单复数归一）；一个术语是另一个的连续子词组（如 `height` 与 `height of the tree`）时并成一组。
3. 用种子 `20261128` 打乱各组，**整组**依次填入 benchmark 50 / dev 20 / 备用 10，所以同一术语组不会同时出现在 benchmark 和 dev；id `ds-0001`…`ds-0080` 在分组后打乱编号，看不出所属集合。

**`accepted` 的认定**（2026-11-28 本人决定；一人开发，标注者不是翻译方向的领域专家）：

1. 两个**非 DeepSeek** 模型各自独立标注，互相看不到答案：Claude（`claude-opus-5-5`，agent 会话内）与 GPT（ChatGPT 网页，GPT-6.2 Astra，极高推理档）。DeepSeek 只用于抽候选，不参与标注，因为它是 T-09 的被测模型。
2. `accepted` **只收两边都给出的译法**（按上面的规范化比较）。中英混排的译法同时收一个去掉中英之间空格的写法（判对规则不去这种空格），如 `FIFO 队列` 与 `FIFO队列`。
3. 至少一方标"低把握"的 15 条，加上从两边一致的条目中随机抽查的 10 条（种子同上），逐条在**术语在线**（全国科学技术名词审定委员会）查证：查到审定名的以审定名为依据；查不到审定名、且两个模型都没把握或中文没有统一译名的弃用，从备用按 id 顺序补位（补位不能与另一集合的术语组冲突）。
4. 本版结果：查证 25 条（按唯一 id 计），其中 3 条整词对上审定名（`binary search tree` 两条 = 二叉查找树，`Stack` = 栈）；4 条只对上相近词条或组成词（`leaf` ← leaf node = 叶节点，`FIFO queue` ← first in first out = 先进先出，`random permutation` ← permutation = 排列，`binary trie` ← trie = 检索树，又称字典树），这 4 条的 `accepted` 仍以两边一致为准；`Stack` 按审定名补收 `栈`。弃用 7 条（`credit scheme`、`run of length k`、`credit invariant`、`splice`、`backing array`、`jump pointer`，以及备用中的 `right-flip`），benchmark 由备用补入 6 条。
5. Codex 第 1 轮审查后：`uniformly at random`（ds-0019）的 context 从冒号后起句，完整原句含 "Lemma 5.3" 交叉引用，书中另一处同词句子在习题里，按第 3 条弃用，由备用按 id 顺序补入 `left-leaning property`（ds-0069，两边一致）。合计弃用 8 条、补位 7 条。

**已知局限**：

- 两个标注模型都是大模型，可能在同一处一起出错；只有查证过的 25 条经过术语在线查证和本人仲裁，其余 `accepted` 的依据是"两个模型一致"。
- 候选由 DeepSeek 抽取，模型认得的术语更容易入选，T-09 评测 DeepSeek 时成绩可能偏高。
- `accepted` 只收两边一致的译法，常见同义说法可能漏收（模型答对也会被判错）。T-09 复核新增失败项时，确认是漏收的，查证后在单独的 PR 里补进 `accepted` 并写明依据（本人 2026-11-28 确认）。补标前冻结版的原始成绩照常保留，补标后用同一批预测另算新版成绩，两个成绩都对照 85% 门槛。
- 只有一门课、一本教材；`tags` 本版未标注。
- 按条计分：同一术语组的多条（benchmark 中 `amortized analysis`、`heap property`、`parent pointers`、`data structure`、`binary search tree` 各两条）各算一分，同一个错误会被计两次。
- 有 2 条（`Stack`、`Treap`）的 `accepted` 含英文原词，模型原样输出英文也算对，即 benchmark 的 2/50（4 个百分点）不考翻译。

标注用的中间文件（候选池、两份模型答案、仲裁清单）不入库，查证结果和每条取舍的依据记在 T-08 的 PR 里。

## `extract-segments.jsonl` 格式（术语抽取子集，T-14）

`benchmark/extract-segments.jsonl`（20 段，验收用）和 `dev/extract-segments.jsonl`（10 段，调 `extract.v1` 只用这里）格式相同。JSONL，每行一段：

```json
{"id": "ext-0001", "course": "数据结构", "role": "BODY", "text": "A binary heap is a complete binary tree ...", "terms": ["binary heap", "complete binary tree", {"surface": "key", "skip": [1]}]}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `id` | 是 | 全文件唯一，`ext-0001`…，打乱编号，看不出所属集合 |
| `text` | 是 | 教材原文一段，原样，不改空白和字符 |
| `terms` | 是 | 金标准：术语在原文里的写法。字符串表示**每一处**整词出现（不分大小写）都算；`{"surface", "skip": [k]}` 排除第 k 次出现（从 0 数），用于同一个词在某处不是术语的情况 |
| `course` / `role` | 否 | 课程名（默认空）、段落角色（默认 `BODY`） |

偏移不用手写：评测按"整词、不分大小写、空白宽松、长的优先、互不重叠"把写法展开成出现位置（码点下标），规则与线上 `backend/app/terms/matcher.py` 一致；写法在原文里一处都找不到时报错。主指标是出现位置完全一致的 micro F1，门槛 0.75；"有重叠就算"的宽松 F1 只作参考。

**怎么算术语**（核对时照这一条改 `terms`）：学科里有专门含义、学生需要查的名词短语——概念、数据结构、算法、操作、性质、度量，包括按术语义使用的基础词（`node`、`array`、`vertex`）；取最长的完整术语（标了 `complete binary tree` 就不用再标里面的 `binary tree`）。**不算**：公式、变量、单个字母、数字、复杂度式子（`n`、`T(n)`、`O(n log n)`）、代码标识符、单独的人名、普通英文词。

**来源**（方案 A，2026-12-08 本人决定）：`scripts/evallib/annotate_extract.py` 用 `pdftotext` 从教材切段，固定种子抽 30 段（含公式或变量的至少 5 段），经网关用 DeepSeek 预标写法，再由本人逐段核对修改；agent 不读测试集。调优只用开发集。`pdftotext` 原样输出的排版连字（`ﬁ`、`ﬀ` 等，单个字符）一律展开成普通字母（2026-12-08 本人决定）：后端的术语规则只认 ASCII 字母、词库也按普通拼写查，不展开的话这些词必然漏抽；客户端解析出的文本是否带连字另行核对。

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

# 真基准集：默认读 eval/benchmark/terms.jsonl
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
- 输出路径不能指向任何输入文件（`--benchmark`、`--predictions`、`--baseline`），违反时退出码 2，不写任何文件。两个路径都存在时按文件身份比较，所以经符号链接或硬链接指向输入也会被拒绝；否则按各平台打开文件的规则比较：Windows 按字面消去 `..`、去掉末尾的点和空格（`out.json.` 等同 `out.json`），Linux / macOS 逐级解析符号链接（`link/../x` 指链接目标的上一级目录，不一定是 `./x`；末尾带点是另一个合法文件名）。
- **唯一例外**：`--write-baseline` 可以和 `--baseline` 相同，用来原地更新基线（旧基线先读进内存再比较，然后才替换）。
- 先编码再写文件：编码失败（如 id 是孤立代理项 `\ud800`）时不动任何文件。
- 先写到同目录的临时文件，再原子替换：写失败时旧文件保持原样。
- 写入或替换失败后临时文件又删不掉时，报错里仍是原来的失败原因，并给出残留的临时文件路径（形如 `.<文件名>.xxxx.tmp`），需要手动删除。
- **已知限制**：覆盖已有文件后，新文件使用所在目录的继承权限，不保留旧文件单独设置的权限（Python 标准库无法复制 Windows ACL）。输出只有报告和基线，都不含用户原文和密钥；基线在 git 里可以恢复。

### 退出码

| 退出码 | 含义 |
|---|---|
| 0 | 正确率 ≥ 85%（正好 85.00% 也算通过） |
| 1 | 正确率 < 85%，不得合并 |
| 2 | 用法、数据或写入错误：文件不存在、不是 UTF-8、JSON 不合法或数字超长、缺字段、id 重复、基线格式不对或正确率与列表不符、suite 不一致、同时给 `--report` 和 `--write-baseline`、输出路径指向输入文件、写入失败、未知参数等。出错时不会替换已有的文件 |

**标准输出写不进去时**（例如接到 `| head -1`，读端提前关闭）也是退出码 2，不会是 Python 自己的 120：

- 报告打印到标准输出：报告没有完整输出，报错不会说"已写入"。要完整报告请用 `--report` 写文件。
- `--report` 或 `--write-baseline`：文件**已经写好**，只是之后那一行摘要没能打印；报错会写明"已写入"。这是"出错时不会替换已有的文件"的唯一例外。

门槛用整数比较 `答对数 × 100 ≥ 85 × 总数`，不受浮点误差影响。报告里的正确率**向下截断**到两位小数（84.996% 显示为 84.99%），显示值和结论不会互相矛盾。与基线的差值和新增失败项都**不影响**退出码。旧版的 `--threshold`（"比基线下降超过 1 个百分点"）已删除。

## 纪律（AGENTS.md 第 7 节）

- `benchmark/` 是测试集，**只能用来测，不能用来调提示词**；调优用 `dev/`。
- 不要读取测试集答案来"修"提示词。
