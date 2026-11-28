package app.ferry.core.database

import app.ferry.core.model.Authority
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.TermBinding
import app.ferry.core.model.TermOccurrence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** data-model.md 第 6 节"导入的提交单元"第 2–4 步，以及第 1 节 Term / Sense 的合并。 */
@RunWith(RobolectricTestRunner::class)
class ExtractionWriterTest : ExtractionTestBase() {
    @Test
    fun newTermUsesChosenIndexAndMarksEveryRequestedSegment() = runTest {
        val result = writer.submit(batch(ids.take(3), heap(ids[0], ids[1], chosen = "二元堆", confidence = 0.93f)))
        assertEquals(ExtractionResult(written = ids.take(3), skipped = emptyList()), result)
        val t = term()!!
        assertEquals(listOf("二叉堆", "二元堆"), t.senses.map { it.translation })
        assertEquals(senseId("二元堆"), t.chosenSenseId)
        assertEquals(listOf("binary heap"), t.surfaceForms)
        for (id in ids.take(2)) {
            val expected = TermBinding(id, t.id, t.chosenSenseId, start = 2, end = 13, confidence = 0.93f)
            assertEquals(listOf(expected), bindings(id))
        }
        // 没抽到术语的段落也标为已抽取；本批之外的段落不动
        assertEquals(listOf(clock, clock, clock, null, null), ids.map { extractedAt(it) })
    }

    @Test
    fun reimportOpensExistingDocumentAndContinuesWithUnextractedSegments() = runTest {
        writer.submit(batch(ids.take(2), heap(ids[0])))
        val again = doc.copy(id = "d-again", importedAt = doc.importedAt + 1)
        val reimported = ImportWriter(db).importDocument(again, segs.map { it.copy(docId = again.id) })
        assertEquals(ImportResult.Existing(doc.id), reimported)
        val pending = writer.pendingSegments(doc.id).map { it.id }
        assertEquals(ids.drop(2), pending)
        clock += 1
        val rest = writer.submit(batch(pending, heap(*pending.toTypedArray())))
        assertEquals(ExtractionResult(pending, emptyList()), rest)
        assertEquals(emptyList<String>(), writer.pendingSegments(doc.id).map { it.id })
        assertEquals(1L, count("document"))
        assertEquals(1L, count("term"))
        assertEquals(4L, count("term_binding"))
    }

    /** 第 6 节第 3 步：幂等靠"已抽取就跳过"，包括两次提交之间做过纠错、撤销。 */
    @Test
    fun resubmittingTheSameBatchChangesNothing() = runTest {
        val between = listOf<Pair<String, suspend () -> Unit>>(
            "直接重放" to {},
            "中间纠错" to { correct("堆一", seq = 1) },
            "中间纠错又撤销" to { undo(correct("堆二", seq = 2)) }
        )
        val b = batch(
            ids.take(3),
            heap(ids[0], ids[2], chosen = "二元堆"),
            heap(ids[1], senses = listOf("二叉堆", "堆三")).named("Binary  Heap")
        )
        writer.submit(b)
        for ((name, action) in between) {
            action()
            val before = snapshot()
            clock += 1_000
            assertEquals(name, ExtractionResult(emptyList(), ids.take(3)), writer.submit(b))
            assertEquals(name, before, snapshot())
        }
    }

    /** 本批里一部分段落已抽取：只写其余段落；只落在已抽取段落上的术语整条忽略（不建 Term、不并 surfaceForms）。 */
    @Test
    fun alreadyExtractedSegmentsInABatchAreDiscarded() = runTest {
        writer.submit(batch(ids.take(1), heap(ids[0])))
        val onlyOld = heap(ids[0], surface = "binary")
        val mixed = heap(ids[0], ids[1], surface = "binary heap")
        val result = writer.submit(batch(ids.take(2), onlyOld, mixed))
        assertEquals(ExtractionResult(written = listOf(ids[1]), skipped = listOf(ids[0])), result)
        assertNull(term("binary"))
        assertEquals(1, bindings(ids[0]).size)
        assertEquals(1, bindings(ids[1]).size)
    }

    @Test
    fun sameLemmaKeyMergesIntoOneTermAcrossAndWithinBatches() = runTest {
        writer.submit(batch(listOf(ids[0]), heap(ids[0])))
        // lemmaKey 相同：大小写、不换行空格、首尾空白都不影响身份（ADR-0003 D11）
        val upper = heap(ids[1], senses = listOf("二叉堆", "堆三"), chosen = "堆三").named(" Binary${Char(0xA0)}HEAP ")
        val plural = ExtractedTerm(
            lemma = "binary heap",
            occurrences = listOf(ids[2], ids[3]).map { TermOccurrence(it, 2, 13, "binary heap") },
            senses = listOf(sense("二叉堆")),
            chosenSenseIndex = 0,
            confidence = 0.5f
        )
        writer.submit(batch(listOf(ids[1], ids[2], ids[3]), upper, plural))
        assertEquals(1L, count("term"))
        val t = term()!!
        assertEquals("binary heap", t.lemma)
        assertEquals(listOf("binary heap"), t.surfaceForms)
        // Sense 按 (termId, subjectTag, translation) 复用：二叉堆、二元堆来自第一批，堆三是新的
        assertEquals(listOf("二叉堆", "二元堆", "堆三"), t.senses.map { it.translation })
        assertEquals(senseId("二叉堆"), t.chosenSenseId)
        // 已有 Term：用本课的 chosenSenseId，忽略响应的 chosen_sense_index
        for (id in ids.take(4)) assertEquals(listOf(t.chosenSenseId), bindings(id).map { it.senseId })
        assertEquals(listOf(0.9f, 0f, 0.5f, 0.5f), ids.take(4).map { bindings(it).single().confidence })
    }

    @Test
    fun newSurfaceFormsAreAppendedWithoutDuplicates() = runTest {
        writer.submit(batch(listOf(ids[0]), heap(ids[0])))
        exec("UPDATE segment SET text = 'A Binary Heaps! binary heap' WHERE id = '${ids[1]}'")
        val forms = heap(ids[1], surface = "Binary Heaps").named("binary heap").let {
            it.copy(occurrences = it.occurrences + TermOccurrence(ids[1], 16, 27, "binary heap"))
        }
        writer.submit(batch(listOf(ids[1]), forms))
        assertEquals(listOf("binary heap", "Binary Heaps"), term()!!.surfaceForms)
    }

    /** 抽取结果按唯一键复用本课已有的 PERSONAL 义项（纠错建的），不改它的 authority，也不新建一份。 */
    @Test
    fun existingPersonalSenseIsReusedAsIs() = runTest {
        writer.submit(batch(listOf(ids[0]), heap(ids[0])))
        correct("堆一", seq = 1)
        writer.submit(batch(listOf(ids[1]), heap(ids[1], chosen = "堆一", senses = listOf("二叉堆", "堆一"))))
        val personal = term()!!.senses.filter { it.translation == "堆一" }
        assertEquals(listOf(Authority.PERSONAL), personal.map { it.authority })
        assertEquals(listOf(personal.single().id to 1f), bindings(ids[1]).map { it.senseId to it.confidence })
    }

    @Test
    fun concurrentSubmissionsOfOneBatchWriteOnce() = runBlocking {
        val b = batch(ids, heap(*ids.toTypedArray()))
        val results = (1..2).map { async(Dispatchers.Default) { writer.submit(b) } }.awaitAll()
        assertEquals(setOf(ExtractionResult(ids, emptyList()), ExtractionResult(emptyList(), ids)), results.toSet())
        assertEquals(1L, count("term"))
        assertEquals(ids.size.toLong(), count("term_binding"))
    }
}
