<template>
  <div class="pane">
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else>
      <el-card shadow="never">
        <div class="toolbar">
          <p class="lead">指定专门的人员处理投诉和监测不良反应，写明具备的专业知识和培训情况（GMP 第六十一、六十二条）。人数够不够由质量部门判断。</p>
          <ExportButton report="vigilance-staff" label="导出人员" />
          <el-button v-if="canEdit" type="primary" @click="openAssign">指定人员</el-button>
        </div>
      </el-card>
      <el-card shadow="never" body-style="padding:0 0 8px">
        <el-table :data="table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有指定人员">
          <el-table-column label="人员" min-width="150"><template #default="{ row }">{{ row.personName }}<div class="muted small">{{ row.dutyLabel }} · {{ row.username }}</div></template></el-table-column>
          <el-table-column label="知识和培训情况" min-width="200" prop="qualification" />
          <el-table-column label="任期" min-width="150"><template #default="{ row }">{{ row.startedOn }} 起<div v-if="row.endedOn" class="muted small">{{ row.endedOn }} 卸任：{{ row.endReason }}</div><div v-else-if="!row.usable" class="warn small">账号已停用，请卸任或换人</div></template></el-table-column>
          <el-table-column label="" width="90"><template #default="{ row }"><el-button v-if="canEdit && !row.endedOn" size="small" text type="primary" @click="Object.assign(en, { visible: true, saving: false, row, endedOn: today(), reason: '' })">卸任</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="table.page.value" v-model:size="table.size.value" :total="table.total.value" />
      </el-card>
    </template>

    <el-dialog v-model="fm.visible" title="指定人员" width="520px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="职责"><el-radio-group v-model="fm.duty" aria-label="职责"><el-radio value="COMPLAINT">投诉处理</el-radio><el-radio value="ADVERSE">不良反应监测</el-radio></el-radio-group></el-form-item>
        <el-form-item label="人员"><el-select v-model="fm.username" filterable style="width:100%"><el-option v-for="u in ledger?.candidates" :key="u.username" :value="u.username" :label="`${u.name}（${u.username}）`" /></el-select></el-form-item>
        <el-form-item label="专业知识和培训情况"><el-input v-model="fm.qualification" type="textarea" :rows="3" maxlength="500" placeholder="如：药学专业，2026 年参加不良反应监测培训并考核合格" /></el-form-item>
        <el-form-item label="开始日期"><el-date-picker v-model="fm.startedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="fm.visible = false">取消</el-button><el-button type="primary" :loading="fm.saving" @click="save">保存指定</el-button></template>
    </el-dialog>

    <el-dialog v-model="en.visible" :title="`${en.row?.personName || ''} 卸任`" width="460px">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small">分给这个人、还没提交调查的投诉会回到“待指定处理人”。</p>
        <el-form-item label="卸任日期"><el-date-picker v-model="en.endedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="future" style="width:100%" /></el-form-item>
        <el-form-item label="卸任原因"><el-input v-model="en.reason" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="en.visible = false">取消</el-button><el-button type="primary" :loading="en.saving" @click="end">登记卸任</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const emit = defineEmits(['changed'])
const auth = useAuth()
const canEdit = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const future = (d) => d > endOfToday
const ledger = ref(null)
const loader = useLoader(async () => { ledger.value = await http.get('/complaints/staff') })
const load = () => loader.run()
const table = usePaged(computed(() => ledger.value?.staff))
onMounted(load)

const fm = reactive({ visible: false, saving: false })
function openAssign() {
  Object.assign(fm, { visible: true, saving: false, duty: 'COMPLAINT', username: '', qualification: '', startedOn: today() })
}
async function save() {
  if (!fm.username || !fm.qualification.trim() || !fm.startedOn) return ElMessage.warning('请选择人员和开始日期，写明知识和培训情况')
  if (fm.saving) return
  fm.saving = true
  try {
    await http.post('/complaints/staff', { duty: fm.duty, username: fm.username, qualification: fm.qualification, startedOn: fm.startedOn })
    ElMessage.success('已指定')
    fm.visible = false
    emit('changed')
    await load()
  } finally {
    fm.saving = false
  }
}

const en = reactive({ visible: false, saving: false, row: null, endedOn: '', reason: '' })
async function end() {
  if (!en.endedOn || !en.reason.trim()) return ElMessage.warning('请填写卸任日期和原因')
  if (en.saving) return
  en.saving = true
  try {
    await http.post(`/complaints/staff/${en.row.id}/end`, { endedOn: en.endedOn, reason: en.reason })
    ElMessage.success('已登记卸任')
    en.visible = false
    emit('changed')
    await load()
  } finally {
    en.saving = false
  }
}
</script>

<style scoped>
.pane { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.lead { flex: 1 1 260px; margin: 0; }
.warn { color: var(--el-color-danger); }
</style>
