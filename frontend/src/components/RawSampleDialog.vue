<template>
  <el-dialog v-model="d.visible" :title="`登记留样：${d.check?.batchNo || ''}`" width="620px" append-to-body :close-on-click-modal="false">
    <LoadError v-if="d.error" :message="d.error" @retry="open(d.batchId)" />
    <p v-else-if="!d.check" role="status" class="muted">正在加载</p>
    <template v-else>
      <el-descriptions :column="1" size="small" border>
        <el-descriptions-item label="原料">{{ d.check.itemName }}，规格 {{ d.check.spec }}</el-descriptions-item>
        <el-descriptions-item label="目录要求">每批至少 {{ fmtQty(d.check.minQty) }} {{ d.check.unit }}（{{ d.check.qtyBasis }}）</el-descriptions-item>
        <el-descriptions-item label="贮存条件">{{ d.check.storageReq }}</el-descriptions-item>
      </el-descriptions>
      <el-form label-position="top" style="margin-top:12px" @submit.prevent>
        <div class="form-grid">
          <el-form-item :label="`留样数量（${d.check.unit}）`"><el-input-number id="rsp-qty" v-model="f.qty" :min="0" :precision="4" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="从哪个仓扣">
            <el-select id="rsp-wh" v-model="f.warehouseId" style="width:100%" :placeholder="d.warehouses.length ? '选择仓库' : '这批没有库存'">
              <el-option v-for="w in d.warehouses" :key="w.id" :value="w.id" :label="`${w.name}（库存 ${fmtQty(w.qty)}）`" />
            </el-select>
          </el-form-item>
          <el-form-item label="存放位置"><el-input id="rsp-location" v-model="f.location" maxlength="100" placeholder="如：品质部留样室 原料柜 02" /></el-form-item>
          <el-form-item label="保存到"><el-date-picker id="rsp-until" v-model="f.retainUntil" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <p class="muted small hint">{{ d.check.minUntil ? `有效期满后再保存 ${d.check.keepMonths} 个月，至少到 ${d.check.minUntil}。` : '这批没有有效期，请按留样管理制度填写保存到哪天。' }}数量从库存扣。</p>
        <el-form-item v-if="!d.check.makerName" label="生产企业"><el-input id="rsp-maker" v-model="f.makerName" maxlength="100" placeholder="包装标签上的生产企业，留样标签要印" /></el-form-item>
        <el-checkbox id="rsp-sealed" v-model="f.sealed">留样已经密封、贴好标签</el-checkbox>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="d.visible = false">取消</el-button>
      <el-button type="primary" :loading="d.saving" :disabled="!d.check?.canTake" @click="submit">保存留样</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import LoadError from './LoadError.vue'
import { fmtQty } from '../utils/format'
import { latestOnly } from '../utils/latest'

// 登记关键原料留样，留样台账和物料检验放行共用
const emit = defineEmits(['saved'])
const d = reactive({ visible: false, saving: false, batchId: null, check: null, warehouses: [], error: '' })
const f = reactive({ qty: null, warehouseId: null, location: '', retainUntil: null, makerName: '', sealed: false })
const latest = latestOnly()

async function open(batchId) {
  const current = latest()
  Object.assign(d, { visible: true, saving: false, batchId, check: null, warehouses: [], error: '' })
  try {
    const [check, warehouses] = await Promise.all([
      http.get(`/key-materials/batches/${batchId}`, { silent: true }), http.get(`/batches/${batchId}/retain-warehouses`, { silent: true })
    ])
    if (!current()) return
    Object.assign(f, { qty: check.minQty, warehouseId: warehouses.length === 1 ? warehouses[0].id : null, location: '', retainUntil: check.minUntil, makerName: '', sealed: false })
    Object.assign(d, { check, warehouses })
  } catch (e) {
    if (current()) d.error = e.message
  }
}
async function submit() {
  if (!(f.qty >= d.check.minQty)) return ElMessage.warning(`留样数量至少 ${fmtQty(d.check.minQty)} ${d.check.unit}`)
  if (!f.warehouseId) return ElMessage.warning('请选择从哪个仓扣')
  if (!f.location.trim()) return ElMessage.warning('请填写存放位置')
  if (!f.retainUntil) return ElMessage.warning('请填写留样保存到哪天')
  if (!d.check.makerName && !f.makerName.trim()) return ElMessage.warning('请填写生产企业')
  if (!f.sealed) return ElMessage.warning('请确认留样已经密封、贴好标签')
  d.saving = true
  try {
    const r = await http.post(`/key-materials/batches/${d.batchId}/samples`, f)
    ElMessage.success(`留样 ${r.sample.sampleNo} 已登记，保存至 ${r.sample.retainUntil}`)
    d.visible = false
    emit('saved', r)
  } finally {
    d.saving = false
  }
}
defineExpose({ open })
</script>

<style scoped>
.hint { margin: -4px 0 12px; }
</style>
