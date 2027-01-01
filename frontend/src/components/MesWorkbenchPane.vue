<template>
  <div class="wb">
    <div v-if="data" class="kpi-grid">
      <div class="kpi-card">
        <div class="muted small">在制自产工单</div>
        <div class="kpi-val mono">{{ data.activeOrders.length }}</div>
      </div>
      <div class="kpi-card" :class="{ warn: data.pendingReviewTotal > 0 }">
        <div class="muted small">待复核关键工序</div>
        <div class="kpi-val mono">{{ data.pendingReviewTotal }}</div>
      </div>
      <div class="kpi-card" :class="{ warn: data.pendingCorrectionTotal > 0 }">
        <div class="muted small">待审批记录划改</div>
        <div class="kpi-val mono">{{ data.pendingCorrectionTotal }}</div>
      </div>
      <div class="kpi-card" :class="{ warn: data.scrapPendingClearanceTotal > 0 }">
        <div class="muted small">报废待清场工单</div>
        <div class="kpi-val mono">{{ data.scrapPendingClearanceTotal }}</div>
      </div>
    </div>

    <el-card shadow="never">
      <template #header>
        <div class="ph">
          <b>生产区域占用看板</b>
          <div class="toolbar">
            <ExportButton report="batch-records" label="导出批记录台账" />
            <ExportButton report="ipc-exceptions" label="导出IPC异常" />
            <el-button size="small" :loading="loading" @click="load">刷新</el-button>
          </div>
        </div>
      </template>
      <div v-if="data?.areas?.length" class="area-grid">
        <div v-for="a in data.areas" :key="a.id" class="area-card" :class="{ busy: !!a.usedBy, off: !a.active }">
          <div class="area-h">
            <b>{{ a.name }}</b>
            <el-tag size="small" :type="!a.active ? 'info' : a.usedBy ? 'warning' : 'success'" disable-transitions>
              {{ !a.active ? '停用' : a.usedBy ? '占用中' : '空闲' }}
            </el-tag>
          </div>
          <div v-if="a.usedBy" class="small mono">在制 {{ a.usedBy }}</div>
          <div v-else class="small muted">可安排开工前清场</div>
          <div v-if="a.storageAreaName" class="muted small">环境监测：{{ a.storageAreaName }}</div>
        </div>
      </div>
      <el-empty v-else description="暂无生产区域，请先到配方与工艺路线页登记" :image-size="50" />
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="ph">
          <b>在制自产工单执行队列</b>
          <span class="muted small">点击“进入批记录”即可清场、称量复核、逐道执行或复核关键工序</span>
        </div>
      </template>
      <el-table :data="data?.activeOrders || []" v-loading="loading" size="small" empty-text="当前没有在制的自产工单">
        <el-table-column label="生产单" width="160">
          <template #default="{ row }">
            <span class="mono">{{ row.moNo }}</span>
            <div class="muted small mono" :class="{ bad: row.overdue }">{{ row.plannedDate }}{{ row.overdue ? ' · 已超期' : '' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="成品" min-width="160">
          <template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }} · 计划 {{ fmtQty(row.plannedQty) }} {{ row.unit }}</div></template>
        </el-table-column>
        <el-table-column label="区域 / 清场" width="150">
          <template #default="{ row }">
            <div>{{ row.areaName || '未清场' }}</div>
            <div class="small">
              <el-tag size="small" :type="row.beforeCleared ? 'success' : 'warning'" disable-transitions>开前{{ row.beforeCleared ? '✓' : '待' }}</el-tag>
              <el-tag size="small" :type="row.afterCleared ? 'success' : 'info'" disable-transitions style="margin-left:4px">完后{{ row.afterCleared ? '✓' : '待' }}</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="工序进度" width="140">
          <template #default="{ row }">
            <span class="mono">{{ row.doneSteps }} / {{ row.totalSteps }}</span>
            <div v-if="row.pendingReviewSteps > 0" class="warn small">待复核 {{ row.pendingReviewSteps }} 道</div>
            <div v-if="row.pendingCorrections > 0" class="warn small">待批划改 {{ row.pendingCorrections }} 条</div>
            <div v-if="row.materialProblemCount > 0" class="bad small">异常物料 {{ row.materialProblemCount }} 批</div>
          </template>
        </el-table-column>
        <el-table-column prop="nextAction" label="下一步动作" min-width="170" />
        <el-table-column label="" width="120" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="primary" @click="$emit('open-order', row.moId)">进入批记录</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import http from '../api'
import ExportButton from './ExportButton.vue'
import { fmtQty } from '../utils/format'

defineEmits(['open-order'])
const data = ref(null)
const loading = ref(false)
async function load() {
  loading.value = true
  try {
    data.value = await http.get('/mes/workbench')
  } finally {
    loading.value = false
  }
}
defineExpose({ load })
onMounted(load)
</script>

<style scoped>
.wb { display: grid; gap: 14px; }
.ph { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 12px; }
.kpi-card { padding: 12px 16px; border-radius: 12px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; }
.kpi-card.warn { border-color: var(--el-color-warning-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
.area-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(210px, 1fr)); gap: 10px; }
.area-card { padding: 10px 12px; border-radius: 10px; border: 1px solid var(--lg-stroke); background: var(--lg-fill); display: grid; gap: 4px; }
.area-card.busy { border-color: var(--el-color-warning-light-5); }
.area-card.off { opacity: 0.65; }
.area-h { display: flex; justify-content: space-between; align-items: center; gap: 6px; }
.bad { color: var(--el-color-danger); }
.warn { color: var(--el-color-warning); }
</style>
