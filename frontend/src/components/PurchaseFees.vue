<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="t.keyword.value" aria-label="搜索杂费" placeholder="搜索杂费单、单位、内容、关联单号" clearable />
        <el-select v-model="status" aria-label="按状态筛选杂费" placeholder="全部状态" clearable>
          <el-option value="PENDING" label="待审批" /><el-option value="OPEN" label="待对账" /><el-option value="BILLED" label="已进对账单" /><el-option value="CANCELLED" label="已作废" />
        </el-select>
        <el-select v-model="kind" aria-label="按种类筛选杂费" placeholder="全部种类" clearable><el-option v-for="k in KINDS" :key="k.value" :value="k.value" :label="k.label" /></el-select>
        <el-button type="primary" @click="openCreate">登记杂费</el-button>
      </div>
      <p class="muted small" style="margin:8px 0 0">运费、模具费、制版费这类不对应批次的费用在这里登记，由另一位财务签批。审批后进这家单位的下一张对账单，确认、开票和付款都走对账单。</p>
      <p v-if="t.filtered.value.length" class="small" style="margin:4px 0 0">列表里没作废的合计 <b class="mono">{{ fmtMoney(total) }}</b></p>
    </template>
    <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
    <el-table v-else :data="t.paged.value" v-loading="loading" empty-text="没有符合条件的杂费" scrollbar-tabindex="0">
      <el-table-column label="杂费单 / 付给" min-width="170">
        <template #default="{ row }">
          <a href="#" class="mono" @click.prevent="openDetail(row)">{{ row.feeNo }}</a><div class="muted small">{{ row.partnerName }}</div>
          <template v-if="narrow">
            <div class="small">{{ row.kindLabel }} <b class="mono">{{ fmtMoney(row.amount) }}</b></div>
            <div class="small">{{ row.description }}</div>
            <StatusTag :status="tagOf(row)" :label="row.statusLabel" />
            <div v-if="row.similar.length" class="late small">可能和 {{ row.similar.join('、') }} 重复</div>
          </template>
        </template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="种类和内容" min-width="190"><template #default="{ row }">{{ row.kindLabel }}<div class="muted small">{{ row.description }}</div></template></el-table-column>
      <el-table-column v-if="!narrow" label="含税金额" width="120" align="right"><template #default="{ row }"><b class="mono">{{ fmtMoney(row.amount) }}</b><div class="muted small">税率 {{ fmtQty(row.taxRate) }}%</div></template></el-table-column>
      <el-table-column v-if="!narrow" label="发生日期" width="110"><template #default="{ row }"><span class="mono">{{ row.incurredOn }}</span></template></el-table-column>
      <el-table-column v-if="!narrow" label="关联单据" min-width="150"><template #default="{ row }"><template v-if="row.orderNo"><span class="mono">{{ row.orderNo }}</span><div class="muted small">{{ row.orderPartnerName }} · {{ row.orderStatusLabel }}</div></template><span v-else class="muted">—</span></template></el-table-column>
      <el-table-column v-if="!narrow" label="状态" min-width="150">
        <template #default="{ row }">
          <StatusTag :status="tagOf(row)" :label="row.statusLabel" />
          <div v-if="row.statementNo" class="small"><RouterLink class="mono" :to="{ path: '/settlement', query: { no: row.statementNo } }">{{ row.statementNo }}</RouterLink></div>
          <div v-if="row.similar.length" class="late small">可能和 {{ row.similar.join('、') }} 重复</div>
          <div class="muted small">{{ row.createdBy }} 登记<template v-if="row.approvedBy">，{{ row.approvedBy }} 审批</template></div>
          <div v-if="row.cancelReason" class="muted small">{{ row.cancelReason }}（{{ row.cancelledBy }}）</div>
        </template>
      </el-table-column>
      <el-table-column label="" :width="narrow ? 90 : 140">
        <template #default="{ row }">
          <el-button v-if="row.status === 'PENDING' && canFinance" size="small" type="primary" @click="openAct('approve', row)">审批</el-button>
          <el-button v-if="row.status !== 'CANCELLED' && !row.statementNo" size="small" text @click="openAct('cancel', row)">作废</el-button>
        </template>
      </el-table-column>
    </el-table>
    <ListCapHint :count="rows.length" />
    <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />

    <el-dialog v-model="cr.visible" title="登记杂费" width="600px" :close-on-click-modal="false" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="付给哪家单位">
          <el-select id="pf-partner" v-model="cr.partnerId" filterable placeholder="选择供应商、受托厂或物流公司" style="width:100%" @change="onPartner"><el-option v-for="p in rd.settlementPartners.value" :key="p.id" :value="p.id" :label="p.kind === 'OEM' ? `【委外】${p.name}` : p.name" /></el-select>
          <span class="muted small" style="line-height:1.6">物流公司、检测机构先在主数据里建成“物料供应商”，只付费用的不用做供应商审核。</span>
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="费用种类"><el-select id="pf-kind" v-model="cr.kind" placeholder="选择种类" style="width:100%"><el-option v-for="k in KINDS" :key="k.value" :value="k.value" :label="k.label" /></el-select></el-form-item>
          <el-form-item label="发生日期"><el-date-picker id="pf-date" v-model="cr.incurredOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" /></el-form-item>
          <el-form-item label="含税金额"><el-input-number id="pf-amount" v-model="cr.amount" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="税率%（没有税的填 0）"><el-input-number id="pf-tax" v-model="cr.taxRate" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="费用内容（对方在对账单上看得到）"><el-input id="pf-desc" v-model="cr.description" type="textarea" :rows="2" maxlength="200" placeholder="如：精华瓶 30ml 开模费首款 50%" /></el-form-item>
        <el-form-item label="关联单据（选填）">
          <el-select id="pf-order" v-model="cr.orderNo" filterable remote clearable :remote-method="findOrders" :loading="cr.finding" :disabled="!cr.partnerId" placeholder="输入采购单或委托单号查找" style="width:100%"><el-option v-for="o in cr.orders" :key="o.orderNo" :value="o.orderNo" :label="`${o.orderNo} · ${o.partnerName}`" /></el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="submitCreate">提交财务审批</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="act.visible" :title="`${act.kind === 'approve' ? '审批杂费' : '作废杂费'}：${act.row?.feeNo || ''}`" width="520px" :close-on-click-modal="false" append-to-body>
      <template v-if="act.row">
        <p style="margin-top:0">付给 {{ act.row.partnerName }}，{{ act.row.kindLabel }} <b class="mono">{{ fmtMoney(act.row.amount) }}</b>（税率 {{ fmtQty(act.row.taxRate) }}%），{{ act.row.incurredOn }} 发生。</p>
        <p class="muted small">{{ act.row.description }}<template v-if="act.row.orderNo">。关联 <span class="mono">{{ act.row.orderNo }}</span>（{{ act.row.orderPartnerName }}）</template></p>
        <el-form label-position="top" @submit.prevent>
          <template v-if="act.kind === 'approve'">
            <el-alert v-if="act.row.similar.length" type="warning" :closable="false" show-icon :title="`可能和 ${act.row.similar.join('、')} 重复，请先核对`" style="margin-bottom:12px" />
            <AttachmentList owner-type="PURCHASE_FEE" :owner-id="act.row.id" title="报价单、运单、合同" />
            <p v-if="act.row.createdBy === auth.user?.username" class="late small">这笔是您登记的，要由另一位财务签批。</p>
            <el-form-item label="签批密码" style="margin-top:12px"><el-input id="pf-password" v-model="act.password" type="password" show-password autocomplete="current-password" /></el-form-item>
          </template>
          <el-form-item v-else label="作废原因"><el-input id="pf-reason" v-model="act.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="act.visible = false">取消</el-button>
        <el-button :type="act.kind === 'cancel' ? 'warning' : 'primary'" :loading="act.saving" @click="submitAct">{{ act.kind === 'approve' ? '签批审批' : '作废杂费' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="`杂费：${dt.row?.feeNo || ''}`" width="560px" append-to-body>
      <template v-if="dt.row">
        <p style="margin-top:0">付给 {{ dt.row.partnerName }}，{{ dt.row.kindLabel }} <b class="mono">{{ fmtMoney(dt.row.amount) }}</b>（税率 {{ fmtQty(dt.row.taxRate) }}%），{{ dt.row.statusLabel }}<template v-if="dt.row.statementNo"> <span class="mono">{{ dt.row.statementNo }}</span></template>。</p>
        <p class="muted small">{{ dt.row.description }}。{{ dt.row.incurredOn }} 发生<template v-if="dt.row.orderNo">，关联 <span class="mono">{{ dt.row.orderNo }}</span>（{{ dt.row.orderPartnerName }}）</template>。{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记<template v-if="dt.row.approvedBy">，{{ dt.row.approvedBy }} {{ fmtTime(dt.row.approvedAt) }} 审批</template>。</p>
        <AttachmentList owner-type="PURCHASE_FEE" :owner-id="dt.row.id" can-upload title="报价单、运单、合同（对方看不到）" />
      </template>
      <template #footer><el-button @click="dt.visible = false">关闭</el-button></template>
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
import { fmtMoney, fmtQty, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

/** 采购杂费：采购或财务登记，另一位财务签批，审批后由“生成对账单”带进去。 */
const KINDS = [
  { value: 'FREIGHT', label: '运费' }, { value: 'MOULD', label: '模具费' }, { value: 'PLATE', label: '制版费' },
  { value: 'SAMPLE', label: '打样费' }, { value: 'TEST', label: '检测费' }, { value: 'OTHER', label: '其他费用' }
]
const auth = useAuth()
const canFinance = computed(() => auth.hasAny('ADMIN', 'FINANCE'))
const rd = useRefData()
const narrow = window.innerWidth <= 768
const rows = ref([])
const loading = ref(false)
const error = ref('')
const status = ref('')
const kind = ref('')
const IN = {
  PENDING: (r) => r.status === 'PENDING',
  OPEN: (r) => r.status === 'APPROVED' && !r.statementNo,
  BILLED: (r) => !!r.statementNo,
  CANCELLED: (r) => r.status === 'CANCELLED'
}
const t = usePaged(rows, { match: textMatch('feeNo', 'partnerName', 'description', 'orderNo', 'statementNo'),
  extra: (r) => (!status.value || IN[status.value](r)) && (!kind.value || r.kind === kind.value) })
const total = computed(() => t.filtered.value.filter((r) => r.status !== 'CANCELLED').reduce((sum, r) => sum + Math.round(Number(r.amount) * 100), 0) / 100)
const tagOf = (r) => (r.statementNo ? 'DONE' : r.status)

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await http.get('/purchase-fees', { silent: true })
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(() => { load(); rd.load() })

const cr = reactive({ visible: false, saving: false, finding: false, partnerId: null, kind: null, incurredOn: null, amount: undefined, taxRate: undefined, description: '', orderNo: null, orders: [] })
function openCreate() {
  Object.assign(cr, { visible: true, saving: false, finding: false, partnerId: null, kind: null, incurredOn: today(), amount: undefined, taxRate: undefined, description: '', orderNo: null, orders: [] })
}
function onPartner() {
  const rate = rd.settlementPartners.value.find((p) => p.id === cr.partnerId)?.defaultTaxRate
  Object.assign(cr, { orderNo: null, orders: [], taxRate: rate == null ? cr.taxRate : Number(rate) })
  findOrders('')
}
const ordersReq = latestOnly()
async function findOrders(keyword) {
  if (!cr.partnerId) return
  const current = ordersReq()
  cr.finding = true
  try {
    const list = await http.get('/purchase-fees/orders', { params: { partnerId: cr.partnerId, keyword: keyword || undefined } })
    if (current()) cr.orders = list
  } finally {
    if (current()) cr.finding = false
  }
}
async function submitCreate() {
  if (!cr.partnerId || !cr.kind || !cr.incurredOn || !(cr.amount > 0) || cr.taxRate == null || !cr.description.trim()) {
    return ElMessage.warning('请填写付给谁、种类、发生日期、金额、税率和费用内容')
  }
  const order = cr.orders.find((o) => o.orderNo === cr.orderNo)
  cr.saving = true
  try {
    const f = await http.post('/purchase-fees', { partnerId: cr.partnerId, kind: cr.kind, incurredOn: cr.incurredOn, amount: cr.amount, taxRate: cr.taxRate, description: cr.description, poId: order?.poId, moId: order?.moId })
    ElMessage.success(`杂费 ${f.feeNo} 已提交，等财务审批。可以接着上传报价单或运单`)
    cr.visible = false
    openDetail(f)
    load()
  } finally {
    cr.saving = false
  }
}

const act = reactive({ visible: false, saving: false, kind: '', row: null, password: '', reason: '' })
function openAct(k, row) { Object.assign(act, { visible: true, saving: false, kind: k, row, password: '', reason: '' }) }
async function submitAct() {
  const approve = act.kind === 'approve'
  if (approve ? !act.password : !act.reason.trim()) return ElMessage.warning(approve ? '请输入签批密码' : '请填写作废原因')
  act.saving = true
  try {
    await http.post(`/purchase-fees/${act.row.id}/${act.kind}`, approve ? { password: act.password } : { reason: act.reason })
    ElMessage.success(approve ? '已审批，会进这家单位的下一张对账单' : '杂费已作废')
    act.visible = false
    load()
  } finally {
    act.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
function openDetail(row) { Object.assign(dt, { visible: true, row }) }
</script>

<style scoped>
.late { color: var(--el-color-danger); }
</style>
