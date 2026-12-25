// 来料验收的项目，和后端 ReceiptCheckItem 一致。包材没有进口检验检疫这一项
const ITEMS = [
  { item: 'DOCS', label: '送货票证', detail: '齐全，和采购单、实物一致' },
  { item: 'LABEL', label: '物料标签', detail: '名称、数量、生产日期或批号和检验报告、实物、订单一致' },
  { item: 'CERT', label: '出厂合格证明', detail: '检验报告或合格证已留存' },
  { item: 'PACKAGE', label: '外包装', detail: '完好，没有破损、受潮、污染' },
  { item: 'IMPORT', label: '进口检验检疫证明', detail: '需要检验、检疫的进口原料，证明已留存；其他选不适用' }
]

export const checkItems = (itemType) => ITEMS.filter((i) => i.item !== 'IMPORT' || itemType === 'RM')
export const newCheck = () => ({ results: {}, issueNote: '' })
export const hasIssue = (c) => Object.values(c.results).includes('ISSUE')
export const isBlank = (c) => !Object.values(c.results).some(Boolean)

/** 没填完整时返回提示，填好了返回空。 */
export function checkProblem(c, itemType) {
  const left = checkItems(itemType).find((i) => !c.results[i.item])
  if (left) return `来料验收还没选“${left.label}”`
  return hasIssue(c) && !c.issueNote.trim() ? '来料验收有不符的，请写明具体情况' : ''
}
