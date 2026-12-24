<template>
  <p v-if="!rows.length" class="muted small">还没有改过，用的是默认值。</p>
  <el-table v-else :data="rows" size="small" scrollbar-tabindex="0">
    <el-table-column label="修改内容" min-width="240"><template #default="{ row }">{{ row.before }} → <b>{{ row.after }}</b></template></el-table-column>
    <el-table-column label="原因" min-width="180" prop="reason" />
    <el-table-column label="签批人 / 时间" min-width="150"><template #default="{ row }">{{ row.changedBy }}<div class="muted small">{{ fmtTime(row.changedAt) }}</div></template></el-table-column>
  </el-table>
</template>

<script setup>
import { fmtTime } from '../utils/format'

defineProps({ rows: { type: Array, required: true } })
</script>
