<template>
  <el-card shadow="never" body-style="padding:12px">
    <div class="bar">
      <div class="left">
        <span class="small muted">计划年份</span>
        <el-input-number v-model="year" :min="2020" :max="2040" size="small" style="width:110px" @change="load" />
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      </div>
      <el-button v-if="canEdit" size="small" type="primary" @click="openCreate">新增年度监督计划</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" empty-text="本年度暂无监督计划" scrollbar-tabindex="0" style="margin-top:8px">
      <el-table-column label="计划月份" width="100">
        <template #default="{ row }">{{ row.planYear }}年{{ row.plannedMonth }}月</template>
      </el-table-column>
      <el-table-column label="受托生产企业" min-width="150" prop="factoryName" />
      <el-table-column label="监督方式" width="120" prop="methodLabel" />
      <el-table-column label="风险等级" width="100">
        <template #default="{ row }">
          <el-tag :type="row.riskLevel === 'HIGH' ? 'danger' : row.riskLevel === 'LOW' ? 'info' : 'warning'" size="small" disable-transitions>
            {{ row.riskLevel === 'HIGH' ? '高风险' : row.riskLevel === 'LOW' ? '低风险' : '常规' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="row.status === 'DONE' ? 'success' : row.status === 'CANCELLED' ? 'info' : 'warning'" size="small" disable-transitions>{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="关联监督记录" width="160">
        <template #default="{ row }"><span class="mono">{{ row.supervisionNo || '—' }}</span></template>
      </el-table-column>
      <el-table-column label="备注" min-width="160" prop="note" show-overflow-tooltip />
      <el-table-column v-if="canEdit" label="操作" width="150" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status === 'PLANNED'">
            <el-button size="small" text type="primary" @click="openLink(row)">关联记录</el-button>
            <el-button size="small" text type="danger" @click="cancelPlan(row)">取消</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dlg.visible" title="新增年度监督计划" width="480px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="row">
          <el-form-item label="年份"><el-input-number v-model="dlg.planYear" :min="2020" :max="2040" style="width:100%" /></el-form-item>
          <el-form-item label="计划月份"><el-input-number v-model="dlg.plannedMonth" :min="1" :max="12" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="受托生产企业">
          <el-select v-model="dlg.factoryId" filterable placeholder="选择受托生产企业" style="width:100%">
            <el-option v-for="p in rd.oems.value" :key="p.id" :value="p.id" :label="p.name" />
          </el-select>
        </el-form-item>
        <div class="row">
          <el-form-item label="监督方式">
            <el-select v-model="dlg.method" style="width:100%">
              <el-option value="ON_SITE" label="驻厂监督" />
              <el-option value="INSPECTION" label="现场检查" />
              <el-option value="RECORD_REVIEW" label="调阅记录" />
              <el-option value="REMOTE" label="远程视频" />
            </el-select>
          </el-form-item>
          <el-form-item label="风险等级">
            <el-select v-model="dlg.riskLevel" style="width:100%">
              <el-option value="HIGH" label="高风险（加密频次）" />
              <el-option value="NORMAL" label="常规" />
              <el-option value="LOW" label="低风险" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="计划说明（选填）"><el-input v-model="dlg.note" maxlength="500" placeholder="如：重点核查洁净区与包材赋码记录" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="dlg.saving" @click="savePlan">保存计划</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="linkDlg.visible" title="关联监督执行记录" width="460px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="选择该受托厂的监督记录">
          <el-select v-model="linkDlg.supervisionId" filterable placeholder="选择监督记录" style="width:100%">
            <el-option v-for="r in matchingRecords" :key="r.id" :value="r.id" :label="`${r.supervisionNo}（${r.supervisedOn} ${r.methodLabel}）`" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="linkDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="linkDlg.saving" @click="submitLink">确认关联完成</el-button>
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

const props = defineProps({ records: { type: Array, default: () => [] } })
const auth = useAuth()
const rd = useRefData()
const canEdit = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'QA', 'QSO'))

const year = ref(new Date().getFullYear())
const rows = ref([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    rows.value = await http.get('/oem-supervision/plans', { params: { year: year.value } })
  } finally {
    loading.value = false
  }
}
onMounted(() => { load(); rd.ready() })

const dlg = reactive({ visible: false, saving: false, planYear: new Date().getFullYear(), plannedMonth: new Date().getMonth() + 1, factoryId: null, method: 'INSPECTION', riskLevel: 'NORMAL', note: '' })
async function openCreate() {
  await rd.ready()
  Object.assign(dlg, { visible: true, saving: false, planYear: year.value, plannedMonth: new Date().getMonth() + 1, factoryId: rd.oems.value[0]?.id || null, method: 'INSPECTION', riskLevel: 'NORMAL', note: '' })
}
async function savePlan() {
  if (!dlg.factoryId) return ElMessage.warning('请选择受托生产企业')
  dlg.saving = true
  try {
    await http.post('/oem-supervision/plans', { planYear: dlg.planYear, factoryId: dlg.factoryId, plannedMonth: dlg.plannedMonth, method: dlg.method, riskLevel: dlg.riskLevel, note: dlg.note })
    ElMessage.success('年度监督计划已保存')
    dlg.visible = false
    year.value = dlg.planYear
    load()
  } finally {
    dlg.saving = false
  }
}

const linkDlg = reactive({ visible: false, saving: false, plan: null, supervisionId: null })
const matchingRecords = computed(() => !linkDlg.plan ? [] : props.records.filter((r) => r.factoryId === linkDlg.plan.factoryId && r.status !== 'CANCELLED'))
function openLink(plan) {
  Object.assign(linkDlg, { visible: true, saving: false, plan, supervisionId: null })
}
async function submitLink() {
  if (!linkDlg.supervisionId) return ElMessage.warning('请选择监督记录')
  linkDlg.saving = true
  try {
    await http.post(`/oem-supervision/plans/${linkDlg.plan.id}/link`, { supervisionId: linkDlg.supervisionId })
    ElMessage.success('监督计划已关联完成')
    linkDlg.visible = false
    load()
  } finally {
    linkDlg.saving = false
  }
}
async function cancelPlan(plan) {
  try {
    await ElMessageBox.confirm(`确认取消 ${plan.planYear}年${plan.plannedMonth}月对 ${plan.factoryName} 的监督计划？`, '取消计划', { type: 'warning' })
  } catch { return }
  await http.post(`/oem-supervision/plans/${plan.id}/cancel`)
  ElMessage.success('计划已取消')
  load()
}
</script>

<style scoped>
.bar { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.left { display: flex; align-items: center; gap: 8px; }
.row { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
</style>
