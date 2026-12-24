/** 工厂代采物料按批号登记：一种物料可以用好几个批号，每个批号一行。受托厂申报和品牌方完工登记共用。 */

/** 按单子要代采的物料生成填写行；有已登记的批号（上次申报）就带出来。 */
export function extRows(requirements, materials = []) {
  return requirements.filter((r) => r.supplyMode === 'OEM').map((r) => {
    const given = materials.filter((m) => m.itemId === r.itemId)
    return {
      itemId: r.itemId, itemName: r.itemName, unit: r.unit, requiredQty: r.requiredQty,
      lots: given.length ? given.map((m) => ({ extBatchNo: m.extBatchNo, qty: Number(m.qty) })) : [{ extBatchNo: '', qty: Number(r.requiredQty) }]
    }
  })
}

/** 没填好时返回提示，填好了返回空字符串。 */
export function extProblem(rows) {
  for (const r of rows) {
    if (r.lots.some((l) => !l.extBatchNo.trim())) return `请登记代采物料 ${r.itemName} 的批号`
    if (r.lots.some((l) => !(l.qty > 0))) return `请填写代采物料 ${r.itemName} 每个批号的用量`
    if (new Set(r.lots.map((l) => l.extBatchNo.trim())).size < r.lots.length) return `${r.itemName} 有两行批号相同，请合并成一行`
  }
  return ''
}

/** 提交给接口的格式：每个批号一行。 */
export const extMaterials = (rows) => rows.flatMap((r) => r.lots.map((l) => ({ itemId: r.itemId, extBatchNo: l.extBatchNo.trim(), qty: l.qty })))

/** 比较两份登记是否一样，和行的顺序无关。 */
export const sameExt = (a, b) => {
  const key = (list) => list.map((m) => `${m.itemId}|${(m.extBatchNo || '').trim()}|${Number(m.qty)}`).sort().join('\n')
  return key(a) === key(b)
}
