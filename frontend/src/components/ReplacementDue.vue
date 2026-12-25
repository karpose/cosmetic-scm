<template>
  <div>
    <span class="mono" :class="{ late: row.replacement.overdue }">{{ row.replacement.dueOn }}</span>
    <el-tag v-if="row.replacement.overdue" size="small" type="danger" disable-transitions style="margin-left:6px">到期没到</el-tag>
    <div class="muted small">{{ row.replacement.promisedOn ? `供应商回复，我们期望 ${row.replacement.expectedOn}` : '我们的期望，供应商还没回复' }}</div>
    <div v-if="row.replacement.shippedOn" class="small">{{ row.replacement.shippedOn }} 发出 · {{ row.replacement.carrier }} <span class="mono">{{ row.replacement.trackingNo }}</span></div>
  </div>
</template>

<script setup>
/** 换货什么时候到：供应商回复的日期、逾期标记和发货物流。 */
defineProps({ row: { type: Object, required: true } })
</script>

<style scoped>
.late { color: var(--el-color-danger); }
</style>
