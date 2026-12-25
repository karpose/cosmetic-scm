<template>
  <el-descriptions :column="1" size="small" border>
    <el-descriptions-item label="返工的批次"><span class="mono">{{ rework.batchNo }}</span><span v-if="rework.extBatchNo" class="muted small">（受托厂批号 <span class="mono">{{ rework.extBatchNo }}</span>）</span></el-descriptions-item>
    <el-descriptions-item label="生产日期和有效期"><span class="mono">{{ rework.mfgDate }} → {{ rework.expDate }}</span><span class="muted small">，返工后沿用</span></el-descriptions-item>
    <el-descriptions-item label="不合格原因">{{ rework.reason }}</el-descriptions-item>
    <el-descriptions-item v-if="rework.assessment" label="返工评估">{{ rework.assessment }}</el-descriptions-item>
    <el-descriptions-item label="返工方案"><span class="plan">{{ rework.plan }}</span></el-descriptions-item>
    <el-descriptions-item label="返工控制文件"><span class="mono">{{ rework.docNo }}</span></el-descriptions-item>
  </el-descriptions>
</template>

<script setup>
/** 返工单的内容。受托厂门户看到的没有内部的评估意见。 */
defineProps({ rework: { type: Object, required: true } })
</script>

<style scoped>
.plan { white-space: pre-wrap; }
</style>
