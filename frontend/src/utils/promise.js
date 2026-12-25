// 受托厂承诺交期的规则，和后端 PromiseDates、DelayCause 一致
export const DELAY_CAUSES = {
  BRAND_SUPPLY: '品牌方供料晚到',
  MATERIAL: '代采物料没到',
  CAPACITY: '产能或排期',
  EQUIPMENT: '设备故障',
  QUALITY: '返工或复检',
  OTHER: '其他'
}

/** 第一次承诺就晚于计划，或者比上次承诺的晚，要选原因并写说明。日期都是 YYYY-MM-DD。 */
export function needsDelayReason(planned, current, next) {
  const base = current || planned
  return !!next && !!base && next > base
}

/** 提交前检查，没问题返回空字符串。 */
export function promiseProblem({ planned, current, next, cause, note }) {
  if (!needsDelayReason(planned, current, next)) return ''
  if (!cause) return '请选择延期原因'
  return note?.trim() ? '' : '请在说明里写清延期的情况'
}
