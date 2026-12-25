<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else-if="data" class="rsp">
    <el-card v-if="data.missing.length" shadow="never" body-style="padding:0 0 8px">
      <h3 class="title">还没留样的关键原料（{{ data.missing.length }} 批）</h3>
      <p class="muted small sub">{{ data.required ? '没有留样的不能检验放行。' : '没有留样的，检验放行时只提醒。' }}<router-link to="/purchase-rules" class="link">采购规则</router-link></p>
      <el-table :data="data.missing.slice(0, limit)" row-key="batchId" scrollbar-tabindex="0">
        <el-table-column label="批号" min-width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /><div v-if="narrow" class="muted small">{{ row.itemName }}</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="原料" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="供应商" min-width="150"><template #default="{ row }">{{ row.supplierName }}<div class="muted small mono">{{ row.extBatchNo }}</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="状态" width="100" prop="batchStatusLabel" />
        <el-table-column label="至少留" width="100" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.minQty) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column v-if="isQa" label="" width="100"><template #default="{ row }"><el-button size="small" type="primary" :aria-label="`登记 ${row.batchNo} 的留样`" @click="dialog.open(row.batchId)">登记留样</el-button></template></el-table-column>
      </el-table>
      <el-button v-if="data.missing.length > limit" text type="primary" style="margin:6px 12px 0" @click="limit = data.missing.length">显示全部 {{ data.missing.length }} 批</el-button>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="pt.keyword.value" placeholder="搜索批号、原料、存放位置" aria-label="搜索原料留样" clearable />
          <el-checkbox v-model="onlyExpired">只看可以销毁的（{{ expiredCount }}）</el-checkbox>
          <el-button :disabled="!printable.length" @click="print(printable)">打印标签（{{ printable.length }}）</el-button>
        </div>
      </template>
      <el-table :data="pt.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有原料留样">
        <el-table-column label="批号" min-width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /><div v-if="narrow" class="muted small">{{ row.itemName }}</div><div v-else class="muted small mono">{{ row.sampleNo }}</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="原料 / 生产企业" min-width="170"><template #default="{ row }">{{ row.itemName }}<div class="muted small">{{ row.makerName }}</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="剩余 / 留样" width="140" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.remainingQty) }} / {{ fmtQty(row.qty) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column v-if="!narrow" label="存放位置" min-width="140" prop="location" />
        <el-table-column label="保存至" width="120"><template #default="{ row }"><span class="mono">{{ row.retainUntil }}</span><div v-if="row.expired" class="warn small">可以销毁</div></template></el-table-column>
        <el-table-column v-if="!narrow" label="状态" width="90"><template #default="{ row }"><StatusTag :status="!row.voided && row.status === 'HELD' ? 'RELEASED' : 'CLOSED'" :label="row.statusLabel" /></template></el-table-column>
        <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text type="primary" :aria-label="`查看 ${row.sampleNo}`" @click="show(row)">查看</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
      <ListCapHint :count="data.rows.length" :cap="300" />
    </el-card>

    <RawSampleDialog ref="dialog" @saved="load" />

    <el-dialog v-model="dt.visible" :title="`原料留样：${dt.row?.sampleNo || ''}`" width="600px" append-to-body>
      <template v-if="dt.row">
        <el-descriptions :column="1" size="small" border>
          <el-descriptions-item label="原料">{{ dt.row.itemName }}（{{ dt.row.itemCode }}），规格 {{ dt.row.spec }}</el-descriptions-item>
          <el-descriptions-item label="批号"><BatchNo :no="dt.row.batchNo" /> · 供应商批号 {{ dt.row.extBatchNo || '没有登记' }}</el-descriptions-item>
          <el-descriptions-item label="来源">{{ dt.row.makerName }} 生产<template v-if="dt.row.supplierName">，{{ dt.row.supplierName }} 供货</template></el-descriptions-item>
          <el-descriptions-item label="使用期限至">{{ dt.row.expDate || '没有登记' }}</el-descriptions-item>
          <el-descriptions-item label="数量">留样 {{ fmtQty(dt.row.qty) }} {{ dt.row.unit }}，剩余 {{ fmtQty(dt.row.remainingQty) }}（从 {{ dt.row.warehouseName }} 扣减）</el-descriptions-item>
          <el-descriptions-item label="存放">{{ dt.row.location }}，{{ dt.row.storageReq }}</el-descriptions-item>
          <el-descriptions-item label="保存至">{{ dt.row.retainUntil }} · {{ dt.row.statusLabel }}</el-descriptions-item>
          <el-descriptions-item label="登记">{{ dt.row.createdBy }}，{{ fmtTime(dt.row.createdAt) }}</el-descriptions-item>
        </el-descriptions>
        <p v-for="x in dt.row.txns" :key="x.id" class="small"><b>{{ x.typeLabel }}</b> {{ fmtQty(x.qty) }} {{ dt.row.unit }}：{{ x.reason }} <span class="muted">{{ x.doneBy }}，{{ fmtTime(x.doneAt) }}</span></p>
        <p v-if="dt.row.voided" class="small"><b>作废：</b>{{ dt.row.voidReason }} <span class="muted">{{ dt.row.voidedBy }}，{{ fmtTime(dt.row.voidedAt) }}</span></p>
        <el-form v-if="dt.action" label-position="top" style="margin-top:12px" @submit.prevent>
          <el-form-item v-if="dt.action === 'use'" :label="`领用数量（${dt.row.unit}）`"><el-input-number id="rsp-use-qty" v-model="dt.qty" :min="0" :max="Number(dt.row.remainingQty)" :precision="4" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item :label="ACTIONS[dt.action].reason"><el-input id="rsp-reason" v-model="dt.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
          <el-form-item v-if="dt.action === 'destroy'" label="签批密码"><el-input id="rsp-password" v-model="dt.password" type="password" show-password autocomplete="current-password" /></el-form-item>
        </el-form>
      </template>
      <template #footer>
        <template v-if="dt.action">
          <el-button @click="dt.action = ''">返回</el-button>
          <el-button type="primary" :loading="dt.saving" @click="submit">{{ ACTIONS[dt.action].button }}</el-button>
        </template>
        <template v-else>
          <el-button @click="dt.visible = false">关闭</el-button>
          <template v-if="dt.row && !dt.row.voided && dt.row.status === 'HELD'">
            <el-button @click="print([dt.row])">打印标签</el-button>
            <template v-if="isQa">
              <el-button v-if="Number(dt.row.remainingQty) === Number(dt.row.qty)" @click="start('void')">作废</el-button>
              <el-button v-if="dt.row.expired" @click="start('destroy')">销毁</el-button>
              <el-button type="primary" @click="start('use')">领用</el-button>
            </template>
          </template>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import BatchNo from './BatchNo.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import RawSampleDialog from './RawSampleDialog.vue'
import StatusTag from './StatusTag.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'

const ACTIONS = {
  use: { reason: '领用原因', button: '确认领用', done: '已登记领用' },
  destroy: { reason: '销毁方式和监督人', button: '签批销毁', done: '留样已销毁' },
  void: { reason: '作废原因（数量退回原来的仓）', button: '确认作废', done: '留样已作废，数量已退回库存' }
}
const auth = useAuth()
const isQa = computed(() => auth.hasAny('QA', 'QSO'))
const narrow = window.matchMedia('(max-width: 768px)').matches

const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/key-materials/samples') })
const load = () => loader.run()
onMounted(load)

const dialog = ref(null)
const limit = ref(10)
const onlyExpired = ref(false)
const expiredCount = computed(() => (data.value?.rows || []).filter((r) => r.expired).length)
const pt = usePaged(computed(() => data.value?.rows || []), { match: textMatch('batchNo', 'extBatchNo', 'sampleNo', 'itemCode', 'itemName', 'location'), extra: (r) => !onlyExpired.value || r.expired })
const printable = computed(() => pt.paged.value.filter((r) => !r.voided && r.status === 'HELD'))
const print = (rows) => window.open(`/raw-sample-labels?batches=${rows.map((r) => r.batchId).join(',')}`, '_blank')

const dt = reactive({ visible: false, saving: false, row: null, action: '', qty: null, reason: '', password: '' })
function show(row) {
  Object.assign(dt, { visible: true, saving: false, row, action: '' })
}
function start(action) {
  Object.assign(dt, { action, qty: null, reason: '', password: '' })
}
async function submit() {
  if (dt.action === 'use' && !(dt.qty > 0)) return ElMessage.warning('请填写领用数量')
  if (!dt.reason.trim()) return ElMessage.warning(`请填写${ACTIONS[dt.action].reason}`)
  if (dt.action === 'destroy' && !dt.password) return ElMessage.warning('请输入签批密码')
  dt.saving = true
  try {
    const { qty, reason, password } = dt
    dt.row = await http.post(`/key-materials/batches/${dt.row.batchId}/samples/${dt.row.id}/${dt.action}`, { qty, reason, password })
    ElMessage.success(ACTIONS[dt.action].done)
    dt.action = ''
    load()
  } finally {
    dt.saving = false
  }
}
</script>

<style scoped>
.rsp { display: grid; gap: 12px; }
.title { margin: 0; padding: 12px 16px 0; font-size: 15px; }
.sub { margin: 2px 16px 6px; }
.link { color: var(--el-color-primary); margin-left: 6px; }
.warn { color: var(--el-color-warning); }
</style>
