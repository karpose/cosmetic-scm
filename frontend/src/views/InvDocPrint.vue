<template>
  <div class="print-page">
    <div class="bar no-print">
      <el-button size="small" @click="$router.back()">返回</el-button>
      <el-button type="primary" size="small" :icon="Printer" :disabled="!doc" @click="print">打印单据</el-button>
    </div>

    <div v-if="error" class="no-print err">{{ error }}</div>
    <div v-else-if="!doc" class="no-print muted">正在加载单据…</div>

    <div v-else class="sheet">
      <div class="doc-header">
        <h1>{{ titleOf(doc.docType) }}</h1>
        <div class="sub">
          <span>单号：<b class="mono">{{ doc.docNo }}</b></span>
          <span>状态：<b>{{ doc.statusLabel }}</b></span>
          <span>制单时间：<span class="mono">{{ fmtTime(doc.createdAt) }}</span></span>
        </div>
      </div>

      <table class="meta">
        <tbody>
          <tr>
            <th>{{ doc.docType === 'TRANSFER' ? '调出仓库' : '作业仓库' }}</th>
            <td>{{ doc.fromWarehouseName || '—' }}</td>
            <th>{{ doc.docType === 'TRANSFER' ? '调入仓库' : '经办人' }}</th>
            <td>{{ doc.docType === 'TRANSFER' ? (doc.toWarehouseName || '—') : doc.createdBy }}</td>
          </tr>
          <tr v-if="doc.docType === 'TRANSFER'">
            <th>经办人</th>
            <td>{{ doc.createdBy }}</td>
            <th>原因说明</th>
            <td>{{ doc.reason || '—' }}</td>
          </tr>
          <tr v-else>
            <th>原因 / 说明</th>
            <td colspan="3">{{ doc.reason || '—' }}</td>
          </tr>
          <tr v-if="doc.docType === 'SCRAP'">
            <th>销毁方式</th>
            <td>{{ doc.disposalMethod || '—' }}</td>
            <th>监销人</th>
            <td>{{ doc.witnessName || '—' }}</td>
          </tr>
          <tr v-if="doc.signedByName || doc.approvedBy">
            <th>{{ doc.docType === 'SCRAP' ? '质量签批人' : '复核人' }}</th>
            <td>{{ doc.signedByName || doc.approvedBy || '—' }}</td>
            <th>{{ doc.docType === 'SCRAP' ? '签批时间' : '复核时间' }}</th>
            <td class="mono">{{ fmtTime(doc.approvedAt || doc.createdAt) }}</td>
          </tr>
          <tr v-if="doc.rejectReason">
            <th>驳回原因</th>
            <td colspan="3">{{ doc.rejectReason }}</td>
          </tr>
        </tbody>
      </table>

      <table class="lines">
        <thead>
          <tr>
            <th style="width:44px">序号</th>
            <th>物料编码</th>
            <th>物料名称</th>
            <th>批号</th>
            <th v-if="doc.docType === 'ADJUST'" class="num">账面数量</th>
            <th v-if="doc.docType === 'ADJUST'" class="num">实盘数量</th>
            <th class="num">{{ doc.docType === 'ADJUST' ? '盈亏差异' : '数量' }}</th>
            <th>单位</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(l, idx) in doc.lines" :key="`${l.batchId}-${idx}`">
            <td class="center">{{ idx + 1 }}</td>
            <td class="mono">{{ l.itemCode }}</td>
            <td>{{ l.itemName }}</td>
            <td class="mono">{{ l.batchNo }}</td>
            <td v-if="doc.docType === 'ADJUST'" class="num mono">{{ fmtQty(l.bookQty) }}</td>
            <td v-if="doc.docType === 'ADJUST'" class="num mono">{{ fmtQty(Number(l.bookQty || 0) + Number(l.qty || 0)) }}</td>
            <td class="num mono">{{ doc.docType === 'ADJUST' && Number(l.qty) > 0 ? '+' : '' }}{{ fmtQty(l.qty) }}</td>
            <td>{{ l.unit }}</td>
          </tr>
        </tbody>
      </table>

      <div class="signs">
        <div>制单 / 仓管签字：_________________</div>
        <div v-if="doc.docType === 'TRANSFER'">收货仓签收：_________________</div>
        <div v-else-if="doc.docType === 'SCRAP'">监销人签字：_________________</div>
        <div v-else>财务 / 质量复核：_________________</div>
        <div>日期：____ 年 __ 月 __ 日</div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import { fmtQty, fmtTime } from '../utils/format'

const route = useRoute()
const doc = ref(null)
const error = ref('')

const titleOf = (t) => ({ TRANSFER: '仓间调拨单', ADJUST: '库存盘点调整单', SCRAP: '不合格品报废销毁单' }[t] || '库存作业单')
const print = () => window.print()

onMounted(async () => {
  const id = route.query.id
  if (!id) {
    error.value = '缺少单据 ID'
    return
  }
  try {
    doc.value = await http.get(`/inventory-docs/${id}`)
  } catch (e) {
    error.value = e.message || '加载失败'
  }
})
</script>

<style scoped>
.print-page { padding: 16px; min-height: 100vh; background: #fff; color: #111; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; }
.bar { display: flex; gap: 10px; margin-bottom: 16px; padding-bottom: 12px; border-bottom: 1px solid #e5e7eb; }
.err { color: #dc2626; }
.sheet { max-width: 210mm; margin: 0 auto; }
.doc-header { text-align: center; margin-bottom: 14px; }
.doc-header h1 { font-size: 20px; margin: 0 0 8px; letter-spacing: 0.08em; }
.sub { display: flex; justify-content: space-between; font-size: 12px; color: #333; flex-wrap: wrap; gap: 8px; }
table { width: 100%; border-collapse: collapse; margin-bottom: 14px; font-size: 12px; }
th, td { border: 1px solid #333; padding: 6px 8px; text-align: left; }
.meta th { width: 14%; background: #f8fafc; font-weight: 600; }
.meta td { width: 36%; }
.lines th { background: #f1f5f9; font-weight: 600; }
.num { text-align: right; }
.center { text-align: center; }
.mono { font-family: "SF Mono", Menlo, Consolas, monospace; }
.signs { display: flex; justify-content: space-between; flex-wrap: wrap; gap: 16px; margin-top: 32px; font-size: 12px; }
@media print {
  .no-print { display: none !important; }
  .print-page { padding: 0; }
  @page { size: A4; margin: 12mm; }
}
</style>
