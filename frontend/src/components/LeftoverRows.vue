<template>
  <div class="left">
    <div v-for="r in rows" :key="r.batchId" class="row">
      <div>{{ r.itemName }}<div class="muted small"><span class="mono">{{ r.batchNo }}</span> · 最多 {{ fmtQty(r.max) }} {{ r.unit }}</div></div>
      <el-input-number :id="`${idPrefix}-${used ? 'used' : 'left'}-${r.batchId}`" v-model="r.qty" :aria-label="`${r.itemName} ${r.batchNo} 的${used ? '用料' : '余料'}数量`" :placeholder="used ? '没用到留空' : '没有余料留空'"
                       :min="0" :max="r.max" :precision="4" :controls="false" />
    </div>
    <p class="muted small tip">{{ hint }}</p>
  </div>
</template>

<script setup>
import { fmtQty } from '../utils/format'

/** 留在受托厂的余料，行的数据由 utils/leftovers.js 生成；used 时填的是这一批用掉的料，由 utils/batchUse.js 生成。 */
defineProps({
  rows: { type: Array, required: true },
  idPrefix: { type: String, required: true },
  hint: { type: String, required: true },
  used: { type: Boolean, default: false }
})
</script>

<style scoped>
.left { width: 100%; line-height: 1.5; }
.row { display: grid; grid-template-columns: minmax(0, 1fr) 150px; gap: 8px; align-items: center; margin-bottom: 8px; }
.row :deep(.el-input-number) { width: 100%; }
.tip { margin: 4px 0 0; }
</style>
