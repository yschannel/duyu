package app.ferry.core.database.mapping

import app.ferry.core.database.Fixtures
import app.ferry.core.model.BindingChange
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.TermUsage
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** 五个 JSON 列：编码后再解码得到原值；存储格式固定，改字段名会让已存数据读不出来。 */
class JsonColumnsTest {
    private val stringLists: List<List<String>> = listOf(
        emptyList(),
        listOf(""),
        listOf("heap", "binary heaps"),
        listOf("引号 \" 反斜杠 \\ 换行 \n 制表 \t", Fixtures.MATH_X, "\u00A0")
    )

    @Test
    fun stringListsRoundTrip() {
        for (list in stringLists) {
            assertEquals(list, JsonColumns.decodeStrings(JsonColumns.encodeStrings(list)))
        }
    }

    @Test
    fun termUsageRoundTrip() {
        val cases =
            listOf(emptyList(), Fixtures.translation.termUsage, listOf(TermUsage("t", "x", "", matched = false)))
        for (list in cases) assertEquals(list, JsonColumns.decodeTermUsage(JsonColumns.encodeTermUsage(list)))
    }

    @Test
    fun flagsRoundTripForEveryKind() {
        val flags = SuspectKind.entries.mapIndexed { i, kind ->
            SuspectFlag(
                kind,
                i,
                i + 2,
                if (i % 2 ==
                    0
                ) {
                    null
                } else {
                    i
                },
                if (i % 2 == 0) null else i + 1,
                "说明$i",
                listOf("候选$i")
            )
        }
        assertEquals(flags, JsonColumns.decodeFlags(JsonColumns.encodeFlags(flags)))
        assertEquals(emptyList<SuspectFlag>(), JsonColumns.decodeFlags(JsonColumns.encodeFlags(emptyList())))
    }

    @Test
    fun bindingChangesRoundTrip() {
        val changes = Fixtures.correction.changes + BindingChange("s", 0, 2, "a", "b", 0f, 1f)
        assertEquals(changes, JsonColumns.decodeChanges(JsonColumns.encodeChanges(changes)))
    }

    /** BindingChange 的前后置信度就是绑定的置信度（0..1）：写入、读回都拒绝越界和非有限值。 */
    @Test
    fun bindingChangeConfidenceMustBeWithinZeroAndOne() {
        val bad = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -0.5f, 1.5f)
        for (c in bad) {
            for (change in listOf(
                BindingChange("s", 0, 2, "a", "b", c, 1f),
                BindingChange("s", 0, 2, "a", "b", 0f, c)
            )) {
                try {
                    JsonColumns.encodeChanges(listOf(change))
                    fail("encode $c: expected IllegalArgumentException")
                } catch (expected: IllegalArgumentException) {
                    // 预期：拒绝写入
                }
            }
        }
        val stored = """[{"segmentId":"s","start":0,"end":2,"beforeSenseId":"a","afterSenseId":"b",""" +
            """"beforeConfidence":1.5,"afterConfidence":1.0}]"""
        try {
            JsonColumns.decodeChanges(stored)
            fail("decode: expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // 预期：拒绝读入越界值
        }
    }

    @Test
    fun storedFormatIsStable() {
        val change = BindingChange("seg", 1, 3, "a", "b", 0.5f, 1f)
        assertEquals(
            """[{"segmentId":"seg","start":1,"end":3,"beforeSenseId":"a","afterSenseId":"b",""" +
                """"beforeConfidence":0.5,"afterConfidence":1.0}]""",
            JsonColumns.encodeChanges(listOf(change))
        )
        val flag = SuspectFlag(SuspectKind.UNIT, 0, 1, null, null, "d", emptyList())
        assertEquals(
            """[{"kind":"UNIT","sourceStart":0,"sourceEnd":1,"targetStart":null,"targetEnd":null,""" +
                """"detail":"d","alternatives":[]}]""",
            JsonColumns.encodeFlags(listOf(flag))
        )
    }

    @Test(expected = SerializationException::class)
    fun unknownFieldIsRejected() {
        JsonColumns.decodeTermUsage("""[{"termId":"t","source":"s","usedTranslation":"u","matched":true,"x":1}]""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownKindIsRejected() {
        JsonColumns.decodeFlags(
            """[{"kind":"NOPE","sourceStart":0,"sourceEnd":1,"targetStart":null,"targetEnd":null,""" +
                """"detail":"d","alternatives":[]}]"""
        )
    }
}
