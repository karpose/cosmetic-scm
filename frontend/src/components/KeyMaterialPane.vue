<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else-if="data" class="kmp">
    <el-card shadow="never">
      <div class="toolbar head">
        <p class="status">目录内 {{ data.listed }} 种<template v-if="data.pending">，{{ data.pending }} 条待签批</template></p>
        <el-button v-if="isQa" type="primary" @click="openCreate()">登记关键原料</el-button>
      </div>
      <p class="muted small">哪些原料是关键原料、每批留多少、留多久，由质量部门按制度确定并登记，质量安全负责人签批。签批以后收到的这种原料，每批都要留样。</p>
      <p class="small rule">{{ data.required ? '关键原料没有留样的不能检验放行。' : '关键原料没有留样的，检验放行时只提醒。' }}<router-link to="/purchase-rules" class="link">采购规则</router-link></p>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="pt.keyword.value" placeholder="搜索原料、编号" aria-label="搜索关键原料" clearable />
          <el-checkbox v-model="showOld">显示已退回和已移出的</el-checkbox>
          <el-button v-if="isQso && signable.length" type="primary" @click="openSign(signable)">批量签批（{{ signable.length }}）</el-button>
        </div>
      </template>
      <el-table :data="pt.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有登记关键原料">
        <el-table-column label="原料" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="认定理由" min-width="190" prop="reason" />
        <el-table-column v-if="!narrow" label="每批至少留样" width="150"><template #default="{ row }"><span class="mono">{{ fmtQty(row.minQty) }} {{ row.unit }}</span><div class="muted small">有效期满后再存 {{ row.keepMonths }} 个月</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="供应商" min-width="170">
          <template #default="{ row }">
            <div v-for="s in row.suppliers" :key="s.id" class="small">{{ s.name }}<span v-if="!s.critical" class="warn"> 没标关键原料供应商</span></div>
            <span v-if="!row.suppliers.length" class="muted small">合格名录里还没有</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100"><template #default="{ row }"><el-tag :type="STATUS_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag></template></el-table-column>
        <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text type="primary" :aria-label="`${canSign(row) ? '签批' : '查看'} ${row.entryNo}`" @click="show(row)">{{ canSign(row) ? '签批' : '查看' }}</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
    </el-card>

    <el-dialog v-model="cr.visible" :title="cr.replacing ? '重新登记关键原料' : '登记关键原料'" width="640px" append-to-body :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="原料">
          <el-select id="km-item" v-model="cr.itemId" filterable placeholder="选择原料" style="width:100%" :disabled="cr.replacing"><el-option v-for="m in raws" :key="m.id" :value="m.id" :label="`${m.code} ${m.name}`" /></el-select>
        </el-form-item>
        <el-form-item label="为什么列为关键原料"><el-input id="km-reason" v-model="cr.reason" type="textarea" :rows="2" maxlength="500" placeholder="如：主要功效原料；防腐剂；对产品安全影响大" /></el-form-item>
        <div class="form-grid">
          <el-form-item label="原料规格"><el-input id="km-spec" v-model="cr.spec" maxlength="200" placeholder="印在留样标签上，如：纯度不低于 99%" /></el-form-item>
          <el-form-item label="贮存条件"><el-input id="km-storage" v-model="cr.storageReq" maxlength="200" placeholder="印在留样标签上，如：密封避光，2–8℃" /></el-form-item>
          <el-form-item :label="`每批至少留样${unit ? `（${unit}）` : ''}`"><el-input-number id="km-qty" v-model="cr.minQty" :min="0" :precision="4" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="有效期满后再保存几个月"><el-input-number id="km-keep" v-model="cr.keepMonths" :min="0" :max="120" :precision="0" :controls="false" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="数量是怎么定的"><el-input id="km-basis" v-model="cr.qtyBasis" maxlength="300" placeholder="如：全项检验一次约用 50 g，留两次的量" /></el-form-item>
      </el-form>
      <p class="muted small">留样数量要满足原料质量检验的要求。法规没有规定原料留样保存多久，请按本公司的留样管理制度填。</p>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="create">保存登记</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="sg.visible" title="批量签批关键原料" width="720px" append-to-body :close-on-click-modal="false">
      <el-table :data="sg.rows" size="small" max-height="340" scrollbar-tabindex="0">
        <el-table-column label="原料" min-width="130"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="认定理由" min-width="180" prop="reason" />
        <el-table-column label="留样要求" min-width="180"><template #default="{ row }">{{ fmtQty(row.minQty) }} {{ row.unit }}，有效期满后 {{ row.keepMonths }} 个月<div class="muted small">{{ row.qtyBasis }}</div></template></el-table-column>
        <el-table-column label="" width="70"><template #default="{ row }"><el-button text size="small" :aria-label="`这次不签 ${row.entryNo}`" @click="sg.rows = sg.rows.filter((r) => r.id !== row.id)">去掉</el-button></template></el-table-column>
      </el-table>
      <el-form label-position="top" style="margin-top:12px" @submit.prevent>
        <el-form-item label="签批密码"><el-input id="km-sign-password" v-model="sg.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="sign" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sg.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!sg.rows.length" @click="sign">签批 {{ sg.rows.length }} 条</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dt.visible" :title="`关键原料：${dt.row?.itemName || ''}`" width="620px" append-to-body>
      <template v-if="dt.row">
        <el-descriptions :column="1" size="small" border>
          <el-descriptions-item label="编号"><span class="mono">{{ dt.row.entryNo }}</span> · {{ dt.row.statusLabel }}</el-descriptions-item>
          <el-descriptions-item label="认定理由">{{ dt.row.reason }}</el-descriptions-item>
          <el-descriptions-item label="规格">{{ dt.row.spec }}</el-descriptions-item>
          <el-descriptions-item label="贮存条件">{{ dt.row.storageReq }}</el-descriptions-item>
          <el-descriptions-item label="留样要求">每批至少 {{ fmtQty(dt.row.minQty) }} {{ dt.row.unit }}（{{ dt.row.qtyBasis }}），有效期满后再保存 {{ dt.row.keepMonths }} 个月</el-descriptions-item>
          <el-descriptions-item label="供应商">
            <div v-for="s in dt.row.suppliers" :key="s.id">{{ s.name }}（{{ s.makers.join('、') }} 生产），{{ s.lastAuditDate ? `最近审核 ${s.lastAuditDate} ${s.lastAuditResult}` : '没有审核记录' }}<span v-if="!s.critical" class="warn">，主数据里没标关键原料供应商</span></div>
            <span v-if="!dt.row.suppliers.length">合格名录里还没有</span>
          </el-descriptions-item>
          <el-descriptions-item label="登记">{{ dt.row.createdBy }}，{{ fmtTime(dt.row.createdAt) }}</el-descriptions-item>
          <el-descriptions-item v-if="dt.row.signedBy" label="签批">{{ dt.row.signedBy }}，{{ fmtTime(dt.row.signedAt) }}</el-descriptions-item>
          <el-descriptions-item v-if="dt.row.rejectNote" label="退回原因">{{ dt.row.rejectNote }}</el-descriptions-item>
          <el-descriptions-item v-if="dt.row.retiredBy" label="移出">{{ dt.row.retireReason }}（{{ dt.row.retiredBy }}，{{ fmtTime(dt.row.retiredAt) }}）</el-descriptions-item>
        </el-descriptions>
        <p v-if="dt.row.status === 'PENDING' && isQso && mine(dt.row)" class="warn small">这一条是您登记的，要由另一位质量安全负责人签批。</p>
        <el-form v-if="dt.action || canSign(dt.row)" label-position="top" style="margin-top:12px" @submit.prevent>
          <template v-if="dt.action">
            <p v-if="dt.action === 'retire'" class="small">移出以后收的批次不再要求留样，已经留的照旧保存到期。</p>
            <el-form-item :label="dt.action === 'retire' ? '移出原因' : '退回原因'"><el-input id="km-note" v-model="dt.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
          </template>
          <el-form-item v-if="dt.action !== 'reject'" label="签批密码"><el-input id="km-password" v-model="dt.password" type="password" show-password autocomplete="current-password" /></el-form-item>
        </el-form>
      </template>
      <template #footer>
        <template v-if="dt.action">
          <el-button @click="dt.action = ''">返回</el-button>
          <el-button type="primary" :loading="saving" @click="finish">{{ dt.action === 'retire' ? '签批移出' : '确认退回' }}</el-button>
        </template>
        <template v-else>
          <el-button @click="dt.visible = false">关闭</el-button>
          <el-button v-if="dt.row?.status === 'PENDING' && isQso" @click="start('reject')">退回</el-button>
          <el-button v-if="dt.row && canSign(dt.row)" type="primary" :loading="saving" @click="signOne">签批</el-button>
          <el-button v-if="dt.row?.status === 'APPROVED' && isQso" @click="start('retire')">移出目录</el-button>
          <el-button v-if="dt.row?.status === 'APPROVED' && isQa" @click="openCreate(dt.row)">重新登记</el-button>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

const STATUS_TAG = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', RETIRED: 'info' }
const auth = useAuth()
const rd = useRefData()
const isQa = computed(() => auth.hasAny('QA', 'QSO'))
const isQso = computed(() => auth.hasAny('QSO'))
const mine = (r) => r.createdBy === auth.user?.username
const canSign = (r) => r.status === 'PENDING' && isQso.value && !mine(r)
const narrow = window.matchMedia('(max-width: 768px)').matches
const raws = computed(() => rd.materials.value.filter((m) => m.itemType === 'RM'))

const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/key-materials') })
const load = () => loader.run()
onMounted(load)

const showOld = ref(false)
const pt = usePaged(computed(() => data.value?.rows || []), {
  match: textMatch('itemCode', 'itemName', 'entryNo'),
  extra: (r) => showOld.value || r.status === 'PENDING' || r.status === 'APPROVED'
})
const signable = computed(() => (data.value?.rows || []).filter(canSign))

const saving = ref(false)
async function run(fn) {
  if (saving.value) return
  saving.value = true
  try {
    await fn()
    load()
  } finally {
    saving.value = false
  }
}

const cr = reactive({ visible: false, replacing: false, itemId: null, reason: '', spec: '', storageReq: '', minQty: null, qtyBasis: '', keepMonths: null })
const unit = computed(() => raws.value.find((m) => m.id === cr.itemId)?.unit)
async function openCreate(row) {
  await rd.ready()
  const { itemId = null, reason = '', spec = '', storageReq = '', minQty = null, qtyBasis = '', keepMonths = null } = row || {}
  dt.visible = false
  Object.assign(cr, { visible: true, replacing: !!row, itemId, reason, spec, storageReq, minQty, qtyBasis, keepMonths })
}
function create() {
  if (!cr.itemId) return ElMessage.warning('请选择原料')
  if (!cr.reason.trim()) return ElMessage.warning('请写明为什么列为关键原料')
  if (!cr.spec.trim() || !cr.storageReq.trim()) return ElMessage.warning('请填写原料规格和贮存条件，留样标签上要印')
  if (!(cr.minQty > 0) || !cr.qtyBasis.trim()) return ElMessage.warning('请填写每批至少留多少，以及数量是怎么定的')
  if (cr.keepMonths == null) return ElMessage.warning('请填写有效期满后再保存几个月')
  return run(async () => {
    const { visible, replacing, itemId, ...body } = cr
    const e = await http.post(`/key-materials/items/${itemId}`, body)
    ElMessage.success(`${e.itemName} 已登记，待质量安全负责人签批`)
    cr.visible = false
  })
}

const sg = reactive({ visible: false, rows: [], password: '' })
function openSign(rows) {
  Object.assign(sg, { visible: true, rows, password: '' })
}
async function approve(rows, password) {
  const done = await http.post('/key-materials/approve', { entries: rows.map((r) => ({ itemId: r.itemId, id: r.id })), password })
  ElMessage.success(`已签批 ${done.length} 种，列入关键原料目录`)
}
function sign() {
  if (!sg.password) return ElMessage.warning('请输入签批密码')
  return run(async () => {
    await approve(sg.rows, sg.password)
    sg.visible = false
  })
}

const dt = reactive({ visible: false, row: null, action: '', note: '', password: '' })
function show(row) {
  Object.assign(dt, { visible: true, row, action: '', note: '', password: '' })
}
function start(action) {
  Object.assign(dt, { action, note: '', password: '' })
}
function signOne() {
  if (!dt.password) return ElMessage.warning('请输入签批密码')
  return run(async () => {
    await approve([dt.row], dt.password)
    dt.visible = false
  })
}
function finish() {
  if (!dt.note.trim()) return ElMessage.warning('请写明原因')
  if (dt.action === 'retire' && !dt.password) return ElMessage.warning('请输入签批密码')
  return run(async () => {
    const { action, note, password, row } = dt
    await http.post(`/key-materials/items/${row.itemId}/${row.id}/${action}`, action === 'retire' ? { reason: note, password } : { note })
    ElMessage.success(action === 'retire' ? '已移出关键原料目录' : '已退回')
    dt.visible = false
  })
}
</script>

<style scoped>
.kmp { display: grid; gap: 12px; }
.head { justify-content: space-between; }
.status { margin: 0; flex: 1 1 200px; font-weight: 600; }
.rule { margin: 6px 0 0; }
.link { color: var(--el-color-primary); margin-left: 6px; }
.warn { color: var(--el-color-warning); }
</style>
