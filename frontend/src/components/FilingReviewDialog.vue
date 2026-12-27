<template>
  <el-dialog v-model="visible" :title="title" width="720px" destroy-on-close>
    <div v-if="row" class="detail">
      <p><el-tag :type="REVIEW_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag> {{ summary }}</p>
      <template v-if="annual">
        <h4>生产、进口情况</h4><p class="text">{{ row.production }}</p>
        <h4>符合法律法规、强制性国家标准、技术规范的情况</h4><p class="text">{{ row.compliance }}</p>
      </template>
      <p v-else-if="row.note" class="text">{{ row.note }}</p>
      <FilingContent v-if="!annual" :row="row" @changed="refresh" />
      <p v-if="row.voidedAt" class="text"><b>作废：</b>{{ row.voidedBy }} {{ fmtTime(row.voidedAt) }}，{{ row.voidReason }}</p>
      <p v-if="!annual && !auth.canSeeFormula()" class="muted small">备案资料含配方，不对销售和只读账号开放。</p>
      <AttachmentList v-else :owner-type="annual ? 'ANNUAL_REPORT' : 'PRODUCT_FILING'" :owner-id="row.id" :can-upload="canFile && !['WITHDRAWN', 'VOID'].includes(row.status)" :title="annual ? '报告和回执' : '备案资料'" empty-text="还没有上传" />

      <template v-if="rounds.length">
        <h4>审核记录</h4>
        <div v-for="r in rounds" :key="r.roundNo" class="round">
          <p><b>第 {{ r.roundNo }} 轮：{{ r.passed ? '通过' : '要整改' }}</b> <span class="muted small">{{ r.reviewedBy }} · {{ fmtTime(r.reviewedAt) }}</span></p>
          <p v-if="r.conclusion" class="text">{{ r.conclusion }}</p>
          <ul class="small"><li v-for="i in r.items.filter((x) => x.result !== 'PASS')" :key="i.item">{{ i.itemLabel }}（{{ i.resultLabel }}）：{{ i.note }}</li></ul>
          <p v-if="r.fixNote" class="text small">整改情况：{{ r.fixNote }}（{{ r.fixedBy }} {{ fmtTime(r.fixedAt) }}）</p>
        </div>
      </template>

      <!-- 审核 -->
      <template v-if="row.status === 'REVIEWING' && isQso && !mine">
        <el-divider />
        <h4>逐项审核</h4>
        <el-alert v-if="facts.length" :closable="false" :type="facts.every(x=>x.ok)?'success':'warning'"
          :title="facts.every(x=>x.ok)?'系统资料核对全部通过':'待核对资料 · '+facts.filter(x=>!x.ok).map(x=>x.itemLabel).join('、')" />
        <p class="muted small">有一项要整改就退回，整改完重新送审；审核通过前不能提交。<template v-if="!annual">没上传备案资料的不能通过。</template></p>
        <el-form label-position="top" @submit.prevent>
          <div v-for="i in form.items" :key="i.item" class="item">
            <div class="ihead">
              <span><b>{{ i.label }}</b><span v-if="factOf(i.item)" class="small" :class="factOf(i.item).ok ? 'muted' : 'warn'"> · {{ factOf(i.item).detail }}</span></span>
              <el-radio-group v-model="i.result" size="small" :aria-label="`${i.label}审核结果`">
                <el-radio-button value="PASS">符合</el-radio-button><el-radio-button value="FIX">要整改</el-radio-button><el-radio-button v-if="!annual" value="NA">不适用</el-radio-button>
              </el-radio-group>
            </div>
            <el-input v-if="i.result && i.result !== 'PASS'" v-model="i.note" size="small" maxlength="300" :aria-label="`${i.label}说明`" :placeholder="i.result === 'FIX' ? '要整改什么' : '为什么不适用'" />
          </div>
          <el-form-item label="审核意见（选填）"><el-input id="fr-conclusion" v-model="form.conclusion" type="textarea" :rows="2" maxlength="500" /></el-form-item>
          <el-form-item label="签批密码"><el-input id="fr-pwd" v-model="form.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="review" /></el-form-item>
        </el-form>
        <el-button type="primary" :loading="saving" @click="review">{{ form.items.some((i) => i.result === 'FIX') ? '签批退回整改' : '签批审核通过' }}</el-button>
      </template>
      <p v-else-if="row.status === 'REVIEWING'" class="muted small">{{ isQso ? '自己登记或送审的，要由另一位质量安全负责人审核。' : '等质量安全负责人审核。' }}</p>

      <!-- 整改后送审 -->
      <template v-else-if="row.status === 'REJECTED' && canFile">
        <el-divider />
        <el-form label-position="top" @submit.prevent>
          <template v-if="annual">
            <el-form-item label="生产、进口情况"><el-input id="fr-production" v-model="form.production" type="textarea" :rows="3" maxlength="1000" /></el-form-item>
            <el-form-item label="符合法规和标准的情况"><el-input id="fr-compliance" v-model="form.compliance" type="textarea" :rows="3" maxlength="1000" /></el-form-item>
          </template>
          <el-form-item label="整改情况"><el-input id="fr-fix" v-model="form.fixNote" type="textarea" :rows="2" maxlength="500" /></el-form-item>
        </el-form>
        <el-button v-if="!annual && ['INITIAL', 'CHANGE'].includes(row.applyKind)" @click="emit('edit', row)">{{ row.applyKind === 'CHANGE' ? '修改变更事项' : '修改生产企业' }}</el-button>
        <el-button type="primary" :loading="saving" @click="resubmit">整改完成，重新送审</el-button>
      </template>

      <!-- 登记提交 -->
      <template v-else-if="row.status === 'APPROVED' && canFile">
        <el-divider />
        <p class="muted small">{{ annual ? '在备案平台提交年度报告后，在这里登记。' : '向药监部门提交后，在这里登记。' }}</p>
        <el-form label-position="top" @submit.prevent>
          <el-form-item label="提交日期"><el-date-picker id="fr-date" v-model="form.submittedDate" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width:100%" /></el-form-item>
          <el-form-item v-if="annual" label="回执编号（选填）"><el-input id="fr-receipt" v-model="form.receiptNo" maxlength="60" /></el-form-item>
        </el-form>
        <el-button type="primary" :loading="saving" @click="submit">登记已提交</el-button>
        <el-button v-if="!annual" @click="reopen">资料有变动，重新送审</el-button>
      </template>
    </div>
    <template #footer>
      <el-button v-if="row && annual && canVoid && row.status !== 'VOID'" type="danger" plain @click="invalidate">作废</el-button>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { REVIEW_TAG } from '../utils/filing'
import { fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import AttachmentList from './AttachmentList.vue'
import FilingContent from './FilingContent.vue'

// 备案资料和年度报告共用：看审核记录，按状态审核、整改后送审、登记提交
const props = defineProps({ annual: { type: Boolean, default: false } })
const emit = defineEmits(['changed', 'edit'])

const ITEMS = [['NAME', '产品名称'], ['FORMULA', '产品配方'], ['STANDARD', '产品执行的标准'], ['LABEL', '产品标签'], ['TEST_REPORT', '产品检验报告'], ['SAFETY', '产品安全评估'], ['EFFICACY', '功效宣称评价资料']]
const ANNUAL_ITEMS = [['TRUTH', '内容真实'], ['ACCURACY', '内容准确']]

const auth = useAuth()
const isQso = computed(() => auth.hasAny('QSO'))
const canVoid = computed(() => auth.hasAny('QA', 'QSO'))
const canFile = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'QA', 'QSO'))

const visible = ref(false)
const saving = ref(false)
const row = ref(null)
const rounds = ref([])
const facts = ref([])
const form = reactive({ items: [], conclusion: '', password: '', fixNote: '', production: '', compliance: '', submittedDate: '', receiptNo: '' })
const base = computed(() => `/plm/${props.annual ? 'annual-reports' : 'filings'}/${row.value.id}`)
const mine = computed(() => [row.value.preparedBy, row.value.createdBy].includes(auth.user?.username))
const title = computed(() => (row.value ? `${props.annual ? `${row.value.reportYear} 年度报告` : '备案资料'}：${row.value.fgName}` : ''))
const summary = computed(() => {
  const r = row.value
  const parts = props.annual ? [r.filingNo] : [r.filingTypeLabel, r.applyKindLabel, r.versionNo && `配方 V${r.versionNo}`]
  parts.push(r.preparedBy && `${r.preparedBy} 送审`, r.reviewedBy && `${r.reviewedBy} 审核通过`, r.submittedDate && `${r.submittedDate} 提交`, r.receiptNo && `回执 ${r.receiptNo}`)
  return parts.filter(Boolean).join('，')
})
const factOf = (item) => facts.value.find((f) => f.item === item)

const req = latestOnly()
async function open(r) {
  row.value = r
  Object.assign(form, {
    items: (props.annual ? ANNUAL_ITEMS : ITEMS).map(([item, label]) => ({ item, label, result: '', note: '' })),
    conclusion: '', password: '', fixNote: '', production: r.production || '', compliance: r.compliance || '', submittedDate: today(), receiptNo: ''
  })
  rounds.value = []
  facts.value = []
  visible.value = true
  const current = req()
  const [a, b] = await Promise.all([http.get(`${base.value}/reviews`), props.annual || r.status !== 'REVIEWING' ? [] : http.get(`${base.value}/review-facts`)])
  if (!current()) return
  rounds.value = a
  facts.value = b
}
defineExpose({ open })

async function refresh(r) {
  emit('changed')
  await open(r)
}
async function act(path, body, message) {
  if (saving.value) return
  saving.value = true
  try {
    const r = await http.post(`${base.value}/${path}`, body)
    ElMessage.success(message)
    emit('changed')
    await open(r)
  } finally {
    saving.value = false
  }
}
function review() {
  const undone = form.items.filter((i) => !i.result)
  if (undone.length) return ElMessage.warning(`还没审核：${undone.map((i) => i.label).join('、')}`)
  const noNote = form.items.find((i) => i.result !== 'PASS' && !i.note.trim())
  if (noNote) return ElMessage.warning(`请写明${noNote.label}${noNote.result === 'FIX' ? '要整改什么' : '为什么不适用'}`)
  if (!form.password) return ElMessage.warning('请输入签批密码')
  const fix = form.items.some((i) => i.result === 'FIX')
  return act('review', { items: form.items.map(({ item, result, note }) => ({ item, result, note: result === 'PASS' ? null : note })), conclusion: form.conclusion, password: form.password }, fix ? '已退回整改' : '审核通过，可以提交了')
}
function resubmit() {
  if (!form.fixNote.trim()) return ElMessage.warning('请写明整改情况')
  return act('resubmit', props.annual ? { production: form.production, compliance: form.compliance, fixNote: form.fixNote } : { fixNote: form.fixNote }, '已重新送审')
}
const submit = () => act('submit', { submittedDate: form.submittedDate, receiptNo: form.receiptNo }, '已登记提交')
async function askReason(text, heading, button) {
  try {
    return (await ElMessageBox.prompt(text, heading, { confirmButtonText: button, cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请填写原因' })).value
  } catch {
    return null
  }
}
async function reopen() {
  const reason = await askReason('写明资料有什么变动。', '重新送审', '重新送审')
  if (reason) await act('reopen', { reason }, '已重新送审')
}
async function invalidate() {
  const reason = await askReason('写明作废原因。作废后可以重新登记，记录会保留。', '作废年度报告', '作废报告')
  if (reason) await act('void', { reason }, '年度报告已作废')
}
</script>

<style scoped>
.detail h4 { margin: 14px 0 4px; }
.text { white-space: pre-wrap; margin: 4px 0; }
.round { border-left: 2px solid var(--el-border-color); padding-left: 10px; margin: 8px 0; }
.round p, .round ul { margin: 2px 0; }
.item { padding: 8px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.item .el-input { margin-top: 6px; }
.ihead { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.warn { color: var(--el-color-warning); }
.el-form-item { margin-top: 12px; }
</style>
