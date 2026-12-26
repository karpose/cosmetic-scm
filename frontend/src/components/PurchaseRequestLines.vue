<template>
  <div v-for="l in row.lines" :key="l.id" class="item">
    {{ l.itemName }} <b class="mono">{{ fmtQty(l.qty) }}</b> {{ l.unit }}
    <span v-if="l.orders.length" class="muted small">已下单 {{ fmtQty(l.ordered) }}，已到 {{ fmtQty(l.received) }}</span>
    <div v-if="l.note" class="muted small">{{ l.note }}</div>
    <div v-for="o in l.orders" :key="o.poNo" class="small" :class="o.late ? 'late' : 'muted'">
      <span class="mono">{{ o.poNo }}</span> {{ o.supplierName }} · {{ o.statusLabel }}<template v-if="o.dueOn && Number(o.received) < Number(o.ordered)"> · {{ o.dueOn }} 到{{ o.late ? '，赶不上' : '' }}</template>
    </div>
    <div v-if="l.also.length" class="warn small">{{ l.also.join('、') }} 也在申请这种料</div>
  </div>
</template>

<script setup>
import { fmtQty } from '../utils/format'

/** 一张采购申请的物料，每种下了哪些单、到了多少。 */
defineProps({ row: { type: Object, required: true } })
</script>

<style scoped>
.late { color: var(--el-color-danger); }
.warn { color: var(--el-color-warning); }
.item + .item { margin-top: 6px; }
</style>
