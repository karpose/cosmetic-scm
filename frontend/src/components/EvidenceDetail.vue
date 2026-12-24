<template>
  <div v-if="doc.tests?.length || doc.evals?.length || doc.sharedFromId || doc.summaryDate" class="small ev-detail">
    <div v-if="doc.factoryName || doc.sampleLot">受检样品：{{ doc.factoryName }} 生产，批号 {{ doc.sampleLot }}</div>
    <div v-for="t in doc.tests" :key="t.category">
      <b>{{ t.categoryLabel }}</b>：<span :class="{ bad: t.outcome === 'FAIL' }">{{ t.outcomeLabel }}</span>
      <template v-if="t.outcome === 'WAIVED'">，{{ t.waiverLabel }}（{{ t.waiverBasis }}）。{{ t.content }}</template>
      <template v-else>，{{ t.labName }}（{{ t.labKindLabel }}），报告 {{ t.reportNo }}，{{ t.reportDate }}<template v-if="t.content">。{{ t.content }}</template></template>
    </div>
    <div v-for="e in doc.evals" :key="e.claim">
      <b>{{ e.claimLabel }}</b>：{{ e.methods }}，{{ e.labName }}（{{ e.labKindLabel }}）<template v-if="e.reportNo">，报告 {{ e.reportNo }}</template>。方法来源：{{ e.sourceLabel }}。{{ e.result }}
    </div>
    <div v-if="doc.sharedFromId">共用代表产品的资料：{{ doc.shareNote }}</div>
    <div v-if="doc.summaryDate">摘要 {{ doc.summaryDate }} 公布在 {{ doc.summaryRef }}</div>
  </div>
</template>

<script setup>
// 检验报告、功效依据的逐项内容，资料记录、签批弹窗和产品信息档案共用
defineProps({ doc: { type: Object, required: true } })
</script>

<style scoped>
.ev-detail { line-height: 1.6; overflow-wrap: anywhere; }
.bad { color: var(--el-color-danger); }
</style>
