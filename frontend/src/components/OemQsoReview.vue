<template>
  <el-alert v-if="review" :type="review.status === 'OK' ? 'success' : 'warning'" :closable="false" show-icon
            :title="'受托厂负责人审核 · ' + labels[review.status]" :description="review.description" />
</template>

<script setup>
defineProps({ review: Object })
const labels = { NOT_DECLARED: '未声明', NO_QSO: '未登记在任负责人', MISMATCH: '姓名不一致', OK: '核对一致' }
</script>
