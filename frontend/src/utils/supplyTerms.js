import { ref } from 'vue'
import http from '../api'
import { daysFromToday, fmtQty } from './format'
import { latestOnly } from './latest'

// 数量最多 4 位小数，换成整数再算，避免 0.3 % 0.1 这类误差
const units = (v) => Math.round(Number(v) * 10000)

/** 要这么多，实际订多少：不足起订量的补到起订量，再按订货倍数向上取整（与后端 OrderLot 一致）。fallback：没登记倍数时的取整单位。 */
export function roundOrder(need, term, fallback) {
  if (!(units(need) > 0)) return 0
  const qty = Math.max(units(need), units(term?.minOrderQty || 0))
  const lot = units(term?.orderMultiple || fallback || 0)
  return (lot > 0 ? Math.ceil(qty / lot) * lot : qty) / 10000
}

/** 数量不合起订量或订货倍数的提醒，没有问题返回空。 */
export function lotNote(qty, term, unit = '') {
  if (!term || !(qty > 0)) return ''
  const out = []
  if (term.minOrderQty != null && units(qty) < units(term.minOrderQty)) out.push(`低于起订量 ${fmtQty(term.minOrderQty)} ${unit}`.trim())
  if (term.orderMultiple != null && units(qty) % units(term.orderMultiple) !== 0) out.push(`不是 ${fmtQty(term.orderMultiple)} ${unit}的整数倍`)
  return out.join('，')
}

/** 按周期算最快哪天到货（完工），没登记返回空。 */
export const arrivalOf = (term) => (term?.leadDays == null ? null : daysFromToday(term.leadDays))

/** 登记的采购周期、起订量和订货倍数：按物料取出各家的，换供应商、换生产方时直接查。只作提醒，不拦下单。 */
export function useSupplyTerms() {
  const map = ref({})
  const latest = latestOnly()

  async function load(itemIds) {
    const items = [...new Set(itemIds.filter(Boolean))]
    const current = latest()
    const rows = items.length ? await http.get('/supply-terms/lookup', { params: { itemIds: items.join(',') }, silent: true }).catch(() => []) : []
    if (current()) map.value = Object.fromEntries(rows.map((r) => [`${r.partnerId}:${r.itemId}`, r]))
  }
  const of = (partnerId, itemId) => map.value[`${partnerId}:${itemId}`]
  return { load, of }
}
