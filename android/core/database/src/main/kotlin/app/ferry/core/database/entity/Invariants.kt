package app.ferry.core.database.entity

// 所有 REAL 值的不变式集中在这里，由实体（和 JSON DTO）的 init 调用：构造即检查，
// 不论经映射、直接交给 DAO 还是 copy()，带坏值的对象都构造不出来。
// 新增 Float 列时，在对应实体的 init 里选一个检查加上。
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
