<template>
  <div class="print-page">
    <div class="bar no-print">
      <b>{{ title }}</b>
      <el-button type="primary" :icon="Printer" :disabled="!doc" @click="print">打印 / 另存 PDF</el-button>
      <el-button @click="$router.back()">返回</el-button>
    </div>
    <p v-if="error" class="no-print err">{{ error }}</p>
    <article v-if="doc" class="doc">
      <h1>{{ title }}</h1>
      <table class="meta">
        <tbody>
          <tr><th>委托单号</th><td class="mono">{{ doc.moNo }}（第 {{ doc.revisionNo }} 版）</td><th>下单日期</th><td class="mono">{{ doc.orderDate }}</td></tr>
          <tr><th>受托生产企业</th><td>{{ doc.factoryName }}</td><th>生产许可证</th><td class="mono">{{ doc.licenseNo || '—' }}</td></tr>
          <tr><th>联系人</th><td>{{ doc.factoryContact || '—' }}</td><th>计划完工</th><td class="mono">{{ doc.plannedDate }}</td></tr>
          <tr><th>地址</th><td colspan="3">{{ doc.factoryAddress || '—' }}</td></tr>
        </tbody>
      </table>
      <p v-if="doc.revisionNo > 1" class="rev">这是第 {{ doc.revisionNo }} 版（{{ doc.revisedAt.slice(0, 10) }}），以前各版作废。</p>
      <table class="meta">
        <tbody>
          <tr><th>{{ bulk ? '半成品' : '产品' }}</th><td>{{ doc.fgName }}<div class="mono sub">{{ doc.fgCode }}<template v-if="bulk"> · 用于 {{ doc.productName }}</template></div></td><th>计划数量</th><td class="mono"><b>{{ fmtQty(doc.plannedQty) }}</b> {{ doc.unit }}</td></tr>
          <tr><th>委托的工序</th><td>{{ doc.stageLabel }}</td><th>{{ bulk ? '使用期限' : '净含量' }}</th><td class="mono">{{ bulk ? `配制后 ${doc.shelfDays} 天内灌装` : doc.netContent == null ? '—' : `${fmtQty(doc.netContent)} g` }}</td></tr>
          <tr v-if="doc.shelfFrom"><th>成品有效期</th><td colspan="3">从{{ SHELF_FROM[doc.shelfFrom] }}算{{ doc.shelfMonths ? `，${doc.shelfMonths} 个月` : '' }}；标签照此标注</td></tr>
          <tr><th>注册证 / 备案编号</th><td class="mono">{{ doc.filingNo || '—' }}</td><th>配方版本</th><td class="mono">{{ doc.formulaVersionNo == null ? '—' : `V${doc.formulaVersionNo}` }}</td></tr>
          <tr><th>质量标准</th><td>{{ doc.specText || '—' }}</td><th>依据合同</th><td class="mono">{{ doc.contractNo || '—' }}</td></tr>
          <tr v-if="doc.processingUnitFee != null"><th>加工费</th><td class="mono" colspan="3">{{ fmtQty(doc.processingUnitFee) }} 元 / {{ doc.unit }}（含税，税率 {{ fmtQty(doc.processingTaxRate) }}%），按计划数量合计 {{ fmtMoney(doc.processingAmount) }}</td></tr>
        </tbody>
      </table>
      <table v-if="doc.rework" class="meta">
        <tbody>
          <tr><th>返工的批次</th><td class="mono">{{ doc.rework.batchNo }}<template v-if="doc.rework.extBatchNo"> / {{ doc.rework.extBatchNo }}</template></td><th>返工控制文件</th><td class="mono">{{ doc.rework.docNo }}</td></tr>
          <tr><th>生产日期</th><td class="mono">{{ doc.rework.mfgDate }}</td><th>有效期至</th><td class="mono">{{ doc.rework.expDate }}（返工后沿用）</td></tr>
          <tr><th>不合格原因</th><td colspan="3">{{ doc.rework.reason }}</td></tr>
          <tr><th>返工方案</th><td colspan="3" style="white-space:pre-wrap">{{ doc.rework.plan }}</td></tr>
        </tbody>
      </table>
      <p v-if="doc.materialsHidden" class="no-print err">当前账号不能看配方用量，打印稿里没有物料清单。要发给受托厂的请由生产或管理员账号打印。</p>
      <table v-else>
        <thead><tr><th class="r">序号</th><th>物料</th><th>谁提供</th><th class="r">按计划数量的理论用量</th></tr></thead>
        <tbody>
          <tr v-for="(m, i) in doc.materials" :key="m.itemCode">
            <td class="r mono">{{ i + 1 }}</td><td>{{ m.itemName }}<div class="mono sub">{{ m.itemCode }}</div></td><td>{{ m.supplyMode }}</td><td class="r mono">{{ Number(m.requiredQty) > 0 ? `${fmtQty(m.requiredQty)} ${m.unit}` : '按需' }}</td>
          </tr>
        </tbody>
      </table>
      <table class="sign">
        <tbody>
          <tr>
            <td><b>委托方（盖章 / 签字）：</b><div class="sig-space">下单：{{ doc.createdBy }}<template v-if="doc.approvedBy">　审批：{{ doc.approvedBy }}（{{ doc.approvedAt.slice(0, 10) }}）</template></div><div>日期：____ 年 __ 月 __ 日</div></td>
            <td><b>受托方（盖章 / 签字）：</b><div class="sig-space">请核对产品、数量、完工日期和物料，确认后盖章回传。</div><div>日期：____ 年 __ 月 __ 日</div></td>
          </tr>
        </tbody>
      </table>
      <p class="foot">打印时间 {{ printedAt }}。双方的质量责任和其他条款以委托生产合同为准。</p>
    </article>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import { SHELF_FROM, fmtMoney, fmtQty } from '../utils/format'

const route = useRoute()
const doc = ref(null)
const title = computed(() => (doc.value?.rework ? '委托返工单' : '委托生产单'))
// 只配制料体的单子做的是半成品
const bulk = computed(() => doc.value?.stage === 'BULK')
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
    error.value = '缺少委托单参数，请从生产与委托页打开'
    return
  }
  try {
    doc.value = await http.get(`/mfg-orders/${id}/print`, { silent: true })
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
