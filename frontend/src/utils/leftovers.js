/** 完工时没用完、留在受托厂寄存仓的品牌供料。受托厂申报和品牌方完工登记共用。 */

/** 按单子现在的净发料生成填写行，同一批次从几个仓发过的合成一行；有已登记的（申报过的）就带出来。 */
export function leftoverRows(requirements, given = []) {
  const rows = new Map()
  for (const r of requirements) {
    if (r.supplyMode !== 'BRAND') continue
    for (const p of r.picks || []) {
      if (!(Number(p.qty) > 0)) continue
      const row = rows.get(p.batchId) || { batchId: p.batchId, itemId: r.itemId, batchNo: p.batchNo, itemName: r.itemName, unit: r.unit, max: 0, qty: undefined }
      row.max = Number((row.max + Number(p.qty)).toFixed(4))
      rows.set(p.batchId, row)
    }
  }
  for (const g of given || []) if (rows.has(g.batchId)) rows.get(g.batchId).qty = Number(g.qty)
  return [...rows.values()]
}

/** 提交给接口的格式：只要填了数量的。 */
export const leftovers = (rows) => rows.filter((r) => r.qty > 0).map((r) => ({ batchId: r.batchId, qty: r.qty }))

/** 比较两份余料是否一样，和行的顺序无关。 */
export const sameLeftovers = (a, b) => {
  const key = (list) => (list || []).map((l) => `${l.batchId}|${Number(l.qty)}`).sort().join('\n')
  return key(a) === key(b)
}
