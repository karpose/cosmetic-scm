<template>
  <el-dialog v-model="d.visible" :title="`${offline ? '登记线下签收' : '签收来料'}：${d.moNo}`" width="600px" :close-on-click-modal="false" append-to-body>
    <el-form label-position="top" @submit.prevent>
      <p class="muted small top">实收数量填<b>能用的</b>数量。少到了、有破损或批号对不上的，改数量或勾选问题，并写明情况，{{ offline ? '再由质量部门处理' : '品牌方质量部会处理' }}。</p>
      <div class="form-row">
        <el-form-item label="到货日期"><el-date-picker id="ms-date" v-model="d.receivedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" /></el-form-item>
        <el-form-item v-if="offline" label="受托厂签收人"><el-input id="ms-receiver" v-model="d.receiver" maxlength="64" placeholder="签收单上的姓名" /></el-form-item>
      </div>
      <div v-for="l in d.lines" :key="l.issueId" class="line">
        <div class="info">
          <b>{{ l.itemName }}</b>
          <div class="muted small"><span class="mono">{{ l.batchNo }}</span> · {{ l.typeLabel }} {{ l.sentOn }} 发出 {{ fmtQty(l.sentQty) }} {{ l.unit }}</div>
        </div>
        <el-input-number :id="`ms-qty-${l.issueId}`" v-model="l.receivedQty" :aria-label="`${l.itemName} ${l.batchNo} 的实收数量`" placeholder="实收数量" :min="0" :precision="4" :controls="false" />
        <el-checkbox v-model="l.hasProblem" class="wide">有破损、批号不符等问题</el-checkbox>
        <el-input v-if="bad(l)" :id="`ms-note-${l.issueId}`" v-model="l.problemNote" class="wide" maxlength="300" :aria-label="`${l.itemName} ${l.batchNo} 的差异说明`" placeholder="必填，如：外箱受潮，2 公斤不能用，已隔离" />
      </div>
    </el-form>
    <template #footer>
      <el-button @click="d.visible = false">取消</el-button>
      <el-button type="primary" :loading="d.saving" @click="submit">{{ offline ? '保存签收记录' : '确认签收' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { fmtQty, startOfBusinessDay, today } from '../utils/format'

/** 品牌供料到货签收：受托厂在门户逐批填，或品牌方照线下签收单登记（offline）。done 事件带回最新的数据。 */
const props = defineProps({ base: { type: String, required: true }, offline: { type: Boolean, default: false } })
const emit = defineEmits(['done'])

const d = reactive({ visible: false, saving: false, moId: null, moNo: '', receivedOn: '', receiver: '', lines: [] })
const bad = (l) => l.hasProblem || (l.receivedQty != null && l.receivedQty !== Number(l.sentQty))

/** rows 是同一张委托单待签收的发料明细。 */
function open(rows) {
  Object.assign(d, {
    visible: true, saving: false, moId: rows[0].moId, moNo: rows[0].moNo, receivedOn: today(), receiver: '',
    lines: rows.map((r) => ({ ...r, receivedQty: Number(r.sentQty), hasProblem: false, problemNote: '' }))
  })
}

async function submit() {
  if (d.saving) return
  if (!d.receivedOn) return ElMessage.warning('请选择到货日期')
  if (props.offline && !d.receiver.trim()) return ElMessage.warning('请填写受托厂的签收人')
  const empty = d.lines.find((l) => l.receivedQty == null)
  if (empty) return ElMessage.warning(`请填写 ${empty.itemName} ${empty.batchNo} 的实收数量，没收到的填 0`)
  const silent = d.lines.find((l) => bad(l) && !l.problemNote.trim())
  if (silent) return ElMessage.warning(`请写明 ${silent.itemName} ${silent.batchNo} 的差异情况`)
  d.saving = true
  try {
    const body = {
      receivedOn: d.receivedOn,
      lines: d.lines.map((l) => ({ issueId: l.issueId, receivedQty: l.receivedQty, hasProblem: l.hasProblem, problemNote: bad(l) ? l.problemNote : null }))
    }
    if (props.offline) body.receiver = d.receiver
    const data = await http.post(`${props.base}/receipts/${d.moId}`, body)
    ElMessage.success(d.lines.some(bad) ? '已签收，差异等质量部门处理' : '已签收，数量相符')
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
</style>
