<template>
  <div v-loading="loader.loading.value" class="records">
    <div class="toolbar">
      <el-date-picker v-model="year" type="year" value-format="YYYY" clearable aria-label="按业务年份查找记录"
                      placeholder="按年份查看历史" :disabled="loader.loading.value" @change="reload" />
      <span class="muted small">{{ year ? year + ' 年记录' : '每类最近 300 条' }} · 周期按今天核对，导出包含全部年份</span>
    </div>
    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="loader.run()" />
    <template v-else-if="ledger">
      <el-card v-for="section in sections" :key="section.key">
        <div class="toolbar">
          <h3>{{ section.title }}记录</h3>
          <ExportButton :report="section.report" :label="'导出' + section.title" />
          <el-button type="primary" @click="open(section.key)">登记{{ section.title }}</el-button>
        </div>
        <p>{{ ledger.status[section.status].detail }}</p>
        <el-table :data="section.table.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="暂无登记记录">
          <el-table-column label="日期 / 复核人" min-width="136">
            <template #default="{ row }">{{ row.recordDate }}<div>{{ row.reviewer }} · #{{ row.id }}</div></template>
          </el-table-column>
          <el-table-column v-if="section.key === 'reviews'" label="复核范围 / 结果" min-width="220">
            <template #default="{ row }">
              {{ row.reviewScope }} · {{ row.accountCount }} 个账号
              <div>{{ row.issuesFound ? '发现问题' : '未发现问题' }} · {{ row.resolution }}</div>
            </template>
          </el-table-column>
          <el-table-column v-else label="备份 / 恢复环境" min-width="220">
            <template #default="{ row }">
              {{ row.backupRef }} → {{ row.restoreEnv }}
              <div :class="{ bad: !row.successful }">{{ row.successful ? '成功' : '失败' }} · 执行人 {{ row.performedBy }}
                <span v-if="row.durationMinutes != null"> · {{ row.durationMinutes }} 分钟</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">{{ row.voidedAt ? '已作废' : '有效' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="selected = row">{{ section.key === 'reviews' ? '详情' : '详情与附件' }}</el-button>
              <el-button v-if="!row.voidedAt" link type="danger" @click="invalidate(section, row)">作废</el-button>
            </template>
          </el-table-column>
        </el-table>
        <ListPager v-model:page="section.table.page.value" v-model:size="section.table.size.value" :total="section.table.total.value" />
      </el-card>
    </template>

    <el-dialog v-model="visible" :title="review ? '登记账号权限复核' : '登记备份恢复演练'" width="620px"
               :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving" destroy-on-close>
      <p>复核人 {{ auth.user?.username }} · 登记后只能写明原因作废。</p>
      <el-form label-position="top" @submit.prevent="save">
        <el-form-item :label="review ? '复核日期' : '演练日期'" required>
          <el-date-picker v-model="form.recordDate" type="date" value-format="YYYY-MM-DD" />
        </el-form-item>
        <template v-if="review">
          <details>
            <summary>当前在用内部账号及角色（{{ ledger.accounts.length }} 个，保存时重新取快照）</summary>
            <div v-for="a in ledger.accounts" :key="a.id">{{ a.username }} · {{ a.displayName }} · {{ a.roles.join('、') }}</div>
          </details>
          <el-form-item label="复核范围" required><el-input v-model="form.reviewScope" type="textarea" maxlength="500" /></el-form-item>
          <el-form-item label="是否发现问题" required>
            <el-radio-group v-model="form.issuesFound" aria-label="是否发现问题">
              <el-radio :value="true">是</el-radio><el-radio :value="false">否</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="发现的问题" :required="form.issuesFound === true"><el-input v-model="form.findings" type="textarea" maxlength="2000" /></el-form-item>
          <el-form-item label="处理结果" required><el-input v-model="form.resolution" type="textarea" maxlength="2000" /></el-form-item>
        </template>
        <template v-else>
          <el-form-item label="备份文件名或时间点" required><el-input v-model="form.backupRef" maxlength="255" /></el-form-item>
          <el-form-item label="恢复环境" required><el-input v-model="form.restoreEnv" maxlength="255" /></el-form-item>
          <el-form-item label="执行人" required>
            <el-select v-model="form.performerId" filterable placeholder="请选择其他在用内部账号">
              <el-option v-for="a in ledger.accounts" :key="a.id" :value="a.id" :label="a.displayName + ' · ' + a.username"
                         :disabled="a.username === auth.user?.username" />
            </el-select>
          </el-form-item>
          <el-form-item label="核对内容" required><el-input v-model="form.checksDone" type="textarea" maxlength="2000" /></el-form-item>
          <el-form-item label="演练结果" required>
            <el-radio-group v-model="form.successful" aria-label="演练结果">
              <el-radio :value="true">成功</el-radio><el-radio :value="false">失败</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="用时（分钟，选填）"><el-input-number v-model="form.durationMinutes" :min="0" :precision="0" /></el-form-item>
          <p>登记后可在“详情与附件”上传演练报告，请勿上传实际备份文件。</p>
        </template>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">{{ review ? '保存复核记录' : '保存演练记录' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog :model-value="!!selected" title="记录详情" width="640px" destroy-on-close @close="selected = null">
      <div v-if="selected" class="detail">
        <p>#{{ selected.id }} · {{ selected.recordDate }} · 复核人 {{ selected.reviewer }} · 登记于 {{ fmtTime(selected.createdAt) }}</p>
        <template v-if="selected.accountSnapshot != null">
          <p>复核范围　{{ selected.reviewScope }}</p>
          <p>{{ selected.issuesFound ? '发现问题' : '未发现问题' }}　{{ selected.findings }}</p>
          <p>处理结果　{{ selected.resolution }}</p>
          <h4>登记时在用内部账号及角色（{{ selected.accountCount }} 个）</h4>
          <div>{{ selected.accountSnapshot }}</div>
        </template>
        <template v-else>
          <p>{{ selected.backupRef }} → {{ selected.restoreEnv }}</p>
          <p>执行人 {{ selected.performedBy }} · {{ selected.successful ? '成功' : '失败' }} · 用时 {{ selected.durationMinutes ?? '未填' }} 分钟</p>
          <p>核对内容　{{ selected.checksDone }}</p>
          <AttachmentList owner-type="BACKUP_DRILL" :owner-id="selected.id" :can-upload="!selected.voidedAt" notice="请勿上传实际备份文件。" />
        </template>
        <p v-if="selected.voidedAt">{{ selected.voidedBy }} 于 {{ fmtTime(selected.voidedAt) }} 作废，原因　{{ selected.voidReason }}</p>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const auth = useAuth()
const ledger = ref(null)
const year = ref(null)
const request = latestOnly()
const loader = useLoader(async () => {
  const current = request()
  const data = await http.get('/qms/records', { params: { year: year.value || undefined } })
  if (current()) ledger.value = data
})
function reload() {
  for (const section of sections) section.table.page.value = 1
  return loader.run()
}
onMounted(() => loader.run())
const sections = [
  { key: 'reviews', status: 'review', title: '账号权限复核', report: 'access-reviews', table: usePaged(computed(() => ledger.value?.reviews)) },
  { key: 'drills', status: 'drill', title: '备份恢复演练', report: 'backup-drills', table: usePaged(computed(() => ledger.value?.drills)) }
]
const selected = ref(null)
const visible = ref(false)
const saving = ref(false)
const form = ref({})
const review = ref(false)
function open(key) {
  review.value = key === 'reviews'
  form.value = { recordDate: today() }
  visible.value = true
}
async function save() {
  if (saving.value) return
  saving.value = true
  try {
    const saved = await http.post(`/qms/records/${review.value ? 'reviews' : 'drills'}`, form.value)
    visible.value = false
    ElMessage.success('已登记')
    if (year.value) year.value = saved.recordDate.slice(0, 4)
    await reload()
  } finally {
    saving.value = false
  }
}
async function invalidate(section, row) {
  const answer = await ElMessageBox.prompt(`作废 ${row.recordDate} 的${section.title} #${row.id}，请填写原因`, '作废记录', {
    confirmButtonText: '作废记录', cancelButtonText: '取消',
    inputValidator: value => !!value?.trim() && value.length <= 500 || '请填写不超过 500 字的原因'
  }).catch(() => null)
  if (!answer) return
  await http.post(`/qms/records/${section.key}/${row.id}/void`, { reason: answer.value })
  ElMessage.success('已作废')
  await loader.run()
}
</script>

<style scoped>
.records { display: grid; gap: 16px; grid-template-columns: minmax(0, 1fr); }
.toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
h3 { margin: 0 auto 0 0; }
.detail { white-space: pre-wrap; overflow-wrap: anywhere; }
details { margin-bottom: 16px; }
summary { cursor: pointer; color: var(--el-color-primary); }
</style>
