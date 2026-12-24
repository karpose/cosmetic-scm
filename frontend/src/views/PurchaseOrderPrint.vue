<template>
  <div class="print-page">
    <div class="bar no-print">
      <b>采购单</b>
      <el-button type="primary" :icon="Printer" :disabled="!doc" @click="print">打印 / 另存 PDF</el-button>
      <el-button @click="$router.back()">返回</el-button>
      <span v-if="doc?.unpriced" class="err">有物料没填单价，发给供应商前请先补上</span>
    </div>
    <p v-if="error" class="no-print err">{{ error }}</p>
    <article v-if="doc" class="doc">
      <h1>采购单</h1>
      <table class="meta">
        <tbody>
          <tr><th>采购单号</th><td class="mono">{{ doc.poNo }}（第 {{ doc.revisionNo }} 版）</td><th>下单日期</th><td class="mono">{{ doc.orderDate }}</td></tr>
          <tr><th>供应商</th><td>{{ doc.supplierName }}</td><th>要求到货日</th><td class="mono">{{ doc.expectedDate || '双方另行确认' }}</td></tr>
          <tr><th>联系人</th><td>{{ doc.supplierContact || '—' }}</td><th>税号</th><td class="mono">{{ doc.supplierTaxId || '—' }}</td></tr>
          <tr><th>地址</th><td colspan="3">{{ doc.supplierAddress || '—' }}</td></tr>
        </tbody>
      </table>
      <p v-if="doc.revisionNo > 1" class="rev">这是第 {{ doc.revisionNo }} 版（{{ doc.revisedAt.slice(0, 10) }}），以前各版作废。</p>
      <table>
        <thead><tr><th class="r">序号</th><th>物料</th><th>生产企业</th><th>验收标准</th><th class="r">数量</th><th class="r">含税单价</th><th class="r">税率</th><th class="r">含税金额</th></tr></thead>
        <tbody>
          <tr v-for="(l, i) in doc.lines" :key="l.lineNo">
            <td class="r mono">{{ i + 1 }}</td>
            <td>{{ l.itemName }}<div class="mono sub">{{ l.itemCode }}</div></td>
            <td>{{ l.makerName || '—' }}</td>
            <td>{{ l.specText || '—' }}</td>
            <td class="r mono">{{ fmtQty(l.qty) }} {{ l.unit }}</td>
            <td class="r mono">{{ l.unitPrice == null ? '待定' : fmtQty(l.unitPrice) }}</td>
            <td class="r mono">{{ l.taxRate == null ? '—' : `${fmtQty(l.taxRate)}%` }}</td>
            <td class="r mono">{{ l.amount == null ? '待定' : fmtMoney(l.amount) }}</td>
          </tr>
          <tr><th colspan="7" class="r">含税合计{{ doc.unpriced ? '（不含单价待定的物料）' : '' }}</th><td class="r mono"><b>{{ fmtMoney(doc.totalAmount) }}</b></td></tr>
        </tbody>
      </table>
      <table class="sign">
        <tbody>
          <tr>
            <td><b>需方（盖章 / 签字）：</b><div class="sig-space">下单：{{ doc.createdBy }}<template v-if="doc.approvedBy">　审批：{{ doc.approvedBy }}（{{ doc.approvedAt.slice(0, 10) }}）</template></div><div>日期：____ 年 __ 月 __ 日</div></td>
            <td><b>供方（盖章 / 签字）：</b><div class="sig-space">请核对物料、数量、单价和到货日，确认后盖章回传。</div><div>日期：____ 年 __ 月 __ 日</div></td>
          </tr>
        </tbody>
      </table>
      <p class="foot">打印时间 {{ printedAt }}。双方的质量责任和其他条款以采购合同为准。</p>
    </article>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import { fmtMoney, fmtQty } from '../utils/format'

const route = useRoute()
const doc = ref(null)
const error = ref('')
const printedAt = new Date().toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0, 16)

const pageStyle = document.createElement('style')
pageStyle.textContent = '@page { size: A4 portrait; margin: 12mm; }'
document.head.appendChild(pageStyle)
onUnmounted(() => pageStyle.remove())
const print = () => window.print()

onMounted(async () => {
  const id = String(route.query.id || '')
  if (!/^[1-9]\d*$/.test(id)) {
    error.value = '缺少采购单参数，请从采购入库页打开'
    return
  }
  try {
    doc.value = await http.get(`/purchase-orders/${id}/print`, { silent: true })
  } catch (e) {
    error.value = e.message
  }
})
</script>

<style scoped>
.print-page { min-height: 100%; padding: 16px; box-sizing: border-box; }
.bar { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; margin-bottom: 14px; }
.err { color: var(--el-color-danger); }
.doc { background: #fff; color: #111; padding: 20px; max-width: 900px; font-size: 12px; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; border-radius: 6px; overflow-x: auto; }
h1 { font-size: 18px; margin: 0 0 14px; text-align: center; }
table { width: 100%; border-collapse: collapse; margin-bottom: 12px; }
th, td { border: 1px solid #999; padding: 5px 7px; text-align: left; vertical-align: top; }
th { background: #f3f3f3; font-weight: 600; }
.meta th { width: 14%; }
.r { text-align: right; }
.sub, .foot { color: #555; font-size: 11px; }
.rev { margin: 0 0 10px; }
.sign { margin-top: 18px; }
.sign td { width: 50%; padding: 10px 12px; }
.sig-space { min-height: 44px; margin-top: 8px; color: #444; }
.foot { margin: 10px 0 0; }
@media print {
  .no-print { display: none !important; }
  .print-page { padding: 0; }
  .doc { padding: 0; max-width: none; border-radius: 0; overflow: visible; }
  tr { break-inside: avoid; }
}
</style>

<style>
@media print {
  body::before { display: none !important; }
  body { background: #fff !important; }
}
</style>
