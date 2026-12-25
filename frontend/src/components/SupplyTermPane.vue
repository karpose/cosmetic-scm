<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="t.keyword.value" placeholder="搜索供应商、生产方、物料" clearable />
        <el-radio-group v-model="show" size="small" aria-label="按登记情况筛选">
          <el-radio-button value="">全部（{{ rows.length }}）</el-radio-button>
          <el-radio-button value="NONE">没登记（{{ count((r) => !r.registered) }}）</el-radio-button>
          <el-radio-button value="SLOW">实际更慢（{{ count((r) => r.slower) }}）</el-radio-button>
        </el-radio-group>
        <div v-if="canEdit" class="toolbar acts">
          <el-button size="small" @click="importOpen = true">批量导入</el-button>
          <el-button size="small" type="primary" @click="open(null)">登记周期和起订量</el-button>
        </div>
      </div>
      <p class="muted small lead">周期从下单算到到货（委托生产算到完工入库），不含到货后的检验。补货建议、下单时的提醒和齐套预检都用这里的数；没登记的来源不影响下单。</p>
    </template>
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="loader.run" />
    <el-table v-else :data="t.paged.value" v-loading="loader.loading.value" empty-text="还没有登记，最近一年也没有到货或完工的单子" scrollbar-tabindex="0">
      <el-table-column label="物料 / 来源" min-width="190">
        <template #default="{ row }">
          {{ row.itemName }} <span class="muted small mono">{{ row.itemCode }}</span>
          <div class="muted small">{{ row.partnerName }}</div>
          <template v-if="narrow">
            <div class="small">起订 {{ qtyText(row, row.minOrderQty) }}，倍数 {{ qtyText(row, row.orderMultiple) }}</div>
            <div class="small" :class="row.slower ? 'warn' : 'muted'">{{ actualText(row) }}</div>
          </template>
        </template>
      </el-table-column>
      <el-table-column label="周期" width="90" align="right">
        <template #default="{ row }"><span v-if="row.leadDays != null" class="mono">{{ row.leadDays }} 天</span><span v-else class="muted">没登记</span></template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="起订量" width="120" align="right"><template #default="{ row }"><span class="mono">{{ qtyText(row, row.minOrderQty) }}</span></template></el-table-column>
      <el-table-column v-if="!narrow" label="订货倍数" width="120" align="right"><template #default="{ row }"><span class="mono">{{ qtyText(row, row.orderMultiple) }}</span></template></el-table-column>
      <el-table-column v-if="!narrow" label="近一年实际" min-width="170">
        <template #default="{ row }"><span :class="row.slower ? 'warn' : row.actualCount ? '' : 'muted'">{{ actualText(row) }}</span><div v-if="row.slower" class="warn small">平均比登记的慢 {{ row.actualAvg - row.leadDays }} 天</div></template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="备注 / 登记人" min-width="160">
        <template #default="{ row }">{{ row.note }}<div v-if="row.updatedBy" class="muted small">{{ row.updatedBy }} · {{ fmtTime(row.updatedAt) }}</div></template>
      </el-table-column>
      <el-table-column v-if="canEdit" label="" :width="narrow ? 76 : 130">
        <template #default="{ row }">
          <template v-if="mine(row)">
            <el-button size="small" :type="row.registered ? 'default' : 'primary'" :aria-label="`${row.registered ? '修改' : '登记'} ${row.partnerName} ${row.itemName} 的周期`" @click="open(row)">{{ row.registered ? '修改' : '登记' }}</el-button>
            <el-button v-if="row.registered && !narrow" size="small" text :aria-label="`删除 ${row.partnerName} ${row.itemName} 的登记`" @click="remove(row)">删除</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
    <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />

    <el-dialog v-model="ed.visible" :title="ed.row ? `周期和起订量：${ed.row.itemName}` : '登记周期和起订量'" width="560px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p v-if="ed.row" class="muted small" style="margin-top:0">{{ ed.row.partnerName }}。{{ actualText(ed.row) }}{{ ed.row.actualCount ? `，最长 ${ed.row.actualMax} 天` : '' }}。</p>
        <div v-else class="form-grid">
          <el-form-item label="供应商或生产方">
            <el-select id="st-partner" v-model="ed.partnerId" filterable placeholder="选择单位" style="width:100%" @change="ed.itemId = null">
              <el-option v-for="p in partners" :key="p.id" :value="p.id" :label="p.kind === 'SUPPLIER' ? p.name : `【生产方】${p.name}`" />
            </el-select>
          </el-form-item>
          <el-form-item :label="ofFactory ? '成品或半成品' : '物料'">
            <el-select id="st-item" v-model="ed.itemId" filterable placeholder="选择物料" style="width:100%" @change="prefill">
              <el-option v-for="i in ofFactory ? [...rd.finished.value, ...rd.bulks.value] : rd.materials.value" :key="i.id" :value="i.id" :label="`${i.code} ${i.name}`" />
            </el-select>
          </el-form-item>
        </div>
        <div class="form-grid three">
          <el-form-item label="周期（天）"><el-input-number id="st-lead" v-model="ed.leadDays" :min="0" :max="730" :precision="0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item :label="`起订量${unit ? `（${unit}）` : ''}`"><el-input-number id="st-min" v-model="ed.minOrderQty" :min="0" :max="99999999" :controls="false" placeholder="没有就留空" style="width:100%" /></el-form-item>
          <el-form-item :label="`订货倍数${unit ? `（${unit}）` : ''}`"><el-input-number id="st-multiple" v-model="ed.orderMultiple" :min="0" :max="99999999" :controls="false" placeholder="如一箱的数量" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="备注（选填）"><el-input id="st-note" v-model="ed.note" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button v-if="ed.row?.registered && narrow" type="danger" text @click="remove(ed.row)">删除登记</el-button>
        <el-button @click="ed.visible = false">取消</el-button>
        <el-button type="primary" :loading="ed.saving" @click="save">保存登记</el-button>
      </template>
    </el-dialog>
    <ImportDialog v-model="importOpen" kind="supplyTerms" @done="loader.run()" />
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import ImportDialog from './ImportDialog.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'

const props = defineProps({ narrow: Boolean, rd: { type: Object, required: true } })
const auth = useAuth()
const canBuy = computed(() => auth.hasAny('ADMIN', 'PURCHASE'))
const canEdit = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'PRODUCTION'))
// 供应商的由采购登记，生产部只登记生产方的
const mine = (row) => canBuy.value || row.partnerKind !== 'SUPPLIER'
const partners = computed(() => [...(canBuy.value ? props.rd.suppliers.value : []), ...props.rd.factories.value])

const rows = ref([])
const show = ref('')
const loader = useLoader(async () => { rows.value = await http.get('/supply-terms') })
const count = (f) => rows.value.filter(f).length
const t = usePaged(rows, {
  match: textMatch('partnerName', 'partnerCode', 'itemName', 'itemCode'),
  extra: (r) => !show.value || (show.value === 'NONE' ? !r.registered : r.slower)
})
const qtyText = (row, v) => (v == null ? '—' : `${fmtQty(v)} ${row.unit}`)
const actualText = (row) => (row.actualCount ? `${row.actualCount} 单平均 ${row.actualAvg} 天` : '近一年没有到货')

const importOpen = ref(false)
const ed = reactive({ visible: false, saving: false, row: null, partnerId: null, itemId: null, leadDays: undefined, minOrderQty: undefined, orderMultiple: undefined, note: '' })
const ofFactory = computed(() => props.rd.factories.value.some((p) => p.id === ed.partnerId))
const unit = computed(() => ed.row?.unit || props.rd.item(ed.itemId)?.unit || '')
const values = (row) => ({
  leadDays: row?.leadDays ?? undefined, minOrderQty: row?.minOrderQty == null ? undefined : Number(row.minOrderQty),
  orderMultiple: row?.orderMultiple == null ? undefined : Number(row.orderMultiple), note: row?.note || ''
})
function open(row) {
  Object.assign(ed, { visible: true, saving: false, row, partnerId: row?.partnerId ?? null, itemId: row?.itemId ?? null, ...values(row) })
  // 没登记过的先带出近一年的实际平均天数，改不改由登记的人定
  if (row && !row.registered) ed.leadDays = row.actualAvg || undefined
}
// 手工选的来源已经登记过：带出原来的数，免得保存时把没填的清掉
function prefill() {
  const old = rows.value.find((r) => r.partnerId === ed.partnerId && r.itemId === ed.itemId)
  if (old) open(old)
}
async function save() {
  if (!ed.partnerId || !ed.itemId) return ElMessage.warning('请选择单位和物料')
  if (ed.leadDays == null && !ed.minOrderQty && !ed.orderMultiple) return ElMessage.warning('周期、起订量和订货倍数至少填一项')
  ed.saving = true
  try {
    await http.put(`/supply-terms/${ed.partnerId}/${ed.itemId}`, {
      leadDays: ed.leadDays ?? null, minOrderQty: ed.minOrderQty || null, orderMultiple: ed.orderMultiple || null, note: ed.note
    })
    ElMessage.success('周期和起订量已登记')
    ed.visible = false
    loader.run()
  } finally {
    ed.saving = false
  }
}
async function remove(row) {
  try {
    await ElMessageBox.confirm('删除后补货建议按默认的天数和取整单位算，已下的单不受影响。', `删除 ${row.partnerName} · ${row.itemName} 的登记`, { confirmButtonText: '删除登记', cancelButtonText: '返回', type: 'warning' })
  } catch {
    return
  }
  await http.delete(`/supply-terms/${row.partnerId}/${row.itemId}`)
  ElMessage.success('登记已删除')
  ed.visible = false
  loader.run()
}

onMounted(() => loader.run())
</script>

<style scoped>
.acts { margin-left: auto; }
.lead { margin: 8px 0 0; }
.warn { color: var(--el-color-warning); }
.three { grid-template-columns: repeat(3, minmax(0, 1fr)); }
@media (max-width: 600px) { .three { grid-template-columns: minmax(0, 1fr); } }
</style>
