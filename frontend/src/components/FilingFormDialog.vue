<template>
  <el-dialog v-model="visible" :title="f.id ? `修改变更事项和生产企业：${f.fgName}` : '备案资料送审'" width="720px" destroy-on-close>
    <el-form v-loading="loading" label-position="top" @submit.prevent>
      <template v-if="!f.id">
        <p class="muted small" style="margin-top:0">质量安全负责人审核通过后才能向药监部门提交。送审后在详情里上传备案资料。</p>
        <el-form-item label="成品">
          <el-select v-model="f.fgItemId" filterable style="width:100%" :disabled="f.locked" @change="pickProduct">
            <el-option v-for="x in rd.products.value" :key="x.id" :value="x.id" :label="`${x.code} ${x.name}`" />
          </el-select>
        </el-form-item>
        <p v-if="f.fgItemId && !loading" class="small now">{{ current ? `现行：${current.filingTypeLabel} ${current.filingNo}，填报的生产企业：${names(current)}` : '现在没有已完成的注册备案' }}</p>
        <el-form-item label="对应配方版本（配方变更的备案必须选）">
          <el-select v-model="f.formulaVersionId" clearable style="width:100%" :disabled="f.locked">
            <el-option v-for="v in versionsOf(f.fgItemId)" :key="v.id" :value="v.id" :label="`V${v.versionNo}（${v.statusLabel}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型"><el-select v-model="f.filingType" style="width:100%"><el-option value="GENERAL" label="普通化妆品备案" /><el-option value="SPECIAL" label="特殊化妆品注册" /></el-select></el-form-item>
        <el-form-item label="申请类别"><el-select v-model="f.applyKind" placeholder="首次、变更或延续" style="width:100%"><el-option value="INITIAL" label="首次" /><el-option value="CHANGE" label="变更" /><el-option value="RENEWAL" label="延续（只有特殊化妆品注册证）" /></el-select></el-form-item>
      </template>
      <template v-if="f.applyKind === 'CHANGE'">
        <el-form-item label="变更哪些事项（可多选）">
          <el-select v-model="f.items" multiple style="width:100%">
            <el-option v-for="o in options" :key="o.item" :value="o.item" :label="o.label" />
          </el-select>
        </el-form-item>
        <div v-for="o in chosen" :key="o.item" class="change">
          <b>{{ o.label }}</b> <span class="muted small">{{ o.basis }}</span>
          <p class="muted small">要准备：{{ o.materials }}。</p>
          <el-input v-model="f.details[o.item]" maxlength="500" :aria-label="`${o.label}从什么改成什么`" placeholder="从什么改成什么" />
        </div>
        <p class="muted small">依据《化妆品注册备案资料管理规定》第四章，资料是概括，以原文和平台要求为准。产品名称、配方等变化实质上成为新产品的，要重新注册或备案，不能按变更办。</p>
      </template>
      <el-form-item v-if="needFactories" :label="f.applyKind === 'CHANGE' ? '变更后的全部生产企业（不只是新增的）' : '填报的生产企业'">
        <el-select v-model="f.factoryIds" multiple filterable style="width:100%">
          <el-option v-for="p in rd.factories.value" :key="p.id" :value="p.id" :label="p.name" />
        </el-select>
      </el-form-item>
      <div v-if="!f.id" class="form-grid">
        <el-form-item label="境内责任人（进口品选填）"><el-input v-model="f.domesticAgent" maxlength="120" placeholder="进口化妆品境内责任人名称" /></el-form-item>
        <el-form-item label="境外 GMP 凭证号（进口品选填）"><el-input v-model="f.overseasGmpRef" maxlength="120" placeholder="境外生产质量管理规范证明编号" /></el-form-item>
      </div>
      <el-form-item v-if="!f.id" label="备注（选填）"><el-input v-model="f.note" maxlength="300" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="loading" @click="save">{{ f.id ? '保存修改' : '送质量安全负责人审核' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useRefData } from '../utils/refdata'

// 备案资料送审；退回整改时用来改变更事项和生产企业
const props = defineProps({ versions: { type: Array, default: () => [] }, filings: { type: Array, default: () => [] } })
const emit = defineEmits(['saved'])

const rd = useRefData()
const visible = ref(false)
const loading = ref(false)
const saving = ref(false)
const options = ref([])
const f = reactive({ id: null, fgName: '', locked: false, fgItemId: null, formulaVersionId: null, filingType: 'GENERAL', applyKind: null, note: '', domesticAgent: '', overseasGmpRef: '', items: [], details: {}, factoryIds: [] })

const versionsOf = (fgId) => props.versions.filter((v) => v.fgItemId === fgId && v.status !== 'DISCARDED')
const current = computed(() => props.filings.find((x) => x.fgItemId === f.fgItemId && x.current))
const names = (row) => row.factories.map((x) => x.name).join('、') || '还没有登记'
const chosen = computed(() => options.value.filter((o) => f.items.includes(o.item)))
const needFactories = computed(() => f.applyKind === 'INITIAL' || (f.applyKind === 'CHANGE' && f.items.includes('FACTORY')))

// 类型和生产企业先按现行的那条带出来
function pickProduct() {
  if (!f.locked) f.formulaVersionId = null
  f.factoryIds = current.value?.factories.map((x) => x.factoryId) ?? []
  if (current.value?.filedDate) f.filingType = current.value.filingType
}

async function prepare() {
  visible.value = true
  loading.value = true
  try {
    const [o] = await Promise.all([options.value.length ? options.value : http.get('/plm/filings/change-items'), rd.ready()])
    options.value = o
  } finally {
    loading.value = false
  }
}
/** version 从配方版本卡片上打开时带过来 */
function open(version) {
  Object.assign(f, {
    id: null, fgName: '', locked: !!version, fgItemId: version?.fgItemId ?? null, formulaVersionId: version?.id ?? null, filingType: 'GENERAL', note: '', domesticAgent: '', overseasGmpRef: '', details: {}, factoryIds: [],
    applyKind: version ? (version.firstVersion ? 'INITIAL' : 'CHANGE') : null, items: version && !version.firstVersion ? ['FORMULA'] : []
  })
  if (version) pickProduct()
  return prepare()
}
function edit(row) {
  Object.assign(f, {
    id: row.id, fgName: row.fgName, locked: true, fgItemId: row.fgItemId, formulaVersionId: row.formulaVersionId, applyKind: row.applyKind, items: row.changes.map((c) => c.item),
    details: Object.fromEntries(row.changes.map((c) => [c.item, c.detail])), factoryIds: row.factories.map((x) => x.factoryId)
  })
  return prepare()
}
defineExpose({ open, edit })

async function save() {
  if (!f.fgItemId || !f.applyKind) return ElMessage.warning('请选择成品和申请类别')
  if (f.applyKind === 'CHANGE' && !f.items.length) return ElMessage.warning('请选择变更哪些事项')
  const version = props.versions.find((v) => v.id === f.formulaVersionId)
  if (version?.needsFiling && f.applyKind !== 'INITIAL' && !(f.applyKind === 'CHANGE' && f.items.includes('FORMULA'))) {
    return ElMessage.warning('原料发生变化，请办理首次注册备案，或在变更事项中选择配方并填写变更内容')
  }
  const blank = f.applyKind === 'CHANGE' && chosen.value.find((o) => !f.details[o.item]?.trim())
  if (blank) return ElMessage.warning(`请写明“${blank.label}”从什么改成什么`)
  if (needFactories.value && !f.factoryIds.length) return ElMessage.warning('请选择填报的生产企业')
  const content = {
    changes: f.applyKind === 'CHANGE' ? chosen.value.map((o) => ({ item: o.item, detail: f.details[o.item] })) : [],
    factoryIds: needFactories.value ? f.factoryIds : []
  }
  saving.value = true
  try {
    const row = f.id ? await http.post(`/plm/filings/${f.id}/content`, content)
      : await http.post('/plm/filings', { fgItemId: f.fgItemId, formulaVersionId: f.formulaVersionId, filingType: f.filingType, applyKind: f.applyKind, note: f.note, domesticAgent: f.domesticAgent || null, overseasGmpRef: f.overseasGmpRef || null, ...content })
    ElMessage.success(f.id ? '已保存修改' : '备案资料已送审，请在详情里上传资料')
    visible.value = false
    emit('saved', row)
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.now { margin: -8px 0 12px; }
.change { border-left: 2px solid var(--el-border-color); padding-left: 10px; margin: 0 0 14px; }
.change p { margin: 2px 0 6px; }
</style>
