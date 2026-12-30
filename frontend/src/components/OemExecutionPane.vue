<template>
  <el-card shadow="never" body-style="padding:12px">
    <div class="bar">
      <el-radio-group v-model="sub" size="small">
        <el-radio-button value="fa">产前首件审核（{{ pendingFa }}）</el-radio-button>
        <el-radio-button value="ship">委外发运签收（{{ inTransitShip }}）</el-radio-button>
        <el-radio-button value="disp">余料处理申请（{{ pendingDisp }}）</el-radio-button>
        <el-radio-button value="perf">绩效快照与通报（{{ perfRows.length }}）</el-radio-button>
      </el-radio-group>
      <div>
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="sub === 'perf' && canPerf" size="small" type="primary" @click="openPerfDlg">归档绩效快照</el-button>
      </div>
    </div>

    <!-- 1. 产前首件审核 -->
    <el-table v-if="sub === 'fa'" :data="faRows" v-loading="loading" empty-text="暂无委外首件确认记录" style="margin-top:10px" scrollbar-tabindex="0">
      <el-table-column label="单号" width="145"><template #default="{ row }"><span class="mono">{{ row.checkNo }}</span><div class="muted small">{{ fmtTime(row.submittedAt) }}</div></template></el-table-column>
      <el-table-column label="委托单 / 成品" min-width="190"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span> · {{ row.factoryName }}<div class="muted small">{{ row.fgCode }} {{ row.fgName }}</div></template></el-table-column>
      <el-table-column label="抽检数" width="85" prop="sampleQty" />
      <el-table-column label="首件五项核对" min-width="210">
        <template #default="{ row }">
          <el-tag size="small" :type="row.packagingOk ? 'success' : 'danger'" style="margin-right:4px">包材</el-tag>
          <el-tag size="small" :type="row.codingOk ? 'success' : 'danger'" style="margin-right:4px">打码</el-tag>
          <el-tag size="small" :type="row.netContentOk ? 'success' : 'danger'" style="margin-right:4px">净含量</el-tag>
          <el-tag size="small" :type="row.sealingOk ? 'success' : 'danger'" style="margin-right:4px">封口</el-tag>
          <el-tag size="small" :type="row.appearanceOk ? 'success' : 'danger'">外观</el-tag>
          <div v-if="row.note" class="muted small">{{ row.note }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="95">
        <template #default="{ row }">
          <el-tag :type="row.status === 'APPROVED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'warning'" size="small">{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING' && canFaReview">
            <el-button size="small" text type="success" @click="reviewFa(row, true)">放行</el-button>
            <el-button size="small" text type="danger" @click="reviewFa(row, false)">驳回</el-button>
          </template>
          <span v-else class="muted small">{{ row.reviewedBy || '—' }}</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 2. 委外发运签收 -->
    <el-table v-if="sub === 'ship'" :data="shipRows" v-loading="loading" empty-text="暂无委外成品发运通知单" style="margin-top:10px" scrollbar-tabindex="0">
      <el-table-column label="发运单" width="145"><template #default="{ row }"><span class="mono">{{ row.shipNo }}</span><div class="muted small">{{ row.shipDate }}</div></template></el-table-column>
      <el-table-column label="委托单 / 受托厂" min-width="190"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span> · {{ row.factoryName }}<div class="muted small">{{ row.fgName }} <span v-if="row.extBatchNo">（厂批 {{ row.extBatchNo }}）</span></div></template></el-table-column>
      <el-table-column label="数量 / 箱托" width="140"><template #default="{ row }">{{ row.shipQty }}<div class="muted small">{{ row.cartonCount ?? '—' }} 箱 / {{ row.palletCount ?? '—' }} 托</div></template></el-table-column>
      <el-table-column label="物流与温控" min-width="190"><template #default="{ row }">{{ row.carrier }} <span class="mono">{{ row.trackingNo }}</span><div class="muted small">{{ row.vehicleNo || '' }} {{ row.tempCondition || '' }}</div></template></el-table-column>
      <el-table-column label="状态" width="95">
        <template #default="{ row }">
          <el-tag :type="row.status === 'RECEIVED' ? 'success' : 'warning'" size="small">{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="110" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status === 'IN_TRANSIT' && canReceive" size="small" text type="primary" @click="receiveShip(row)">签收</el-button>
          <span v-else class="muted small">{{ row.receivedBy || '—' }}</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 3. 余料退回/销毁申请 -->
    <el-table v-if="sub === 'disp'" :data="dispRows" v-loading="loading" empty-text="暂无受托厂余料处理申请" style="margin-top:10px" scrollbar-tabindex="0">
      <el-table-column label="申请单" width="145"><template #default="{ row }"><span class="mono">{{ row.requestNo }}</span><div class="muted small">{{ fmtTime(row.requestedAt) }}</div></template></el-table-column>
      <el-table-column label="受托厂 / 寄存仓" min-width="160"><template #default="{ row }">{{ row.factoryName }}<div class="muted small">{{ row.warehouseName }}</div></template></el-table-column>
      <el-table-column label="类型" width="95"><template #default="{ row }"><el-tag :type="row.kind === 'DESTROY' ? 'danger' : 'primary'" size="small">{{ row.kindLabel }}</el-tag></template></el-table-column>
      <el-table-column label="物料批次与数量" min-width="190"><template #default="{ row }"><span class="mono">{{ row.batchNo }}</span> · {{ row.itemName }}<div class="muted small">数量：{{ row.qty }} {{ row.unit }}</div></template></el-table-column>
      <el-table-column label="原因" min-width="170" prop="reason" show-overflow-tooltip />
      <el-table-column label="状态" width="90"><template #default="{ row }"><el-tag :type="row.status === 'APPROVED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'warning'" size="small">{{ row.statusLabel }}</el-tag></template></el-table-column>
      <el-table-column label="操作" width="130" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING' && canReviewDisp">
            <el-button size="small" text type="success" @click="reviewDisp(row, true)">批准</el-button>
            <el-button size="small" text type="danger" @click="reviewDisp(row, false)">驳回</el-button>
          </template>
          <span v-else class="muted small">{{ row.reviewedBy || '—' }}</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 4. 绩效快照与通报 -->
    <el-table v-if="sub === 'perf'" :data="perfRows" v-loading="loading" empty-text="暂无受托厂绩效周期快照" style="margin-top:10px" scrollbar-tabindex="0">
      <el-table-column label="周期" width="120"><template #default="{ row }"><b>{{ row.periodLabel }}</b><div class="muted small">{{ row.periodFrom }}~{{ row.periodTo }}</div></template></el-table-column>
      <el-table-column label="受托生产企业" min-width="140" prop="factoryName" />
      <el-table-column label="关键指标" min-width="190"><template #default="{ row }">合格 {{ row.passRatePct }}% · 准交 {{ row.onTimeRatePct }}% · 超耗 {{ row.overuseRatePct }}%</template></el-table-column>
      <el-table-column label="评分/等级" width="105"><template #default="{ row }"><b>{{ row.score }}</b> 分 <el-tag size="small" :type="row.grade === 'A' ? 'success' : row.grade === 'B' ? 'primary' : 'warning'">{{ row.grade }}</el-tag></template></el-table-column>
      <el-table-column label="门户通报与确认" min-width="210">
        <template #default="{ row }">
          <template v-if="row.publishedToOem">
            <el-tag size="small" type="success">已通报</el-tag>
            <div v-if="row.oemAckNote" class="small" style="color:var(--el-color-success)">受托厂已确认：{{ row.oemAckNote }}</div>
            <div v-else class="muted small">等待受托厂门户确认</div>
          </template>
          <span v-else class="muted small">未通报受托厂</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="120" fixed="right">
        <template #default="{ row }">
          <el-button v-if="!row.publishedToOem && canPerf" size="small" text type="primary" @click="publishPerf(row)">发布通报</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="perfDlg.visible" title="归档受托厂绩效快照" width="520px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="grid2">
          <el-form-item label="受托生产企业">
            <el-select v-model="perfDlg.factoryId" filterable style="width:100%">
              <el-option v-for="p in rd.oems.value" :key="p.id" :value="p.id" :label="p.name" />
            </el-select>
          </el-form-item>
          <el-form-item label="考核周期标识"><el-input v-model="perfDlg.periodLabel" placeholder="如：2026-Q4" maxlength="32" /></el-form-item>
        </div>
        <div class="grid2">
          <el-form-item label="开始日期"><el-date-picker v-model="perfDlg.periodFrom" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
          <el-form-item label="结束日期"><el-date-picker v-model="perfDlg.periodTo" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <div class="muted small" style="margin-bottom:8px">以下三项指标留空时，系统将按所选周期自动读取受托厂实时绩效台账（合格率、准交率、超耗率与综合评分）。</div>
        <div class="grid3">
          <el-form-item label="放行合格率(%)"><el-input-number v-model="perfDlg.passRatePct" :min="0" :max="100" :precision="1" placeholder="自动" style="width:100%" /></el-form-item>
          <el-form-item label="准时交付率(%)"><el-input-number v-model="perfDlg.onTimeRatePct" :min="0" :max="100" :precision="1" placeholder="自动" style="width:100%" /></el-form-item>
          <el-form-item label="超耗率(%)"><el-input-number v-model="perfDlg.overuseRatePct" :min="0" :max="100" :precision="1" placeholder="自动" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="改进要求（选填）"><el-input v-model="perfDlg.improvementNote" type="textarea" :rows="2" maxlength="1000" placeholder="发布给受托厂时的整改与改进建议" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="perfDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="perfDlg.saving" @click="savePerf">保存快照</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { useRefData } from '../utils/refdata'
import { fmtTime, today } from '../utils/format'

const auth = useAuth()
const rd = useRefData()
const canFaReview = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO'))
const canReceive = computed(() => auth.hasAny('ADMIN', 'WAREHOUSE', 'PRODUCTION', 'QA'))
const canReviewDisp = computed(() => auth.hasAny('ADMIN', 'WAREHOUSE', 'PRODUCTION', 'QA', 'QSO'))
const canPerf = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO', 'PRODUCTION'))

const sub = ref('fa')
const loading = ref(false)
const faRows = ref([])
const shipRows = ref([])
const dispRows = ref([])
const perfRows = ref([])

const pendingFa = computed(() => faRows.value.filter((x) => x.status === 'PENDING').length)
const inTransitShip = computed(() => shipRows.value.filter((x) => x.status === 'IN_TRANSIT').length)
const pendingDisp = computed(() => dispRows.value.filter((x) => x.status === 'PENDING').length)

async function load() {
  loading.value = true
  try {
    const [fa, sh, dp, pf] = await Promise.all([
      http.get('/oem-execution/first-articles'),
      http.get('/oem-execution/shipments'),
      http.get('/oem-execution/disposal-requests'),
      http.get('/oem-execution/perf-snapshots'),
    ])
    faRows.value = fa
    shipRows.value = sh
    dispRows.value = dp
    perfRows.value = pf
  } finally {
    loading.value = false
  }
}
onMounted(() => { load(); rd.ready() })

async function reviewFa(row, approved) {
  let note = ''
  if (!approved) {
    try {
      note = (await ElMessageBox.prompt('请填写首件不合格原因与整改要求', `驳回首件 ${row.checkNo}`, { inputValidator: (v) => !!v?.trim() || '请填写说明' })).value
    } catch { return }
  }
  await http.post(`/oem-execution/first-articles/${row.id}/review`, { approved, note })
  ElMessage.success(approved ? '首件已放行' : '首件已驳回')
  load()
}

async function receiveShip(row) {
  let note = ''
  try {
    note = (await ElMessageBox.prompt('可填写外箱完好情况、实收箱数或温控记录（选填）', `签收发运单 ${row.shipNo}`, { confirmButtonText: '确认签收', cancelButtonText: '取消' })).value || ''
  } catch { return }
  await http.post(`/oem-execution/shipments/${row.id}/receive`, { note })
  ElMessage.success(`发运单 ${row.shipNo} 已签收`)
  load()
}

async function reviewDisp(row, approved) {
  let note = ''
  if (!approved) {
    try {
      note = (await ElMessageBox.prompt('请填写驳回说明', `驳回申请 ${row.requestNo}`, { inputValidator: (v) => !!v?.trim() || '请填写说明' })).value
    } catch { return }
  }
  await http.post(`/oem-execution/disposal-requests/${row.id}/review`, { approved, note })
  ElMessage.success(approved ? '申请已批准' : '申请已驳回')
  load()
}

const perfDlg = reactive({ visible: false, saving: false, factoryId: null, periodLabel: '', periodFrom: '', periodTo: '', passRatePct: null, onTimeRatePct: null, overuseRatePct: null, improvementNote: '' })
async function openPerfDlg() {
  await rd.ready()
  const now = new Date()
  const q = Math.floor(now.getMonth() / 3) + 1
  Object.assign(perfDlg, { visible: true, saving: false, factoryId: rd.oems.value[0]?.id || null, periodLabel: `${now.getFullYear()}-Q${q}`, periodFrom: `${now.getFullYear()}-01-01`, periodTo: today(), passRatePct: null, onTimeRatePct: null, overuseRatePct: null, improvementNote: '' })
}
async function savePerf() {
  if (!perfDlg.factoryId || !perfDlg.periodLabel.trim()) return ElMessage.warning('请选择受托厂并填写考核周期')
  perfDlg.saving = true
  try {
    await http.post('/oem-execution/perf-snapshots', {
      factoryId: perfDlg.factoryId, periodLabel: perfDlg.periodLabel, periodFrom: perfDlg.periodFrom, periodTo: perfDlg.periodTo,
      passRatePct: perfDlg.passRatePct, onTimeRatePct: perfDlg.onTimeRatePct, overuseRatePct: perfDlg.overuseRatePct, improvementNote: perfDlg.improvementNote,
    })
    ElMessage.success('绩效快照已归档')
    perfDlg.visible = false
    load()
  } finally {
    perfDlg.saving = false
  }
}
async function publishPerf(row) {
  let improvementNote = row.improvementNote || ''
  try {
    improvementNote = (await ElMessageBox.prompt('发布后受托厂门户将收到绩效通报并须确认改进计划', `通报 ${row.factoryName}（${row.periodLabel}）`, { inputValue: improvementNote, confirmButtonText: '发布通报', cancelButtonText: '取消' })).value || ''
  } catch { return }
  await http.post(`/oem-execution/perf-snapshots/${row.id}/publish`, { improvementNote })
  ElMessage.success('已向受托厂门户发布绩效通报')
  load()
}
</script>

<style scoped>
.bar { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.grid3 { display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 12px; }
</style>
