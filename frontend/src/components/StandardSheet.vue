<template>
  <div class="sheet">
    <h4>一、全成分</h4>
    <table>
      <thead><tr><th class="no">序号</th><th>原料中文名称</th><th>使用目的</th></tr></thead>
      <tbody><tr v-for="(x, i) in s.ingredients" :key="x.itemId"><td class="no">{{ i + 1 }}</td><td>{{ x.name }}</td><td>{{ x.purpose }}</td></tr></tbody>
    </table>
    <h4>二、生产工艺简述</h4>
    <p>{{ s.processSummary }}</p>
    <h4>三、感官指标</h4>
    <table>
      <thead><tr><th>项目</th><th>指标</th></tr></thead>
      <tbody><tr v-for="l in of('SENSORY')" :key="l.name"><td>{{ l.name }}</td><td>{{ l.limitText }}</td></tr></tbody>
    </table>
    <h4>四、微生物和理化指标及质量控制措施</h4>
    <table>
      <thead><tr><th>项目</th><th>指标</th><th>质量管理措施</th><th>简要说明</th></tr></thead>
      <tbody><tr v-for="l in of('MICRO_CHEM')" :key="l.name"><td>{{ l.name }}</td><td>{{ l.limitText }}</td><td>{{ l.measuresText }}</td><td>{{ l.remark || '—' }}</td></tr></tbody>
    </table>
    <h4>五、使用方法</h4>
    <p>{{ s.usageMethod }}</p>
    <h4>六、安全警示用语</h4>
    <p>{{ s.warnings || '无' }}</p>
    <h4>七、贮存条件</h4>
    <p>{{ s.storageCondition }}</p>
    <h4>八、使用期限</h4>
    <p>{{ s.shelfMonths }} 个月<template v-if="s.shelfNote">；{{ s.shelfNote }}</template></p>
  </div>
</template>

<script setup>
// 产品执行的标准的正文，顺序按《化妆品注册备案资料管理规定》附15。详情、打印页和产品信息档案共用
const props = defineProps({ s: { type: Object, required: true } })
const of = (section) => props.s.lines.filter((l) => l.section === section)
</script>

<style scoped>
h4 { margin: 14px 0 4px; font-size: 1em; }
p { margin: 4px 0; white-space: pre-wrap; }
table { width: 100%; border-collapse: collapse; }
th, td { border: 1px solid currentColor; border-color: color-mix(in srgb, currentColor 35%, transparent); padding: 4px 6px; text-align: left; vertical-align: top; overflow-wrap: anywhere; }
th { font-weight: 600; background: color-mix(in srgb, currentColor 6%, transparent); }
.no { width: 3em; }
tr { break-inside: avoid; }
</style>
