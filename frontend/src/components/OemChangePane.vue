<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <el-card v-else shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="head">
        <b>受托厂条件变化</b>
        <div class="toolbar"><ExportButton report="oem-changes" /><el-button v-if="canRegister" type="primary" @click="openCreate">登记变化</el-button></div>
      </div>
    </template>
    <p class="muted small intro">
      受托厂的生产条件、生产能力变了就登记，由质量安全负责人评估还满不满足委托生产的需要，对应检查要点委托生产版序号 10（GMP 第五十三条）。
      评估为停止委托的，不能再下委托单，也不能首次发料，重新评估签批恢复后才可以；已经发料的单按评估里写的安排处理。
    </p>
    <el-table :data="pg.paged.value" row-key="id" v-loading="loader.loading.value" empty-text="还没有登记过变化" scrollbar-tabindex="0">
      <el-table-column label="编号" min-width="140"><template #default="{ row }"><span class="mono">{{ row.changeNo }}</span><div class="muted small">{{ row.foundOn }} 发现</div></template></el-table-column>
      <el-table-column label="受托厂和变化" min-width="200"><template #default="{ row }">{{ row.factoryName }}<div class="muted small">{{ row.typeLabels }}</div></template></el-table-column>
      <el-table-column label="评估" min-width="150">
        <template #default="{ row }">
          <el-tag :type="TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag>
          <div v-if="row.capaNo" class="muted small">CAPA {{ row.capaNo }}（{{ row.capaStatusLabel }}）</div>
          <div v-if="row.status === 'STOPPED' && row.openOrders.length" class="small bad">还有 {{ row.openOrders.length }} 张没完成的委托单</div>
        </template>
      </el-table-column>
      <el-table-column label="" width="130">
        <template #default="{ row }">
          <el-button size="small" text @click="openDetail(row)">详情</el-button>
          <el-button v-if="isQso && row.status === 'PENDING'" size="small" text type="primary" @click="openAssess(row)">评估</el-button>
        </template>
      </el-table-column>
    </el-table>
    <ListPager v-model:page="pg.page.value" v-model:size="pg.size.value" :total="pg.total.value" />
    <ListCapHint :count="data?.changes.length || 0" />

    <el-dialog append-to-body v-model="ed.visible" title="登记受托厂条件变化" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="受托生产企业">
          <el-select id="oc-factory" v-model="ed.factoryId" placeholder="选择受托生产企业" filterable style="width:100%">
            <el-option v-for="p in rd.oems.value" :key="p.id" :value="p.id" :label="p.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="哪方面变了">
          <el-checkbox-group v-model="ed.types" aria-label="哪方面变了"><el-checkbox v-for="t in data?.types || []" :key="t.code" :value="t.code">{{ t.label }}</el-checkbox></el-checkbox-group>
        </el-form-item>
        <div class="form-row">
          <el-form-item label="怎么知道的">
            <el-select id="oc-source" v-model="ed.source" placeholder="请选择" style="width:100%"><el-option v-for="s in data?.sources || []" :key="s.code" :value="s.code" :label="s.label" /></el-select>
          </el-form-item>
          <el-form-item label="发现日期"><el-date-picker id="oc-date" v-model="ed.foundOn" value-format="YYYY-MM-DD" :disabled-date="(d) => d > endOfToday" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="变化情况"><el-input id="oc-desc" v-model="ed.description" type="textarea" :rows="4" maxlength="1000" placeholder="变了什么、从什么时候开始、影响哪些产品" /></el-form-item>
        <p class="muted small">保存后可以在详情里上传受托厂来函、检查照片等材料。</p>
      </el-form>
      <template #footer>
        <el-button @click="ed.visible = false">取消</el-button>
        <el-button type="primary" :loading="ed.saving" @click="saveCreate">登记变化</el-button>
      </template>
    </el-dialog>

    <el-dialog append-to-body v-model="as.visible" :title="`评估 ${as.row?.changeNo || ''}`" width="640px" :close-on-click-modal="false">
      <el-form v-if="as.row" label-position="top" @submit.prevent>
        <p class="small pre" style="margin-top:0"><b>{{ as.row.factoryName }}</b>，{{ as.row.typeLabels }}：{{ as.row.description }}</p>
        <p class="small">在做的委托单：{{ as.row.openOrders.length ? as.row.openOrders.join('、') : '没有' }}</p>
        <el-form-item label="评估结论">
          <el-radio-group v-model="as.result" aria-label="评估结论">
            <el-radio value="SATISFIED">仍满足委托需要</el-radio><el-radio value="CONDITIONAL">整改后满足</el-radio><el-radio value="STOPPED">停止委托</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="评估意见"><el-input id="oc-opinion" v-model="as.opinion" type="textarea" :rows="3" maxlength="1000" placeholder="核对了什么、依据是什么" /></el-form-item>
        <template v-if="as.result === 'CONDITIONAL'">
          <el-form-item label="整改措施（生成 CAPA）"><el-input id="oc-capa" v-model="as.capa" type="textarea" :rows="2" maxlength="900" /></el-form-item>
          <div class="form-row">
            <el-form-item label="整改负责人"><el-input id="oc-owner" v-model="as.owner" maxlength="64" /></el-form-item>
            <el-form-item label="整改期限"><el-date-picker id="oc-due" v-model="as.dueDate" value-format="YYYY-MM-DD" :disabled-date="(d) => d < startOfToday" style="width:100%" /></el-form-item>
          </div>
        </template>
        <template v-if="as.result === 'STOPPED'">
          <el-form-item label="在做的委托单怎么处理"><el-input id="oc-orders" v-model="as.ordersPlan" type="textarea" :rows="2" maxlength="1000" placeholder="逐张写明取消、转厂还是做完；没有写“无”" /></el-form-item>
          <el-form-item label="是否更换受托厂"><el-input id="oc-replace" v-model="as.replacement" maxlength="500" placeholder="换成哪家、什么时候；不需要的写明原因" /></el-form-item>
        </template>
        <el-form-item label="签批密码"><el-input id="oc-pwd" v-model="as.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="saveAssess" /></el-form-item>
        <p class="muted small">评估人不能是登记人。</p>
      </el-form>
      <template #footer>
        <el-button @click="as.visible = false">取消</el-button>
        <el-button :type="as.result === 'STOPPED' ? 'danger' : 'primary'" :loading="as.saving" @click="saveAssess">{{ as.result === 'STOPPED' ? '签批停止委托' : '签批评估' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog append-to-body v-model="dt.visible" :title="`受托厂条件变化 ${dt.row?.changeNo || ''}`" width="640px">
      <template v-if="dt.row">
        <p style="margin-top:0"><el-tag :type="TAG[dt.row.status]" size="small" disable-transitions>{{ dt.row.statusLabel }}</el-tag> {{ dt.row.factoryName }}，{{ dt.row.foundOn }} 发现（{{ dt.row.sourceLabel }}）</p>
        <p class="small pre"><b>{{ dt.row.typeLabels }}：</b>{{ dt.row.description }}</p>
        <p class="muted small">{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记</p>
        <template v-if="dt.row.assessedBy">
          <p class="small pre"><b>评估意见：</b>{{ dt.row.opinion }}</p>
          <p v-if="dt.row.capaNo" class="small"><router-link class="link" to="/qms?tab=capas">CAPA {{ dt.row.capaNo }}</router-link>（{{ dt.row.capaStatusLabel }}）</p>
          <p v-if="dt.row.ordersPlan" class="small pre"><b>在做的委托单：</b>{{ dt.row.ordersPlan }}</p>
          <p v-if="dt.row.replacement" class="small pre"><b>更换受托厂：</b>{{ dt.row.replacement }}</p>
          <p class="muted small">{{ dt.row.assessedBy }} {{ fmtTime(dt.row.assessedAt) }} 签批</p>
        </template>
        <p v-if="dt.row.resumedBy" class="small pre"><b>恢复委托：</b>{{ dt.row.resumeNote }}（{{ dt.row.resumedBy }} {{ fmtTime(dt.row.resumedAt) }} 签批）</p>
        <p v-if="dt.row.cancelledBy" class="small pre"><b>已撤回：</b>{{ dt.row.cancelReason }}（{{ dt.row.cancelledBy }} {{ fmtTime(dt.row.cancelledAt) }}）</p>
        <AttachmentList owner-type="OEM_CHANGE" :owner-id="dt.row.id" :can-upload="canRegister && dt.row.status !== 'CANCELLED'" title="来函和评估材料" empty-text="还没有上传（不是必须的）" />
        <el-form v-if="isQso && dt.row.status === 'STOPPED'" label-position="top" class="resume" @submit.prevent>
          <el-form-item label="重新评估的情况和依据"><el-input id="oc-resume" v-model="dt.note" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
          <el-form-item label="恢复委托的签批密码"><el-input id="oc-resume-pwd" v-model="dt.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="resume" /></el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button v-if="canCancel && dt.row?.status === 'PENDING'" type="danger" plain @click="withdraw">撤回登记</el-button>
        <el-button v-if="isQso && dt.row?.status === 'STOPPED'" type="primary" :loading="dt.saving" @click="resume">签批恢复委托</el-button>
        <el-button @click="dt.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtTime, startOfBusinessDay, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const TAG = { PENDING: 'warning', SATISFIED: 'success', CONDITIONAL: 'warning', STOPPED: 'danger', RESUMED: 'success', CANCELLED: 'info' }

const auth = useAuth()
const rd = useRefData()
const canRegister = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'PURCHASE', 'QA', 'QSO'))
const canCancel = computed(() => auth.hasAny('QA', 'QSO'))
const isQso = computed(() => auth.hasAny('QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const startOfToday = startOfBusinessDay()
const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/oem-changes') })
const load = () => loader.run()
const pg = usePaged(computed(() => data.value?.changes))
onMounted(load)
defineExpose({ load })

const ed = reactive({ visible: false, saving: false, factoryId: null, types: [], source: null, foundOn: '', description: '' })
async function openCreate() {
  await rd.ready()
  const oems = rd.oems.value
  Object.assign(ed, { visible: true, saving: false, factoryId: oems.length === 1 ? oems[0].id : null, types: [], source: null, foundOn: today(), description: '' })
}
async function saveCreate() {
  if (ed.saving) return
  if (!ed.factoryId || !ed.source || !ed.foundOn) return ElMessage.warning('请选择受托生产企业、怎么知道的和发现日期')
  if (!ed.types.length) return ElMessage.warning('请勾选哪方面变了')
  if (!ed.description.trim()) return ElMessage.warning('请写明变化情况')
  ed.saving = true
  try {
    const r = await http.post('/oem-changes', { factoryId: ed.factoryId, types: ed.types, source: ed.source, foundOn: ed.foundOn, description: ed.description })
    ElMessage.success(`${r.changeNo} 已登记，等质量安全负责人评估`)
    ed.visible = false
    load()
  } finally {
    ed.saving = false
  }
}

const as = reactive({ visible: false, saving: false, row: null, result: '', opinion: '', ordersPlan: '', replacement: '', capa: '', owner: '', dueDate: '', password: '' })
function openAssess(row) {
  Object.assign(as, { visible: true, saving: false, row, result: '', opinion: '', ordersPlan: '', replacement: '', capa: '', owner: '', dueDate: '', password: '' })
}
async function saveAssess() {
  if (as.saving) return
  if (!as.result) return ElMessage.warning('请选择评估结论')
  if (!as.opinion.trim()) return ElMessage.warning('请写明评估意见')
  if (as.result === 'CONDITIONAL' && (!as.capa.trim() || !as.owner.trim() || !as.dueDate)) return ElMessage.warning('请填写整改措施、负责人和期限')
  if (as.result === 'STOPPED' && (!as.ordersPlan.trim() || !as.replacement.trim())) return ElMessage.warning('请写明在做的委托单怎么处理和是否更换受托厂')
  if (!as.password) return ElMessage.warning('请输入签批密码')
  as.saving = true
  try {
    const r = await http.post(`/oem-changes/${as.row.id}/assess`, { result: as.result, opinion: as.opinion, password: as.password,
      ordersPlan: as.result === 'STOPPED' ? as.ordersPlan : null, replacement: as.result === 'STOPPED' ? as.replacement : null,
      capa: as.result === 'CONDITIONAL' ? { actionType: 'CORRECTIVE', description: as.capa, owner: as.owner, dueDate: as.dueDate } : null })
    ElMessage.success(`${r.changeNo} 已评估：${r.statusLabel}`)
    as.visible = false
    load()
  } finally {
    as.saving = false
  }
}

const dt = reactive({ visible: false, saving: false, row: null, note: '', password: '' })
function openDetail(row) {
  Object.assign(dt, { visible: true, saving: false, row, note: '', password: '' })
}
async function resume() {
  if (dt.saving) return
  if (!dt.note.trim() || !dt.password) return ElMessage.warning('请写明重新评估的情况，并输入签批密码')
  dt.saving = true
  try {
    dt.row = await http.post(`/oem-changes/${dt.row.id}/resume`, { note: dt.note, password: dt.password })
    ElMessage.success('已恢复委托')
    load()
  } finally {
    dt.saving = false
  }
}
async function withdraw() {
  const answer = await ElMessageBox.prompt(`撤回 ${dt.row.changeNo}，原内容保留。`, '撤回登记', {
    confirmButtonText: '撤回登记', cancelButtonText: '不了', inputPlaceholder: '撤回原因',
    inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写不超过 300 字的原因'
  }).catch(() => null)
  if (!answer) return
  dt.row = await http.post(`/oem-changes/${dt.row.id}/cancel`, { reason: answer.value })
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
.resume { margin-top: 12px; }
</style>
