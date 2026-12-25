<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <template v-else>
    <el-alert v-if="data?.gaps.length" type="warning" :closable="false" show-icon style="margin-bottom:12px" :title="`${data.gaps.length} 家合格供应商还缺合同`">
      <template #default>
        <div v-for="g in data.gaps.slice(0, 5)" :key="g.supplierId" class="small">{{ g.supplierName }}：{{ g.text }}</div>
        <div v-if="data.gaps.length > 5" class="small">等 {{ data.gaps.length }} 家</div>
      </template>
    </el-alert>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="head">
          <b>采购合同和质量协议</b>
          <div class="toolbar"><ExportButton report="supplier-contracts" /><el-button v-if="canEdit" type="primary" @click="openEdit()">登记合同</el-button></div>
        </div>
      </template>
      <p class="muted small intro">
        和物料供应商要签采购合同，写明物料验收标准和双方质量责任（GMP 第二十八条第一款）；质量条款也可以另签质量协议。扫描件由质量安全负责人对照签批后生效。
        {{ data?.requireForOrder ? '没有有效合同的供应商不能下单。' : '没有有效合同的供应商，下单时只提醒。' }}<router-link v-if="canSeeRules" class="link" to="/purchase-rules">采购规则</router-link>
      </p>
      <el-table :data="pg.paged.value" row-key="id" v-loading="loader.loading.value" empty-text="还没有登记合同" scrollbar-tabindex="0">
        <el-table-column label="供应商和合同" :min-width="narrow ? 130 : 190">
          <template #default="{ row }">{{ row.supplierName }}<div class="muted small">{{ row.kindLabel }}：{{ row.title }}</div><div class="muted small mono">{{ row.contractNo }}</div><div v-if="narrow" class="muted small">{{ termText(row) }}</div></template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="期限" min-width="150"><template #default="{ row }"><span class="mono small">{{ termText(row) }}</span></template></el-table-column>
        <el-table-column v-if="!narrow" label="写明的约定" min-width="150"><template #default="{ row }"><span class="small">{{ row.termLabels || '签批时确认' }}</span></template></el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }"><el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag><div v-if="row.status === 'DRAFT' && row.rejectNote" class="warn small">已退回</div></template>
        </el-table-column>
        <el-table-column label="" :width="narrow ? 90 : 130">
          <template #default="{ row }">
            <el-button size="small" text @click="openDetail(row)">详情</el-button>
            <el-button v-if="isQso && row.status === 'PENDING'" size="small" text type="primary" @click="openDetail(row)">签批</el-button>
          </template>
        </el-table-column>
      </el-table>
      <ListPager v-model:page="pg.page.value" v-model:size="pg.size.value" :total="pg.total.value" />
      <ListCapHint :count="data?.contracts.length || 0" />
    </el-card>
  </template>

  <el-dialog v-model="ed.visible" :title="ed.id ? `修改 ${ed.no}` : '登记合同'" width="640px" :close-on-click-modal="false">
    <el-form label-position="top" @submit.prevent>
      <el-form-item label="供应商">
        <el-select id="sc-supplier" v-model="ed.supplierId" placeholder="选择供应商" filterable style="width:100%"><el-option v-for="p in rd.suppliers.value" :key="p.id" :value="p.id" :label="p.name" /></el-select>
      </el-form-item>
      <el-form-item label="类别"><el-radio-group v-model="ed.kind" aria-label="类别"><el-radio v-for="k in data?.kinds || []" :key="k.code" :value="k.code">{{ k.label }}</el-radio></el-radio-group></el-form-item>
      <div class="form-row">
        <el-form-item label="合同名称"><el-input id="sc-title" v-model="ed.title" maxlength="100" /></el-form-item>
        <el-form-item label="合同编号（选填）"><el-input id="sc-ext" v-model="ed.extNo" maxlength="60" placeholder="双方签署文本上的编号" /></el-form-item>
      </div>
      <div class="form-row">
        <el-form-item label="签订日期"><el-date-picker id="sc-signed" v-model="ed.signedOn" value-format="YYYY-MM-DD" :disabled-date="(d) => d > endOfToday" style="width:100%" /></el-form-item>
        <el-form-item label="开始日期"><el-date-picker id="sc-from" v-model="ed.validFrom" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="结束日期（没约定的留空）"><el-date-picker id="sc-to" v-model="ed.validTo" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
      </div>
      <el-form-item label="覆盖哪些物料（选填）"><el-input id="sc-scope" v-model="ed.scopeText" type="textarea" :rows="2" maxlength="500" placeholder="如：全部原料；或逐个写物料名称。系统不核对" /></el-form-item>
      <p class="muted small">保存后在详情里上传双方签字盖章的扫描件，再提交签批。</p>
    </el-form>
    <template #footer>
      <el-button @click="ed.visible = false">取消</el-button>
      <el-button type="primary" :loading="ed.saving" @click="saveEdit">{{ ed.id ? '保存修改' : '保存草稿' }}</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="dt.visible" :title="`${dt.row?.kindLabel || ''} ${dt.row?.contractNo || ''}`" width="640px" @closed="load">
    <template v-if="dt.row">
      <p style="margin-top:0"><el-tag :type="TAG[dt.row.state]" size="small" disable-transitions>{{ dt.row.stateLabel }}</el-tag> {{ dt.row.supplierName }}，{{ dt.row.title }}<template v-if="dt.row.extNo">（{{ dt.row.extNo }}）</template></p>
      <p class="small"><b>期限：</b>{{ termText(dt.row) }}，{{ dt.row.signedOn }} 签订</p>
      <p v-if="dt.row.scopeText" class="small pre"><b>覆盖的物料：</b>{{ dt.row.scopeText }}</p>
      <p v-if="dt.row.termLabels" class="small"><b>签批时确认写明了：</b>{{ dt.row.termLabels }}</p>
      <el-alert v-if="dt.row.status === 'DRAFT' && dt.row.rejectNote" type="error" :closable="false" show-icon :title="`已退回：${dt.row.rejectNote}`" style="margin-bottom:8px" />
      <p class="muted small">{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记<template v-if="dt.row.submittedBy">；{{ dt.row.submittedBy }} {{ fmtTime(dt.row.submittedAt) }} 提交</template><template v-if="dt.row.approvedBy">；{{ dt.row.approvedBy }} {{ fmtTime(dt.row.approvedAt) }} 签批</template><template v-if="dt.row.endedBy">；{{ dt.row.endedBy }} {{ fmtTime(dt.row.endedAt) }} {{ dt.row.stateLabel }}（{{ dt.row.endReason }}）</template></p>
      <AttachmentList v-if="canSeeFile" owner-type="SUPPLIER_CONTRACT" :owner-id="dt.row.id" :can-upload="canEdit && ['DRAFT', 'PENDING', 'ACTIVE'].includes(dt.row.status)"
                      title="合同扫描件" notice="扫描件可能有价格，只有采购、财务、管理员和质量部门能看。" empty-text="还没有上传，提交签批前必须上传" />
      <p v-else class="muted small">合同扫描件只有采购、财务、管理员和质量部门能看。</p>
      <el-form v-if="signing" label-position="top" style="margin-top:12px" @submit.prevent>
        <el-form-item label="对照扫描件，勾选写明了的约定">
          <el-checkbox-group v-model="dt.terms" aria-label="写明了的约定"><el-checkbox v-for="t in data?.terms || []" :key="t.code" :value="t.code">{{ t.label }}</el-checkbox></el-checkbox-group>
        </el-form-item>
        <el-form-item label="签批密码"><el-input id="sc-pwd" v-model="dt.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="approve" /></el-form-item>
        <p class="muted small">签批人不能是登记人或提交人。两项都要有：这份没写的，要有另一份有效的合同或质量协议写明。</p>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="dt.visible = false">关闭</el-button>
      <template v-if="dt.row">
        <template v-if="canEdit && dt.row.status === 'DRAFT'">
          <el-button type="danger" plain @click="act('void', '作废', '作废后不能恢复，记录会保留。')">作废</el-button>
          <el-button @click="openEdit(dt.row)">修改</el-button>
          <el-button type="primary" :loading="dt.saving" @click="submit">提交签批</el-button>
        </template>
        <el-button v-if="canTerminate && dt.row.status === 'ACTIVE'" type="danger" plain @click="act('terminate', '终止合同', '之前下的采购单仍按这份合同算。')">终止合同</el-button>
        <template v-if="signing">
          <el-button type="danger" plain @click="act('reject', '退回', '退回后回到草稿，登记人改好后重新提交。')">退回</el-button>
          <el-button type="primary" :loading="dt.saving" @click="approve">签批生效</el-button>
        </template>
      </template>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtTime, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const TAG = { DRAFT: 'info', PENDING: 'warning', ACTIVE: 'success', FUTURE: 'primary', EXPIRING: 'warning', EXPIRED: 'danger', TERMINATED: 'info', VOID: 'info' }

const auth = useAuth()
const rd = useRefData()
const canEdit = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'QA', 'QSO'))
const canTerminate = computed(() => auth.hasAny('PURCHASE', 'QSO'))
const canSeeFile = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'FINANCE', 'QA', 'QSO'))
const canSeeRules = canSeeFile
const isQso = computed(() => auth.hasAny('QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }

const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/supplier-files/contracts') })
const load = () => loader.run()
const pg = usePaged(computed(() => data.value?.contracts))
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const termText = (r) => `${r.validFrom} 至 ${r.validTo || '没有约定结束日期'}`

const ed = reactive({ visible: false, saving: false, id: null, no: '', supplierId: null, kind: 'PURCHASE', title: '', extNo: '', signedOn: '', validFrom: '', validTo: '', scopeText: '' })
async function openEdit(row) {
  await rd.ready()
  Object.assign(ed, { visible: true, saving: false, id: row?.id ?? null, no: row?.contractNo || '', supplierId: row?.supplierId ?? null, kind: row?.kind || 'PURCHASE',
    title: row?.title || '', extNo: row?.extNo || '', signedOn: row?.signedOn || today(), validFrom: row?.validFrom || today(), validTo: row ? row.validTo || '' : daysFromToday(364), scopeText: row?.scopeText || '' })
}
async function saveEdit() {
  if (ed.saving) return
  if (!ed.supplierId || !ed.title.trim() || !ed.signedOn || !ed.validFrom) return ElMessage.warning('请选择供应商，填写合同名称、签订日期和开始日期')
  ed.saving = true
  try {
    const body = { supplierId: ed.supplierId, kind: ed.kind, title: ed.title, extNo: ed.extNo, signedOn: ed.signedOn, validFrom: ed.validFrom, validTo: ed.validTo || null, scopeText: ed.scopeText }
    const r = ed.id ? await http.put(`/supplier-files/contracts/${ed.id}`, body) : await http.post('/supplier-files/contracts', body)
    ElMessage.success(ed.id ? `${r.contractNo} 已修改` : `${r.contractNo} 已登记，请上传扫描件后提交签批`)
    ed.visible = false
    load()
    openDetail(r)
  } finally {
    ed.saving = false
  }
}

const dt = reactive({ visible: false, saving: false, row: null, terms: [], password: '' })
const signing = computed(() => isQso.value && dt.row?.status === 'PENDING')
function openDetail(row) {
  Object.assign(dt, { visible: true, saving: false, row, terms: [], password: '' })
}
async function submit() {
  if (dt.saving) return
  dt.saving = true
  try {
    dt.row = await http.post(`/supplier-files/contracts/${dt.row.id}/submit`)
    ElMessage.success('已提交，等质量安全负责人签批')
    dt.visible = false
  } finally {
    dt.saving = false
  }
}
async function approve() {
  if (dt.saving) return
  if (!dt.terms.length) return ElMessage.warning('请勾选写明了的约定；都没写明的请退回')
  if (!dt.password) return ElMessage.warning('请输入签批密码')
  dt.saving = true
  try {
    dt.row = await http.post(`/supplier-files/contracts/${dt.row.id}/approve`, { terms: dt.terms, password: dt.password })
    ElMessage.success(`${dt.row.contractNo} 已签批生效`)
    dt.visible = false
  } finally {
    dt.saving = false
  }
}
async function act(path, label, message) {
  const answer = await ElMessageBox.prompt(message, `${label} ${dt.row.contractNo}`, {
    confirmButtonText: label, cancelButtonText: '不了', inputPlaceholder: '原因', inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写不超过 300 字的原因'
  }).catch(() => null)
  if (!answer) return
  dt.row = await http.post(`/supplier-files/contracts/${dt.row.id}/${path}`, { note: answer.value })
  ElMessage.success({ void: '已作废', terminate: '合同已终止', reject: '已退回' }[path])
  dt.visible = false
}
</script>

<style scoped>
.link { color: var(--el-color-primary); }
.intro { margin: 12px 16px; line-height: 1.7; }
.head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 170px; }
.pre { white-space: pre-wrap; }
.warn { color: var(--el-color-warning); }
</style>
