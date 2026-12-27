<template>
  <el-card shadow="never" body-style="padding:12px 16px" style="margin-top:12px">
    <div class="bar">
      <div>
        <b>年度供应商/受托厂审核计划</b>
        <div class="small muted">制定年度现场/书面审核计划，跟踪完成与取消状态并关联正式审核记录。</div>
      </div>
      <div>
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="canQa" size="small" type="primary" @click="openCreate">新增审核计划</el-button>
      </div>
    </div>

    <el-table :data="rows" v-loading="loading" size="small" empty-text="暂无审核计划">
      <el-table-column label="计划年月" width="110">
        <template #default="{ row }">{{ row.planYear }} 年 {{ row.plannedMonth }} 月</template>
      </el-table-column>
      <el-table-column prop="partnerName" label="供应商 / 受托厂" min-width="180" />
      <el-table-column prop="auditTypeLabel" label="审核方式" width="110" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 'DONE' ? 'success' : row.status === 'CANCELLED' ? 'info' : 'warning'" disable-transitions>
            {{ row.status === 'DONE' ? '已完成' : row.status === 'CANCELLED' ? '已取消' : '计划中' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="note" label="备注" min-width="180" />
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }">
          <template v-if="canQa && row.status === 'PLANNED'">
            <el-button size="small" type="success" plain @click="complete(row)">标记完成</el-button>
            <el-button size="small" text @click="cancel(row)">取消</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="cr.visible" title="新增年度审核计划" width="480px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <div class="row2">
          <el-form-item label="计划年份"><el-input-number v-model="cr.planYear" :min="2024" :max="2035" style="width:100%" /></el-form-item>
          <el-form-item label="计划月份"><el-input-number v-model="cr.plannedMonth" :min="1" :max="12" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="供应商 / 受托厂">
          <el-select v-model="cr.partnerId" filterable style="width:100%">
            <el-option v-for="p in partners" :key="p.partnerId" :label="`${p.name}（${p.kindLabel}）`" :value="p.partnerId" />
          </el-select>
        </el-form-item>
        <el-form-item label="审核方式">
          <el-radio-group v-model="cr.auditType">
            <el-radio-button value="ONSITE">现场审核</el-radio-button>
            <el-radio-button value="DOCUMENT">书面审核</el-radio-button>
            <el-radio-button value="FOR_CAUSE">有因审核</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注（选填）"><el-input v-model="cr.note" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="submitCreate">保存计划</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'

const props = defineProps({ partners: { type: Array, default: () => [] } })
const auth = useAuth()
const canQa = computed(() => auth.hasAny('QA', 'QSO'))

const rows = ref([])
const loading = ref(false)
async function load() {
  loading.value = true
  try { rows.value = await http.get('/qms/audit-plans') } finally { loading.value = false }
}
onMounted(load)
defineExpose({ load })

const nowYear = new Date().getFullYear()
const cr = reactive({ visible: false, saving: false, planYear: nowYear, plannedMonth: new Date().getMonth() + 1, partnerId: null, auditType: 'ONSITE', note: '' })
function openCreate() {
  Object.assign(cr, { visible: true, saving: false, planYear: nowYear, plannedMonth: new Date().getMonth() + 1, partnerId: props.partners[0]?.partnerId || null, auditType: 'ONSITE', note: '' })
}
async function submitCreate() {
  if (!cr.partnerId) return ElMessage.warning('请选择供应商或受托厂')
  cr.saving = true
  try {
    await http.post('/qms/audit-plans', { planYear: cr.planYear, plannedMonth: cr.plannedMonth, partnerId: cr.partnerId, auditType: cr.auditType, note: cr.note })
    ElMessage.success('审核计划已创建')
    cr.visible = false
    load()
  } finally { cr.saving = false }
}

async function complete(row) {
  await http.post(`/qms/audit-plans/${row.id}/complete`, {})
  ElMessage.success('审核计划已标记完成')
  load()
}

async function cancel(row) {
  const res = await ElMessageBox.prompt('请填写取消原因', '取消审核计划', { inputPattern: /\S/, inputErrorMessage: '请填写取消原因' }).catch(() => null)
  if (!res) return
  await http.post(`/qms/audit-plans/${row.id}/cancel`, { reason: res.value })
  ElMessage.success('审核计划已取消')
  load()
}
</script>

<style scoped>
.bar { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; margin-bottom: 10px; }
.row2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
</style>
