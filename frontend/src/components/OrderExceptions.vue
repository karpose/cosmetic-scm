<template>
  <!-- 寄存仓里的料报废、丢失 -->
  <el-dialog v-model="loss.visible" :title="`登记寄存仓损耗：${loss.mo?.moNo || ''}`" width="500px" :close-on-click-modal="false" append-to-body>
    <el-form label-position="top" @submit.prevent>
      <p class="muted small top">受托厂寄存仓里发给这张单的料报废、丢失或盘亏时登记，库存和这张单的剩余一起减少，完工时按剩下的核销。没有用完、实物还在的走“余料退库”。</p>
      <el-form-item label="物料批次">
        <el-select id="ol-batch" v-model="loss.batchId" style="width:100%">
          <el-option v-for="p in loss.picks" :key="p.batchId" :value="p.batchId" :label="`${p.itemName} · ${p.batchNo}（剩 ${fmtQty(p.qty)} ${p.unit}）`" />
        </el-select>
      </el-form-item>
      <el-form-item label="损耗数量"><el-input-number id="ol-qty" v-model="loss.qty" :min="0" :max="picked?.qty" :precision="4" :controls="false" style="width:100%" /></el-form-item>
      <el-form-item label="损耗原因"><el-input id="ol-reason" v-model="loss.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：受托厂称量时打翻，已拍照" /></el-form-item>
      <el-form-item label="签批密码（本人登录密码）"><el-input id="ol-password" v-model="loss.password" type="password" show-password autocomplete="current-password" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="loss.visible = false">取消</el-button>
      <el-button type="primary" :loading="loss.saving" @click="submitLoss">签批损耗</el-button>
    </template>
  </el-dialog>

  <!-- 整批没有做成 -->
  <el-dialog v-model="scrap.visible" :title="`整批报废：${scrap.mo?.moNo || ''}`" width="500px" :close-on-click-modal="false" append-to-body>
    <el-form label-position="top" @submit.prevent>
      <el-alert type="warning" :closable="false" show-icon title="签批后不能恢复" style="margin-bottom:12px">
        <div class="small">没有退库的料全部核销，这张单没有成品批次，也不能录加工费。系统会生成一份重大偏差，由质量部门调查。还能用的料请先做“余料退库”。</div>
      </el-alert>
      <div v-if="scrap.picks.length" class="small left">
        <b>将核销的物料</b>
        <div v-for="p in scrap.picks" :key="`${p.batchId}-${p.warehouseId}`">{{ p.itemName }} <span class="mono">{{ p.batchNo }}</span> · {{ fmtQty(p.qty) }} {{ p.unit }}</div>
      </div>
      <el-form-item label="报废原因"><el-input id="os-reason" v-model="scrap.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：乳化失败，整锅报废" /></el-form-item>
      <el-form-item label="签批密码（本人登录密码）"><el-input id="os-password" v-model="scrap.password" type="password" show-password autocomplete="current-password" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="scrap.visible = false">取消</el-button>
      <el-button type="danger" :loading="scrap.saving" @click="submitScrap">签批整批报废</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, watch } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { fmtQty } from '../utils/format'

/** 发料以后没有按正常流程走完的情况：寄存仓损耗、整批报废。都由 QA / QSO 签批，changed 事件带回新的单据明细。 */
const emit = defineEmits(['changed'])

const loss = reactive({ visible: false, saving: false, mo: null, picks: [], batchId: null, qty: undefined, reason: '', password: '' })
const scrap = reactive({ visible: false, saving: false, mo: null, picks: [], reason: '', password: '' })
const picked = computed(() => loss.picks.find((p) => p.batchId === loss.batchId))
watch(() => loss.batchId, () => { loss.qty = undefined })

const issuedPicks = (d) => d.requirements.filter((r) => r.supplyMode === 'BRAND')
  .flatMap((r) => r.picks.filter((p) => Number(p.qty) > 0).map((p) => ({ ...p, qty: Number(p.qty), itemName: r.itemName, unit: r.unit })))

function openLoss(d) {
  // 同一批次从两个仓发过的，合成一行：寄存仓里分不出来
  const picks = new Map()
  for (const p of issuedPicks(d)) picks.set(p.batchId, { ...p, qty: Number(((picks.get(p.batchId)?.qty || 0) + p.qty).toFixed(4)) })
  if (!picks.size) return ElMessage.warning('这张单没有还在寄存仓的料')
  const list = [...picks.values()]
  Object.assign(loss, { visible: true, saving: false, mo: d.mo, picks: list, batchId: list[0].batchId, qty: undefined, reason: '', password: '' })
}

function openScrap(d) {
  Object.assign(scrap, { visible: true, saving: false, mo: d.mo, picks: issuedPicks(d), reason: '', password: '' })
}

async function submitLoss() {
  if (!(loss.qty > 0) || !loss.reason.trim() || !loss.password) return ElMessage.warning('请填写损耗数量、原因和签批密码')
  loss.saving = true
  try {
    const d = await http.post(`/mfg-orders/${loss.mo.id}/material-loss`, { batchId: loss.batchId, qty: loss.qty, reason: loss.reason, password: loss.password })
    ElMessage.success('损耗已登记，寄存仓库存已扣减')
    loss.visible = false
    emit('changed', d)
  } finally {
    loss.saving = false
  }
}

async function submitScrap() {
  if (!scrap.reason.trim() || !scrap.password) return ElMessage.warning('请填写报废原因和签批密码')
  scrap.saving = true
  try {
    const d = await http.post(`/mfg-orders/${scrap.mo.id}/scrap`, { reason: scrap.reason, password: scrap.password })
    ElMessage.success(`${scrap.mo.moNo} 已整批报废，请到“质量体系”处理偏差`)
    scrap.visible = false
    emit('changed', d)
  } finally {
    scrap.saving = false
  }
}

defineExpose({ openLoss, openScrap })
</script>

<style scoped>
.top { margin-top: 0; }
.left { margin-bottom: 12px; }
</style>
