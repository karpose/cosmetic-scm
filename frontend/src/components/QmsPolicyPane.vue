<template>
  <el-card shadow="never" class="qms-policy">
    <b>质量与合规（QMS）管控策略</b>
    <p class="muted">质量人员提出策略变更申请，由质量安全负责人签批后即时生效。用于在线开关 QSO 任职/委托强校验、合规与受托生产强门禁等。</p>
    <el-table :data="rows" size="small">
      <el-table-column label="管控事项" min-width="220">
        <template #default="{ row }">
          <div><b>{{ row.label || row.code }}</b></div>
          <div class="small muted mono">{{ row.code }}</div>
        </template>
      </el-table-column>
      <el-table-column label="当前状态" width="110">
        <template #default="{ row }">
          <el-tag :type="row.enforced ? 'success' : 'info'" size="small" disable-transitions>
            {{ row.enforced ? '已开启' : '未开启' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最新申请与签批" min-width="240">
        <template #default="{ row }">
          <span v-if="row.proposed != null">
            待签批：{{ row.proposed ? '申请开启' : '申请关闭' }} · {{ row.by }}（{{ row.reason }}）
          </span>
          <span v-else-if="row.reviewer" class="small muted">
            {{ row.reviewer }}（{{ row.outcome === 'APPROVED' ? '已批准' : row.outcome === 'REJECTED' ? '已退回' : row.outcome }}）· {{ fmtTime(row.reviewedAt) }}
          </span>
          <span v-else class="small muted">默认配置</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="150">
        <template #default="{ row }">
          <el-button v-if="row.proposed == null && auth.hasAny('QA', 'QSO')" link type="primary" :disabled="busy" @click="propose(row)">
            申请{{ row.enforced ? '关闭' : '开启' }}
          </el-button>
          <template v-if="row.proposed != null && auth.hasAny('QSO')">
            <el-button link type="primary" :disabled="busy" @click="review(row, true)">批准</el-button>
            <el-button link :disabled="busy" @click="review(row, false)">退回</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
  </el-card>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { fmtTime } from '../utils/format'
import { useAuth } from '../stores/auth'
import http from '../api'

const auth = useAuth()
const rows = ref([])
const busy = ref(false)

const load = async () => {
  rows.value = await http.get('/golive/qms', { silent: true }).catch(() => [])
}
onMounted(load)

async function propose(row) {
  const res = await ElMessageBox.prompt('请填写变更原因', `申请${row.enforced ? '关闭' : '开启'}：${row.label || row.code}`, {
    inputType: 'textarea',
    inputPattern: /\S/,
    inputErrorMessage: '请填写原因'
  }).catch(() => null)
  if (!res) return
  busy.value = true
  try {
    await http.post(`/golive/qms/${row.code}`, { enabled: !row.enforced, reason: res.value })
    ElMessage.success('已提交申请，等待质量安全负责人签批')
    await load()
  } finally {
    busy.value = false
  }
}

async function review(row, approve) {
  const res = await ElMessageBox.prompt('请输入签批密码', `${approve ? '批准' : '退回'}：${row.label || row.code}`, {
    inputType: 'password',
    inputPattern: /\S/,
    inputErrorMessage: '请输入签批密码'
  }).catch(() => null)
  if (!res) return
  busy.value = true
  try {
    await http.post(`/golive/qms/${row.code}/review`, { requestId: row.requestId, approve, password: res.value })
    ElMessage.success(approve ? '已批准并生效' : '已退回')
    await load()
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.qms-policy { margin-top: 12px; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
</style>
