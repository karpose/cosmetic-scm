<template>
  <section class="readiness" aria-label="投产准备">
    <div class="head">
      <b>投产准备</b>
      <el-tag v-if="view.gate" type="danger" size="small" disable-transitions>{{ view.gateLabel }}</el-tag>
      <span class="muted small">{{ view.openCount ? `${view.openCount} 项没准备好` : '都准备好了' }}</span>
    </div>
    <ul v-if="open.length" class="items">
      <li v-for="c in open" :key="c.key">
        <el-tag :type="c.gate ? 'danger' : 'warning'" size="small" disable-transitions>{{ c.gateLabel }}</el-tag>
        <div class="body">
          <div><b>{{ c.title }}</b>：{{ c.detail }}</div>
          <div class="muted small">负责：{{ c.owner }} <router-link :to="c.route" :aria-label="`去处理：${c.title}`">去处理</router-link></div>
        </div>
      </li>
    </ul>
    <p v-if="contract" class="muted small line">{{ contract.detail }}</p>
    <details v-if="ready.length">
      <summary class="muted small">已就绪 {{ ready.length }} 项</summary>
      <ul class="done small">
        <li v-for="c in ready" :key="c.key">{{ c.title }}：{{ c.detail }}</li>
      </ul>
    </details>
  </section>
</template>

<script setup>
import { computed } from 'vue'

// 数据来自 /mfg-orders/readiness：会拦住的排在提醒前面，拦得早的排在前面
const props = defineProps({ view: { type: Object, required: true } })
const ORDER = { ORDER: 0, ISSUE: 1, RELEASE: 2 }
const rank = (c) => ORDER[c.gate] ?? 3
const open = computed(() => props.view.checks.filter((c) => !c.ok).sort((a, b) => rank(a) - rank(b)))
// 下单依据哪份合同要一眼看到，不收进“已就绪”
const contract = computed(() => props.view.checks.find((c) => c.ok && c.key === 'CONTRACT'))
const ready = computed(() => props.view.checks.filter((c) => c.ok && c.key !== 'CONTRACT'))
</script>

<style scoped>
.readiness { border: 1px solid var(--lg-hairline); border-radius: 14px; padding: 12px 14px; }
.head { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.items { list-style: none; margin: 8px 0 0; padding: 0; }
.items li { display: flex; gap: 8px; align-items: flex-start; padding: 6px 0; }
.items .el-tag { flex: none; min-width: 82px; }
.body { min-width: 0; line-height: 1.5; }
.line { margin: 6px 0 0; }
details { margin-top: 6px; }
summary { cursor: pointer; }
.done { margin: 6px 0 0; padding-left: 18px; color: var(--el-text-color-secondary); }
</style>
