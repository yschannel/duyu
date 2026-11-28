package app.ferry.core.database

import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.model.BindingChange
import app.ferry.core.model.Correction

// 抽取写入的纯规则（不碰数据库），由 ExtractionWriter 在事务里调用。
// chain 是术语未撤销的 Correction 按 seq 排成的链 C1…Ck（data-model.md 第 5 节第 8 步）。

/**
 * 新绑定的置信度（data-model.md 第 1 节、ADR-0003 D10），按顺序取第一条成立的：
 * 1. 本课义项 [currentSenseId] 是用户纠错选定的（链上有 toSenseId == A 的纠错）：1.0；
 * 2. 模型选的义项 [modelSenseId] 就是本课义项：用模型分数；
 * 3. 否则：0.0（必定产出 LOW_CONFIDENCE_TERM）。
 */
internal fun newBindingConfidence(
    chain: List<Correction>,
    currentSenseId: String,
    modelSenseId: String,
    modelConfidence: Float
): Float = when {
    chain.any { it.toSenseId == currentSenseId } -> 1f
    modelSenseId == currentSenseId -> modelConfidence
    else -> 0f
}

/**
 * 链必须首尾相接、末端是当前 chosenSenseId、且全是未撤销的纠错；否则是损坏的数据，
 * 按它追加的快照撤销时还原不回去，所以整批拒绝（抛 [IllegalStateException]）。
 */
internal fun requireConsistentChain(chain: List<Correction>, chosenSenseId: String) {
    check(chain.none { it.undone }) { "correction chain contains an undone correction" }
    check(chain.zipWithNext().all { (a, b) -> a.toSenseId == b.fromSenseId }) { "correction chain is broken" }
    check(chain.isEmpty() || chain.last().toSenseId == chosenSenseId) {
        "correction chain does not end at the chosen sense"
    }
}

/**
 * 迟到绑定 [binding] 给链上每个 Ci 追加的快照（只用它的位置）（与 [chain] 一一对应）：before / after = Ci.from / Ci.to，afterConfidence = 1.0；
 * C1 的 beforeConfidence 是 C1 生效前的基线——那时没有未撤销的纠错，只按情况 2、3 以 C1.from 为本课义项计算；
 * 其余 Ci 为 1.0（Ci.from 是 C(i-1) 选定的义项）。
 */
internal fun lateBindingChanges(
    chain: List<Correction>,
    binding: TermBindingEntity,
    modelSenseId: String,
    modelConfidence: Float
): List<BindingChange> = chain.mapIndexed { i, c ->
    val before = if (i == 0) newBindingConfidence(emptyList(), c.fromSenseId, modelSenseId, modelConfidence) else 1f
    with(binding) { BindingChange(segmentId, start, end, c.fromSenseId, c.toSenseId, before, afterConfidence = 1f) }
}
