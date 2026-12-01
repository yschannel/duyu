# ADR-0004：端侧 PDF 解析库选型与 parserVersion = 1 的含义

- **日期**：2026-12-01
- **状态**：提议（本 PR 合入即为已采纳）

## 背景

T-10（issue #59）要在手机上把 50 页以内的文本型 PDF 解析成按阅读顺序排好的 `Segment` 列表。计划书原定用 PDFium。

`data-model.md` 第 1 节规定段落 ID 的哈希输入以 `parserVersion` 开头，并且"PDF 解析库或段落切分规则有任何变化都要加 1"，但没有写版本 1 具体指什么，也没有写哈希输入用什么字符编码。重新导入同一文件时，`Document` 的业务唯一键 `(courseId, contentHash, parserVersion)` 撞键就直接打开已有文档、不再解析（ADR-0003 D1），所以解析输出一旦变了而版本号没变，旧文档的段落就会永远停在旧结果上。

## 决定

- **D1 解析库：PdfBox-Android `com.tom-roush:pdfbox-android:2.0.27.0`（Apache-2.0），不用 PDFium。** 选型由本人 2026-12-01 决定，理由（照录 issue #59"依赖决定"一节）：Beta 0.1 只解析 50 页以内的文本型 PDF，速度不是瓶颈；阅读顺序启发式要靠大量表驱动测试打磨，纯 Java 库能在 JVM 单元测试里运行，并直接提供逐字的坐标与字体。
- **D2 排除传递依赖 BouncyCastle**（`bcprov` / `bcpkix` / `bcutil-jdk15to18:1.72`，只服务加密 PDF）。本人 2026-12-01 在 T-10 会话中决定：严格符合"除 PdfBox-Android 外不新增依赖"，APK 也更小。需要密码或加密的 PDF 返回"暂不支持"（`UnsupportedReason.ENCRYPTED`），不抛异常。
- **D3 `parserVersion = 1` 指 T-10 合入时的这一套解析规则**：
  - PdfBox-Android 2.0.27.0 的文字抽取，加上 `android/core/domain/.../pdf/` 的阅读顺序启发式：分行与双栏判断、页眉页脚识别、段落切分（含跨栏跨页接续）、脚注后置、文本清理（展开 U+FB00 至 U+FB06 的拉丁连字、合并行尾断词连字符、代码块逐行保留换行）、段落角色判定、标题定级。
  - `structurePath` 用计数器生成，不用书里印的章节编号：1 级标题开新的 `ch`，2 级及更深的标题开新的 `sec`，每个段落（含标题本身）在当前 `ch/sec` 内从 `p1` 计；第一个标题之前的段落记在 `ch0/sec0`。
  - **什么时候加 1**：任何会让同一份 PDF 的解析输出（段落切分、顺序、`text`、`structurePath`、`role`、`page`、`bbox`）发生变化的改动，包括升级 PdfBox-Android 版本、调整启发式阈值。输出逐字不变的纯重构不加。理由同背景：版本号不变时重新导入不会重新解析。
- **D4 哈希输入编码**：`Segment.id` 的哈希输入按 UTF-8 编码后再算 SHA-256（契约没有写编码，这里补上实现采用的约定）。`data-model.md` 本 PR 不改，是否写进契约由本人决定。
- **D5 "暂不支持"的判定**：超过 50 页（`TOO_MANY_PAGES`）；有文本层的页（至少 10 个非空白字符）不到一半，视为扫描件（`SCANNED`）；加密（`ENCRYPTED`）；文件损坏或不是 PDF（`UNREADABLE`）。这四种都返回结果，不抛异常。

## 后果

- 好处：解析和启发式都能在 JVM 单元测试里跑，不需要模拟器；BouncyCastle 不进 APK。
- 代价：PdfBox-Android 最后一次发布是 2023-01，之后没有更新，出了解析问题只能自己绕；加密 PDF 一律不支持。
- APK 体积：debug 包实测增加约 2.6 MB（数字见 T-10 的 PR）。
- 以后要注意：调整 `core/domain/.../pdf/` 的任何阈值或规则时，先判断输出会不会变；会变就把 `PARSER_VERSION` 加 1，并在本 ADR 后追加一行，写明版本号和改了什么。按 `data-model.md`，版本变了之后，旧的术语绑定、译文缓存、出处都不沿用，界面提示重新导入。
