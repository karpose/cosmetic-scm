<template>
  <el-card shadow="never" body-style="padding:12px 16px">
    <div class="bar">
      <div>
        <b>OOS（超标检验结果）调查闭环</b>
        <div class="small muted">检验不合格先做 Phase I 实验室排查；若确认实验室误差需审批复检方案，否则升级 Phase II 生产/物料扩大调查并自动生成偏差，最后由质量安全负责人签批关闭。</div>
      </div>
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" size="small" empty-text="暂无 OOS 调查记录">
      <el-table-column label="OOS 编号" width="145">
        <template #default="{ row }"><span class="mono">{{ row.oosNo }}</span><div class="small muted">{{ row.inspectionNo }}</div></template>
      </el-table-column>
      <el-table-column label="批次 / 产品" min-width="180">
        <template #default="{ row }"><div class="mono">{{ row.batchNo }}</div><div class="small muted">{{ row.itemName }}</div></template>
      </el-table-column>
      <el-table-column label="阶段 / 状态" width="180">
        <template #default="{ row }">
          <el-tag size="small" :type="row.phase === 'PHASE_II' ? 'danger' : 'warning'" disable-transitions>{{ row.phaseLabel }}</el-tag>
          <el-tag size="small" :type="row.status === 'CLOSED' ? 'success' : 'info'" disable-transitions style="margin-left:6px">{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="调查与复检" min-width="240">
        <template #default="{ row }">
          <div v-if="row.labRootCause" class="small"><b>Phase I：</b>{{ row.labErrorFound ? '存在实验室误差' : '排除实验室误差' }} · {{ row.labRootCause }}</div>
          <div v-if="row.retestPlan" class="small muted">复检方案：{{ row.retestPlan }}<span v-if="row.retestApprovedBy">（{{ row.retestApprovedBy }} 已批）</span></div>
          <div v-if="row.phase2Cause" class="small"><b>Phase II：</b>{{ row.phase2Cause }}</div>
          <div v-if="row.deviationNo" class="small muted">关联偏差：<span class="mono">{{ row.deviationNo }}</span></div>
          <div v-if="row.conclusion" class="small"><b>结论：</b>{{ row.conclusion }}（{{ row.closedBy }}）</div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="230" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status !== 'CLOSED'">
            <el-button v-if="canQa && row.labErrorFound == null" size="small" type="primary" plain @click="openP1(row)">Phase I</el-button>
            <el-button v-if="canQa && row.status === 'OPEN' && row.labErrorFound === true && row.retestPlan" size="small" @click="approveRetest(row)">批复检</el-button>
            <el-button v-if="canQa && (row.phase === 'PHASE_II' || row.labErrorFound === false)" size="small" type="warning" plain @click="openP2(row)">Phase II</el-button>
            <el-button v-if="isQso && row.labErrorFound != null" size="small" type="success" plain @click="openClose(row)">签批关闭</el-button>
          </template>
          <el-button size="small" text @click="$router.push({ path: '/coa-print', query: { batchId: row.batchId } })">COA</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="p1.visible" :title="`Phase I 实验室调查 · ${p1.row?.oosNo || ''}`" width="520px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="是否存在实验室误差">
          <el-radio-group v-model="p1.labErrorFound">
            <el-radio-button :value="true">是（存在实验室误差，拟复检）</el-radio-button>
            <el-radio-button :value="false">否（排除实验室误差，升级 Phase II）</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="实验室排查过程与原因">
          <el-input v-model="p1.labRootCause" type="textarea" :rows="3" maxlength="1000" />
        </el-form-item>
        <el-form-item v-if="p1.labErrorFound" label="复检方案（样品来源、次数、判定标准）">
          <el-input v-model="p1.retestPlan" type="textarea" :rows="3" maxlength="1000" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="p1.visible = false">取消</el-button>
        <el-button type="primary" :loading="p1.saving" @click="submitP1">提交 Phase I</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="p2.visible" :title="`Phase II 扩大调查 · ${p2.row?.oosNo || ''}`" width="520px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="生产/物料扩大调查原因（提交后自动关联重大偏差）">
          <el-input v-model="p2.phase2Cause" type="textarea" :rows="3" maxlength="1000" />
        </el-form-item>
        <el-form-item label="复检结果（选填）">
          <el-input v-model="p2.retestResult" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="p2.visible = false">取消</el-button>
        <el-button type="primary" :loading="p2.saving" @click="submitP2">提交 Phase II</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="cl.visible" :title="`签批关闭 OOS · ${cl.row?.oosNo || ''}`" width="480px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="最终判定结论">
          <el-input v-model="cl.conclusion" type="textarea" :rows="3" maxlength="1000" />
        </el-form-item>
        <el-form-item label="复检结果（选填）">
          <el-input v-model="cl.retestResult" maxlength="500" />
        </el-form-item>
        <el-form-item label="质量安全负责人签批密码">
          <el-input v-model="cl.password" type="password" show-password />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cl.visible = false">取消</el-button>
        <el-button type="primary" :loading="cl.saving" @click="submitClose">签批关闭</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'

const auth = useAuth()
const canQa = computed(() => auth.hasAny('QA', 'QSO'))
const isQso = computed(() => auth.hasAny('QSO'))

const rows = ref([])
const loading = ref(false)
async function load() {
  loading.value = true
  try {
    rows.value = await http.get('/quality/oos')
  } finally {
    loading.value = false
  }
}
onMounted(load)
defineExpose({ load })

const p1 = reactive({ visible: false, saving: false, row: null, labErrorFound: true, labRootCause: '', retestPlan: '' })
function openP1(row) {
  Object.assign(p1, { visible: true, saving: false, row, labErrorFound: true, labRootCause: '', retestPlan: '' })
}
async function submitP1() {
  if (!p1.labRootCause.trim()) return ElMessage.warning('请填写实验室排查过程与原因')
  p1.saving = true
  try {
    await http.post(`/quality/oos/${p1.row.id}/phase1`, { labErrorFound: p1.labErrorFound, labRootCause: p1.labRootCause, retestPlan: p1.retestPlan })
    ElMessage.success('Phase I 调查已提交')
    p1.visible = false
    load()
  } finally { p1.saving = false }
}

async function approveRetest(row) {
  const res = await ElMessageBox.prompt('请输入审批密码（不能是 OOS 发起人）', `审批复检方案 · ${row.oosNo}`, { inputType: 'password', inputPattern: /\S/, inputErrorMessage: '请输入密码' }).catch(() => null)
  if (!res) return
  await http.post(`/quality/oos/${row.id}/approve-retest`, { password: res.value })
  ElMessage.success('复检方案已批准')
  load()
}

const p2 = reactive({ visible: false, saving: false, row: null, phase2Cause: '', retestResult: '' })
function openP2(row) {
  Object.assign(p2, { visible: true, saving: false, row, phase2Cause: row.phase2Cause || '', retestResult: row.retestResult || '' })
}
async function submitP2() {
  if (!p2.phase2Cause.trim()) return ElMessage.warning('请填写生产/物料扩大调查原因')
  p2.saving = true
  try {
    await http.post(`/quality/oos/${p2.row.id}/phase2`, { phase2Cause: p2.phase2Cause, retestResult: p2.retestResult })
    ElMessage.success('Phase II 调查已提交并关联偏差')
    p2.visible = false
    load()
  } finally { p2.saving = false }
}

const cl = reactive({ visible: false, saving: false, row: null, conclusion: '', retestResult: '', password: '' })
function openClose(row) {
  Object.assign(cl, { visible: true, saving: false, row, conclusion: '', retestResult: row.retestResult || '', password: '' })
}
async function submitClose() {
  if (!cl.conclusion.trim() || !cl.password) return ElMessage.warning('请填写结论并输入签批密码')
  cl.saving = true
  try {
    await http.post(`/quality/oos/${cl.row.id}/close`, { conclusion: cl.conclusion, retestResult: cl.retestResult, password: cl.password })
    ElMessage.success('OOS 调查已签批关闭')
    cl.visible = false
    load()
  } finally { cl.saving = false }
}
</script>

<style scoped>
.bar { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; margin-bottom: 10px; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
</style>
