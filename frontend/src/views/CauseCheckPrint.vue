<template>
  <div class="print-page">
    <div class="bar no-print">
      <b>有因启动自查报告</b>
      <el-button type="primary" :icon="Printer" :disabled="!d" @click="print">打印</el-button>
      <el-button @click="$router.back()">返回</el-button>
    </div>
    <p v-if="error" class="no-print err">{{ error }}</p>
    <article v-if="d" class="doc">
      <p v-if="d.status === 'CANCELLED'" class="draft">已作废：{{ d.cancelReason }}</p>
      <p v-else-if="!d.approvedBy" class="draft">草稿，未经质量安全负责人批准</p>
      <h1>有因启动自查报告</h1>
      <table class="meta">
        <tbody>
          <tr><th>编号</th><td>{{ d.checkNo }}</td><th>获知日期</th><td>{{ d.happenedOn }}</td></tr>
          <tr><th>产品 / 批号</th><td>{{ d.itemName || '—' }} {{ d.batchNo }}</td><th>状态</th><td>{{ d.statusLabel }}</td></tr>
          <tr><th>启动原因</th><td colspan="3">{{ d.causeLabel }}{{ d.causeRef ? `（${d.causeRef}）` : '' }}</td></tr>
          <tr v-if="d.complaints.length"><th>关联投诉</th><td colspan="3">{{ d.complaints.map((x) => `${x.complaintNo}（${x.severityLabel}）`).join('、') }}</td></tr>
        </tbody>
      </table>
      <template v-for="s in sections" :key="s[0]"><h2>{{ s[0] }}</h2><p class="text">{{ s[1] }}</p></template>
      <template v-if="d.capas.length">
        <h2>整改跟踪（CAPA）</h2>
        <table><thead><tr><th>编号</th><th>措施</th><th>负责人</th><th>期限</th><th>状态</th></tr></thead>
          <tbody><tr v-for="x in d.capas" :key="x.id"><td>{{ x.capaNo }}</td><td>{{ x.description }}</td><td>{{ x.owner }}</td><td>{{ x.dueDate }}</td><td>{{ x.statusLabel }}</td></tr></tbody></table>
      </template>
      <h2>批准、报告和报送</h2>
      <table class="meta sign">
        <tbody>
          <tr><th>提交人</th><td><template v-if="d.submittedBy">{{ d.submittedBy }}　{{ fmtTime(d.submittedAt) }}</template></td></tr>
          <tr><th>质量安全负责人批准</th><td><template v-if="d.approvedBy">{{ d.approvedBy }} 于 {{ fmtTime(d.approvedAt) }} 在系统签批</template></td></tr>
          <tr><th>法定代表人（或主要负责人）</th><td><template v-if="d.repReportedOn">{{ d.repReportedOn }} 向 {{ d.repName }} 报告</template></td></tr>
          <tr><th>报送监管部门</th><td><template v-if="d.authorityOn">{{ d.authorityOn }} 报送{{ d.authority }}{{ d.authorityRef ? `，回执 ${d.authorityRef}` : '' }}</template></td></tr>
          <tr v-if="d.closedBy"><th>解除控制</th><td>{{ d.closedBy }} 于 {{ fmtTime(d.closedAt) }} 签批</td></tr>
        </tbody>
      </table>
      <p class="foot">打印时间 {{ printedAt }}。</p>
    </article>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import { fmtTime } from '../utils/format'

const route = useRoute()
const d = ref(null)
const error = ref('')
const printedAt = new Date().toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0, 16)
const sections = computed(() => [['原因说明', d.value.reason], ['风险控制措施', d.value.controls], ['自查方案', d.value.plan], ['自查的方面', d.value.aspectLabels],
  ['发现的问题', d.value.problems], ['产品质量安全评价', d.value.assessment], ['整改措施', d.value.measures], ['反馈部门', d.value.feedback],
  ['质量管理体系评估', d.value.systemAssessment]].filter((s) => s[1]))

const pageStyle = document.createElement('style')
pageStyle.textContent = '@page { size: A4 portrait; margin: 12mm; }'
document.head.appendChild(pageStyle)
onUnmounted(() => pageStyle.remove())
const print = () => window.print()

onMounted(async () => {
  try {
    d.value = await http.get(`/qms/cause-checks/${route.query.id}`, { silent: true })
    document.title = `有因启动自查报告 ${d.value.checkNo}`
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
