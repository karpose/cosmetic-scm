import { ref } from 'vue'
import http from '../api'
import { latestOnly } from './latest'

// 企业名称按这个比较：不分全角半角、大小写，不计空格（与后端 ApprovedSourceRule.makerKey 一致）
export const makerKey = (name) => (name || '').normalize('NFKD').replace(/[\p{M}\s]/gu, '').toLowerCase()

/** 核对“供应商 × 物料”在不在合格物料供应商名录里，下单、收货、询价、补货建议共用。只作提示，拦不拦由后端判断。 */
export function useSourceCheck() {
  const map = ref({})
  const latest = latestOnly()

  async function check(supplierIds, itemIds) {
    const suppliers = [...new Set(supplierIds.filter(Boolean))]
    const items = [...new Set(itemIds.filter(Boolean))]
    const current = latest()
    if (!suppliers.length || !items.length) {
      map.value = {}
      return
    }
    const rows = await http.get('/approved-materials/check', { params: { supplierIds: suppliers.join(','), itemIds: items.join(',') }, silent: true }).catch(() => [])
    if (current()) map.value = Object.fromEntries(rows.map((r) => [`${r.supplierId}:${r.itemId}`, r]))
  }

  const of = (supplierId, itemId) => map.value[`${supplierId}:${itemId}`]
  const makers = (supplierId, itemId) => of(supplierId, itemId)?.makers || []
  // 要提示的一句话，没有问题返回空。填了生产企业的，再看是不是名录里那几家
  function note(supplierId, itemId, maker) {
    const listed = makers(supplierId, itemId)
    if (listed.length && makerKey(maker) && !listed.some((m) => makerKey(m) === makerKey(maker))) {
      return `生产企业 ${maker.trim()} 不在合格物料供应商名录内，名录内的是 ${listed.join('、')}`
    }
    return of(supplierId, itemId)?.text || ''
  }

  return { check, of, makers, note }
}
