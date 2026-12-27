<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <el-card v-else shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="head">
        <b>供应商条件变化</b>
        <div class="toolbar"><ExportButton report="supplier-changes" /><el-button v-if="canRegister" type="primary" @click="openCreate">登记变化</el-button></div>
      </div>
    </template>
    <p class="muted small intro">
      供应商的证照、场地、工艺或质量体系变了就登记，由质量部门评估会不会影响来料质量。评估为需要重新审核的，在<router-link class="link" to="/qms?tab=audits">供应商审核</router-link>里登记新的审核后才算完成；能不能继续下单看审核结论。
    </p>
    <el-table :data="pg.paged.value" row-key="id" v-loading="loader.loading.value" empty-text="还没有登记过变化" scrollbar-tabindex="0">
      <el-table-column v-if="!narrow" label="编号" min-width="140"><template #default="{ row }"><span class="mono">{{ row.changeNo }}</span><div class="muted small">{{ row.foundOn }} 发现</div></template></el-table-column>
      <el-table-column label="供应商和变化" :min-width="narrow ? 130 : 200"><template #default="{ row }">{{ row.supplierName }}<div class="muted small">{{ row.typeLabels }}</div><div v-if="narrow" class="muted small"><span class="mono">{{ row.changeNo }}</span>，{{ row.foundOn }} 发现</div></template></el-table-column>
      <el-table-column label="评估" :min-width="narrow ? 110 : 150">
        <template #default="{ row }">
          <el-tag :type="TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag>
          <el-tag v-if="row.pauseOrder && (row.status === 'PENDING' || row.waitingAudit)" type="danger" size="small" disable-transitions style="margin-left:4px">暂停新下单</el-tag>
          <div v-if="row.capaNo" class="muted small">CAPA {{ row.capaNo }}（{{ row.capaStatusLabel }}）</div>
          <div v-if="row.waitingAudit" class="small bad">还没登记审核</div>
        </template>
      </el-table-column>
      <el-table-column label="" :width="narrow ? 90 : 130">
        <template #default="{ row }">
          <el-button size="small" text @click="openDetail(row)">详情</el-button>
          <el-button v-if="isQuality && row.status === 'PENDING'" size="small" text type="primary" @click="openAssess(row)">评估</el-button>
        </template>
      </el-table-column>
    </el-table>
    <ListPager v-model:page="pg.page.value" v-model:size="pg.size.value" :total="pg.total.value" />
    <ListCapHint :count="data?.changes.length || 0" />

    <el-dialog append-to-body v-model="ed.visible" title="登记供应商条件变化" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="供应商">
          <el-select id="sg-supplier" v-model="ed.supplierId" placeholder="选择供应商" filterable style="width:100%">
            <el-option v-for="p in rd.suppliers.value" :key="p.id" :value="p.id" :label="p.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="哪方面变了">
          <el-checkbox-group v-model="ed.types" aria-label="哪方面变了"><el-checkbox v-for="t in data?.types || []" :key="t.code" :value="t.code">{{ t.label }}</el-checkbox></el-checkbox-group>
        </el-form-item>
        <div class="form-row">
          <el-form-item label="怎么知道的">
            <el-select id="sg-source" v-model="ed.source" placeholder="请选择" style="width:100%"><el-option v-for="s in data?.sources || []" :key="s.code" :value="s.code" :label="s.label" /></el-select>
          </el-form-item>
          <el-form-item label="发现日期"><el-date-picker id="sg-date" v-model="ed.foundOn" value-format="YYYY-MM-DD" :disabled-date="(d) => d > endOfToday" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="变化情况"><el-input id="sg-desc" v-model="ed.description" type="textarea" :rows="4" maxlength="1000" placeholder="变了什么、从什么时候开始、影响哪些物料" /></el-form-item>
        <el-form-item><el-checkbox v-model="ed.pauseOrder">暂停对该供应商下新采购单（待评估或重审期间拦住新下单）</el-checkbox></el-form-item>
        <p class="muted small">保存后可以在详情里上传供应商来函、检查照片等材料。</p>
      </el-form>
      <template #footer>
        <el-button @click="ed.visible = false">取消</el-button>
        <el-button type="primary" :loading="ed.saving" @click="saveCreate">登记变化</el-button>
      </template>
    </el-dialog>

    <el-dialog append-to-body v-model="as.visible" :title="`评估 ${as.row?.changeNo || ''}`" width="640px" :close-on-click-modal="false">
      <el-form v-if="as.row" label-position="top" @submit.prevent>
        <p class="small pre" style="margin-top:0"><b>{{ as.row.supplierName }}</b>，{{ as.row.typeLabels }}：{{ as.row.description }}</p>
        <el-form-item label="评估结论">
          <el-radio-group v-model="as.result" aria-label="评估结论">
            <el-radio value="NO_IMPACT">不影响供货</el-radio><el-radio value="CORRECT">需要整改</el-radio><el-radio value="REAUDIT">需要重新审核</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="评估意见"><el-input id="sg-opinion" v-model="as.opinion" type="textarea" :rows="3" maxlength="1000" placeholder="核对了什么、依据是什么" /></el-form-item>
        <template v-if="as.result === 'CORRECT'">
          <el-form-item label="整改措施（生成 CAPA）"><el-input id="sg-capa" v-model="as.capa" type="textarea" :rows="2" maxlength="900" /></el-form-item>
          <div class="form-row">
            <el-form-item label="整改负责人"><el-input id="sg-owner" v-model="as.owner" maxlength="64" /></el-form-item>
            <el-form-item label="整改期限"><el-date-picker id="sg-due" v-model="as.dueDate" value-format="YYYY-MM-DD" :disabled-date="(d) => d < startOfToday" style="width:100%" /></el-form-item>
          </div>
        </template>
        <el-form-item v-if="as.result === 'REAUDIT'"><el-checkbox v-model="as.pauseOrder">重审完成前暂停对该供应商下新采购单</el-checkbox></el-form-item>
        <el-form-item label="签批密码"><el-input id="sg-pwd" v-model="as.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="saveAssess" /></el-form-item>
        <p class="muted small">评估人不能是登记人。</p>
      </el-form>
      <template #footer>
        <el-button @click="as.visible = false">取消</el-button>
        <el-button type="primary" :loading="as.saving" @click="saveAssess">签批评估</el-button>
      </template>
    </el-dialog>

    <el-dialog append-to-body v-model="dt.visible" :title="`供应商条件变化 ${dt.row?.changeNo || ''}`" width="640px">
      <template v-if="dt.row">
        <p style="margin-top:0"><el-tag :type="TAG[dt.row.status]" size="small" disable-transitions>{{ dt.row.statusLabel }}</el-tag> <el-tag v-if="dt.row.pauseOrder && (dt.row.status === 'PENDING' || dt.row.waitingAudit)" type="danger" size="small" disable-transitions>暂停新下单</el-tag> {{ dt.row.supplierName }}，{{ dt.row.foundOn }} 发现（{{ dt.row.sourceLabel }}）</p>
        <p class="small pre"><b>{{ dt.row.typeLabels }}：</b>{{ dt.row.description }}</p>
        <p class="muted small">{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记</p>
        <template v-if="dt.row.assessedBy">
          <p class="small pre"><b>评估意见：</b>{{ dt.row.opinion }}</p>
          <p v-if="dt.row.capaNo" class="small"><router-link class="link" to="/qms?tab=capas">CAPA {{ dt.row.capaNo }}</router-link>（{{ dt.row.capaStatusLabel }}）</p>
          <p v-if="dt.row.status === 'REAUDIT'" class="small">{{ dt.row.waitingAudit ? '还没登记审核，到' : '已经重新审核，见' }}<router-link class="link" to="/qms?tab=audits">供应商审核</router-link></p>
          <p class="muted small">{{ dt.row.assessedBy }} {{ fmtTime(dt.row.assessedAt) }} 签批</p>
        </template>
        <p v-if="dt.row.cancelledBy" class="small pre"><b>已撤回：</b>{{ dt.row.cancelReason }}（{{ dt.row.cancelledBy }} {{ fmtTime(dt.row.cancelledAt) }}）</p>
        <AttachmentList owner-type="SUPPLIER_CHANGE" :owner-id="dt.row.id" :can-upload="canRegister && dt.row.status !== 'CANCELLED'" title="来函和评估材料" empty-text="还没有上传（不是必须的）" />
      </template>
      <template #footer>
        <el-button v-if="isQuality && dt.row?.status === 'PENDING'" type="danger" plain @click="withdraw">撤回登记</el-button>
        <el-button @click="dt.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const TAG = { PENDING: 'warning', NO_IMPACT: 'success', CORRECT: 'warning', REAUDIT: 'warning', CANCELLED: 'info' }

const auth = useAuth()
const rd = useRefData()
const canRegister = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'WAREHOUSE', 'QA', 'QSO'))
const isQuality = computed(() => auth.hasAny('QA', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const startOfToday = startOfBusinessDay()
const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/supplier-files/changes') })
const load = () => loader.run()
const pg = usePaged(computed(() => data.value?.changes))
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
defineExpose({ load })

const ed = reactive({ visible: false, saving: false, supplierId: null, types: [], source: null, foundOn: '', description: '', pauseOrder: false })
async function openCreate() {
  await rd.ready()
  Object.assign(ed, { visible: true, saving: false, supplierId: null, types: [], source: null, foundOn: today(), description: '', pauseOrder: false })
}
async function saveCreate() {
  if (ed.saving) return
  if (!ed.supplierId || !ed.source || !ed.foundOn) return ElMessage.warning('请选择供应商、怎么知道的和发现日期')
  if (!ed.types.length) return ElMessage.warning('请勾选哪方面变了')
  if (!ed.description.trim()) return ElMessage.warning('请写明变化情况')
  ed.saving = true
  try {
    const r = await http.post('/supplier-files/changes', { supplierId: ed.supplierId, types: ed.types, source: ed.source, foundOn: ed.foundOn, description: ed.description, pauseOrder: ed.pauseOrder })
    ElMessage.success(`${r.changeNo} 已登记，等质量部门评估`)
    ed.visible = false
    load()
  } finally {
    ed.saving = false
  }
}

const as = reactive({ visible: false, saving: false, row: null, result: '', opinion: '', capa: '', owner: '', dueDate: '', password: '', pauseOrder: false })
function openAssess(row) {
  Object.assign(as, { visible: true, saving: false, row, result: '', opinion: '', capa: '', owner: '', dueDate: daysFromToday(30), password: '', pauseOrder: !!row.pauseOrder })
}
async function saveAssess() {
  if (as.saving) return
  if (!as.result) return ElMessage.warning('请选择评估结论')
  if (!as.opinion.trim()) return ElMessage.warning('请写明评估意见')
  if (as.result === 'CORRECT' && (!as.capa.trim() || !as.owner.trim() || !as.dueDate)) return ElMessage.warning('请填写整改措施、负责人和期限')
  if (!as.password) return ElMessage.warning('请输入签批密码')
  as.saving = true
  try {
    const r = await http.post(`/supplier-files/changes/${as.row.id}/assess`, { result: as.result, opinion: as.opinion, password: as.password,
      pauseOrder: as.result === 'REAUDIT' ? as.pauseOrder : false,
      capa: as.result === 'CORRECT' ? { actionType: 'CORRECTIVE', description: as.capa, owner: as.owner, dueDate: as.dueDate } : null })
    ElMessage.success(`${r.changeNo} 已评估：${r.statusLabel}`)
    as.visible = false
    load()
  } finally {
    as.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
function openDetail(row) {
  Object.assign(dt, { visible: true, row })
}
async function withdraw() {
  const answer = await ElMessageBox.prompt(`撤回 ${dt.row.changeNo}，原内容保留。`, '撤回登记', {
    confirmButtonText: '撤回登记', cancelButtonText: '不了', inputPlaceholder: '撤回原因',
    inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写不超过 300 字的原因'
  }).catch(() => null)
  if (!answer) return
  dt.row = await http.post(`/supplier-files/changes/${dt.row.id}/cancel`, { reason: answer.value })
  ElMessage.success('登记已撤回')
  load()
}
</script>

<style scoped>
.link { color: var(--el-color-primary); }
.intro { margin: 12px 16px; line-height: 1.7; }
.head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 200px; }
.pre { white-space: pre-wrap; }
.bad { color: var(--el-color-danger); }
</style>
