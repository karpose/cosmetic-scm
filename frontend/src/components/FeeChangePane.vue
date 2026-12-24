<template>
  <el-card v-if="rows.length" shadow="never" body-style="padding:0">
    <template #header><b>待签批的加工费改价（{{ rows.length }}）</b><span class="muted small">　改后加工费更高，签批前仍按原加工费对账</span></template>
    <el-table :data="rows" size="small" scrollbar-tabindex="0">
      <el-table-column label="委托单 / 受托厂" min-width="160"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="muted small">{{ row.factoryName }} · {{ row.fgName }}</div></template></el-table-column>
      <el-table-column label="改价内容" min-width="230">
        <template #default="{ row }">
          <span class="mono">¥{{ fmtQty(row.oldFee) }} → <b>¥{{ fmtQty(row.unitFee) }}</b></span><span class="muted small mono">（税率 {{ fmtQty(row.taxRate) }}%）</span>
          <div class="muted small mono">{{ fmtQty(row.qty) }} 件，比基准 ¥{{ fmtQty(row.baseFee) }} 多付 {{ fmtMoney((Number(row.unitFee) - Number(row.baseFee)) * Number(row.qty)) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="原因 / 申请人" min-width="180"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.requestedBy }} · {{ fmtTime(row.requestedAt) }}</div></template></el-table-column>
      <el-table-column label="" width="150">
        <template #default="{ row }">
          <el-button v-if="!mine(row)" size="small" type="primary" @click="open(row, true)">同意</el-button>
          <el-button size="small" text @click="open(row, false)">{{ mine(row) ? '撤回' : '退回' }}</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="d.visible" :title="`${d.approve ? '同意加工费改价' : d.own ? '撤回加工费改价' : '退回加工费改价'}：${d.row?.moNo || ''}`" width="480px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item :label="d.approve ? '说明（选填）' : '原因'"><el-input id="fc-note" v-model="d.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="fc-password" v-model="d.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="d.visible = false">取消</el-button>
        <el-button :type="d.approve ? 'primary' : 'warning'" :loading="d.saving" @click="submit">{{ d.approve ? '签批新加工费' : d.own ? '撤回申请' : '退回申请' }}</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtMoney, fmtQty, fmtTime } from '../utils/format'

/** 委外加工费改价的签批，含金额，只给有采购价格权限的岗位用。 */
const emit = defineEmits(['changed'])
const auth = useAuth()
const rows = ref([])
const mine = (row) => row.requestedBy === auth.user?.username
const d = reactive({ visible: false, saving: false, row: null, approve: true, own: false, note: '', password: '' })

async function load() {
  rows.value = await http.get('/mfg-orders/fee-changes')
}

function open(row, approve) {
  Object.assign(d, { visible: true, saving: false, row, approve, own: mine(row), note: '', password: '' })
}

async function submit() {
  if (!d.password || (!d.approve && !d.note.trim())) return ElMessage.warning(d.approve ? '请输入签批密码' : '请填写原因和签批密码')
  d.saving = true
  try {
    await http.post(`/mfg-orders/fee-changes/${d.row.id}/decide`, { approve: d.approve, note: d.note, password: d.password })
    ElMessage.success(d.approve ? '新加工费已生效' : d.own ? '申请已撤回' : '申请已退回')
    d.visible = false
    await load()
    emit('changed')
  } finally {
    d.saving = false
  }
}

onMounted(load)
defineExpose({ load })
</script>
