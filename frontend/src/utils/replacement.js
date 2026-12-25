// 换货的回复：到货日期必填；发了货的，承运商和运单号一起填（与后端 ReplacementService 一致）
export const newReply = (r) => ({ promisedOn: r?.promisedOn || null, shippedOn: r?.shippedOn || null, carrier: r?.carrier || '', trackingNo: r?.trackingNo || '' })

export function replyProblem(f) {
  if (!f.promisedOn) return '请填写换货什么时候到'
  if (f.shippedOn && (!f.carrier.trim() || !f.trackingNo.trim())) return '已经发货的，请填写承运商和运单号'
  return ''
}

export const replyBody = (f) => ({ promisedOn: f.promisedOn, shippedOn: f.shippedOn || null, carrier: f.shippedOn ? f.carrier : null, trackingNo: f.shippedOn ? f.trackingNo : null })
