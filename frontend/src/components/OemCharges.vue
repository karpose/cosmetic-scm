<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="t.keyword.value" aria-label="搜索扣款" placeholder="搜索扣款单、受托厂、委托单、批号、原因" clearable />
        <el-select v-model="status" aria-label="按状态筛选扣款" placeholder="全部状态" clearable>
          <el-option value="PENDING" label="待受托厂确认" /><el-option value="DISPUTED" label="受托厂有异议" /><el-option value="CONFIRMED" label="已确认" /><el-option value="CANCELLED" label="已作废" />
        </el-select>
        <el-button type="primary" @click="openCreate">登记扣款</el-button>
      </div>
      <p class="muted small" style="margin:8px 0 0">受托厂确认后，扣款自动进下一张委外对账单。没有门户账号的，收到书面确认后在这里登记。</p>
    </template>
    <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
    <el-table v-else :data="t.paged.value" v-loading="loading" empty-text="还没有扣款" scrollbar-tabindex="0">
      <el-table-column label="扣款单 / 受托厂" min-width="160"><template #default="{ row }"><span class="mono">{{ row.chargeNo }}</span><div class="muted small">{{ row.factoryName }}</div></template></el-table-column>
      <el-table-column label="委托单 / 批次" min-width="170"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="muted small">{{ row.fgName }}<template v-if="row.batchNo"> · <span class="mono">{{ row.batchNo }}</span></template></div></template></el-table-column>
      <el-table-column label="扣款" width="140" align="right"><template #default="{ row }"><b class="mono">{{ fmtMoney(row.amount) }}</b><div class="muted small">{{ row.kindLabel }} · 税率 {{ fmtQty(row.taxRate) }}%</div></template></el-table-column>
      <el-table-column label="原因" min-width="180"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.createdBy }} · {{ fmtTime(row.createdAt) }}</div></template></el-table-column>
      <el-table-column label="状态" min-width="180">
        <template #default="{ row }">
          <StatusTag :status="row.status === 'CONFIRMED' ? 'DONE' : row.status" :label="row.statusLabel" />
          <div v-if="row.statementNo" class="small">已进对账单 <span class="mono">{{ row.statementNo }}</span></div>
          <div v-if="row.status === 'DISPUTED'" class="late small">{{ row.disputeNote }}</div>
          <div v-if="row.status === 'CONFIRMED'" class="muted small">{{ row.confirmReference ? `凭 ${row.confirmReference}（${row.confirmedOn}），${row.confirmedBy} 登记` : `${row.confirmedBy} · ${fmtTime(row.confirmedAt)}` }}</div>
          <div v-if="row.cancelReason" class="muted small">{{ row.cancelReason }}（{{ row.cancelledBy }}）</div>
        </template>
      </el-table-column>
      <el-table-column label="" width="210">
        <template #default="{ row }">
          <el-button size="small" text @click="openFiles(row)">附件</el-button>
          <el-button v-if="row.offlineConfirmAllowed" size="small" type="primary" @click="openOffline(row)">凭书面确认</el-button>
          <el-button v-if="row.status !== 'CANCELLED' && !row.statementNo" size="small" text @click="openCancel(row)">作废</el-button>
        </template>
      </el-table-column>
    </el-table>
    <ListCapHint :count="rows.length" />
    <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />

    <el-dialog v-model="cr.visible" title="登记受托厂扣款" width="600px" :close-on-click-modal="false" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="受托厂">
            <el-select id="oc-factory" v-model="cr.factoryId" filterable placeholder="选择受托厂" style="width:100%" @change="onFactory"><el-option v-for="p in rd.oems.value" :key="p.id" :value="p.id" :label="p.name" /></el-select>
          </el-form-item>
          <el-form-item label="委托单">
            <el-select id="oc-mo" v-model="cr.moId" filterable placeholder="选择委托单" style="width:100%" :disabled="!cr.factoryId" @change="loadBasis"><el-option v-for="m in factoryOrders" :key="m.id" :value="m.id" :label="`${m.moNo} · ${m.fgName} · ${m.statusLabel}`" /></el-select>
          </el-form-item>
          <el-form-item label="扣款种类">
            <el-select id="oc-kind" v-model="cr.kind" style="width:100%" @change="suggest"><el-option v-for="(v, k) in KINDS" :key="k" :value="k" :label="v" /></el-select>
          </el-form-item>
          <el-form-item :label="cr.kind === 'FEE' ? '哪个批次' : '哪个批次（选填）'">
            <el-select id="oc-batch" v-model="cr.batchId" clearable placeholder="选择批次" style="width:100%" :disabled="!cr.basis" @change="suggest"><el-option v-for="b in cr.basis?.batches || []" :key="b.batchId" :value="b.batchId" :label="`${b.batchNo}（${b.statusLabel}）`" /></el-select>
          </el-form-item>
          <el-form-item label="扣款金额（含税，填正数）"><el-input-number id="oc-amount" v-model="cr.amount" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="税率 %"><el-input-number id="oc-tax" v-model="cr.taxRate" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        </div>
        <div v-if="cr.basis" class="small basis">
          <div v-if="picked">{{ picked.billedAmount == null ? '这批没有结算过加工费，不能冲减，不放行就不会付。' : `这批结算过加工费 ${fmtMoney(picked.billedAmount)}，还能冲减 ${fmtMoney(picked.remaining)}。` }}</div>
          <div v-if="Number(cr.basis.materialCost) > 0 || cr.basis.costMissing">这张单用掉的品牌供料按标准成本 {{ fmtMoney(cr.basis.materialCost) }}<template v-if="Number(cr.basis.overuseCost) > 0">，其中超耗 {{ fmtMoney(cr.basis.overuseCost) }}</template><template v-if="cr.basis.costMissing">（{{ cr.basis.costMissing }} 种物料没有标准成本，没算进去）</template>。</div>
        </div>
        <el-form-item label="扣款原因（受托厂会看到）"><el-input id="oc-reason" v-model="cr.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：泵头漏液整批不合格，按约定不付加工费" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" :disabled="!cr.basis" @click="submitCreate">发给受托厂确认</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="of.visible" :title="`凭书面确认：${of.row?.chargeNo || ''}`" width="460px" :close-on-click-modal="false" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">{{ of.row?.factoryName }} 没有启用的门户账号。请先收到对方对 {{ fmtMoney(of.row?.amount) }} 扣款的书面确认，再在这里登记。</p>
        <el-form-item label="确认日期"><el-date-picker id="oo-date" v-model="of.confirmedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" /></el-form-item>
        <el-form-item label="确认凭证号（盖章件编号或邮件标题）"><el-input id="oo-ref" v-model="of.reference" maxlength="100" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="oo-password" v-model="of.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="of.visible = false">取消</el-button>
        <el-button type="primary" :loading="of.saving" @click="submitOffline">登记确认</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="vo.visible" :title="`作废扣款：${vo.row?.chargeNo || ''}`" width="460px" :close-on-click-modal="false" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p v-if="vo.row?.status === 'CONFIRMED'" class="muted small" style="margin-top:0">受托厂已经确认过这笔扣款，作废要由登记人以外的同事签批。</p>
        <el-form-item label="作废原因"><el-input id="ov-reason" v-model="vo.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item v-if="vo.row?.status === 'CONFIRMED'" label="签批密码"><el-input id="ov-password" v-model="vo.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="vo.visible = false">取消</el-button>
        <el-button type="warning" :loading="vo.saving" @click="submitCancel">作废扣款</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="files.visible" :title="`扣款附件：${files.row?.chargeNo || ''}`" width="520px" append-to-body>
      <AttachmentList v-if="files.row" owner-type="OEM_CHARGE" :owner-id="files.row.id" can-upload title="检验报告、书面确认等（受托厂看不到）" />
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
import { fmtMoney, fmtQty, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

/** 向受托厂扣款：采购、财务登记，受托厂确认后进下一张委外对账单。 */
const KINDS = { FEE: '冲减加工费', MATERIAL: '物料损失', OVERUSE: '物料超耗', OTHER: '其他' }
const rd = useRefData()
const rows = ref([])
const loading = ref(false)
const error = ref('')
const status = ref('')
const t = usePaged(rows, { match: textMatch('chargeNo', 'factoryName', 'moNo', 'batchNo', 'fgName', 'reason'), extra: (r) => !status.value || r.status === status.value })

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await http.get('/oem-charges', { silent: true })
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(() => { load(); rd.load() })

const orders = ref([])
const cr = reactive({ visible: false, saving: false, factoryId: null, moId: null, batchId: null, kind: 'FEE', amount: undefined, taxRate: undefined, reason: '', basis: null })
const factoryOrders = computed(() => orders.value.filter((m) => m.moType === 'OEM' && m.factoryId === cr.factoryId && ['ISSUED', 'COMPLETED', 'SCRAPPED'].includes(m.status)))
const picked = computed(() => cr.basis?.batches.find((b) => b.batchId === cr.batchId))
async function openCreate() {
  const [list] = await Promise.all([http.get('/mfg-orders'), rd.ready()])
  orders.value = list
  Object.assign(cr, { visible: true, saving: false, factoryId: null, moId: null, batchId: null, kind: 'FEE', amount: undefined, taxRate: undefined, reason: '', basis: null })
}
const basisReq = latestOnly()
function onFactory() {
  basisReq()
  Object.assign(cr, { moId: null, batchId: null, basis: null, amount: undefined, taxRate: undefined })
}
async function loadBasis() {
  const current = basisReq()
  Object.assign(cr, { batchId: null, basis: null, amount: undefined, taxRate: undefined })
  const basis = await http.get('/oem-charges/basis', { params: { moId: cr.moId } })
  if (!current()) return
  cr.basis = basis
  if (basis.batches.length === 1) cr.batchId = basis.batches[0].batchId
  suggest()
}
/** 按种类带出参考金额，可以改。 */
function suggest() {
  if (!cr.basis) return
  const amount = { FEE: picked.value?.remaining, MATERIAL: cr.basis.materialCost, OVERUSE: cr.basis.overuseCost }[cr.kind]
  cr.amount = Number(amount) > 0 ? Number(amount) : undefined
  cr.taxRate = picked.value?.taxRate == null ? undefined : Number(picked.value.taxRate)
}
async function submitCreate() {
  if (cr.kind === 'FEE' && !cr.batchId) return ElMessage.warning('冲减加工费要选批次')
  if (!(cr.amount > 0) || !cr.reason.trim()) return ElMessage.warning('请填写扣款金额和原因')
  cr.saving = true
  try {
    const c = await http.post('/oem-charges', { factoryId: cr.factoryId, moId: cr.moId, batchId: cr.batchId || null, kind: cr.kind, amount: cr.amount, taxRate: cr.taxRate ?? null, reason: cr.reason })
    ElMessage.success(`扣款 ${c.chargeNo} 已登记，等受托厂确认`)
    cr.visible = false
    load()
  } finally {
    cr.saving = false
  }
}

const of = reactive({ visible: false, saving: false, row: null, confirmedOn: null, reference: '', password: '' })
function openOffline(row) { Object.assign(of, { visible: true, saving: false, row, confirmedOn: today(), reference: '', password: '' }) }
async function submitOffline() {
  if (!of.confirmedOn || !of.reference.trim() || !of.password) return ElMessage.warning('请填写确认日期、凭证号和签批密码')
  of.saving = true
  try {
    await http.post(`/oem-charges/${of.row.id}/offline-confirm`, { confirmedOn: of.confirmedOn, reference: of.reference, password: of.password })
    ElMessage.success('已登记确认，会进下一张委外对账单')
    of.visible = false
    load()
  } finally {
    of.saving = false
  }
}

const vo = reactive({ visible: false, saving: false, row: null, reason: '', password: '' })
function openCancel(row) { Object.assign(vo, { visible: true, saving: false, row, reason: '', password: '' }) }
async function submitCancel() {
  if (!vo.reason.trim() || (vo.row.status === 'CONFIRMED' && !vo.password)) return ElMessage.warning('请填写作废原因' + (vo.row.status === 'CONFIRMED' ? '和签批密码' : ''))
  vo.saving = true
  try {
    await http.post(`/oem-charges/${vo.row.id}/cancel`, { reason: vo.reason, password: vo.password || null })
    ElMessage.success('扣款已作废')
    vo.visible = false
    load()
  } finally {
    vo.saving = false
  }
}

const files = reactive({ visible: false, row: null })
function openFiles(row) { Object.assign(files, { visible: true, row }) }
</script>

<style scoped>
.late { color: var(--el-color-danger); }
.basis { margin-bottom: 12px; color: var(--el-text-color-regular); display: grid; gap: 2px; }
</style>
