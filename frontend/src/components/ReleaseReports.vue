<template>
  <div class="reports">
    <div class="head">
      <span class="small">出厂检验报告文件<span class="muted">（{{ required ? '委托生产的批次至少选一份' : '选填' }}，记进放行记录）</span></span>
      <template v-if="canUpload">
        <input ref="picker" type="file" hidden accept=".pdf,.jpg,.jpeg,.png,.webp,.xlsx,.docx,.csv,.txt" @change="onPick" />
        <el-button size="small" :icon="Upload" :loading="uploading" @click="picker.click()">上传报告</el-button>
      </template>
    </div>
    <p v-if="error" class="small bad">{{ error }} <el-button size="small" text @click="load">重试</el-button></p>
    <p v-else-if="data && !data.files.length" class="small" :class="required ? 'bad' : 'muted'">{{ data.oem ? '受托厂没有上传附件，请向受托厂要报告扫描件，在这里上传。' : '批次和生产单上还没有附件。' }}</p>
    <el-checkbox-group :model-value="modelValue" aria-label="看过的出厂检验报告文件" @update:model-value="(v) => emit('update:modelValue', v)">
      <div v-for="f in data?.files || []" :key="f.id" class="file">
        <el-checkbox :value="f.id">{{ f.fileName }}</el-checkbox>
        <div class="muted small">{{ f.source }} · {{ f.uploadedBy }} · {{ fmtTime(f.uploadedAt) }}<template v-if="f.note"> · {{ f.note }}</template>
          <el-button size="small" text type="primary" :aria-label="`下载 ${f.fileName}`" @click="download(f)">下载查看</el-button>
        </div>
      </div>
    </el-checkbox-group>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Upload } from '@element-plus/icons-vue'
import http, { LONG_TIMEOUT } from '../api'
import { fmtTime } from '../utils/format'

// 上市放行时选质量安全负责人看过的出厂检验报告：受托厂传到委托单上的，或在这里补传到批次上的
const props = defineProps({
  batchId: { type: Number, required: true },
  modelValue: { type: Array, required: true },
  canUpload: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'loaded'])
const data = ref(null)
const error = ref('')
const uploading = ref(false)
const picker = ref(null)
const required = computed(() => !!data.value?.required)

async function load() {
  error.value = ''
  try {
    data.value = await http.get(`/quality/batches/${props.batchId}/report-files`, { silent: true })
    emit('loaded', data.value)
  } catch (e) {
    error.value = '报告文件没有读出来。'
  }
}

async function onPick(e) {
  const file = e.target.files[0]
  e.target.value = ''
  if (!file) return
  if (file.size > 20 * 1024 * 1024) return ElMessage.warning('文件超过 20 MB，请压缩后再传')
  const form = new FormData()
  form.append('file', file)
  form.append('ownerType', 'BATCH')
  form.append('ownerId', props.batchId)
  uploading.value = true
  try {
    const saved = await http.post('/attachments', form, { timeout: LONG_TIMEOUT })
    // 传完马上选上，再提示：提示先出来的话，这时点签批会说还没勾选报告
    emit('update:modelValue', [...props.modelValue, saved.id])
    await load()
    ElMessage.success(`已上传 ${file.name}`)
  } catch {
    // 接口层已提示
  } finally {
    uploading.value = false
  }
}

async function download(f) {
  const blob = await http.get(`/attachments/${f.id}/download`, { responseType: 'blob', timeout: LONG_TIMEOUT })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = f.fileName
  link.click()
  URL.revokeObjectURL(url)
}

onMounted(load)
</script>

<style scoped>
.reports { margin-top: 12px; }
.head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.reports p { margin: 6px 0 0; }
.file { padding: 6px 0; }
.file :deep(.el-checkbox) { height: auto; white-space: normal; }
.file :deep(.el-checkbox__label) { overflow-wrap: anywhere; }
.bad { color: var(--el-color-danger); }
</style>
