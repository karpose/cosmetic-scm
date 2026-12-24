<template>
  <el-dialog v-model="f.visible" :title="`登记${isTest ? '检验报告' : '功效依据'}：${f.row?.fgName || ''}`" width="760px" :close-on-click-modal="false">
    <el-form v-loading="f.loading" label-position="top" @submit.prevent>
      <div class="form-grid">
        <el-form-item label="标题"><el-input id="ev-title" v-model="f.title" maxlength="120" /></el-form-item>
        <el-form-item label="对应配方版本">
          <el-select v-model="f.formulaVersionId" style="width:100%"><el-option v-for="v in versionOptions" :key="v.id" :value="v.id" :label="`V${v.versionNo} · ${v.statusLabel}`" /></el-select>
        </el-form-item>
        <el-form-item label="资料日期"><el-date-picker v-model="f.docDate" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="future" /></el-form-item>
        <el-form-item label="报告来源">
          <el-select v-model="f.shared" style="width:100%" @change="pickSource(null)">
            <el-option :value="false" label="本产品自己做的" />
            <el-option :value="true" label="共用配方体系近似产品的" :disabled="!sources.length" />
          </el-select>
        </el-form-item>
      </div>

      <template v-if="f.shared">
        <p class="muted small">依据 2026 年第 70 号公告{{ isTest ? '第四条，生产场地不同的要各自做微生物与理化检验' : '第七条，要做等效评价，并在功效依据摘要里说明共用情况' }}。代表产品的资料作废后，共用的也不再算。</p>
        <el-form-item label="代表产品的资料">
          <el-select v-model="f.sourceId" filterable style="width:100%" @change="pickSource"><el-option v-for="d in sources" :key="d.id" :value="d.id" :label="`${d.fgName} ${d.docNo} ${d.title}`" /></el-select>
        </el-form-item>
        <el-form-item v-if="f.sourceId" :label="isTest ? '共用哪几类检验' : '共用哪几项评价'">
          <el-select v-model="f.sharedPick" multiple style="width:100%"><el-option v-for="o in shareable" :key="o.value" :value="o.value" :label="o.label" /></el-select>
        </el-form-item>
        <el-form-item label="配方体系为什么近似，共用为什么科学合理"><el-input v-model="f.shareNote" type="textarea" :rows="3" maxlength="500" /></el-form-item>
      </template>

      <template v-else-if="isTest">
        <div v-if="anyTested" class="form-grid">
          <el-form-item label="受检样品的生产企业"><el-select v-model="f.factoryId" filterable style="width:100%"><el-option v-for="p in rd.factories.value" :key="p.id" :value="p.id" :label="p.name" /></el-select></el-form-item>
          <el-form-item label="受检样品批号"><el-input id="ev-lot" v-model="f.sampleLot" maxlength="60" /></el-form-item>
        </div>
        <section v-for="t in f.tests" :key="t.category" class="block" :aria-label="t.label">
          <div class="line"><b>{{ t.label }}</b>
            <el-select v-model="t.outcome" :aria-label="`${t.label}的结果`" class="outcome"><el-option v-for="o in OUTCOMES" :key="o.value" :value="o.value" :label="o.label" /></el-select>
          </div>
          <template v-if="t.outcome === 'WAIVED'">
            <el-select v-model="t.waiverBasis" :aria-label="`${t.label}免于提交的依据`" placeholder="免于提交的依据"><el-option v-for="o in options.waivers" :key="o.value" :value="o.value" :label="o.label" /></el-select>
            <el-input v-model="t.content" maxlength="500" :aria-label="`${t.label}为什么符合条件`" placeholder="写明为什么符合这个条件" />
          </template>
          <div v-else-if="t.outcome !== 'NONE'" class="form-grid tight">
            <el-select v-model="t.labKind" :aria-label="`${t.label}由谁做的`" placeholder="由谁做的"><el-option v-for="o in options.labs" :key="o.value" :value="o.value" :label="o.label" /></el-select>
            <el-input v-model="t.labName" maxlength="100" :aria-label="`${t.label}的检验机构`" placeholder="检验机构名称" />
            <el-input v-model="t.reportNo" maxlength="60" :aria-label="`${t.label}的报告编号`" placeholder="报告编号" />
            <el-date-picker v-model="t.reportDate" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="future" :aria-label="`${t.label}的报告日期`" placeholder="报告日期" />
            <el-input v-model="t.content" class="wide" maxlength="500" :aria-label="`${t.label}的项目和说明`" placeholder="检验项目和说明（选填）" />
          </div>
        </section>
      </template>

      <template v-else>
        <el-form-item label="这份资料支持哪几项宣称">
          <el-select v-model="f.claims" multiple style="width:100%"><el-option v-for="c in declared" :key="c.claim" :value="c.claim" :label="c.label" /></el-select>
        </el-form-item>
        <section v-for="e in pickedEvals" :key="e.claim" class="block" :aria-label="e.label">
          <b>{{ e.label }}</b><div class="muted small">{{ e.requirement }}</div>
          <div class="form-grid tight">
            <el-select v-model="e.methods" multiple :aria-label="`${e.label}的评价方式`" placeholder="评价方式"><el-option v-for="o in options.methods" :key="o.value" :value="o.value" :label="o.label" /></el-select>
            <el-select v-model="e.methodSource" :aria-label="`${e.label}的方法来源`" placeholder="试验方法来源"><el-option v-for="o in options.sources" :key="o.value" :value="o.value" :label="o.label" /></el-select>
            <el-select v-model="e.labKind" :aria-label="`${e.label}由谁评价`" placeholder="由谁评价"><el-option v-for="o in options.labs" :key="o.value" :value="o.value" :label="o.label" /></el-select>
            <el-input v-model="e.labName" maxlength="100" :aria-label="`${e.label}的评价机构`" placeholder="评价机构名称" />
            <el-input v-model="e.reportNo" maxlength="60" :aria-label="`${e.label}的报告编号`" placeholder="报告编号（选填）" />
            <el-input v-model="e.result" class="wide" type="textarea" :rows="2" maxlength="500" :aria-label="`${e.label}的结果和结论`" placeholder="评价结果和结论" />
          </div>
        </section>
      </template>
      <el-form-item label="备注（选填）"><el-input v-model="f.note" maxlength="500" /></el-form-item>
      <p class="muted small">保存后上传报告文件，再由质量安全负责人签批。系统不核实机构资质，不合格的报告可以留档，但不能签批。</p>
    </el-form>
    <template #footer>
      <el-button @click="f.visible = false">取消</el-button>
      <el-button type="primary" :loading="f.saving" :disabled="f.loading" @click="save">保存资料</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useRefData } from '../utils/refdata'

// 登记检验报告或功效依据；报告文件保存后再上传
const props = defineProps({ docs: { type: Array, required: true }, versions: { type: Array, required: true } })
const emit = defineEmits(['saved'])

const OUTCOMES = [{ value: 'NONE', label: '这份资料里没有' }, { value: 'PASS', label: '合格' }, { value: 'FAIL', label: '不合格' }, { value: 'WAIVED', label: '免于提交' }]
const rd = useRefData()
const options = ref({ claims: [], categories: [], labs: [], waivers: [], methods: [], sources: [] })
const f = reactive({ visible: false, loading: false, saving: false, row: null, type: 'TEST_REPORT', title: '', docDate: null, note: '', formulaVersionId: null, shared: false, sourceId: null, sharedPick: [], shareNote: '', factoryId: null, sampleLot: '', tests: [], claims: [], evals: [] })
const isTest = computed(() => f.type === 'TEST_REPORT')
const startOfToday = startOfBusinessDay()
const future = (d) => d > startOfToday
const versionOptions = computed(() => props.versions.filter((v) => v.fgItemId === f.row?.fgItemId && ['DRAFT', 'PENDING', 'EFFECTIVE'].includes(v.status)))
const anyTested = computed(() => f.tests.some((t) => t.outcome === 'PASS' || t.outcome === 'FAIL'))
const declared = computed(() => (f.row?.claims || []).filter((c) => !c.exempt))
const pickedEvals = computed(() => f.evals.filter((e) => f.claims.includes(e.claim)))
const sources = computed(() => props.docs.filter((d) => d.docType === f.type && d.status === 'APPROVED' && !d.sharedFromId && d.fgItemId !== f.row?.fgItemId && (d.tests?.length || d.evals?.length)))
const source = computed(() => sources.value.find((d) => d.id === f.sourceId))
const shareable = computed(() => {
  if (!source.value) return []
  if (isTest.value) return source.value.tests.filter((t) => t.outcome === 'PASS').map((t) => ({ value: t.category, label: t.categoryLabel }))
  return source.value.evals.filter((e) => declared.value.some((c) => c.claim === e.claim)).map((e) => ({ value: e.claim, label: e.claimLabel }))
})
function pickSource(id) {
  f.sourceId = id
  f.sharedPick = shareable.value.map((o) => o.value)
}

const latest = latestOnly()
async function open(row, type) {
  Object.assign(f, {
    visible: true, loading: true, saving: false, row, type, title: `${row.fgName}${type === 'TEST_REPORT' ? '检验报告' : '功效依据'}`.slice(0, 120), docDate: today(), note: '',
    formulaVersionId: row.versionId, shared: false, sourceId: null, sharedPick: [], shareNote: '', factoryId: null, sampleLot: '', tests: [], claims: [], evals: []
  })
  const isLatest = latest()
  try {
    const [o] = await Promise.all([options.value.categories.length ? options.value : http.get('/compliance/evidence/options'), rd.ready()])
    if (!isLatest()) return
    options.value = o
    f.tests = o.categories.map((c) => ({ category: c.value, label: c.label, outcome: 'NONE', labKind: null, labName: '', reportNo: '', reportDate: null, waiverBasis: null, content: '' }))
    f.evals = declared.value.map((c) => ({ claim: c.claim, label: c.label, requirement: c.requirement, methods: [], methodSource: null, labKind: null, labName: '', reportNo: '', result: '' }))
    f.claims = f.evals.map((e) => e.claim)
  } finally {
    if (isLatest()) f.loading = false
  }
}
defineExpose({ open })

function evidence() {
  if (f.shared) {
    return { sharedFromId: f.sourceId, shareNote: f.shareNote, [isTest.value ? 'tests' : 'evals']: f.sharedPick.map((v) => (isTest.value ? { category: v } : { claim: v })) }
  }
  if (isTest.value) {
    const tests = f.tests.filter((t) => t.outcome !== 'NONE').map(({ label, ...t }) => t)
    return { factoryId: anyTested.value ? f.factoryId : null, sampleLot: anyTested.value ? f.sampleLot : null, tests }
  }
  return { evals: pickedEvals.value.map(({ label, requirement, ...e }) => e) }
}
async function save() {
  if (!f.title.trim() || !f.docDate || !f.formulaVersionId) return ElMessage.warning('请填写标题、配方版本和日期')
  if (f.shared && !f.sourceId) return ElMessage.warning('请选择代表产品的资料')
  const body = evidence()
  const lines = body.tests || body.evals
  if (!lines.length) return ElMessage.warning(isTest.value ? '请至少填一类检验' : '请至少选一项宣称')
  // 出具机构取各行填的，不用再填一遍
  const evaluator = f.shared ? source.value.evaluator : [...new Set(lines.map((l) => l.labName?.trim()).filter(Boolean))].join('、').slice(0, 100) || '本企业'
  f.saving = true
  try {
    const d = await http.post('/compliance/docs', { fgItemId: f.row.fgItemId, docType: f.type, formulaVersionId: f.formulaVersionId, title: f.title, evaluator, docDate: f.docDate, note: f.note, evidence: body })
    ElMessage.success(`资料 ${d.docNo} 已登记，请上传报告文件`)
    f.visible = false
    emit('saved', d)
  } finally {
    f.saving = false
  }
}
</script>

<style scoped>
.block { padding: 12px; margin-bottom: 12px; border-radius: 12px; border: 1px solid var(--lg-stroke); display: grid; gap: 8px; }
.line { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.outcome { width: 170px; }
.tight { gap: 8px; }
.wide { grid-column: 1 / -1; }
</style>
