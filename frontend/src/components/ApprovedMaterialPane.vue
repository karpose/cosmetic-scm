<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else-if="data" class="aml">
    <el-card shadow="never">
      <div class="toolbar head">
        <p class="status">名录内 {{ data.listed }} 条<template v-if="data.pending">，{{ data.pending }} 条待签批</template></p>
        <el-button v-if="canRegister" @click="importOpen = true">批量导入</el-button>
        <el-button v-if="canRegister" type="primary" @click="openCreate()">登记名录</el-button>
      </div>
      <p class="muted small">合格物料供应商名录：哪家供应商可以供哪种物料、由哪家企业生产、质量要求是什么。采购或质量部门登记，质量安全负责人签批。同一来源重新登记，签批后替换旧的一条。</p>
      <p class="small rule">{{ data.required ? '没列入名录的来源不能下单，也不能检验放行。' : '没列入名录的来源，下单、收货和检验放行时只提醒。' }}移出名录的来源一律不能下单。<router-link to="/purchase-rules">采购规则</router-link></p>
    </el-card>

    <el-card v-if="data.gaps.length" shadow="never" body-style="padding:0 0 8px">
      <h3 class="title">买过但没列入名录的（{{ data.gaps.length }}）</h3>
      <el-table :data="data.gaps.slice(0, gapLimit)" :row-key="(r) => `${r.supplierId}-${r.itemId}`" scrollbar-tabindex="0">
        <el-table-column label="供应商" min-width="150" prop="supplierName" />
        <el-table-column label="物料" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="最近下单" min-width="140"><template #default="{ row }"><span class="mono">{{ row.lastOrderDate }}</span><div v-if="row.openPos" class="muted small">{{ row.openPos }} 张没收齐</div></template></el-table-column>
        <el-table-column label="情况" width="130"><template #default="{ row }">{{ row.stateLabel }}</template></el-table-column>
        <el-table-column v-if="canRegister" label="" width="90"><template #default="{ row }"><el-button v-if="row.state !== 'PENDING'" size="small" text type="primary" :aria-label="`登记 ${row.supplierName} ${row.itemCode}`" @click="openCreate(row)">登记</el-button></template></el-table-column>
      </el-table>
      <el-button v-if="data.gaps.length > gapLimit" text type="primary" style="margin:6px 12px 0" @click="gapLimit = data.gaps.length">显示全部 {{ data.gaps.length }} 条</el-button>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="pt.keyword.value" placeholder="搜索供应商、物料、生产企业" aria-label="搜索名录" clearable />
          <el-select v-model="status" aria-label="按状态筛选" placeholder="全部状态" clearable>
            <el-option v-for="s in STATUS" :key="s.value" :value="s.value" :label="s.label" />
          </el-select>
          <el-button v-if="isQso && signable.length" type="primary" @click="openSign(signable)">批量签批（{{ signable.length }}）</el-button>
        </div>
      </template>
      <el-table :data="pt.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="没有符合条件的名录">
        <el-table-column label="供应商" min-width="150"><template #default="{ row }">{{ row.supplierName }}<div class="muted small mono">{{ row.supplierCode }}</div></template></el-table-column>
        <el-table-column label="物料" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="生产企业" min-width="140" prop="makerName" />
        <el-table-column label="质量要求" min-width="200"><template #default="{ row }"><span class="clamp">{{ row.qualityReq }}</span></template></el-table-column>
        <el-table-column label="状态" width="130">
          <template #default="{ row }"><el-tag :type="STATUS_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag><div v-if="row.status === 'APPROVED' && !row.usable" class="warn small">供应商不能下单</div></template>
        </el-table-column>
        <el-table-column label="" width="90"><template #default="{ row }"><el-button size="small" text type="primary" :aria-label="`${canSign(row) ? '签批' : '查看'} ${row.entryNo}`" @click="open(row)">{{ canSign(row) ? '签批' : '查看' }}</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
    </el-card>

    <!-- 登记 -->
    <el-dialog v-model="cr.visible" title="登记合格名录" width="640px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="供应商">
            <el-select id="aml-supplier" v-model="cr.supplierId" filterable placeholder="选择供应商" style="width:100%"><el-option v-for="p in rd.suppliers.value" :key="p.id" :value="p.id" :label="`${p.code} ${p.name}`" /></el-select>
          </el-form-item>
          <el-form-item label="物料">
            <el-select id="aml-item" v-model="cr.itemId" filterable placeholder="选择原料或包材" style="width:100%" @change="prefill"><el-option v-for="m in rd.materials.value" :key="m.id" :value="m.id" :disabled="m.banned" :label="`${m.code} ${m.name}${m.banned ? '（禁用原料）' : ''}`" /></el-select>
          </el-form-item>
          <el-form-item label="生产企业">
            <el-input id="aml-maker" v-model="cr.makerName" maxlength="100" list="aml-makers" placeholder="包装标签上的生产企业" />
            <el-button v-if="supplierName && cr.makerName !== supplierName" text size="small" type="primary" class="fill" @click="cr.makerName = supplierName">供应商自己生产</el-button>
          </el-form-item>
          <el-form-item label="生产企业地址（选填）"><el-input id="aml-address" v-model="cr.makerAddress" maxlength="200" /></el-form-item>
        </div>
        <el-form-item label="质量要求"><el-input id="aml-quality" v-model="cr.qualityReq" type="textarea" :rows="2" maxlength="500" placeholder="如：符合本公司质量标准某号，每批附检验报告" /></el-form-item>
        <el-form-item label="评价依据"><el-input id="aml-basis" v-model="cr.basis" type="textarea" :rows="2" maxlength="500" placeholder="如：现场审核合格，三批样品检验合格" /></el-form-item>
      </el-form>
      <datalist id="aml-makers"><option v-for="m in cr.makers" :key="m" :value="m" /></datalist>
      <p class="muted small">供应商的地址和联系方式取主数据里的。保存后内容不能改，录错的由质量安全负责人退回后重新登记。</p>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="create">保存名录</el-button>
      </template>
    </el-dialog>

    <!-- 批量签批 -->
    <el-dialog v-model="sg.visible" title="批量签批合格名录" width="760px" :close-on-click-modal="false">
      <p class="small" style="margin-top:0">共 {{ sg.rows.length }} 条，有一条不符合条件就都不生效。供应商要审核合格、资质没过期。</p>
      <el-table :data="sg.rows" size="small" max-height="340" scrollbar-tabindex="0">
        <el-table-column label="供应商" min-width="140"><template #default="{ row }">{{ row.supplierName }}<div v-if="!row.supplierUsable" class="warn small">还不能下单</div></template></el-table-column>
        <el-table-column label="物料" min-width="130"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="生产企业" min-width="130" prop="makerName" />
        <el-table-column label="质量要求 / 依据" min-width="220"><template #default="{ row }">{{ row.qualityReq }}<div class="muted small">{{ row.basis }}</div></template></el-table-column>
        <el-table-column label="" width="70"><template #default="{ row }"><el-button text size="small" :aria-label="`这次不签 ${row.entryNo}`" @click="sg.rows = sg.rows.filter((r) => r.id !== row.id)">去掉</el-button></template></el-table-column>
      </el-table>
      <el-form label-position="top" style="margin-top:12px" @submit.prevent>
        <el-form-item label="签批密码"><el-input id="aml-sign-password" v-model="sg.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="sign" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sg.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!sg.rows.length" @click="sign">签批 {{ sg.rows.length }} 条</el-button>
      </template>
    </el-dialog>

    <!-- 详情 -->
    <el-dialog v-model="dt.visible" :title="dt.row ? `合格名录：${dt.row.itemName}` : ''" width="640px" destroy-on-close>
      <div v-if="dt.row" class="detail">
        <p><el-tag :type="STATUS_TAG[dt.row.status]" size="small" disable-transitions>{{ dt.row.statusLabel }}</el-tag> <span class="mono">{{ dt.row.entryNo }}</span>，{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记<template v-if="dt.row.signedBy">，{{ dt.row.signedBy }} {{ fmtTime(dt.row.signedAt) }} 签批</template></p>
        <dl>
          <dt>供应商</dt><dd>{{ dt.row.supplierName }}<el-tag v-if="dt.row.supplierCritical" size="small" type="warning" disable-transitions style="margin-left:6px">关键供应商</el-tag><div class="muted small">{{ dt.row.supplierAddress || '主数据里没有地址' }}，{{ dt.row.supplierContact || '主数据里没有联系方式' }}</div></dd>
          <dt>最近审核</dt><dd>{{ dt.row.lastAuditDate ? `${dt.row.lastAuditDate} ${dt.row.lastAuditResult}` : '没有审核记录' }}<span v-if="!dt.row.supplierUsable" class="warn"> · 审核没通过或资质过期，不能下单</span></dd>
          <dt>物料</dt><dd>{{ dt.row.itemName }} <span class="muted small mono">{{ dt.row.itemCode }}</span></dd>
          <dt>生产企业</dt><dd>{{ dt.row.makerName }}<div v-if="dt.row.makerAddress" class="muted small">{{ dt.row.makerAddress }}</div><div v-if="dt.row.rawProfile === false" class="warn small">原料资料里还没有这家生产商签批过的资料</div></dd>
          <dt>质量要求</dt><dd class="text">{{ dt.row.qualityReq }}</dd>
          <dt>评价依据</dt><dd class="text">{{ dt.row.basis }}</dd>
        </dl>
        <p v-if="dt.row.rejectNote" class="text"><b>退回：</b>{{ dt.row.rejectNote }}</p>
        <p v-if="dt.row.retiredBy" class="text"><b>移出：</b>{{ dt.row.retiredBy }} {{ fmtTime(dt.row.retiredAt) }}，{{ dt.row.retireReason }}</p>
        <AttachmentList owner-type="APPROVED_MATERIAL" :owner-id="dt.row.id" :can-upload="canRegister && ['PENDING', 'APPROVED'].includes(dt.row.status)" title="证明材料（营业执照、授权书、样品检验报告等）" empty-text="还没有上传" />
        <template v-if="dt.row.status === 'PENDING' && isQso">
          <p v-if="mine(dt.row)" class="warn small">这一条是您登记的，要由另一位质量安全负责人签批。</p>
          <el-form v-else label-position="top" @submit.prevent>
            <el-form-item label="签批密码"><el-input id="aml-password" v-model="password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="approve" /></el-form-item>
          </el-form>
        </template>
      </div>
      <template #footer>
        <el-button @click="dt.visible = false">关闭</el-button>
        <template v-if="dt.row?.status === 'PENDING' && isQso">
          <el-button :disabled="saving" @click="reject">退回</el-button>
          <el-button v-if="!mine(dt.row)" type="primary" :loading="saving" @click="approve">签批</el-button>
        </template>
        <el-button v-if="dt.row?.status === 'APPROVED' && isQso" :disabled="saving" @click="rt.visible = true">移出名录</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="rt.visible" title="移出合格名录" width="460px" :close-on-click-modal="false" @closed="Object.assign(rt, { reason: '', password: '' })">
      <p class="small" style="margin-top:0">移出后，{{ dt.row?.supplierName }} 供应的这种物料（{{ dt.row?.makerName }} 生产）不能再下单。已经下的采购单不会自动取消，收货和放行时提醒。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="移出原因"><el-input id="aml-retire" v-model="rt.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="aml-retire-password" v-model="rt.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rt.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="retire">签批移出</el-button>
      </template>
    </el-dialog>

    <ImportDialog v-model="importOpen" kind="approvedMaterials" @done="load" />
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
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ImportDialog from './ImportDialog.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const STATUS = [{ value: 'APPROVED', label: '在名录内' }, { value: 'PENDING', label: '待签批' }, { value: 'REJECTED', label: '已退回' }, { value: 'RETIRED', label: '已移出' }]
const STATUS_TAG = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', RETIRED: 'info' }

const auth = useAuth()
const rd = useRefData()
const isQso = computed(() => auth.hasAny('QSO'))
const canRegister = computed(() => auth.hasAny('MASTER_DATA', 'PURCHASE', 'QA', 'QSO'))
const mine = (r) => r.createdBy === auth.user?.username
const canSign = (r) => r.status === 'PENDING' && isQso.value && !mine(r)

const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/approved-materials') })
const load = () => loader.run()
onMounted(load)

const gapLimit = ref(10)
const status = ref('')
const pt = usePaged(computed(() => data.value?.rows || []), {
  match: textMatch('supplierCode', 'supplierName', 'itemCode', 'itemName', 'makerName', 'entryNo'),
  extra: (r) => !status.value || r.status === status.value
})
const signable = computed(() => (data.value?.rows || []).filter(canSign))

const importOpen = ref(false)
const cr = reactive({ visible: false, saving: false, supplierId: null, itemId: null, makerName: '', makerAddress: '', qualityReq: '', basis: '', makers: [] })
const supplierName = computed(() => rd.suppliers.value.find((p) => p.id === cr.supplierId)?.name || '')
async function openCreate(row) {
  await rd.ready()
  Object.assign(cr, { visible: true, saving: false, supplierId: row?.supplierId ?? null, itemId: row?.itemId ?? null, makerName: '', makerAddress: '', qualityReq: '', basis: '', makers: [] })
  if (cr.itemId) prefill()
}
// 带出现行质量标准和原料资料里的生产商；已经填了的不覆盖
const latestPrefill = latestOnly()
let filled = ''
async function prefill() {
  const current = latestPrefill()
  const p = await http.get('/approved-materials/prefill', { params: { itemId: cr.itemId }, silent: true }).catch(() => ({ makers: [] }))
  if (!current()) return
  cr.makers = p.makers
  if (!cr.qualityReq || cr.qualityReq === filled) cr.qualityReq = filled = p.qualityReq || ''
  if (!cr.makerName && p.makers.length === 1) cr.makerName = p.makers[0]
}
async function create() {
  if (!cr.supplierId || !cr.itemId) return ElMessage.warning('请选择供应商和物料')
  if (!cr.makerName.trim()) return ElMessage.warning('请填写生产企业名称')
  if (!cr.qualityReq.trim() || !cr.basis.trim()) return ElMessage.warning('请填写质量要求和评价依据')
  cr.saving = true
  try {
    const { itemId, makerName, makerAddress, qualityReq, basis } = cr
    const e = await http.post(`/approved-materials/suppliers/${cr.supplierId}`, { itemId, makerName, makerAddress, qualityReq, basis })
    ElMessage.success(`名录 ${e.entryNo} 已登记，待质量安全负责人签批`)
    cr.visible = false
    load()
  } finally {
    cr.saving = false
  }
}

const saving = ref(false)
const sg = reactive({ visible: false, rows: [], password: '' })
function openSign(rows) {
  Object.assign(sg, { visible: true, rows: rows.slice(0, 500), password: '' })
}
async function approveRows(rows, pwd) {
  if (!pwd) {
    ElMessage.warning('请输入签批密码')
    return null
  }
  if (saving.value) return null
  saving.value = true
  try {
    const done = await http.post('/approved-materials/approve', { entries: rows.map((r) => ({ supplierId: r.supplierId, id: r.id })), password: pwd })
    ElMessage.success(`已签批 ${done.length} 条，列入合格名录`)
    load()
    return done
  } finally {
    saving.value = false
  }
}
async function sign() {
  if (await approveRows(sg.rows, sg.password)) sg.visible = false
}

const dt = reactive({ visible: false, row: null })
const password = ref('')
const rt = reactive({ visible: false, reason: '', password: '' })
function open(row) {
  Object.assign(dt, { visible: true, row })
  password.value = ''
}
async function approve() {
  const done = await approveRows([dt.row], password.value)
  if (done) dt.row = done[0]
  password.value = ''
}
async function reject() {
  let note
  try {
    note = (await ElMessageBox.prompt('写明退回原因，登记人改好后重新登记。', `退回 ${dt.row.entryNo}`, { confirmButtonText: '退回', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请写明原因' })).value
  } catch {
    return
  }
  saving.value = true
  try {
    dt.row = await http.post(`/approved-materials/suppliers/${dt.row.supplierId}/${dt.row.id}/reject`, { note })
    ElMessage.success('已退回')
    load()
  } finally {
    saving.value = false
  }
}
async function retire() {
  if (!rt.reason.trim() || !rt.password) return ElMessage.warning('请填写移出原因和签批密码')
  saving.value = true
  try {
    const { reason, password } = rt
    const r = await http.post(`/approved-materials/suppliers/${dt.row.supplierId}/${dt.row.id}/retire`, { reason, password })
    dt.row = r.entry
    rt.visible = false
    load()
    if (r.openPoNos.length) ElMessageBox.alert(`还有没收齐的采购单：${r.openPoNos.join('、')}。请和采购确认是否取消。`, '已移出名录', { confirmButtonText: '知道了' }).catch(() => {})
    else ElMessage.success('已移出名录')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.aml { display: grid; gap: 12px; }
.head { justify-content: space-between; }
.head .el-button + .el-button { margin-left: 0; }
.status { margin: 0; flex: 1 1 200px; font-weight: 600; }
.rule { margin: 6px 0 0; }
.rule a { color: var(--el-color-primary); margin-left: 6px; }
.title { margin: 0; padding: 12px 16px 4px; font-size: 15px; }
.clamp { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.fill { padding-left: 0; }
.detail dl { display: grid; grid-template-columns: 6em 1fr; gap: 6px 10px; margin: 8px 0; }
.detail dt { color: var(--el-text-color-secondary); }
.detail dd { margin: 0; overflow-wrap: anywhere; }
.text { white-space: pre-wrap; margin: 6px 0; overflow-wrap: anywhere; }
.warn { color: var(--el-color-warning); }
.detail .el-form { margin-top: 12px; }
@media (max-width: 768px) {
  .detail dl { grid-template-columns: 1fr; gap: 0; }
  .detail dd { margin-bottom: 6px; }
}
</style>
