<template>
  <div>
    <el-button v-if="auth.hasAny('ADMIN', 'PURCHASE', 'WAREHOUSE')" size="small" type="primary" @click="dialogs.receive(row)">收货</el-button>
    <el-button v-if="buyer && !row.replacement.supplierHasPortal" size="small" @click="dialogs.reply(row)">登记回复</el-button>
    <el-button v-if="buyer" size="small" text @click="dialogs.giveUp(row)">不再换货</el-button>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useAuth } from '../stores/auth'

/** 换货跟踪一行能做的事。dialogs 是 ReplacementDialogs 的实例。 */
defineProps({ row: { type: Object, required: true }, dialogs: { type: Object, default: null } })
const auth = useAuth()
const buyer = computed(() => auth.hasAny('ADMIN', 'PURCHASE'))
</script>
