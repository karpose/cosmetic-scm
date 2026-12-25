<template>
  <div class="cards">
    <el-empty v-if="!returns.length && !charges.length" description="没有退回的成品，也没有扣款" />
    <section v-for="r in returns" :key="`r${r.id}`" class="order glass">
      <header class="oh">
        <div>
          <div class="mono muted small">{{ r.returnNo }}</div>
          <h3>退回不合格成品：{{ r.itemName }} <span class="mono">× {{ fmtQty(r.qty) }}</span></h3>
          <div class="small">品牌方批号 <span class="mono">{{ r.batchNo }}</span><template v-if="r.extBatchNo">，本厂批号 <span class="mono">{{ r.extBatchNo }}</span></template></div>
          <div class="small">退回原因：{{ r.reason }}</div>
          <div class="small">处理要求：{{ r.handling === 'DESTROY' ? '由本厂销毁，销毁后请把证明发给品牌方' : '由本厂另行处理，不能再作为合格品出厂' }}</div>
          <div v-if="r.trackingNo" class="muted small">{{ r.carrier }} <span class="mono">{{ r.trackingNo }}</span></div>
        </div>
        <el-tag :type="r.supplierConfirmedAt ? 'success' : 'warning'" size="small" disable-transitions>{{ r.supplierConfirmedAt ? '已签收' : r.shippedAt ? '待签收' : '待发出' }}</el-tag>
      </header>
      <footer class="toolbar">
        <template v-if="!r.supplierConfirmedAt && r.shippedAt">
          <el-input v-model="notes[r.id]" size="small" maxlength="300" aria-label="签收说明（选填）" placeholder="签收说明（选填），如：清点无误" style="max-width:320px" />
          <el-button type="primary" size="small" :loading="busy === `r${r.id}`" @click="receive(r)">确认收到退回</el-button>
        </template>
        <span v-else-if="r.supplierConfirmedAt" class="muted small">{{ fmtTime(r.supplierConfirmedAt) }} 签收{{ r.supplierNote ? `：${r.supplierNote}` : '' }}</span>
        <span v-else class="muted small">品牌方登记物流后可以签收</span>
      </footer>
    </section>
    <section v-for="c in charges" :key="`c${c.id}`" class="order glass">
      <header class="oh">
        <div>
          <div class="mono muted small">{{ c.chargeNo }} · 委托单 {{ c.moNo }}</div>
          <h3>{{ c.kindLabel }}扣款 <span class="mono">{{ fmtMoney(c.amount) }}</span></h3>
          <div class="small">{{ c.fgName }}<template v-if="c.batchNo">，批号 <span class="mono">{{ c.batchNo }}</span></template> · 税率 {{ fmtQty(c.taxRate) }}%</div>
          <div class="small">原因：{{ c.reason }}</div>
          <div v-if="c.disputeNote" class="small">本厂异议：{{ c.disputeNote }}</div>
        </div>
        <StatusTag :status="c.status === 'CONFIRMED' ? 'DONE' : c.status" :label="c.statusLabel" />
      </header>
      <footer class="toolbar">
        <template v-if="c.status === 'PENDING' || c.status === 'DISPUTED'">
          <el-button type="primary" size="small" :loading="busy === `c${c.id}`" @click="confirm(c)">确认扣款</el-button>
          <el-button v-if="c.status === 'PENDING'" size="small" @click="dispute(c)">对扣款提出异议</el-button>
        </template>
        <span v-else-if="c.statementNo" class="muted small">已在对账单 <span class="mono">{{ c.statementNo }}</span> 里扣减</span>
        <span v-else-if="c.status === 'CONFIRMED'" class="muted small">已确认，在下一张对账单里扣减</span>
      </footer>
    </section>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import StatusTag from './StatusTag.vue'
import { fmtMoney, fmtQty, fmtTime } from '../utils/format'

/** 受托厂门户：品牌方退回的不合格成品和扣款。 */
defineProps({ returns: { type: Array, required: true }, charges: { type: Array, required: true } })
const emit = defineEmits(['changed'])
const notes = reactive({})
const busy = ref('')

async function run(key, action, done) {
  if (busy.value) return
  busy.value = key
  try {
    await action()
    ElMessage.success(done)
    emit('changed')
  } finally {
    busy.value = ''
  }
}
const receive = (r) => run(`r${r.id}`, () => http.post(`/portal/oem/returns/${r.id}/confirm`, { note: notes[r.id] || '' }), `已签收 ${r.returnNo}`)
async function confirm(c) {
  try {
    await ElMessageBox.confirm(`确认后，${fmtMoney(c.amount)} 会在下一张加工费对账单里扣减。`, `确认扣款 ${c.chargeNo}`, { confirmButtonText: '同意扣减', cancelButtonText: '取消' })
  } catch { return }
  await run(`c${c.id}`, () => http.post(`/portal/oem/charges/${c.id}/confirm`), '已确认扣款')
}
async function dispute(c) {
  let note
  try {
    note = (await ElMessageBox.prompt('写清对哪一点有异议，品牌方采购会跟进。', `对 ${c.chargeNo} 提出异议`,
      { confirmButtonText: '提交异议', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请填写异议内容' })).value
  } catch { return }
  await run(`c${c.id}`, () => http.post(`/portal/oem/charges/${c.id}/dispute`, { note }), '异议已提交')
}
</script>

<style scoped>
.cards { display: grid; gap: 16px; }
.order { padding: 18px 20px; display: grid; gap: 14px; }
.oh { display: flex; justify-content: space-between; gap: 12px; flex-wrap: wrap; align-items: flex-start; }
.oh h3 { margin: 4px 0; font-size: 18px; letter-spacing: -0.01em; }
</style>
