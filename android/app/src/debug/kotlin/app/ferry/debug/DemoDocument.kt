package app.ferry.debug

import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportResult
import app.ferry.core.database.ImportWriter
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.domain.pdf.segmentId
import app.ferry.core.domain.pdf.sha256Hex
import app.ferry.core.domain.translation.bindingFingerprint
import app.ferry.core.model.Authority
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.ExtractedSense
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.model.Translation

/**
 * 仅 debug 构建：写入一份一章规模（300 段）的示例文档，供模拟器上手动截图和滚动验证（T-11）。
 * 只经公开的事务写入类写库；示例译文的模型 ID 写成 `demo-seed`，AiLabel 上能看出不是真实模型输出。
 * 重复调用时 ImportWriter 按业务唯一键返回已有文档，不再写入。
 */
object DemoDocument {
    const val EXTRA = "seed_demo"

    private const val COURSE_ID = "demo-course"
    private const val DOC_ID = "demo-doc"
    private const val PARAGRAPHS = 300
    private const val HEADING_EVERY = 25
    private const val BATCH = 40
    private const val TERM = "heap"

    // 段落按三段一轮：第 0 段有译文，第 1 段已抽取但没有译文，第 2 段不抽取（"正在分析术语"）
    private const val CYCLE = 3
    private const val TRANSLATED_SLOT = 0
    private const val UNEXTRACTED_SLOT = 2
    private const val DEMO_CONFIDENCE = 0.9f

    private val SENTENCES = listOf(
        "A heap is a complete binary tree in which every node satisfies the heap property.",
        "Building a heap from an unordered array takes linear time when nodes are sifted down from the middle.",
        "Each extraction from a heap removes the root and restores order in O(log n) steps.",
        "Heapsort repeatedly moves the maximum of the heap to the end of the array."
    )
    private val DEMO_SUSPECT = SuspectFlag(SuspectKind.NUMBER, 0, 1, 0, 1, "示例疑点", emptyList())
    private const val DEMO_TRANSLATION = "堆是一棵完全二叉树，其中每个结点都满足堆性质。（示例译文）"

    suspend fun seed(db: FerryDatabase): String? {
        if (db.courseSpaceDao().get(COURSE_ID) == null) {
            db.courseSpaceDao().insert(
                CourseSpace(COURSE_ID, "Data Structures (demo)", Subject.CS, null, emptyList(), 0L, 0L).toEntity()
            )
        }
        val hash = sha256Hex("ferry-demo-document".toByteArray(Charsets.UTF_8))
        val segments = segments(hash)
        val document = Document(DOC_ID, COURSE_ID, "Chapter 6 · Heapsort (demo)", DocSource.PDF_TEXT, hash, 1, 1, 0L)
        val result = ImportWriter(db).importDocument(document, segments)
        if (result is ImportResult.Created) {
            extract(db, segments)
            translate(db, segments)
        }
        return result.docId
    }

    private fun segments(hash: String): List<Segment> = List(PARAGRAPHS) { i ->
        val heading = i % HEADING_EVERY == 0
        val text = if (heading) {
            "6.${i / HEADING_EVERY + 1} Heaps, part ${i / HEADING_EVERY + 1}"
        } else {
            SENTENCES[
                i %
                    SENTENCES.size
            ]
        }
        val path = "ch6/p$i"
        Segment(
            id = segmentId(1, COURSE_ID, hash, path, "$text [$i]"),
            docId = DOC_ID,
            order = i,
            structurePath = path,
            role = if (heading) SegmentRole.HEADING else SegmentRole.BODY,
            text = "$text [$i]",
            page = 1 + i / HEADING_EVERY,
            bbox = null,
            termsExtractedAt = null
        )
    }

    /** 每三段留一段不抽取，阅读页上能看到"正在分析术语"。 */
    private suspend fun extract(db: FerryDatabase, segments: List<Segment>) {
        val writer = ExtractionWriter(db)
        segments.filterIndexed { i, _ -> i % CYCLE != UNEXTRACTED_SLOT }.chunked(BATCH).forEach { batch ->
            val occurrences = batch.mapNotNull { s ->
                val at = s.text.indexOf(TERM)
                if (at < 0) null else TermOccurrence(s.id, at, at + TERM.length, TERM)
            }
            val term = ExtractedTerm(
                lemma = TERM,
                occurrences = occurrences,
                senses = listOf(ExtractedSense("ds", "堆", "数据结构中的堆", Authority.STANDARD)),
                chosenSenseIndex = 0,
                confidence = DEMO_CONFIDENCE
            )
            writer.submit(
                TermExtractionBatch(
                    COURSE_ID,
                    batch.map {
                        it.id
                    },
                    if (occurrences.isEmpty()) emptyList() else listOf(term)
                )
            )
        }
    }

    /** 每三段给一段写当前指纹下的示例译文；第 3 段带一个疑点。 */
    private suspend fun translate(db: FerryDatabase, segments: List<Segment>) {
        segments.filterIndexed { i, _ -> i % CYCLE == TRANSLATED_SLOT }.forEachIndexed { n, s ->
            val fingerprint = bindingFingerprint(db.termBindingDao().getBySegment(s.id).map { it.toModel() })
            val flags = if (n == 1) listOf(DEMO_SUSPECT) else emptyList()
            val translation = Translation(
                s.id, fingerprint, DEMO_TRANSLATION, emptyList(), flags, DEMO_CONFIDENCE, "demo-seed", "demo", false, 0L
            )
            db.translationDao().insert(
                translation.toEntity()
            )
        }
    }
}
