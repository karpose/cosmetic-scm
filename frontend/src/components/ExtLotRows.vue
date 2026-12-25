<template>
  <div class="ext">
    <div v-for="r in rows" :key="r.itemId" class="item">
      <div class="head">
        <span>{{ r.itemName }} <span class="muted small">{{ Number(r.requiredQty) > 0 ? `理论 ${fmtQty(r.requiredQty)} ${r.unit}` : '用了才填' }}<template v-if="r.lots.length > 1"> · 已填 {{ fmtQty(total(r)) }}</template></span></span>
        <el-button size="small" text @click="add(r)">加一个批号</el-button>
      </div>
      <div v-for="(l, i) in r.lots" :key="i" class="lot">
        <el-input :id="`${idPrefix}-xb-${r.itemId}${i ? `-${i}` : ''}`" v-model="l.extBatchNo" :aria-label="`${r.itemName} 第 ${i + 1} 个批号`" :placeholder="placeholder" maxlength="60" />
        <el-input-number :id="`${idPrefix}-xq-${r.itemId}${i ? `-${i}` : ''}`" v-model="l.qty" :aria-label="`${r.itemName} 第 ${i + 1} 个批号的用量`" placeholder="用量" :min="0" :precision="4" :controls="false" />
        <el-button v-if="r.lots.length > 1 || !(Number(r.requiredQty) > 0)" size="small" text type="danger" :aria-label="`删除 ${r.itemName} 第 ${i + 1} 个批号`" @click="r.lots.splice(i, 1)">删除</el-button>
      </div>
    </div>
    <p class="muted small tip">同一种物料用了几个批号，每个批号填一行，以后按任何一个批号都能追溯到这批成品。</p>
  </div>
</template>

<script setup>
import { fmtQty } from '../utils/format'

/** 工厂代采物料的批号登记，行的数据由 utils/extLots.js 生成。 */
defineProps({
  rows: { type: Array, required: true },
  idPrefix: { type: String, required: true },
  placeholder: { type: String, default: '原料批号' }
})

const total = (r) => r.lots.reduce((s, l) => s + (Number(l.qty) || 0), 0)
// 新的一行先带出还差多少，已经填满的留空
function add(r) {
  const left = Number((Number(r.requiredQty) - total(r)).toFixed(4))
  r.lots.push({ extBatchNo: '', qty: left > 0 ? left : undefined })
}
</script>

<style scoped>
.ext { width: 100%; }
.item + .item { margin-top: 10px; }
.head { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.lot { display: grid; grid-template-columns: minmax(0, 1fr) 130px auto; gap: 8px; align-items: center; margin-bottom: 6px; }
.lot :deep(.el-input-number) { width: 100%; }
.tip { margin: 4px 0 0; }
</style>
