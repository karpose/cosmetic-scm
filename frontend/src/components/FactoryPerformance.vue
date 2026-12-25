<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="ch">
        <b>受托厂绩效考核台账</b>
        <div class="toolbar">
          <el-date-picker v-model="from" type="date" value-format="YYYY-MM-DD" placeholder="开始日期" aria-label="受托厂绩效开始日期" clearable style="width:140px" @change="load" />
          <el-date-picker v-model="to" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" aria-label="受托厂绩效结束日期" clearable style="width:140px" @change="load" />
          <ExportButton report="factory-performance" :params="{ from, to }" />
        </div>
      </div>
    </template>
    <p class="muted small" style="margin:8px 16px;overflow-wrap:anywhere">
      不选日期时统计近 12 个月。成品合格占 40 分、准时交付占 30 分、用料占 10 分、最近一次审核占 20 分，缺少数据的项不计，其余按比例折算。
      合格按已放行和判不合格的成品批次算，整批报废算一批不合格。准时按计划日期算，晚 3 天以内算准时，超期没完工的也算没准时。任何一种品牌供料比理论用量多 5% 以上，这张单算超耗。
      承诺兑现、延期、申报退回和收率只供参考，不扣分。评分不影响下单，受托厂也看不到。
    </p>
    <LoadError v-if="error" :message="error" :loading="loading" @retry="load" />
    <el-table v-else :data="rows" v-loading="loading" size="small" scrollbar-tabindex="0" empty-text="还没有受托生产企业">
      <el-table-column label="受托厂" min-width="160"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}<template v-if="!row.qualified"> · 不在合格名录</template></div></template></el-table-column>
      <el-table-column label="综合评分" width="95" align="center"><template #default="{ row }"><template v-if="row.grade"><el-tag size="small" :type="TAG[row.grade]" disable-transitions>{{ row.grade }}</el-tag> <b class="mono">{{ row.score }}</b></template><span v-else class="muted">—</span></template></el-table-column>
      <el-table-column label="成品合格率" width="120" align="right"><template #default="{ row }"><span class="mono">{{ pct(row.passRatePct) }}</span><div v-if="row.judged" class="muted small">不合格 {{ row.failed }} / {{ row.judged }}<template v-if="row.scrapped">，报废 {{ row.scrapped }}</template></div></template></el-table-column>
      <el-table-column label="准时交付率" width="120" align="right"><template #default="{ row }"><span class="mono">{{ pct(row.onTimeRatePct) }}</span><div v-if="row.due" class="muted small">准时 {{ row.onTime }} / {{ row.due }}<template v-if="row.overdueOpen">，超期未完 {{ row.overdueOpen }}</template></div></template></el-table-column>
      <el-table-column label="超耗率" width="100" align="right"><template #default="{ row }"><span class="mono">{{ pct(row.overuseRatePct) }}</span><div v-if="row.measured" class="muted small">超耗 {{ row.overused }} / {{ row.measured }}</div></template></el-table-column>
      <el-table-column label="最近审核" width="110"><template #default="{ row }"><template v-if="row.lastAuditDate">{{ row.lastAuditLabel }}<div class="muted small mono">{{ row.lastAuditDate }}</div></template><span v-else class="muted">没有记录</span></template></el-table-column>
      <el-table-column label="承诺兑现" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.promised ? `${row.promiseKept} / ${row.promised}` : '—' }}</span></template></el-table-column>
      <el-table-column label="延期 / 申报退回" width="120" align="right"><template #default="{ row }"><span class="mono">{{ row.delays }} / {{ row.returnedReports }}</span></template></el-table-column>
      <el-table-column label="平均收率" width="90" align="right"><template #default="{ row }"><span class="mono">{{ pct(row.avgYieldPct) }}</span></template></el-table-column>
    </el-table>
  </el-card>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import http from '../api'
import { latestOnly } from '../utils/latest'
import ExportButton from './ExportButton.vue'
import LoadError from './LoadError.vue'

const TAG = { A: 'success', B: 'primary', C: 'warning', D: 'danger' }
const pct = (v) => (v == null ? '—' : `${v}%`)
const from = ref(null)
const to = ref(null)
const rows = ref([])
const loading = ref(false)
const error = ref('')
const req = latestOnly()

async function load() {
  const current = req()
  loading.value = true
  error.value = ''
  try {
    const list = await http.get('/mfg-orders/factory-performance', { params: { from: from.value || undefined, to: to.value || undefined }, silent: true })
    if (current()) rows.value = list
  } catch (e) {
    if (current()) error.value = e.message
  } finally {
    if (current()) loading.value = false
  }
}
onMounted(load)
</script>

<style scoped>
.ch { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
</style>
