<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="t.keyword.value" aria-label="搜索采购申请" placeholder="搜索申请单、物料、用途、申请人、采购单" clearable />
        <el-select v-model="stage" aria-label="按进度筛选采购申请" placeholder="全部进度" clearable>
          <el-option v-for="s in STAGES" :key="s.value" :value="s.value" :label="`${s.label}（${rows.filter(s.in).length}）`" />
        </el-select>
        <el-button v-if="canBuy" type="primary" :disabled="!picked.length" @click="openOrder(picked)">生成采购单{{ picked.length ? `（已选 ${picked.length} 张）` : '' }}</el-button>
        <el-button v-if="canBuy" :disabled="!picked.length" @click="openRfq(picked)">发起询价</el-button>
        <el-button v-if="canApply(auth)" :type="canBuy ? 'default' : 'primary'" @click="dialog.open()">提交采购申请</el-button>
      </div>
      <p class="muted small" style="margin:8px 0 0">要买什么料、哪天前要，在这里提。采购批准后转成采购单，下了多少、到了多少自动更新，全部到齐自动结束；采购单取消了会回到待下单。</p>
    </template>
    <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
    <el-table v-else :data="t.paged.value" row-key="id" v-loading="loading" empty-text="没有符合条件的采购申请" scrollbar-tabindex="0" @selection-change="(s) => (picked = s)">
      <el-table-column v-if="canBuy" type="selection" width="42" :selectable="orderable" />
      <el-table-column label="申请单 / 用途" min-width="180">
        <template #default="{ row }">
          <span class="mono">{{ row.requestNo }}</span><div class="muted small">{{ row.reason }}</div>
          <div v-if="row.rfqNos?.length" class="muted small">询价 <span class="mono">{{ row.rfqNos.join('、') }}</span></div>
          <div v-if="row.moNo" class="muted small">备料 <span class="mono">{{ row.moNo }}</span>（{{ row.moText }}）</div>
          <div v-if="row.moStopped && isOpen(row)" class="late small">关联的生产单已经结束，先确认还要不要买</div>
          <template v-if="narrow">
            <div class="small" :class="{ late: isLate(row) }">{{ row.neededBy }} 前要</div>
            <PurchaseRequestLines :row="row" />
            <StatusTag :status="row.stage" :label="row.statusLabel" />
            <div v-if="row.status === 'RETURNED'" class="late small">{{ row.decisionNote }}</div>
          </template>
        </template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="物料和进度" min-width="280"><template #default="{ row }"><PurchaseRequestLines :row="row" /></template></el-table-column>
      <el-table-column v-if="!narrow" label="哪天前要" width="115"><template #default="{ row }"><span class="mono" :class="{ late: isLate(row) }">{{ row.neededBy }}</span><div v-if="isLate(row)" class="late small">已经过了</div></template></el-table-column>
      <el-table-column v-if="!narrow" label="进度" min-width="150">
        <template #default="{ row }">
          <StatusTag :status="row.stage" :label="row.statusLabel" />
          <div class="muted small">{{ row.requestedBy }} {{ fmtTime(row.requestedAt) }} 申请</div>
          <div v-if="row.status === 'RETURNED'" class="late small">{{ row.decidedBy }} 退回：{{ row.decisionNote }}</div>
          <div v-else-if="row.decidedBy && row.status !== 'PENDING'" class="muted small">{{ row.decidedBy }} 批准<template v-if="row.decisionNote">：{{ row.decisionNote }}</template></div>
          <div v-if="row.closeReason" class="muted small">{{ row.closeReason }}（{{ row.closedBy }}）</div>
          <div v-if="row.doneAt" class="muted small">{{ fmtTime(row.doneAt) }} 到齐</div>
        </template>
      </el-table-column>
      <el-table-column label="" :width="narrow ? 92 : 200">
        <template #default="{ row }">
          <el-button v-if="canBuy && row.status === 'PENDING' && !own(row)" size="small" type="primary" @click="openAct('approve', row)">批准</el-button>
          <el-button v-if="canBuy && row.status === 'PENDING' && !own(row)" size="small" text @click="openAct('return', row)">退回</el-button>
          <el-button v-if="canBuy && row.status === 'APPROVED' && orderable(row)" size="small" type="primary" @click="openOrder([row])">下单</el-button>
          <el-button v-if="own(row) && ['PENDING', 'RETURNED'].includes(row.status)" size="small" @click="dialog.open({ row })">{{ row.status === 'RETURNED' ? '修改重提' : '修改' }}</el-button>
          <el-dropdown v-if="menu(row).length" trigger="click" @command="(c) => (c === 'link' ? openLink(row) : c === 'attach' ? openAttach(row) : openAct(c, row))">
            <el-button size="small" text :aria-label="`${row.requestNo} 更多操作`">更多</el-button>
            <template #dropdown>
              <el-dropdown-menu><el-dropdown-item v-for="m in menu(row)" :key="m.command" :command="m.command">{{ m.label }}</el-dropdown-item></el-dropdown-menu>
            </template>
          </el-dropdown>
        </template>
      </el-table-column>
    </el-table>
    <ListCapHint :count="rows.length" />
    <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />

    <PurchaseRequestDialog ref="dialog" :rd="rd" @saved="load" />

    <!-- 批准、退回、撤回、关闭 -->
    <el-dialog v-model="act.visible" :title="`${ACTS[act.kind]?.title || ''}：${act.row?.requestNo || ''}`" width="520px" :close-on-click-modal="false" append-to-body>
      <template v-if="act.row">
        <p style="margin-top:0">{{ act.row.requestedBy }} 申请，{{ act.row.neededBy }} 前要。{{ act.row.reason }}</p>
        <div v-for="l in act.row.lines" :key="l.id" class="item">
          {{ l.itemName }} <b class="mono">{{ fmtQty(act.kind === 'close' ? l.remaining : l.qty) }}</b> {{ l.unit }}<span v-if="act.kind === 'close'" class="muted small">　还没下单，关闭后不再买</span>
          <div v-if="act.kind === 'approve' && now[l.itemId]" class="muted small">{{ stockText(now[l.itemId], l.unit) }}（含这张）</div>
          <div v-if="act.kind === 'approve' && l.also.length" class="warn small">{{ l.also.join('、') }} 也在申请这种料，别重复买</div>
        </div>
        <el-form label-position="top" style="margin-top:12px" @submit.prevent>
          <el-form-item :label="act.kind === 'approve' ? '说明（选填）' : '原因'"><el-input id="pq-note" v-model="act.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="act.visible = false">取消</el-button>
        <el-button :type="act.kind === 'approve' ? 'primary' : 'warning'" :loading="act.saving" @click="submitAct">{{ ACTS[act.kind]?.button }}</el-button>
      </template>
    </el-dialog>

    <!-- 转采购单 -->
    <el-dialog v-model="od.visible" title="生成采购单" width="760px" :close-on-click-modal="false" append-to-body>
      <p class="muted small" style="margin-top:0">同一种料的申请合成一行，同一家供应商的合成一张采购单，单价按协议价带入。数量填 0 的这次不买，留着以后下。<template v-if="od.pending"> 还没批准的 {{ od.pending }} 张会一并批准。</template></p>
      <div v-for="g in od.groups" :key="g.itemId" class="group">
        <div><b>{{ g.itemName }}</b> <span class="muted small">{{ g.itemCode }} · 申请没下单的 {{ fmtQty(g.need) }} {{ g.unit }}，最早 {{ g.neededBy }} 要（{{ g.nos.join('、') }}）</span></div>
        <div v-if="now[g.itemId]" class="muted small">{{ stockText(now[g.itemId], g.unit) }}</div>
        <div class="buy">
          <el-select v-model="g.supplierId" :aria-label="`${g.itemName} 供应商`" placeholder="选择供应商" filterable @change="resize(g)">
            <el-option v-for="s in rd.suppliers.value" :key="s.id" :value="s.id" :label="s.name + (s.usable ? '' : s.qualified ? '（资质已过期）' : '（未进合格名录）')" :disabled="!s.usable" />
          </el-select>
          <el-input-number v-model="g.qty" :aria-label="`${g.itemName} 采购数量`" :min="0" :precision="g.itemType === 'PK' ? 0 : 4" :controls="false" style="width:100%" />
          <span class="muted small">{{ g.unit }}</span>
        </div>
        <p v-if="noteOf(g)" class="warn small note">{{ noteOf(g) }}</p>
        <p v-if="tooLate(g)" class="warn small note">采购周期 {{ terms.of(g.supplierId, g.itemId).leadDays }} 天，最快 {{ tooLate(g) }} 到货，晚于{{ target(g) === g.neededBy ? '需要日期' : '期望到货日' }} {{ target(g) }}</p>
      </div>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="期望到货日（留空时按采购周期算）">
          <el-date-picker id="pq-expected" v-model="od.expectedDate" type="date" value-format="YYYY-MM-DD" :disabled-date="(d) => d < startOfBusinessDay()" style="width:100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="od.visible = false">取消</el-button>
        <el-button type="primary" :loading="od.saving" :disabled="od.loading" @click="submitOrder">按供应商生成采购单</el-button>
      </template>
    </el-dialog>

    <!-- 关联已有采购单 -->
    <el-dialog v-model="lk.visible" :title="`关联采购单：${lk.row?.requestNo || ''}`" width="640px" :close-on-click-modal="false" append-to-body>
      <p class="muted small" style="margin-top:0">已经直接下了单，或者走询价定标生成了采购单的，在这里对上，不用再下一次。</p>
      <p v-if="!lk.loading && !lk.options.length" class="muted">没有能关联的采购单：近期没有这几种料的单子，或者数量已经给了别的申请。</p>
      <el-form v-else v-loading="lk.loading" label-position="top" @submit.prevent>
        <el-form-item label="采购单"><el-select id="pq-link" v-model="lk.poLineId" placeholder="选择采购单" style="width:100%" @change="onOption">
          <el-option v-for="o in lk.options" :key="o.poLineId" :value="o.poLineId" :label="`${o.poNo} · ${o.supplierName} · ${lineOf(o)?.itemName} 可用 ${fmtQty(o.left)} · ${o.statusLabel}`" />
        </el-select></el-form-item>
        <el-form-item label="关联数量"><el-input-number id="pq-link-qty" v-model="lk.qty" :min="0" :max="lk.max" :precision="4" :controls="false" style="width:100%" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="lk.visible = false">取消</el-button>
        <el-button type="primary" :loading="lk.saving" :disabled="lk.loading || !lk.options.length" @click="submitLink">关联采购单</el-button>
      </template>
    </el-dialog>

    <!-- 一键发起询价 -->
    <el-dialog v-model="rfq.visible" title="从采购申请发起询价" width="640px" :close-on-click-modal="false" append-to-body>
      <p class="muted small" style="margin-top:0">同一种料的未下单申请合并为一行，定标生成采购单后自动回填到采购申请进度。<template v-if="rfq.pending"> 还没批准的 {{ rfq.pending }} 张会一并批准。</template></p>
      <el-form label-position="top" @submit.prevent>
        <div class="rfq-grid">
          <el-form-item label="询价标题"><el-input id="pr-rfq-title" v-model="rfq.title" maxlength="120" /></el-form-item>
          <el-form-item label="报价截止日期"><el-date-picker id="pr-rfq-deadline" v-model="rfq.deadline" type="date" value-format="YYYY-MM-DD" :disabled-date="(d) => d < startOfBusinessDay()" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="邀请的供应商">
          <el-select id="pr-rfq-suppliers" v-model="rfq.supplierIds" multiple filterable placeholder="选择合格供应商" style="width:100%">
            <el-option v-for="s in rd.suppliers.value" :key="s.id" :value="s.id" :disabled="!s.usable" :label="s.name + (s.usable ? '' : '（不可下单）')" />
          </el-select>
        </el-form-item>
        <div v-for="g in rfq.groups" :key="g.itemId" class="group">
          <b>{{ g.itemName }}</b> <span class="muted small mono">{{ g.itemCode }} · {{ fmtQty(g.qty) }} {{ g.unit }}（{{ g.nos.join('、') }}）</span>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="rfq.visible = false">取消</el-button>
        <el-button type="primary" :loading="rfq.saving" @click="submitRfq">发起询价</el-button>
      </template>
    </el-dialog>

    <!-- 采购申请附件 -->
    <el-dialog v-model="att.visible" :title="`附件：${att.row?.requestNo || ''}`" width="580px" append-to-body>
      <AttachmentList v-if="att.row" owner-type="PURCHASE_REQUEST" :owner-id="att.row.id" :can-upload="canApply(auth)" title="采购申请附件（规格书、打样要求、COA 样本等）" empty-text="还没有上传附件" />
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import AttachmentList from './AttachmentList.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import PurchaseRequestDialog from './PurchaseRequestDialog.vue'
import PurchaseRequestLines from './PurchaseRequestLines.vue'
import StatusTag from './StatusTag.vue'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtQty, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { canApply, stockText, useMaterialsNow } from '../utils/purchaseRequest'
import { useSourceCheck } from '../utils/sources'
import { arrivalOf, lotNote, roundOrder, useSupplyTerms } from '../utils/supplyTerms'
import { textMatch, usePaged } from '../utils/table'

/** 采购申请：各部门提出要买什么，采购批准后转成采购单。 */
const props = defineProps({ rd: { type: Object, required: true }, narrow: Boolean })
const emit = defineEmits(['ordered'])
const auth = useAuth()
const canBuy = computed(() => auth.hasAny('ADMIN', 'PURCHASE'))
const STAGES = [
  { value: 'PENDING', label: '待批准', in: (r) => r.stage === 'PENDING' },
  { value: 'TO_ORDER', label: '待下单', in: (r) => r.stage === 'TO_ORDER' || r.stage === 'PART_ORDERED' },
  { value: 'ORDERED', label: '已下单待到货', in: (r) => r.stage === 'ORDERED' },
  { value: 'RETURNED', label: '已退回', in: (r) => r.stage === 'RETURNED' },
  { value: 'ENDED', label: '已结束', in: (r) => ['DONE', 'CLOSED', 'CANCELLED'].includes(r.stage) }
]
const rows = ref([])
const loading = ref(false)
const error = ref('')
const stage = ref('')
const picked = ref([])
const dialog = ref(null)
const t = usePaged(rows, {
  match: textMatch('requestNo', 'reason', 'requestedBy', 'moNo', (r) => r.lines.map((l) => `${l.itemName} ${l.itemCode} ${l.orders.map((o) => o.poNo).join(' ')}`).join(' ')),
  extra: (r) => !stage.value || STAGES.find((s) => s.value === stage.value).in(r)
})
const own = (r) => r.requestedBy === auth.user?.username
const isOpen = (r) => r.status === 'PENDING' || r.status === 'APPROVED'
const left = (r) => r.lines.filter((l) => Number(l.remaining) > 0)
const isLate = (r) => isOpen(r) && r.stage !== 'ORDERED' && r.neededBy < today()
const orderable = (r) => (r.status === 'APPROVED' || (r.status === 'PENDING' && !own(r))) && left(r).length > 0
function menu(r) {
  const out = [{ command: 'attach', label: '附件' }]
  if (canBuy.value && orderable(r)) out.push({ command: 'link', label: '关联已有采购单' })
  if (canBuy.value && r.status === 'APPROVED' && left(r).length) out.push({ command: 'close', label: '关闭，剩下的不买' })
  if (own(r) && (isOpen(r) || r.status === 'RETURNED') && !r.lines.some((l) => Number(l.ordered) > 0)) out.push({ command: 'withdraw', label: '撤回申请' })
  return out
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await http.get('/purchase-requests', { silent: true })
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
onMounted(load)

const { now, load: loadNow } = useMaterialsNow()

// ---------- 批准、退回、撤回、关闭 ----------
const ACTS = {
  approve: { title: '批准采购申请', button: '批准申请', done: '已批准，可以下单了' },
  return: { title: '退回采购申请', button: '退回申请', done: '已退回给申请人' },
  withdraw: { title: '撤回采购申请', button: '撤回申请', done: '已撤回' },
  close: { title: '关闭采购申请', button: '关闭申请', done: '已关闭，没下单的不再采购' }
}
const act = reactive({ visible: false, saving: false, kind: '', row: null, note: '' })
function openAct(kind, row) {
  Object.assign(act, { visible: true, saving: false, kind, row, note: '' })
  if (kind === 'approve') loadNow(row.lines.map((l) => l.itemId))
}
async function submitAct() {
  const decide = act.kind === 'approve' || act.kind === 'return'
  if (act.kind !== 'approve' && !act.note.trim()) return ElMessage.warning('请填写原因')
  act.saving = true
  try {
    await http.post(`/purchase-requests/${act.row.id}/${decide ? 'decide' : act.kind}`, decide ? { approve: act.kind === 'approve', note: act.note } : { reason: act.note })
    ElMessage.success(ACTS[act.kind].done)
    act.visible = false
    load()
  } finally {
    act.saving = false
  }
}

// ---------- 转采购单 ----------
const od = reactive({ visible: false, saving: false, loading: false, pending: 0, expectedDate: null, groups: [] })
const terms = useSupplyTerms()
const sources = useSourceCheck()
const resize = (g) => { g.qty = roundOrder(g.need, terms.of(g.supplierId, g.itemId), g.itemType === 'PK' ? 1 : 0) }
function noteOf(g) {
  const s = sources.of(g.supplierId, g.itemId)
  return [lotNote(g.qty, terms.of(g.supplierId, g.itemId), g.unit), g.supplierId ? sources.note(g.supplierId, g.itemId) + (s?.blocked ? '，不能下单' : '') : ''].filter(Boolean).join('；')
}
// 和需要日期、期望到货日里早的那个比
const target = (g) => (od.expectedDate && od.expectedDate < g.neededBy ? od.expectedDate : g.neededBy)
const tooLate = (g) => {
  const arrival = g.qty > 0 && arrivalOf(terms.of(g.supplierId, g.itemId))
  return arrival > target(g) ? arrival : ''
}
const latestOrder = latestOnly()
async function openOrder(list) {
  const current = latestOrder()
  const groups = new Map()
  for (const r of list) {
    for (const l of left(r)) {
      const g = groups.get(l.itemId) || { itemId: l.itemId, itemCode: l.itemCode, itemName: l.itemName, itemType: l.itemType, unit: l.unit, ids: [], nos: [], need: 0, neededBy: r.neededBy, supplierId: null, qty: 0 }
      g.ids.push(l.id)
      g.nos.push(r.requestNo)
      g.need = Math.round((g.need + Number(l.remaining)) * 10000) / 10000
      if (r.neededBy < g.neededBy) g.neededBy = r.neededBy
      groups.set(l.itemId, g)
    }
  }
  const all = [...groups.values()]
  const first = all.map((g) => g.neededBy).sort()[0]
  Object.assign(od, { visible: true, saving: false, loading: true, pending: list.filter((r) => r.status === 'PENDING').length, expectedDate: first >= today() ? first : null, groups: all })
  const ids = all.map((g) => g.itemId)
  // 默认供应商、起订量带出来之前不能提交
  await Promise.all([props.rd.ready(), loadNow(ids), terms.load(ids)])
  if (!current()) return
  for (const g of od.groups) {
    g.supplierId = now.value[g.itemId]?.supplierId || null
    resize(g)
  }
  await sources.check(props.rd.suppliers.value.filter((s) => s.usable).map((s) => s.id), ids)
  if (current()) od.loading = false
}
async function submitOrder() {
  const lines = od.groups.filter((g) => g.qty > 0)
  if (!lines.length) return ElMessage.warning('采购数量都是 0')
  if (lines.some((g) => !g.supplierId)) return ElMessage.warning('请为每种要买的物料选择供应商')
  od.saving = true
  try {
    const pos = await http.post('/purchase-requests/order', { expectedDate: od.expectedDate, lines: lines.map((g) => ({ requestLineIds: g.ids, supplierId: g.supplierId, qty: g.qty })) })
    const waiting = pos.filter((p) => p.approvalStatus === 'PENDING').map((p) => p.poNo)
    ElMessage.success(`已生成采购单 ${pos.map((p) => p.poNo).join('、')}${waiting.length ? `。${waiting.join('、')} 要另一位同事审批` : ''}`)
    od.visible = false
    load()
    emit('ordered')
  } finally {
    od.saving = false
  }
}

// ---------- 关联已有采购单 ----------
const lk = reactive({ visible: false, loading: false, saving: false, row: null, options: [], poLineId: null, qty: undefined, max: undefined })
const lineOf = (o) => lk.row?.lines.find((l) => l.itemId === o.itemId)
const latestLink = latestOnly()
async function openLink(row) {
  const current = latestLink()
  Object.assign(lk, { visible: true, loading: true, saving: false, row, options: [], poLineId: null, qty: undefined, max: undefined })
  try {
    const list = await http.get(`/purchase-requests/${row.id}/link-options`)
    if (current()) lk.options = list
  } finally {
    if (current()) lk.loading = false
  }
}
function onOption() {
  const o = lk.options.find((x) => x.poLineId === lk.poLineId)
  lk.max = Math.min(Number(o.left), Number(lineOf(o).remaining))
  lk.qty = lk.max
}
async function submitLink() {
  const o = lk.options.find((x) => x.poLineId === lk.poLineId)
  if (!o || !(lk.qty > 0)) return ElMessage.warning('请选择采购单并填写数量')
  lk.saving = true
  try {
    await http.post(`/purchase-requests/${lk.row.id}/links`, { requestLineId: lineOf(o).id, poLineId: o.poLineId, qty: lk.qty })
    ElMessage.success(`已关联 ${o.poNo}`)
    lk.visible = false
    load()
    emit('ordered')
  } finally {
    lk.saving = false
  }
}

// ---------- 从申请一键发起询价 ----------
const rfq = reactive({ visible: false, saving: false, pending: 0, title: '', deadline: null, supplierIds: [], groups: [] })
async function openRfq(list) {
  await props.rd.ready()
  const groups = new Map()
  for (const r of list) {
    for (const l of left(r)) {
      const g = groups.get(l.itemId) || { itemId: l.itemId, itemCode: l.itemCode, itemName: l.itemName, unit: l.unit, ids: [], nos: [], qty: 0 }
      g.ids.push(l.id)
      if (!g.nos.includes(r.requestNo)) g.nos.push(r.requestNo)
      g.qty = Math.round((g.qty + Number(l.remaining)) * 10000) / 10000
      groups.set(l.itemId, g)
    }
  }
  const all = [...groups.values()]
  const nos = [...new Set(list.map((r) => r.requestNo))]
  Object.assign(rfq, {
    visible: true, saving: false, pending: list.filter((r) => r.status === 'PENDING').length,
    title: `采购申请询价（${nos.slice(0, 2).join('、')}${nos.length > 2 ? '等' : ''}）`,
    deadline: daysFromToday(7), supplierIds: [], groups: all
  })
}
async function submitRfq() {
  if (!rfq.title.trim() || !rfq.deadline) return ElMessage.warning('请填写询价标题和报价截止日期')
  if (!rfq.supplierIds.length) return ElMessage.warning('请选择邀请的供应商')
  rfq.saving = true
  try {
    const r = await http.post('/rfqs', {
      title: rfq.title, deadline: rfq.deadline, supplierIds: rfq.supplierIds,
      lines: rfq.groups.map((g) => ({ itemId: g.itemId, qty: g.qty, requestLineIds: g.ids }))
    })
    ElMessage.success(`已发起询价 ${r.rfqNo}，定标后采购单将自动回填申请进度`)
    rfq.visible = false
    load()
  } finally {
    rfq.saving = false
  }
}

// ---------- 采购申请附件 ----------
const att = reactive({ visible: false, row: null })
function openAttach(row) {
  Object.assign(att, { visible: true, row })
}
</script>

<style scoped>
.rfq-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 12px; }
.late { color: var(--el-color-danger); }
.warn { color: var(--el-color-warning); }
.item + .item { margin-top: 6px; }
.group { padding: 10px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.group:last-of-type { margin-bottom: 14px; }
.buy { display: grid; grid-template-columns: minmax(0, 1fr) 140px 40px; gap: 8px; align-items: center; margin-top: 8px; }
.note { margin: 4px 0 0; }
</style>
