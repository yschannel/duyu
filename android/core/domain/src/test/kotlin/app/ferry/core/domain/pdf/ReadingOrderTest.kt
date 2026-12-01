package app.ferry.core.domain.pdf

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.SegmentRole.BODY
import app.ferry.core.model.SegmentRole.FOOTNOTE
import app.ferry.core.model.SegmentRole.FORMULA
import app.ferry.core.model.SegmentRole.HEADING
import org.junit.Assert.assertEquals
import org.junit.Test

// 正文要比页眉长，正文字号（按字数取众数）才是 10pt
private const val LONG_BODY = "The body text of this page is long enough to set the body size."

/** 阅读顺序启发式的表驱动测试：单栏、双栏、页眉页脚、脚注。标题层级与角色见 StructureTest。 */
class ReadingOrderTest {
    private data class Case(val name: String, val pages: List<PdfPage>, val expected: List<Pair<SegmentRole, String>>)

    private val cases = listOf(
        Case(
            "单栏：标题 + 首行缩进分段",
            listOf(
                page(1) {
                    line("1 Introduction", 72f, 100f, size = 16f, bold = true)
                    val y =
                        paragraph(
                            140f,
                            "Data structures organize data so that operations are",
                            "fast and memory stays small."
                        )
                    paragraph(y, "A second paragraph starts with an indent and", "ends on this line.", indent = 15f)
                }
            ),
            listOf(
                HEADING to "1 Introduction",
                BODY to "Data structures organize data so that operations are fast and memory stays small.",
                BODY to "A second paragraph starts with an indent and ends on this line."
            )
        ),
        Case(
            "单栏：逐词 run、右侧公式编号不被当成第二栏",
            listOf(
                page(1) {
                    wordLine("Binary heaps store items in an array and keep the", 72f, 100f)
                    wordLine("heap property after every update.", 72f, 112f)
                    line("x = y + 1", 250f, 130f)
                    line("(1.1)", 515f, 130f, width = 25f)
                    wordLine("The next paragraph follows the equation.", 87f, 148f)
                }
            ),
            listOf(
                BODY to "Binary heaps store items in an array and keep the heap property after every update.",
                FORMULA to "x = y + 1 (1.1)",
                BODY to "The next paragraph follows the equation."
            )
        ),
        Case(
            "双栏：通栏标题在前，先左栏后右栏，跨栏段落接上",
            listOf(
                page(1) {
                    line("A Two Column Title", 200f, 60f, size = 16f, bold = true)
                    val y =
                        paragraph(100f, "Left column first paragraph line one", "goes on to finish here.", right = 300f)
                    paragraph(
                        y,
                        "Left second paragraph begins and runs",
                        "until the column ends and",
                        right = 300f,
                        indent = 12f
                    )
                    val r = paragraph(100f, "continues in the right column.", x = 312f, right = 540f)
                    paragraph(r, "Right column has its own paragraph", "with a second line.", x = 312f, indent = 12f)
                }
            ),
            listOf(
                HEADING to "A Two Column Title",
                BODY to "Left column first paragraph line one goes on to finish here.",
                BODY to "Left second paragraph begins and runs until the column ends and " +
                    "continues in the right column.",
                BODY to "Right column has its own paragraph with a second line."
            )
        ),
        Case(
            "页眉页脚：去掉重复页眉和页码，跨页段落接上",
            listOf(
                page(1) {
                    line("Chapter 1. Introduction", 72f, 40f, size = 9f)
                    paragraph(100f, "First page text that ends without", "a period so it continues")
                    line("5", 300f, 750f, size = 9f)
                },
                page(2) {
                    line("Chapter 1. Introduction", 72f, 40f, size = 9f)
                    val y = paragraph(100f, "onto the second page and ends here.")
                    paragraph(y, "Another paragraph on page two.", indent = 15f)
                    line("6", 300f, 750f, size = 9f)
                },
                page(3) {
                    line("Chapter 1. Introduction", 72f, 40f, size = 9f)
                    paragraph(100f, "Third page paragraph.", indent = 15f)
                    line("7", 300f, 750f, size = 9f)
                }
            ),
            listOf(
                BODY to "First page text that ends without a period so it continues " +
                    "onto the second page and ends here.",
                BODY to "Another paragraph on page two.",
                BODY to "Third page paragraph."
            )
        ),
        Case(
            "页眉带页码：数字换掉后相同的页眉也去掉",
            listOf(
                page(1) {
                    line("12   Array-Based Lists", 72f, 40f, size = 9f)
                    paragraph(100f, "Page one body.")
                },
                page(2) {
                    line("Array-Based Lists   13", 72f, 40f, size = 9f)
                    paragraph(100f, "Page two body.", indent = 15f)
                }
            ),
            listOf(BODY to "Page one body.", BODY to "Page two body.")
        ),
        Case(
            "双栏页：页眉被栏缝切成两段也按整行去掉；页码落在底部 8%–10% 之间",
            (1..2).map { n ->
                page(n) {
                    line("${n + 11}   Lists", 72f, 40f, size = 9f)
                    line("Section 1.1", 400f, 40f, size = 9f)
                    paragraph(100f, "Left column text on page $n", "ends here.", right = 300f)
                    paragraph(
                        100f,
                        "Right column text on page $n",
                        "continues on a second line.",
                        x = 312f,
                        indent = 12f
                    )
                    line("${n + 4}", 300f, 715f, size = 9f)
                }
            },
            (1..2).flatMap { n ->
                listOf(
                    BODY to "Left column text on page $n ends here.",
                    BODY to "Right column text on page $n continues on a second line."
                )
            }
        ),
        Case(
            "只出现一次的页眉：落在其他页已确认的页眉位上、字号比正文小，才去掉",
            listOf(
                page(1) {
                    line("Chapter 1 Lists", 72f, 40f, size = 8f)
                    paragraph(100f, "Page one of the chapter has a body line here.")
                },
                page(2) {
                    line("Chapter 1 Lists", 72f, 40f, size = 8f)
                    paragraph(100f, "Page two of the chapter has a body line here.", indent = 15f)
                },
                page(3) {
                    line("Discussion and Exercises   Section 1.3", 72f, 40f, size = 8f)
                    paragraph(100f, "Page three of the chapter has a body line here.", indent = 15f)
                }
            ),
            listOf(
                BODY to "Page one of the chapter has a body line here.",
                BODY to "Page two of the chapter has a body line here.",
                BODY to "Page three of the chapter has a body line here."
            )
        ),
        Case(
            "拿不准就保留（Codex 第 1 轮阻塞 2）：没有页眉位佐证的小字顶行、页首加粗标题、无页码序列佐证的底部数字",
            listOf(
                page(1) {
                    line("Warning: read the appendix first", 72f, 40f, size = 8f)
                    paragraph(
                        100f,
                        "The only page body is longer than the warning above it,",
                        "and it ends here.",
                        indent = 15f
                    )
                    line("1024", 300f, 750f, size = 9f)
                }
            ),
            listOf(
                BODY to "Warning: read the appendix first",
                BODY to "The only page body is longer than the warning above it, and it ends here.",
                FORMULA to "1024"
            )
        ),
        Case(
            "页脚要落在同一位置（Codex 第 2 轮）：同样的文字换了横坐标，那一页的保留",
            listOf(
                page(1) {
                    paragraph(100f, "Page one body sits above the repeated note.", indent = 15f)
                    line("Warning: keep the lid closed", 380f, 752f, size = 8f)
                },
                page(2) {
                    paragraph(100f, "Page two body sits above the repeated note.", indent = 15f)
                    line("Warning: keep the lid closed", 380f, 752f, size = 8f)
                },
                page(3) {
                    paragraph(100f, "Page three body sits above a real warning.", indent = 15f)
                    line("Warning: keep the lid closed", 72f, 752f, size = 8f)
                }
            ),
            listOf(
                BODY to "Page one body sits above the repeated note.",
                BODY to "Page two body sits above the repeated note.",
                BODY to "Page three body sits above a real warning.",
                FOOTNOTE to "Warning: keep the lid closed"
            )
        ),
        Case(
            "页码序列要落在同一位置（Codex 第 2 轮）：数值连续但横坐标对不上的底部数字保留",
            listOf(
                page(1) {
                    paragraph(100f, "Page one body sits above a figure label.", indent = 15f)
                    line("1024", 100f, 750f, size = 9f)
                },
                page(2) {
                    paragraph(100f, "Page two body sits above a figure label.", indent = 15f)
                    line("1025", 400f, 750f, size = 9f)
                }
            ),
            listOf(
                BODY to "Page one body sits above a figure label.",
                FORMULA to "1024",
                BODY to "Page two body sits above a figure label.",
                FORMULA to "1025"
            )
        ),
        Case(
            "左右对称的页眉：偶数页靠左、奇数页靠右，照样去掉",
            (1..4).map { n ->
                page(n) {
                    val head = if (n % 2 == 0) "$n   Array-Based Lists" else "Section 2.1   $n"
                    val x = if (n % 2 == 0) 72f else 540f - head.length * 9f * 0.5f
                    line(head, x, 40f, size = 9f)
                    paragraph(100f, "Body of page $n stays.", indent = 15f)
                }
            },
            (1..4).map { n -> BODY to "Body of page $n stays." }
        ),
        Case(
            "只出现一次的小字顶行要和已确认页眉同一基线（Codex 第 3 轮）：镜像后横向对齐、但低了 6pt 的真实警告保留",
            listOf(
                page(1) {
                    line("Data Structures in Java", 540f - 23 * 4f, 40f, size = 8f)
                    paragraph(100f, LONG_BODY + " Page 1 ends.", indent = 15f)
                },
                page(2) {
                    line("Data Structures in Java", 540f - 23 * 4f, 40f, size = 8f)
                    paragraph(100f, LONG_BODY + " Page 2 ends.", indent = 15f)
                },
                page(3) {
                    line("Read this warning first.", 72f, 46f, size = 8f)
                    paragraph(100f, LONG_BODY + " Page 3 ends.", indent = 15f)
                }
            ),
            listOf(
                BODY to "$LONG_BODY Page 1 ends.",
                BODY to "$LONG_BODY Page 2 ends.",
                BODY to "Read this warning first.",
                BODY to "$LONG_BODY Page 3 ends."
            )
        ),
        Case(
            "只有两页、同一页眉一右一左：只能靠奇偶页镜像认出来，照样去掉",
            listOf(
                page(1) {
                    line("Data Structures in Java", 540f - 23 * 4.5f, 40f, size = 9f)
                    paragraph(100f, LONG_BODY + " Odd page.", indent = 15f)
                },
                page(2) {
                    line("Data Structures in Java", 72f, 40f, size = 9f)
                    paragraph(100f, LONG_BODY + " Even page.", indent = 15f)
                }
            ),
            listOf(BODY to "$LONG_BODY Odd page.", BODY to "$LONG_BODY Even page.")
        ),
        Case(
            "两页文档的页码一左一右：奇偶页左右镜像也算同一位置",
            listOf(
                page(1) {
                    paragraph(100f, "Odd page body.", indent = 15f)
                    line("1", 525.5f, 750f, size = 9f)
                },
                page(2) {
                    paragraph(100f, "Even page body.", indent = 15f)
                    line("2", 82f, 750f, size = 9f)
                }
            ),
            listOf(BODY to "Odd page body.", BODY to "Even page body.")
        ),
        Case(
            "两页页首都是加粗的编号标题：去掉页码后文字相同，也不是页眉",
            (1..2).map { n ->
                page(n) {
                    line("$n Introduction", 72f, 40f, bold = true)
                    paragraph(100f, "Body of section $n starts here.", indent = 15f)
                }
            },
            (1..2).flatMap { n ->
                listOf(HEADING to "$n Introduction", BODY to "Body of section $n starts here.")
            }
        ),
        Case(
            "上标比本行顶得高、按顶边排序时单独成行：并回所在行，不切断段落",
            listOf(
                page(1) {
                    line("The bound holds for all integers", 72f, 100f, width = 468f)
                    line("and n", 72f, 114f)
                    line("′", 97.5f, 110.2f, size = 6f, width = 2f)
                    line("< m holds.", 103f, 114f)
                }
            ),
            listOf(BODY to "The bound holds for all integers and n′ < m holds.")
        ),
        Case(
            "根号这类比本行高、不含字母数字的符号单独成行：并回所在行的原位置",
            listOf(
                page(1) {
                    line("The space is O(", 72f, 100f, width = 75f)
                    line("√", 147f, 92f, size = 12f, width = 6f)
                    line("n) in total.", 153f, 100f)
                }
            ),
            listOf(BODY to "The space is O(√n) in total.")
        ),
        Case(
            "页面下部公式里的小字号下标不是脚注：下面还有正文，留在原位",
            listOf(
                page(1) {
                    paragraph(600f, "The sum over all terms is")
                    line("i=0", 200f, 614f, size = 7f)
                    paragraph(630f, "which completes the proof.")
                }
            ),
            listOf(
                BODY to "The sum over all terms is",
                FORMULA to "i=0",
                BODY to "which completes the proof."
            )
        ),
        Case(
            "脚注：内容流里在前也排到正文之后，不打断跨页段落",
            listOf(
                page(1) {
                    // 上标脚注号整个高于脚注正文、不重叠，会单独成行；要并回它后面的脚注
                    line("1", 72f, 714f, size = 5f)
                    line("The note explains the fact.", 76f, 720f, size = 8f)
                    paragraph(100f, "Body text on page one mentions a fact", "that needs a note and keeps going")
                    line("5", 300f, 750f, size = 9f)
                },
                page(2) {
                    paragraph(100f, "on the next page until it ends.")
                    line("6", 300f, 750f, size = 9f)
                }
            ),
            listOf(
                BODY to
                    "Body text on page one mentions a fact that needs a note and keeps going " +
                    "on the next page until it ends.",
                FOOTNOTE to "1 The note explains the fact."
            )
        )
    )

    @Test
    fun ordersSegmentsAsAReaderWould() {
        for (case in cases) {
            val actual = parse(case.pages).map { it.role to it.text }
            assertEquals(case.name, case.expected, actual)
        }
    }
}
