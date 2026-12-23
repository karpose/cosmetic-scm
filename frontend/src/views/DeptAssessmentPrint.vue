<template>
  <div class="print-page">
    <div class="bar no-print">
      <b>部门责任制评估报告</b>
      <el-button type="primary" :icon="Printer" :disabled="!d" @click="print">打印</el-button>
      <el-button @click="$router.back()">返回</el-button>
    </div>
    <p v-if="error" class="no-print err">{{ error }}</p>
    <article v-if="d" class="doc">
      <p v-if="d.state === 'VOIDED'" class="draft">已作废：{{ d.voidReason }}</p>
      <h1>部门落实质量安全责任制评估报告</h1>
      <p class="sub">质量安全负责人评估，报告法定代表人</p>
      <table class="meta">
        <tbody>
          <tr><th>评估编号</th><td>{{ d.assessNo }}</td><th>评估日期</th><td>{{ d.assessedOn }}</td></tr>
          <tr><th>评估期</th><td>{{ d.periodFrom }} 至 {{ d.periodTo }}</td><th>评估人</th><td>{{ d.qsoName }}（质量安全负责人）</td></tr>
        </tbody>
      </table>
      <h2>各部门评估结果</h2>
      <table>
        <thead><tr><th style="width:22%">部门和职责</th><th style="width:10%">落实情况</th><th>风险和问题</th><th>整改措施</th></tr></thead>
        <tbody>
          <tr v-for="l in d.lines" :key="l.departmentId">
            <td><b>{{ l.deptName }}</b><template v-if="l.headName">（{{ l.headName }}）</template><div class="text">{{ l.duties }}</div></td>
            <td>{{ l.resultLabel }}</td><td class="text">{{ l.risks }}</td><td class="text">{{ l.measures || '—' }}</td>
          </tr>
        </tbody>
      </table>
      <h2>总体评价和建议</h2>
      <p class="text">{{ d.summary }}</p>
      <h2>签字</h2>
      <table class="meta sign">
        <tbody>
          <tr><th>质量安全负责人</th><td>{{ d.qsoName }}　{{ d.submittedBy }} 于 {{ fmtTime(d.submittedAt) }} 在系统签批提交</td></tr>
          <tr><th>法定代表人（或被委托人）批示意见</th><td class="text">{{ d.receiverOpinion }}</td></tr>
          <tr><th>签收人 / 日期</th><td><template v-if="d.receivedOn">{{ d.receiverTitle }} {{ d.receiverName }}　{{ d.receivedOn }}{{ d.receiptOnline ? ' 在系统签收' : ' 在纸质报告上签字' }}</template></td></tr>
        </tbody>
      </table>
      <p class="foot">打印时间 {{ printedAt }}。</p>
    </article>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import { fmtTime } from '../utils/format'

const route = useRoute()
const d = ref(null)
const error = ref('')
const printedAt = new Date().toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0, 16)

const pageStyle = document.createElement('style')
pageStyle.textContent = '@page { size: A4 portrait; margin: 12mm; }'
document.head.appendChild(pageStyle)
onUnmounted(() => pageStyle.remove())
const print = () => window.print()

onMounted(async () => {
  try {
    d.value = await http.get(`/qso/dept-assessments/${route.query.id}`, { silent: true })
    document.title = `部门责任制评估报告 ${d.value.assessNo}`
  } catch (e) {
    error.value = e.message
  }
})
</script>

<style scoped>
.print-page { min-height: 100%; padding: 16px; box-sizing: border-box; }
.bar { display: flex; gap: 12px; align-items: center; margin-bottom: 14px; }
.err { color: var(--el-color-danger); }
/* 纸面样式：白底黑字，屏幕上看到的就是打印出来的样子 */
.doc { background: #fff; color: #111; padding: 18px; max-width: 900px; font-size: 12px; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; border-radius: 6px; }
h1 { font-size: 18px; margin: 0 0 4px; text-align: center; }
.sub { text-align: center; margin: 0 0 12px; color: #444; }
h2 { font-size: 13px; margin: 14px 0 6px; }
table { width: 100%; border-collapse: collapse; }
th, td { border: 1px solid #999; padding: 4px 6px; text-align: left; vertical-align: top; }
th { background: #f0f0f0; font-weight: 600; }
.meta th { width: 15%; }
.draft { margin: 0 0 8px; padding: 4px 8px; border: 2px solid #111; font-weight: 600; text-align: center; }
.text { white-space: pre-wrap; overflow-wrap: anywhere; margin: 0; }
.sign td { height: 56px; }
.foot { margin: 10px 0 0; color: #555; font-size: 11px; }
@media print {
  .no-print { display: none !important; }
  .print-page { padding: 0; }
  .doc { padding: 0; max-width: none; border-radius: 0; }
  tr { break-inside: avoid; }
  h2 { break-after: avoid; }
}
</style>

<style>
@media print {
  body::before { display: none !important; }
  body { background: #fff !important; }
}
</style>
