<template>
  <div class="labels-page" :class="layout">
    <div class="bar no-print">
      <b>原料留样标签</b>
      <el-radio-group v-model="layout" size="small" aria-label="纸张">
        <el-radio-button value="roll">标签纸 60×40 mm</el-radio-button>
        <el-radio-button value="a4">A4 纸（每页 21 张）</el-radio-button>
      </el-radio-group>
      <label class="small">每份 <el-input-number v-model="copies" :min="1" :max="20" size="small" :controls="false" style="width:56px" /> 张</label>
      <el-button type="primary" :icon="Printer" :disabled="!samples.length" @click="print">打印（共 {{ samples.length * (copies || 0) }} 张）</el-button>
    </div>
    <p v-if="error" class="no-print err">{{ error }}</p>
    <p v-else-if="loaded && !samples.length" class="no-print muted small">没有可以打印的留样，请从“质量体系 → 关键原料留样”进入。</p>
    <div class="sheet">
      <template v-for="s in samples" :key="s.id">
        <div v-for="n in copies" :key="n" class="label">
          <div class="name">{{ s.itemName }}<span class="code">{{ s.itemCode }}</span></div>
          <div class="bno">{{ s.batchNo }}</div>
          <div>生产企业：{{ s.makerName }}</div>
          <div>规格：{{ s.spec }}</div>
          <div>贮存条件：{{ s.storageReq }}</div>
          <div>使用期限至：<b>{{ s.expDate || '见原包装' }}</b></div>
          <div class="foot">留样 {{ s.sampleNo }}，{{ fmtQty(s.qty) }} {{ s.unit }}，保存至 {{ s.retainUntil }}</div>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref, watchEffect } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import { fmtQty } from '../utils/format'

// 关键原料留样标签（GMP 第三十条第二款：名称或代码、生产企业、规格、贮存条件、使用期限）。/raw-sample-labels?batches=批次id,批次id
const route = useRoute()
const layout = ref('roll')
const copies = ref(1)
const samples = ref([])
const loaded = ref(false)
const error = ref('')

onMounted(async () => {
  try {
    const ids = String(route.query.batches || '').split(',').filter((x) => /^\d+$/.test(x))
    const checks = await Promise.all(ids.map((id) => http.get(`/key-materials/batches/${id}`, { silent: true })))
    samples.value = checks.map((c) => c.sample).filter(Boolean)
  } catch (e) {
    error.value = e.message
  } finally {
    loaded.value = true
  }
})

const pageStyle = document.createElement('style')
watchEffect(() => {
  pageStyle.textContent = layout.value === 'roll' ? '@page { size: 60mm 40mm; margin: 0; }' : '@page { size: A4; margin: 10mm; }'
})
document.head.appendChild(pageStyle)
onUnmounted(() => pageStyle.remove())
const print = () => window.print()
</script>

<style scoped>
/* 标签永远白底黑字，屏幕上看到的就是打印出来的样子；排版和批次标签一致 */
.labels-page { min-height: 100%; padding: 16px; box-sizing: border-box; }
.bar { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; padding-bottom: 14px; margin-bottom: 14px; border-bottom: 1px solid var(--lg-stroke); }
.err { color: var(--el-color-danger); }
.sheet { display: flex; flex-wrap: wrap; gap: 8px; }
.label { width: 60mm; height: 40mm; box-sizing: border-box; padding: 2.5mm; background: #fff; color: #111; border: 1px dashed #bbb; overflow: hidden; font: 6.5pt/1.3 -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; overflow-wrap: anywhere; }
.label > div { display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; }
.label .name { font-size: 9pt; font-weight: 700; }
.code { font-size: 7pt; font-weight: 400; margin-left: 1.5mm; }
.bno { font-family: "SF Mono", Menlo, Consolas, monospace; font-size: 9pt; font-weight: 700; }
.foot { border-top: 0.2mm solid #999; margin-top: 0.8mm; padding-top: 0.6mm; }

@media print {
  .no-print { display: none !important; }
  .labels-page { padding: 0; }
  .sheet { gap: 0; }
  .label { border: 0; break-inside: avoid; }
  .roll .label { break-after: page; }
  .a4 .sheet { width: 186mm; }
  .a4 .label { width: 62mm; height: 39.5mm; }
}
</style>

<style>
@media print {
  body::before { display: none !important; }
  body { background: #fff !important; }
}
</style>
