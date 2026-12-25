<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="t.keyword.value" aria-label="搜索预付款" placeholder="搜索预付款单、供应商、单号、付款约定" clearable />
        <el-select v-model="status" aria-label="按状态筛选预付款" placeholder="全部状态" clearable>
          <el-option value="PENDING" label="待审批" /><el-option value="APPROVED" label="待付款" /><el-option value="BALANCE" label="已付款，有余额" /><el-option value="LEFT" label="余额要处理" /><el-option value="CLOSED" label="已用完或已作废" />
        </el-select>
        <el-button type="primary" @click="openCreate">申请预付款</el-button>
      </div>
      <p class="muted small" style="margin:8px 0 0">预付款对应一张采购单或委托单，由另一位财务签批后付款。这张单的对账单审批时自动抵扣，用不完的登记对方退回，或抵到这家的其他对账单。</p>
    </template>
    <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
    <el-table v-else :data="t.paged.value" v-loading="loading" empty-text="还没有预付款" scrollbar-tabindex="0">
      <el-table-column label="预付款单 / 供应商" min-width="170">
        <template #default="{ row }">
          <a href="#" class="mono" @click.prevent="openDetail(row)">{{ row.prepayNo }}</a><div class="muted small">{{ row.partnerName }}</div>
          <template v-if="narrow">
            <div class="small mono">{{ row.orderNo }}</div>
            <div class="small">预付 <b class="mono">{{ fmtMoney(row.amount) }}</b><template v-if="row.status === 'PAID'">，余额 <span class="mono">{{ fmtMoney(row.balance) }}</span></template></div>
            <StatusTag :status="tagOf(row)" :label="row.statusLabel" />
            <div v-if="row.leftOver" class="late small">单子已结束，余额要抵扣或退回</div>
            <div v-if="row.blocked" class="late small">{{ row.blocked }}，请作废</div>
          </template>
        </template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="对应单据" min-width="170"><template #default="{ row }"><span class="mono">{{ row.orderNo }}</span> <span class="muted small">{{ row.orderStatusLabel }}</span><div class="muted small">{{ row.goods }}<template v-if="row.orderAmount != null"> · 合计 {{ fmtMoney(row.orderAmount) }}</template></div></template></el-table-column>
      <el-table-column v-if="!narrow" label="预付金额" width="120" align="right"><template #default="{ row }"><b class="mono">{{ fmtMoney(row.amount) }}</b></template></el-table-column>
      <el-table-column v-if="!narrow" label="余额" width="130" align="right">
        <template #default="{ row }">
          <template v-if="row.status === 'PAID'">
            <span class="mono">{{ fmtMoney(row.balance) }}</span>
            <div v-if="Number(row.usedAmount)" class="muted small">已抵 {{ fmtMoney(row.usedAmount) }}</div>
            <div v-if="Number(row.refundedAmount)" class="muted small">已退 {{ fmtMoney(row.refundedAmount) }}</div>
          </template>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="付款约定" min-width="150">
        <template #default="{ row }">{{ row.terms }}<div class="small" :class="row.overdue ? 'late' : 'muted'">{{ row.paidOn ? `${row.paidOn} 已付` : `约定 ${row.dueOn} 付${row.overdue ? '，已过期' : ''}` }}</div></template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="状态" min-width="150">
        <template #default="{ row }">
          <StatusTag :status="tagOf(row)" :label="row.statusLabel" />
          <div v-if="row.leftOver" class="late small">单子已结束，余额要抵扣或退回</div>
          <div v-if="row.blocked" class="late small">{{ row.blocked }}，请作废</div>
          <div class="muted small">{{ row.createdBy }} 申请<template v-if="row.approvedBy">，{{ row.approvedBy }} 审批</template></div>
          <div v-if="row.cancelReason" class="muted small">{{ row.cancelReason }}（{{ row.cancelledBy }}）</div>
        </template>
      </el-table-column>
      <el-table-column label="" :width="narrow ? 110 : 170">
        <template #default="{ row }">
          <el-button v-if="row.status === 'PENDING' && canFinance && !row.blocked" size="small" type="primary" @click="openAct('approve', row)">审批</el-button>
          <el-button v-if="row.status === 'APPROVED' && canFinance && !row.blocked" size="small" type="primary" @click="openAct('pay', row)">登记付款</el-button>
          <el-button v-if="row.status === 'PAID' && Number(row.balance) > 0 && canFinance" size="small" :type="row.leftOver ? 'primary' : ''" :text="!row.leftOver" @click="openAct('refund', row)">登记退回</el-button>
          <el-button v-if="['PENDING', 'APPROVED'].includes(row.status)" size="small" text @click="openAct('cancel', row)">作废</el-button>
        </template>
      </el-table-column>
    </el-table>
    <ListCapHint :count="rows.length" />
    <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />

    <el-dialog v-model="cr.visible" title="申请预付款" width="600px" :close-on-click-modal="false" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="供应商或受托厂">
          <el-select id="pp-partner" v-model="cr.partnerId" filterable placeholder="选择供应商或受托厂" style="width:100%" @change="loadOrders"><el-option v-for="p in rd.settlementPartners.value" :key="p.id" :value="p.id" :label="p.kind === 'OEM' ? `【委外】${p.name}` : p.name" /></el-select>
        </el-form-item>
        <el-form-item label="采购单或委托单">
          <el-select id="pp-order" v-model="cr.orderNo" filterable :placeholder="cr.orders && !cr.orders.length ? '没有进行中的单子' : '选择单子'" style="width:100%" :disabled="!cr.orders?.length" @change="cr.amount = undefined"><el-option v-for="o in cr.orders || []" :key="o.orderNo" :value="o.orderNo" :label="`${o.orderNo} · ${o.goods}`" /></el-select>
        </el-form-item>
        <el-alert v-if="order?.blocked" type="warning" :closable="false" show-icon :title="order.blocked" style="margin-bottom:12px" />
        <template v-else-if="order">
          <p class="small" style="margin:0 0 10px">{{ order.statusLabel }}，合计 <b class="mono">{{ fmtMoney(order.orderAmount) }}</b><template v-if="Number(order.prepaid)">，已申请预付 <span class="mono">{{ fmtMoney(order.prepaid) }}</span></template>，最多还能预付 <b class="mono">{{ fmtMoney(order.available) }}</b>。</p>
          <div class="ratios"><el-button v-for="r in [30, 50, 100]" :key="r" size="small" :disabled="!(Number(order.available) > 0)" @click="useRatio(r)">{{ r === 100 ? '全款' : `合计的 ${r}%` }}</el-button></div>
        </template>
        <div class="form-grid">
          <el-form-item label="预付金额（含税）"><el-input-number id="pp-amount" v-model="cr.amount" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="约定付款日期"><el-date-picker id="pp-due" v-model="cr.dueOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x < startOfBusinessDay()" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="付款约定"><el-input id="pp-terms" v-model="cr.terms" type="textarea" :rows="2" maxlength="300" placeholder="如：合同约定下单付 30% 定金，收到定金后排产" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" :disabled="!order || !!order.blocked" @click="submitCreate">提交财务审批</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="act.visible" :title="`${ACTS[act.kind]?.title}：${act.row?.prepayNo || ''}`" width="460px" :close-on-click-modal="false" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p v-if="act.row" style="margin-top:0">{{ act.row.partnerName }}，<span class="mono">{{ act.row.orderNo }}</span>，预付 <b class="mono">{{ fmtMoney(act.row.amount) }}</b><template v-if="act.kind === 'refund'">，余额 <b class="mono">{{ fmtMoney(act.row.balance) }}</b></template>。</p>
        <template v-if="act.kind === 'approve'">
          <p class="muted small">{{ act.row.terms }}，约定 {{ act.row.dueOn }} 付。这张单合计 {{ fmtMoney(act.row.orderAmount) }}。</p>
          <p v-if="act.row.createdBy === auth.user?.username" class="late small">这笔是您申请的，要由另一位财务签批。</p>
          <el-form-item label="签批密码"><el-input id="pp-password" v-model="act.password" type="password" show-password autocomplete="current-password" /></el-form-item>
        </template>
        <template v-else-if="act.kind === 'cancel'">
          <el-form-item label="作废原因"><el-input id="pp-reason" v-model="act.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        </template>
        <template v-else>
          <p v-if="act.kind === 'pay'" class="muted small">只做登记，实际付款在银行或财务系统完成。一笔预付款一次付清。</p>
          <el-form-item :label="act.kind === 'pay' ? '付款日期' : '收到退回的日期'"><el-date-picker id="pp-date" v-model="act.date" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" /></el-form-item>
          <el-form-item v-if="act.kind === 'refund'" label="退回金额"><el-input-number id="pp-refund" v-model="act.amount" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="银行流水/凭证号（选填）"><el-input id="pp-ref" v-model="act.referenceNo" maxlength="60" /></el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="act.visible = false">取消</el-button>
        <el-button :type="act.kind === 'cancel' ? 'warning' : 'primary'" :loading="act.saving" @click="submitAct">{{ ACTS[act.kind]?.button }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="`预付款：${dt.row?.prepayNo || ''}`" width="640px" append-to-body>
      <template v-if="dt.row">
        <p style="margin-top:0">{{ dt.row.partnerName }}，<span class="mono">{{ dt.row.orderNo }}</span>（{{ dt.row.orderStatusLabel }}），预付 <b class="mono">{{ fmtMoney(dt.row.amount) }}</b>，{{ dt.row.statusLabel }}<template v-if="dt.row.status === 'PAID'">，余额 <b class="mono">{{ fmtMoney(dt.row.balance) }}</b></template>。</p>
        <p class="muted small">{{ dt.row.terms }}。{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 申请<template v-if="dt.row.approvedBy">，{{ dt.row.approvedBy }} {{ fmtTime(dt.row.approvedAt) }} 审批</template>。</p>
        <ul v-if="dt.row.records.length" class="records">
          <li v-for="(r, i) in dt.row.records" :key="i"><span class="mono">{{ r.date }}</span> {{ r.typeLabel }} <b class="mono">{{ fmtMoney(r.amount) }}</b><span class="muted small"><template v-if="r.statementNo"> · 对账单 {{ r.statementNo }}</template><template v-if="r.referenceNo"> · {{ r.referenceNo }}</template> · {{ r.createdBy }}</span></li>
        </ul>
        <p v-else class="muted small">还没有付款。</p>
        <AttachmentList owner-type="PREPAYMENT" :owner-id="dt.row.id" can-upload title="合同付款条款、付款申请单、水单（供应商看不到）" />
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import AttachmentList from './AttachmentList.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import StatusTag from './StatusTag.vue'
import { useAuth } from '../stores/auth'
import { fmtMoney, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

/** 预付款：采购申请，另一位财务签批、登记付款；对账单审批时自动抵扣，用不完的登记退回。 */
const ACTS = {
  approve: { title: '审批预付款', button: '签批审批', done: '已审批，等付款' },
  pay: { title: '登记预付款付款', button: '登记付款', done: '已登记付款，对账单审批时会自动抵扣' },
  refund: { title: '登记预付款退回', button: '登记退回', done: '已登记退回' },
  cancel: { title: '作废预付款', button: '作废预付款', done: '预付款已作废' }
}
const props = defineProps({ initialStatus: { type: String, default: '' } })
const emit = defineEmits(['changed'])
const auth = useAuth()
const canFinance = computed(() => auth.hasAny('ADMIN', 'FINANCE'))
const rd = useRefData()
const narrow = window.innerWidth <= 768
const rows = ref([])
const loading = ref(false)
const error = ref('')
const status = ref(props.initialStatus)
const IN = {
  PENDING: (r) => r.status === 'PENDING',
  APPROVED: (r) => r.status === 'APPROVED',
  BALANCE: (r) => r.status === 'PAID' && Number(r.balance) > 0,
  LEFT: (r) => r.leftOver || !!r.blocked,
  CLOSED: (r) => r.status === 'CANCELLED' || (r.status === 'PAID' && Number(r.balance) === 0)
}
const t = usePaged(rows, { match: textMatch('prepayNo', 'partnerName', 'orderNo', 'goods', 'terms'), extra: (r) => !status.value || IN[status.value](r) })
const tagOf = (r) => (r.status === 'PAID' ? (Number(r.balance) > 0 ? 'APPROVED' : 'DONE') : r.status === 'APPROVED' ? 'PENDING' : r.status)

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await http.get('/prepayments', { silent: true })
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(() => { load(); rd.load() })

const cr = reactive({ visible: false, saving: false, partnerId: null, orders: null, orderNo: null, amount: undefined, dueOn: null, terms: '' })
const order = computed(() => cr.orders?.find((o) => o.orderNo === cr.orderNo))
function openCreate() { Object.assign(cr, { visible: true, saving: false, partnerId: null, orders: null, orderNo: null, amount: undefined, dueOn: today(), terms: '' }) }
const ordersReq = latestOnly()
async function loadOrders() {
  const current = ordersReq()
  Object.assign(cr, { orders: null, orderNo: null, amount: undefined })
  const list = await http.get('/prepayments/orders', { params: { partnerId: cr.partnerId } })
  if (!current()) return
  cr.orders = list
  if (list.length === 1) cr.orderNo = list[0].orderNo
}
function useRatio(r) {
  cr.amount = Math.min(Math.round(Number(order.value.orderAmount) * r) / 100, Number(order.value.available))
}
async function submitCreate() {
  if (!(cr.amount > 0) || !cr.dueOn || !cr.terms.trim()) return ElMessage.warning('请填写预付金额、约定付款日期和付款约定')
  cr.saving = true
  try {
    const p = await http.post('/prepayments', { poId: order.value.poId, moId: order.value.moId, amount: cr.amount, dueOn: cr.dueOn, terms: cr.terms })
    ElMessage.success(`预付款 ${p.prepayNo} 已提交，等财务审批`)
    cr.visible = false
    load()
  } finally {
    cr.saving = false
  }
}

const act = reactive({ visible: false, saving: false, kind: '', row: null, password: '', reason: '', date: null, amount: undefined, referenceNo: '' })
function openAct(kind, row) { Object.assign(act, { visible: true, saving: false, kind, row, password: '', reason: '', date: today(), amount: kind === 'refund' ? Number(row.balance) : undefined, referenceNo: '' }) }
async function submitAct() {
  const body = {
    approve: () => act.password && { password: act.password },
    cancel: () => act.reason.trim() && { reason: act.reason },
    pay: () => act.date && { payDate: act.date, referenceNo: act.referenceNo },
    refund: () => act.date && act.amount > 0 && { refundDate: act.date, amount: act.amount, referenceNo: act.referenceNo }
  }[act.kind]()
  if (!body) return ElMessage.warning({ approve: '请输入签批密码', cancel: '请填写作废原因', pay: '请选择付款日期', refund: '请填写退回日期和金额' }[act.kind])
  act.saving = true
  try {
    await http.post(`/prepayments/${act.row.id}/${act.kind}`, body)
    ElMessage.success(ACTS[act.kind].done)
    act.visible = false
    load()
    emit('changed')
  } finally {
    act.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
function openDetail(row) { Object.assign(dt, { visible: true, row }) }
</script>

<style scoped>
.late { color: var(--el-color-danger); }
.ratios { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.ratios .el-button { margin: 0; }
.records { margin: 0 0 12px; padding-left: 18px; line-height: 1.8; }
</style>
