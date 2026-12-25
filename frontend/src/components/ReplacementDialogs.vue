<template>
  <div>
    <el-dialog v-model="st.visible" :title="`改为换货：${st.row?.returnNo || ''}`" width="460px" append-to-body :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p style="margin-top:0">{{ st.row?.supplierName }}：{{ st.row?.itemName }}，换 {{ fmtQty(leftOf(st.row)) }} {{ st.row?.unit }}。</p>
        <el-form-item label="期望换货到货">
          <el-date-picker id="rp-expected" v-model="st.expectedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x < startOfBusinessDay()" style="width:100%" />
        </el-form-item>
        <p class="muted small">退掉的货款照样不计或冲减，换来的货检验放行后按原采购单的单价结算。</p>
      </el-form>
      <template #footer>
        <el-button @click="st.visible = false">取消</el-button>
        <el-button type="primary" :loading="st.saving" @click="submitStart">改为换货</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="rp.visible" :title="`登记供应商回复：${rp.row?.returnNo || ''}`" width="460px" append-to-body :close-on-click-modal="false">
      <p class="muted small" style="margin-top:0">{{ rp.row?.supplierName }} 没有启用门户账号，请按对方的答复填写。</p>
      <ReplacementReplyFields v-model="rp.form" />
      <template #footer>
        <el-button @click="rp.visible = false">取消</el-button>
        <el-button type="primary" :loading="rp.saving" @click="submitReply">保存回复</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="rv.visible" :title="`换货收货：${rv.row?.returnNo || ''}`" width="760px" append-to-body :close-on-click-modal="false">
      <p class="muted small" style="margin-top:0">供应商：{{ rv.row?.supplierName }} · 采购单 <span class="mono">{{ rv.row?.poNo }}</span>。收货后生成新的待检批次，原采购单的已收数量不变。几个批号一起到的，分几次收。</p>
      <el-alert v-for="w in rv.warnings" :key="w" type="warning" :closable="false" show-icon :title="w" style="margin-bottom:8px" />
      <p><b>{{ rv.row?.itemName }}</b> <span class="muted small">还没换回 {{ fmtQty(leftOf(rv.row)) }} {{ rv.row?.unit }}{{ rv.row?.shelfMonths ? ` · 保质期 ${rv.row.shelfMonths} 个月` : '' }}</span></p>
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="本次收货数量"><el-input-number id="rp-qty" v-model="rv.qty" :min="0" :max="Number(leftOf(rv.row))" :precision="4" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="供应商批号">
            <el-input id="rp-ext" v-model="rv.extBatchNo" maxlength="60" placeholder="来料标签上的批号" />
            <p v-if="sameLot" class="warn small" style="margin:4px 0 0;line-height:1.4">和退回的那批批号相同，请核对是不是把原来的货又发回来了</p>
          </el-form-item>
          <el-form-item label="生产日期"><el-date-picker id="rp-mfg" v-model="rv.mfgDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
          <el-form-item label="有效期至"><el-date-picker id="rp-exp" v-model="rv.expDate" type="date" value-format="YYYY-MM-DD" placeholder="可留空" style="width:100%" /></el-form-item>
          <el-form-item label="入库仓">
            <el-select id="rp-wh" v-model="rv.warehouseId" style="width:100%">
              <el-option v-for="w in rd.ownWarehouses.value" :key="w.id" :value="w.id" :label="w.name" />
            </el-select>
          </el-form-item>
          <el-form-item label="送货单号（选填）"><el-input id="rp-delivery" v-model="rv.deliveryNo" maxlength="60" /></el-form-item>
          <el-form-item label="生产企业（按包装标签）" style="grid-column:1 / -1">
            <el-input id="rp-maker" v-model="rv.makerName" maxlength="100" list="rp-makers" placeholder="没填的，检验放行前要补登" />
            <datalist id="rp-makers"><option v-for="m in makers" :key="m" :value="m" /></datalist>
          </el-form-item>
        </div>
      </el-form>
      <div class="check-head">
        <b>来料验收</b><span class="muted small">　对照实物逐项选。现在没空可以先收货，检验放行前到“来料验收”页签补登。</span>
        <el-button size="small" @click="restOk">其余都符合</el-button>
      </div>
      <ReceiptCheckFields v-if="rv.row" v-model="rv.check" :items="checkItems(rv.row.itemType)" :name="rv.row.itemName" />
      <template #footer>
        <el-button @click="rv.visible = false">取消</el-button>
        <el-button type="primary" :loading="rv.saving" :disabled="rv.checking" @click="submitReceive">确认收货</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import ReceiptCheckFields from './ReceiptCheckFields.vue'
import ReplacementReplyFields from './ReplacementReplyFields.vue'
import { fmtQty, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { checkItems, checkProblem, isBlank, newCheck } from '../utils/receiptCheck'
import { useRefData } from '../utils/refdata'
import { newReply, replyBody, replyProblem } from '../utils/replacement'
import { useSourceCheck } from '../utils/sources'

/** 供应商换货的几个弹窗：改为换货、登记回复、收货、不再换货。退供台账和换货跟踪共用。 */
const emit = defineEmits(['saved'])
const rd = useRefData()
const sources = useSourceCheck()
const leftOf = (row) => (row?.replacement ? row.replacement.left : row?.qty)

const st = reactive({ visible: false, saving: false, row: null, expectedOn: null })
function start(row) { Object.assign(st, { visible: true, saving: false, row, expectedOn: null }) }
async function submitStart() {
  if (!st.expectedOn) return ElMessage.warning('请填写期望换货什么时候到')
  st.saving = true
  try {
    await http.post(`/supplier-returns/${st.row.id}/replacement`, { expectedOn: st.expectedOn })
    ElMessage.success('已改为换货，到货后在“换货跟踪”收货')
    st.visible = false
    emit('saved')
  } finally {
    st.saving = false
  }
}

const rp = reactive({ visible: false, saving: false, row: null, form: newReply() })
function reply(row) { Object.assign(rp, { visible: true, saving: false, row, form: newReply(row.replacement) }) }
async function submitReply() {
  const problem = replyProblem(rp.form)
  if (problem) return ElMessage.warning(problem)
  rp.saving = true
  try {
    await http.post(`/supplier-returns/${rp.row.id}/replacement/reply`, replyBody(rp.form))
    ElMessage.success('供应商的回复已登记')
    rp.visible = false
    emit('saved')
  } finally {
    rp.saving = false
  }
}

const blank = () => ({ qty: undefined, extBatchNo: '', mfgDate: today(), expDate: null, warehouseId: null, makerName: '', deliveryNo: '', check: newCheck() })
const rv = reactive({ visible: false, saving: false, checking: false, row: null, warnings: [], ...blank() })
const sameLot = computed(() => !!rv.row && rv.extBatchNo.trim() === rv.row.extBatchNo)
const makers = computed(() => sources.makers(rv.row?.supplierId, rv.row?.itemId))
const latest = latestOnly()
async function receive(row) {
  await rd.ready()
  const current = latest()
  Object.assign(rv, blank(), { visible: true, saving: false, checking: true, row, warnings: [], qty: Number(leftOf(row)), warehouseId: rd.ownWarehouses.value[0]?.id })
  const [warnings] = await Promise.all([
    http.get(`/supplier-returns/${row.id}/replacement/warnings`, { silent: true }).catch(() => ['没能核对供应商名录和禁用物料，请先联系质量部确认再收货']),
    sources.check([row.supplierId], [row.itemId])
  ])
  if (!current()) return
  rv.warnings = warnings
  rv.checking = false
  if (makers.value.length === 1 && !rv.makerName) rv.makerName = makers.value[0]
}
// 还没选的都选符合；进口检验检疫适不适用要自己选
function restOk() {
  for (const i of checkItems(rv.row.itemType)) if (i.item !== 'IMPORT' && !rv.check.results[i.item]) rv.check.results[i.item] = 'OK'
}
async function submitReceive() {
  if (!(rv.qty > 0)) return ElMessage.warning('请填写收货数量')
  if (!rv.extBatchNo.trim()) return ElMessage.warning('请填写供应商批号')
  const unchecked = isBlank(rv.check)
  const problem = unchecked ? '' : checkProblem(rv.check, rv.row.itemType)
  if (problem) return ElMessage.warning(problem)
  rv.saving = true
  try {
    const res = await http.post(`/supplier-returns/${rv.row.id}/replacement/receipts`, {
      qty: rv.qty, extBatchNo: rv.extBatchNo, mfgDate: rv.mfgDate, expDate: rv.expDate, warehouseId: rv.warehouseId,
      makerName: rv.makerName.trim() || null, check: unchecked ? null : { ...rv.check, deliveryNo: rv.deliveryNo }
    })
    ElMessage.success(`换货已收，生成待检批次 ${res.batchNo}${unchecked ? '。还没登记来料验收，检验放行前请补登' : ''}`)
    rv.visible = false
    emit('saved')
  } finally {
    rv.saving = false
  }
}

async function giveUp(row) {
  let reason
  try {
    reason = (await ElMessageBox.prompt(`还没换回的 ${fmtQty(leftOf(row))} ${row.unit} 不再等，按退货处理，货款不用另外调整。请写明原因。`, `不再换货 ${row.returnNo}`,
      { confirmButtonText: '不再换货', cancelButtonText: '继续等', inputValidator: (v) => (!v?.trim() ? '请写明原因' : v.trim().length > 300 ? '原因最多 300 字' : true) })).value
  } catch { return }
  await http.post(`/supplier-returns/${row.id}/replacement/give-up`, { reason })
  ElMessage.success('已改为不再换货')
  emit('saved')
}

defineExpose({ start, reply, receive, giveUp })
</script>

<style scoped>
.check-head { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; margin: 4px 0; }
.check-head .el-button { margin-left: auto; }
.warn { color: var(--el-color-warning); }
</style>
