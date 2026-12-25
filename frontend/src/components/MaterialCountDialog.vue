<template>
  <el-dialog v-model="d.visible" :title="`${offline ? '登记寄存仓盘点' : '提交寄存仓盘点'}：${d.name}`" width="640px" :close-on-click-modal="false" append-to-body>
    <el-form label-position="top" @submit.prevent>
      <p class="muted small top">按实物逐批清点，每一批都要填，没有实物的填 0。和账面有差异的写明情况，{{ offline ? '再由质量部门处理' : '品牌方质量部会核实处理' }}。</p>
      <div class="form-row">
        <el-form-item label="盘点日期"><el-date-picker id="mc-date" v-model="d.countedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" /></el-form-item>
        <el-form-item label="盘点人"><el-input id="mc-counter" v-model="d.counter" maxlength="64" :placeholder="offline ? '盘点表上的姓名' : '留空按当前账号'" /></el-form-item>
      </div>
      <div v-for="l in d.lines" :key="l.batchId" class="line">
        <div>
          <b>{{ l.itemName }}</b>
          <div class="muted small"><span class="mono">{{ l.batchNo }}</span> · 账面 {{ fmtQty(l.qty) }} {{ l.unit }}</div>
        </div>
        <el-input-number :id="`mc-qty-${l.batchId}`" v-model="l.countedQty" :aria-label="`${l.itemName} ${l.batchNo} 的实盘数量`" placeholder="实盘数量" :min="0" :precision="4" :controls="false" />
        <el-input v-if="differs(l)" :id="`mc-note-${l.batchId}`" v-model="l.note" class="wide" maxlength="300" :aria-label="`${l.itemName} ${l.batchNo} 的差异说明`" placeholder="差异说明，如：称量损耗没有登记" />
      </div>
      <el-form-item label="账上没有、现场却有的料" class="extra"><el-input id="mc-extra" v-model="d.extraNote" maxlength="300" placeholder="没有的留空；有的写物料、批号和数量" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="d.visible = false">取消</el-button>
      <el-button type="primary" :loading="d.saving" @click="submit">{{ offline ? '保存盘点结果' : '提交盘点结果' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { fmtQty, startOfBusinessDay, today } from '../utils/format'

/** 寄存物料对账：受托厂在门户报实盘，或品牌方照线下盘点表登记（offline）。done 事件带回最新的数据。 */
const props = defineProps({ base: { type: String, required: true }, offline: { type: Boolean, default: false } })
const emit = defineEmits(['done'])

const d = reactive({ visible: false, saving: false, warehouseId: null, name: '', countedOn: '', counter: '', extraNote: '', lines: [] })
const differs = (l) => l.countedQty != null && l.countedQty !== Number(l.qty)

/** rows 是这个寄存仓料账的全部批次。 */
function open(site, rows) {
  Object.assign(d, {
    visible: true, saving: false, warehouseId: site.warehouseId, name: site.warehouseName, countedOn: today(), counter: '', extraNote: '',
    lines: rows.map((r) => ({ batchId: r.batchId, batchNo: r.batchNo, itemName: r.itemName, unit: r.unit, qty: r.qty, countedQty: undefined, note: '' }))
  })
}

async function submit() {
  if (d.saving) return
  if (!d.countedOn) return ElMessage.warning('请选择盘点日期')
  if (props.offline && !d.counter.trim()) return ElMessage.warning('请填写盘点人')
  const empty = d.lines.find((l) => l.countedQty == null)
  if (empty) return ElMessage.warning(`请填写 ${empty.itemName} ${empty.batchNo} 的实盘数量，没有实物的填 0`)
  const silent = d.lines.find((l) => differs(l) && !l.note.trim())
  if (silent) return ElMessage.warning(`请写明 ${silent.itemName} ${silent.batchNo} 的差异情况`)
  d.saving = true
  try {
    const data = await http.post(`${props.base}/counts`, {
      warehouseId: d.warehouseId, countedOn: d.countedOn, counter: d.counter || null, extraNote: d.extraNote || null,
      lines: d.lines.map((l) => ({ batchId: l.batchId, countedQty: l.countedQty, note: differs(l) ? l.note : null }))
    })
    ElMessage.success(d.lines.some(differs) || d.extraNote.trim() ? '盘点已保存，差异等质量部门处理' : '盘点已保存，账实相符')
    d.visible = false
    emit('done', data)
  } finally {
    d.saving = false
  }
}

defineExpose({ open })
</script>

<style scoped>
.top { margin-top: 0; line-height: 1.7; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 200px; }
.line { display: grid; grid-template-columns: minmax(0, 1fr) 140px; gap: 4px 10px; align-items: center; padding: 10px 0; border-top: 1px solid var(--lg-hairline); }
.line :deep(.el-input-number) { width: 100%; }
.wide { grid-column: 1 / -1; }
.extra { margin-top: 10px; }
</style>
