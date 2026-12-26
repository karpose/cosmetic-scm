<template>
  <el-button @click="open">自有生产：{{ own.enabled ? '已打开' : '已关闭' }}</el-button>

  <el-dialog v-model="f.visible" :title="own.enabled ? '关闭自有生产' : '打开自有生产'" width="500px" append-to-body>
    <p class="small" style="margin-top:0">{{ own.enabled
      ? '关闭后不能再下自产工单，工艺路线、批生产记录这些只有自产用到的页面会收起来。以前的工单和批记录照样能查，随时可以再打开。'
      : '自己的工厂要生产时才打开。打开后可以给自有工厂下工单，发料前要有签批过的工艺路线，做完要有完整的批生产记录才能入库。' }}</p>
    <el-alert v-if="own.enabled && own.openOrders" type="warning" :closable="false" show-icon style="margin-bottom:12px"
              :title="`还有 ${own.openOrders} 张自产工单没有完工，完工、取消或报废以后才能关闭`" />
    <p v-if="own.changedBy" class="muted small">上次修改：{{ own.changedBy }} · {{ fmtTime(own.changedAt) }}，{{ own.reason }}</p>
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label="原因"><el-input id="own-reason" v-model="f.reason" maxlength="300" :placeholder="own.enabled ? '如：自有工厂停产，全部改为委托生产' : '如：自有工厂取得许可证，开始生产'" /></el-form-item>
      <el-form-item label="签批密码"><el-input id="own-pwd" v-model="f.password" type="password" show-password autocomplete="current-password" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="f.visible = false">取消</el-button>
      <el-button type="primary" :loading="f.saving" :disabled="own.enabled && own.openOrders > 0" @click="save">{{ own.enabled ? '关闭自有生产' : '打开自有生产' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { fmtTime } from '../utils/format'
import { useOwnProduction } from '../utils/own'

const { own, load } = useOwnProduction()
const f = reactive({ visible: false, saving: false, reason: '', password: '' })

async function open() {
  // 没完工的张数会变，打开弹窗时重新取
  await load()
  Object.assign(f, { visible: true, saving: false, reason: '', password: '' })
}
async function save() {
  if (!f.reason.trim() || !f.password) return ElMessage.warning('请填写原因和签批密码')
  f.saving = true
  try {
    Object.assign(own, await http.put('/own-production', { enabled: !own.enabled, reason: f.reason, password: f.password }))
    ElMessage.success(own.enabled ? '自有生产已打开' : '自有生产已关闭')
    f.visible = false
  } finally {
    f.saving = false
  }
}
</script>
