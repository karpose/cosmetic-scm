<template>
  <el-card v-if="rows.length" shadow="never" body-style="padding:0">
    <template #header><b>待批准的返工单（{{ rows.length }}）</b><span class="muted small">　质量部门批准后受托厂才能看到，也才能发料</span></template>
    <el-table :data="rows" size="small" scrollbar-tabindex="0">
      <el-table-column label="返工单 / 受托厂" min-width="150"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="muted small">{{ row.factoryName }}</div></template></el-table-column>
      <el-table-column label="返工批次" min-width="180"><template #default="{ row }">{{ row.fgName }} × <span class="mono">{{ fmtQty(row.plannedQty) }}</span><div class="muted small mono">{{ row.rework.batchNo }}</div></template></el-table-column>
      <el-table-column label="原因 / 下单人" min-width="180"><template #default="{ row }">{{ row.rework.reason }}<div class="muted small">{{ row.createdBy }} · {{ fmtTime(row.createdAt) }}</div></template></el-table-column>
      <el-table-column label="" width="150">
        <template #default="{ row }">
          <template v-if="canSign && row.createdBy !== auth.user?.username">
            <el-button size="small" type="primary" @click="open(row, true)">批准</el-button>
            <el-button size="small" text @click="open(row, false)">退回</el-button>
          </template>
          <span v-else class="muted small">{{ canSign ? '等另一位质量人员批准' : '等质量部门批准' }}</span>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="d.visible" :title="`${d.approve ? '批准返工' : '退回返工单'}：${d.row?.moNo || ''}`" width="560px" append-to-body>
      <ReworkInfo v-if="d.row" :rework="d.row.rework" style="margin-bottom:12px" />
      <p v-if="d.approve" class="muted small">批准前请确认：不合格原因已经查清，返工方案不影响产品的安全和功效，返工控制文件已经批准。</p>
      <p v-else class="muted small">退回后这张返工单作废，改好以后要重新下单。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item :label="d.approve ? '说明（选填）' : '退回原因'"><el-input id="rw-note" v-model="d.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="rw-password" v-model="d.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="d.visible = false">取消</el-button>
        <el-button :type="d.approve ? 'primary' : 'warning'" :loading="d.saving" @click="submit">{{ d.approve ? '签批返工' : '退回返工单' }}</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import ReworkInfo from './ReworkInfo.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'

/** 返工单由质量部门批准，不能是下单人。 */
const emit = defineEmits(['decided'])
const auth = useAuth()
const canSign = computed(() => auth.hasAny('QA', 'QSO'))
const rows = ref([])
const d = reactive({ visible: false, saving: false, row: null, approve: true, note: '', password: '' })

async function load() {
  rows.value = await http.get('/mfg-orders/reworks/pending')
}
onMounted(load)
defineExpose({ load })

function open(row, approve) {
  Object.assign(d, { visible: true, saving: false, row, approve, note: '', password: '' })
}
async function submit() {
  if (!d.password || (!d.approve && !d.note.trim())) return ElMessage.warning(d.approve ? '请输入签批密码' : '请填写原因和签批密码')
  d.saving = true
  try {
    await http.post(`/mfg-orders/${d.row.id}/rework-approval`, { approve: d.approve, note: d.note, password: d.password })
    ElMessage.success(d.approve ? `${d.row.moNo} 已批准，可以发料` : `${d.row.moNo} 已退回`)
    d.visible = false
    load()
    emit('decided')
  } finally {
    d.saving = false
  }
}
</script>
