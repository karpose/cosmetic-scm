<template>
  <div v-if="review" class="oem-qso-review">
    <el-alert :type="review.status === 'OK' ? 'success' : 'warning'" :closable="false" show-icon
              :title="'受托厂负责人审核 · ' + labels[review.status]" :description="review.description" />
    <template v-if="batchId && canEdit">
      <!-- 受托厂申报没有声明的（不用门户、V59 以前的申报）：质量部门核对受托厂的纸质审核记录后登记 -->
      <div v-if="review.status === 'NOT_DECLARED' && !form.open" class="actions">
        <el-button size="small" @click="openForm">登记线下审核</el-button>
        <span class="muted small">受托厂申报里没有声明时，按受托厂负责人签字的审核记录登记</span>
      </div>
      <el-form v-if="form.open" label-position="top" class="offline-form" @submit.prevent="register">
        <div class="form-grid">
          <el-form-item label="受托厂审核人" required><el-input v-model="form.reviewer" maxlength="64" placeholder="审核当天在任的质量安全负责人" @keydown.enter.prevent="register" /></el-form-item>
          <el-form-item label="负责人审核日期" required><el-date-picker v-model="form.reviewedDate" value-format="YYYY-MM-DD" :disabled-date="afterToday" /></el-form-item>
        </div>
        <el-form-item label="依据的受托厂记录" required><el-input v-model="form.evidence" maxlength="300" placeholder="例如：批生产记录审核页（受托厂批号 HC-A-02）" @keydown.enter.prevent="register" /></el-form-item>
        <el-button type="primary" size="small" native-type="submit" :loading="saving" :disabled="!ready">确认登记</el-button>
        <el-button size="small" :disabled="saving" @click="form.open = false">取消</el-button>
      </el-form>
      <div v-if="review.offlineId" class="actions">
        <el-button size="small" text type="danger" :disabled="saving" @click="invalidate">作废线下登记</el-button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { startOfBusinessDay, today } from '../utils/format'

const props = defineProps({ review: Object, batchId: Number, canEdit: Boolean })
const emit = defineEmits(['changed'])
const labels = { NOT_DECLARED: '未声明', NO_QSO: '未登记在任负责人', MISMATCH: '姓名不一致', OK: '核对一致' }
const saving = ref(false)
const form = reactive({ open: false, reviewer: '', reviewedDate: today(), evidence: '' })
const ready = computed(() => !!form.reviewer.trim() && !!form.reviewedDate && !!form.evidence.trim())
// 日期选择器按本地零点比较，“今天”按上海算
const afterToday = (d) => d > startOfBusinessDay()
const url = () => `/quality/batches/${props.batchId}/oem-qso-offline`

function openForm() {
  Object.assign(form, { open: true, reviewer: '', reviewedDate: today(), evidence: '' })
}

async function register() {
  if (saving.value || !ready.value) return
  saving.value = true
  try {
    await http.post(url(), { reviewer: form.reviewer, reviewedDate: form.reviewedDate, evidence: form.evidence })
    ElMessage.success('已登记线下审核')
    form.open = false
    emit('changed')
  } finally {
    saving.value = false
  }
}

async function invalidate() {
  const answer = await ElMessageBox.prompt('请写明作废原因。作废后批次回到“未声明”，可以重新登记。', '作废线下审核登记', {
    inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写 1 至 300 字的原因',
    confirmButtonText: '作废登记', cancelButtonText: '取消'
  }).catch(() => null)
  if (!answer) return
  saving.value = true
  try {
    await http.post(`${url()}/${props.review.offlineId}/void`, { reason: answer.value })
    ElMessage.success('已作废')
    emit('changed')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.actions { margin-top: 8px; display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.offline-form { margin-top: 8px; }
</style>
