<template>
  <section>
    <h4 class="sec">{{ oem ? '变更和受托厂接单' : '变更' }}</h4>
    <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
    <template v-else>
      <div v-if="oem && mo.approvalStatus !== 'PENDING' && isOpen" class="state">
        <span>现在第 {{ mo.revisionNo }} 版</span>
        <el-tag size="small" :type="STATE_TAG[mo.replyState]" disable-transitions>{{ mo.replyStateLabel }}</el-tag>
        <span v-if="mo.promisedDate" class="muted">承诺交期 <b class="mono">{{ mo.promisedDate }}</b><template v-if="mo.firstPromisedDate !== mo.promisedDate">（第一次承诺 <span class="mono">{{ mo.firstPromisedDate }}</span>）</template></span>
        <span v-else class="muted">受托厂还没回复交期</span>
      </div>
      <el-alert v-if="mo.approvalStatus === 'PENDING'" type="warning" :closable="false" show-icon :title="mo.rework ? '等质量部门批准返工。批准前不能发料，受托厂也看不到' : `等另一位生产或管理员审批（${mo.approvalReason}）。批准前不能发料，受托厂也看不到`" />
      <el-alert v-if="mo.changePending" type="warning" :closable="false" show-icon title="有变更在等审批，批准前照原来的内容执行" />
      <el-alert v-if="disputed" type="error" :closable="false" show-icon :title="`受托厂有异议：${last.note}`">
        <div class="small">处理好之前不能发料。改数量或日期的点“变更数量或日期”；不用改的写明答复，受托厂再确认。</div>
        <el-button v-if="canEdit" size="small" style="margin-top:6px" @click="answer">答复异议</el-button>
      </el-alert>
      <div v-if="canEdit && isOpen" class="toolbar">
        <el-button size="small" :disabled="mo.changePending" @click="openChange">{{ mo.rework ? '变更日期' : '变更数量或日期' }}</el-button>
        <el-button v-if="oem && mo.approvalStatus !== 'PENDING' && mo.replyState !== 'CONFIRMED'" size="small" @click="openOffline">登记线下接单</el-button>
        <el-button v-if="oem && mo.approvalStatus !== 'PENDING'" size="small" @click="openPromise">登记承诺交期</el-button>
      </div>

      <el-table v-if="changes.length" :data="changes" size="small" scrollbar-tabindex="0">
        <el-table-column label="版本" width="90"><template #default="{ row }">{{ row.status === 'APPLIED' ? `第 ${row.revisionNo} 版` : row.statusLabel }}</template></el-table-column>
        <el-table-column label="改了什么" min-width="190"><template #default="{ row }">{{ row.text }}</template></el-table-column>
        <el-table-column label="原因 / 申请人" min-width="160"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.requestedBy }} · {{ fmtTime(row.requestedAt) }}</div></template></el-table-column>
        <el-table-column label="审批" min-width="140"><template #default="{ row }"><template v-if="row.decidedBy">{{ row.statusLabel }}{{ row.decisionNote ? `：${row.decisionNote}` : '' }}<div class="muted small">{{ row.decidedBy }} · {{ fmtTime(row.decidedAt) }}</div></template><span v-else class="muted small">{{ row.status === 'PENDING' ? '等另一位同事审批' : '不用审批' }}</span></template></el-table-column>
      </el-table>
      <p v-else class="muted small">没有改过计划数量和日期。</p>

      <div v-for="r in replies" :key="r.id" class="small reply">
        第 {{ r.revisionNo }} 版 <b>{{ r.replyLabel }}</b><template v-if="r.note">：{{ r.note }}</template>
        <span class="muted">（{{ r.offline ? `受托厂 ${r.factoryPerson}，由 ${r.createdBy} 登记` : r.createdBy }} · {{ fmtTime(r.createdAt) }}）</span>
        <div v-if="r.handledNote" class="muted">答复：{{ r.handledNote }}（{{ r.handledBy }} · {{ fmtTime(r.handledAt) }}）</div>
      </div>
    </template>

    <el-dialog v-model="ch.visible" :title="`变更：${mo.moNo}`" width="480px" append-to-body :close-on-click-modal="false">
      <p class="muted small" style="margin-top:0">{{ mo.rework ? '返工单只能改日期。数量按质量部门批准的来，要改的取消后重新下单。' : changeHint }}</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item :label="`计划数量（现在 ${fmtQty(mo.plannedQty)}${mo.stage === 'BULK' ? ` ${mo.unit}` : ''}${mo.actualQty ? `，已完工 ${fmtQty(mo.actualQty)}` : ''}）`"><el-input-number id="mc-qty" v-model="ch.plannedQty" :disabled="!!mo.rework" :min="mo.stage === 'BULK' ? 0.0001 : 1" :precision="mo.stage === 'BULK' ? undefined : 0" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="计划日期"><el-date-picker id="mc-date" v-model="ch.plannedDate" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width:100%" /></el-form-item>
        <el-form-item label="变更原因"><el-input id="mc-reason" v-model="ch.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：大促备货，加量 200 瓶" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ch.visible = false">取消</el-button>
        <el-button type="primary" :loading="ch.saving" @click="submitChange">保存变更</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="off.visible" :title="`登记线下接单：${mo.moNo} 第 ${mo.revisionNo} 版`" width="480px" append-to-body :close-on-click-modal="false">
      <p class="muted small" style="margin-top:0">受托厂不用门户时，按回签的委托单或邮件登记，扫描件可以传到下面的附件。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="受托厂的答复"><el-radio-group v-model="off.reply"><el-radio value="CONFIRMED">接单</el-radio><el-radio value="DISPUTED">有异议</el-radio></el-radio-group></el-form-item>
        <el-form-item label="受托厂确认人"><el-input id="fr-person" v-model="off.factoryPerson" maxlength="64" /></el-form-item>
        <el-form-item :label="off.reply === 'CONFIRMED' ? '确认方式' : '异议内容'"><el-input id="fr-note" v-model="off.note" type="textarea" :rows="2" maxlength="300" :placeholder="off.reply === 'CONFIRMED' ? '如：12 月 3 日回签的委托单' : '如：月底前最多做 800 瓶'" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="off.visible = false">取消</el-button>
        <el-button type="primary" :loading="off.saving" @click="submitOffline">登记答复</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="pr.visible" :title="`登记承诺交期：${mo.moNo}`" width="480px" append-to-body :close-on-click-modal="false">
      <p class="muted small" style="margin-top:0">受托厂不用门户时，按电话或邮件里的答复登记。第一次承诺的日期以后不能改，绩效按它看承诺有没有兑现。</p>
      <el-form label-position="top" @submit.prevent>
        <PromiseFields v-model:date="pr.promiseDate" v-model:cause="pr.delayCause" id-prefix="pr" :planned="mo.plannedDate" :current="mo.promisedDate" />
        <el-form-item label="受托厂答复人"><el-input id="pr-person" v-model="pr.factoryPerson" maxlength="64" /></el-form-item>
        <el-form-item label="说明"><el-input id="pr-note" v-model="pr.note" type="textarea" :rows="2" maxlength="300" placeholder="如：12 月 3 日邮件答复，灌装线检修，晚 5 天" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pr.visible = false">取消</el-button>
        <el-button type="primary" :loading="pr.saving" @click="submitPromise">登记交期</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import LoadError from './LoadError.vue'
import PromiseFields from './PromiseFields.vue'
import { needsDelayReason, promiseProblem } from '../utils/promise'
import { fmtQty, fmtTime } from '../utils/format'

/** 生产单的变更记录和受托厂的接单、异议。changed 后由页面重新载入单据。 */
const props = defineProps({ mo: { type: Object, required: true }, canEdit: { type: Boolean, default: false } })
const emit = defineEmits(['changed'])

const STATE_TAG = { WAITING: 'warning', ANSWERED: 'warning', DISPUTED: 'danger', CONFIRMED: 'success' }
const oem = computed(() => props.mo.moType === 'OEM')
const isOpen = computed(() => props.mo.status === 'PLANNED' || props.mo.status === 'ISSUED')
const changes = ref([])
const replies = ref([])
const last = computed(() => replies.value[replies.value.length - 1] || null)
const disputed = computed(() => isOpen.value && props.mo.replyState === 'DISPUTED' && !!last.value)
const loading = ref(false)
const error = ref('')
async function load() {
  loading.value = true
  error.value = ''
  try {
    const [c, r] = await Promise.all([
      http.get(`/mfg-orders/${props.mo.id}/changes`, { silent: true }),
      oem.value ? http.get(`/mfg-orders/${props.mo.id}/factory-replies`, { silent: true }) : []
    ])
    changes.value = c
    replies.value = r
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(load)

const changeHint = computed(() => {
  if (props.mo.approvalStatus === 'PENDING') return '这张单还在等审批，改完以后审批人看到的就是新内容，改过的人不能审批。'
  if (!oem.value) return '发料以后批生产记录已按原数量固化，只能改日期。'
  return '保存后是新的一版，受托厂要重新确认。加量达到审批线的，另一位同事批准后才生效。'
    + (props.mo.status === 'ISSUED' ? '加量生效后点“按新数量补发”补齐品牌供料；减量后多发的料走“余料退库”。' : '')
})
const ch = reactive({ visible: false, saving: false, plannedQty: null, plannedDate: null, reason: '' })
function openChange() {
  Object.assign(ch, { visible: true, saving: false, plannedQty: Number(props.mo.plannedQty), plannedDate: props.mo.plannedDate, reason: '' })
}
async function submitChange() {
  if (!(ch.plannedQty > 0) || !ch.plannedDate) return ElMessage.warning('请填写计划数量和计划日期')
  if (ch.plannedQty === Number(props.mo.plannedQty) && ch.plannedDate === props.mo.plannedDate) return ElMessage.warning('计划数量和计划日期都没有变化')
  if (!ch.reason.trim()) return ElMessage.warning('请填写变更原因')
  ch.saving = true
  try {
    const { plannedQty, plannedDate, reason } = ch
    const r = await http.post(`/mfg-orders/${props.mo.id}/changes`, { plannedQty, plannedDate, reason })
    if (r.applied) ElMessage.success(`${props.mo.moNo} 已更新`)
    else ElMessage.warning('变更已提交，等另一位同事批准后生效')
    ch.visible = false
    emit('changed')
  } finally {
    ch.saving = false
  }
}

const off = reactive({ visible: false, saving: false, reply: 'CONFIRMED', factoryPerson: '', note: '' })
function openOffline() {
  Object.assign(off, { visible: true, saving: false, reply: 'CONFIRMED', factoryPerson: '', note: '' })
}
async function submitOffline() {
  if (!off.factoryPerson.trim() || !off.note.trim()) return ElMessage.warning('请填写受托厂确认人和说明')
  off.saving = true
  try {
    const { reply, factoryPerson, note } = off
    await http.post(`/mfg-orders/${props.mo.id}/factory-replies`, { reply, factoryPerson, note })
    ElMessage.success('受托厂的答复已登记')
    off.visible = false
    emit('changed')
  } finally {
    off.saving = false
  }
}

const pr = reactive({ visible: false, saving: false, promiseDate: null, delayCause: null, factoryPerson: '', note: '' })
function openPromise() {
  Object.assign(pr, { visible: true, saving: false, promiseDate: null, delayCause: null, factoryPerson: '', note: '' })
}
async function submitPromise() {
  const { promiseDate, factoryPerson, note } = pr
  const { plannedDate: planned, promisedDate: current } = props.mo
  if (!promiseDate) return ElMessage.warning('请选择承诺交期')
  const problem = promiseProblem({ planned, current, next: promiseDate, cause: pr.delayCause, note })
  if (problem) return ElMessage.warning(problem)
  if (!factoryPerson.trim() || !note.trim()) return ElMessage.warning('请填写受托厂答复人和说明')
  pr.saving = true
  try {
    await http.post(`/mfg-orders/${props.mo.id}/factory-promise`, {
      promiseDate, factoryPerson, note, delayCause: needsDelayReason(planned, current, promiseDate) ? pr.delayCause : null
    })
    ElMessage.success('受托厂的承诺交期已登记')
    pr.visible = false
    emit('changed')
  } finally {
    pr.saving = false
  }
}

async function answer() {
  let note
  try {
    note = (await ElMessageBox.prompt('受托厂会在门户里看到，然后重新确认。', `答复异议：${props.mo.moNo}`, {
      inputPlaceholder: '如：交期不变，已和贵厂王工确认可以加班', confirmButtonText: '答复受托厂', cancelButtonText: '取消',
      inputValidator: (v) => !!v?.trim() || '请填写答复'
    })).value
  } catch {
    return
  }
  await http.post(`/mfg-orders/${props.mo.id}/factory-replies/answer`, { note })
  ElMessage.success('已答复，等受托厂重新确认')
  emit('changed')
}
</script>

<style scoped>
section { display: grid; gap: 8px; }
.sec { margin: 20px 0 0; font-size: 14px; }
.state { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; font-size: 13px; }
.reply { line-height: 1.6; }
p { margin: 0; }
</style>
