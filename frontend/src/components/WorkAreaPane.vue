<template>
  <el-card shadow="never">
    <template #header>
      <div class="ph">
        <div><b>生产区域</b> <span class="muted small">清场时从这里选。一个区域同一时间只做一张单，做完完工后清场才能给下一张。绑定环境监测区域后，批生产记录会自动带出生产期间温湿度快照。</span></div>
        <el-button v-if="canEdit" size="small" @click="add">登记生产区域</el-button>
      </div>
    </template>
    <el-table :data="rows" size="small" scrollbar-tabindex="0" empty-text="还没有登记生产区域，登记后才能做开工前清场">
      <el-table-column label="区域" min-width="140"><template #default="{ row }">{{ row.name }}<div v-if="row.note" class="muted small">{{ row.note }}</div></template></el-table-column>
      <el-table-column label="关联环境监测区" min-width="140"><template #default="{ row }"><span v-if="row.storageAreaName">{{ row.storageAreaName }}</span><span v-else class="muted">未关联</span></template></el-table-column>
      <el-table-column label="现在" min-width="110"><template #default="{ row }"><span v-if="!row.active" class="muted">已停用</span><span v-else-if="row.usedBy">在做 <span class="mono">{{ row.usedBy }}</span></span><span v-else class="muted">空闲</span></template></el-table-column>
      <el-table-column v-if="canEdit" label="" width="130"><template #default="{ row }">
        <el-button size="small" text @click="edit(row)">编辑</el-button>
        <el-button size="small" text :aria-label="`${row.active ? '停用' : '启用'}${row.name}`" @click="toggle(row)">{{ row.active ? '停用' : '启用' }}</el-button>
      </template></el-table-column>
    </el-table>

    <el-dialog v-model="f.visible" :title="f.id ? `编辑生产区域：${f.name}` : '登记生产区域'" width="460px" append-to-body>
      <el-form label-position="top" @submit.prevent="save">
        <el-form-item v-if="!f.id" label="区域名称"><el-input id="wa-name" v-model="f.name" maxlength="100" placeholder="如：1 号车间灌装间" /></el-form-item>
        <el-form-item label="关联环境监测区域（选填）">
          <el-select v-model="f.storageAreaId" clearable filterable placeholder="选择温湿度监测区域" style="width:100%">
            <el-option v-for="sa in storageAreas" :key="sa.id" :value="sa.id" :label="`${sa.code} ${sa.name}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="说明（选填）"><el-input id="wa-note" v-model="f.note" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="f.visible = false">取消</el-button>
        <el-button type="primary" :loading="f.saving" @click="save">{{ f.id ? '保存修改' : '登记区域' }}</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'

const auth = useAuth()
const canEdit = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'QA', 'QSO'))
const rows = ref([])
const storageAreas = ref([])
const f = reactive({ visible: false, saving: false, id: null, name: '', note: '', storageAreaId: null })
const load = async () => {
  const [areas, envs] = await Promise.all([
    http.get('/mes/areas'),
    http.get('/storage-env/areas', { silent: true }).catch(() => [])
  ])
  rows.value = areas
  storageAreas.value = envs || []
}
const add = () => Object.assign(f, { visible: true, saving: false, id: null, name: '', note: '', storageAreaId: null })
const edit = (row) => Object.assign(f, { visible: true, saving: false, id: row.id, name: row.name, note: row.note || '', storageAreaId: row.storageAreaId || null })
async function save() {
  if (!f.id && !f.name.trim()) return ElMessage.warning('请填写区域名称')
  f.saving = true
  try {
    if (f.id) {
      await http.put(`/mes/areas/${f.id}`, { storageAreaId: f.storageAreaId || null, note: f.note })
      ElMessage.success('生产区域已更新')
    } else {
      await http.post('/mes/areas', { name: f.name, note: f.note, storageAreaId: f.storageAreaId || null })
      ElMessage.success('区域已登记')
    }
    f.visible = false
    load()
  } finally {
    f.saving = false
  }
}
async function toggle(row) {
  await http.post(`/mes/areas/${row.id}/active`, null, { params: { value: !row.active } })
  load()
}
onMounted(load)
</script>

<style scoped>
.ph { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
</style>
