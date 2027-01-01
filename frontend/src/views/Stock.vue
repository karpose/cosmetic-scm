<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>库存</h2>
        <p>按批次、仓库查看结存。剩余效期低于 50% 标黄、低于 1/3 标红；出库分配时还会按客户的效期接收标准过滤。点击批号可查看追溯和库存流水。</p>
      </div>
      <div class="toolbar">
        <ExportButton report="expiry-risk" label="导出效期风险" />
        <ExportButton report="stock-summary" label="导出汇总" />
        <ExportButton report="stock-txns" label="导出流水" />
        <ExportButton report="stock" />
      </div>
    </div>

    <div v-if="risk" class="kpi-grid">
      <div class="kpi-card clickable" :class="{ warn: risk.expiredCount > 0, active: riskFilter === 'EXPIRED' }" @click="toggleRisk('EXPIRED')">
        <div class="muted small">已过期批次</div>
        <div class="kpi-val mono">{{ risk.expiredCount }} <span v-if="risk.expiredUnfrozenCount > 0" class="muted small">（未隔离 {{ risk.expiredUnfrozenCount }}）</span></div>
        <div v-if="risk.canSeeValue" class="muted small mono">货值 ¥{{ fmtAmt(risk.expiredValue) }}</div>
      </div>
      <div class="kpi-card clickable" :class="{ warn: risk.criticalCount > 0, active: riskFilter === 'CRITICAL' }" @click="toggleRisk('CRITICAL')">
        <div class="muted small">高危临期（剩余 &lt; 1/3）</div>
        <div class="kpi-val mono">{{ risk.criticalCount }}</div>
        <div v-if="risk.canSeeValue" class="muted small mono">货值 ¥{{ fmtAmt(risk.criticalValue) }}</div>
      </div>
      <div class="kpi-card clickable" :class="{ active: riskFilter === 'NEAR' }" @click="toggleRisk('NEAR')">
        <div class="muted small">临期预警（1/3 ~ 50%）</div>
        <div class="kpi-val mono">{{ risk.nearCount }}</div>
        <div v-if="risk.canSeeValue" class="muted small mono">货值 ¥{{ fmtAmt(risk.nearValue) }}</div>
      </div>
      <div class="kpi-card clickable" :class="{ active: riskFilter === 'DUE_90D' }" @click="toggleRisk('DUE_90D')">
        <div class="muted small">90 天内到期</div>
        <div class="kpi-val mono">{{ risk.due90dCount }}</div>
        <div v-if="risk.canSeeValue" class="muted small mono">货值 ¥{{ fmtAmt(risk.due90dValue) }}</div>
      </div>
    </div>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="toolbar">
          <el-select aria-label="按类型筛选" id="st-type" v-model="f.type" placeholder="全部类型" clearable style="width:120px" @change="load">
            <el-option value="FG" label="成品" /><el-option value="SF" label="半成品" /><el-option value="RM" label="原料" /><el-option value="PK" label="包材" />
          </el-select>
          <el-select aria-label="按仓库筛选" id="st-wh" v-model="f.warehouseId" placeholder="全部仓库" clearable style="width:160px" @change="load">
            <el-option v-for="w in warehouses" :key="w.id" :value="w.id" :label="w.kind === 'RETURN' ? `${w.name}（待处置退货）` : w.name" />
          </el-select>
          <el-select aria-label="按效期风险筛选" v-model="riskFilter" placeholder="全部效期状态" clearable style="width:150px">
            <el-option value="EXPIRED" label="已过期" />
            <el-option value="CRITICAL" label="高危 (<1/3)" />
            <el-option value="NEAR" label="临期 (1/3~50%)" />
            <el-option value="DUE_90D" label="90 天内到期" />
          </el-select>
          <el-input id="st-q" v-model="f.q" placeholder="搜索物料或批号" clearable style="width:220px" @change="load" />
          <el-checkbox id="st-zero" v-model="f.includeZero" @change="load">显示已用完批次</el-checkbox>
          <el-button size="small" :disabled="!picked.length" @click="printLabels">打印标签（{{ picked.length }}）</el-button>
          <el-button v-if="canFreeze" size="small" type="danger" plain :disabled="!picked.length" @click="openFreeze">批量冻结（{{ picked.length }}）</el-button>
        </div>
      </template>
      <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
      <el-table v-else :data="t.paged.value" v-loading="loading" empty-text="没有符合条件的库存" @selection-change="(s) => (picked = s)">
        <el-table-column type="selection" width="40" />
        <el-table-column label="物料" min-width="180"><template #default="{ row }">{{ row.itemName }} <span class="muted small mono">{{ row.itemCode }}</span></template></el-table-column>
        <el-table-column label="类型" width="70"><template #default="{ row }">{{ ITEM_TYPE[row.itemType] }}</template></el-table-column>
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column prop="warehouseName" label="仓库" width="120" />
        <el-table-column label="贮存区 / 货位" min-width="140">
          <template #default="{ row }">
            <div v-if="row.storageAreaName || row.binCode" class="small">
              <span>{{ row.storageAreaName || '—' }}</span>
              <span v-if="row.binCode" class="mono muted"> · {{ row.binCode }}</span>
            </div>
            <span v-else class="muted small">未指派</span>
            <el-button v-if="canLocate" size="small" text type="primary" @click="openLocate(row)">货位</el-button>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="130" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qty) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column label="状态" width="110"><template #default="{ row }"><StatusTag :status="row.status" :label="row.statusLabel" /></template></el-table-column>
        <el-table-column label="有效期至" width="110"><template #default="{ row }"><span class="mono">{{ fmtDate(row.expDate) }}</span></template></el-table-column>
        <el-table-column label="剩余效期" width="130"><template #default="{ row }"><ShelfBar :ratio="row.shelfRatio" /></template></el-table-column>
        <el-table-column label="效期处置建议" min-width="170">
          <template #default="{ row }">
            <template v-if="riskRowOf(row)">
              <div class="small">{{ riskRowOf(row).recommendedAction }}</div>
              <router-link :to="riskRowOf(row).actionRoute" class="small">去处置 →</router-link>
            </template>
            <span v-else class="muted small">正常</span>
          </template>
        </el-table-column>
      </el-table>
      <ListCapHint :count="rows.length" :cap="5000" />
      <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />
    </el-card>

    <el-dialog v-model="fz.visible" title="批量冻结所选批次" width="460px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">将冻结 {{ fz.batchNos.length }} 个批次（已冻结或已判不合格的将自动跳过）：<span class="mono">{{ fz.batchNos.join('、') }}</span></p>
        <el-form-item label="冻结原因（必填）"><el-input v-model="fz.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：批次已过有效期，隔离待报废" /></el-form-item>
        <el-form-item label="签批密码（本人登录密码）"><el-input v-model="fz.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="fz.visible = false">取消</el-button>
        <el-button type="danger" :loading="fz.saving" @click="submitFreeze">签批冻结</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="loc.visible" title="指派贮存区域与货位" width="460px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">{{ loc.row?.itemName }} · <span class="mono">{{ loc.row?.batchNo }}</span>（{{ loc.row?.warehouseName }}）。指派贮存区后，该区温湿度超限时将精准定位到本批次。</p>
        <el-form-item label="贮存区域（选填）">
          <el-select v-model="loc.storageAreaId" clearable filterable placeholder="选择该仓库下的贮存区" style="width:100%">
            <el-option v-for="a in areaOptions" :key="a.id" :value="a.id" :label="`${a.name}（${a.code}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="货位编码（选填）">
          <el-input v-model="loc.binCode" maxlength="40" placeholder="如：A-02-03" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="loc.visible = false">取消</el-button>
        <el-button type="primary" :loading="loc.saving" @click="submitLocate">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import http from '../api'
import BatchNo from '../components/BatchNo.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import ShelfBar from '../components/ShelfBar.vue'
import StatusTag from '../components/StatusTag.vue'
import ExportButton from '../components/ExportButton.vue'
import ListCapHint from '../components/ListCapHint.vue'
import { useAuth } from '../stores/auth'
import { ITEM_TYPE, fmtDate, fmtQty } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { usePaged } from '../utils/table'

const auth = useAuth()
const canFreeze = computed(() => auth.hasAny('QA', 'QSO'))
const canLocate = computed(() => auth.hasAny('ADMIN', 'WAREHOUSE', 'QA', 'QSO'))
const f = reactive({ type: '', warehouseId: null, q: '', includeZero: false })
const rows = ref([])
const risk = ref(null)
const riskFilter = ref('')
const warehouses = ref([])
const areas = ref([])
const loading = ref(false)
const error = ref('')
const riskRowMap = computed(() => {
  const m = new Map()
  for (const r of risk.value?.riskRows || []) m.set(`${r.batchNo}|${r.warehouseName}`, r)
  return m
})
const riskRowOf = (row) => riskRowMap.value.get(`${row.batchNo}|${row.warehouseName}`) || null
const t = usePaged(rows, {
  pageSize: 50,
  extra: (r) => !riskFilter.value || riskRowOf(r)?.riskLevel === riskFilter.value
})
const router = useRouter()
const picked = ref([])
// 同一批次在多个仓库时只打一次
const printLabels = () => router.push({ path: '/labels', query: { batches: [...new Set(picked.value.map((r) => r.batchNo))].join(',') } })
const fz = reactive({ visible: false, saving: false, batchNos: [], reason: '', password: '' })
function openFreeze() {
  const nos = [...new Set(picked.value.map((r) => r.batchNo))]
  if (!nos.length) return
  Object.assign(fz, { visible: true, saving: false, batchNos: nos, reason: riskFilter.value === 'EXPIRED' ? '批次已过有效期，隔离待报废' : '', password: '' })
}
async function submitFreeze() {
  if (!fz.reason.trim() || !fz.password) return ElMessage.warning('请填写冻结原因和签批密码')
  fz.saving = true
  try {
    const res = await http.post('/quality/freeze', { batchNos: fz.batchNos, reason: fz.reason, password: fz.password })
    ElMessage.success(`已冻结 ${res.frozen.length} 个批次`)
    fz.visible = false
    await Promise.all([load(), loadRisk()])
  } finally {
    fz.saving = false
  }
}
const loc = reactive({ visible: false, saving: false, row: null, storageAreaId: null, binCode: '' })
const areaOptions = computed(() => areas.value.filter((a) => a.active && (!a.warehouseId || a.warehouseId === loc.row?.warehouseId)))
function openLocate(row) {
  Object.assign(loc, { visible: true, saving: false, row, storageAreaId: row.storageAreaId || null, binCode: row.binCode || '' })
}
async function submitLocate() {
  loc.saving = true
  try {
    await http.put(`/stock/${loc.row.stockId}/location`, { storageAreaId: loc.storageAreaId, binCode: loc.binCode })
    ElMessage.success('已更新货位')
    loc.visible = false
    load()
  } finally {
    loc.saving = false
  }
}
const toggleRisk = (level) => { riskFilter.value = riskFilter.value === level ? '' : level }
const fmtAmt = (v) => (v == null ? '0.00' : Number(v).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }))

const listReq = latestOnly()

async function loadRisk() {
  risk.value = await http.get('/analytics/expiry-risk', { silent: true }).catch(() => risk.value)
}

async function load() {
  const current = listReq()
  loading.value = true
  error.value = ''
  try {
    const params = { includeZero: f.includeZero }
    if (f.type) params.type = f.type
    if (f.warehouseId) params.warehouseId = f.warehouseId
    if (f.q) params.q = f.q
    const res = await http.get('/stock', { params })
    if (current()) rows.value = res
  } catch (e) {
    if (current()) error.value = e.message
  } finally {
    if (current()) loading.value = false
  }
}

onMounted(async () => {
  const [whs, ars] = await Promise.all([
    http.get('/warehouses'),
    http.get('/storage-env/areas', { silent: true }).catch(() => [])
  ])
  warehouses.value = whs
  areas.value = ars
  load()
  loadRisk()
})
</script>

<style scoped>
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.kpi-card { padding: 14px 16px; border-radius: 14px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; transition: border-color .15s; }
.kpi-card.clickable { cursor: pointer; }
.kpi-card.warn { border-color: var(--el-color-danger-light-5); }
.kpi-card.active { border-color: var(--el-color-primary); box-shadow: 0 0 0 1px var(--el-color-primary-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
</style>
