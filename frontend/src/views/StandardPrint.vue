<template>
  <div class="print-page">
    <div class="bar no-print">
      <b>产品执行的标准</b>
      <el-button type="primary" :icon="Printer" :disabled="!s" @click="print">打印 / 另存 PDF</el-button>
      <el-button @click="$router.back()">返回</el-button>
    </div>
    <p v-if="error" class="no-print err">{{ error }}</p>
    <article v-if="s" class="doc">
      <h1>产品执行的标准</h1>
      <p v-if="s.status !== 'APPROVED'" class="mark">{{ s.statusLabel }}，不能作为注册备案资料提交</p>
      <table class="meta">
        <tbody>
          <tr><th>产品名称</th><td>{{ s.fgName }}</td><th>标准编号</th><td class="mono">{{ s.standardNo || '取得注册证或备案编号后填写' }}</td></tr>
          <tr><th>版本</th><td>第 {{ s.versionNo }} 版（配方 V{{ s.formulaVersionNo }}）</td><th>签批</th><td>{{ s.signedBy ? `${s.signedBy}，${fmtTime(s.signedAt)}` : '—' }}</td></tr>
        </tbody>
      </table>
      <StandardSheet :s="s" />
      <p class="foot">打印时间 {{ printedAt }}。签批电子记录以系统为准。</p>
    </article>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Printer } from '@element-plus/icons-vue'
import http from '../api'
import StandardSheet from '../components/StandardSheet.vue'
import { fmtTime } from '../utils/format'

const route = useRoute()
const s = ref(null)
const error = ref('')
const printedAt = new Date().toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' }).slice(0, 16)

const pageStyle = document.createElement('style')
pageStyle.textContent = '@page { size: A4 portrait; margin: 15mm; }'
document.head.appendChild(pageStyle)
onUnmounted(() => pageStyle.remove())
const print = () => window.print()

onMounted(async () => {
  if (!route.query.id) {
    error.value = '缺少标准 ID 参数'
    return
  }
  try {
    s.value = await http.get(`/plm/standards/${route.query.id}`, { silent: true })
  } catch (e) {
    error.value = e.message
  }
})
</script>

<style scoped>
.print-page { min-height: 100%; padding: 16px; box-sizing: border-box; }
.bar { display: flex; gap: 12px; align-items: center; margin-bottom: 14px; }
.err { color: var(--el-color-danger); }
.doc { background: #fff; color: #111; padding: 24px; max-width: 860px; font-size: 13px; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; border-radius: 6px; }
h1 { font-size: 18px; margin: 0 0 14px; text-align: center; }
.mark { text-align: center; color: #a40000; }
.meta { width: 100%; border-collapse: collapse; }
.meta th, .meta td { border: 1px solid #999; padding: 4px 6px; text-align: left; }
.meta th { width: 14%; background: #f3f3f3; font-weight: 600; }
.foot { margin: 16px 0 0; color: #555; font-size: 11px; }
@media print {
  .no-print { display: none !important; }
  .print-page { padding: 0; }
  .doc { padding: 0; max-width: none; border-radius: 0; }
}
</style>

<style>
@media print {
  body::before { display: none !important; }
  body { background: #fff !important; }
}
</style>
