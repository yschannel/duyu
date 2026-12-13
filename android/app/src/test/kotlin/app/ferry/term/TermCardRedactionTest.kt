package app.ferry.term

import app.ferry.core.model.Authority
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 术语卡的类型 toString 不带出原词、译名、释义、文档标题和原句（AGENTS.md 第 5 节）。
 * 等长替换：把每个私密字段换成等长的另一串，toString 必须不变；短值、只打印一部分也能查出。
 */
class TermCardRedactionTest {
    private fun card(lemma: String, translation: String, gloss: String, title: String, sentence: String) =
        TermCardState.Ready(
            TermCard(
                TermSense("t1", lemma, translation, gloss, Authority.MODEL),
                title,
                TermSourceRef("s1", 3, sentence)
            )
        )

    @Test
    fun equalLengthSubstitutionLeavesToStringUnchanged() {
        val a = card("ab", "堆", "gloss-a", "T", "Sentence A.")
        val b = card("xy", "树", "gloss-b", "U", "Sentence B.")
        assertEquals(a.toString(), b.toString())
        assertEquals(a.card.sense.toString(), b.card.sense.toString())
        assertEquals(a.card.source.toString(), b.card.source.toString())
    }

    @Test
    fun identifiersStayVisible() {
        val s = card("ab", "堆", "g", "T", "S.").toString()
        assert("t1" in s && "s1" in s && "MODEL" in s) { s }
    }
}
