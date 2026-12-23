<template>
  <div class="reports">
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else-if="ledger">
      <el-card shadow="never">
        <div class="toolbar head">
          <p class="status" :class="{ warn: ledger.check.state === 'OVERDUE' }">{{ ledger.check.detail }}</p>
          <ExportButton v-if="canExport" report="dept-assessments" label="导出部门评估" />
          <el-button v-if="isCurrent" type="primary" @click="openSubmit">评估各部门</el-button>
        </div>
        <p class="muted small">质量安全负责人要定期评估各部门落实质量安全责任制的情况，把结果报告法定代表人（主体责任规定第十二条）。法规没有写多久一次，周期按质量部确认的填。部门和职责取自<router-link class="link" to="/org">组织机构</router-link>。评估只有管理员、质量部门和法定代表人（或被委托人）能看。</p>
      </el-card>
      <el-card shadow="never" body-style="padding:0 0 8px">
        <el-table :data="table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有部门责任制评估">
          <el-table-column label="评估" min-width="150">
            <template #default="{ row }"><span class="mono">{{ row.assessNo }}</span><div class="muted small">{{ row.qsoName }} · {{ row.assessedOn }}</div><div class="muted small">{{ row.periodFrom }} 至 {{ row.periodTo }}</div></template>
          </el-table-column>
          <el-table-column label="结果" min-width="130"><template #default="{ row }">{{ row.lines.length }} 个部门<div class="small" :class="row.unfinished ? 'warn' : 'muted'">{{ row.unfinished ? `${row.unfinished} 个没有完全落实` : '都已落实' }}</div></template></el-table-column>
          <el-table-column label="签收" min-width="130">
            <template #default="{ row }">
              <el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag>
              <div v-if="row.receivedOn" class="muted small">{{ row.receiverTitle }} {{ row.receiverName }} · {{ row.receivedOn }}</div>
            </template>
          </el-table-column>
          <el-table-column label="" width="80" :fixed="narrow ? false : 'right'"><template #default="{ row }"><el-button size="small" text @click="openDetail(row)">详情</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="table.page.value" v-model:size="table.size.value" :total="table.total.value" />
        <ListCapHint :count="ledger.assessments.length" :cap="300" />
      </el-card>
    </template>

    <!-- 提交 -->
    <el-dialog v-model="sb.visible" title="评估各部门落实质量安全责任制" width="760px" :close-on-click-modal="false" :close-on-press-escape="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-row">
          <el-form-item label="评估期开始"><el-date-picker id="da-from" v-model="sb.periodFrom" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
          <el-form-item label="评估期结束"><el-date-picker id="da-to" v-model="sb.periodTo" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
          <el-form-item label="评估日期"><el-date-picker id="da-on" v-model="sb.assessedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
        </div>
        <section v-for="l in sb.lines" :key="l.departmentId" class="dept">
          <b>{{ l.name }}</b><span v-if="l.headName" class="muted small"> · 负责人 {{ l.headName }}</span>
          <p class="muted small text">职责：{{ l.duties }}</p>
          <el-radio-group v-model="l.result" :aria-label="`${l.name}落实情况`">
            <el-radio v-for="r in RESULTS" :key="r[0]" :value="r[0]">{{ r[1] }}</el-radio>
          </el-radio-group>
          <el-input v-model="l.risks" :aria-label="`${l.name}的风险和问题`" type="textarea" :rows="2" maxlength="1000" placeholder="部门识别的质量安全风险、存在的问题，没有的写“无”" />
          <el-input v-if="l.result && l.result !== 'DONE' || l.measures" v-model="l.measures" :aria-label="`${l.name}的整改措施`" type="textarea" :rows="2" maxlength="1000" placeholder="整改措施、负责人和期限" class="measures" />
        </section>
        <el-form-item label="总体评价和建议"><el-input id="da-summary" v-model="sb.summary" type="textarea" :rows="3" maxlength="2000" show-word-limit /></el-form-item>
        <el-form-item label="签批密码"><el-input id="da-pwd" v-model="sb.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="submit" /></el-form-item>
        <p class="muted small">提交后内容不能修改，写错的作废后重新提交。</p>
      </el-form>
      <template #footer>
        <el-button @click="sb.visible = false">取消</el-button>
        <el-button type="primary" :loading="sb.saving" @click="submit">签批并提交评估</el-button>
      </template>
    </el-dialog>

    <!-- 详情 -->
    <el-dialog v-model="dt.visible" :title="`部门责任制评估 ${row?.assessNo || ''}`" width="680px" destroy-on-close>
      <div v-if="row" class="detail">
        <p><el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag> {{ row.qsoName }}（{{ row.submittedBy }}）{{ row.assessedOn }} 评估，评估期 {{ row.periodFrom }} 至 {{ row.periodTo }}</p>
        <template v-for="l in row.lines" :key="l.departmentId">
          <h4>{{ l.deptName }} <el-tag :type="RESULT_TAG[l.result]" size="small" disable-transitions>{{ l.resultLabel }}</el-tag></h4>
          <p class="text small"><span class="muted">职责：{{ l.duties }}</span>
风险和问题：{{ l.risks }}<template v-if="l.measures">
整改措施：{{ l.measures }}</template></p>
        </template>
        <h4>总体评价和建议</h4><p class="text">{{ row.summary }}</p>
        <template v-if="row.receivedOn">
          <h4>签收</h4>
          <p class="text">{{ row.receiverTitle }} {{ row.receiverName }}，{{ row.receivedOn }} {{ row.receiptOnline ? '在系统里签收' : `在纸质报告上签字（${row.receivedBy} 登记）` }}<template v-if="row.receiverOpinion">
批示意见：{{ row.receiverOpinion }}</template></p>
        </template>
        <p v-if="row.voidedAt" class="text"><b>作废：</b>{{ row.voidedBy }} {{ fmtTime(row.voidedAt) }}，{{ row.voidReason }}</p>
        <AttachmentList owner-type="DEPT_ASSESSMENT" :owner-id="row.id" :can-upload="canRegister && row.state !== 'VOIDED'" title="签字的评估报告扫描件" empty-text="还没有上传" />

        <template v-if="row.state === 'PENDING' && canSign">
          <el-divider />
          <h4>以{{ ledger.signAs }}身份签收</h4>
          <el-form label-position="top" @submit.prevent>
            <el-form-item label="批示意见（选填）"><el-input id="da-sign-opinion" v-model="rc.opinion" type="textarea" :rows="2" maxlength="500" /></el-form-item>
            <el-form-item label="签批密码"><el-input id="da-sign-pwd" v-model="rc.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="sign" /></el-form-item>
          </el-form>
          <el-button type="primary" :loading="rc.saving" @click="sign">签收评估</el-button>
        </template>
        <template v-else-if="row.state === 'PENDING' && canRegister">
          <el-divider />
          <h4>登记纸质签收</h4>
          <p class="muted small">法定代表人在“组织机构”里关联了系统账号的，可以自己登录签收。没有账号的，打印报告请其签字，上传扫描件后在这里登记。</p>
          <el-form label-position="top" @submit.prevent>
            <div class="form-row">
              <el-form-item label="签收日期"><el-date-picker id="da-received" v-model="rc.receivedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
              <el-form-item label="签收人">
                <el-radio-group v-model="rc.byProxy" aria-label="签收人"><el-radio :value="false">法定代表人</el-radio><el-radio :value="true">被委托人</el-radio></el-radio-group>
              </el-form-item>
            </div>
            <el-form-item label="批示意见（照纸质报告填，选填）"><el-input id="da-opinion" v-model="rc.opinion" type="textarea" :rows="2" maxlength="500" /></el-form-item>
          </el-form>
          <el-button type="primary" :loading="rc.saving" @click="register">登记签收</el-button>
        </template>
      </div>
      <template #footer>
        <el-button v-if="row && canRegister && row.state !== 'VOIDED'" type="danger" plain @click="invalidate">作废</el-button>
        <el-button v-if="row" @click="$router.push(`/dept-assessment-print?id=${row.id}`)">打印评估报告</el-button>
        <el-button @click="dt.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtTime, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

defineProps({ isCurrent: { type: Boolean, default: false } })
const RESULTS = [['DONE', '落实'], ['PARTIAL', '部分落实'], ['NOT_DONE', '没有落实']]
const RESULT_TAG = { DONE: 'success', PARTIAL: 'warning', NOT_DONE: 'danger' }
const TAG = { PENDING: 'warning', RECEIVED: 'success', VOIDED: 'info' }

const auth = useAuth()
const canRegister = computed(() => auth.hasAny('ADMIN', 'QSO'))
const canExport = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO'))
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
const endOfToday = new Date(`${today()}T23:59:59`)
const afterToday = (d) => d > endOfToday

const ledger = ref(null)
const loader = useLoader(async () => { ledger.value = await http.get('/qso/dept-assessments') })
const load = () => loader.run()
const table = usePaged(computed(() => ledger.value?.assessments))
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

// 提交
const sb = reactive({ visible: false, saving: false, periodFrom: '', periodTo: '', assessedOn: '', summary: '', lines: [], password: '' })
function openSubmit() {
  if (!ledger.value.departments.length) return ElMessage.warning('还没有登记部门，请先在“组织机构”里登记部门和职责')
  Object.assign(sb, { visible: true, saving: false, periodFrom: ledger.value.nextPeriodFrom || daysFromToday(-364), periodTo: today(), assessedOn: today(), summary: '', password: '',
    lines: ledger.value.departments.map((d) => ({ departmentId: d.id, name: d.name, headName: d.headName, duties: d.duties, result: '', risks: '', measures: '' })) })
}
async function submit() {
  if (sb.saving) return
  if (!sb.periodFrom || !sb.periodTo || !sb.assessedOn) return ElMessage.warning('请选择评估期和评估日期')
  const bad = sb.lines.find((l) => !l.result || !l.risks.trim() || (l.result !== 'DONE' && !l.measures.trim()))
  if (bad) return ElMessage.warning(`${bad.name}：${!bad.result ? '请选择落实情况' : !bad.risks.trim() ? '请写明风险和问题，没有的写“无”' : '没有完全落实，请写明整改措施'}`)
  if (!sb.summary.trim()) return ElMessage.warning('请写明总体评价')
  if (!sb.password) return ElMessage.warning('请输入签批密码')
  sb.saving = true
  try {
    const r = await http.post('/qso/dept-assessments', { periodFrom: sb.periodFrom, periodTo: sb.periodTo, assessedOn: sb.assessedOn, summary: sb.summary, password: sb.password,
      lines: sb.lines.map(({ departmentId, result, risks, measures }) => ({ departmentId, result, risks, measures })) })
    ElMessage.success(`评估 ${r.assessNo} 已提交，等法定代表人签收`)
    sb.visible = false
    await load()
    openDetail(r)
  } finally {
    sb.saving = false
  }
}

// 详情、签收、作废
const dt = reactive({ visible: false })
const row = ref(null)
const rc = reactive({ saving: false, receivedOn: '', byProxy: false, opinion: '', password: '' })
const canSign = computed(() => !!ledger.value?.signAs && row.value?.submittedBy !== auth.user?.username)
function openDetail(r) {
  row.value = r
  Object.assign(rc, { saving: false, receivedOn: today(), byProxy: false, opinion: '', password: '' })
  dt.visible = true
}
async function receive(path, body, message) {
  if (rc.saving) return
  rc.saving = true
  try {
    row.value = await http.post(`/qso/dept-assessments/${row.value.id}/${path}`, body)
    ElMessage.success(message)
    load()
  } finally {
    rc.saving = false
  }
}
function sign() {
  if (!rc.password) return ElMessage.warning('请输入签批密码')
  return receive('sign', { opinion: rc.opinion, password: rc.password }, '评估已签收')
}
function register() {
  if (!rc.receivedOn) return ElMessage.warning('请选择签收日期')
  return receive('receipt', { receivedOn: rc.receivedOn, byProxy: rc.byProxy, opinion: rc.opinion }, '已登记签收')
}
async function invalidate() {
  const answer = await ElMessageBox.prompt(`作废评估 ${row.value.assessNo}。原内容保留，可以重新提交。`, '作废评估', {
    confirmButtonText: '作废评估', cancelButtonText: '不了', inputPlaceholder: '作废原因',
    inputValidator: (v) => (!!v?.trim() && v.length <= 500) || '请填写不超过 500 字的原因'
  }).catch(() => null)
  if (!answer) return
  row.value = await http.post(`/qso/dept-assessments/${row.value.id}/void`, { reason: answer.value })
  ElMessage.success('评估已作废')
  load()
}
</script>

<style scoped>
.link { color: var(--el-color-primary); }
.reports { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.head { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.status { margin: 0; flex: 1 1 260px; }
.warn { color: var(--el-color-danger); }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 160px; }
.dept { padding: 10px 0 12px; border-top: 1px solid var(--lg-stroke); }
.dept:last-of-type { margin-bottom: 8px; }
.dept .measures { margin-top: 6px; }
.detail h4 { margin: 12px 0 4px; }
.text { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
