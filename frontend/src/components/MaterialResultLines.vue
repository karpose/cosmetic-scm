<template>
  <el-table v-if="row.results.length" :data="row.results" size="small" scrollbar-tabindex="0">
    <el-table-column prop="name" label="项目" min-width="110" />
    <el-table-column label="限度或判定标准" min-width="130"><template #default="{ row: l }">{{ [l.limitText, l.criteria].filter(Boolean).join('；') || '—' }}</template></el-table-column>
    <el-table-column label="结果" min-width="110"><template #default="{ row: l }">{{ l.result || '—' }}</template></el-table-column>
    <el-table-column label="判定" width="80"><template #default="{ row: l }"><el-tag :type="l.passed ? 'success' : 'danger'" size="small" disable-transitions>{{ l.passed ? '合格' : '不合格' }}</el-tag></template></el-table-column>
    <el-table-column label="来源" min-width="90"><template #default="{ row: l }">{{ l.source }}<span v-if="l.method" class="muted small"> · {{ l.method }}</span></template></el-table-column>
  </el-table>
  <p v-else class="muted small" style="margin:0">这批没有录入逐项检验结果，只有放行结论和报告编号。</p>
</template>

<script setup>
/** 一批物料的逐项检验结果：质量部和代工厂门户共用。 */
defineProps({ row: { type: Object, required: true } })
</script>
