<template>
  <!-- 不良反应监测记录的字段：登记投诉和补充记录共用。改动直接写进传入的对象 -->
  <div class="grid">
    <el-form-item v-if="withConsumer" label="报告者信息"><el-input v-model="m.consumer" maxlength="100" placeholder="姓名或单位、联系方式" /></el-form-item>
    <el-form-item label="发生不良反应者信息"><el-input v-model="m.affectedPerson" maxlength="100" placeholder="如：王女士，32 岁" /></el-form-item>
    <el-form-item label="不良反应发生日期"><el-date-picker v-model="m.occurredOn" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
    <el-form-item label="开始使用日期"><el-date-picker v-model="m.usedFrom" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
    <el-form-item label="停用日期"><el-date-picker v-model="m.usedTo" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
    <el-form-item class="wide" label="症状或者体征"><el-input v-model="m.symptoms" type="textarea" :rows="2" maxlength="500" /></el-form-item>
    <el-form-item class="wide" label="诊疗情况（就医的填写）"><el-input v-model="m.medical" type="textarea" :rows="2" maxlength="500" /></el-form-item>
  </div>
</template>

<script setup>
import { today } from '../utils/format'

defineProps({ withConsumer: { type: Boolean, default: false } })
const m = defineModel({ type: Object, required: true })
const end = new Date(`${today()}T23:59:59`)
const future = (d) => d > end
</script>

<style scoped>
.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 12px; }
.wide { grid-column: 1 / -1; }
@media (max-width: 768px) { .grid { grid-template-columns: 1fr; } }
</style>
