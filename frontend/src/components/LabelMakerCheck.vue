<template>
  <div v-if="check" class="label-maker-check">
    <el-alert :type="check.status === 'OK' ? 'success' : check.blocking ? 'error' : 'warning'" :closable="false" show-icon
              :title="`标签上的生产企业 · ${labels[check.status]}`" :description="check.description" />
    <p v-if="check.artworks.length || check.missing.length || check.status !== 'OK'" class="small muted note">
      <template v-if="check.artworks.length">核对的设计稿：{{ check.artworks.join('、') }}。</template>
      <template v-if="check.missing.length">这些设计稿里都没有：{{ check.missing.join('、') }}，请看是不是标在没登记设计稿的包材上。</template>
      <template v-if="check.blocking">标签确实印错的判定不予放行；登记错了先更正。</template>
      <router-link v-if="check.status !== 'OK'" to="/artworks">到标签设计稿登记</router-link>
    </p>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import http from '../api'

// 换批次时由父组件用 key 重新挂载；接口报错时统一提示，父组件拿不到结果，签批按钮保持禁用
const props = defineProps({ batchId: { type: Number, required: true } })
const emit = defineEmits(['loaded'])
const labels = {
  OK: '核对一致', MISMATCH: '与实际生产方不符', UNCERTAIN: '要人工核对', NOT_DECLARED: '设计稿没登记',
  CHANGED: '企业信息变了', NO_ARTWORK: '没有设计稿', NOT_LABELLED: '没有标注'
}
const check = ref(null)
onMounted(async () => {
  const c = await http.get(`/quality/batches/${props.batchId}/label-check`)
  check.value = c || null
  emit('loaded', check.value)
})
</script>

<style scoped>
.label-maker-check { margin-top: 12px; }
.note { margin: 6px 0 0; }
</style>
