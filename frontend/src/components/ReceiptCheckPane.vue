<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="t.keyword.value" placeholder="搜索批号、采购单、供应商、物料" clearable />
        <el-radio-group v-model="show" size="small" aria-label="按验收情况筛选">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button value="TODO">待补登（{{ count((r) => r.status === 'MISSING' && r.editable) }}）</el-radio-button>
          <el-radio-button value="ISSUE">有不符（{{ count((r) => r.status === 'ISSUE') }}）</el-radio-button>
        </el-radio-group>
      </div>
    </template>
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="loader.run" />
    <el-table v-else :data="t.paged.value" v-loading="loader.loading.value" empty-text="没有采购来的批次" scrollbar-tabindex="0">
      <el-table-column label="批号 / 收货" :min-width="narrow ? 170 : undefined" :width="narrow ? undefined : 160">
        <template #default="{ row }">
          <BatchNo :no="row.batchNo" />
          <div v-if="narrow" class="small">{{ row.itemName }} {{ fmtQty(row.qty) }} {{ row.unit }}</div>
          <div v-if="narrow" class="muted small">{{ row.supplierName }}</div>
          <div class="muted small mono">{{ fmtTime(row.receivedAt) }}</div>
        </template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="物料" min-width="160"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ fmtQty(row.qty) }} {{ row.unit }}</div></template></el-table-column>
      <el-table-column v-if="!narrow" label="供应商 / 来料批号" min-width="170"><template #default="{ row }">{{ row.supplierName }}<div class="muted small mono">{{ row.poNo }} · {{ row.extBatchNo }}</div></template></el-table-column>
      <el-table-column label="来料验收" :min-width="narrow ? 130 : 200">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 'OK' ? 'success' : row.status === 'ISSUE' ? 'danger' : row.editable ? 'warning' : 'info'" disable-transitions>{{ row.statusLabel }}</el-tag>
          <div v-if="row.check?.issueNote" class="small">{{ row.check.issueNote }}</div>
          <div v-if="row.check && !narrow" class="muted small">{{ row.check.checkedBy }} · {{ fmtTime(row.check.checkedAt) }}</div>
          <el-button v-if="narrow" size="small" :type="needs(row) ? 'primary' : 'default'" style="margin-top:6px" :aria-label="`${needs(row) ? '登记' : '查看'} ${row.batchNo} 的来料验收`" @click="open(row)">{{ needs(row) ? '登记验收' : '查看' }}</el-button>
        </template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="批次状态" width="100"><template #default="{ row }"><StatusTag :status="row.batchStatus" :label="row.batchStatusLabel" /></template></el-table-column>
      <el-table-column v-if="!narrow" label="" width="100" fixed="right">
        <template #default="{ row }">
          <el-button v-if="needs(row)" size="small" type="primary" :aria-label="`登记 ${row.batchNo} 的来料验收`" @click="open(row)">登记验收</el-button>
          <el-button v-else size="small" text :aria-label="`查看 ${row.batchNo} 的来料验收`" @click="open(row)">查看</el-button>
        </template>
      </el-table-column>
    </el-table>
    <ListCapHint :count="rows.length" />
    <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />
  </el-card>
  <ReceiptCheckDialog ref="dialog" @saved="loader.run()" />
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import http from '../api'
import BatchNo from './BatchNo.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import ReceiptCheckDialog from './ReceiptCheckDialog.vue'
import StatusTag from './StatusTag.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'

defineProps({ narrow: Boolean })
const auth = useAuth()
const canEdit = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'WAREHOUSE', 'QA', 'QSO'))
const needs = (row) => row.editable && canEdit.value && !row.check
const rows = ref([])
const show = ref('')
const count = (f) => rows.value.filter(f).length
const t = usePaged(rows, {
  match: textMatch('batchNo', 'poNo', 'supplierName', 'itemCode', 'itemName', 'extBatchNo'),
  extra: (r) => !show.value || (show.value === 'ISSUE' ? r.status === 'ISSUE' : r.status === 'MISSING' && r.editable)
})
const loader = useLoader(async () => { rows.value = await http.get('/receipt-checks') })
onMounted(loader.run)
const dialog = ref(null)
const open = (row) => dialog.value.open(row.batchId)
defineExpose({ load: loader.run })
</script>
