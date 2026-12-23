<template>
  <el-card shadow="never">
    <template #header>
      <span class="muted small">选原料、填含量或用量，马上看到每件和每公斤的原料成本。包材、损耗和加工费不算。可以不选成品先试；试算不保存，满意了再建成配方。</span>
    </template>
    <div class="head">
      <label class="f"><span class="small">成品（选填）</span>
        <el-select v-model="fgItemId" aria-label="成品" filterable clearable placeholder="还没建成品可以不选" style="width:100%">
          <el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" />
        </el-select>
      </label>
      <label class="f"><span class="small">每件净含量（g）</span>
        <el-input-number v-if="fgNet" :model-value="fgNet" aria-label="每件净含量（g）" disabled :controls="false" style="width:100%" />
        <el-input-number v-else v-model="netG" aria-label="每件净含量（g）" :min="0" :precision="3" :controls="false" placeholder="如 30" style="width:100%" />
      </label>
      <div class="f"><span class="small">原料怎么填</span>
        <el-radio-group :model-value="mode" aria-label="原料怎么填" :disabled="switching" @change="switchMode"><el-radio-button value="PCT">含量 %</el-radio-button><el-radio-button value="QTY">每件用量</el-radio-button></el-radio-group>
      </div>
      <el-button v-if="effective" @click="loadCurrent">带入生效配方 V{{ effective.versionNo }}</el-button>
    </div>

    <div v-for="(l, i) in rows" :key="l.key" class="trial-row">
      <el-select v-model="l.itemId" :aria-label="`第 ${i + 1} 行原料`" placeholder="选择原料" filterable @change="l.value = null">
        <el-option v-for="m in rawMaterials" :key="m.id" :value="m.id" :label="`${m.code} ${m.name}${m.banned ? '（禁用）' : ''}`" />
      </el-select>
      <el-input-number v-model="l.value" :aria-label="`第 ${i + 1} 行${byPct ? '含量' : '每件用量'}`" :min="0" :max="byPct ? 100 : undefined" :precision="6" :controls="false" :placeholder="byPct ? '含量' : '每件用量'" style="width:100%" />
      <span class="muted small unit">{{ byPct ? '%' : rd.item(l.itemId)?.unit || '' }}</span>
      <el-button text :aria-label="`删除第 ${i + 1} 行`" :disabled="rows.length === 1" @click="rows.splice(i, 1)">删除</el-button>
    </div>
    <el-button size="small" @click="rows.push(empty())">添加一行</el-button>

    <FormulaCost :fg-item-id="fgItemId || null" :net-g="fgNet || netG || null" :lines="lines" @result="(r) => (result = r)" />

    <div v-if="canEdit" class="toolbar" style="margin-top:12px">
      <el-button type="primary" :disabled="!!blocked" @click="makeDraft">{{ effective || !fgItemId ? '用这个配方发起变更' : '用这个配方录入首版' }}</el-button>
      <span v-if="blocked" class="muted small">{{ blocked }}</span>
    </div>
  </el-card>
</template>

<script setup>
import { computed, ref } from 'vue'
import FormulaCost from './FormulaCost.vue'

const props = defineProps({
  rd: { type: Object, required: true },
  versions: { type: Array, required: true },
  canEdit: { type: Boolean, default: false }
})
const emit = defineEmits(['draft'])

let key = 0
const empty = () => ({ key: ++key, itemId: null, value: null, supplyMode: 'BRAND' })
const fgItemId = ref(null)
const netG = ref(null)
const mode = ref('PCT')
const rows = ref([empty()])
const result = ref(null)

const fg = computed(() => props.rd.item(fgItemId.value))
const fgNet = computed(() => (fg.value?.netG ? Number(fg.value.netG) : null))
const mine = computed(() => props.versions.filter((v) => v.fgItemId === fgItemId.value))
const effective = computed(() => mine.value.find((v) => v.status === 'EFFECTIVE'))
const inProgress = computed(() => mine.value.find((v) => v.status === 'DRAFT' || v.status === 'PENDING'))
const isRaw = (id) => props.rd.item(id)?.itemType === 'RM'
const rawMaterials = computed(() => props.rd.materials.value.filter((m) => m.itemType === 'RM'))
const byPct = computed(() => mode.value === 'PCT')
const filled = computed(() => rows.value.filter((l) => l.itemId && l.value > 0))
const lines = computed(() => filled.value.map((l) => (byPct.value ? { itemId: l.itemId, contentPct: l.value } : { itemId: l.itemId, qtyPer: l.value })))
// 换填法时按算好的结果换算，结果没回来之前不能切
const switching = computed(() => filled.value.length > 0 && !result.value)

function switchMode(to) {
  const field = to === 'PCT' ? 'contentPct' : 'qtyPer'
  filled.value.forEach((l, i) => {
    const v = result.value?.lines[i]?.[field]
    l.value = v == null ? null : Number(v)
  })
  mode.value = to
}
function loadCurrent() {
  mode.value = 'QTY'
  rows.value = effective.value.lines.filter((l) => isRaw(l.itemId)).map((l) => ({ ...empty(), itemId: l.itemId, value: Number(l.qtyPer), supplyMode: l.supplyMode }))
}

const blocked = computed(() => {
  if (!fgItemId.value) return '选了成品才能建成配方。'
  if (inProgress.value) return `这个成品的 V${inProgress.value.versionNo} 还没处理完（${inProgress.value.statusLabel}），处理完才能再建。`
  if (rows.value.some((l) => l.itemId && !(l.value > 0))) return '有原料还没填用量。'
  if (!result.value) return '先选原料、填用量。'
  if (new Set(filled.value.map((l) => l.itemId)).size !== filled.value.length) return '同一原料只能出现一次，请合并。'
  if (result.value.lines.some((l) => l.qtyPer == null)) return '有原料换算不出每件用量，请先改好。'
  return ''
})
function makeDraft() {
  // 包材没在这里填：改配方的沿用生效配方的包材，首版的到弹窗里补
  const packs = (effective.value?.lines || []).filter((l) => !isRaw(l.itemId)).map((l) => ({ itemId: l.itemId, qtyPer: Number(l.qtyPer), supplyMode: l.supplyMode }))
  emit('draft', {
    fg: fg.value, first: !effective.value,
    lines: [...filled.value.map((l, i) => ({ itemId: l.itemId, qtyPer: Number(result.value.lines[i].qtyPer), supplyMode: l.supplyMode })), ...packs]
  })
}
</script>

<style scoped>
.head { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1fr) auto auto; gap: 12px; align-items: end; margin-bottom: 14px; }
.f { display: grid; gap: 4px; min-width: 0; }
.trial-row { display: grid; grid-template-columns: minmax(0, 1fr) 150px 34px auto; gap: 8px; align-items: center; margin-bottom: 8px; }
.unit { white-space: nowrap; }
@media (max-width: 768px) {
  .head { grid-template-columns: minmax(0, 1fr); }
  .trial-row { grid-template-columns: minmax(0, 1fr) 34px auto; }
  .trial-row > :first-child { grid-column: 1 / -1; }
}
</style>
