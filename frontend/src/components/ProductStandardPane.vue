<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <!-- 弹窗放在卡片外面：卡片有毛玻璃效果，放里面会被裁掉 -->
  <div v-else>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="toolbar">
          <el-input v-model="pt.keyword.value" placeholder="搜索产品、编号" aria-label="搜索产品" clearable style="width:220px" />
          <el-checkbox v-model="onlyOpen">只看要处理的</el-checkbox>
          <span class="grow" />
          <ExportButton v-if="canSee" report="product-standards" label="导出执行的标准" />
          <el-button v-if="canEdit && canSee" type="primary" @click="openCreate()">登记执行的标准</el-button>
        </div>
        <p class="muted small note">注册备案资料之一，写明全成分、工艺、感官和理化指标、使用方法、贮存条件和使用期限。标准编号就是注册证或备案编号。质量安全负责人签批后随注册备案提交，备案完成后成为现行版本；以后要改，登记新的一版，再办理变更。</p>
      </template>
      <el-table v-loading="loader.loading.value" :data="pt.paged.value" row-key="fgItemId" scrollbar-tabindex="0" :empty-text="onlyOpen ? '执行的标准都齐了' : '还没有带生效配方的产品'">
        <el-table-column label="产品" min-width="170"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }}<template v-if="row.filingNo"> · {{ row.filingNo }}</template></div></template></el-table-column>
        <el-table-column label="状态" width="110"><template #default="{ row }"><el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag></template></el-table-column>
        <el-table-column label="版本" min-width="150"><template #default="{ row }"><span class="small">{{ versionText(row) }}</span></template></el-table-column>
        <el-table-column label="要处理的" min-width="260"><template #default="{ row }"><div v-for="p in row.problems" :key="p" class="small warn">{{ p }}</div><span v-if="!row.problems.length" class="muted">—</span></template></el-table-column>
        <el-table-column v-if="canSee" label="" width="100"><template #default="{ row }">
          <el-button v-if="row.approvedVersion || row.pendingVersion" size="small" text type="primary" :aria-label="`查看 ${row.fgCode} 的标准`" @click="openDetail(row)">{{ row.pendingVersion && isQso ? '签批' : '查看' }}</el-button>
          <el-button v-else-if="canEdit" size="small" text type="primary" :aria-label="`登记 ${row.fgCode} 的标准`" @click="openCreate(row)">登记</el-button>
        </template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
    </el-card>

    <!-- 详情 -->
    <el-dialog v-model="d.visible" :title="`产品执行的标准：${d.row?.fgName || ''}`" width="780px">
      <div v-loading="d.loading">
        <div class="toolbar">
          <el-select v-model="d.id" aria-label="版本" style="width:240px"><el-option v-for="v in d.list" :key="v.id" :value="v.id" :label="`第 ${v.versionNo} 版（${v.current ? '现行' : v.statusLabel}）`" /></el-select>
          <el-button v-if="cur" @click="openPrint(cur.id)">打印这一版</el-button>
          <el-button v-if="canEdit && d.list.length && !d.list.some((v) => v.status === 'PENDING')" @click="openCreate(d.row)">登记新的一版</el-button>
        </div>
        <template v-if="cur">
          <p class="small muted">标准编号 {{ cur.standardNo || '（取得注册证或备案编号后就是它）' }}，配方 V{{ cur.formulaVersionNo }}；{{ cur.createdBy }} {{ fmtTime(cur.createdAt) }} 登记，{{ cur.changeNote }}<span v-if="cur.changeId"> · 工艺变更 #{{ cur.changeId }}</span><template v-if="cur.signedBy">；{{ cur.signedBy }} {{ fmtTime(cur.signedAt) }} 签批</template></p>
          <el-alert v-if="cur.rejectNote" type="warning" :closable="false" :title="`被退回：${cur.rejectNote}`" />
          <StandardSheet :s="cur" />
          <template v-if="cur.status === 'PENDING'">
            <el-divider />
            <p v-if="!isQso || mine" class="muted small">{{ mine ? '自己登记的，要由质量安全负责人签批，签批人不能是登记人。' : '等质量安全负责人签批。' }}</p>
            <el-form v-else label-position="top" @submit.prevent>
              <el-form-item label="退回原因（退回时填）"><el-input id="st-note" v-model="d.note" maxlength="300" /></el-form-item>
              <el-form-item label="签批密码（签批时填）"><el-input id="st-pwd" v-model="d.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="sign('approve')" /></el-form-item>
              <el-button type="primary" :loading="d.saving" @click="sign('approve')">签批这一版</el-button>
              <el-button :loading="d.saving" @click="sign('reject')">退回这一版</el-button>
            </el-form>
          </template>
        </template>
      </div>
      <template #footer><el-button @click="d.visible = false">关闭</el-button></template>
    </el-dialog>

    <!-- 登记 -->
    <el-dialog v-model="c.visible" title="登记产品执行的标准" width="860px" :close-on-click-modal="false">
      <el-form v-loading="c.loading" label-position="top" @submit.prevent>
        <div class="grid2">
          <el-form-item label="产品"><el-select v-model="c.fgItemId" filterable style="width:100%" @change="pick"><el-option v-for="r in rows" :key="r.fgItemId" :value="r.fgItemId" :label="`${r.fgCode} ${r.fgName}`" /></el-select></el-form-item>
          <el-form-item label="配方版本"><el-select v-model="c.formulaVersionId" style="width:100%" @change="fillIngredients"><el-option v-for="v in versionOptions" :key="v.id" :value="v.id" :label="`V${v.versionNo}（${v.statusLabel}）`" /></el-select></el-form-item>
        </div>
        <h4>全成分<span class="muted small">（照配方列出，逐个写使用目的）</span></h4>
        <div v-for="x in c.ingredients" :key="x.itemId" class="ing"><span class="small">{{ x.name }}</span><el-input v-model="x.purpose" maxlength="100" placeholder="使用目的，如保湿剂" :aria-label="`${x.name}的使用目的`" /></div>
        <p v-if="!c.ingredients.length" class="muted small">选好产品和配方版本后列出。</p>
        <el-form-item label="工艺变更单">
          <el-select v-model="c.changeId" clearable placeholder="选择实施中的工艺变更">
            <el-option v-for="o in processOptions" :key="o.id" :value="o.id" :label="o.changeNo+' · '+o.title" />
          </el-select>
        </el-form-item>
        <el-form-item label="生产工艺简述"><el-input id="sc-process" v-model="c.processSummary" type="textarea" :rows="3" maxlength="4000" /></el-form-item>
        <template v-for="[section, title] in SECTIONS" :key="section">
          <h4>{{ title }}<span class="muted small">{{ section === 'SENSORY' ? '（颜色、性状、气味等）' : '（有限量要求的填上下限；每项至少一种质量管理措施）' }}</span></h4>
          <div v-for="(l, i) in c.lines.filter((x) => x.section === section)" :key="l.key" class="line" :class="section">
            <el-input v-model="l.name" maxlength="60" placeholder="项目" :aria-label="`${title}第 ${i + 1} 项名称`" />
            <template v-if="section === 'MICRO_CHEM'">
              <el-input-number v-model="l.minValue" :controls="false" :precision="4" :formatter="plain" placeholder="下限" :aria-label="`${title}第 ${i + 1} 项下限`" />
              <el-input-number v-model="l.maxValue" :controls="false" :precision="4" :formatter="plain" placeholder="上限" :aria-label="`${title}第 ${i + 1} 项上限`" />
              <el-input v-model="l.unit" maxlength="20" placeholder="单位" :aria-label="`${title}第 ${i + 1} 项单位`" />
            </template>
            <el-input v-model="l.criteria" maxlength="200" :placeholder="section === 'SENSORY' ? '指标，如无色透明液体' : '文字要求（选填）'" :aria-label="`${title}第 ${i + 1} 项要求`" />
            <el-button text :aria-label="`删除${title}第 ${i + 1} 项`" @click="c.lines.splice(c.lines.indexOf(l), 1)">删除</el-button>
            <template v-if="section === 'MICRO_CHEM'">
              <el-select v-model="l.measures" multiple placeholder="质量管理措施" class="wide" :aria-label="`${title}第 ${i + 1} 项质量管理措施`"><el-option v-for="[v, t] in MEASURES" :key="v" :value="v" :label="t" /></el-select>
              <el-input v-model="l.remark" maxlength="500" placeholder="简要说明，如每批灌装前取样" class="wide" :aria-label="`${title}第 ${i + 1} 项简要说明`" />
            </template>
          </div>
          <el-button size="small" @click="c.lines.push(blank(section))">添加{{ section === 'SENSORY' ? '感官' : '理化' }}指标</el-button>
        </template>
        <el-form-item label="使用方法" class="gap"><el-input id="sc-usage" v-model="c.usageMethod" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
        <el-form-item label="安全警示用语（没有的留空）"><el-input id="sc-warn" v-model="c.warnings" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
        <el-form-item label="贮存条件"><el-input id="sc-storage" v-model="c.storageCondition" maxlength="500" /></el-form-item>
        <div class="grid2">
          <el-form-item label="使用期限（月）"><el-input-number id="sc-months" v-model="c.shelfMonths" :min="1" :max="120" :precision="0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="使用期限说明（选填）"><el-input id="sc-shelf" v-model="c.shelfNote" maxlength="200" placeholder="如开封后 6 个月内用完" /></el-form-item>
        </div>
        <el-form-item label="制定或修改的原因"><el-input id="sc-note" v-model="c.changeNote" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="c.visible = false">取消</el-button>
        <el-button type="primary" :loading="c.saving" :disabled="c.loading" @click="create">保存并送签批</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtTime } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import StandardSheet from './StandardSheet.vue'

const props = defineProps({ rd: { type: Object, required: true }, versions: { type: Array, default: () => [] } })

const TAG = { OK: 'success', CHECK: 'warning', PENDING: 'warning', MISSING: 'danger' }
const SECTIONS = [['SENSORY', '感官指标'], ['MICRO_CHEM', '微生物和理化指标']]
const MEASURES = [['BATCH_TEST', '产品逐批检验'], ['FULL_TEST', '全项检验'], ['MATERIAL', '原料相关指标控制'], ['PROCESS', '生产工艺流程管控'], ['OTHER', '其他']]

const auth = useAuth()
const isQso = computed(() => auth.hasAny('QSO'))
const canEdit = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'QA', 'QSO'))
const canSee = computed(() => auth.canSeeFormula())

const rows = ref([])
const onlyOpen = ref(false)
const shown = computed(() => (onlyOpen.value ? rows.value.filter((r) => r.state !== 'OK') : rows.value))
const pt = usePaged(shown, { match: textMatch('fgName', 'fgCode', 'filingNo') })
const loader = useLoader(async () => { rows.value = await http.get('/plm/standards') })
const load = () => loader.run()
onMounted(load)

const versionText = (r) => [r.filedVersion && `现行第 ${r.filedVersion} 版`, r.approvedVersion && r.approvedVersion !== r.filedVersion && `已签批第 ${r.approvedVersion} 版`,
  r.pendingVersion && `待签批第 ${r.pendingVersion} 版`].filter(Boolean).join('，') || '—'

// ---------- 详情和签批 ----------
const d = reactive({ visible: false, loading: false, saving: false, row: null, list: [], id: null, note: '', password: '' })
const cur = computed(() => d.list.find((v) => v.id === d.id))
const mine = computed(() => cur.value?.createdBy === auth.user?.username)
const detailReq = latestOnly()
async function openDetail(row) {
  Object.assign(d, { visible: true, loading: true, row, list: [], id: null, note: '', password: '' })
  const current = detailReq()
  try {
    const list = await http.get(`/plm/products/${row.fgItemId}/standards`)
    if (!current()) return
    d.list = list
    d.id = (list.find((v) => v.status === 'PENDING') || list.find((v) => v.current) || list[0])?.id ?? null
  } finally {
    if (current()) d.loading = false
  }
}
async function sign(action) {
  if (d.saving) return
  if (action === 'approve' && !d.password) return ElMessage.warning('请输入签批密码')
  if (action === 'reject' && !d.note.trim()) return ElMessage.warning('请写明退回原因')
  d.saving = true
  try {
    await http.post(`/plm/standards/${d.id}/${action}`, action === 'approve' ? { password: d.password } : { note: d.note })
    ElMessage.success(action === 'approve' ? '已签批，随注册备案提交后成为现行版本' : '已退回，请重新登记一版')
    d.visible = false
    load()
  } finally {
    d.saving = false
  }
}
const openPrint = (id) => window.open(`/standard-print?id=${id}`, '_blank')

// ---------- 登记 ----------
let key = 0
const blank = (section, l = {}) => ({ key: ++key, section, name: '', unit: '', criteria: '', remark: '', ...l, minValue: l.minValue ?? undefined, maxValue: l.maxValue ?? undefined, measures: l.measures || [] })
const c = reactive({ visible: false, loading: false, saving: false, fgItemId: null, formulaVersionId: null, ingredients: [], lines: [], processSummary: '', usageMethod: '', warnings: '', storageCondition: '', shelfMonths: null, shelfNote: '', changeNote: '' })
const plain = (v) => (v === '' || v == null ? '' : String(Number(v)))
let purposes = {}
const versionOptions = computed(() => props.versions.filter((v) => v.fgItemId === c.fgItemId && ['DRAFT', 'PENDING', 'EFFECTIVE'].includes(v.status)))
const lastReq = latestOnly()

const processOptions = ref([])
async function openCreate(row) {
  processOptions.value = await http.get('/plm/standards/process-options')
  d.visible = false
  Object.assign(c, { visible: true, fgItemId: row?.fgItemId ?? null })
  await pick()
}
// 有上一版的照着带出来改，没有的从空白开始
async function pick() {
  purposes = {}
  Object.assign(c, { changeId: null, loading: !!c.fgItemId, formulaVersionId: null, ingredients: [], processSummary: '', usageMethod: '', warnings: '', storageCondition: '', shelfMonths: null, shelfNote: '', changeNote: '',
    lines: [...['颜色', '性状', '气味'].map((name) => blank('SENSORY', { name })), blank('MICRO_CHEM')] })
  if (!c.fgItemId) return
  const current = lastReq()
  try {
    const [list] = await Promise.all([http.get(`/plm/products/${c.fgItemId}/standards`), props.rd.ready()])
    if (!current()) return
    const last = list[0]
    if (last) {
      purposes = Object.fromEntries(last.ingredients.map((x) => [x.itemId, x.purpose]))
      Object.assign(c, { processSummary: last.processSummary, usageMethod: last.usageMethod, warnings: last.warnings || '', storageCondition: last.storageCondition, shelfNote: last.shelfNote || '',
        lines: last.lines.map((l) => blank(l.section, { name: l.name, minValue: l.minValue, maxValue: l.maxValue, unit: l.unit || '', criteria: l.criteria || '', measures: l.measures, remark: l.remark || '' })) })
    }
    c.shelfMonths = props.rd.item(c.fgItemId)?.shelfMonths ?? null
    c.formulaVersionId = versionOptions.value.find((v) => v.status === 'EFFECTIVE')?.id ?? null
    fillIngredients()
  } finally {
    if (current()) c.loading = false
  }
}
function fillIngredients() {
  c.ingredients.forEach((x) => { purposes[x.itemId] = x.purpose })
  const v = versionOptions.value.find((x) => x.id === c.formulaVersionId)
  c.ingredients = (v?.lines || []).filter((l) => props.rd.item(l.itemId)?.itemType === 'RM').map((l) => ({ itemId: l.itemId, name: l.itemName, purpose: purposes[l.itemId] || '' }))
}
async function create() {
  if (!c.fgItemId || !c.formulaVersionId) return ElMessage.warning('请选择产品和配方版本')
  const blankPurpose = c.ingredients.find((x) => !x.purpose.trim())
  if (blankPurpose) return ElMessage.warning(`请填写${blankPurpose.name}的使用目的`)
  c.saving = true
  try {
    await http.post('/plm/standards' + (c.changeId ? '?changeId=' + c.changeId : ''), {
      fgItemId: c.fgItemId, formulaVersionId: c.formulaVersionId, processSummary: c.processSummary, usageMethod: c.usageMethod, warnings: c.warnings, storageCondition: c.storageCondition,
      shelfMonths: c.shelfMonths ?? null, shelfNote: c.shelfNote, changeNote: c.changeNote, ingredients: c.ingredients.map(({ itemId, purpose }) => ({ itemId, purpose })),
      lines: c.lines.filter((l) => l.name.trim() || l.criteria.trim()).map(({ key: _, ...l }) => ({ ...l, minValue: l.minValue ?? null, maxValue: l.maxValue ?? null }))
    })
    ElMessage.success('已保存，等待质量安全负责人签批')
    c.visible = false
    load()
  } finally {
    c.saving = false
  }
}
</script>

<style scoped>
.note { margin: 8px 0 0; }
.grow { flex: 1; }
.warn { color: var(--el-color-warning); }
h4 { margin: 16px 0 6px; }
.gap { margin-top: 16px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 0 14px; }
.ing { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 2fr); gap: 8px; align-items: center; margin-bottom: 6px; }
.line { display: grid; gap: 6px 8px; margin-bottom: 10px; }
.line.SENSORY { grid-template-columns: 160px minmax(0, 1fr) auto; }
.line.MICRO_CHEM { grid-template-columns: 160px 80px 80px 80px minmax(0, 1fr) auto; padding-bottom: 10px; border-bottom: 1px solid var(--el-border-color-lighter); }
.line .el-input-number { width: 100%; }
.line .wide:nth-of-type(n) { grid-column: 1 / 4; }
.line .wide:last-child { grid-column: 4 / -1; }
@media (max-width: 768px) {
  .grid2 { grid-template-columns: 1fr; }
  .line.SENSORY { grid-template-columns: 84px minmax(0, 1fr) auto; }
  .line.MICRO_CHEM { grid-template-columns: 1fr 1fr 1fr; }
  .line.MICRO_CHEM > :nth-child(5) { grid-column: 1 / 3; }
  .line.MICRO_CHEM > :first-child, .line .wide:nth-of-type(n), .line .wide:last-child { grid-column: 1 / -1; }
}
</style>
