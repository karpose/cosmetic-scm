<template>
  <el-card shadow="never" class="corrections">
    <template #header>
      <div class="toolbar">
        <b>批次更正记录</b>
        <el-button v-if="batch && canRequest" type="primary" class="no-print" @click="open()">申请更正批次信息</el-button>
        <template v-if="!batch">
          <el-select v-model="status" aria-label="更正状态" style="width: 145px" @change="page = 1">
            <el-option label="全部状态" value="" />
            <el-option v-for="(label, key) in labels" :key="key" :label="label" :value="key" />
          </el-select>
          <el-input v-model="keyword" aria-label="搜索更正记录" placeholder="系统批号、单号或申请人" clearable style="max-width: 250px" />
        </template>
      </div>
    </template>
    <LoadError v-if="error" :message="error" @retry="load" />
    <p v-else-if="loading">正在加载更正记录…</p>
    <p v-else-if="!total" class="muted">暂无更正记录</p>
    <article v-for="r in paged" :key="r.id">
      <div class="toolbar">
        <b>{{ labels[r.status] }}</b>
        <BatchNo :no="r.batchNo" />
        <span class="mono">{{ r.correctionNo }}</span>
        <el-button class="no-print" @click="open(r)">{{ canDecide(r) ? '审批更正' : '详情与附件' }}</el-button>
      </div>
      <p>{{ changes(r) }}</p>
      <p>{{ r.requestedBy }} 于 {{ fmtTime(r.requestedAt) }} 申请 · {{ r.reason }}</p>
      <p v-if="r.decidedBy">{{ r.decidedBy }} 于 {{ fmtTime(r.decidedAt) }} {{ actions[r.status] }} {{ r.decisionNote }}</p>
    </article>
    <ListPager v-model:page="page" v-model:size="size" :total="total" />
  </el-card>

  <el-dialog v-model="visible" @closed="password = ''" :title="selected ? '批次更正详情' : '申请更正批次信息'" width="650px"
             destroy-on-close :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <div class="corrections">
      <template v-if="selected">
        <b>{{ selected.correctionNo }} · {{ labels[selected.status] }}</b>
        <p>{{ changes(selected) }}</p>
        <p>申请人 {{ selected.requestedBy }} · {{ selected.reason }}</p>
        <p v-if="selected.decisionNote">{{ selected.decisionNote }}</p>
        <AttachmentList :key="selected.id" owner-type="BATCH_CORRECTION" :owner-id="selected.id"
                        :can-upload="canRequest && selected.status === 'PENDING'" title="更正依据" />
      </template>
      <p v-if="impact">当前批次 {{ impact.batchNo }} · 外部批号 {{ impact.extBatchNo || '未填' }} ·
        生产日期 {{ impact.mfgDate || '未填' }} · 有效期 {{ impact.expDate || '未填' }}</p>
      <el-form v-if="!selected" label-position="top" :disabled="saving" @submit.prevent>
        <p>只填需要更正的项目。提交后可在详情上传标签照片或更正函。</p>
        <el-form-item label="新外部批号（供应商或受托厂）">
          <el-input v-model="form.extBatchNo" maxlength="60" />
        </el-form-item>
        <el-form-item label="新生产日期">
          <el-date-picker id="fix-mfg" aria-label="新生产日期" v-model="form.mfgDate" value-format="YYYY-MM-DD" :disabled-date="d => d > startOfBusinessDay()" />
        </el-form-item>
        <p v-if="form.mfgDate && form.mfgDate > today()" role="alert">生产日期不能晚于今天</p>
        <el-form-item label="新有效期">
          <el-date-picker id="fix-exp" aria-label="新有效期" v-model="form.expDate" value-format="YYYY-MM-DD" />
        </el-form-item>
        <p v-if="ready && impact.suggestedExpiry && !form.expDate">
          按物料保质期建议 {{ impact.suggestedExpiry }}，留空保留原有效期。
          <el-button size="small" @click="form.expDate = impact.suggestedExpiry">采用建议有效期</el-button>
        </p>
        <el-form-item label="更正原因" required>
          <el-input v-model="form.reason" type="textarea" maxlength="500" />
        </el-form-item>
      </el-form>
      <LoadError v-if="impactError" :message="impactError" @retry="preview" />
      <p v-else-if="!ready" role="status">正在核对影响范围和效期…</p>
      <section v-else>
        <b>影响范围</b>
        <p>{{ impact.statusLabel }} · {{ impact.recalling ? '召回进行中' : '无进行中的召回' }}</p>
        <el-alert v-if="impact.warning" type="warning" :closable="false" title="已出库的货可能需要评估" />
        <div class="flows" tabindex="0" role="region" aria-label="批次流向">
          <p>在库仓库（{{ impact.holdings.length }}）</p>
          <div v-for="h in impact.holdings" :key="h.warehouse">{{ h.warehouse }} · {{ fmtQty(h.qty) }}</div>
          <p>生产单及产出（{{ impact.production.length }}）</p>
          <div v-for="m in impact.production" :key="m.moNo">{{ m.moNo }} → {{ m.outputNo || '尚未产出' }}</div>
          <p>已出库（{{ impact.shipments.length }}）</p>
          <div v-for="s in impact.shipments" :key="s.soNo + s.batchNo">
            {{ s.customer }} · {{ s.soNo }} · {{ s.batchNo }} · 效期门槛 {{ s.threshold }}%
          </div>
        </div>
      </section>
      <el-form v-if="canDecide(selected)" label-position="top" @submit.prevent>
        <el-form-item label="签批密码（批准时填写）">
          <el-input v-model="password" type="password" autocomplete="current-password" @keydown.enter.prevent="save('approve')" />
        </el-form-item>
        <el-form-item label="退回原因（退回时填写）">
          <el-input v-model="note" type="textarea" maxlength="500" />
        </el-form-item>
      </el-form>
    </div>
    <template #footer>
      <div class="toolbar">
        <el-button :disabled="saving" @click="visible = false">关闭</el-button>
        <el-button v-if="!selected" type="primary" :loading="saving" :disabled="!canSubmit" @click="save('submit')">提交更正申请</el-button>
        <template v-else-if="canDecide(selected)">
          <el-button :loading="saving" :disabled="!ready || !note.trim()" @click="save('reject')">退回申请</el-button>
          <el-button type="primary" :loading="saving" :disabled="!ready || !password" @click="save('approve')">签批更正</el-button>
        </template>
        <el-button v-else-if="selected.status === 'PENDING' && selected.requestedBy === auth.user?.username"
                   :loading="saving" @click="save('withdraw')">撤回申请</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime, today, startOfBusinessDay } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { usePaged, textMatch } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import BatchNo from './BatchNo.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const props = defineProps({ batch: Object })
const emit = defineEmits(['changed'])
const auth = useAuth()
const canRequest = computed(() => auth.hasAny('QA', 'QSO'))
const canDecide = r => !props.batch && r?.status === 'PENDING' && auth.hasAny('QSO') && r.requestedBy !== auth.user?.username
const labels = { PENDING: '待审批', CORRECTED: '已更正', REJECTED: '已退回', WITHDRAWN: '已撤回' }
const actions = { CORRECTED: '签批更正', REJECTED: '退回申请', WITHDRAWN: '撤回申请' }
const changes = r => [
  ['外部批号', r.oldExtBatchNo, r.newExtBatchNo],
  ['生产日期', r.oldMfgDate, r.newMfgDate],
  ['有效期', r.oldExpDate, r.newExpDate]
].filter(([, , value]) => value).map(([name, old, value]) => name + ' ' + (old || '未填') + ' → ' + value).join('；')

const rows = ref([])
const status = ref('')
const { page, size, paged, total, keyword } = usePaged(rows, {
  match: textMatch('batchNo', 'correctionNo', 'requestedBy'),
  extra: r => !status.value || r.status === status.value
})
const loading = ref(false)
const error = ref('')
const listRequest = latestOnly()
const base = '/batch-corrections'
async function load() {
  const current = listRequest()
  loading.value = true
  error.value = ''
  try {
    const data = await http.get(base, { params: { batchId: props.batch?.id } })
    if (current()) rows.value = data.map(r => ({ ...r.correction, batchNo: r.batchNo }))
  } catch (e) {
    if (current()) error.value = e.message
  } finally {
    if (current()) loading.value = false
  }
}
onMounted(load)
defineExpose({ load })

const selected = ref(null)
const visible = ref(false)
const saving = ref(false)
const password = ref('')
const note = ref('')
const form = reactive({ extBatchNo: '', mfgDate: null, expDate: null, reason: '' })
const impact = ref(null)
const ready = ref(false)
const impactError = ref('')
const batchId = computed(() => selected.value?.batchId ?? props.batch?.id)
const canSubmit = computed(() => {
  if (!ready.value || !form.reason.trim() || (form.mfgDate && form.mfgDate > today())) return false
  const ext = form.extBatchNo.trim()
  return Boolean((ext && ext !== impact.value.extBatchNo) ||
    (form.mfgDate && form.mfgDate !== impact.value.mfgDate) ||
    (form.expDate && form.expDate !== impact.value.expDate))
})

function open(row = null) {
  selected.value = row
  password.value = note.value = ''
  Object.assign(form, { extBatchNo: '', mfgDate: row?.newMfgDate || null, expDate: row?.newExpDate || null, reason: '' })
  impact.value = null
  visible.value = true
  preview()
}
const impactRequest = latestOnly()
async function preview() {
  const current = impactRequest()
  ready.value = false
  impactError.value = ''
  try {
    const data = await http.get(base + '/' + batchId.value + '/impact', {
      params: { mfgDate: form.mfgDate || undefined, expDate: form.expDate || undefined }
    })
    if (current()) {
      impact.value = data
      ready.value = true
    }
  } catch (e) {
    if (current()) impactError.value = e.message
  }
}
watch(() => [form.mfgDate, form.expDate], () => {
  if (visible.value && !selected.value) preview()
}, { flush: 'sync' })

async function save(action) {
  if (saving.value || (action === 'submit' && !canSubmit.value) || (action === 'approve' && (!ready.value || !password.value))) return
  saving.value = true
  try {
    const path = base + '/' + batchId.value
    const result = action === 'submit'
      ? await http.post(path, form)
      : await http.post(path + '/' + selected.value.id + '/' + action,
        action === 'approve' ? { password: password.value } : action === 'reject' ? { note: note.value } : {})
    visible.value = false
    if (action === 'approve' && result.status === 'REJECTED') ElMessage.warning(result.decisionNote)
    else ElMessage.success(action === 'submit' ? '已提交更正申请' : labels[result.status])
    emit('changed')
    await load()
  } finally {
    password.value = ''
    saving.value = false
  }
}
</script>

<style scoped>
.corrections { overflow-wrap: anywhere; }
article { padding: 12px 0; border-bottom: 1px solid var(--el-border-color); }
p { margin: 8px 0; }
.flows { max-height: 220px; overflow: auto; padding: 8px; margin: 10px 0; background: var(--el-fill-color-light); }
.flows p { font-weight: 600; }
</style>
