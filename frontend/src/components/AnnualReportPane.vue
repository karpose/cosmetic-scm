<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else-if="ledger" class="annual">
    <el-card shadow="never">
      <div class="toolbar head">
        <p class="status" :class="{ bad: ledger.overdue && ledger.due.length }">{{ statusText }}</p>
        <ExportButton report="annual-reports" label="导出年度报告" />
        <el-button v-if="canFile" type="primary" @click="openCreate()">登记年度报告</el-button>
      </div>
      <p class="muted small">备案满没满一年由系统按备案日期判断，没有日期的看备案编号里的年份。提交备案满一年的普通化妆品，每年 1 月 1 日至 3 月 31 日在备案平台提交年度报告；提交前由质量安全负责人审核内容是否真实、准确。系统不对接备案平台，提交后在这里登记。</p>
      <div v-if="ledger.due.length" class="due">
        <span v-for="d in ledger.due" :key="d.fgItemId" class="small">{{ d.fgName }}<template v-if="canFile && !inProgress(d)">（<a href="#" @click.prevent="openCreate(d)">登记</a>）</template><template v-else-if="inProgress(d)">（{{ inProgress(d).statusLabel }}）</template></span>
      </div>
      <p v-if="ledger.unknown.length" class="small warn">{{ ledger.unknown.length }} 个成品的备案没有登记日期，从备案编号的年份也判断不了满没满一年，请到“备案登记”点“补登日期”：{{ ledger.unknown.slice(0, 5).map((d) => d.fgName).join('、') }}{{ ledger.unknown.length > 5 ? ' 等' : '' }}</p>
    </el-card>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <el-table :data="table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有年度报告">
        <el-table-column label="产品" min-width="170"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }} · {{ row.filingNo || '—' }}</div></template></el-table-column>
        <el-table-column label="年度" width="80"><template #default="{ row }"><span class="mono">{{ row.reportYear }}</span></template></el-table-column>
        <el-table-column label="状态" min-width="140"><template #default="{ row }"><el-tag :type="REVIEW_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag><div v-if="row.submittedDate" class="muted small mono">{{ row.submittedDate }}</div></template></el-table-column>
        <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text @click="dialog.open(row)">详情</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="table.page.value" v-model:size="table.size.value" :total="table.total.value" />
      <ListCapHint :count="ledger.reports.length" :cap="300" />
    </el-card>

    <el-dialog v-model="cr.visible" title="登记年度报告" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="成品">
          <el-select v-model="cr.fgItemId" filterable style="width:100%" @change="loadFact">
            <el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="提交年度"><el-input-number id="ar-year" v-model="cr.reportYear" :min="ledger.year - 5" :max="ledger.year + 1" :precision="0" style="width:100%" @change="loadFact" /></el-form-item>
        <el-form-item label="生产、进口情况"><el-input id="ar-production" v-model="cr.production" type="textarea" :rows="3" maxlength="1000" show-word-limit /><p v-if="cr.fact" class="muted small" style="margin:4px 0 0">系统参考：{{ cr.fact }}</p></el-form-item>
        <el-form-item label="符合法律法规、强制性国家标准、技术规范的情况"><el-input id="ar-compliance" v-model="cr.compliance" type="textarea" :rows="3" maxlength="1000" show-word-limit /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="create">送质量安全负责人审核</el-button>
      </template>
    </el-dialog>
    <FilingReviewDialog ref="dialog" annual @changed="load" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { REVIEW_TAG } from '../utils/filing'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import ExportButton from './ExportButton.vue'
import FilingReviewDialog from './FilingReviewDialog.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const auth = useAuth()
const rd = useRefData()
const canFile = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'QA', 'QSO'))
const dialog = ref(null)
const ledger = ref(null)
const loader = useLoader(async () => { ledger.value = await http.get('/plm/annual-reports') })
const load = () => loader.run()
const table = usePaged(computed(() => ledger.value?.reports))
onMounted(() => { load(); rd.load() })

const statusText = computed(() => {
  const { year, deadline, overdue, due } = ledger.value
  if (!due.length) return `${year} 年度没有待提交的年度报告`
  return `${year} 年度有 ${due.length} 个成品待提交，${overdue ? `已过截止日 ${deadline}` : `截止 ${deadline}`}`
})
const inProgress = (d) => ledger.value.reports.find((r) => r.fgItemId === d.fgItemId && r.reportYear === ledger.value.year && r.status !== 'VOID')

const cr = reactive({ visible: false, saving: false, fgItemId: null, reportYear: null, production: '', compliance: '', fact: '' })
const factReq = latestOnly()
function openCreate(d) {
  Object.assign(cr, { visible: true, saving: false, fgItemId: d?.fgItemId ?? null, reportYear: ledger.value.year, production: '', compliance: '', fact: '' })
  loadFact()
}
async function loadFact() {
  const current = factReq()
  cr.fact = ''
  if (!cr.fgItemId || !cr.reportYear) return
  const res = await http.get('/plm/annual-reports/production-fact', { params: { fgItemId: cr.fgItemId, reportYear: cr.reportYear } })
  if (current()) cr.fact = res.text
}
async function create() {
  if (!cr.fgItemId || !cr.reportYear) return ElMessage.warning('请选择成品和提交年度')
  if (!cr.production.trim() || !cr.compliance.trim()) return ElMessage.warning('请写明生产、进口情况和符合法规、标准的情况')
  cr.saving = true
  try {
    await http.post('/plm/annual-reports', { fgItemId: cr.fgItemId, reportYear: cr.reportYear, production: cr.production, compliance: cr.compliance })
    ElMessage.success('年度报告已送审')
    cr.visible = false
    load()
  } finally {
    cr.saving = false
  }
}
</script>

<style scoped>
.annual { display: grid; gap: 12px; }
.head { justify-content: space-between; }
.status { margin: 0; flex: 1 1 220px; font-weight: 600; }
.due { display: flex; flex-wrap: wrap; gap: 6px 14px; }
.warn { color: var(--el-color-warning); }
</style>
