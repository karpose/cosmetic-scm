import { ref } from 'vue'
import http from '../api'
import { fmtQty } from './format'
import { latestOnly } from './latest'

/** 能提采购申请的岗位（与后端 PurchaseRequestController 一致）。 */
export const canApply = (auth) => auth.hasAny('ADMIN', 'PURCHASE', 'PRODUCTION', 'WAREHOUSE', 'QA', 'QSO')

/** 几种料现在的库存、在途和已申请数量，提申请、批准、转采购单时看。 */
export function useMaterialsNow() {
  const now = ref({})
  const latest = latestOnly()
  async function load(itemIds) {
    const ids = [...new Set(itemIds.filter(Boolean))]
    const current = latest()
    const rows = ids.length ? await http.get('/planning/materials-now', { params: { itemIds: ids.join(',') }, silent: true }).catch(() => []) : []
    if (current()) now.value = Object.fromEntries(rows.map((r) => [r.itemId, r]))
  }
  return { now, load }
}

/** 一句话说清现有多少。 */
export function stockText(n, unit = '') {
  const parts = [`在库 ${fmtQty(n.onHand)}`, `待检 ${fmtQty(n.quarantine)}`, `在途 ${fmtQty(n.onOrder)}`]
  if (Number(n.reserved) > 0) parts.push(`已计划的生产单要用 ${fmtQty(n.reserved)}`)
  if (Number(n.requested) > 0) parts.push(`已申请还没下单 ${fmtQty(n.requested)}`)
  return `${parts.join('，')} ${unit}`.trim()
}
