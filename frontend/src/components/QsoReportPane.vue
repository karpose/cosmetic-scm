<template>
  <div class="reports">
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else-if="ledger">
      <el-card shadow="never">
        <div class="toolbar head">
          <p class="status" :class="{ warn: ledger.check.state === 'OVERDUE' }">{{ ledger.check.detail }}</p>
          <ExportButton v-if="canExport" report="qso-reports" label="导出书面报告" />
          <el-button v-if="isCurrent" type="primary" @click="openSubmit">提交书面报告</el-button>
        </div>
        <p class="muted small">质量安全负责人要定期以书面报告形式向法定代表人报告质量管理体系运行情况（检查要点第 4 项第 3 点）。法规没有写多久一次，周期按质量部确认的填，“上线检查”页可以看生效值。报告只有管理员、质量部门和法定代表人（或被委托人）能看。</p>
      </el-card>
      <el-card shadow="never" body-style="padding:0 0 8px">
        <el-table :data="table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有书面报告">
          <el-table-column label="报告" min-width="150">
            <template #default="{ row }"><span class="mono">{{ row.reportNo }}</span><div class="muted small">{{ row.qsoName }} · {{ row.reportOn }}</div><div v-if="narrow" class="muted small">报告期 {{ row.periodFrom }} 至 {{ row.periodTo }}</div></template>
          </el-table-column>
          <el-table-column v-if="!narrow" label="报告期" width="190"><template #default="{ row }"><span class="mono small">{{ row.periodFrom }} 至 {{ row.periodTo }}</span></template></el-table-column>
          <el-table-column v-if="!narrow" label="发现的问题和风险" min-width="220"><template #default="{ row }"><div class="ellipsis">{{ row.problems }}</div></template></el-table-column>
          <el-table-column label="签收" min-width="130">
            <template #default="{ row }">
              <el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag>
              <div v-if="row.receivedOn" class="muted small">{{ row.receiverTitle }} {{ row.receiverName }} · {{ row.receivedOn }}</div>
            </template>
          </el-table-column>
          <el-table-column label="" width="80" :fixed="narrow ? false : 'right'"><template #default="{ row }"><el-button size="small" text @click="openDetail(row)">详情</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="table.page.value" v-model:size="table.size.value" :total="table.total.value" />
        <ListCapHint :count="ledger.reports.length" :cap="300" />
      </el-card>
    </template>

    <!-- 提交 -->
    <el-dialog v-model="sb.visible" title="提交质量管理体系运行报告" width="680px" :close-on-click-modal="false" :close-on-press-escape="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-row">
          <el-form-item label="报告期开始"><el-date-picker id="qr-from" v-model="sb.periodFrom" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" @change="loadFacts" /></el-form-item>
          <el-form-item label="报告期结束"><el-date-picker id="qr-to" v-model="sb.periodTo" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" @change="loadFacts" /></el-form-item>
          <el-form-item label="报告日期"><el-date-picker id="qr-on" v-model="sb.reportOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
        </div>
        <div class="facts small">
          <b>系统统计（提交时随报告存档）</b>
          <ul v-if="facts.length"><li v-for="f in facts" :key="f">{{ f }}</li></ul>
          <p v-else class="muted">选好报告期后显示。</p>
        </div>
        <el-form-item label="质量管理体系运行情况"><el-input id="qr-operation" v-model="sb.operation" type="textarea" :rows="4" maxlength="2000" show-word-limit placeholder="制度执行、受托生产监督、物料和产品放行、留样、培训等的情况" /></el-form-item>
        <el-form-item label="发现的问题和风险（没有的写“无”）"><el-input id="qr-problems" v-model="sb.problems" type="textarea" :rows="3" maxlength="2000" show-word-limit /></el-form-item>
        <el-form-item label="各部门落实质量安全责任制的评估（选填）"><el-input id="qr-dept" v-model="sb.deptAssessment" type="textarea" :rows="2" maxlength="2000" placeholder="主体责任规定第十三条要求定期评估并报告法定代表人，可以一并写在这里" /></el-form-item>
        <el-form-item label="意见和建议（选填）"><el-input id="qr-suggest" v-model="sb.suggestions" type="textarea" :rows="2" maxlength="2000" placeholder="需要法定代表人决定或提供资源的事项" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="qr-pwd" v-model="sb.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="submit" /></el-form-item>
        <p class="muted small">提交后内容不能修改，写错的作废后重新提交。</p>
      </el-form>
      <template #footer>
        <el-button @click="sb.visible = false">取消</el-button>
        <el-button type="primary" :loading="sb.saving" @click="submit">签批并提交报告</el-button>
      </template>
    </el-dialog>

    <!-- 详情 -->
    <el-dialog v-model="dt.visible" :title="`质量管理体系运行报告 ${row?.reportNo || ''}`" width="680px" destroy-on-close>
      <div v-if="row" class="detail">
        <p><el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag> {{ row.qsoName }}（{{ row.submittedBy }}）{{ row.reportOn }} 报告，报告期 {{ row.periodFrom }} 至 {{ row.periodTo }}</p>
        <template v-for="s in sections(row)" :key="s[0]"><h4>{{ s[0] }}</h4><p class="text">{{ s[1] }}</p></template>
        <template v-if="row.receivedOn">
          <h4>签收</h4>
          <p class="text">{{ row.receiverTitle }} {{ row.receiverName }}，{{ row.receivedOn }} {{ row.receiptOnline ? '在系统里签收' : `在纸质报告上签字（${row.receivedBy} 登记）` }}<template v-if="row.receiverOpinion">
批示意见：{{ row.receiverOpinion }}</template></p>
        </template>
        <p v-if="row.voidedAt" class="text"><b>作废：</b>{{ row.voidedBy }} {{ fmtTime(row.voidedAt) }}，{{ row.voidReason }}</p>
        <AttachmentList owner-type="QSO_REPORT" :owner-id="row.id" :can-upload="canRegister && row.state !== 'VOIDED'" title="签字的报告扫描件" empty-text="还没有上传" />

        <template v-if="row.state === 'PENDING' && canSign">
          <el-divider />
          <h4>以{{ ledger.signAs }}身份签收</h4>
          <el-form label-position="top" @submit.prevent>
            <el-form-item label="批示意见（选填）"><el-input id="qr-sign-opinion" v-model="rc.opinion" type="textarea" :rows="2" maxlength="500" /></el-form-item>
            <el-form-item label="签批密码"><el-input id="qr-sign-pwd" v-model="rc.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="sign" /></el-form-item>
          </el-form>
          <el-button type="primary" :loading="rc.saving" @click="sign">签收报告</el-button>
        </template>
        <template v-else-if="row.state === 'PENDING' && canRegister">
          <el-divider />
          <h4>登记纸质签收</h4>
          <p class="muted small">法定代表人在“组织机构”里关联了系统账号的，可以自己登录签收。没有账号的，打印报告请其签字，上传扫描件后在这里登记。</p>
          <el-form label-position="top" @submit.prevent>
            <div class="form-row">
              <el-form-item label="签收日期"><el-date-picker id="qr-received" v-model="rc.receivedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
              <el-form-item label="签收人">
                <el-radio-group v-model="rc.byProxy" aria-label="签收人"><el-radio :value="false">法定代表人</el-radio><el-radio :value="true">被委托人</el-radio></el-radio-group>
              </el-form-item>
            </div>
            <el-form-item label="批示意见（照纸质报告填，选填）"><el-input id="qr-opinion" v-model="rc.opinion" type="textarea" :rows="2" maxlength="500" /></el-form-item>
          </el-form>
          <el-button type="primary" :loading="rc.saving" @click="register">登记签收</el-button>
        </template>
      </div>
      <template #footer>
        <el-button v-if="row && canRegister && row.state !== 'VOIDED'" type="danger" plain @click="invalidate">作废</el-button>
        <el-button v-if="row" @click="$router.push(`/qso-report-print?id=${row.id}`)">打印报告</el-button>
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
import { fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

defineProps({ isCurrent: { type: Boolean, default: false } })
const TAG = { PENDING: 'warning', RECEIVED: 'success', VOIDED: 'info' }

const auth = useAuth()
const canRegister = computed(() => auth.hasAny('ADMIN', 'QSO'))
const canExport = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO'))
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
const endOfToday = new Date(`${today()}T23:59:59`)
const afterToday = (d) => d > endOfToday

const ledger = ref(null)
const loader = useLoader(async () => { ledger.value = await http.get('/qso/reports') })
const load = () => loader.run()
const table = usePaged(computed(() => ledger.value?.reports))
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

// 提交
const sb = reactive({ visible: false, saving: false, periodFrom: '', periodTo: '', reportOn: '', operation: '', problems: '', deptAssessment: '', suggestions: '', password: '' })
const facts = ref([])
const factsReq = latestOnly()
function monthsAgo(n) {
  const [y, m, d] = today().split('-').map(Number)
  const last = new Date(Date.UTC(y, m - n, 0)).getUTCDate()
  return new Date(Date.UTC(y, m - 1 - n, Math.min(d, last))).toISOString().slice(0, 10)
}
function openSubmit() {
  Object.assign(sb, { visible: true, saving: false, periodFrom: ledger.value.nextPeriodFrom || monthsAgo(ledger.value.intervalMonths), periodTo: today(), reportOn: today(), operation: '', problems: '', deptAssessment: '', suggestions: '', password: '' })
  loadFacts()
}
async function loadFacts() {
  const current = factsReq()
  facts.value = []
  if (!sb.periodFrom || !sb.periodTo || sb.periodFrom > sb.periodTo) return
  const res = await http.get('/qso/reports/facts', { params: { from: sb.periodFrom, to: sb.periodTo } })
  if (current()) facts.value = res
}
async function submit() {
  if (!sb.periodFrom || !sb.periodTo || !sb.reportOn) return ElMessage.warning('请选择报告期和报告日期')
  if (!sb.operation.trim() || !sb.problems.trim()) return ElMessage.warning('请写明体系运行情况和发现的问题，没有问题的写“无”')
  if (!sb.password) return ElMessage.warning('请输入签批密码')
  if (sb.saving) return
  sb.saving = true
  try {
    const { visible, saving, ...body } = sb
    const r = await http.post('/qso/reports', body)
    ElMessage.success(`报告 ${r.reportNo} 已提交，等法定代表人签收`)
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
const sections = (r) => [['系统统计', r.systemFacts.join('\n')], ['质量管理体系运行情况', r.operation], ['发现的问题和风险', r.problems],
  ['各部门落实质量安全责任制的评估', r.deptAssessment], ['意见和建议', r.suggestions]].filter((s) => s[1])
function openDetail(r) {
  row.value = r
  Object.assign(rc, { saving: false, receivedOn: today(), byProxy: false, opinion: '', password: '' })
  dt.visible = true
}
async function receive(path, body, message) {
  if (rc.saving) return
  rc.saving = true
  try {
    row.value = await http.post(`/qso/reports/${row.value.id}/${path}`, body)
    ElMessage.success(message)
    load()
  } finally {
    rc.saving = false
  }
}
function sign() {
  if (!rc.password) return ElMessage.warning('请输入签批密码')
  return receive('sign', { opinion: rc.opinion, password: rc.password }, '报告已签收')
}
function register() {
  if (!rc.receivedOn) return ElMessage.warning('请选择签收日期')
  return receive('receipt', { receivedOn: rc.receivedOn, byProxy: rc.byProxy, opinion: rc.opinion }, '已登记签收')
}
async function invalidate() {
  const answer = await ElMessageBox.prompt(`作废报告 ${row.value.reportNo}。原内容保留，可以重新提交。`, '作废报告', {
    confirmButtonText: '作废报告', cancelButtonText: '不了', inputPlaceholder: '作废原因',
    inputValidator: (v) => (!!v?.trim() && v.length <= 500) || '请填写不超过 500 字的原因'
  }).catch(() => null)
  if (!answer) return
  row.value = await http.post(`/qso/reports/${row.value.id}/void`, { reason: answer.value })
  ElMessage.success('报告已作废')
  load()
}
</script>

<style scoped>
.reports { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.head { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.status { margin: 0; flex: 1 1 260px; }
.warn { color: var(--el-color-danger); }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 160px; }
.facts { margin-bottom: 14px; }
.facts ul { margin: 4px 0 0; padding-left: 18px; }
.detail h4 { margin: 12px 0 4px; }
.text { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
