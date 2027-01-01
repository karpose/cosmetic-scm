<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else class="pane">
    <el-card shadow="never">
      <p class="muted small intro">
        定期检查各仓库在库的成品，变质的、超过使用期限的要及时处理，对应检查要点委托生产版序号 20（GMP 第五十九条）。
        法规没有写多久一次，现在按每 {{ data?.intervalMonths ?? '—' }} 个月提醒，周期由质量部确认。异常的批次自动生成重大偏差，系统不自动冻结，要不要冻结、报废或召回由质量部决定。
      </p>
      <el-table :data="data?.warehouses || []" row-key="warehouseId" v-loading="loader.loading.value" empty-text="仓库里没有成品" scrollbar-tabindex="0">
        <el-table-column label="仓库" min-width="150"><template #default="{ row }">{{ row.warehouseName }}<div class="muted small">{{ row.kindLabel }} · {{ row.batchCount }} 批在库</div></template></el-table-column>
        <el-table-column label="上次检查" min-width="110"><template #default="{ row }">{{ row.lastChecked || '还没有检查' }}</template></el-table-column>
        <el-table-column label="下次检查" min-width="130"><template #default="{ row }"><span class="mono">{{ row.nextDue }}</span> <el-tag v-if="row.due" type="warning" size="small" disable-transitions>要检查</el-tag></template></el-table-column>
        <el-table-column v-if="canRecord" label="" width="120"><template #default="{ row }"><el-button size="small" text type="primary" @click="openCheck(row)">登记检查</el-button></template></el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header><div class="head"><b>检查记录</b><ExportButton report="stock-checks" label="导出最近一年" /></div></template>
      <el-table :data="pg.paged.value" row-key="id" empty-text="还没有检查记录" scrollbar-tabindex="0">
        <el-table-column label="检查" min-width="170"><template #default="{ row }"><span class="mono">{{ row.checkNo }}</span> <el-tag v-if="row.scopeLabel" size="small" type="info" disable-transitions>{{ row.scopeLabel }}</el-tag><div class="muted small">{{ row.warehouseName }} · {{ row.checkedOn }}</div></template></el-table-column>
        <el-table-column label="结果" min-width="180">
          <template #default="{ row }">
            <el-tag v-if="row.voided" type="info" size="small" disable-transitions>已作废</el-tag>
            <el-tag v-else :type="row.abnormal || row.expired ? 'danger' : 'success'" size="small" disable-transitions>{{ row.abnormal || row.expired ? '有异常或过期' : '都正常' }}</el-tag>
            <div class="muted small">{{ row.batchCount }} 批<template v-if="row.abnormal">，异常 {{ row.abnormal }}</template><template v-if="row.expired">，过期 {{ row.expired }}</template><template v-if="row.deviationNos.length"> · 偏差 {{ row.deviationNos.join('、') }}</template></div>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="登记人" width="110" prop="createdBy" />
        <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text @click="openDetail(row)">详情</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pg.page.value" v-model:size="pg.size.value" :total="pg.total.value" />
      <ListCapHint :count="data?.checks.length || 0" :cap="200" />
    </el-card>

    <el-dialog v-model="ck.visible" :title="`登记在库检查：${ck.warehouseName}`" width="820px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-row">
          <el-form-item label="检查范围">
            <el-radio-group v-model="ck.scope" @change="loadBatches">
              <el-radio-button value="FG">仅成品</el-radio-button>
              <el-radio-button value="MATERIAL">原包材与半成品</el-radio-button>
              <el-radio-button value="ALL">全品类</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="检查日期"><el-date-picker id="sc-date" v-model="ck.checkedOn" value-format="YYYY-MM-DD" :disabled-date="(d) => d > endOfToday || d < earliest" style="width:100%" /></el-form-item>
          <el-form-item label="检查了哪些方面（选填）"><el-input id="sc-note" v-model="ck.note" maxlength="300" placeholder="如：外观、包装密封、标签、堆放和离墙离地" /></el-form-item>
        </div>
      </el-form>
      <p class="muted small">默认都正常，只要勾出异常的批次。过期的由系统判定，要写处理安排。</p>
      <el-table :data="ck.rows" row-key="batchId" v-loading="ck.loading" max-height="420" empty-text="这个仓库没有成品" scrollbar-tabindex="0">
        <el-table-column label="批次" min-width="180">
          <template #default="{ row }">{{ row.itemName }}<div class="muted small"><span class="mono">{{ row.batchNo }}</span> · {{ fmtQty(row.qty) }} {{ row.unit }} · {{ row.statusLabel }}</div><div class="small" :class="{ late: isExpired(row) }">有效期至 {{ row.expDate || '—' }}</div></template>
        </el-table-column>
        <el-table-column label="结果和说明" min-width="230">
          <template #default="{ row }">
            <el-tag v-if="isExpired(row)" type="danger" size="small" disable-transitions>超过使用期限</el-tag>
            <el-checkbox v-else v-model="row.abnormal" :aria-label="`${row.batchNo} 异常`">异常</el-checkbox>
            <el-input v-if="row.abnormal || isExpired(row)" v-model="row.note" :aria-label="`${row.batchNo} 情况和处理安排`" maxlength="300" :placeholder="isExpired(row) ? '处理安排，如：已隔离，申请报废' : '异常情况和处理安排，如：瓶口渗漏，已隔离'" />
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="ck.visible = false">取消</el-button>
        <el-button type="primary" :loading="ck.saving" :disabled="ck.loading || !ck.rows.length || !ck.checkedOn" @click="saveCheck">登记 {{ ck.rows.length }} 批的检查</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="`在库检查 ${dt.row?.checkNo || ''}`" width="760px">
      <template v-if="dt.row">
        <p>{{ dt.row.warehouseName }}，{{ dt.row.checkedOn }} 检查，{{ dt.row.createdBy }} 于 {{ fmtTime(dt.row.createdAt) }} 登记<template v-if="dt.row.note">。{{ dt.row.note }}</template></p>
        <p v-if="dt.row.voided"><b>已作废：</b>{{ dt.row.voidedBy }} {{ fmtTime(dt.row.voidedAt) }}，{{ dt.row.voidReason }}</p>
        <el-table :data="dt.row.lines || []" max-height="360" scrollbar-tabindex="0">
          <el-table-column label="批次" min-width="180"><template #default="{ row }">{{ row.itemName }}<div class="muted small"><span class="mono">{{ row.batchNo }}</span> · {{ fmtQty(row.qty) }} {{ row.unit }} · 有效期至 {{ row.expDate || '—' }}</div></template></el-table-column>
          <el-table-column label="结果" min-width="200"><template #default="{ row }"><el-tag :type="row.result === 'NORMAL' ? 'success' : 'danger'" size="small" disable-transitions>{{ row.resultLabel }}</el-tag><div v-if="row.note" class="small">{{ row.note }}</div><div v-if="row.deviationNo" class="muted small">偏差 {{ row.deviationNo }} {{ row.deviationStatusLabel }}</div></template></el-table-column>
        </el-table>
        <AttachmentList style="margin-top:14px" owner-type="STOCK_CHECK" :owner-id="dt.row.id" :can-upload="canRecord" title="检查现场照片 / 签字表" />
      </template>
      <template #footer>
        <el-button v-if="dt.row && canVoid && !dt.row.voided" type="danger" plain @click="invalidate">作废这次检查</el-button>
        <el-button @click="dt.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtQty, fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const auth = useAuth()
const canRecord = computed(() => auth.hasAny('ADMIN', 'WAREHOUSE', 'QA', 'QSO'))
const canVoid = computed(() => auth.hasAny('QA', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const earliest = new Date(`${daysFromToday(-7)}T00:00:00`)
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/stock-checks') })
const load = () => loader.run()
const pg = usePaged(computed(() => data.value?.checks))
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
defineExpose({ load })

const ck = reactive({ visible: false, loading: false, saving: false, warehouseId: null, warehouseName: '', scope: 'FG', checkedOn: '', note: '', rows: [] })
const isExpired = (r) => !!r.expDate && !!ck.checkedOn && ck.checkedOn > r.expDate
const batchesReq = latestOnly()
async function loadBatches() {
  const current = batchesReq()
  ck.loading = true
  ck.rows = []
  try {
    const rows = await http.get(`/stock-checks/warehouses/${ck.warehouseId}/batches`, { params: { scope: ck.scope } })
    if (current()) ck.rows = rows.map((r) => ({ ...r, abnormal: false, note: '' }))
  } finally {
    if (current()) ck.loading = false
  }
}
async function openCheck(w) {
  Object.assign(ck, { visible: true, loading: true, saving: false, warehouseId: w.warehouseId, warehouseName: w.warehouseName, scope: 'FG', checkedOn: today(), note: '', rows: [] })
  await loadBatches()
}
async function saveCheck() {
  if (ck.saving) return
  const blank = ck.rows.find((r) => (r.abnormal || isExpired(r)) && !r.note.trim())
  if (blank) return ElMessage.warning(`请写明 ${blank.batchNo} 的情况和处理安排`)
  ck.saving = true
  try {
    const r = await http.post('/stock-checks', { warehouseId: ck.warehouseId, checkedOn: ck.checkedOn, note: ck.note, scope: ck.scope,
      lines: ck.rows.map((x) => ({ batchId: x.batchId, abnormal: x.abnormal && !isExpired(x), note: x.abnormal || isExpired(x) ? x.note : null })) })
    ElMessage.success(r.deviationNos.length ? `已登记，异常批次生成偏差 ${r.deviationNos.join('、')}` : '已登记在库检查')
    ck.visible = false
    load()
  } finally {
    ck.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
async function openDetail(row) {
  dt.row = await http.get(`/stock-checks/${row.id}`)
  dt.visible = true
}
async function invalidate() {
  const answer = await ElMessageBox.prompt(`作废 ${dt.row.checkNo}。原内容保留，生成的偏差不自动关闭。`, '作废在库检查', {
    confirmButtonText: '作废检查', cancelButtonText: '不了', inputPlaceholder: '作废原因',
    inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写不超过 300 字的原因'
  }).catch(() => null)
  if (!answer) return
  dt.row = await http.post(`/stock-checks/${dt.row.id}/void`, { reason: answer.value })
  ElMessage.success('检查已作废')
  load()
}
</script>

<style scoped>
.pane { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.intro { margin: 0 0 10px; line-height: 1.7; }
.head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 200px; }
.late { color: var(--el-color-danger); }
</style>
