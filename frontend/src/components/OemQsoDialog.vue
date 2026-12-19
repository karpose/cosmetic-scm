<template>
  <el-dialog :model-value="true" :title="factory.name + ' · 质量安全负责人'" width="620px" @closed="$emit('close')">
    <p class="muted">请照任命文件登记。系统不核实资质。换任后，上一任的任期截至新任起始日前一天。</p>
    <LoadError v-if="error" :message="error" @retry="load" />
    <template v-else>
      <el-form v-if="canWrite" label-position="top" @submit.prevent="register">
        <div class="form-grid">
          <el-form-item label="负责人姓名" required><el-input v-model="form.name" maxlength="64" /></el-form-item>
          <el-form-item label="任职起始日" required><el-date-picker v-model="form.effectiveFrom" value-format="YYYY-MM-DD" /></el-form-item>
        </div>
        <el-form-item label="备注"><el-input v-model="form.note" maxlength="300" /></el-form-item>
        <el-button type="primary" native-type="submit" :loading="saving" :disabled="loading || !form.name.trim() || !form.effectiveFrom">登记新任</el-button>
      </el-form>
      <p v-if="!rows.length && !loading">暂无任职记录</p>
      <section v-for="r in rows" :key="r.id">
        <el-divider />
        <strong>{{ r.name }} · {{ r.effectiveFrom }} 至 {{ r.effectiveTo || '未定' }}</strong>
        <el-tag v-if="r.voided" type="info">已作废</el-tag>
        <el-tag v-else-if="r.effectiveFrom <= today() && (!r.effectiveTo || r.effectiveTo >= today())" type="success">在任</el-tag>
        <el-button v-if="canWrite && !r.voided" text type="danger" :disabled="saving || loading" @click="invalidate(r)">作废登记</el-button>
        <p class="small">{{ r.createdBy }} 于 {{ fmtTime(r.createdAt) }} 登记 {{ r.note }}</p>
        <p v-if="r.voided">{{ r.voidedBy }} 于 {{ fmtTime(r.voidedAt) }} 作废，原因是{{ r.voidReason }}</p>
        <AttachmentList owner-type="OEM_QSO" :owner-id="r.id" title="任命文件" :can-upload="canWrite && !r.voided" />
      </section>
    </template>
  </el-dialog>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import http from '../api'
import { today, fmtTime } from '../utils/format'
import { useAuth } from '../stores/auth'
import AttachmentList from './AttachmentList.vue'
import LoadError from './LoadError.vue'

const props = defineProps({ factory: { type: Object, required: true } })
defineEmits(['close'])
const canWrite = useAuth().hasAny('QA', 'QSO')
const url = `/partners/${props.factory.id}/oem-qso`
const rows = ref([])
const loading = ref(true)
const saving = ref(false)
const error = ref('')
const form = reactive({ name: '', effectiveFrom: today(), note: '' })

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await http.get(url)
  } catch (e) {
    error.value = e.message || '任职记录加载失败'
  } finally {
    loading.value = false
  }
}
onMounted(load)

async function register() {
  if (saving.value || loading.value || !form.name.trim() || !form.effectiveFrom) return
  saving.value = true
  try {
    await http.post(url, form)
    Object.assign(form, { name: '', effectiveFrom: today(), note: '' })
    await load()
  } finally {
    saving.value = false
  }
}

async function invalidate(row) {
  const answer = await ElMessageBox.prompt('请写明作废原因。作废不会自动恢复前任。', '作废 ' + row.name + ' 的任职登记', {
    inputValidator: v => (!!v?.trim() && v.length <= 300) || '请填写 1 至 300 字的原因',
    confirmButtonText: '作废登记', cancelButtonText: '取消'
  }).catch(() => null)
  if (!answer) return
  saving.value = true
  try {
    await http.post(`${url}/${row.id}/void`, { reason: answer.value })
    await load()
  } finally {
    saving.value = false
  }
}
</script>
