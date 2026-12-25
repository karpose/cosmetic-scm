<template>
  <div class="receipt-check">
    <div v-for="i in items" :key="i.item" class="check-row">
      <div>{{ i.label }}<div class="muted small">{{ i.detail }}</div></div>
      <el-radio-group v-model="model.results[i.item]" :aria-label="`${name}：${i.label}`" size="small">
        <el-radio-button value="OK">符合</el-radio-button>
        <el-radio-button value="ISSUE">不符</el-radio-button>
        <el-radio-button v-if="i.item === 'IMPORT'" value="NA">不适用</el-radio-button>
      </el-radio-group>
    </div>
    <el-input v-if="hasIssue(model)" v-model="model.issueNote" type="textarea" :rows="2" maxlength="500" :aria-label="`${name}：不符的具体情况`"
              placeholder="写明哪里不符、涉及多少，如：外箱受潮 2 箱；标签批号和检验报告不一致" />
  </div>
</template>

<script setup>
import { hasIssue } from '../utils/receiptCheck'

defineProps({ items: { type: Array, required: true }, name: { type: String, required: true } })
const model = defineModel({ type: Object, required: true })
</script>

<style scoped>
.receipt-check { width: 100%; }
.check-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 6px 0; line-height: 1.4; }
.check-row > div:first-child { flex: 1; min-width: 0; }
.check-row .el-radio-group { flex-wrap: nowrap; }
</style>
