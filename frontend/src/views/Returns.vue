<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>销售退货</h2>
        <p>客户退回的成品先进入退货隔离区，不参与先到期先出分配；再由质量人员逐行签批“转可售”或“报废”。召回回收的货也在这里登记并关联召回单，计入召回进度，且只能报废。</p>
      </div>
      <div class="toolbar">
        <ExportButton report="sales-returns" />
        <el-button v-if="canCreate" type="primary" @click="openCreate()">登记退货</el-button>
      </div>
    </div>

    <div v-if="retReport" class="kpi-grid">
      <div class="kpi-card">
        <div class="muted small">近一年退货单 / 总退货量</div>
        <div class="kpi-val mono">{{ retReport.totalReturns }} <span class="muted small">（{{ fmtQty(retReport.totalQty) }} 件）</span></div>
      </div>
      <div class="kpi-card" :class="{ warn: retReport.pendingLines > 0 }">
        <div class="muted small">隔离区待处置</div>
        <div class="kpi-val mono">{{ retReport.pendingLines }} 行 <span class="muted small">（{{ fmtQty(retReport.pendingQty) }} 件）</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">已处置转可售率</div>
        <div class="kpi-val mono">{{ retReport.restockRatePct != null ? `${retReport.restockRatePct}%` : '—' }} <span class="muted small">（{{ fmtQty(retReport.restockQty) }} 件）</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">报废率 / 召回回收单</div>
        <div class="kpi-val mono">{{ retReport.scrapRatePct != null ? `${retReport.scrapRatePct}%` : '—' }} <span class="muted small">（召回 {{ retReport.recallReturns }} 单）</span></div>
      </div>
      <div v-if="closure" class="kpi-card" :class="{ warn: closure.disposedUnbilledArLines > 0 }">
        <div class="muted small">已处置待冲减应收 / 已冲减</div>
        <div class="kpi-val mono">{{ closure.disposedUnbilledArLines }} <span class="muted small">/ {{ closure.arOffsetDoneLines }} 行</span></div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane label="退货明细" name="list" />
      <el-tab-pane label="退货处置复盘" name="analytics" />
    </el-tabs>

    <div v-if="tab === 'analytics' && retReport" class="ana-grid">
      <el-card shadow="never" body-style="padding:0">
        <template #header><b>按客户退货排行（{{ retReport.from }} ~ {{ retReport.to }}）</b></template>
        <el-table :data="retReport.byCustomer" size="small" empty-text="统计区间内无退货">
          <el-table-column prop="name" label="客户" min-width="140" />
          <el-table-column prop="returnCount" label="单数" width="70" align="right" />
          <el-table-column label="退货量" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.totalQty) }}</span></template></el-table-column>
          <el-table-column label="转可售" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.restockQty) }}</span></template></el-table-column>
          <el-table-column label="报废" width="85" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.scrapQty) }}</span></template></el-table-column>
          <el-table-column label="转可售率" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.restockRatePct != null ? `${row.restockRatePct}%` : '—' }}</span></template></el-table-column>
        </el-table>
      </el-card>
      <el-card shadow="never" body-style="padding:0">
        <template #header><b>按成品退货排行</b></template>
        <el-table :data="retReport.byItem" size="small" empty-text="统计区间内无退货">
          <el-table-column prop="name" label="成品" min-width="140" />
          <el-table-column prop="returnCount" label="单数" width="70" align="right" />
          <el-table-column label="退货量" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.totalQty) }}</span></template></el-table-column>
          <el-table-column label="转可售" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.restockQty) }}</span></template></el-table-column>
          <el-table-column label="报废" width="85" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.scrapQty) }}</span></template></el-table-column>
          <el-table-column label="转可售率" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.restockRatePct != null ? `${row.restockRatePct}%` : '—' }}</span></template></el-table-column>
        </el-table>
      </el-card>
    </div>

    <el-card v-else shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-radio-group v-model="state" size="small">
            <el-radio-button value="">全部</el-radio-button>
            <el-radio-button value="PENDING">待处置</el-radio-button>
            <el-radio-button value="UNBILLED_AR">待冲减应收</el-radio-button>
            <el-radio-button value="DONE">已处置</el-radio-button>
          </el-radio-group>
          <el-input v-model="t.keyword.value" placeholder="搜索退货单、客户、批号" clearable />
        </div>
      </template>
      <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
      <el-table v-else :data="detailRows" scrollbar-tabindex="0" v-loading="loader.loading.value" empty-text="还没有退货">
        <el-table-column v-if="!narrow" label="退货单" width="150">
          <template #default="{ row }">
            <span class="mono">{{ row.returnNo }}</span>
            <div v-if="row.recallNo"><el-tag type="danger" size="small" disable-transitions>召回 {{ row.recallNo }}</el-tag></div>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" prop="customerName" label="客户" min-width="150" />
        <el-table-column label="退回批次与处置" :min-width="narrow ? 220 : 320">
          <template #default="{ row }">
            <template v-if="narrow">
              <div>{{ row.returnNo }} · {{ row.customerName }}</div>
              <div v-if="row.recallNo">召回 {{ row.recallNo }}</div>
              <div class="muted small">{{ row.returnDate }} · {{ row.warehouseName }} · {{ row.createdBy }}</div>
              <div>退货原因 {{ row.reason }}</div>
            </template>
            <div class="rl">
              <BatchNo :no="row.line.batchNo" />
              <span class="small">{{ row.line.itemName }} × <span class="mono">{{ fmtQty(row.line.qty) }}</span></span>
              <span v-if="narrow" class="small">净含量 {{ row.line.netContent || '—' }}</span>
              <span v-if="narrow" class="small">有效期 {{ row.line.expDate || '—' }}</span>
              <StatusTag :status="row.line.disposition" :label="row.line.dispositionLabel" />
              <span v-if="row.line.disposition !== 'PENDING'" class="muted small">
                {{ row.line.targetWarehouseName ? `→ ${row.line.targetWarehouseName}` : '' }} {{ row.line.disposedByName }} · {{ row.line.dispositionNote }}
              </span>
              <el-tag v-if="row.line.arStatementNo" size="small" type="success" disable-transitions>应收已冲减 {{ row.line.arStatementNo }}</el-tag>
              <template v-else-if="row.line.disposition !== 'PENDING'"><router-link v-if="canAr" to="/settlement?tab=ar" class="small">去冲减应收</router-link></template>
              <el-button v-else-if="canDispose" size="small" type="primary" plain @click="openDispose(row, row.line)">处置</el-button>
            </div>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="净含量" width="110">
          <template #default="{ row }">{{ row.line.netContent || '—' }}</template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="有效期" width="120">
          <template #default="{ row }">{{ row.line.expDate || '—' }}</template>
        </el-table-column>
        <el-table-column v-if="!narrow" prop="reason" label="退货原因" min-width="160" show-overflow-tooltip />
        <el-table-column v-if="!narrow" label="入库" width="140">
          <template #default="{ row }"><span class="mono small">{{ row.returnDate }}</span><div class="muted small">{{ row.warehouseName }} · {{ row.createdBy }}</div></template>
        </el-table-column>
      </el-table>
      <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />
    </el-card>

    <!-- 登记退货 -->
    <el-dialog v-model="c.visible" title="登记退货" width="720px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="客户">
            <el-select id="rt-customer" v-model="c.customerId" filterable placeholder="选择客户" style="width:100%" @change="loadReturnable">
              <el-option v-for="cu in rd.customers.value" :key="cu.id" :value="cu.id" :label="cu.name" />
            </el-select>
          </el-form-item>
          <el-form-item label="关联召回（召回回收时选择）">
            <el-select v-model="c.recallId" clearable placeholder="不关联" style="width:100%" @change="onRecallChange">
              <el-option v-for="r in openRecalls" :key="r.id" :value="r.id" :label="`${r.recallNo} · ${r.itemName} ${r.batchNo}`" />
            </el-select>
          </el-form-item>
          <el-form-item label="入退货隔离区">
            <el-select v-model="c.warehouseId" style="width:100%">
              <el-option v-for="w in rd.returnWarehouses.value" :key="w.id" :value="w.id" :label="w.name" />
            </el-select>
          </el-form-item>
        </div>
        <el-alert v-if="!rd.returnWarehouses.value.length && rd.s.loaded" type="warning" :closable="false" show-icon
                  title="还没有退货隔离区，请先在主数据里新增一个类型为“退货隔离区”的仓库。" />
        <el-form-item label="退回批次">
          <div style="width:100%">
            <div v-for="(l, i) in c.lines" :key="i" class="line-row">
              <el-select aria-label="退货批次" v-model="l.batchId" :loading="returnableLoading" filterable :placeholder="c.customerId ? '选择发给该客户的批次' : '先选客户'" :disabled="!c.customerId">
                <el-option v-for="b in returnableOptions" :key="b.batchId" :value="b.batchId" :disabled="Number(b.returnableQty) <= 0"
                           :label="`${b.itemName} · ${b.batchNo} · 已发 ${fmtQty(b.shippedQty)}，可退 ${fmtQty(b.returnableQty)}`" />
              </el-select>
              <el-input-number aria-label="退货数量" v-model="l.qty" :min="0" :controls="false" placeholder="数量" style="width:100%" />
              <el-button text :disabled="c.lines.length === 1" @click="c.lines.splice(i, 1)">删除</el-button>
            </div>
            <el-button size="small" :disabled="!c.customerId" @click="c.lines.push({ batchId: null, qty: null })">添加一行</el-button>
            <p v-if="c.customerId && !returnable.length" class="muted small">该客户还没有出库记录，无可退批次。</p>
          </div>
        </el-form-item>
        <el-form-item label="退货原因">
          <el-input v-model="c.reason" type="textarea" :rows="2" maxlength="300" show-word-limit placeholder="如：物流外箱破损，客户拒收" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="c.visible = false">取消</el-button>
        <el-button type="primary" :loading="c.saving" :disabled="returnableLoading" @click="submitCreate">确认退货入库</el-button>
      </template>
    </el-dialog>

    <!-- 质量处置 -->
    <el-dialog v-model="p.visible" title="退货处置" width="520px" :close-on-click-modal="false">
      <template v-if="p.line">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="退货单">{{ p.ret.returnNo }} · {{ p.ret.customerName }}</el-descriptions-item>
          <el-descriptions-item label="批次"><BatchNo :no="p.line.batchNo" /> {{ p.line.itemName }} × {{ fmtQty(p.line.qty) }} {{ p.line.unit }}</el-descriptions-item>
          <el-descriptions-item label="净含量">{{ p.line.netContent || '—' }}</el-descriptions-item>
          <el-descriptions-item label="有效期">{{ p.line.expDate || '—' }}</el-descriptions-item>
          <el-descriptions-item label="批次状态">{{ p.line.batchStatusLabel }}</el-descriptions-item>
        </el-descriptions>
        <el-form label-position="top" style="margin-top:14px" @submit.prevent>
          <el-form-item label="处置结论">
            <el-radio-group v-model="p.disposition">
              <el-radio value="RESTOCK" :disabled="!restockAllowed">转可售</el-radio>
              <el-radio value="SCRAP">报废</el-radio>
            </el-radio-group>
            <div v-if="!restockAllowed" class="muted small" style="width:100%">{{ p.ret.recallId ? '召回回收的货只能报废。' : `批次${p.line.batchStatusLabel}，只能报废。` }}</div>
          </el-form-item>
          <el-form-item v-if="p.disposition === 'RESTOCK'" label="转入自有仓">
            <el-select v-model="p.targetId" style="width:100%">
              <el-option v-for="w in rd.ownWarehouses.value" :key="w.id" :value="w.id" :label="w.name" />
            </el-select>
          </el-form-item>
          <el-form-item label="处置说明">
            <el-input v-model="p.note" type="textarea" :rows="2" maxlength="300" :placeholder="p.disposition === 'RESTOCK' ? '如：外观、密封完好，复检合格' : '如：外包装破损，按不合格品销毁'" />
          </el-form-item>
          <el-form-item label="签批密码（本人登录密码）">
            <el-input v-model="p.password" type="password" show-password autocomplete="current-password" />
          </el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="p.visible = false">取消</el-button>
        <el-button :type="p.disposition === 'SCRAP' ? 'danger' : 'primary'" :loading="p.saving" @click="submitDispose">
          {{ p.disposition === 'SCRAP' ? '签批报废' : '签批转可售' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import http from '../api'
import BatchNo from '../components/BatchNo.vue'
import ExportButton from '../components/ExportButton.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import StatusTag from '../components/StatusTag.vue'
import { useAuth } from '../stores/auth'
import { fmtQty } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

const auth = useAuth()
const route = useRoute()
const router = useRouter()
const rd = useRefData()
const tab = ref('list')
const list = ref([])
const recalls = ref([])
const retReport = ref(null)
const closure = ref(null)
const state = ref('')
const canCreate = computed(() => auth.hasAny('ADMIN', 'SALES', 'WAREHOUSE'))
const canDispose = computed(() => auth.hasAny('QA', 'QSO'))
// 客户应收只给销售、财务、管理员，其他岗位点过去会被送回总览
const canAr = computed(() => auth.hasAny('ADMIN', 'SALES', 'FINANCE'))

const loader = useLoader(async () => {
  const [rs, rc, rep, cl] = await Promise.all([
    http.get('/sales-returns'),
    http.get('/recalls'),
    http.get('/analytics/sales-returns'),
    http.get('/sales-returns/closure-summary')
  ])
  list.value = rs
  recalls.value = rc
  retReport.value = rep
  closure.value = cl
})
const load = () => loader.run()
const t = usePaged(list, {
  match: textMatch('returnNo', 'customerName', 'reason', 'recallNo', (r) => r.lines.map((l) => l.batchNo + l.itemName).join(' ')),
  extra: (r) => !state.value || (state.value === 'PENDING' ? r.pendingLines > 0 : state.value === 'UNBILLED_AR' ? r.unbilledArLines > 0 : r.pendingLines === 0)
})
// 按单筛选、分页后再展开，保证多批次的净含量和有效期逐行对齐。
const detailRows = computed(() => t.paged.value.flatMap(r => r.lines.map(line => ({ ...r, line }))))
const mobile = window.matchMedia('(max-width: 768px)')
const narrow = ref(mobile.matches)
const updateWidth = () => { narrow.value = mobile.matches }
onMounted(() => mobile.addEventListener('change', updateWidth))
onUnmounted(() => mobile.removeEventListener('change', updateWidth))

const openRecalls = computed(() => recalls.value.filter((r) => r.status === 'OPEN'))

// ---------- 登记退货 ----------
const c = reactive({ visible: false, saving: false, customerId: null, recallId: null, warehouseId: null, reason: '', lines: [] })
const returnable = ref([])
const recallOf = (id) => recalls.value.find((r) => r.id === id)
const returnableOptions = computed(() => {
  const r = recallOf(c.recallId)
  return r ? returnable.value.filter((b) => b.batchId === r.batchId) : returnable.value
})

async function openCreate(prefill = {}) {
  await rd.ready()
  Object.assign(c, {
    visible: true, saving: false, customerId: prefill.customerId || null, recallId: prefill.recallId || null,
    warehouseId: rd.returnWarehouses.value[0]?.id || null,
    reason: prefill.recallId ? `召回回收（${recallOf(prefill.recallId)?.recallNo || ''}）` : '',
    lines: [{ batchId: null, qty: null }]
  })
  returnable.value = []
  if (c.customerId) loadReturnable()
}

const returnableReq = latestOnly()
// 可退批次到手之前不能提交：批次还是空的，点了只会提示“请至少填一行”，响应回来又自动填上，看不出刚才为什么没成
const returnableLoading = ref(false)

async function loadReturnable() {
  const current = returnableReq()
  c.lines.forEach((l) => { l.batchId = null })
  returnableLoading.value = !!c.customerId
  try {
    const rows = c.customerId ? await http.get('/sales-returns/returnable', { params: { customerId: c.customerId } }) : []
    if (!current()) return
    returnable.value = rows
    onRecallChange()
  } finally {
    if (current()) returnableLoading.value = false
  }
}

function onRecallChange() {
  const r = recallOf(c.recallId)
  if (r && returnableOptions.value.length === 1) c.lines[0].batchId = r.batchId
}

async function submitCreate() {
  const lines = c.lines.filter((l) => l.batchId && l.qty > 0)
  if (!lines.length) return ElMessage.warning('请至少填一行批次和数量')
  c.saving = true
  try {
    const r = await http.post('/sales-returns', { customerId: c.customerId, warehouseId: c.warehouseId, recallId: c.recallId, reason: c.reason, lines })
    ElMessage.success(`退货单 ${r.returnNo} 已入隔离区，等待质量处置`)
    c.visible = false
    load()
  } finally {
    c.saving = false
  }
}

// ---------- 处置 ----------
const p = reactive({ visible: false, saving: false, ret: null, line: null, disposition: 'SCRAP', targetId: null, note: '', password: '' })
const restockAllowed = computed(() => p.line && p.line.batchStatusLabel === '已放行' && !p.ret.recallId)

async function openDispose(ret, line) {
  await rd.ready()
  Object.assign(p, { visible: true, saving: false, ret, line, note: '', password: '', targetId: rd.ownWarehouses.value[0]?.id || null })
  p.disposition = restockAllowed.value ? 'RESTOCK' : 'SCRAP'
}

async function submitDispose() {
  p.saving = true
  try {
    await http.post(`/sales-returns/lines/${p.line.id}/dispose`, {
      disposition: p.disposition, targetWarehouseId: p.disposition === 'RESTOCK' ? p.targetId : null, note: p.note, password: p.password
    })
    ElMessage.success(p.disposition === 'RESTOCK' ? '已转可售' : '已报废出库')
    p.visible = false
    load()
  } finally {
    p.saving = false
  }
}

onMounted(async () => {
  await Promise.all([load(), rd.load()])
  // 从召回页“登记回收”跳转过来时，自动打开并带上客户和召回单
  const { customerId, recallId } = route.query
  if (customerId && canCreate.value) {
    openCreate({ customerId: Number(customerId), recallId: recallId ? Number(recallId) : null })
    router.replace({ query: {} })
  }
})
</script>

<style scoped>
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.kpi-card { padding: 14px 16px; border-radius: 14px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; }
.kpi-card.warn { border-color: var(--el-color-danger-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
.ana-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(360px, 1fr)); gap: 14px; }
.rl { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; padding: 3px 0; }
</style>
