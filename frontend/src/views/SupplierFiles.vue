<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>供应商合同和证照</h2>
        <p>物料供应商的采购合同和质量协议、各种证照的有效期，以及供应商条件变化后的评估。下采购单时系统会核对这三样。受托生产企业的合同在<router-link class="link" to="/oem-contracts">委托合同</router-link>里登记。</p>
      </div>
    </div>
    <el-tabs v-model="tab" class="seg">
      <el-tab-pane label="合同" name="contracts" lazy><SupplierContractPane /></el-tab-pane>
      <el-tab-pane label="证照" name="licenses" lazy><SupplierLicensePane /></el-tab-pane>
      <el-tab-pane label="条件变化" name="changes" lazy><SupplierChangePane /></el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import SupplierChangePane from '../components/SupplierChangePane.vue'
import SupplierContractPane from '../components/SupplierContractPane.vue'
import SupplierLicensePane from '../components/SupplierLicensePane.vue'

const route = useRoute()
const pick = (t) => (['licenses', 'changes'].includes(t) ? t : 'contracts')
const tab = ref(pick(route.query.tab))
watch(() => route.query.tab, (t) => { tab.value = pick(t) })
</script>

<style scoped>
.link { color: var(--el-color-primary); }
</style>
