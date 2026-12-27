<template>
  <section class="cost" aria-label="原料成本">
    <div class="opts">
      <span class="t">原料成本</span>
      <el-select v-if="canSeePrice" v-model="basis" aria-label="取价方式" size="small" style="width:170px">
        <el-option value="STANDARD" label="优先用标准成本" /><el-option value="PURCHASE" label="优先用采购行情" />
      </el-select>
    </div>

    <p v-if="error" class="small bad" role="alert">{{ error }}</p>
    <p v-else-if="!res?.lines.length" class="muted small">选好原料、填上用量后，这里显示原料成本。</p>
    <div v-else v-loading="loading">
      <div class="sum">
        <div class="total"><span class="k">{{ res.complete ? '每件原料成本' : '每件原料成本（不完整）' }}</span><b class="mono" data-testid="formula-cost-total">¥{{ num(res.rawCost) }}</b></div>
        <div class="total"><span class="k">每公斤料体</span><b class="mono" data-testid="formula-cost-per-kg">{{ res.rawPerKg == null ? '—' : `¥${num(res.rawPerKg)}` }}</b></div>
        <div v-if="hasExtra" class="total"><span class="k">综合单件成本（含损耗/包材/加工）</span><b class="mono">¥{{ num(res.totalUnitCost) }}</b></div>
        <div v-if="res.grossMarginPct != null" class="total"><span class="k">目标毛利率</span><b class="mono">{{ num(res.grossMarginPct) }}%</b></div>
      </div>
      <div class="extra-inputs">
        <label class="ex"><span>损耗率 %</span><el-input-number v-model="extra.lossPct" size="small" :min="0" :max="100" :precision="2" :controls="false" placeholder="0" /></label>
        <label class="ex"><span>包材元/件</span><el-input-number v-model="extra.packagingCost" size="small" :min="0" :precision="4" :controls="false" placeholder="0" /></label>
        <label class="ex"><span>加工费元/件</span><el-input-number v-model="extra.processingFee" size="small" :min="0" :precision="4" :controls="false" placeholder="0" /></label>
        <label class="ex"><span>目标售价</span><el-input-number v-model="extra.targetPrice" size="small" :min="0" :precision="2" :controls="false" placeholder="选填" /></label>
      </div>
      <p v-if="missing.length" class="small bad">{{ missing.length }} 个原料没有算进去：{{ missing.map((l) => l.itemName).join('、') }}。补上后才是完整成本。</p>
      <p class="muted small">
        <template v-if="res.rawContentPct != null">原料含量合计 <span :class="{ bad: Number(res.rawContentPct) > 100 }">{{ num(res.rawContentPct) }}%</span>{{ Number(res.rawContentPct) > 100 ? '，超过 100%，请核对用量' : Number(res.rawContentPct) < 100 ? '，没录的部分（如水）按不要钱算' : '' }}。</template>
        <template v-if="res.rawDelta != null">原料成本比生效的 V{{ res.currentVersionNo }}（¥{{ num(res.currentRawCost) }}）{{ delta }}。</template>
      </p>
      <el-table :data="res.lines" size="small">
        <el-table-column label="原料" :min-width="narrow ? 115 : 150">
          <template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div>
            <div v-if="narrow" class="mono small">{{ usage(row) }}</div>
            <div v-if="row.problem" class="bad small">{{ row.problem }}</div></template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="每件用量" width="135" align="right"><template #default="{ row }"><span class="mono">{{ usage(row) }}</span></template></el-table-column>
        <el-table-column label="单价（元）" :width="narrow ? 100 : 170">
          <template #default="{ row }">
            <el-input-number v-model="quotes[row.itemId]" :aria-label="`${row.itemName}的试算单价`" size="small" :min="0" :precision="4" :controls="false" :placeholder="row.unitPrice == null ? '手填' : num(row.unitPrice)" style="width:100%" />
            <div class="muted small">{{ row.sourceLabel ? `${row.sourceLabel} / ${row.unit}` : `元 / ${row.unit}` }}<template v-if="row.sourceDetail"> · {{ row.sourceDetail }}</template></div>
          </template>
        </el-table-column>
        <el-table-column label="金额 / 件" :width="narrow ? 90 : 120" align="right"><template #default="{ row }"><span class="mono">{{ row.amount == null ? '—' : `¥${num(row.amount)}` }}</span><div v-if="row.sharePct != null" class="muted small mono">{{ num(row.sharePct) }}%</div></template></el-table-column>
      </el-table>
      <p class="muted small">单价可以直接改，只用于这次试算，不会写回主数据。{{ canSeePrice ? '协议价和采购价是含税价；' : '' }}只算原料，不含包材、损耗和加工费；结果是估算，不是账面成本。</p>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtQty } from '../utils/format'
import { latestOnly } from '../utils/latest'

// 只算原料，lines 里的包材由后端跳过。lines：[{ itemId, qtyPer }] 或 [{ itemId, contentPct }]，没填全的行自动跳过。
// result 事件给出和当前输入对应的结果，输入一变先给 null，旧结果不能拿去建草稿
const props = defineProps({
  fgItemId: { type: Number, default: null },
  netG: { type: Number, default: null },
  lines: { type: Array, required: true }
})
const emit = defineEmits(['result'])

const canSeePrice = useAuth().hasAny('ADMIN', 'PURCHASE', 'FINANCE')
const narrow = window.innerWidth <= 768
const basis = ref('STANDARD')
const quotes = reactive({})
const extra = reactive({ lossPct: null, packagingCost: null, processingFee: null, targetPrice: null })
const hasExtra = computed(() => extra.lossPct > 0 || extra.packagingCost > 0 || extra.processingFee > 0 || extra.targetPrice > 0)
const res = ref(null)
const error = ref('')
const loading = ref(false)

const num = (v) => fmtQty(v, 4)
const usage = (row) => (row.qtyPer == null ? '—' : `${fmtQty(row.qtyPer, 6)} ${row.unit}`) + (row.contentPct == null ? '' : `（${num(row.contentPct)}%）`)
const missing = computed(() => (res.value?.lines || []).filter((l) => l.problem))
const delta = computed(() => {
  const d = Number(res.value.rawDelta)
  return d === 0 ? '没有变化' : `${d > 0 ? '高' : '低'} ¥${num(Math.abs(d))}`
})

const body = computed(() => ({
  fgItemId: props.fgItemId, netG: props.netG || null, basis: basis.value,
  lossPct: extra.lossPct, packagingCost: extra.packagingCost, processingFee: extra.processingFee, targetPrice: extra.targetPrice,
  lines: props.lines.filter((l) => l.itemId && (l.qtyPer > 0 || l.contentPct > 0))
    .map((l) => ({ itemId: l.itemId, qtyPer: l.qtyPer > 0 ? l.qtyPer : null, contentPct: l.qtyPer > 0 ? null : l.contentPct, quotePrice: quotes[l.itemId] ?? null }))
}))

const req = latestOnly()
let timer = null
async function run(payload, current) {
  try {
    const r = await http.post('/plm/formula-cost', payload, { silent: true })
    if (!current()) return
    res.value = r
    error.value = ''
    emit('result', r)
  } catch (e) {
    if (!current()) return
    res.value = null
    error.value = e?.message || '成本没有算出来，请稍后再试'
  } finally {
    if (current()) loading.value = false
  }
}
// 按内容比较：别的字段（供料方式）变了不用重算
watch(() => JSON.stringify(body.value), () => {
  const current = req()
  clearTimeout(timer)
  emit('result', null)
  if (!body.value.lines.length) {
    res.value = null
    error.value = ''
    loading.value = false
    return
  }
  loading.value = true
  timer = setTimeout(() => run(body.value, current), 250)
}, { immediate: true })
onBeforeUnmount(() => {
  clearTimeout(timer)
  req()
})
</script>

<style scoped>
.cost { margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--lg-stroke); }
.opts { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.t { font-weight: 600; }
.sum { display: grid; grid-template-columns: repeat(auto-fit, minmax(160px, 1fr)); gap: 8px; margin: 10px 0 6px; }
.extra-inputs { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin: 8px 0; }
.ex { display: grid; gap: 2px; font-size: 12px; color: var(--el-text-color-secondary); }
.ex :deep(.el-input-number) { width: 100%; }
.sum > div { display: grid; gap: 2px; padding: 8px 10px; border-radius: 10px; background: var(--lg-fill); }
.k { font-size: 12px; color: var(--el-text-color-secondary); }
.total b { font-size: 18px; }
.cost p { margin: 6px 0; }
.bad { color: var(--el-color-danger); }
</style>
