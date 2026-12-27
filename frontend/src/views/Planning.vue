<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>补货建议</h2>
        <p>按近期出库算日均需求，用再订货点法给出成品建议生产 / 委托量；勾选后可按 BOM 展开算品牌供料的净采购量（扣在库、待检、在途和已计划未发料的占用）。登记了<router-link to="/purchase?tab=terms" class="link">周期和起订量</router-link>的按登记的算。生成的生产单、采购单都是草稿，走原有的全部校验。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'kitting'" report="planning-kitting" label="导出齐套预检" />
        <ExportButton v-else report="planning-fg" />
      </div>
    </div>

    <div v-if="rows.length" class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">在售成品 SKU</div>
        <div class="kpi-val mono">{{ planSummary.totalFg }}</div>
        <div class="kpi-sub">当前参与再订货点核算</div>
      </div>
      <div class="kpi-card" :class="{ danger: planSummary.belowRop > 0 }">
        <div class="kpi-label">低于再订货点</div>
        <div class="kpi-val mono">{{ planSummary.belowRop }} <span class="kpi-unit">个</span></div>
        <div class="kpi-sub">已自动勾选待补产 SKU</div>
      </div>
      <div class="kpi-card" :class="{ warn: planSummary.nearExpirySkus > 0 }">
        <div class="kpi-label">含临期库存成品</div>
        <div class="kpi-val mono">{{ planSummary.nearExpirySkus }} <span class="kpi-unit">个</span></div>
        <div class="kpi-sub">临期总量 {{ fmtQty(planSummary.totalNearExpiry) }}</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">建议补产总量</div>
        <div class="kpi-val mono">{{ fmtQty(planSummary.totalSuggested) }}</div>
        <div class="kpi-sub">按起订量和倍数取整后汇总</div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane label="成品补货与 MRP" name="replenish" />
      <el-tab-pane v-if="auth.canSeeFormula()" :label="`待发料工单齐套预检（${kittingShortageCount} 缺料）`" name="kitting" />
    </el-tabs>

    <el-card v-if="tab === 'kitting'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="card-h">
          <span><b>待发料生产 / 委托单齐套预检</b> <span class="muted small">按计划日期先后模拟占用自有仓可用库存，缺口先用待检、再用在途补足。括号内为轮到本单时的余量。</span></span>
          <span class="toolbar">
            <el-radio-group v-model="kittingFilter" size="small">
              <el-radio-button value="">全部（{{ kitting.length }}）</el-radio-button>
              <el-radio-button value="READY">已齐套</el-radio-button>
              <el-radio-button value="WAIT_INBOUND">待检/在途可补</el-radio-button>
              <el-radio-button value="SHORTAGE">缺料需采购</el-radio-button>
            </el-radio-group>
            <el-button size="small" :loading="kittingLoading" @click="loadKitting">刷新预检</el-button>
          </span>
        </div>
      </template>
      <el-table :data="filteredKitting" v-loading="kittingLoading" size="small" empty-text="当前没有待发料的生产或委托单">
        <el-table-column label="生产单" width="155">
          <template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="muted small">{{ row.moTypeLabel }} · {{ row.plannedDate }}</div></template>
        </el-table-column>
        <el-table-column prop="factoryName" label="生产方" min-width="120" />
        <el-table-column label="成品 / 计划量" min-width="160">
          <template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }} × {{ fmtQty(row.plannedQty) }}</div></template>
        </el-table-column>
        <el-table-column label="齐套率" width="110" align="right">
          <template #default="{ row }"><span class="mono">{{ row.kittingPct }}%</span><div class="muted small mono">{{ row.readyItems }} / {{ row.totalBrandItems }} 项</div></template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'READY' ? 'success' : row.status === 'WAIT_INBOUND' ? 'warning' : 'danger'" disable-transitions>{{ row.statusLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="缺料明细与建议" min-width="260">
          <template #default="{ row }">
            <template v-if="row.shortages?.length">
              <div v-for="s in row.shortages" :key="s.itemId" class="small">
                <b>{{ s.itemName }}</b> 缺 <span class="mono" style="color:var(--el-color-danger)">{{ fmtQty(s.shortQty) }} {{ s.unit }}</span>
                <span class="muted">（剩余待检 {{ fmtQty(s.quarantineQty) }} / 剩余在途 {{ fmtQty(s.onOrderQty) }} · {{ s.supplyHint }}）</span>
              </div>
            </template>
            <span v-else class="muted small">品牌供料已全部齐套，可直接发料</span>
          </template>
        </el-table-column>
        <el-table-column label="" width="95" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canApply(auth) && toRequest(row).length" size="small" :aria-label="`${row.moNo} 申请采购`" @click="requestFor(row)">申请采购</el-button>
            <router-link v-else to="/production" class="small">去发料 →</router-link>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <template v-else>
    <el-card shadow="never" body-style="padding:14px 18px">
      <div class="params">
        <label>观察近 <el-input-number v-model="p.windowDays" :min="7" :max="365" :controls="false" size="small" /> 天出库</label>
        <label>没登记周期的按 <el-input-number v-model="p.leadDays" :min="0" :max="180" :controls="false" size="small" /> 天</label>
        <label>安全库存 <el-input-number v-model="p.safetyDays" :min="0" :max="180" :controls="false" size="small" /> 天</label>
        <label>每次补够 <el-input-number v-model="p.coverDays" :min="0" :max="365" :controls="false" size="small" /> 天</label>
        <label><el-switch id="pl-forecast" v-model="p.useForecast" @change="load" /> 按未来 3 个月预测算日均</label>
        <el-button :loading="loader.loading.value" @click="load">重新计算</el-button>
      </div>
      <p class="muted small formula">再订货点 = 日均 × 交付周期 + 日均 × 安全天数；预计可用（可售 + 待放行 + 在制）低于再订货点时，补到“再订货点 + 日均 × 补够天数”，不足起订量的补到起订量，再按订货倍数取整（没登记倍数的按 100 件）。交付周期 = 生产方登记的周期，加上备料周期：现有和在途的品牌供料不够补一次时，不够的那几种里最长的采购周期。</p>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="card-h">
          <span><b>成品</b> <span v-if="fgPlanValue" class="muted small">勾选计划的物料成本约 <b class="mono">{{ fmtMoney(fgPlanValue) }}</b></span></span>
          <span class="toolbar">
            <span class="muted small">已选 {{ chosen.length }} 个</span>
            <el-button v-if="auth.canSeeFormula()" :disabled="!chosen.length" :loading="m.loading" @click="calcMaterials">计算物料需求</el-button>
            <el-button v-if="canMo" type="primary" :disabled="!chosen.length" :loading="creatingMo" @click="createMos">生成生产 / 委托单草稿</el-button>
          </span>
        </div>
      </template>
      <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
      <el-table v-else ref="fgTable" :data="rows" v-loading="loader.loading.value" empty-text="没有在售成品" @selection-change="(s) => (chosen = s)">
        <el-table-column type="selection" width="44" />
        <el-table-column label="成品" min-width="170"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}</div></template></el-table-column>
        <el-table-column label="近 3 个月净出库（已扣退货）" width="220">
          <template #default="{ row }"><span v-for="mq in row.monthly" :key="mq.month" class="mq"><span class="muted small">{{ mq.month.slice(5) }}月</span> <span class="mono">{{ fmtQty(mq.qty) }}</span></span></template>
        </el-table-column>
        <el-table-column label="未来 3 个月预测" width="220">
          <template #default="{ row }">
            <template v-if="row.forecastMethod !== '无历史'"><span v-for="mq in row.forecast" :key="mq.month" class="mq"><span class="muted small">{{ mq.month.slice(5) }}月</span> <span class="mono">{{ fmtQty(mq.qty) }}</span></span></template>
            <div class="muted small">{{ row.forecastMethod }}</div>
          </template>
        </el-table-column>
        <el-table-column label="日均" width="80" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(Number(row.dailyDemand).toFixed(1)) }}</span></template></el-table-column>
        <el-table-column label="可售（临期）" width="120" align="right">
          <template #default="{ row }"><span class="mono">{{ fmtQty(row.available) }}</span><div v-if="Number(row.nearExpiry)" class="small warn">临期 {{ fmtQty(row.nearExpiry) }}</div></template>
        </el-table-column>
        <el-table-column label="待放行 / 在制" width="120" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.pendingRelease) }} / {{ fmtQty(row.wip) }}</span></template></el-table-column>
        <el-table-column label="可售天数" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.daysOfSupply ?? '—' }}</span></template></el-table-column>
        <el-table-column label="再订货点 / 交付周期" width="150" align="right">
          <template #default="{ row }"><span class="mono">{{ fmtQty(row.reorderPoint) }}</span><div class="muted small">{{ row.leadDays }} 天，{{ row.factoryLeadDays == null ? '没登记' : row.materialLeadDays ? `生产 ${row.factoryLeadDays} + 备料 ${row.materialLeadDays}` : '按登记' }}</div></template>
        </el-table-column>
        <el-table-column label="判断" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.belowReorderPoint" type="danger" size="small" disable-transitions><el-icon class="ti"><WarningFilled /></el-icon>需补货</el-tag>
            <el-tag v-else-if="Number(row.dailyDemand) === 0" type="info" size="small" disable-transitions>无出库</el-tag>
            <el-tag v-else type="success" size="small" disable-transitions><el-icon class="ti"><CircleCheckFilled /></el-icon>充足</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="单位成本 / 指导价" width="130" align="right">
          <template #default="{ row }"><span class="mono">{{ fmtMoney(row.unitCost) }}</span><div v-if="row.listPrice" class="muted small mono">{{ fmtMoney(row.listPrice) }}</div></template>
        </el-table-column>
        <el-table-column label="计划数量" width="150">
          <template #default="{ row }">
            <el-input-number aria-label="建议生产数量" v-model="qty[row.itemId]" :min="0" :step="100" :precision="0" :controls="false" size="small" style="width:100%" />
            <div v-if="fgNote(row)" class="small warn">{{ fgNote(row) }}</div>
            <div v-else-if="raised(row)" class="muted small">要补 {{ fmtQty(Math.ceil(row.need)) }}，按起订量和倍数取整，够卖 {{ row.coverAfterDays }} 天</div>
          </template>
        </el-table-column>
        <el-table-column label="生产方" width="170">
          <template #default="{ row }">
            <el-select aria-label="生产方" v-model="factory[row.itemId]" size="small" placeholder="选择生产方">
              <el-option v-for="f in orderFactories" :key="f.id" :value="f.id" :label="f.name" :disabled="!f.usable" />
            </el-select>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card v-if="m.rows" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="card-h">
          <span><b>品牌供料物料需求</b> <span v-if="buyValue" class="muted small">采购金额约 <b class="mono">{{ fmtMoney(buyValue) }}</b></span></span>
          <span class="toolbar">
            <span class="muted small">需要采购 {{ toBuy.length }} 种，涉及 {{ supplierGroups.length }} 家供应商</span>
            <el-button v-if="canPo" type="primary" :disabled="!toBuy.length" :loading="creatingPo" @click="createPos">按供应商生成采购单</el-button>
            <el-button v-else-if="canApply(auth)" type="primary" :disabled="!toBuy.length" @click="requestMaterials">提交采购申请</el-button>
          </span>
        </div>
      </template>
      <el-table :data="m.rows" empty-text="所选成品没有品牌供料物料">
        <el-table-column label="物料" min-width="160"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}</div></template></el-table-column>
        <el-table-column label="用于" min-width="150"><template #default="{ row }"><div v-for="u in row.usedBy" :key="u" class="small">{{ u }}</div></template></el-table-column>
        <el-table-column label="本次需求" width="105" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.gross) }}</span></template></el-table-column>
        <el-table-column label="已计划占用" width="105" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.openOrders) }}</span></template></el-table-column>
        <el-table-column label="在库 / 待检 / 在途" width="160" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.onHand) }} / {{ fmtQty(row.quarantine) }} / {{ fmtQty(row.onOrder) }}</span><div v-if="Number(row.requested) > 0" class="small"><router-link to="/purchase?tab=requests" class="link">已申请 {{ fmtQty(row.requested) }}</router-link></div></template></el-table-column>
        <el-table-column label="协议价 / 标准成本" width="145" align="right">
          <template #default="{ row }">
            <template v-if="row.contractPrice != null">
              <el-tag size="small" type="success" disable-transitions style="margin-right:4px">协议价</el-tag><span class="mono">{{ fmtMoney(row.contractPrice) }}</span>
            </template>
            <span v-else class="mono">{{ fmtMoney(row.unitCost) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="净需求" width="105" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.need) }}</span></template></el-table-column>
        <el-table-column label="采购数量" width="150">
          <template #default="{ row }">
            <el-input-number aria-label="建议采购数量" v-model="buy[row.itemId]" :min="0" :precision="row.itemType === 'PK' ? 0 : 4" :controls="false" size="small" style="width:100%" /> <span class="muted small">{{ row.unit }}</span>
            <div v-if="buyNote(row)" class="small warn">{{ buyNote(row) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="最快到货" width="115">
          <template #default="{ row }"><template v-if="arrivalOf(buyTerm(row))"><span class="mono">{{ arrivalOf(buyTerm(row)) }}</span><div class="muted small">周期 {{ buyTerm(row).leadDays }} 天</div></template><span v-else class="muted small">没登记周期</span></template>
        </el-table-column>
        <el-table-column label="供应商" width="190">
          <template #default="{ row }">
            <el-select aria-label="供应商" v-model="supplier[row.itemId]" size="small" placeholder="选择供应商" @change="resize(row)">
              <el-option v-for="s in rd.suppliers.value" :key="s.id" :value="s.id" :label="s.name" :disabled="!s.usable" />
            </el-select>
            <div v-if="sources.note(supplier[row.itemId], row.itemId)" class="small warn">{{ sources.of(supplier[row.itemId], row.itemId).stateLabel }}{{ sources.of(supplier[row.itemId], row.itemId).blocked ? '，不能下单' : '' }}</div>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    </template>
    <PurchaseRequestDialog ref="applying" :rd="rd" @saved="onRequested" />
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CircleCheckFilled, WarningFilled } from '@element-plus/icons-vue'
import http from '../api'
import ExportButton from '../components/ExportButton.vue'
import LoadError from '../components/LoadError.vue'
import PurchaseRequestDialog from '../components/PurchaseRequestDialog.vue'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtMoney, fmtQty, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useOwnProduction } from '../utils/own'
import { canApply } from '../utils/purchaseRequest'
import { useRefData } from '../utils/refdata'
import { useSourceCheck } from '../utils/sources'
import { arrivalOf, lotNote, roundOrder, useSupplyTerms } from '../utils/supplyTerms'

const auth = useAuth()
const router = useRouter()
const rd = useRefData()
const { load: loadOwn, orderFactories } = useOwnProduction(rd)
loadOwn()
const tab = ref('replenish')
const kitting = ref([])
const kittingLoading = ref(false)
const kittingFilter = ref('')
const kittingShortageCount = computed(() => kitting.value.filter((r) => r.status !== 'READY').length)
const filteredKitting = computed(() => !kittingFilter.value ? kitting.value : kitting.value.filter((r) => r.status === kittingFilter.value))
async function loadKitting() {
  if (!auth.canSeeFormula()) return
  kittingLoading.value = true
  try { kitting.value = await http.get('/planning/kitting') } finally { kittingLoading.value = false }
}
const p = reactive({ windowDays: 90, leadDays: 30, safetyDays: 15, coverDays: 60, useForecast: false })
const rows = ref([])
const chosen = ref([])
const fgTable = ref(null)
const planSummary = computed(() => ({
  totalFg: rows.value.length,
  belowRop: rows.value.filter((r) => r.belowReorderPoint).length,
  nearExpirySkus: rows.value.filter((r) => Number(r.nearExpiry) > 0).length,
  totalNearExpiry: rows.value.reduce((a, r) => a + Number(r.nearExpiry || 0), 0),
  totalSuggested: rows.value.reduce((a, r) => a + Number(r.suggested || 0), 0)
}))
const qty = reactive({})
const factory = reactive({})
const canMo = computed(() => auth.hasAny('ADMIN', 'PRODUCTION'))
const canPo = computed(() => auth.hasAny('ADMIN', 'PURCHASE'))

// fresh：不用服务端的短时缓存。打开页面可以用缓存，用户主动计算、生成单据之后必须是最新结果
const loader = useLoader(async (fresh = false) => {
  rows.value = await http.get('/planning/finished-goods', { params: { ...p, fresh } })
  for (const r of rows.value) {
    qty[r.itemId] = Number(r.suggested)
    factory[r.itemId] = factory[r.itemId] ?? r.factoryId
  }
  fgTerms.load(rows.value.map((r) => r.itemId))
  // 默认勾上需要补货的
  await nextTick()
  rows.value.filter((r) => r.belowReorderPoint).forEach((r) => fgTable.value?.toggleRowSelection(r, true))
})
// 用户主动点“重新计算”、切换开关时要最新结果；打开页面可以用服务端的短时缓存
const load = () => loader.run(true)

// 换了生产方的，按那一家登记的核对；后端按默认的生产方给建议
const fgTerms = useSupplyTerms()
const fgTerm = (row) => fgTerms.of(factory[row.itemId], row.itemId)
const fgNote = (row) => lotNote(qty[row.itemId], fgTerm(row), row.unit)
const raised = (row) => (row.minOrderQty != null || row.orderMultiple != null) && Number(row.suggested) > Number(row.need) && qty[row.itemId] === Number(row.suggested) && factory[row.itemId] === row.factoryId
// 生成的单子计划哪天完工：换了生产方的用那一家的周期，备料周期不变
const planDays = (row) => {
  const lead = fgTerm(row)?.leadDays
  return lead == null ? p.leadDays : lead + (row.materialLeadDays || 0)
}

const planLines = () => chosen.value.filter((r) => qty[r.itemId] > 0).map((r) => ({ fgItemId: r.itemId, qty: qty[r.itemId], factoryId: factory[r.itemId] }))

// ---------- 物料 ----------
const m = reactive({ loading: false, rows: null })
const buy = reactive({})
const supplier = reactive({})
const toBuy = computed(() => (m.rows || []).filter((r) => buy[r.itemId] > 0))
// 金额只算有成本的行；没有成本的物料不计入
const buyValue = computed(() => toBuy.value.reduce((a, r) => {
  const p = r.contractPrice ?? r.unitCost
  return a + (p != null ? Number(p) * buy[r.itemId] : 0)
}, 0))
const fgPlanValue = computed(() => chosen.value.reduce((a, r) => a + (r.unitCost != null ? Number(r.unitCost) * (qty[r.itemId] || 0) : 0), 0))
const supplierGroups = computed(() => [...new Set(toBuy.value.map((r) => supplier[r.itemId]).filter(Boolean))])

// 换了供应商也要核对合格名录
const sources = useSourceCheck()
watch(() => (m.rows || []).map((r) => supplier[r.itemId]).join(), () => sources.check((m.rows || []).map((r) => supplier[r.itemId]), (m.rows || []).map((r) => r.itemId)))

// 换了供应商，按那一家的起订量和倍数重新取整
const buyTerms = useSupplyTerms()
const buyTerm = (row) => buyTerms.of(supplier[row.itemId], row.itemId)
const buyNote = (row) => lotNote(buy[row.itemId], buyTerm(row), row.unit)
const resize = (row) => { buy[row.itemId] = roundOrder(row.need, buyTerm(row), row.itemType === 'PK' ? 1 : 0) }

async function calcMaterials() {
  const lines = planLines()
  if (!lines.length) return ElMessage.warning('所选成品的计划数量都是 0')
  m.loading = true
  try {
    m.rows = await http.post('/planning/materials', { lines })
    for (const r of m.rows) {
      buy[r.itemId] = Number(r.suggested)
      supplier[r.itemId] = r.supplierUsable ? r.supplierId : null
    }
    await buyTerms.load(m.rows.map((r) => r.itemId))
  } finally {
    m.loading = false
  }
}

// ---------- 生成草稿 ----------
const creatingMo = ref(false)
const creatingPo = ref(false)

async function createMos() {
  const lines = planLines()
  const days = Object.fromEntries(chosen.value.map((r) => [r.itemId, planDays(r)]))
  if (lines.some((l) => !l.factoryId)) return ElMessage.warning('请为每个勾选的成品选择生产方')
  if (!lines.length) return ElMessage.warning('所选成品的计划数量都是 0')
  creatingMo.value = true
  try {
    const nos = []
    for (const l of lines) {
      const mo = await http.post('/mfg-orders', { factoryId: l.factoryId, fgItemId: l.fgItemId, plannedQty: l.qty, plannedDate: daysFromToday(days[l.fgItemId]) })
      nos.push(mo.moNo)
    }
    ElMessage.success(`已生成 ${nos.join('、')}，到“生产与委托”里发料`)
    router.push('/production')
  } finally {
    creatingMo.value = false
  }
}

async function createPos() {
  if (toBuy.value.some((r) => !supplier[r.itemId])) return ElMessage.warning('请为每个要采购的物料选择供应商')
  creatingPo.value = true
  try {
    const nos = []
    for (const sid of supplierGroups.value) {
      const lines = toBuy.value.filter((r) => supplier[r.itemId] === sid).map((r) => ({
        itemId: r.itemId,
        qty: buy[r.itemId],
        unitPrice: r.supplierId === sid && r.contractPrice != null ? r.contractPrice : null,
        taxRate: r.supplierId === sid && r.contractTaxRate != null ? r.contractTaxRate : null
      }))
      const po = await http.post('/purchase-orders', { supplierId: sid, lines })
      nos.push(po.poNo)
    }
    ElMessage.success(`已生成采购单 ${nos.join('、')}`)
    router.push('/purchase')
  } finally {
    creatingPo.value = false
  }
}

// ---------- 采购申请：不能下采购单的岗位在这里提给采购 ----------
const applying = ref(null)
const tidy = (v, type) => (type === 'PK' ? Math.ceil(v) : Math.round(v * 10000) / 10000)
function requestMaterials() {
  applying.value.open({
    reason: `补货：${chosen.value.map((r) => r.name).join('、')}`.slice(0, 300),
    lines: toBuy.value.map((r) => ({ itemId: r.itemId, qty: buy[r.itemId] }))
  })
}
// 缺口扣掉待检和在途后还差的物料；料体不采购，要下配制单
const toRequest = (row) => (row.shortages || []).map((s) => {
  const type = rd.materials.value.find((i) => i.id === s.itemId)?.itemType
  return { itemId: s.itemId, qty: type ? tidy(Number(s.shortQty) - Number(s.quarantineQty) - Number(s.onOrderQty), type) : 0 }
}).filter((l) => l.qty > 0)
function requestFor(row) {
  applying.value.open({ moId: row.moId, reason: `${row.fgName} 备料`, neededBy: row.needBy && row.needBy >= today() ? row.needBy : null, lines: toRequest(row) })
}
function onRequested() {
  loadKitting()
  if (m.rows) calcMaterials()
}

onMounted(() => Promise.all([loader.run(false), loadKitting(), rd.load()]))
</script>

<style scoped>
.link { color: var(--el-color-primary); }
.kpi-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 12px; }
.kpi-card { background: var(--el-bg-color); border: 1px solid var(--el-border-color-light); border-radius: 8px; padding: 12px 14px; }
.kpi-card.danger { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.kpi-card.warn { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.kpi-label { font-size: 12px; color: var(--el-text-color-secondary); }
.kpi-val { font-size: 22px; font-weight: 700; margin: 4px 0 2px; line-height: 1.2; }
.kpi-unit { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.params { display: flex; gap: 16px; flex-wrap: wrap; align-items: center; }
.params label { display: inline-flex; gap: 6px; align-items: center; font-size: 13px; color: var(--el-text-color-regular); }
.params .el-input-number { width: 72px; }
.formula { margin: 10px 0 0; }
.card-h { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
.mq { display: inline-block; margin-right: 8px; }
.warn { color: var(--el-color-warning); }
.ti { vertical-align: -2px; margin-right: 2px; }
@media (max-width: 900px) { .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
