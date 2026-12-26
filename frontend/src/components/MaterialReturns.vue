<template>
  <h4 class="sec">余料退库申请</h4>
  <el-table :data="rows" size="small" scrollbar-tabindex="0">
    <el-table-column label="物料 / 批号" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="small"><BatchNo :no="row.batchNo" /> · {{ row.warehouseName }}</div><div v-if="narrow" class="small">{{ fmtQty(row.qty) }} {{ row.unit }}，{{ row.reason }}（{{ row.requestedBy }}）</div></template></el-table-column>
    <el-table-column v-if="!narrow" label="数量" width="100" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qty) }} {{ row.unit }}</span></template></el-table-column>
    <el-table-column v-if="!narrow" label="申请" min-width="150"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.requestedBy }} · {{ fmtTime(row.requestedAt) }}</div></template></el-table-column>
    <el-table-column label="质量确认" min-width="130">
      <template #default="{ row }">
        <el-tag :type="TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag>
        <el-button v-if="row.status === 'PENDING' && canDecide" size="small" text type="primary" @click="open(row)">确认</el-button>
        <div v-if="row.decidedBy" class="muted small">{{ row.decidedBy }} · {{ fmtTime(row.decidedAt) }}<template v-if="row.decideNote">，{{ row.decideNote }}</template></div>
      </template>
    </el-table-column>
  </el-table>

  <el-dialog v-model="f.visible" title="确认余料能不能退回仓库" width="480px" append-to-body>
    <el-form label-position="top" @submit.prevent>
      <p v-if="f.row" class="small" style="margin-top:0">{{ f.row.itemName }} {{ f.row.batchNo }}，{{ fmtQty(f.row.qty) }} {{ f.row.unit }}。{{ f.row.requestedBy }} 申请：{{ f.row.reason }}</p>
      <el-form-item label="结论">
        <el-radio-group v-model="f.accept" aria-label="结论"><el-radio :value="true">包装完好、没有污染，可以退回</el-radio><el-radio :value="false">不能退回，留在这张单上</el-radio></el-radio-group>
      </el-form-item>
      <el-form-item :label="f.accept ? '说明（选填）' : '为什么不能退回'"><el-input id="mr-note" v-model="f.note" maxlength="300" /></el-form-item>
      <el-form-item label="签批密码"><el-input id="mr-pwd" v-model="f.password" type="password" show-password autocomplete="current-password" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="f.visible = false">取消</el-button>
      <el-button type="primary" :loading="f.saving" @click="save">{{ f.accept ? '确认退回仓库' : '确认不能退回' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import BatchNo from './BatchNo.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'

defineProps({ rows: { type: Array, required: true } })
const emit = defineEmits(['decided'])
const TAG = { PENDING: 'warning', ACCEPTED: 'success', REJECTED: 'danger', CLOSED: 'info' }

const auth = useAuth()
const narrow = window.innerWidth <= 768
const canDecide = computed(() => auth.hasAny('QA', 'QSO'))
const f = reactive({ visible: false, saving: false, row: null, accept: true, note: '', password: '' })
const open = (row) => Object.assign(f, { visible: true, saving: false, row, accept: true, note: '', password: '' })
async function save() {
  if (!f.accept && !f.note.trim()) return ElMessage.warning('请写明为什么不能退回')
  if (!f.password) return ElMessage.warning('请输入签批密码')
  f.saving = true
  try {
    const d = await http.post(`/mfg-orders/${f.row.moId}/material-returns/${f.row.id}/decision`, { accept: f.accept, note: f.note, password: f.password })
    ElMessage.success(f.accept ? '余料已退回仓库' : '已确认不能退回')
    f.visible = false
    emit('decided', d)
  } finally {
    f.saving = false
  }
}
</script>

<style scoped>
.sec { margin: 20px 0 10px; font-size: 14px; }
</style>
