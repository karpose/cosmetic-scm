<template>
  <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
  <el-card v-else-if="rows.length" shadow="never" body-style="padding:0">
    <template #header><b>待审批的委托单和变更（{{ rows.length }}）</b><span class="muted small">　委托单批准后受托厂才能看到，也才能发料；变更批准前照原来的内容执行</span></template>
    <el-table :data="rows" size="small" scrollbar-tabindex="0">
      <el-table-column label="委托单 / 受托厂" min-width="160">
        <template #default="{ row }"><span class="mono">{{ row.moNo }}</span> <el-tag size="small" :type="row.change ? 'primary' : 'warning'" disable-transitions>{{ row.change ? '变更' : '新委托单' }}</el-tag><div class="muted small">{{ row.factoryName }}</div></template>
      </el-table-column>
      <el-table-column label="内容" min-width="220"><template #default="{ row }">{{ row.fgName }}<div class="small mono">{{ row.text }}</div></template></el-table-column>
      <el-table-column label="原因 / 申请人" min-width="180"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.by }} · {{ fmtTime(row.at) }}</div></template></el-table-column>
      <el-table-column label="" width="150">
        <template #default="{ row }">
          <template v-if="row.by === me">
            <el-button v-if="row.change" size="small" text @click="open(row, false)">撤回</el-button>
            <span v-else class="muted small">等另一位同事审批</span>
          </template>
          <template v-else>
            <el-button size="small" type="primary" @click="open(row, true)">批准</el-button>
            <el-button size="small" text @click="open(row, false)">退回</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <el-dialog v-model="dlg.visible" :title="`${dlg.title}：${dlg.row?.moNo || ''}`" width="480px">
    <p v-if="!dlg.approve && !dlg.row?.change" class="muted small" style="margin-top:0">退回后这张委托单作废，改好以后要重新下单。</p>
    <el-form label-position="top" @submit.prevent>
      <el-form-item :label="dlg.approve ? '说明（选填）' : '原因'"><el-input id="oa-note" v-model="dlg.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
      <el-form-item label="签批密码"><el-input id="oa-password" v-model="dlg.password" type="password" show-password autocomplete="current-password" /></el-form-item>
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
import { fmtQty, fmtTime } from '../utils/format'

/** 达到审批线的委托单和加量变更，由另一位生产或管理员审批。 */
const emit = defineEmits(['decided'])
const auth = useAuth()
const me = computed(() => auth.user?.username)

const rows = ref([])
const loading = ref(false)
const error = ref('')
async function load() {
  loading.value = true
  error.value = ''
  try {
    const [orders, changes] = await Promise.all([http.get('/mfg-orders/approvals', { silent: true }), http.get('/mfg-orders/changes', { silent: true })])
    rows.value = [
      ...orders.map((o) => ({
        url: `/mfg-orders/${o.id}/approval`, change: false, moNo: o.moNo, factoryName: o.factoryName, fgName: o.fgName,
        text: `计划 ${fmtQty(o.plannedQty)}，${o.plannedDate}`, reason: o.approvalReason, by: o.createdBy, at: o.createdAt
      })),
      ...changes.map((c) => ({
        url: `/mfg-orders/changes/${c.id}/decide`, change: true, moNo: c.moNo, factoryName: c.factoryName, fgName: c.fgName,
        text: c.text, reason: c.reason, by: c.requestedBy, at: c.requestedAt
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
  const what = row.change ? '变更' : '委托单'
  Object.assign(dlg, { visible: true, saving: false, row, approve, title: (approve ? '批准' : row.by === me.value ? '撤回' : '退回') + what, note: '', password: '' })
}
async function submit() {
  if (!dlg.password || (!dlg.approve && !dlg.note.trim())) return ElMessage.warning(dlg.approve ? '请输入签批密码' : '请填写原因和签批密码')
  dlg.saving = true
  try {
    await http.post(dlg.row.url, { approve: dlg.approve, note: dlg.note, password: dlg.password })
    ElMessage.success(`${dlg.row.moNo} 已${dlg.title.slice(0, 2)}`)
    dlg.visible = false
    load()
    emit('decided')
  } finally {
    dlg.saving = false
  }
}
</script>
