<template>
  <div class="pane">
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else>
      <el-card shadow="never">
        <div class="toolbar">
          <p class="lead">抽检不合格、严重或可能引发较大社会影响的不良反应等情形，要先采取风险控制措施，再查清原因、整改，经质量安全负责人批准后报告法定代表人（主体责任规定第十九条）。因不良反应启动的，到“投诉”里点“处理”启动。</p>
          <ExportButton report="cause-checks" label="导出有因自查" />
          <el-button v-if="canEdit" type="primary" @click="openCreate">启动有因自查</el-button>
        </div>
      </el-card>
      <el-card shadow="never" body-style="padding:0 0 8px">
        <el-table :data="table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有有因启动自查">
          <el-table-column label="编号" min-width="150"><template #default="{ row }"><span class="mono">{{ row.checkNo }}</span><div class="muted small">获知 {{ row.happenedOn }}</div></template></el-table-column>
          <el-table-column label="启动原因" min-width="190"><template #default="{ row }">{{ row.causeLabel }}<div class="muted small">{{ row.itemName || '未指定产品' }} {{ row.batchNo }}</div></template></el-table-column>
          <el-table-column label="状态" min-width="150"><template #default="{ row }"><StatusTag :status="row.status" :label="row.statusLabel" /><div v-if="row.authorityDue && !row.authorityOn && row.status !== 'CANCELLED'" class="small" :class="{ warn: row.authorityLate }">{{ row.authorityDue }} 前报送</div></template></el-table-column>
          <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text type="primary" @click="show(row)">详情</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="table.page.value" v-model:size="table.size.value" :total="table.total.value" />
      </el-card>
    </template>

    <el-dialog v-model="fm.visible" title="启动有因自查" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="启动原因"><el-radio-group v-model="fm.cause" aria-label="启动原因"><el-radio value="SAMPLING">抽样检验结果不符合规定</el-radio><el-radio value="OTHER">其他涉及产品质量安全的情形</el-radio></el-radio-group></el-form-item>
        <div class="grid">
          <el-form-item label="获知日期"><el-date-picker v-model="fm.happenedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
          <el-form-item label="检验报告或文书编号（可选）"><el-input v-model="fm.causeRef" maxlength="100" /></el-form-item>
          <el-form-item label="产品（可选）"><el-select v-model="fm.itemId" clearable filterable style="width:100%"><el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" /></el-select></el-form-item>
          <el-form-item label="批号（可选）"><el-input v-model="fm.batchNo" maxlength="40" /></el-form-item>
        </div>
        <el-form-item label="原因说明"><el-input v-model="fm.reason" type="textarea" :rows="3" maxlength="1000" /></el-form-item>
        <el-form-item label="已采取的风险控制措施"><el-input v-model="fm.controls" type="textarea" :rows="3" maxlength="1000" placeholder="停止生产、暂停销售、冻结库存、召回等。系统不会自动冻结或召回，要到对应页面操作" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="fm.visible = false">取消</el-button><el-button type="primary" :loading="fm.saving" @click="create">启动有因自查</el-button></template>
    </el-dialog>

    <el-drawer v-model="dt.visible" :title="d ? `有因启动自查 ${d.checkNo}` : ''" size="min(760px, 100%)" destroy-on-close>
      <div v-if="d" class="detail">
        <div class="line"><StatusTag :status="d.status" :label="d.statusLabel" /><router-link :to="`/cause-check-print?id=${d.id}`">打印报告</router-link></div>
        <p v-if="d.rejectNote" class="warn">上次退回：{{ d.rejectNote }}</p>
        <p v-if="d.cancelReason" class="warn">{{ d.cancelledBy }} {{ fmtTime(d.cancelledAt) }} 作废：{{ d.cancelReason }}</p>
        <dl>
          <dt>启动原因</dt><dd>{{ d.causeLabel }}<template v-if="d.causeRef">（{{ d.causeRef }}）</template></dd>
          <dt>原因说明</dt><dd class="pre">{{ d.reason }}</dd>
          <dt>产品和批号</dt><dd>{{ d.itemName || '—' }} {{ d.batchNo }}</dd>
          <dt>获知日期</dt><dd>{{ d.happenedOn }}</dd>
          <template v-if="d.authorityDue"><dt>报送截止</dt><dd :class="{ warn: d.authorityLate }">{{ d.authorityDue }}{{ d.authorityLate ? '（已超期）' : '' }}</dd></template>
        </dl>

        <section v-if="d.complaints.length || canLink">
          <h3>关联的不良反应</h3>
          <p v-for="x in d.complaints" :key="x.id"><span class="mono">{{ x.complaintNo }}</span> {{ x.receivedDate }} · {{ x.severityLabel }} · {{ x.statusLabel }}</p>
          <div v-if="canLink" class="line">
            <el-select v-model="linkIds" multiple aria-label="选择要并入的不良反应投诉" placeholder="并入同一产品的其他不良反应" style="width:320px"><el-option v-for="x in linkable" :key="x.id" :value="x.id" :label="`${x.complaintNo}（${x.receivedDate}）`" /></el-select>
            <el-button :loading="busy" :disabled="!linkIds.length" @click="act('complaints', { complaintIds: linkIds }, '已关联投诉')">关联投诉</el-button>
          </div>
        </section>

        <section>
          <h3>自查报告</h3>
          <el-form v-if="canEdit && d.status === 'OPEN'" label-position="top" @submit.prevent>
            <el-form-item label="风险控制措施"><el-input v-model="cf.controls" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
            <el-form-item label="自查方案"><el-input v-model="cf.plan" type="textarea" :rows="2" maxlength="2000" placeholder="查什么、谁来查、什么时候完成" /></el-form-item>
            <el-form-item label="自查的方面"><el-checkbox-group v-model="cf.aspects" aria-label="自查的方面"><el-checkbox v-for="(v, k) in ASPECTS" :key="k" :value="k">{{ v }}</el-checkbox></el-checkbox-group></el-form-item>
            <el-form-item label="发现的问题"><el-input v-model="cf.problems" type="textarea" :rows="3" maxlength="2000" placeholder="没有发现问题的也要写明" /></el-form-item>
            <el-form-item label="产品质量安全评价"><el-input v-model="cf.assessment" type="textarea" :rows="3" maxlength="2000" /></el-form-item>
            <el-form-item label="整改措施"><el-input v-model="cf.measures" type="textarea" :rows="3" maxlength="2000" /></el-form-item>
            <el-button :loading="busy" @click="act('content', { ...cf }, '自查内容已保存')">保存自查内容</el-button>
            <el-button type="primary" :loading="busy" @click="submit">提交批准</el-button>
          </el-form>
          <dl v-else>
            <template v-for="r in content" :key="r[0]"><dt>{{ r[0] }}</dt><dd class="pre">{{ r[1] || '—' }}</dd></template>
          </dl>
        </section>

        <section>
          <h3>整改 CAPA</h3>
          <p v-if="!d.capas.length" class="muted small">还没有转 CAPA。</p>
          <p v-for="x in d.capas" :key="x.id"><router-link to="/qms?tab=capas" class="mono">{{ x.capaNo }}</router-link> {{ x.description }} · {{ x.owner }} · {{ x.dueDate }} · {{ x.statusLabel }}</p>
          <template v-if="canEdit && ['OPEN', 'APPROVED'].includes(d.status)">
            <el-button v-if="!pf.on" size="small" @click="Object.assign(pf, { on: true, actionType: 'CORRECTIVE', description: '', owner: '', dueDate: daysFromToday(30) })">转 CAPA</el-button>
            <el-form v-else label-position="top" @submit.prevent>
              <el-form-item label="类型"><el-radio-group v-model="pf.actionType" aria-label="CAPA 类型"><el-radio value="CORRECTIVE">纠正</el-radio><el-radio value="PREVENTIVE">预防</el-radio></el-radio-group></el-form-item>
              <el-form-item label="措施内容"><el-input v-model="pf.description" type="textarea" :rows="2" maxlength="900" /></el-form-item>
              <div class="grid">
                <el-form-item label="负责人"><el-input v-model="pf.owner" maxlength="64" /></el-form-item>
                <el-form-item label="完成期限"><el-date-picker v-model="pf.dueDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
              </div>
              <el-button @click="pf.on = false">取消</el-button>
              <el-button type="primary" :loading="busy" @click="act('capas', { actionType: pf.actionType, description: pf.description, owner: pf.owner, dueDate: pf.dueDate }, '已转 CAPA', pf)">生成 CAPA</el-button>
            </el-form>
          </template>
        </section>

        <section v-if="d.status === 'SUBMITTED'">
          <h3>批准</h3>
          <p class="muted small">{{ d.submittedBy }} {{ fmtTime(d.submittedAt) }} 提交，批准人不能是提交人。</p>
          <el-form v-if="isQso && d.submittedBy !== auth.user?.username" label-position="top" @submit.prevent>
            <el-form-item label="签批密码（本人登录密码）"><el-input v-model="password" type="password" show-password autocomplete="current-password" /></el-form-item>
            <el-button :loading="busy" @click="ask('reject', '退回自查报告', '退回原因')">退回</el-button>
            <el-button type="primary" :loading="busy" :disabled="!password" @click="act('approve', { password }, '自查报告已批准')">批准自查报告</el-button>
          </el-form>
        </section>

        <section v-if="d.approvedBy">
          <h3>报告和反馈</h3>
          <p class="muted small">{{ d.approvedBy }} {{ fmtTime(d.approvedAt) }} 批准</p>
          <p v-if="d.repReportedOn">{{ d.repReportedOn }} 已向 {{ d.repName }} 报告。反馈部门：{{ d.feedback }}</p>
          <el-form v-else-if="canEdit" label-position="top" @submit.prevent>
            <div class="grid">
              <el-form-item label="向法定代表人报告日期"><el-date-picker v-model="rf.reportedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
              <el-form-item label="反馈了哪些部门"><el-input v-model="rf.feedback" maxlength="500" placeholder="如：质量部、采购部" /></el-form-item>
            </div>
            <el-button :loading="busy" @click="act('rep-report', { ...rf }, '已登记向法定代表人报告')">登记报告法定代表人</el-button>
          </el-form>
          <p v-if="d.authorityOn" class="gap">{{ d.authorityOn }} 已报送 {{ d.authority }}<template v-if="d.authorityRef">（{{ d.authorityRef }}）</template></p>
          <el-form v-else-if="canEdit && d.status === 'APPROVED'" class="gap" label-position="top" @submit.prevent>
            <div class="grid">
              <el-form-item label="报送日期"><el-date-picker v-model="af.reportedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
              <el-form-item label="报送的监测机构和药监部门"><el-input v-model="af.authority" maxlength="200" /></el-form-item>
              <el-form-item label="回执编号（可选）"><el-input v-model="af.ref" maxlength="100" /></el-form-item>
            </div>
            <el-button :loading="busy" @click="act('authority-report', { ...af }, '已登记报送')">登记报送监管部门</el-button>
          </el-form>
        </section>

        <section v-if="d.status === 'APPROVED' || d.status === 'CLOSED'">
          <h3>解除控制</h3>
          <p v-if="d.closedBy" class="pre">{{ d.systemAssessment }}<span class="muted small">（{{ d.closedBy }} · {{ fmtTime(d.closedAt) }}）</span></p>
          <el-form v-else-if="isQso" label-position="top" @submit.prevent>
            <p class="muted small">CAPA 都已验证、已向法定代表人报告，风险因素消除后再解除。冻结的批次要另外到质量页解冻。</p>
            <el-form-item label="质量管理体系评估"><el-input v-model="zf.systemAssessment" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
            <el-form-item label="签批密码（本人登录密码）"><el-input v-model="zf.password" type="password" show-password autocomplete="current-password" /></el-form-item>
            <el-button type="primary" :loading="busy" @click="act('close', { ...zf }, '已解除控制')">签批解除控制</el-button>
          </el-form>
          <p v-else class="muted small">由质量安全负责人评估后解除。</p>
        </section>

        <AttachmentList owner-type="CAUSE_CHECK" :owner-id="d.id" :can-upload="canEdit && d.status !== 'CANCELLED'" title="附件（检验报告、自查记录、报送回执）" />
        <div v-if="canEdit && ['OPEN', 'SUBMITTED'].includes(d.status)"><el-button type="danger" plain size="small" @click="ask('cancel', '作废有因自查', '作废原因')">作废自查</el-button></div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtTime, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import StatusTag from './StatusTag.vue'

// openId：从投诉或总览待办跳过来时要打开的那一份；complaints：用来选可并入的不良反应
const props = defineProps({ openId: { type: Number, default: 0 }, complaints: { type: Array, default: () => [] } })
const emit = defineEmits(['changed'])
const ASPECTS = { MATERIAL: '产品原料', FORMULA: '配方', PROCESS: '生产工艺', QUALITY: '生产质量管理', STORAGE: '贮存运输' }
const auth = useAuth()
const rd = useRefData()
const canEdit = computed(() => auth.hasAny('QA', 'QSO'))
const isQso = computed(() => auth.hasAny('QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const future = (d) => d > endOfToday

const rows = ref([])
const loader = useLoader(async () => { rows.value = await http.get('/qms/cause-checks') })
const load = () => loader.run()
const table = usePaged(rows)

const dt = reactive({ visible: false, row: null })
const d = computed(() => dt.row)
const busy = ref(false)
const password = ref('')
const linkIds = ref([])
const cf = reactive({ controls: '', plan: '', aspects: [], problems: '', assessment: '', measures: '' })
const pf = reactive({ on: false })
const rf = reactive({ reportedOn: '', feedback: '' })
const af = reactive({ reportedOn: '', authority: '', ref: '' })
const zf = reactive({ systemAssessment: '', password: '' })
const linkable = computed(() => props.complaints.filter((c) => c.category === 'ADVERSE' && c.status === 'OPEN' && !c.causeCheckId && c.itemId === d.value?.itemId))
const canLink = computed(() => canEdit.value && d.value?.status === 'OPEN' && linkable.value.length > 0)
const content = computed(() => [['风险控制措施', d.value.controls], ['自查方案', d.value.plan], ['自查的方面', d.value.aspectLabels], ['发现的问题', d.value.problems],
  ['产品质量安全评价', d.value.assessment], ['整改措施', d.value.measures]])

function fill(row) {
  cf.controls = row.controls
  cf.aspects = [...row.aspects]
  for (const k of ['plan', 'problems', 'assessment', 'measures']) cf[k] = row[k] || ''
}
function show(row) {
  Object.assign(dt, { visible: true, row })
  fill(row)
  password.value = ''
  linkIds.value = []
  pf.on = false
  Object.assign(rf, { reportedOn: today(), feedback: '' })
  Object.assign(af, { reportedOn: today(), authority: '', ref: '' })
  Object.assign(zf, { systemAssessment: '', password: '' })
}

async function act(path, body, message, form) {
  if (busy.value) return
  busy.value = true
  try {
    dt.row = await http.post(`/qms/cause-checks/${d.value.id}/${path}`, body)
    if (path === 'content' || path === 'reject') fill(dt.row)
    if (path === 'complaints') linkIds.value = []
    if (path === 'approve') password.value = ''
    if (form) form.on = false
    ElMessage.success(message)
    emit('changed')
    load()
  } finally {
    busy.value = false
  }
}

// 先保存再提交，免得页面上刚改的内容没进报告
async function submit() {
  if (busy.value) return
  busy.value = true
  try {
    dt.row = await http.post(`/qms/cause-checks/${d.value.id}/content`, { ...cf })
    dt.row = await http.post(`/qms/cause-checks/${d.value.id}/submit`)
    ElMessage.success('已提交，等待质量安全负责人批准')
    emit('changed')
    load()
  } finally {
    busy.value = false
  }
}

async function ask(path, title, label) {
  const r = await ElMessageBox.prompt(label, title, { confirmButtonText: title, cancelButtonText: '取消', inputPlaceholder: label,
    inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写不超过 300 字的原因' }).catch(() => null)
  if (r) await act(path, { note: r.value }, path === 'reject' ? '已退回' : '已作废')
}

const fm = reactive({ visible: false, saving: false })
async function openCreate() {
  Object.assign(fm, { visible: true, saving: false, cause: 'SAMPLING', happenedOn: today(), causeRef: '', itemId: null, batchNo: '', reason: '', controls: '' })
}
async function create() {
  if (!fm.happenedOn || !fm.reason.trim() || !fm.controls.trim()) return ElMessage.warning('请填写获知日期、原因说明和已采取的风险控制措施')
  if (fm.saving) return
  fm.saving = true
  try {
    const { cause, happenedOn, causeRef, itemId, batchNo, reason, controls } = fm
    const k = await http.post('/qms/cause-checks', { cause, happenedOn, causeRef, itemId, batchNo, reason, controls })
    ElMessage.success(`有因启动自查 ${k.checkNo} 已启动`)
    fm.visible = false
    await load()
    show(k)
  } finally {
    fm.saving = false
  }
}

async function openById(id) {
  if (id) show(await http.get(`/qms/cause-checks/${id}`))
}
watch(() => props.openId, openById)
onMounted(async () => {
  await Promise.all([load(), rd.load()])
  await openById(props.openId)
})
</script>

<style scoped>
.pane { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.lead { flex: 1 1 260px; margin: 0; }
.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 12px; }
@media (max-width: 768px) { .grid { grid-template-columns: 1fr; } }
.detail { display: grid; gap: 14px; }
.detail p { margin: 0 0 6px; }
section { border-top: 1px solid var(--lg-stroke); padding-top: 12px; }
h3 { font-size: 14px; margin: 0 0 8px; }
dl { display: grid; grid-template-columns: 120px minmax(0, 1fr); gap: 6px 10px; margin: 0; }
dt { color: var(--el-text-color-secondary); }
dd { margin: 0; overflow-wrap: anywhere; }
.line { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
.gap { margin-top: 14px; }
.warn { color: var(--el-color-danger); }
.pre { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
