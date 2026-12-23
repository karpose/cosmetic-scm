<template>
  <div class="evals">
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else-if="ledger">
      <el-card shadow="never">
        <div class="toolbar">
          <p class="status">{{ ledger.check.detail }}</p>
          <ExportButton v-if="canExport" report="qso-evaluations" label="导出考核评估" />
          <el-button v-if="isAdmin && !isCurrent && ledger.qsoName" type="primary" @click="open">登记考核评估</el-button>
        </div>
        <template v-if="ledger.qsoName">
          <p>今年已登记学习培训 <b>{{ Number(ledger.check.hours) }}</b> 学时，每年不少于 {{ ledger.requiredHours }} 学时。</p>
          <p :class="{ warn: ledger.check.lastYearShort }">{{ ledger.check.lastYearDetail }}</p>
        </template>
        <p class="muted small">企业要定期考核质量安全负责人的履职能力和履行职责情况，并为其学习培训提供条件（主体责任规定第二十一、二十二条）。学时从“人员健康和培训”的培训记录累计，人员档案要关联现任的系统账号。考核周期由质量部确认。</p>
      </el-card>
      <el-card shadow="never" body-style="padding:0 0 8px">
        <el-table :data="table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有考核评估">
          <el-table-column label="考核" min-width="150"><template #default="{ row }"><span class="mono">{{ row.evalNo }}</span><div class="muted small">{{ row.evaluatedOn }} · 考核人 {{ row.evaluator }}</div></template></el-table-column>
          <el-table-column label="质量安全负责人" min-width="110" prop="qsoName" />
          <el-table-column label="结论" min-width="110"><template #default="{ row }"><span v-if="row.voidedAt" class="muted">已作废</span><el-tag v-else :type="row.qualified ? 'success' : 'danger'" size="small" disable-transitions>{{ row.qualified ? '符合要求' : '不符合要求' }}</el-tag></template></el-table-column>
          <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text type="primary" @click="Object.assign(dt, { visible: true, row })">详情</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="table.page.value" v-model:size="table.size.value" :total="table.total.value" />
      </el-card>
    </template>

    <el-dialog v-model="fm.visible" title="登记考核评估" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p>考核对象：{{ ledger?.qsoName }}</p>
        <div class="form-row">
          <el-form-item label="考核日期"><el-date-picker id="qe-on" v-model="fm.evaluatedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
          <el-form-item label="考核人"><el-input id="qe-by" v-model="fm.evaluator" maxlength="60" placeholder="法定代表人或企业指定的人" /></el-form-item>
        </div>
        <el-form-item label="履职能力"><el-input id="qe-ability" v-model="fm.ability" type="textarea" :rows="3" maxlength="1000" placeholder="专业知识、法规知识、组织协调和风险判断能力" /></el-form-item>
        <el-form-item label="履行职责情况"><el-input id="qe-performance" v-model="fm.performance" type="textarea" :rows="3" maxlength="1000" placeholder="放行审核、受托生产监督、自查、书面报告等职责的完成情况" /></el-form-item>
        <el-form-item label="考核结论"><el-radio-group v-model="fm.qualified" aria-label="考核结论"><el-radio :value="true">符合要求</el-radio><el-radio :value="false">不符合要求</el-radio></el-radio-group></el-form-item>
        <el-form-item v-if="fm.qualified === false" label="法定代表人采取的措施"><el-input id="qe-measures" v-model="fm.measures" type="textarea" :rows="2" maxlength="500" placeholder="督促改进、更换质量安全负责人等" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="fm.visible = false">取消</el-button>
        <el-button type="primary" :loading="fm.saving" @click="save">保存考核评估</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="`考核评估 ${dt.row?.evalNo || ''}`" width="620px" destroy-on-close>
      <template v-if="dt.row">
        <p>{{ dt.row.qsoName }} · {{ dt.row.evaluatedOn }} · 考核人 {{ dt.row.evaluator }} · {{ dt.row.qualified ? '符合要求' : '不符合要求' }} · 考核时当年累计 {{ Number(dt.row.trainingHours) }} 学时</p>
        <h4>履职能力</h4><p class="pre">{{ dt.row.ability }}</p>
        <h4>履行职责情况</h4><p class="pre">{{ dt.row.performance }}</p>
        <template v-if="dt.row.measures"><h4>采取的措施</h4><p class="pre">{{ dt.row.measures }}</p></template>
        <p class="muted small">{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记</p>
        <p v-if="dt.row.voidedAt">{{ dt.row.voidedBy }} {{ fmtTime(dt.row.voidedAt) }} 作废：{{ dt.row.voidReason }}</p>
        <AttachmentList owner-type="QSO_EVALUATION" :owner-id="dt.row.id" :can-upload="isAdmin && !dt.row.voidedAt" title="签字的考核表" />
      </template>
      <template #footer>
        <el-button v-if="dt.row && isAdmin && !isCurrent && !dt.row.voidedAt" type="danger" plain @click="invalidate">作废</el-button>
        <el-button @click="dt.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtTime, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

defineProps({ isCurrent: { type: Boolean, default: false } })
const auth = useAuth()
const isAdmin = computed(() => auth.hasAny('ADMIN'))
const canExport = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const afterToday = (d) => d > endOfToday

const ledger = ref(null)
const loader = useLoader(async () => { ledger.value = await http.get('/qso/evaluations') })
const load = () => loader.run()
const table = usePaged(computed(() => ledger.value?.evaluations))
onMounted(load)

const fm = reactive({ visible: false, saving: false })
function open() {
  Object.assign(fm, { visible: true, saving: false, evaluatedOn: today(), evaluator: '', ability: '', performance: '', qualified: null, measures: '' })
}
async function save() {
  if (!fm.evaluatedOn || !fm.evaluator.trim() || !fm.ability.trim() || !fm.performance.trim()) return ElMessage.warning('请填写考核日期、考核人、履职能力和履行职责情况')
  if (fm.qualified === null) return ElMessage.warning('请选择考核结论')
  if (!fm.qualified && !fm.measures.trim()) return ElMessage.warning('请写明法定代表人采取的措施')
  if (fm.saving) return
  fm.saving = true
  try {
    const e = await http.post('/qso/evaluations', { evaluatedOn: fm.evaluatedOn, evaluator: fm.evaluator, ability: fm.ability, performance: fm.performance, qualified: fm.qualified, measures: fm.qualified ? null : fm.measures })
    ElMessage.success(`考核评估 ${e.evalNo} 已保存，请上传签字的考核表`)
    fm.visible = false
    await load()
    Object.assign(dt, { visible: true, row: e })
  } finally {
    fm.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
async function invalidate() {
  const r = await ElMessageBox.prompt(`作废考核评估 ${dt.row.evalNo}，录错的作废后重新登记。`, '作废记录', {
    confirmButtonText: '作废记录', cancelButtonText: '取消', inputPlaceholder: '作废原因', inputValidator: (v) => (!!v?.trim() && v.length <= 500) || '请填写不超过 500 字的原因'
  }).catch(() => null)
  if (!r) return
  await http.post(`/qso/evaluations/${dt.row.id}/void`, { reason: r.value })
  ElMessage.success('已作废')
  dt.visible = false
  await load()
}
</script>

<style scoped>
.evals { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.status { flex: 1 1 260px; margin: 0; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 180px; }
.warn { color: var(--el-color-danger); }
.pre { white-space: pre-wrap; overflow-wrap: anywhere; }
h4 { margin: 12px 0 4px; }
</style>
