<template>
  <el-card shadow="never" body-style="padding:12px 16px">
    <div class="bar">
      <div>
        <b>重大质量安全风险即时报告</b>
        <div class="small muted">依据《企业落实化妆品质量安全主体责任监督管理规定》，发现重大质量安全风险须立即向法定代表人报告并提出停止生产经营建议，待法定代表人（或被委托人）批示决策后，由质量安全负责人签批关闭。</div>
      </div>
      <div>
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="canQa" size="small" type="danger" @click="openCreate">发起即时报告</el-button>
      </div>
    </div>

    <el-table :data="rows" v-loading="loading" size="small" empty-text="暂无重大质量安全风险报告">
      <el-table-column label="编号 / 上报时间" width="165">
        <template #default="{ row }">
          <span class="mono">{{ row.reportNo }}</span>
          <div class="small muted">{{ fmtTime(row.reportedAt) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="风险概述与处置建议" min-width="260">
        <template #default="{ row }">
          <div>
            <b>{{ row.title }}</b>
            <el-tag v-if="row.batchNo" size="small" effect="plain" disable-transitions style="margin-left:4px">{{ row.batchNo }}</el-tag>
            <el-tag v-if="row.stopSuggested" size="small" type="danger" effect="plain" disable-transitions style="margin-left:4px">建议停产/停售</el-tag>
          </div>
          <div class="small muted">{{ row.riskSummary }}</div>
          <div v-if="row.suggestedAction" class="small">建议措施：{{ row.suggestedAction }}</div>
        </template>
      </el-table-column>
      <el-table-column label="法定代表人决策批示" min-width="210">
        <template #default="{ row }">
          <template v-if="row.decisionOpinion">
            <div class="small">{{ row.decisionOpinion }}</div>
            <div class="small muted">
              {{ row.decisionBy }}<span v-if="row.decisionTitle">（{{ row.decisionTitle }}）</span> · {{ fmtTime(row.decidedAt) }}
              <el-tag v-if="row.stopApproved" size="small" type="danger" disable-transitions style="margin-left:4px">已批准停产</el-tag>
            </div>
          </template>
          <span v-else class="small muted">待法定代表人决策</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 'CLOSED' ? 'success' : row.status === 'DECIDED' ? 'warning' : 'danger'" disable-transitions>{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="170" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status === 'REPORTED'" size="small" type="warning" plain @click="openDecide(row)">法定代表人批示</el-button>
          <el-button v-if="isQso && row.status === 'DECIDED'" size="small" type="success" plain @click="closeRisk(row)">签批关闭</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="cr.visible" title="发起重大质量安全风险即时报告" width="560px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <div class="row2">
          <el-form-item label="风险来源">
            <el-select v-model="cr.riskSource" style="width:100%">
              <el-option value="DEVIATION" label="严重/重大偏差" />
              <el-option value="COMPLAINT" label="重大客诉/不良反应" />
              <el-option value="RECALL" label="产品召回" />
              <el-option value="OOS" label="OOS 超标" />
              <el-option value="OTHER" label="其他风险" />
            </el-select>
          </el-form-item>
          <el-form-item label="来源单号（选填）"><el-input v-model="cr.sourceNo" maxlength="60" /></el-form-item>
        </div>
        <div class="row2">
          <el-form-item label="涉及批号（选填）"><el-input v-model="cr.batchNo" maxlength="40" /></el-form-item>
          <el-form-item label="停产/停售建议">
            <el-checkbox v-model="cr.stopSuggested">建议立即停止相关产品生产/销售</el-checkbox>
          </el-form-item>
        </div>
        <el-form-item label="风险标题"><el-input v-model="cr.title" maxlength="200" /></el-form-item>
        <el-form-item label="风险详情与危害评估"><el-input v-model="cr.riskSummary" type="textarea" :rows="3" maxlength="2000" /></el-form-item>
        <el-form-item label="建议采取的风险控制措施"><el-input v-model="cr.suggestedAction" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="danger" :loading="cr.saving" @click="submitCreate">提交报告</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dc.visible" :title="`法定代表人决策批示 · ${dc.row?.reportNo || ''}`" width="500px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="决策意见与处置指令"><el-input v-model="dc.opinion" type="textarea" :rows="3" maxlength="1000" /></el-form-item>
        <el-form-item><el-checkbox v-model="dc.stopApproved">批准立即停产/停售</el-checkbox></el-form-item>
        <el-form-item label="签批密码"><el-input v-model="dc.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dc.visible = false">取消</el-button>
        <el-button type="warning" :loading="dc.saving" @click="submitDecide">确认批示</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtTime } from '../utils/format'

const auth = useAuth()
const canQa = computed(() => auth.hasAny('QA', 'QSO'))
const isQso = computed(() => auth.hasAny('QSO'))

const rows = ref([])
const loading = ref(false)
async function load() {
  loading.value = true
  try { rows.value = await http.get('/qms/major-risks') } finally { loading.value = false }
}
onMounted(load)
defineExpose({ load })

const cr = reactive({ visible: false, saving: false, riskSource: 'DEVIATION', sourceNo: '', batchNo: '', title: '', riskSummary: '', suggestedAction: '', stopSuggested: true })
function openCreate() {
  Object.assign(cr, { visible: true, saving: false, riskSource: 'DEVIATION', sourceNo: '', batchNo: '', title: '', riskSummary: '', suggestedAction: '', stopSuggested: true })
}
async function submitCreate() {
  if (!cr.title.trim() || !cr.riskSummary.trim()) return ElMessage.warning('请填写风险标题与详情')
  cr.saving = true
  try {
    await http.post('/qms/major-risks', {
      riskSource: cr.riskSource, sourceNo: cr.sourceNo || null, batchNo: cr.batchNo || null,
      title: cr.title, riskSummary: cr.riskSummary, suggestedAction: cr.suggestedAction || null, stopSuggested: cr.stopSuggested
    })
    ElMessage.success('重大质量安全风险报告已提交')
    cr.visible = false
    load()
  } finally { cr.saving = false }
}

const dc = reactive({ visible: false, saving: false, row: null, opinion: '', stopApproved: false, password: '' })
function openDecide(row) {
  Object.assign(dc, { visible: true, saving: false, row, opinion: '', stopApproved: !!row.stopSuggested, password: '' })
}
async function submitDecide() {
  if (!dc.opinion.trim() || !dc.password) return ElMessage.warning('请填写决策意见与签批密码')
  dc.saving = true
  try {
    await http.post(`/qms/major-risks/${dc.row.id}/decide`, { opinion: dc.opinion, stopApproved: dc.stopApproved, password: dc.password })
    ElMessage.success('批示已记录')
    dc.visible = false
    load()
  } finally { dc.saving = false }
}

async function closeRisk(row) {
  const pwd = await ElMessageBox.prompt('请输入质量安全负责人签批密码以关闭风险报告', `签批关闭 · ${row.reportNo}`, {
    inputType: 'password', inputPattern: /\S/, inputErrorMessage: '请输入密码'
  }).catch(() => null)
  if (!pwd) return
  await http.post(`/qms/major-risks/${row.id}/close`, { password: pwd.value })
  ElMessage.success('重大风险报告已关闭')
  load()
}
</script>

<style scoped>
.bar { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; margin-bottom: 10px; }
.row2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
</style>
