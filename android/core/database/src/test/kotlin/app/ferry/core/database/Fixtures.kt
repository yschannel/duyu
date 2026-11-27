package app.ferry.core.database

import app.ferry.core.model.Authority
import app.ferry.core.model.BBox
import app.ferry.core.model.BindingChange
import app.ferry.core.model.Correction
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.Mastery
import app.ferry.core.model.Provenance
import app.ferry.core.model.ProvenanceKind
import app.ferry.core.model.ReadingDay
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Sense
import app.ferry.core.model.Subject
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.Term
import app.ferry.core.model.TermBinding
import app.ferry.core.model.TermState
import app.ferry.core.model.TermUsage
import app.ferry.core.model.Translation

/** 测试用的一门课：字段尽量取满，含补充平面字符（\uD835\uDC65，2 个 UTF-16 码元）和空值。 */
object Fixtures {
    const val MATH_X = "\uD835\uDC65"
    const val T0 = 1_764_000_000_000L

    val course = CourseSpace(
        id = "c0000000-0000-4000-8000-000000000001",
        name = "数据结构",
        subject = Subject.CS,
        textbook = "Algorithms, 4th ed.",
        syllabusKeywords = listOf("heap", "图 \"带引号\"", MATH_X),
        glossaryVersion = 3,
        createdAt = T0
    )
    val otherCourse = course.copy(id = "c0000000-0000-4000-8000-000000000002", name = "操作系统", textbook = null)

    val document = Document(
        id = "d0000000-0000-4000-8000-000000000001",
        courseId = course.id,
        title = "Chapter 3 Heaps",
        source = DocSource.PDF_TEXT,
        contentHash = "ab".repeat(32),
        parserVersion = 1,
        pageCount = 12,
        importedAt = T0 + 1
    )

    fun segment(i: Int, docId: String = document.id, prefix: String = "a") = Segment(
        id = "$prefix${i.toString().padStart(15, '0')}",
        docId = docId,
        order = i,
        structurePath = "ch3/sec1/p$i",
        role = SegmentRole.entries[i % SegmentRole.entries.size],
        text = "A binary heap stores $MATH_X in slot $i.",
        page = 1 + i / 4,
        bbox = if (i % 2 == 0) BBox(10.5f, 20f, 300.25f, 40f) else null,
        termsExtractedAt = null
    )

    val segments = (0 until 5).map { segment(it) }

    val chosenSense = Sense("s0000000-0000-4000-8000-000000000001", "ds", "二叉堆", "一种完全二叉树", Authority.STANDARD)
    val otherSense = Sense("s0000000-0000-4000-8000-000000000002", "ds", "二元堆", "同上的另一种译法", Authority.MODEL)
    val term = Term(
        id = "t0000000-0000-4000-8000-000000000001",
        courseId = course.id,
        lemma = "binary heap",
        surfaceForms = listOf("binary heaps", "Binary Heap"),
        senses = listOf(chosenSense, otherSense),
        chosenSenseId = chosenSense.id
    )

    val binding = TermBinding(segments[1].id, term.id, chosenSense.id, start = 2, end = 13, confidence = 0.875f)
    val bindingToOther = TermBinding(segments[2].id, term.id, otherSense.id, start = 2, end = 13, confidence = 0f)

    val translation = Translation(
        segmentId = segments[1].id,
        bindingFingerprint = "f".repeat(64),
        text = "一个二叉堆在槽位中存放 $MATH_X。",
        termUsage = listOf(TermUsage(term.id, "binary heap", "二叉堆", matched = true)),
        flags = listOf(
            SuspectFlag(SuspectKind.NUMBER, 30, 31, null, null, "数字需核对", emptyList()),
            SuspectFlag(SuspectKind.LOW_CONFIDENCE_TERM, 2, 13, 2, 5, "义项不确定", listOf("二元堆", "堆"))
        ),
        confidence = 0.9f,
        modelId = "deepseek-chat",
        promptVersion = "translate.v1",
        isOffline = false,
        createdAt = T0 + 2
    )

    val correction = Correction(
        id = "r0000000-0000-4000-8000-000000000001",
        courseId = course.id,
        termId = term.id,
        fromSenseId = chosenSense.id,
        toSenseId = otherSense.id,
        changes = listOf(BindingChange(segments[1].id, 2, 13, chosenSense.id, otherSense.id, 0.875f, 1f)),
        createdAt = T0 + 3,
        seq = 7,
        undone = false
    )

    val mastery = Mastery(term.id, TermState.SEEN, stability = null, difficulty = null, lastReviewAt = null)
    val provenance = Provenance(
        id = "p0000000-0000-4000-8000-000000000001",
        termId = term.id,
        kind = ProvenanceKind.READING,
        docId = document.id,
        segmentId = segments[1].id,
        page = 1,
        at = T0 + 4
    )
    val readingDay = ReadingDay(course.id, "2026-11-27", dwellMs = 61_000)
}
