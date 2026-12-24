<template>
  <LoadError v-if="error" :message="error" :loading="loading" style="margin-bottom:12px" @retry="load" />
  <el-card v-else-if="rows.length" shadow="never" body-style="padding:0" style="margin-bottom:12px">
    <template #header><b>待审批的采购单和变更（{{ rows.length }}）</b><span class="muted small">　采购单批准后供应商才能看到，也才能收货；变更批准前照原来的内容执行</span></template>
    <el-table :data="rows" size="small" scrollbar-tabindex="0">
      <el-table-column label="采购单 / 供应商" min-width="160">
        <template #default="{ row }"><span class="mono">{{ row.poNo }}</span> <el-tag size="small" :type="row.change ? 'primary' : 'warning'" disable-transitions>{{ row.change ? '变更' : '新采购单' }}</el-tag><div class="muted small">{{ row.supplierName }}</div></template>
      </el-table-column>
      <el-table-column label="内容" min-width="240">
        <template #default="{ row }">
          <div v-for="(l, i) in row.lines" :key="i">{{ l.itemName }}
            <span class="mono"><template v-if="row.change">{{ l.oldQty == null ? '新加' : `${fmtQty(l.oldQty)} →` }} </template><b>{{ fmtQty(l.qty) }}</b> {{ l.unit }}</span>
            <span v-if="l.unitPrice != null" class="muted small mono"> · ¥{{ fmtQty(l.unitPrice) }}</span></div>
        </template>
      </el-table-column>
      <el-table-column label="含税金额" width="150" align="right">
        <template #default="{ row }"><span v-if="row.before != null" class="muted small mono">{{ fmtMoney(row.before) }} →<br></span><b class="mono">{{ fmtMoney(row.amount) }}</b><div v-if="row.unpriced" class="small warn">有物料没填单价</div></template>
      </el-table-column>
      <el-table-column label="原因 / 申请人" min-width="180"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.by }} · {{ fmtTime(row.at) }}</div></template></el-table-column>
      <el-table-column label="" width="150">
        <template #default="{ row }">
          <template v-if="row.by === me">
            <el-button v-if="row.change" size="small" text @click="open(row, false)">撤回</el-button>
            <span v-else class="muted small">等另一位同事审批</span>
          </template>
          <span v-else-if="row.seniorOnly && !senior" class="muted small">由财务或管理员审批</span>
          <template v-else>
            <el-button v-if="!row.unpriced" size="small" type="primary" @click="open(row, true)">批准</el-button>
            <el-button size="small" text @click="open(row, false)">退回</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <el-dialog v-model="dlg.visible" :title="`${dlg.title}：${dlg.row?.poNo || ''}`" width="480px">
    <p v-if="!dlg.approve && !dlg.row?.change" class="muted small" style="margin-top:0">退回后这张采购单作废，改好以后要重新下单。</p>
    <el-form label-position="top" @submit.prevent>
      <el-form-item :label="dlg.approve ? '说明（选填）' : '原因'"><el-input id="pa-note" v-model="dlg.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
      <el-form-item label="签批密码"><el-input id="pa-password" v-model="dlg.password" type="password" show-password autocomplete="current-password" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dlg.visible = false">取消</el-button>
      <el-button :type="dlg.approve ? 'primary' : 'warning'" :loading="dlg.saving" @click="submit">{{ dlg.title }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import LoadError from './LoadError.vue'
import { useAuth } from '../stores/auth'
import { fmtMoney, fmtQty, fmtTime } from '../utils/format'

const emit = defineEmits(['decided'])
const auth = useAuth()
const me = computed(() => auth.user?.username)
const senior = computed(() => auth.hasAny('ADMIN', 'FINANCE'))

const rows = ref([])
const loading = ref(false)
const error = ref('')
async function load() {
  loading.value = true
  error.value = ''
  try {
    const [orders, changes] = await Promise.all([
      http.get('/purchase-orders/pending-approvals', { silent: true }),
      http.get('/purchase-orders/pending-changes', { silent: true })
    ])
    rows.value = [
      ...orders.map(({ order: o, totalAmount, seniorOnly, unpriced }) => ({
        url: `/purchase-orders/${o.id}/approval`, change: false, poNo: o.poNo, supplierName: o.supplierName, lines: o.lines,
        amount: totalAmount, seniorOnly, unpriced, reason: o.approvalReason, by: o.createdBy, at: o.createdAt
      })),
      ...changes.map(({ change: c, beforeAmount, afterAmount, seniorOnly }) => ({
        url: `/purchase-orders/changes/${c.id}/decide`, change: true, poNo: c.poNo, supplierName: c.supplierName, lines: c.lines,
        before: beforeAmount, amount: afterAmount, seniorOnly, reason: c.reason, by: c.requestedBy, at: c.requestedAt
      }))
    ]
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(load)
defineExpose({ load })

const dlg = reactive({ visible: false, saving: false, row: null, approve: true, title: '', note: '', password: '' })
function open(row, approve) {
  const what = row.change ? '变更' : '采购单'
  Object.assign(dlg, { visible: true, saving: false, row, approve, title: (approve ? '批准' : row.by === me.value ? '撤回' : '退回') + what, note: '', password: '' })
}
async function submit() {
  if (!dlg.password || (!dlg.approve && !dlg.note.trim())) return ElMessage.warning(dlg.approve ? '请输入签批密码' : '请填写原因和签批密码')
  dlg.saving = true
  try {
    await http.post(dlg.row.url, { approve: dlg.approve, note: dlg.note, password: dlg.password })
    ElMessage.success(`${dlg.row.poNo} 已${dlg.title.slice(0, 2)}`)
    dlg.visible = false
    load()
    emit('decided')
  } finally {
    dlg.saving = false
  }
}
</script>

<style scoped>
.warn { color: var(--el-color-warning); }
</style>
