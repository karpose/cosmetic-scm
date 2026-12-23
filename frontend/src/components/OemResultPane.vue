<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else>
    <p class="muted small intro">
      已经发给受托厂的品牌供料批次。每批的检验放行结论、报告编号和逐项检验结果同步到代工厂门户，受托厂逐批确认收到；不用门户的，由质量部门登记线下交接。
      列出没完工的委托单用到的全部批次，和近一年完工、还没确认的批次。没确认的只提醒，不拦发料和放行。对应检查要点委托生产版第 12 项。
    </p>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="pg.keyword.value" aria-label="搜索验收结果" placeholder="搜索受托厂、物料、批号" clearable />
          <el-checkbox v-model="pendingOnly">只看没确认的</el-checkbox>
          <el-button v-if="canRecord" type="primary" :disabled="!pending.length" @click="openOffline">登记线下交接</el-button>
          <ExportButton report="oem-result-acks" label="导出确认记录" />
        </div>
      </template>
      <el-table :data="pg.paged.value" v-loading="loader.loading.value" :row-key="(r) => `${r.factoryId}:${r.batchId}`" empty-text="没有发给受托厂的品牌供料批次" scrollbar-tabindex="0">
        <el-table-column type="expand">
          <template #default="{ row }"><div class="expand"><MaterialResultLines :row="row" /></div></template>
        </el-table-column>
        <el-table-column label="物料批次" min-width="190">
          <template #default="{ row }">{{ row.itemName }}
            <div class="muted small"><span class="mono">{{ row.batchNo }}</span> · {{ fmtQty(row.qty) }} {{ row.unit }}</div>
            <div v-if="narrow" class="muted small">{{ row.factoryName }}</div>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="受托生产企业" min-width="150" prop="factoryName" />
        <el-table-column label="检验放行" min-width="170">
          <template #default="{ row }">
            <template v-if="row.releasedOn">{{ row.releasedOn }} 合格放行<div class="muted small">报告 <span class="mono">{{ row.reportNo || '—' }}</span> · {{ row.results.length ? `${row.results.length} 项检验结果` : '没有录入逐项结果' }}</div></template>
            <span v-else class="muted small">没有放行记录</span>
          </template>
        </el-table-column>
        <el-table-column label="受托厂确认" min-width="190">
          <template #default="{ row }">
            <el-tag :type="row.acked ? 'success' : 'warning'" size="small" disable-transitions>{{ row.acked ? '已确认' : '待确认' }}</el-tag>
            <div v-if="row.acked" class="muted small">{{ row.ackMethodLabel }} · {{ row.receiver }} · {{ fmtTime(row.ackedAt) }}<template v-if="row.ackNote"> · {{ row.ackNote }}</template></div>
          </template>
        </el-table-column>
        <el-table-column label="委托单" min-width="140"><template #default="{ row }"><span class="mono small">{{ row.moNos.join('、') }}</span></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pg.page.value" v-model:size="pg.size.value" :total="pg.total.value" />
    </el-card>

    <el-dialog v-model="off.visible" title="登记验收结果线下交接" width="560px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="受托生产企业">
          <el-select id="or-factory" v-model="off.factoryId" style="width:100%" placeholder="选择受托厂" @change="off.batchIds = offBatches.map((r) => r.batchId)">
            <el-option v-for="f in offFactories" :key="f.id" :value="f.id" :label="f.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="这次交接的批次">
          <el-select id="or-batches" v-model="off.batchIds" multiple filterable style="width:100%" placeholder="选择批次">
            <el-option v-for="r in offBatches" :key="r.batchId" :value="r.batchId" :label="`${r.itemName} ${r.batchNo}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="受托厂接收人"><el-input id="or-receiver" v-model="off.receiver" maxlength="64" /></el-form-item>
        <el-form-item label="备注（选填）"><el-input id="or-note" v-model="off.note" maxlength="300" placeholder="如：随货检验报告签收" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="off.visible = false">取消</el-button>
        <el-button type="primary" :loading="off.saving" :disabled="!off.batchIds.length || !off.receiver.trim()" @click="submitOffline">登记交接</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import MaterialResultLines from './MaterialResultLines.vue'

const auth = useAuth()
const canRecord = computed(() => auth.hasAny('QA', 'QSO'))
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
const rows = ref([])
const pendingOnly = ref(false)
const loader = useLoader(async () => { rows.value = await http.get('/oem-supply/results') })
const load = () => loader.run()
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
defineExpose({ load })

const pending = computed(() => rows.value.filter((r) => !r.acked))
const pg = usePaged(rows, { match: textMatch('factoryName', 'itemName', 'itemCode', 'batchNo', 'extBatchNo', 'reportNo'), extra: (r) => !pendingOnly.value || !r.acked })

const off = reactive({ visible: false, saving: false, factoryId: null, batchIds: [], receiver: '', note: '' })
const offFactories = computed(() => [...new Map(pending.value.map((r) => [r.factoryId, { id: r.factoryId, name: r.factoryName }])).values()])
const offBatches = computed(() => pending.value.filter((r) => r.factoryId === off.factoryId))
function openOffline() {
  const factoryId = offFactories.value[0]?.id ?? null
  Object.assign(off, { visible: true, saving: false, factoryId, batchIds: pending.value.filter((r) => r.factoryId === factoryId).map((r) => r.batchId), receiver: '', note: '' })
}
async function submitOffline() {
  if (off.saving) return
  off.saving = true
  try {
    rows.value = await http.post('/oem-supply/results/acks', { factoryId: off.factoryId, batchIds: off.batchIds, receiver: off.receiver, note: off.note })
    ElMessage.success('已登记线下交接')
    off.visible = false
  } finally {
    off.saving = false
  }
}
</script>

<style scoped>
.intro { margin: 2px 0 10px; line-height: 1.7; }
.filters { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
.filters .el-input { max-width: 260px; }
.expand { padding: 8px 16px; }
</style>
