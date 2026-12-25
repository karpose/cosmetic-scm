<template>
  <p class="muted small">品牌方发给本厂的原料、包材。到货后请逐批清点签收；定期按实物盘点，和品牌方的账核对。没用完的在申报完工时填“留在本厂的余料”，下一张委托单会先用它们。</p>

  <section v-if="waiting.length" class="box glass">
    <h3>待签收</h3>
    <div v-for="g in waiting" :key="g.moId" class="todo">
      <div>
        <span class="mono">{{ g.moNo }}</span> · {{ g.sentOn }} 发出 {{ g.rows.length }} 批
        <div v-for="r in g.rows" :key="r.issueId" class="muted small">{{ r.itemName }} <span class="mono">{{ r.batchNo }}</span> · {{ fmtQty(r.sentQty) }} {{ r.unit }}（{{ r.typeLabel }}）</div>
      </div>
      <el-button type="primary" size="small" @click="signDialog.open(g.rows)">清点并签收</el-button>
    </div>
  </section>

  <section v-for="s in data.sites" :key="s.warehouseId" class="box glass">
    <div class="bh">
      <div>
        <h3>{{ s.warehouseName }} 料账</h3>
        <div class="small" :class="s.countDue ? 'warn' : 'muted'">{{ countText(s) }}</div>
      </div>
      <el-button v-if="s.batchCount" size="small" :type="s.countDue ? 'primary' : ''" :disabled="s.countPending" @click="countDialog.open(s, rowsOf(s))">盘点并对账</el-button>
    </div>
    <el-table :data="rowsOf(s)" size="small" empty-text="本厂现在没有品牌方的料" scrollbar-tabindex="0">
      <el-table-column label="物料和批号" min-width="180">
        <template #default="{ row }">{{ row.itemName }}<div class="muted small"><span class="mono">{{ row.batchNo }}</span><template v-if="row.expDate"> · 有效期至 {{ row.expDate }}</template></div>
          <div v-if="row.expired || row.status !== 'RELEASED'" class="small bad">{{ row.expired ? '已过期，请隔离，不能使用' : `${row.statusLabel}，请隔离，不能使用` }}</div>
          <div v-else-if="row.artworkOutdated" class="small warn">印刷内容已换版，使用前先问品牌方</div>
        </template>
      </el-table-column>
      <el-table-column label="账面数量" width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qty) }} {{ row.unit }}</span></template></el-table-column>
      <el-table-column label="用在哪张单 / 余料" min-width="150">
        <template #default="{ row }"><div v-if="row.moNos.length" class="small mono">{{ row.moNos.join('、') }}</div><div v-if="Number(row.free) > 0" class="small">余料 {{ fmtQty(row.free) }}</div></template>
      </el-table-column>
    </el-table>
  </section>
  <el-empty v-if="!data.sites.length && !waiting.length" description="品牌方还没有给本厂建寄存仓，料账没有内容" />

  <section v-if="data.receipts.length || data.counts.length || data.moves.length" class="box glass">
    <el-radio-group v-model="view" size="small" aria-label="查看记录">
      <el-radio-button value="receipts">签收记录</el-radio-button><el-radio-button value="counts">对账记录</el-radio-button><el-radio-button value="moves">出入明细</el-radio-button>
    </el-radio-group>
    <el-table v-if="view === 'receipts'" :data="rp.paged.value" size="small" empty-text="还没有签收记录" scrollbar-tabindex="0">
      <el-table-column label="委托单和物料" min-width="180"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="small">{{ row.itemName }} <span class="mono">{{ row.batchNo }}</span></div></template></el-table-column>
      <el-table-column label="发出 / 实收" width="130" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.sentQty) }} / {{ fmtQty(row.receivedQty) }}</span></template></el-table-column>
      <el-table-column label="签收" min-width="170"><template #default="{ row }">{{ row.receivedOn }} {{ row.receiver }}<div v-if="row.hasProblem" class="small" :class="{ warn: row.open }">{{ row.problemNote }}（{{ row.open ? '等品牌方处理' : `品牌方已处理：${row.resolutionLabel}` }}）</div></template></el-table-column>
    </el-table>
    <el-table v-else-if="view === 'counts'" :data="cp.paged.value" size="small" empty-text="还没有对过账" scrollbar-tabindex="0">
      <el-table-column label="对账单" min-width="150"><template #default="{ row }"><span class="mono">{{ row.countNo }}</span><div class="muted small">{{ row.countedOn }} · {{ row.counter }}</div></template></el-table-column>
      <el-table-column label="结果" min-width="200">
        <template #default="{ row }">{{ row.statusLabel }}
          <div v-for="l in row.lines.filter((x) => Number(x.diff))" :key="l.id" class="muted small">{{ l.itemName }} <span class="mono">{{ l.batchNo }}</span> 账面 {{ fmtQty(l.bookQty) }}，实盘 {{ fmtQty(l.countedQty) }}<template v-if="l.resolutionLabel">（{{ l.resolutionLabel }}）</template></div>
        </template>
      </el-table-column>
    </el-table>
    <el-table v-else :data="mp.paged.value" size="small" empty-text="还没有出入" scrollbar-tabindex="0">
      <el-table-column label="时间" min-width="140"><template #default="{ row }">{{ fmtTime(row.createdAt) }}<div class="muted small">{{ row.typeLabel }} <span class="mono">{{ row.refNo }}</span></div></template></el-table-column>
      <el-table-column label="物料" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.batchNo }}</div></template></el-table-column>
      <el-table-column label="数量" width="110" align="right"><template #default="{ row }"><span class="mono">{{ Number(row.qtyDelta) > 0 ? '+' : '' }}{{ fmtQty(row.qtyDelta) }} {{ row.unit }}</span></template></el-table-column>
    </el-table>
    <ListPager v-model:page="pager.page.value" v-model:size="pager.size.value" :total="pager.total.value" />
  </section>

  <MaterialSignDialog ref="signDialog" base="/portal/oem/materials" @done="(d) => emit('update', d)" />
  <MaterialCountDialog ref="countDialog" base="/portal/oem/materials" @done="(d) => emit('update', d)" />
</template>

<script setup>
import { computed, ref } from 'vue'
import { fmtQty, fmtTime } from '../utils/format'
import { usePaged } from '../utils/table'
import ListPager from './ListPager.vue'
import MaterialCountDialog from './MaterialCountDialog.vue'
import MaterialSignDialog from './MaterialSignDialog.vue'

/** 受托厂门户：来料签收、本厂料账和对账。 */
const props = defineProps({ data: { type: Object, required: true } })
const emit = defineEmits(['update'])

const view = ref('receipts')
const signDialog = ref()
const countDialog = ref()
const rp = usePaged(computed(() => props.data.receipts))
const cp = usePaged(computed(() => props.data.counts))
const mp = usePaged(computed(() => props.data.moves))
const pager = computed(() => ({ receipts: rp, counts: cp, moves: mp })[view.value])
const rowsOf = (s) => props.data.ledger.filter((r) => r.warehouseId === s.warehouseId)
const waiting = computed(() => {
  const by = new Map()
  for (const w of props.data.waiting) {
    if (!by.has(w.moId)) by.set(w.moId, { moId: w.moId, moNo: w.moNo, sentOn: w.sentOn, rows: [] })
    by.get(w.moId).rows.push(w)
  }
  return [...by.values()]
})
function countText(s) {
  if (s.countPending) return '上次盘点有差异，等品牌方核实处理'
  if (s.countDue) return `该对账了（应在 ${s.nextCountOn} 前）`
  return [s.lastCountOn && `上次对账 ${s.lastCountOn}`, s.nextCountOn && `下次 ${s.nextCountOn} 前`].filter(Boolean).join('，') || '没有料，不用对账'
}
</script>

<style scoped>
.box { padding: 16px 18px; margin-bottom: 14px; display: grid; gap: 10px; grid-template-columns: minmax(0, 1fr); }
h3 { margin: 0; font-size: 16px; }
.bh, .todo { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.todo { font-size: 14px; padding: 8px 0; border-top: 1px solid var(--lg-hairline); }
.todo > div { flex: 1 1 240px; min-width: 0; }
.bad { color: var(--el-color-danger); }
.warn { color: var(--el-color-warning); }
</style>
