<template>
  <el-form-item :label="label">
    <el-date-picker :id="`${idPrefix}-date`" v-model="date" type="date" value-format="YYYY-MM-DD" :disabled-date="(d) => d < min" style="width:100%" />
    <div class="muted small">计划日期 {{ planned || '—' }}<template v-if="current">，上次承诺 {{ current }}</template></div>
  </el-form-item>
  <el-form-item v-if="late" label="延期原因">
    <el-select :id="`${idPrefix}-cause`" v-model="cause" placeholder="请选择" style="width:100%">
      <el-option v-for="(v, k) in DELAY_CAUSES" :key="k" :value="k" :label="v" />
    </el-select>
    <div class="muted small">比{{ current ? '上次承诺的' : '计划日期' }}晚，请在说明里写清情况。</div>
  </el-form-item>
</template>

<script setup>
import { computed } from 'vue'
import { startOfBusinessDay } from '../utils/format'
import { DELAY_CAUSES, needsDelayReason } from '../utils/promise'

/** 承诺交期和延期原因，受托厂门户和品牌方线下登记共用。 */
const props = defineProps({ label: { type: String, default: '承诺交期' }, idPrefix: { type: String, required: true }, planned: String, current: String })
const date = defineModel('date', { type: String, default: null })
const cause = defineModel('cause', { type: String, default: null })
const min = startOfBusinessDay()
const late = computed(() => needsDelayReason(props.planned, props.current, date.value))
</script>
