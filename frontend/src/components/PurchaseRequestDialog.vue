<template>
  <el-dialog v-model="f.visible" :title="f.id ? `${f.returned ? '改好重新提交' : '修改采购申请'}：${f.requestNo}` : '提交采购申请'" width="640px" :close-on-click-modal="false" append-to-body>
    <el-alert v-if="f.returned" type="warning" :closable="false" show-icon :title="`退回原因：${f.returned}`" style="margin-bottom:12px" />
    <el-form label-position="top" @submit.prevent>
      <div class="form-grid">
        <el-form-item label="哪天前要用">
          <el-date-picker id="pq-needed" v-model="f.neededBy" type="date" value-format="YYYY-MM-DD" :disabled-date="(d) => d < startOfBusinessDay()" style="width:100%" />
        </el-form-item>
        <el-form-item label="为哪张生产单备料（选填）">
          <el-select id="pq-mo" v-model="f.moId" filterable clearable :loading="f.loadingMos" placeholder="选择没完工的生产单" style="width:100%">
            <el-option v-for="m in f.mos" :key="m.id" :value="m.id" :label="`${m.moNo} · ${m.fgName}`" />
          </el-select>
        </el-form-item>
      </div>
      <el-form-item label="用途"><el-input id="pq-reason" v-model="f.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：7 月精华液大货备料" /></el-form-item>
      <el-form-item label="要买的物料">
        <div style="width:100%">
          <div v-for="(l, i) in f.lines" :key="i" class="line">
            <el-select :id="`pq-item-${i}`" v-model="l.itemId" :aria-label="`第 ${i + 1} 行物料`" placeholder="选择物料" filterable @change="loadNow">
              <el-option v-for="m in rd.materials.value" :key="m.id" :value="m.id" :disabled="m.banned" :label="`${m.code} ${m.name}${m.banned ? '（禁用原料）' : ''}`" />
            </el-select>
            <div class="qty">
              <el-input-number :id="`pq-qty-${i}`" v-model="l.qty" :aria-label="`第 ${i + 1} 行数量`" :min="0" :precision="rd.item(l.itemId)?.itemType === 'PK' ? 0 : 4" :controls="false" placeholder="数量" style="width:100%" />
              <span class="muted small">{{ rd.item(l.itemId)?.unit }}</span>
            </div>
            <el-button text :disabled="f.lines.length === 1" :aria-label="`删除第 ${i + 1} 行`" @click="f.lines.splice(i, 1)">删除</el-button>
            <el-input v-model="l.note" class="wide" maxlength="200" :aria-label="`第 ${i + 1} 行说明`" placeholder="规格、颜色等说明（选填）" />
            <p v-if="now[l.itemId]" class="muted small wide note">{{ stockText(now[l.itemId], rd.item(l.itemId)?.unit) }}</p>
          </div>
          <el-button size="small" @click="f.lines.push(newLine())">添加一行</el-button>
        </div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="f.visible = false">取消</el-button>
      <el-button type="primary" :loading="f.saving" @click="submit">{{ f.id ? '保存并提交申请' : '提交采购申请' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { startOfBusinessDay } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { stockText, useMaterialsNow } from '../utils/purchaseRequest'

/** 提采购申请，或申请人改自己的申请。采购申请页签和补货建议共用。 */
const props = defineProps({ rd: { type: Object, required: true } })
const emit = defineEmits(['saved'])
const newLine = () => ({ itemId: null, qty: undefined, note: '' })
const f = reactive({ visible: false, saving: false, id: null, requestNo: '', returned: '', neededBy: null, moId: null, reason: '', lines: [newLine()], mos: [], loadingMos: false })
const { now, load } = useMaterialsNow()
const loadNow = () => load(f.lines.map((l) => l.itemId))

/** row：要改的申请；其余是新申请预填的内容。 */
async function open({ row, neededBy = null, moId = null, reason = '', lines } = {}) {
  await props.rd.ready()
  Object.assign(f, {
    visible: true, saving: false, id: row?.id || null, requestNo: row?.requestNo || '', returned: row?.status === 'RETURNED' ? row.decisionNote : '',
    neededBy: row?.neededBy || neededBy, moId: row?.moId || moId, reason: row?.reason || reason,
    lines: (row?.lines || lines)?.map((l) => ({ itemId: l.itemId, qty: Number(l.qty), note: l.note || '' })) || [newLine()]
  })
  loadNow()
  loadMos()
}

const latestMos = latestOnly()
async function loadMos() {
  const current = latestMos()
  f.loadingMos = true
  try {
    const list = await http.get('/mfg-orders', { silent: true }).catch(() => [])
    if (current()) f.mos = list.filter((m) => m.status === 'PLANNED' || m.status === 'ISSUED')
  } finally {
    if (current()) f.loadingMos = false
  }
}

async function submit() {
  const lines = f.lines.filter((l) => l.itemId || l.qty).map((l) => ({ itemId: l.itemId, qty: l.qty, note: l.note }))
  if (!f.neededBy || !f.reason.trim()) return ElMessage.warning('请填写哪天前要用和用途')
  if (!lines.length || lines.some((l) => !l.itemId || !(l.qty > 0))) return ElMessage.warning('请把每一行的物料和数量填完整')
  const body = { neededBy: f.neededBy, moId: f.moId || null, reason: f.reason, lines }
  f.saving = true
  try {
    const r = f.id ? await http.put(`/purchase-requests/${f.id}`, body) : await http.post('/purchase-requests', body)
    ElMessage.success(`采购申请 ${r.requestNo} 已提交，等采购批准`)
    f.visible = false
    emit('saved', r)
  } finally {
    f.saving = false
  }
}

defineExpose({ open })
</script>

<style scoped>
.line { display: grid; grid-template-columns: minmax(0, 1fr) 150px 60px; gap: 6px 8px; align-items: center; margin-bottom: 14px; }
.qty { display: flex; align-items: center; gap: 6px; }
.wide { grid-column: 1 / -1; }
.note { margin: 0; line-height: 1.5; }
@media (max-width: 768px) { .line { grid-template-columns: minmax(0, 1fr) 60px; } .line > .el-select { grid-column: 1 / -1; } }
</style>
