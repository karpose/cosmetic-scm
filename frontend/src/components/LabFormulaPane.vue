<template>
  <section class="lab-pane">
    <div class="sub-head">
      <b>研发配方（100% 分相试样）</b>
      <el-button v-if="canEdit && project.status === 'ACTIVE'" size="small" type="primary" plain @click="openNew">新建试样轮次</el-button>
    </div>
    <el-table :data="rows" v-loading="loading" size="small" empty-text="还没有研发配方试样记录" scrollbar-tabindex="0">
      <el-table-column label="轮次 / 名称" min-width="150">
        <template #default="{ row }"><span class="mono">R{{ row.roundNo }}</span> {{ row.name }}<div v-if="row.processNote" class="muted small">{{ row.processNote }}</div></template>
      </el-table-column>
      <el-table-column label="合计 %" width="85" align="right">
        <template #default="{ row }"><span class="mono" :class="{ bad: Math.abs(Number(row.totalPct) - 100) > 0.01 }">{{ fmtQty(row.totalPct, 4) }}%</span></template>
      </el-table-column>
      <el-table-column label="状态" width="95">
        <template #default="{ row }"><el-tag size="small" :type="row.status === 'PROMOTED' ? 'success' : row.status === 'LOCKED' ? 'warning' : 'info'" disable-transitions>{{ row.statusLabel }}</el-tag></template>
      </el-table-column>
      <el-table-column label="行数" width="60" align="right"><template #default="{ row }">{{ row.lines?.length || 0 }}</template></el-table-column>
      <el-table-column label="" width="170" align="right">
        <template #default="{ row }">
          <el-button v-if="canEdit && row.status === 'DRAFT'" size="small" text @click="lock(row)">锁定</el-button>
          <el-button v-if="canPromote && row.status === 'LOCKED'" size="small" type="primary" text @click="promote(row)">转为正式配方草稿</el-button>
          <span v-if="row.promotedVersionId" class="muted small">已转草稿</span>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dlg.visible" title="新建研发配方（100% 分相）" width="760px" append-to-body :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="配方名称 / 试样代号"><el-input v-model="dlg.name" maxlength="100" placeholder="如：保湿乳液 R1" /></el-form-item>
          <el-form-item label="目标 pH / 工艺要点（选填）"><el-input v-model="dlg.processNote" maxlength="300" placeholder="如：A相80℃溶解，B相75℃均质" /></el-form-item>
        </div>
        <div v-for="(l, i) in dlg.lines" :key="i" class="lab-row">
          <el-select v-model="l.phase" style="width:76px"><el-option v-for="p in ['A','B','C','D','E']" :key="p" :value="p" :label="`${p}相`" /></el-select>
          <el-select v-model="l.itemId" filterable placeholder="选择原料" style="flex:1">
            <el-option v-for="m in rawMaterials" :key="m.id" :value="m.id" :label="`${m.code} ${m.name}`" />
          </el-select>
          <el-input-number v-model="l.pct" :min="0" :max="100" :precision="4" :controls="false" placeholder="%" style="width:110px" />
          <el-input v-model="l.purpose" placeholder="作用（选填）" maxlength="60" style="width:120px" />
          <el-button text :disabled="dlg.lines.length === 1" @click="dlg.lines.splice(i, 1)">删</el-button>
        </div>
        <div style="display:flex;justify-content:space-between;align-items:center;margin-top:6px">
          <el-button size="small" @click="dlg.lines.push({ phase: 'A', itemId: null, pct: null, purpose: '' })">添加原料</el-button>
          <span class="small mono" :class="{ bad: Math.abs(sumPct - 100) > 0.01 }">当前合计：{{ sumPct.toFixed(4) }}%（锁定时须等于 100%）</span>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="dlg.saving" @click="save">保存试样配方</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { useRefData } from '../utils/refdata'
import { fmtQty } from '../utils/format'

const props = defineProps({ project: { type: Object, required: true } })
const emit = defineEmits(['promoted'])

const auth = useAuth()
const rd = useRefData()
const canEdit = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'RD', 'QA', 'QSO'))
const canPromote = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'RD', 'QSO'))
const rawMaterials = computed(() => rd.s.items.filter((i) => i.itemType === 'RM' && i.active))

const rows = ref([])
const loading = ref(false)
async function load() {
  if (!props.project?.id) return
  loading.value = true
  try {
    rows.value = await http.get(`/npd/projects/${props.project.id}/lab-formulas`)
  } finally {
    loading.value = false
  }
}

const dlg = reactive({ visible: false, saving: false, name: '', processNote: '', lines: [] })
const sumPct = computed(() => dlg.lines.reduce((s, l) => s + (Number(l.pct) || 0), 0))
function openNew() {
  Object.assign(dlg, { visible: true, saving: false, name: `${props.project.name} R${rows.value.length + 1}`, processNote: '', lines: [{ phase: 'A', itemId: null, pct: null, purpose: '' }] })
}
async function save() {
  const lines = dlg.lines.filter((l) => l.itemId && l.pct > 0)
  if (!dlg.name.trim() || !lines.length) return ElMessage.warning('请填写配方名称和至少一行原料')
  dlg.saving = true
  try {
    await http.post(`/npd/projects/${props.project.id}/lab-formulas`, { name: dlg.name, processNote: dlg.processNote, lines })
    ElMessage.success('研发配方已保存')
    dlg.visible = false
    load()
  } finally {
    dlg.saving = false
  }
}
async function lock(row) {
  await http.post(`/npd/projects/${props.project.id}/lab-formulas/${row.id}/lock`)
  ElMessage.success(`R${row.roundNo} 已锁定，可转为正式配方草稿`)
  load()
}
async function promote(row) {
  if (!props.project.fgItemId) return ElMessage.warning('请先为该项目关联成品物料并填写净含量')
  try {
    await ElMessageBox.confirm(`将 R${row.roundNo}（${row.name}）按关联成品的净含量折算为正式配方草稿？`, '转为正式配方草稿', { confirmButtonText: '确认转换', cancelButtonText: '取消' })
  } catch { return }
  await http.post(`/npd/projects/${props.project.id}/lab-formulas/${row.id}/promote`, { changeNote: `研发配方 R${row.roundNo} 转正式配方` })
  ElMessage.success('已生成正式配方草稿，请前往“配方与备案”补齐包材并提交签批')
  load()
  emit('promoted')
}

onMounted(load)
watch(() => props.project?.id, load)
</script>

<style scoped>
.lab-pane { margin-top: 14px; }
.sub-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
.lab-row { display: flex; gap: 6px; align-items: center; margin-bottom: 6px; }
.bad { color: var(--el-color-danger); }
</style>
