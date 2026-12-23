<template>
  <el-drawer v-model="visible" :title="c ? `投诉 ${c.complaintNo}` : ''" size="min(720px, 100%)" destroy-on-close>
    <div v-if="c" class="steps">
      <p class="head">{{ c.itemName }} <BatchNo :no="c.batchNo" /> · {{ c.categoryLabel }}（{{ c.severityLabel }}） · <b>{{ c.stageLabel }}</b></p>
      <p class="pre">{{ c.description }}</p>

      <section v-if="open && isQuality">
        <h3>类别和严重程度</h3>
        <el-button v-if="!cf.on" size="small" @click="Object.assign(cf, { on: true, category: c.category, severity: c.severity, reason: '' })">调整类别或严重程度</el-button>
        <el-form v-else label-position="top" @submit.prevent>
          <el-form-item label="类别"><el-select v-model="cf.category"><el-option v-for="(v, k) in COMPLAINT_CATEGORY" :key="k" :value="k" :label="v" /></el-select></el-form-item>
          <el-form-item label="严重程度"><el-radio-group v-model="cf.severity" aria-label="调整后的严重程度"><el-radio v-for="(v, k) in SEVERITY" :key="k" :value="k">{{ v }}</el-radio></el-radio-group></el-form-item>
          <el-form-item label="调整原因"><el-input v-model="cf.reason" maxlength="300" placeholder="如：客户补充就医记录，需要住院治疗" /></el-form-item>
          <p v-if="c.evaluatedAt" class="muted small">调整后要重新评价。</p>
          <el-button @click="cf.on = false">取消</el-button>
          <el-button type="primary" :loading="busy" @click="act('classify', { category: cf.category, severity: cf.severity, reason: cf.reason }, '已调整', cf)">保存调整</el-button>
        </el-form>
      </section>

      <section>
        <h3>处理人</h3>
        <p>{{ c.handler ? `${c.handlerName}（${c.handler}）` : '还没有指定' }}</p>
        <template v-if="open && canAssign && !c.investigatedAt">
          <div v-if="candidates.length" class="line">
            <el-select v-model="handler" aria-label="选择处理人" placeholder="选择处理人" style="width:220px"><el-option v-for="s in candidates" :key="s.id" :value="s.username" :label="`${s.personName}（${s.username}）`" /></el-select>
            <el-button :loading="busy" :disabled="!handler" @click="act('assign', { username: handler }, '已指定处理人')">指定处理人</el-button>
          </div>
          <p v-else-if="staffLoaded" class="muted small">还没有在任的{{ dutyLabel }}人员，先到“处理和监测人员”里指定。</p>
        </template>
      </section>

      <section v-if="c.category === 'ADVERSE'">
        <h3>不良反应监测记录</h3>
        <p v-if="c.missingRecord.length" class="warn">还缺{{ c.missingRecord.join('、') }}，关闭前要补齐。</p>
        <template v-if="!rf.on">
          <dl>
            <dt>报告者</dt><dd>{{ c.consumer || '—' }}</dd>
            <dt>发生不良反应者</dt><dd>{{ c.personVisible ? c.affectedPerson || '—' : '只有登记和处理的岗位能看' }}</dd>
            <dt>症状或者体征</dt><dd>{{ c.symptoms || '—' }}</dd>
            <dt>发生日期</dt><dd>{{ c.occurredOn || '—' }}</dd>
            <dt>使用时间</dt><dd>{{ c.usedFrom || '—' }} 至 {{ c.usedTo || '—' }}</dd>
            <dt>诊疗情况</dt><dd>{{ c.personVisible ? c.medical || '—' : '只有登记和处理的岗位能看' }}</dd>
            <dt>注册证或备案编号</dt><dd>{{ c.filingNo || '—' }}</dd>
          </dl>
          <el-button v-if="canRecord" size="small" @click="openRecord">补充监测记录</el-button>
        </template>
        <el-form v-else label-position="top" @submit.prevent>
          <AdverseFields v-model="rf.data" with-consumer />
          <el-button @click="rf.on = false">取消</el-button>
          <el-button type="primary" :loading="busy" @click="act('adverse-record', rf.data, '监测记录已保存', rf)">保存监测记录</el-button>
        </el-form>
        <p class="small muted">上报截止 {{ c.reportDeadline }}<template v-if="c.reportNo">，已于 {{ c.reportedDate }} 上报（{{ c.reportNo }}）</template>。记录要保存到报告后至少 3 年。</p>
      </section>

      <section>
        <h3>调查</h3>
        <p v-if="c.investigation" class="pre">{{ c.investigation }}<span class="muted small">（{{ c.investigatedBy }} · {{ fmtTime(c.investigatedAt) }}）</span></p>
        <p v-else class="muted small">处理人还没有提交调查情况。</p>
        <el-form v-if="open && isHandler" label-position="top" @submit.prevent>
          <el-form-item :label="c.investigation ? '重新提交调查情况' : '调查情况'"><el-input v-model="investigation" type="textarea" :rows="4" maxlength="2000" placeholder="调查过程、留样和批记录核对结果、可能的原因" /></el-form-item>
          <p v-if="c.evaluatedAt" class="muted small">重新提交后，要重新评价。</p>
          <el-button type="primary" :loading="busy" :disabled="!investigation.trim()" @click="act('investigate', { investigation }, '调查情况已提交')">提交调查情况</el-button>
        </el-form>
      </section>

      <section v-if="c.needsEvaluation">
        <h3>质量部门评价</h3>
        <template v-if="c.evaluation">
          <p>和产品质量{{ c.relationLabel }}<span class="muted small">（{{ c.evaluatedBy }} · {{ fmtTime(c.evaluatedAt) }}）</span></p>
          <p class="pre">{{ c.evaluation }}</p><p v-if="c.capa" class="pre">措施：{{ c.capa }}</p>
        </template>
        <p v-else class="muted small">{{ c.investigatedAt ? '等待质量部门评价，评价人不能是调查人。' : '提交调查后再评价。' }}</p>
        <el-form v-if="open && isQuality && c.investigatedAt && !isInvestigator" label-position="top" @submit.prevent>
          <el-form-item label="和产品质量的关系"><el-radio-group v-model="ef.relation" aria-label="和产品质量的关系"><el-radio value="RELATED">有关</el-radio><el-radio value="POSSIBLE">可能有关</el-radio><el-radio value="UNRELATED">无关</el-radio><el-radio value="UNKNOWN">无法判定</el-radio></el-radio-group></el-form-item>
          <el-form-item label="分析评价意见"><el-input v-model="ef.evaluation" type="textarea" :rows="3" maxlength="1000" /></el-form-item>
          <el-form-item label="纠正预防和风险控制措施（有关、可能有关的必填）"><el-input v-model="ef.measures" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
          <el-button type="primary" :loading="busy" :disabled="!ef.relation || !ef.evaluation.trim()" @click="act('evaluate', { ...ef }, '评价已保存')">保存评价</el-button>
        </el-form>
      </section>

      <section v-if="c.needsCauseCheck || c.causeCheckId">
        <h3>有因启动自查</h3>
        <p v-if="c.causeCheckId"><el-link type="primary" @click="emit('check', c.causeCheckId)">{{ c.causeCheckNo }}</el-link>（{{ c.causeCheckStatusLabel }}）<template v-if="c.analysisReportedOn">，{{ c.analysisReportedOn }} 报送</template></p>
        <p v-else class="warn">{{ c.severityLabel }}的不良反应要马上分析原因，自查报告须于 {{ c.analysisDeadline }} 前报送省级监测机构和药监部门。</p>
        <el-form v-if="open && isQuality && !c.causeCheckId" label-position="top" @submit.prevent>
          <el-form-item label="启动自查的原因"><el-input v-model="kf.reason" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
          <el-form-item label="已采取的风险控制措施"><el-input v-model="kf.controls" type="textarea" :rows="2" maxlength="1000" placeholder="如：冻结同批库存、通知经销商暂停销售" /></el-form-item>
          <el-button type="danger" plain :loading="busy" :disabled="!kf.reason.trim() || !kf.controls.trim()" @click="startCheck">启动自查</el-button>
        </el-form>
      </section>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { COMPLAINT_CATEGORY, SEVERITY, fmtTime } from '../utils/format'
import AdverseFields from './AdverseFields.vue'
import BatchNo from './BatchNo.vue'

const props = defineProps({ complaint: { type: Object, default: null } })
const visible = defineModel({ type: Boolean, default: false })
const emit = defineEmits(['changed', 'check'])
const auth = useAuth()
const c = computed(() => props.complaint)
const open = computed(() => c.value?.status === 'OPEN')
const isQuality = computed(() => auth.hasAny('QA', 'QSO'))
const canAssign = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO'))
const canRecord = computed(() => auth.hasAny('ADMIN', 'SALES', 'QA', 'QSO'))
const isHandler = computed(() => !!c.value?.handler && c.value.handler === auth.user?.username)
const isInvestigator = computed(() => c.value?.investigatedBy === auth.user?.username)

const busy = ref(false)
const handler = ref('')
const investigation = ref('')
const cf = reactive({ on: false })
const rf = reactive({ on: false, data: {} })
const ef = reactive({ relation: '', evaluation: '', measures: '' })
const kf = reactive({ reason: '', controls: '' })
const staff = ref([])
const staffLoaded = ref(false)
const duty = computed(() => (c.value?.category === 'ADVERSE' ? 'ADVERSE' : 'COMPLAINT'))
const dutyLabel = computed(() => (duty.value === 'ADVERSE' ? '不良反应监测' : '投诉处理'))
const candidates = computed(() => staff.value.filter((s) => s.duty === duty.value && !s.endedOn && s.usable))

watch([visible, () => c.value?.id], async ([on]) => {
  if (!on || !c.value) return
  handler.value = ''
  investigation.value = c.value.investigation || ''
  cf.on = false
  rf.on = false
  Object.assign(ef, { relation: '', evaluation: '', measures: '' })
  Object.assign(kf, { reason: `${c.value.severityLabel}不良反应：${c.value.description}`.slice(0, 1000), controls: '' })
  staffLoaded.value = false
  staff.value = (await http.get('/complaints/staff')).staff
  staffLoaded.value = true
}, { immediate: true })

function openRecord() {
  const { consumer, affectedPerson, symptoms, occurredOn, usedFrom, usedTo, medical } = c.value
  Object.assign(rf, { on: true, data: { consumer, affectedPerson, symptoms, occurredOn, usedFrom, usedTo, medical } })
}

async function act(path, body, message, form) {
  if (busy.value) return
  busy.value = true
  try {
    const v = await http.post(`/complaints/${c.value.id}/${path}`, body)
    ElMessage.success(message)
    if (form) form.on = false
    if (path === 'classify') handler.value = ''
    emit('changed', v)
  } finally {
    busy.value = false
  }
}

async function startCheck() {
  if (busy.value) return
  busy.value = true
  try {
    const k = await http.post(`/qms/cause-checks/from-complaint/${c.value.id}`, { ...kf })
    ElMessage.success(`有因启动自查 ${k.checkNo} 已启动`)
    emit('check', k.id)
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.steps { display: grid; gap: 14px; }
.steps p { margin: 0 0 6px; }
section { border-top: 1px solid var(--lg-stroke); padding-top: 12px; }
h3 { font-size: 14px; margin: 0 0 8px; }
dl { display: grid; grid-template-columns: 130px minmax(0, 1fr); gap: 4px 10px; margin: 0 0 8px; }
dt { color: var(--el-text-color-secondary); }
dd { margin: 0; overflow-wrap: anywhere; }
.line { display: flex; flex-wrap: wrap; gap: 8px; }
.warn { color: var(--el-color-danger); }
.pre { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
