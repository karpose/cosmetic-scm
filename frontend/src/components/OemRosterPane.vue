<template>
  <el-card shadow="never">
    <p class="muted small">每个成品和受托厂组合列一次，包含已签批合同覆盖的成品和有未取消委托单的成品。管理档案按受托厂核对，导出包含全部名录。</p>
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="loader.run()" />
    <template v-else>
      <el-input v-model="keyword" clearable aria-label="筛选受托生产企业名录" placeholder="搜索成品、注册证或备案编号、受托厂、许可证或合同编号" />
      <p v-if="loader.loading.value" role="status">正在加载名录…</p>
      <p v-else-if="!total" role="status">{{ keyword ? '没有匹配的名录记录' : '还没有已签批合同或未取消的委托单' }}</p>
      <article v-for="r in paged" :key="r.factoryId + '-' + r.fgItemId">
        <h3>{{ r.fgName }} · {{ r.factoryName }} <span v-if="r.disabled" class="warn">已停用</span></h3>
        <div class="fields">
          <div>
            <div class="mono">{{ r.fgCode }}</div>
            <div>注册证或备案编号 {{ r.filingNo || '未登记' }}</div>
            <div>累计委托 {{ r.orderCount }} 单</div>
            <template v-if="r.orderCount">
              <div>首次委托 {{ r.firstOrderDate }}</div>
              <div>最近委托 {{ r.lastOrderDate }}</div>
            </template>
          </div>
          <div>
            <div>地址 {{ r.address || '未登记' }}</div>
            <div>联系方式 {{ r.contact || '未登记' }}</div>
            <div>生产许可证 {{ r.licenseNo || '未登记' }}</div>
            <div>有效期至 {{ r.licenseExpiry || '未登记' }}</div>
          </div>
          <div>
            <div v-if="!r.contracts.length">该成品无已签批合同</div>
            <div v-for="c in r.contracts" :key="c.contractNo">
              {{ c.contractNo }} {{ c.extNo }}（{{ c.state }}）
              <div>{{ c.validFrom }} 至 {{ c.validTo }}</div>
            </div>
          </div>
          <div>
            <strong :class="{ warn: !r.archive.complete }">管理档案{{ r.archive.complete ? '完整' : '不完整' }}</strong>
            <div>资质文件 {{ r.archive.qualification ? '有' : '缺失' }}</div>
            <div>已签批合同扫描件 {{ r.archive.signedScan ? '有' : '缺失' }}</div>
            <div>供应商审核记录 {{ r.archive.assessment ? '有' : '缺失' }}</div>
          </div>
        </div>
      </article>
      <ListPager v-model:page="page" v-model:size="size" :total="total" />
    </template>
  </el-card>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import http from '../api'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'

const rows = ref([])
const loader = useLoader(async () => { rows.value = await http.get('/oem-contracts/roster') })
const { keyword, paged, page, size, total } = usePaged(rows, {
  match: textMatch('fgCode', 'fgName', 'filingNo', 'factoryName', 'licenseNo', r => r.contracts.flatMap(c => [c.contractNo, c.extNo]).join(' '))
})
onMounted(() => loader.run())
</script>

<style scoped>
article { margin-top: 16px; border-top: 1px solid var(--el-border-color); overflow-wrap: anywhere; }
h3 { margin: 14px 0 8px; font-size: 1rem; }
.fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 210px), 1fr)); gap: 12px; line-height: 1.7; }
.warn { color: var(--el-color-danger); }
</style>
