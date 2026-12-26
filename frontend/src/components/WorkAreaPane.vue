<template>
  <el-card shadow="never">
    <template #header>
      <div class="ph">
        <div><b>生产区域</b> <span class="muted small">清场时从这里选。一个区域同一时间只做一张单，做完完工后清场才能给下一张。</span></div>
        <el-button v-if="canEdit" size="small" @click="add">登记生产区域</el-button>
      </div>
    </template>
    <el-table :data="rows" size="small" scrollbar-tabindex="0" empty-text="还没有登记生产区域，登记后才能做开工前清场">
      <el-table-column label="区域" min-width="120"><template #default="{ row }">{{ row.name }}<div v-if="row.note" class="muted small">{{ row.note }}</div></template></el-table-column>
      <el-table-column label="现在" min-width="110"><template #default="{ row }"><span v-if="!row.active" class="muted">已停用</span><span v-else-if="row.usedBy">在做 <span class="mono">{{ row.usedBy }}</span></span><span v-else class="muted">空闲</span></template></el-table-column>
      <el-table-column v-if="canEdit" label="" width="80"><template #default="{ row }"><el-button size="small" text :aria-label="`${row.active ? '停用' : '启用'}${row.name}`" @click="toggle(row)">{{ row.active ? '停用' : '启用' }}</el-button></template></el-table-column>
    </el-table>

    <el-dialog v-model="f.visible" title="登记生产区域" width="440px" append-to-body>
      <el-form label-position="top" @submit.prevent="save">
        <el-form-item label="区域名称"><el-input id="wa-name" v-model="f.name" maxlength="100" placeholder="如：1 号车间灌装间" /></el-form-item>
        <el-form-item label="说明（选填）"><el-input id="wa-note" v-model="f.note" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="f.visible = false">取消</el-button>
        <el-button type="primary" :loading="f.saving" @click="save">登记区域</el-button>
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
const f = reactive({ visible: false, saving: false, name: '', note: '' })
const load = async () => { rows.value = await http.get('/mes/areas') }
const add = () => Object.assign(f, { visible: true, saving: false, name: '', note: '' })
async function save() {
  if (!f.name.trim()) return ElMessage.warning('请填写区域名称')
  f.saving = true
  try {
    await http.post('/mes/areas', { name: f.name, note: f.note })
    ElMessage.success('区域已登记')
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
