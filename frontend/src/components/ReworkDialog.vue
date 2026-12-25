<template>
  <el-dialog v-model="d.visible" :title="`下返工单：${d.basis?.batchNo || ''}`" width="600px" :close-on-click-modal="false" append-to-body>
    <template v-if="d.basis">
      <el-alert v-if="d.basis.problem" type="error" :closable="false" show-icon :title="d.basis.problem" />
      <el-form v-else label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">{{ d.basis.fgName }}，交原来的受托厂 {{ d.basis.factoryName }} 返工。质量部门批准后才能发料。返工后是新的批次，生产日期和有效期（{{ d.basis.expDate }}）沿用原批次，要重新检验和上市放行。</p>
        <div class="form-grid">
          <el-form-item :label="`返工数量（最多 ${fmtQty(d.basis.available)} ${d.basis.unit}）`"><el-input-number id="rk-qty" v-model="d.qty" :min="0" :max="Number(d.basis.available)" :precision="0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="计划完工日期"><el-date-picker id="rk-date" v-model="d.plannedDate" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x < startOfBusinessDay()" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="不合格原因分析"><el-input id="rk-reason" v-model="d.reason" type="textarea" :rows="2" maxlength="500" placeholder="如：灌装压盖力矩不足，漏液" /></el-form-item>
        <el-form-item label="能不能返工的评估"><el-input id="rk-assessment" v-model="d.assessment" type="textarea" :rows="2" maxlength="500" placeholder="如：料体检验合格，只换泵头，不影响安全和功效" /></el-form-item>
        <el-form-item label="返工方案（受托厂会看到）"><el-input id="rk-plan" v-model="d.plan" type="textarea" :rows="3" maxlength="1000" placeholder="写清做哪几步、要换什么包材、返工后检验哪些项目" /></el-form-item>
        <el-form-item label="返工控制文件编号"><el-input id="rk-doc" v-model="d.docNo" maxlength="60" /></el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="d.visible = false">取消</el-button>
      <el-button v-if="!d.basis?.problem" type="primary" :loading="d.saving" @click="submit">交质量部门批准</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { fmtQty, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'

/** 对不合格的委托生产成品下返工单，open(batchId) 打开。 */
const emit = defineEmits(['created'])
const d = reactive({ visible: false, saving: false, basis: null, qty: undefined, plannedDate: null, reason: '', assessment: '', plan: '', docNo: '' })
const request = latestOnly()

async function open(batchId) {
  const current = request()
  const basis = await http.get('/mfg-orders/reworks/basis', { params: { batchId } })
  if (!current()) return
  Object.assign(d, { visible: true, saving: false, basis, qty: Number(basis.available) || undefined, plannedDate: today(), reason: '', assessment: '', plan: '', docNo: '' })
}
async function submit() {
  if (!(d.qty > 0)) return ElMessage.warning('请填写返工数量')
  if (![d.reason, d.assessment, d.plan, d.docNo].every((x) => x.trim())) return ElMessage.warning('请填写原因分析、评估、返工方案和控制文件编号')
  d.saving = true
  try {
    const mo = await http.post('/mfg-orders/reworks', {
      batchId: d.basis.batchId, qty: d.qty, plannedDate: d.plannedDate, reason: d.reason, assessment: d.assessment, plan: d.plan, docNo: d.docNo
    })
    ElMessage.success(`返工单 ${mo.moNo} 已保存，等质量部门批准`)
    d.visible = false
    emit('created')
  } finally {
    d.saving = false
  }
}
defineExpose({ open })
</script>
