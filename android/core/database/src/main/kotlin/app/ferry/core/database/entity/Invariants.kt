package app.ferry.core.database.entity

// 只看单个值就能判断的不变式集中在这里，由实体（和 JSON DTO）的 init 调用：构造即检查，
// 不论经映射、直接交给 DAO 还是 copy()，带坏值的对象都构造不出来。
// 新增数值列时，在对应实体的 init 里选一个检查加上。
// 要对照别的行或表才能判断的（偏移不超过段落原文长度、seq 的生成）不放这里，由写入类负责（T-05b、T-20）。
//
// 现有的整数约束：
//   document.parserVersion ≥ 1（data-model.md 第 1 节"从 1 开始"）；pageCount ≥ 0
//   segment.order / page、course_space.glossaryVersion、reading_day.dwellMs ≥ 0（基数由契约另定）
//   term_binding 与 correction.changes 的 start/end：0 ≤ start < end（UTF-16、左闭右开，非空）
//   translation.flags 的 source / target 区间：0 ≤ start ≤ end（空区间先允许，含义由 T-21 定）；
//     target 两端都为空或都有值
//   五个 JSON 列（syllabusKeywords、surfaceForms、termUsage、flags、changes）：实体构造时先解码一遍
//   correction.seq：唯一（索引，见 CorrectionEntity）
//
// 现有的 REAL 值：
//   segment.bbox*（可空）            有限值，四列全有或全无（SegmentEntity）
//   mastery.stability / difficulty（可空） 有限值（MasteryEntity）
//   term_binding.confidence          0..1（data-model.md 第 2 节）
//   correction.changes 里的 before/afterConfidence  0..1（就是绑定的置信度）
//   translation.confidence           有限值（契约未规定范围）

/**
 * 可空 REAL 列：SQLite 把 NaN 存成 NULL，可空列会悄悄变成"部分为空"或丢值；无穷大也不是合法的坐标或参数。
 */
internal fun requireFiniteOrNull(values: List<Float?>, field: String) {
    require(values.all { it == null || it.isFinite() }) { "$field must be finite" }
}

/** NOT NULL 的 REAL 列：NaN 会被 NOT NULL 约束拒绝，但 ±∞ 能原样存取，需要在这里挡住。 */
internal fun requireFinite(value: Float, field: String) {
    require(value.isFinite()) { "$field must be finite" }
}

/** 绑定置信度：0..1。+∞ 会被当成高置信度，漏标 LOW_CONFIDENCE_TERM（准确优先）。 */
internal fun requireConfidence(value: Float, field: String) {
    require(value in 0f..1f) { "$field must be within 0..1" }
}

/** 计数、版本、时长等不可能为负的整数。 */
internal fun requireNonNegative(value: Long, field: String) {
    require(value >= 0) { "$field must not be negative" }
}

/** 允许为空的文本区间（疑点）：0 ≤ start ≤ end。 */
internal fun requireSpan(start: Int, end: Int, field: String) {
    require(start in 0..end) { "$field must satisfy 0 <= start <= end" }
}

/** 文本区间：UTF-16 码元、左闭右开、非空（0 ≤ start < end）。是否超出原文长度由写入类对照原文检查。 */
internal fun requireRange(start: Int, end: Int, field: String) {
    require(start in 0 until end) { "$field must satisfy 0 <= start < end" }
}
