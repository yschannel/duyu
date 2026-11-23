# Playbook：处理一个 issue

> 适用于所有 agent（Claude Code、Codex、DeepSeek Harness）。规则以根目录 `AGENTS.md` 第 4 节为准，本文件是它的操作细节。
> 人在哪些地方介入、看什么，见 `docs/collaboration.md` 第 2 节。

## 1. 准备
1. `git switch main && git pull --rebase origin main`
2. 读 `AGENTS.md` → `docs/INDEX.md` → `docs/memory/status.md` → issue（`gh issue view <N>`）。
3. **只**打开 issue"参考"一栏列出的文件；在 `android/` 或 `backend/` 下工作时加读该目录的 `AGENTS.md`。
4. 如果任务涉及用户可见功能，在 `docs/memory/feature-map.md` 找到对应行，记下"用户能看到的结果"。
5. 开分支：`feat/<issue-id>-<主题>`（如 `feat/a-01-backend-skeleton`）；只改文档用 `docs/…`，杂项用 `chore/…`。

## 2. 复述与计划（交给人，等确认）
按下面的格式回复，然后**停下来**：
- **目标**：一两句话。
- **验收标准**：逐条复述，并写出每条打算怎么证明。
- **计划**：表格列出 要改的文件 → 改什么；第一步必须是写测试。
- **待定问题**：歧义、与 `docs/` 矛盾、超出 Beta 0.1、需要改共管目录或契约、需要新增依赖、本机缺工具。每条给出你的建议。

## 3. 实现
1. 先写失败的测试，运行并确认它**因为功能缺失而失败**（不是因为语法错误），单独提交：`test(<issue-id>): …`。
2. 写实现让测试通过，提交：`feat(<issue-id>): …`。
3. 文件只改 issue"允许改动的范围"内的；发现需要越界，停下来说明。
4. 同一个失败测试连续两次修不好 → 停下来报告，不要第三次瞎试。

## 4. 自证
- 运行 `AGENTS.md` 第 3 节里与改动相关的命令，保存完整输出。
- 界面改动：截图测试 + `verify-android.sh`；提示词或模型改动：`run-eval.py` 报告。
- 对照 issue 的每一条验收标准，写下"证明方式 + 结果"。证明不了的，明说原因，不要勾选。

## 5. 记忆
- `docs/memory/status.md` 末尾追加一行。
- 新增或改变了用户可见功能：在 `feature-map.md` 填写对应行的"主要代码 / 怎么验证 / 状态"。
- 踩到了还不能自动化的坑：`lessons.md` 末尾追加一行。

## 6. 开 PR
1. 再次 `git pull --rebase origin main`，重跑自证命令。
2. `git push -u origin <分支>`，按 `.github/pull_request_template.md` 填写：
   - "改了什么"：agent 写；
   - "为什么这样做"：**留空给人写**；
   - "证据"：粘贴命令输出（可折叠），逐条对应验收标准；
   - "模型记录"：填作者模型，审查模型留给人填。
3. 需要改共管文件但无权改的，在 PR 描述里单列"建议"。

## 7. 交还给人
用三五句话说明：做了什么、哪些已验证、哪些没验证及原因、有哪些需要人决定的事。
