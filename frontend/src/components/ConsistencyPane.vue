<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else-if="ledger" class="consistency">
    <el-card shadow="never">
      <div class="toolbar head">
        <p class="status" :class="{ bad: gaps.some((p) => p.state === 'FAILED') }">{{ gaps.length ? `${gaps.length} 个有在做生产单的组合要审核` : '在做的生产单都有有效的一致性审核' }}</p>
        <ExportButton report="consistency-reviews" label="导出审核记录" />
        <el-button v-if="canSubmit" type="primary" @click="openCreate()">一致性审核送审</el-button>
      </div>
      <p class="muted small">成品在一家生产方首次生产前，质量安全负责人对照注册备案资料审核配方、工艺和标签，之后每 {{ ledger.intervalMonths }} 个月回顾一次。审核后配方、注册备案或标签设计稿变了，要重新审核。</p>
    </el-card>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <el-table :data="pt.paged.value" :row-key="(r) => `${r.fgItemId}-${r.factoryId}`" scrollbar-tabindex="0" empty-text="还没有生产单或审核">
        <el-table-column label="产品和生产方" min-width="190"><template #default="{ row }">{{ row.fgName }}<div class="muted small">{{ row.fgCode }} · {{ row.factoryName }}</div></template></el-table-column>
        <el-table-column label="现状" min-width="190"><template #default="{ row }"><el-tag :type="STATE_TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag><div v-if="row.pendingNo" class="small">{{ row.pendingNo }} 待审核</div><div v-else-if="row.detail" class="muted small">{{ row.detail }}</div></template></el-table-column>
        <el-table-column label="上次审核" width="125"><template #default="{ row }"><span class="mono">{{ row.lastOn || '—' }}</span></template></el-table-column>
        <el-table-column label="回顾截止" width="125"><template #default="{ row }"><span class="mono">{{ row.dueOn || '—' }}</span></template></el-table-column>
        <el-table-column label="在做" width="80"><template #default="{ row }"><span class="mono">{{ row.openOrders }}</span> 单</template></el-table-column>
        <el-table-column v-if="canSubmit" label="" width="90"><template #default="{ row }"><el-button v-if="!row.pendingNo" size="small" text type="primary" :aria-label="`送审 ${row.fgCode} ${row.factoryName}`" @click="openCreate(row)">送审</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
    </el-card>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <h3 class="title">审核记录</h3>
      <el-table :data="rt.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有审核记录">
        <el-table-column label="产品和生产方" min-width="190"><template #default="{ row }">{{ row.fgName }}<div class="muted small">{{ row.fgCode }} · {{ row.factoryName }}</div></template></el-table-column>
        <el-table-column label="单号" min-width="150"><template #default="{ row }"><span class="mono">{{ row.reviewNo }}</span><div class="muted small">{{ row.kindLabel }}</div></template></el-table-column>
        <el-table-column label="结论" min-width="140"><template #default="{ row }"><el-tag :type="STATUS_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag><div v-if="row.reviewedAt" class="muted small">{{ row.reviewedBy }} {{ fmtTime(row.reviewedAt) }}</div></template></el-table-column>
        <el-table-column label="" width="90"><template #default="{ row }"><el-button size="small" text @click="open(row)">{{ row.status === 'PENDING' && isQso ? '审核' : '详情' }}</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="rt.page.value" v-model:size="rt.size.value" :total="rt.total.value" />
      <ListCapHint :count="ledger.reviews.length" :cap="300" />
    </el-card>

    <el-dialog v-model="cr.visible" title="一致性审核送审" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="成品">
          <el-select v-model="cr.fgItemId" filterable style="width:100%"><el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" /></el-select>
        </el-form-item>
        <el-form-item label="生产方">
          <el-select v-model="cr.factoryId" filterable style="width:100%"><el-option v-for="f in orderFactories" :key="f.id" :value="f.id" :label="f.name" /></el-select>
        </el-form-item>
        <el-form-item label="工艺依据"><el-input id="cs-basis" v-model="cr.processBasis" type="textarea" :rows="2" maxlength="500" placeholder="生产方的工艺规程名称、编号和版本" /></el-form-item>
        <el-form-item label="说明（选填）"><el-input id="cs-note" v-model="cr.note" type="textarea" :rows="2" maxlength="500" /></el-form-item>
      </el-form>
      <p class="muted small">送审时自动记下生效配方、最近一次完成的注册备案和已批准的标签设计稿。工艺规程等资料送审后在“详情”里上传。</p>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="create">送质量安全负责人审核</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="dt.row ? `一致性审核：${dt.row.fgName}` : ''" width="720px" destroy-on-close>
      <div v-if="dt.row" class="detail">
        <p><el-tag :type="STATUS_TAG[dt.row.status]" size="small" disable-transitions>{{ dt.row.statusLabel }}</el-tag> <span class="mono">{{ dt.row.reviewNo }}</span>，{{ dt.row.kindLabel }}，{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 送审</p>
        <dl>
          <dt>注册证 / 备案编号</dt><dd>{{ dt.row.filingNo || '—' }}</dd>
          <dt>配方</dt><dd>V{{ dt.row.formulaVersionNo }}</dd>
          <dt>标签设计稿</dt><dd>{{ dt.row.artworks || '没有批准过的设计稿' }}</dd>
          <dt>生产方</dt><dd>{{ [dt.row.factoryName, dt.row.factoryAddress, dt.row.factoryLicense].filter(Boolean).join('，') }}</dd>
          <dt>工艺依据</dt><dd class="text">{{ dt.row.processBasis }}</dd>
          <template v-if="dt.row.note"><dt>说明</dt><dd class="text">{{ dt.row.note }}</dd></template>
        </dl>
        <template v-if="dt.row.items.length">
          <h4>审核结果</h4>
          <ul><li v-for="i in dt.row.items" :key="i.item"><span :class="{ bad: !i.conform }">{{ i.itemLabel }}：{{ i.conform ? '一致' : '不一致' }}</span><template v-if="i.note">，{{ i.note }}</template></li></ul>
          <p v-if="dt.row.conclusion" class="text">{{ dt.row.conclusion }}</p>
          <p v-if="dt.row.measures" class="text"><b>风险控制措施：</b>{{ dt.row.measures }}</p>
          <p v-if="dt.row.deviationNo"><b>已生成重大偏差：</b><span class="mono">{{ dt.row.deviationNo }}</span></p>
          <p class="muted small">{{ dt.row.reviewedBy }} {{ fmtTime(dt.row.reviewedAt) }} 签批</p>
        </template>
        <p v-if="dt.row.withdrawnAt" class="text"><b>撤回：</b>{{ dt.row.withdrawnBy }} {{ fmtTime(dt.row.withdrawnAt) }}，{{ dt.row.withdrawReason }}</p>
        <AttachmentList owner-type="CONSISTENCY_REVIEW" :owner-id="dt.row.id" :can-upload="canSubmit && dt.row.status !== 'WITHDRAWN'" title="工艺规程等资料" empty-text="还没有上传" />

        <template v-if="dt.row.status === 'PENDING' && isQso && !mine">
          <el-divider />
          <h4>逐项审核</h4>
          <el-form label-position="top" @submit.prevent>
            <div v-for="i in form.items" :key="i.item" class="item">
              <div class="ihead">
                <span><b>{{ i.itemLabel }}</b> <span class="small">{{ i.point }}</span><span class="small block" :class="i.ok ? 'muted' : 'warn'">{{ i.detail }}</span></span>
                <el-radio-group v-model="i.conform" size="small" :aria-label="`${i.itemLabel}审核结果`"><el-radio-button :value="true">一致</el-radio-button><el-radio-button :value="false">不一致</el-radio-button></el-radio-group>
              </div>
              <el-input v-if="i.conform !== null" v-model="i.note" size="small" maxlength="300" :aria-label="`${i.itemLabel}说明`" :placeholder="i.conform ? '核对了什么（选填）' : '哪里不一致'" />
            </div>
            <el-form-item v-if="failing" label="已经采取的风险控制措施"><el-input id="cs-measures" v-model="form.measures" type="textarea" :rows="2" maxlength="1000" placeholder="比如暂停投产、隔离旧标签、通知受托厂" /></el-form-item>
            <el-form-item label="审核意见（选填）"><el-input id="cs-conclusion" v-model="form.conclusion" type="textarea" :rows="2" maxlength="500" /></el-form-item>
            <el-form-item label="签批密码"><el-input id="cs-pwd" v-model="form.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="review" /></el-form-item>
          </el-form>
          <p v-if="failing" class="small warn">签批后生成一份重大偏差；重新审核一致之前，这个成品在这家不能首次发料。</p>
          <el-button :type="failing ? 'danger' : 'primary'" :loading="saving" :disabled="!form.items.length" @click="review">{{ failing ? '签批不一致' : '签批审核一致' }}</el-button>
        </template>
        <p v-else-if="dt.row.status === 'PENDING'" class="muted small">{{ isQso ? '自己送审的，要由另一位质量安全负责人审核。' : '等质量安全负责人审核。' }}</p>
      </div>
      <template #footer>
        <el-button v-if="dt.row?.status === 'PENDING' && (mine || auth.hasAny('QA', 'QSO'))" :loading="saving" @click="withdraw">撤回送审</el-button>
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
import { fmtTime } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { useOwnProduction } from '../utils/own'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const STATE_TAG = { OK: 'success', DUE: 'warning', NONE: 'warning', CHANGED: 'warning', FAILED: 'danger' }
const STATUS_TAG = { PENDING: 'warning', PASSED: 'success', FAILED: 'danger', WITHDRAWN: 'info' }

const auth = useAuth()
const rd = useRefData()
const { load: loadOwn, orderFactories } = useOwnProduction(rd)
loadOwn()
const isQso = computed(() => auth.hasAny('QSO'))
const canSubmit = computed(() => auth.hasAny('MASTER_DATA', 'PRODUCTION', 'QA', 'QSO'))
const ledger = ref(null)
const loader = useLoader(async () => { ledger.value = await http.get('/plm/consistency-reviews') })
const load = () => loader.run()
const gaps = computed(() => ledger.value.pairs.filter((p) => p.openOrders > 0 && p.state !== 'OK'))
const pt = usePaged(computed(() => ledger.value?.pairs))
const rt = usePaged(computed(() => ledger.value?.reviews))
onMounted(() => { load(); rd.load() })

const cr = reactive({ visible: false, saving: false, fgItemId: null, factoryId: null, processBasis: '', note: '' })
async function openCreate(p) {
  // 下拉选项到了再打开，否则带入的成品和生产方会显示成 id
  await rd.ready()
  Object.assign(cr, { visible: true, saving: false, fgItemId: p?.fgItemId ?? null, factoryId: p?.factoryId ?? null, processBasis: '', note: '' })
}
async function create() {
  if (!cr.fgItemId || !cr.factoryId) return ElMessage.warning('请选择成品和生产方')
  if (!cr.processBasis.trim()) return ElMessage.warning('请写明对照的工艺规程名称、编号和版本')
  cr.saving = true
  try {
    const r = await http.post('/plm/consistency-reviews', { fgItemId: cr.fgItemId, factoryId: cr.factoryId, processBasis: cr.processBasis, note: cr.note })
    ElMessage.success('已送审')
    cr.visible = false
    load()
    open(r)
  } finally {
    cr.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
const saving = ref(false)
const form = reactive({ items: [], conclusion: '', measures: '', password: '' })
const mine = computed(() => dt.row?.createdBy === auth.user?.username)
const failing = computed(() => form.items.some((i) => i.conform === false))
const req = latestOnly()
async function open(r) {
  Object.assign(dt, { visible: true, row: r })
  Object.assign(form, { items: [], conclusion: '', measures: '', password: '' })
  const current = req()
  if (r.status !== 'PENDING' || !isQso.value) return
  const facts = await http.get(`/plm/consistency-reviews/${r.id}/facts`)
  if (current()) form.items = facts.map((f) => ({ ...f, conform: null, note: '' }))
}
async function act(path, body, message) {
  if (saving.value) return
  saving.value = true
  try {
    dt.row = await http.post(`/plm/consistency-reviews/${dt.row.id}/${path}`, body)
    ElMessage.success(message)
    load()
  } finally {
    saving.value = false
  }
}
function review() {
  if (!form.items.length) return
  const undone = form.items.filter((i) => i.conform === null)
  if (undone.length) return ElMessage.warning(`还没审核：${undone.map((i) => i.itemLabel).join('、')}`)
  const noNote = form.items.find((i) => !i.conform && !i.note.trim())
  if (noNote) return ElMessage.warning(`请写明${noNote.itemLabel}哪里不一致`)
  if (failing.value && !form.measures.trim()) return ElMessage.warning('请写明已经采取的风险控制措施')
  if (!form.password) return ElMessage.warning('请输入签批密码')
  return act('review', { items: form.items.map(({ item, conform, note }) => ({ item, conform, note })), conclusion: form.conclusion, measures: form.measures, password: form.password },
    failing.value ? '已签批不一致，生成了重大偏差' : '审核一致，已签批')
}
async function withdraw() {
  let reason
  try {
    reason = (await ElMessageBox.prompt('写明撤回原因。撤回后可以重新送审，记录会保留。', '撤回送审', { confirmButtonText: '撤回送审', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请填写原因' })).value
  } catch {
    return
  }
  await act('withdraw', { reason }, '已撤回')
}
</script>

<style scoped>
.consistency { display: grid; gap: 12px; }
.head { justify-content: space-between; }
.status { margin: 0; flex: 1 1 220px; font-weight: 600; }
.title { margin: 0; padding: 12px 16px 4px; font-size: 15px; }
.detail h4 { margin: 14px 0 4px; }
.detail dl { display: grid; grid-template-columns: 9em 1fr; gap: 4px 10px; margin: 8px 0; }
.detail dt { color: var(--el-text-color-secondary); }
.detail dd { margin: 0; overflow-wrap: anywhere; }
.detail ul { margin: 4px 0; padding-left: 18px; }
.text { white-space: pre-wrap; margin: 4px 0; }
.block { display: block; }
.item { padding: 8px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.item .el-input { margin-top: 6px; }
.ihead { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.ihead .el-radio-group { flex: none; }
.warn { color: var(--el-color-warning); }
.el-form-item { margin-top: 12px; }
@media (max-width: 768px) { .ihead { flex-wrap: wrap; } .detail dl { grid-template-columns: 1fr; gap: 0; } .detail dd { margin-bottom: 6px; } }
</style>
