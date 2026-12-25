/** 分批完工：还有后续批次时，这一批用掉了多少品牌供料。受托厂申报和品牌方完工登记共用。 */
import { leftoverRows } from './leftovers'

const round = (n) => Number(n.toFixed(4))

/** 还没核销的料每批一行；given 是受托厂申报过的用量，没有的由 suggestUsed 带出理论用量。 */
export function usedRows(requirements, given = []) {
  return leftoverRows(requirements, given).map((r) => ({ ...r, hint: given.length ? null : r.qty }))
}

/** 按这一批产量占计划的比例带出理论用量，同一物料有几批料的按发料顺序用。人工改过的行不动。 */
export function suggestUsed(rows, requirements, share) {
  for (const r of requirements) {
    const own = rows.filter((x) => x.itemId === r.itemId)
    if (!own.length || own.some((x) => x.qty !== x.hint)) continue
    let need = round(Number(r.requiredQty) * share)
    for (const x of own) {
      const q = Math.min(need, x.max)
      x.qty = q > 0 ? round(q) : undefined
      x.hint = x.qty
      need = round(need - q)
    }
  }
}

/** 每种品牌供料都要填，返回没填的物料名称。 */
export const missingUsed = (rows) => [...new Set(rows.map((r) => r.itemName))].filter((name) => !rows.some((r) => r.itemName === name && r.qty > 0))
