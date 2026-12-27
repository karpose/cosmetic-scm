<template>
  <div class="print-page">
    <div class="no-print bar">
      <el-button @click="$router.back()">返回</el-button>
      <el-button type="primary" :disabled="!coa" @click="doPrint">打印 / 导出 PDF</el-button>
    </div>

    <div v-if="err" class="err">{{ err }}</div>
    <div v-else-if="coa" class="sheet">
      <h1 class="title">化妆品成品出厂检验报告（COA）</h1>
      <p class="sub">Certificate of Analysis · 依据《化妆品生产质量管理规范》出厂放行记录生成</p>

      <table class="meta">
        <tbody>
          <tr>
            <th>产品名称</th><td>{{ coa.itemName }}</td>
            <th>产品编码</th><td class="mono">{{ coa.itemCode }}</td>
          </tr>
          <tr>
            <th>生产批号</th><td class="mono"><b>{{ coa.batchNo }}</b></td>
            <th>外部/工厂批号</th><td class="mono">{{ coa.extBatchNo || '—' }}</td>
          </tr>
          <tr>
            <th>注册/备案号</th><td class="mono">{{ coa.filingNo || '—' }}</td>
            <th>净含量</th><td>{{ coa.netContent || '—' }}</td>
          </tr>
          <tr>
            <th>生产日期</th><td>{{ coa.mfgDate || '—' }}</td>
            <th>有效期限至</th><td>{{ coa.expDate || '—' }}</td>
          </tr>
          <tr>
            <th>检验依据标准</th><td class="mono">{{ coa.specNo }}（V{{ coa.specVersion }}）</td>
            <th>检验单号</th><td class="mono">{{ coa.inspectionNo }}</td>
          </tr>
          <tr>
            <th>检验日期</th><td>{{ coa.inspectedDate || '—' }}</td>
            <th>检验员 / 批次状态</th><td>{{ coa.inspector || '—' }} · {{ coa.batchStatusLabel }}</td>
          </tr>
        </tbody>
      </table>

      <h3>检验项目与结果</h3>
      <table class="lines">
        <thead>
          <tr>
            <th style="width:52px">序号</th>
            <th>检验项目</th>
            <th>检验方法</th>
            <th>标准限度</th>
            <th>实测结果</th>
            <th style="width:90px">检验来源</th>
            <th style="width:76px">判定</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="l in coa.lines" :key="l.lineNo">
            <td class="center">{{ l.lineNo }}</td>
            <td>{{ l.name }}<span v-if="l.factoryTest" class="badge">出厂必检</span></td>
            <td>{{ l.method || '—' }}</td>
            <td>{{ l.limits }}</td>
            <td class="mono">{{ l.result }}</td>
            <td class="center">{{ l.sourceLabel }}</td>
            <td class="center" :class="l.passed ? 'ok' : 'fail'">{{ l.passed ? '合格' : '不合格' }}</td>
          </tr>
        </tbody>
      </table>

      <div class="conclusion">
        <b>检验结论：</b>
        <span :class="coa.passed ? 'ok' : 'fail'">{{ coa.passed ? '本批次产品经检验符合规定标准，准予出厂放行。' : '本批次检验存在不合格项，禁止出厂放行。' }}</span>
      </div>

      <div class="signs">
        <div>检验人：{{ coa.inspector || '________' }}</div>
        <div>质量安全负责人（放行签批）：{{ coa.releasedBy || '待签批' }}</div>
        <div>放行时间：{{ coa.releasedAt ? fmtTime(coa.releasedAt) : '—' }}</div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import http from '../api'
import { fmtTime } from '../utils/format'

const route = useRoute()
const coa = ref(null)
const err = ref('')

onMounted(async () => {
  const id = route.query.batchId
  if (!id) {
    err.value = '缺少批次参数 batchId'
    return
  }
  try {
    coa.value = await http.get(`/quality/batches/${id}/coa`)
  } catch (e) {
    err.value = e?.message || '无法加载 COA 报告'
  }
})

const doPrint = () => window.print()
</script>

<style scoped>
.print-page { max-width: 900px; margin: 0 auto; padding: 20px; background: #fff; color: #111; }
.bar { display: flex; justify-content: space-between; margin-bottom: 16px; }
.sheet { border: 1px solid #d0d7de; padding: 28px 32px; }
.title { text-align: center; margin: 0 0 4px; font-size: 22px; letter-spacing: 1px; }
.sub { text-align: center; margin: 0 0 20px; color: #555; font-size: 12px; }
table { width: 100%; border-collapse: collapse; margin-bottom: 16px; font-size: 13px; }
th, td { border: 1px solid #bbb; padding: 7px 9px; text-align: left; }
.meta th { width: 15%; background: #f6f8fa; font-weight: 600; }
.meta td { width: 35%; }
.lines th { background: #f6f8fa; text-align: center; }
.center { text-align: center; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.badge { margin-left: 6px; padding: 1px 4px; font-size: 11px; border: 1px solid #888; border-radius: 3px; }
.ok { color: #1a7f37; font-weight: 600; }
.fail { color: #cf222e; font-weight: 600; }
.conclusion { padding: 10px 12px; background: #f6f8fa; border: 1px solid #bbb; margin-bottom: 24px; font-size: 14px; }
.signs { display: flex; justify-content: space-between; gap: 16px; padding-top: 12px; border-top: 1px dashed #aaa; font-size: 13px; }
.err { color: #cf222e; padding: 24px; text-align: center; }
@media print {
  .no-print { display: none !important; }
  .print-page { padding: 0; max-width: none; }
  .sheet { border: none; padding: 0; }
}
</style>
