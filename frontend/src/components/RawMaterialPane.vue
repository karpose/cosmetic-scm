<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else-if="data" class="raw">
    <el-card shadow="never">
      <div class="toolbar head">
        <p class="status">{{ data.missing ? `生效配方用到 ${data.used} 种原料，${data.missing} 种还没有签批过的资料` : `生效配方用到的 ${data.used} 种原料都有签批过的资料` }}</p>
        <ExportButton report="raw-materials" label="导出原料资料" />
        <el-button v-if="canRegister" @click="importOpen = true">批量导入</el-button>
        <el-button v-if="canRegister" type="primary" @click="openCreate()">登记原料资料</el-button>
      </div>
      <p class="muted small">注册备案时只填原料生产商名称，原料安全信息文件由企业存档备查。每种原料按生产商和质量规格各登记一份，附上文件，由质量安全负责人签批。复配原料要列出全部组分，签批后组分按含量折算，计入禁用、限用原料的配方校验。</p>
    </el-card>

    <el-card v-if="todo.length" shadow="never" body-style="padding:0 0 8px">
      <h3 class="title">要处理的资料（{{ todo.length }}）</h3>
      <el-table :data="todo" row-key="id" scrollbar-tabindex="0">
        <el-table-column label="原料" min-width="170"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="生产商" min-width="150"><template #default="{ row }">{{ row.makerName }}<div class="muted small">{{ row.grade }}</div></template></el-table-column>
        <el-table-column label="要做什么" min-width="210"><template #default="{ row }">{{ row.status === 'PENDING' ? '待质量安全负责人签批' : `维护备案信息：${row.filingProducts}` }}</template></el-table-column>
        <el-table-column label="" width="90"><template #default="{ row }"><el-button size="small" text type="primary" :aria-label="`${todoAction(row)} ${row.profileNo}`" @click="open(row)">{{ todoAction(row) }}</el-button></template></el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="pt.keyword.value" placeholder="搜索编码、名称、INCI、生产商" aria-label="搜索原料" clearable />
          <el-checkbox v-model="onlyMissing">只看配方在用、缺资料的</el-checkbox>
        </div>
      </template>
      <el-table :data="pt.paged.value" row-key="itemId" scrollbar-tabindex="0" :empty-text="onlyMissing ? '配方在用的原料都有资料' : '还没有原料'">
        <el-table-column label="原料" min-width="180"><template #default="{ row }">{{ row.name }}<div class="muted small"><span class="mono">{{ row.code }}</span> {{ row.inci }}</div></template></el-table-column>
        <el-table-column label="状态" width="110"><template #default="{ row }"><el-tag :type="STATE[row.state].tag" size="small" disable-transitions>{{ STATE[row.state].label }}</el-tag></template></el-table-column>
        <el-table-column label="资料" min-width="230">
          <template #default="{ row }">
            <div v-for="p in shown(row)" :key="p.id" class="profile">
              <a href="#" @click.prevent="open(p)">{{ p.makerName }}<template v-if="p.grade">，{{ p.grade }}</template></a>
              <span class="muted small"> {{ p.kindLabel }}<template v-if="p.components.length"> {{ p.components.length }} 个组分</template>，{{ p.statusLabel }}</span>
            </div>
            <span v-if="!row.profiles.length" class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="用到它的成品" min-width="150"><template #default="{ row }"><span class="mono small">{{ row.usedBy.slice(0, 5).join('、') || '—' }}</span><span v-if="row.usedBy.length > 5" class="muted small"> 等 {{ row.usedBy.length }} 个</span></template></el-table-column>
        <el-table-column v-if="canRegister" label="" width="90"><template #default="{ row }"><el-button size="small" text type="primary" :aria-label="`登记 ${row.code}`" @click="openCreate(row)">登记</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
    </el-card>

    <el-dialog v-model="cr.visible" title="登记原料资料" width="760px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="原料">
            <el-select v-model="cr.itemId" filterable placeholder="选择原料" style="width:100%"><el-option v-for="r in data.rows" :key="r.itemId" :value="r.itemId" :label="`${r.code} ${r.name}`" /></el-select>
          </el-form-item>
          <el-form-item label="原料类型">
            <el-select v-model="cr.kind" style="width:100%"><el-option v-for="k in KINDS" :key="k.value" :value="k.value" :label="k.label" /></el-select>
          </el-form-item>
          <el-form-item label="生产商"><el-input id="rm-maker" v-model="cr.makerName" maxlength="100" placeholder="实际生产这种原料的企业，不是经销商" /></el-form-item>
          <el-form-item label="商品名（选填）"><el-input id="rm-trade" v-model="cr.tradeName" maxlength="100" /></el-form-item>
          <el-form-item label="质量规格（选填）"><el-input id="rm-grade" v-model="cr.grade" maxlength="200" /></el-form-item>
          <el-form-item label="安全信息文件编号或版本（选填）"><el-input id="rm-ref" v-model="cr.fileRef" maxlength="100" /></el-form-item>
        </div>
        <template v-if="hasComponents">
          <h4>组分<span class="muted small">{{ cr.kind === 'COMPOUND' ? '（含溶剂、防腐剂等，含量合计 100%）' : '（选填；香精可以不列香料组分）' }}</span></h4>
          <p v-if="copied" class="muted small">已带入这种原料现有的组成，请按这家生产商的文件核对。</p>
          <div v-for="(c, i) in cr.components" :key="c.key" class="comp">
            <el-input v-model="c.cnName" maxlength="200" placeholder="中文名称" :aria-label="`第 ${i + 1} 个组分中文名称`" />
            <el-input v-model="c.inciName" maxlength="200" placeholder="INCI 名称" :aria-label="`第 ${i + 1} 个组分 INCI 名称`" />
            <el-input v-model="c.casNo" maxlength="40" placeholder="CAS 号（选填）" :aria-label="`第 ${i + 1} 个组分 CAS 号`" />
            <el-input-number v-model="c.pct" :min="0" :max="100" :precision="6" :controls="false" placeholder="含量 %" :aria-label="`第 ${i + 1} 个组分含量`" />
            <el-input-number v-model="c.maxPct" :min="0" :max="100" :precision="6" :controls="false" placeholder="上限 %（选填）" :aria-label="`第 ${i + 1} 个组分含量上限`" />
            <el-button text :aria-label="`删除第 ${i + 1} 个组分`" @click="cr.components.splice(i, 1)">删除</el-button>
          </div>
          <div class="toolbar">
            <el-button size="small" @click="cr.components.push(blank())">添加组分</el-button>
            <span class="small" :class="{ warn: cr.kind === 'COMPOUND' && !sumOk }">合计 <span class="mono">{{ sum }}%</span></span>
          </div>
          <p class="muted small">文件里含量是范围的，含量填典型值，上限填范围的最大值，限用校验按上限算。</p>
        </template>
        <el-form-item label="使用限制或建议添加量（选填）"><el-input id="rm-limits" v-model="cr.useLimits" type="textarea" :rows="2" maxlength="500" /></el-form-item>
        <el-form-item label="备注（选填）"><el-input id="rm-note" v-model="cr.note" type="textarea" :rows="2" maxlength="500" /></el-form-item>
      </el-form>
      <p class="muted small">保存后内容不能改，录错的由质量安全负责人退回后重新登记。</p>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="create">保存资料</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="dt.row ? `原料资料：${dt.row.itemName}` : ''" width="680px" destroy-on-close>
      <div v-if="dt.row" class="detail">
        <p><el-tag :type="STATUS_TAG[dt.row.status]" size="small" disable-transitions>{{ dt.row.statusLabel }}</el-tag> <span class="mono">{{ dt.row.profileNo }}</span>，{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记<template v-if="dt.row.signedBy">，{{ dt.row.signedBy }} {{ fmtTime(dt.row.signedAt) }} 签批</template></p>
        <dl>
          <dt>类型</dt><dd>{{ dt.row.kindLabel }}</dd>
          <dt>生产商</dt><dd>{{ dt.row.makerName }}</dd>
          <template v-for="[label, value] in extras" :key="label"><dt>{{ label }}</dt><dd class="text">{{ value }}</dd></template>
        </dl>
        <el-table v-if="dt.row.components.length" :data="dt.row.components" size="small" max-height="300" scrollbar-tabindex="0">
          <el-table-column label="组分" min-width="200"><template #default="{ row }">{{ row.cnName }}<div class="muted small">{{ row.inciName }} <span class="mono">{{ row.casNo }}</span></div></template></el-table-column>
          <el-table-column label="含量" width="150" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.pct, 6) }}%</span><div v-if="row.maxPct != null" class="muted small">上限 {{ fmtQty(row.maxPct, 6) }}%</div></template></el-table-column>
        </el-table>
        <p v-if="dt.row.rejectNote" class="text"><b>退回：</b>{{ dt.row.rejectNote }}</p>
        <p v-if="dt.row.retiredBy" class="text"><b>停用：</b>{{ dt.row.retiredBy }} {{ fmtTime(dt.row.retiredAt) }}，{{ dt.row.retireReason }}</p>
        <template v-if="dt.row.filingProducts">
          <p class="text"><b>生产商、规格或组成有变化，要维护备案信息或申请变更的成品：</b>{{ dt.row.filingProducts }}</p>
          <p v-if="dt.row.filingAt" class="text"><b>处理情况：</b>{{ dt.row.filingNote }}<span class="muted small">（{{ dt.row.filingBy }} {{ fmtTime(dt.row.filingAt) }}）</span></p>
        </template>
        <AttachmentList owner-type="RAW_MATERIAL" :owner-id="dt.row.id" :can-upload="canRegister && ['PENDING', 'APPROVED'].includes(dt.row.status)" title="原料安全信息文件" :empty-text="dt.row.kind === 'WATER' ? '生产用水可以不上传' : '还没有上传，上传后才能签批'" />

        <el-form v-if="dt.row.status === 'PENDING' && isQso" label-position="top" @submit.prevent>
          <p v-if="mine" class="warn small">这份资料是您登记的，要由另一位质量安全负责人签批。</p>
          <el-form-item v-else label="签批密码"><el-input id="rm-password" v-model="password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="approve" /></el-form-item>
        </el-form>
        <el-form v-if="dt.row.filingPending && canFile" label-position="top" @submit.prevent>
          <el-form-item label="怎么处理的"><el-input id="rm-filing" v-model="filingNote" type="textarea" :rows="2" maxlength="500" placeholder="如：某日已在备案平台更新维护；或判断不用变更的理由" /></el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="dt.visible = false">关闭</el-button>
        <template v-if="dt.row?.status === 'PENDING' && isQso">
          <el-button :disabled="saving" @click="reject">退回</el-button>
          <el-button v-if="!mine" type="primary" :loading="saving" @click="approve">签批</el-button>
        </template>
        <el-button v-if="dt.row?.status === 'APPROVED' && isQso" :disabled="saving" @click="rt.visible = true">停用</el-button>
        <el-button v-if="dt.row?.filingPending && canFile" type="primary" :loading="saving" @click="recordFiling">登记处理情况</el-button>
      </template>
    </el-dialog>

    <ImportDialog v-model="importOpen" kind="rawMaterials" @done="changed" />

    <el-dialog v-model="rt.visible" title="停用原料资料" width="440px" :close-on-click-modal="false" @closed="Object.assign(rt, { reason: '', password: '' })">
      <p class="small" style="margin-top:0">停用后，这份资料的组成不再计入配方校验，记录会保留。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="停用原因"><el-input id="rm-retire" v-model="rt.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="rm-retire-password" v-model="rt.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rt.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="retire">签批停用</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ImportDialog from './ImportDialog.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const STATE = { OK: { tag: 'success', label: '已签批' }, PENDING: { tag: 'warning', label: '待签批' }, MISSING: { tag: 'info', label: '未登记' } }
const STATUS_TAG = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', RETIRED: 'info' }
const KINDS = [
  { value: 'SINGLE', label: '单一成分' },
  { value: 'COMPOUND', label: '复配原料（两种以上成分）' },
  { value: 'FRAGRANCE', label: '香精' },
  { value: 'WATER', label: '生产用水' }
]

const emit = defineEmits(['changed'])
const auth = useAuth()
const isQso = computed(() => auth.hasAny('QSO'))
const canRegister = computed(() => auth.hasAny('MASTER_DATA', 'PURCHASE', 'QA', 'QSO'))
const canFile = computed(() => auth.hasAny('QA', 'QSO'))
const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/raw-materials') })
const load = () => loader.run()
defineExpose({ load })
onMounted(load)

const todo = computed(() => data.value.rows.flatMap((r) => r.profiles).filter((p) => p.status === 'PENDING' || p.filingPending))
const todoAction = (p) => (p.status === 'PENDING' ? (isQso.value ? '签批' : '查看') : canFile.value ? '处理' : '查看')
const importOpen = ref(false)
const onlyMissing = ref(false)
const rows = computed(() => (data.value?.rows || []).filter((r) => !onlyMissing.value || (r.usedBy.length && r.state !== 'OK')))
const pt = usePaged(rows, {
  match: (r, k) => [r.code, r.name, r.inci, ...r.profiles.map((p) => p.makerName)].some((v) => v?.toLowerCase().includes(k))
})
// 使用中和待签批的排前面，旧的最多列两份
function shown(row) {
  const live = row.profiles.filter((p) => ['PENDING', 'APPROVED'].includes(p.status))
  return [...live, ...row.profiles.filter((p) => !live.includes(p)).slice(0, 2)]
}

let key = 0
const blank = (c) => ({ key: ++key, cnName: c?.cnName || '', inciName: c?.inciName || '', casNo: c?.casNo || '', pct: c?.pct ?? undefined, maxPct: c?.maxPct ?? undefined })
const cr = reactive({ visible: false, saving: false, itemId: null, kind: 'SINGLE', makerName: '', tradeName: '', grade: '', fileRef: '', useLimits: '', note: '', components: [] })
const copied = ref(false)
const hasComponents = computed(() => ['COMPOUND', 'FRAGRANCE'].includes(cr.kind))
const sum = computed(() => Number(cr.components.reduce((s, c) => s + (c.pct || 0), 0).toFixed(6)))
const sumOk = computed(() => Math.abs(sum.value - 100) <= 0.1)
function openCreate(row) {
  // 换生产商或更新文件时，先带出现有的组成，省得重录
  const last = row?.profiles.find((p) => p.status === 'APPROVED')
  copied.value = !!last?.components.length
  Object.assign(cr, {
    visible: true, saving: false, itemId: row?.itemId ?? null, kind: last?.kind || 'SINGLE', makerName: '', tradeName: '', grade: '', fileRef: '', useLimits: '', note: '',
    components: last?.components.length ? last.components.map(blank) : [blank(), blank()]
  })
}
async function create() {
  if (!cr.itemId) return ElMessage.warning('请选择原料')
  if (!cr.makerName.trim()) return ElMessage.warning('请填写原料生产商名称')
  const components = hasComponents.value
    ? cr.components.filter((c) => c.cnName.trim() || c.inciName.trim() || c.casNo.trim() || c.pct || c.maxPct)
    : []
  const bad = components.findIndex((c) => !c.cnName.trim() || !c.inciName.trim() || !c.pct)
  if (bad >= 0) return ElMessage.warning(`第 ${cr.components.indexOf(components[bad]) + 1} 个组分要填中文名称、INCI 名称和含量`)
  if (cr.kind === 'COMPOUND' && components.length < 2) return ElMessage.warning('复配原料要列出全部组分和含量，至少 2 个')
  if (cr.kind === 'COMPOUND' && !sumOk.value) return ElMessage.warning(`组分含量合计是 ${sum.value}%，应为 100%`)
  cr.saving = true
  try {
    const p = await http.post(`/raw-materials/${cr.itemId}/profiles`, {
      kind: cr.kind, makerName: cr.makerName, tradeName: cr.tradeName, grade: cr.grade, fileRef: cr.fileRef, useLimits: cr.useLimits, note: cr.note,
      components: components.map(({ cnName, inciName, casNo, pct, maxPct }) => ({ cnName, inciName, casNo, pct, maxPct }))
    })
    ElMessage.success(`资料 ${p.profileNo} 已登记，请上传原料安全信息文件`)
    cr.visible = false
    changed()
    open(p)
  } finally {
    cr.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
const saving = ref(false)
const password = ref('')
const filingNote = ref('')
const rt = reactive({ visible: false, reason: '', password: '' })
const mine = computed(() => dt.row?.createdBy === auth.user?.username)
const extras = computed(() => [['商品名', dt.row.tradeName], ['质量规格', dt.row.grade], ['安全信息文件', dt.row.fileRef], ['使用限制', dt.row.useLimits], ['备注', dt.row.note]].filter(([, v]) => v))
function open(p) {
  Object.assign(dt, { visible: true, row: p })
  password.value = ''
  filingNote.value = ''
}
function changed() {
  load()
  emit('changed')
}
async function act(path, body, message) {
  if (saving.value) return false
  saving.value = true
  try {
    dt.row = await http.post(`/raw-materials/${dt.row.itemId}/profiles/${dt.row.id}/${path}`, body)
    ElMessage.success(message)
    changed()
    return true
  } finally {
    saving.value = false
  }
}
async function approve() {
  if (!password.value) return ElMessage.warning('请输入签批密码')
  await act('approve', { password: password.value }, '已签批')
  password.value = ''
}
async function reject() {
  let note
  try {
    note = (await ElMessageBox.prompt('写明退回原因，登记人改好后重新登记。', `退回 ${dt.row.profileNo}`, { confirmButtonText: '退回', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请写明原因' })).value
  } catch {
    return
  }
  await act('reject', { note }, '已退回')
}
async function retire() {
  if (!rt.reason.trim() || !rt.password) return ElMessage.warning('请填写停用原因和签批密码')
  if (await act('retire', { reason: rt.reason, password: rt.password }, '已停用')) rt.visible = false
}
async function recordFiling() {
  if (!filingNote.value.trim()) return ElMessage.warning('请写明怎么处理的')
  await act('filing', { note: filingNote.value }, '已登记处理情况')
}
</script>

<style scoped>
.raw { display: grid; gap: 12px; }
.head { justify-content: space-between; }
.status { margin: 0; flex: 1 1 260px; font-weight: 600; }
.title { margin: 0; padding: 12px 16px 4px; font-size: 15px; }
.profile { overflow-wrap: anywhere; }
.profile a { color: var(--el-color-primary); }
h4 { margin: 12px 0 6px; }
.comp { display: grid; grid-template-columns: 1.2fr 1.4fr 1fr 0.8fr 1fr auto; gap: 6px; margin-bottom: 8px; }
.comp .el-input-number { width: 100%; }
.detail dl { display: grid; grid-template-columns: 7em 1fr; gap: 4px 10px; margin: 8px 0; }
.detail dt { color: var(--el-text-color-secondary); }
.detail dd { margin: 0; overflow-wrap: anywhere; }
.text { white-space: pre-wrap; margin: 6px 0; overflow-wrap: anywhere; }
.warn { color: var(--el-color-warning); }
.detail .el-form { margin-top: 12px; }
@media (max-width: 768px) {
  .comp { grid-template-columns: 1fr 1fr; padding-bottom: 8px; border-bottom: 1px solid var(--el-border-color-lighter); }
  .detail dl { grid-template-columns: 1fr; gap: 0; }
  .detail dd { margin-bottom: 6px; }
}
</style>
