<template>
  <el-dialog v-model="visible" :title="`变更采购单：${po?.poNo || ''}`" width="720px">
    <p class="muted small" style="margin-top:0">{{ po?.approvalStatus === 'PENDING'
      ? '这张单还在等审批，改完以后审批人看到的就是新内容，改过的人不能审批。'
      : '保存后是新的一版，供应商要重新确认。金额变大并达到审批线，或单价高于协议价超出免签额度的，另一位同事批准后才生效。' }}</p>
    <el-form label-position="top" @submit.prevent>
      <div v-for="l in lines" :key="l.poLineId" class="line-edit">
        <el-form-item :label="`${l.itemName}（已收 ${fmtQty(l.receivedQty)}，现在订购 ${fmtQty(l.oldQty)} ${l.unit}）`">
          <el-input-number :id="`ch-qty-${l.poLineId}`" v-model="l.qty" :min="0" :precision="4" :controls="false" style="width:100%" />
        </el-form-item>
        <el-form-item label="生产企业（选填）">
          <el-input :id="`ch-line-maker-${l.poLineId}`" v-model="l.makerName" maxlength="100" placeholder="留空不填或保持原值" />
        </el-form-item>
      </div>
      <div v-for="(l, i) in added" :key="i" class="added">
        <el-form-item :label="`新加的物料 ${i + 1}`" class="wide">
          <el-select :id="`ch-item-${i}`" v-model="l.itemId" placeholder="选择物料" filterable style="width:100%">
            <el-option v-for="m in choices" :key="m.id" :value="m.id" :disabled="m.banned" :label="`${m.code} ${m.name}${m.banned ? '（禁用原料）' : ''}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="数量"><el-input-number :id="`ch-new-qty-${i}`" v-model="l.qty" :min="0" :precision="4" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="含税单价"><el-input-number :id="`ch-price-${i}`" v-model="l.unitPrice" :min="0" :precision="4" :controls="false" placeholder="留空取协议价" style="width:100%" /></el-form-item>
        <el-form-item label="税率 %"><el-input-number :id="`ch-tax-${i}`" v-model="l.taxRate" :min="0" :max="100" :precision="2" :controls="false" placeholder="留空取默认" style="width:100%" /></el-form-item>
        <el-form-item label="生产企业（选填）"><el-input :id="`ch-maker-${i}`" v-model="l.makerName" maxlength="100" /></el-form-item>
        <el-button text class="wide" @click="added.splice(i, 1)">删除这一行</el-button>
      </div>
      <el-button size="small" style="margin-bottom:14px" @click="added.push(blank())">加物料</el-button>
      <p class="muted small" style="margin-top:0">一点都没收的物料改成 0，就是不要了。已收和供应商已通知发货的数量不能减掉。</p>
      <el-form-item label="期望到货日（选填，修改后供应商须重新确认交期）">
        <el-date-picker id="ch-expected-date" v-model="expectedDate" type="date" value-format="YYYY-MM-DD" placeholder="不修改则保持原期望到货日" style="width:240px" :disabled-date="(d) => d < startOfToday" />
      </el-form-item>
      <el-form-item label="变更原因"><el-input id="ch-reason" v-model="reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存变更</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="hist.visible" :title="`变更记录：${hist.po?.poNo || ''}`" width="720px">
    <LoadError v-if="hist.error" :message="hist.error" :loading="hist.loading" @retry="openHistory(hist.po)" />
    <el-table v-else :data="hist.rows" v-loading="hist.loading" size="small" empty-text="没有改过数量，也没有加过物料" scrollbar-tabindex="0">
      <el-table-column label="版本" width="100"><template #default="{ row }">{{ row.status === 'APPLIED' ? `第 ${row.revisionNo} 版` : row.statusLabel }}</template></el-table-column>
      <el-table-column label="改了什么" min-width="220">
        <template #default="{ row }">
          <div v-if="row.newExpectedDate">期望到货日 <span class="mono">{{ row.oldExpectedDate || '未设' }} → <b>{{ row.newExpectedDate }}</b></span></div>
          <div v-for="(l, i) in row.lines" :key="i">{{ l.itemName }} <span class="mono">{{ l.oldQty == null ? '新加' : `${fmtQty(l.oldQty)} →` }} <b>{{ fmtQty(l.qty) }}</b> {{ l.unit }}</span><span v-if="l.makerName && l.makerName !== l.oldMakerName" class="muted small">（生产企业：{{ l.oldMakerName || '未填' }} → {{ l.makerName }}）</span></div>
        </template>
      </el-table-column>
      <el-table-column label="原因 / 申请人" min-width="170"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.requestedBy }} · {{ fmtTime(row.requestedAt) }}</div></template></el-table-column>
      <el-table-column label="审批" min-width="150"><template #default="{ row }"><template v-if="row.decidedBy">{{ row.statusLabel }}{{ row.decisionNote ? `：${row.decisionNote}` : '' }}<div class="muted small">{{ row.decidedBy }} · {{ fmtTime(row.decidedAt) }}</div></template><span v-else class="muted small">{{ row.status === 'PENDING' ? '等另一位同事审批' : '不用审批' }}</span></template></el-table-column>
    </el-table>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import LoadError from './LoadError.vue'
import { latestOnly } from '../utils/latest'
import { useRefData } from '../utils/refdata'
import { fmtQty, fmtTime, startOfBusinessDay } from '../utils/format'

const emit = defineEmits(['saved'])
const rd = useRefData()
const visible = ref(false)
const saving = ref(false)
const po = ref(null)
const lines = ref([])
const added = ref([])
const expectedDate = ref(null)
const reason = ref('')
const startOfToday = startOfBusinessDay()
const blank = () => ({ itemId: null, qty: undefined, unitPrice: undefined, taxRate: undefined, makerName: '' })
const choices = computed(() => rd.materials.value.filter((m) => !lines.value.some((l) => l.itemId === m.id)))

function open(order) {
  rd.load()
  po.value = order
  lines.value = order.lines.map((l) => ({ poLineId: l.id, itemId: l.itemId, itemName: l.itemName, unit: l.unit, receivedQty: l.receivedQty, oldQty: l.qty, qty: Number(l.qty), oldMakerName: l.makerName || '', makerName: l.makerName || '' }))
  added.value = []
  expectedDate.value = order.expectedDate || null
  reason.value = ''
  saving.value = false
  visible.value = true
}

async function submit() {
  if (lines.value.some((l) => l.qty == null)) return ElMessage.warning('数量不能留空，不要的物料请填 0')
  const changed = lines.value
    .filter((l) => l.qty !== Number(l.oldQty) || (l.makerName || '').trim() !== (l.oldMakerName || '').trim())
    .map(({ poLineId, qty, makerName }) => ({ poLineId, qty, makerName: (makerName || '').trim() || null }))
  const news = added.value.filter((l) => l.itemId || l.qty)
  if (news.some((l) => !l.itemId || !(l.qty > 0))) return ElMessage.warning('请把新加的物料和数量填完整')
  const dateChanged = !!expectedDate.value && expectedDate.value !== (po.value.expectedDate || null)
  if (!changed.length && !news.length && !dateChanged) return ElMessage.warning('数量、生产企业和期望到货日都没有变化，也没有加物料')
  if (!reason.value.trim()) return ElMessage.warning('请填写变更原因')
  saving.value = true
  try {
    const res = await http.post(`/purchase-orders/${po.value.id}/changes`, {
      lines: changed, reason: reason.value, expectedDate: dateChanged ? expectedDate.value : null,
      added: news.map((l) => ({ itemId: l.itemId, qty: l.qty, unitPrice: l.unitPrice > 0 ? l.unitPrice : null, taxRate: l.taxRate ?? null, makerName: l.makerName.trim() || null }))
    })
    if (res.applied) ElMessage.success(`${res.order.poNo} 已更新`)
    else ElMessage.warning('变更已提交，等另一位同事批准后生效')
    visible.value = false
    emit('saved')
  } finally {
    saving.value = false
  }
}

const hist = reactive({ visible: false, loading: false, error: '', po: null, rows: [] })
const latestHistory = latestOnly()
async function openHistory(order) {
  const current = latestHistory()
  Object.assign(hist, { visible: true, loading: true, error: '', po: order, rows: [] })
  try {
    const rows = await http.get(`/purchase-orders/${order.id}/changes`, { silent: true })
    if (current()) hist.rows = rows
  } catch (e) {
    if (current()) hist.error = e.message
  } finally {
    if (current()) hist.loading = false
  }
}
defineExpose({ open, openHistory })
</script>

<style scoped>
.line-edit { display: grid; grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr); gap: 0 12px; }
.added { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 12px; padding: 10px 12px 4px; margin-bottom: 12px; border: 1px solid var(--el-border-color-light); border-radius: 8px; }
.added .wide { grid-column: 1 / -1; justify-self: stretch; }
.added > .el-button { justify-self: start; }
</style>
