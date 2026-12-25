<template>
  <el-dialog v-model="d.visible" :title="`来料验收：${d.data?.row.batchNo || ''}`" width="620px">
    <LoadError v-if="d.error" :message="d.error" @retry="open(d.batchId)" />
    <p v-else-if="!d.data" role="status" class="muted">正在加载</p>
    <template v-else>
      <el-descriptions :column="1" size="small" border>
        <el-descriptions-item label="物料">{{ row.itemName }} · {{ fmtQty(row.qty) }} {{ row.unit }}</el-descriptions-item>
        <el-descriptions-item label="供应商">{{ row.supplierName }} · 采购单 {{ row.poNo }} · 来料批号 {{ row.extBatchNo }}</el-descriptions-item>
        <el-descriptions-item v-if="row.check" label="送货单号">{{ row.check.deliveryNo || '没有登记' }}</el-descriptions-item>
      </el-descriptions>
      <template v-if="row.check && !d.editing">
        <ul class="results">
          <li v-for="i in row.check.items" :key="i.item">{{ i.label }}：<b :class="{ late: i.result === 'ISSUE' }">{{ i.resultLabel }}</b></li>
        </ul>
        <p v-if="row.check.issueNote" class="small">不符情况：{{ row.check.issueNote }}</p>
        <p class="muted small">{{ row.check.checkedBy }} 登记于 {{ fmtTime(row.check.checkedAt) }}</p>
      </template>
      <p v-else-if="!row.editable" class="muted small">这批没有验收记录，现在是“{{ row.batchStatusLabel }}”，不能再补登。</p>
      <el-form v-if="d.editing" label-position="top" style="margin-top:12px" @submit.prevent>
        <el-form-item label="送货单号（选填）"><el-input id="rc-delivery" v-model="d.form.deliveryNo" maxlength="60" /></el-form-item>
        <ReceiptCheckFields v-model="d.form" :items="checkItems(row.itemType)" :name="row.itemName" />
        <el-form-item v-if="row.check" label="更正原因" style="margin-top:12px"><el-input id="rc-reason" v-model="d.form.reason" maxlength="300" /></el-form-item>
      </el-form>
      <AttachmentList style="margin-top:12px" owner-type="BATCH" :owner-id="row.batchId" :can-upload="auth.canAttach()" title="送货单、检验报告、合格证" empty-text="还没有上传送货单或检验报告" />
      <div v-if="d.data.history.length" class="small" style="margin-top:12px">
        <b>更正前的记录</b>
        <div v-for="h in d.data.history" :key="h.id" class="muted">{{ h.statusLabel }}{{ h.issueNote ? `（${h.issueNote}）` : '' }}，{{ h.checkedBy }} {{ fmtTime(h.checkedAt) }} 登记；{{ h.voidedBy }} {{ fmtTime(h.voidedAt) }} 更正，原因：{{ h.voidReason }}</div>
      </div>
    </template>
    <template #footer>
      <el-button @click="d.visible = false">关闭</el-button>
      <el-button v-if="row?.check && row.editable && canEdit && !d.editing" @click="correct">更正验收记录</el-button>
      <el-button v-if="d.editing" type="primary" :loading="d.saving" @click="submit">保存验收记录</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import AttachmentList from './AttachmentList.vue'
import LoadError from './LoadError.vue'
import ReceiptCheckFields from './ReceiptCheckFields.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { checkItems, checkProblem, newCheck } from '../utils/receiptCheck'

const emit = defineEmits(['saved'])
const auth = useAuth()
const canEdit = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'WAREHOUSE', 'QA', 'QSO'))
const blank = () => ({ ...newCheck(), deliveryNo: '', reason: '' })
const d = reactive({ visible: false, batchId: null, data: null, error: '', editing: false, saving: false, form: blank() })
const row = computed(() => d.data?.row)
const latest = latestOnly()

async function open(batchId) {
  const current = latest()
  Object.assign(d, { visible: true, batchId, data: null, error: '', editing: false, saving: false, form: blank() })
  try {
    const data = await http.get(`/receipt-checks/batches/${batchId}`, { silent: true })
    if (current()) Object.assign(d, { data, editing: !data.row.check && data.row.editable && canEdit.value })
  } catch (e) {
    if (current()) d.error = e.message
  }
}
function correct() {
  const c = row.value.check
  d.form = { deliveryNo: c.deliveryNo || '', issueNote: c.issueNote || '', reason: '', results: Object.fromEntries(c.items.map((i) => [i.item, i.result])) }
  d.editing = true
}
async function submit() {
  const problem = checkProblem(d.form, row.value.itemType)
  if (problem) return ElMessage.warning(problem)
  if (row.value.check && !d.form.reason.trim()) return ElMessage.warning('请填写更正原因')
  d.saving = true
  try {
    await http.post(`/receipt-checks/batches/${d.batchId}`, d.form)
    ElMessage.success('验收记录已保存')
    d.visible = false
    emit('saved')
  } finally {
    d.saving = false
  }
}
defineExpose({ open })
</script>

<style scoped>
.results { margin: 12px 0 0; padding-left: 18px; line-height: 1.7; }
.late { color: var(--el-color-danger); }
</style>
