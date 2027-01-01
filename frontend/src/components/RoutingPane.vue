<template>
  <div class="panes">
    <el-card shadow="never">
      <template #header>
        <div class="ph">
          <div class="srow" style="flex:1 1 320px">
            <el-select id="rt-fg" v-model="fg" aria-label="选择成品" placeholder="选择成品" filterable style="width:min(320px, 100%)" @change="load">
              <el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" />
            </el-select>
            <ExportButton report="routings" label="导出工艺路线" />
          </div>
          <span class="muted small">自产工单发料时按现行版本生成批生产记录，没有签批过的不能发料；之后改版不影响已发料的单子。委托生产不用。分段生产的，勾上配制料体的工序，配制单和灌装单各取自己的几道。</span>
        </div>
      </template>
      <el-empty v-if="!fg" description="先选择一个成品" :image-size="60" />
      <template v-else-if="loaded">
        <el-alert v-if="!effective" type="warning" :closable="false" show-icon title="还没有生效的工艺路线，这个成品的自产工单不能发料" style="margin-bottom:12px" />
        <p v-else class="small" style="margin:0 0 12px">现行第 <b>{{ effective.versionNo }}</b> 版 <span class="muted">{{ effective.decidedBy ? `${effective.decidedBy} 于 ${fmtTime(effective.decidedAt)} 签批` : '系统升级前录入，沿用至今，没有签批记录；下次改版时要签批' }}</span></p>

        <section v-if="pending" class="pend" aria-label="待签批的工艺路线">
          <div class="vh"><el-tag type="warning" size="small" disable-transitions>待签批</el-tag><b>第 {{ pending.versionNo }} 版</b><span class="muted small">{{ pending.submittedBy }} · {{ fmtTime(pending.submittedAt) }}</span></div>
          <div class="small">变更说明：{{ pending.changeNote }}</div>
          <ul v-if="pending.changes.length" class="small"><li v-for="c in pending.changes" :key="c">{{ c }}</li></ul>
          <div class="toolbar">
            <el-button v-if="isQso" size="small" type="primary" @click="openDecide">签批工艺路线</el-button>
            <el-button v-if="canRoute" size="small" @click="withdraw">撤回</el-button>
            <span v-if="!isQso" class="muted small">等质量安全负责人签批，签批前仍按现行版本生产</span>
          </div>
        </section>

        <h3 class="sec">{{ pending ? `第 ${pending.versionNo} 版的工序` : editable ? '工序（改完提交签批）' : '工序' }}</h3>
        <div v-for="(s, i) in steps" :key="i" class="step">
          <div class="sno mono">{{ i + 1 }}</div>
          <div class="sbody">
            <div class="srow">
              <el-input v-model="s.name" :disabled="!editable" :aria-label="`第 ${i + 1} 道工序名称`" placeholder="工序名称" style="flex:1 1 180px" maxlength="100" />
              <el-checkbox v-model="s.critical" :disabled="!editable">关键工序（须他人复核）</el-checkbox>
              <el-checkbox v-model="s.requiresEquipment" :disabled="!editable">须记录设备</el-checkbox>
              <el-checkbox v-model="s.bulkStep" :disabled="!editable">配制料体的工序</el-checkbox>
            </div>
            <el-input v-model="s.instruction" :disabled="!editable" :aria-label="`第 ${i + 1} 道操作要求`" placeholder="操作要求（选填）" maxlength="500" />
            <div class="ipc-list">
              <div v-for="(ipc, j) in s.ipcs" :key="j" class="srow ipc-row">
                <el-select v-model="ipc.valueType" :disabled="!editable" size="small" style="width:92px" aria-label="检验类型">
                  <el-option value="NUMERIC" label="数值" />
                  <el-option value="QUALITATIVE" label="定性" />
                </el-select>
                <el-input v-model="ipc.name" :aria-label="`第 ${i + 1} 道工序第 ${j + 1} 项过程检验项目`" :disabled="!editable" size="small" placeholder="过程检验项目，如：温度 / 外观" style="flex:1 1 150px" maxlength="60" />
                <template v-if="ipc.valueType === 'QUALITATIVE'">
                  <el-input v-model="ipc.expectedText" :aria-label="`第 ${i + 1} 道工序第 ${j + 1} 项过程检验合格标准`" :disabled="!editable" size="small" placeholder="合格标准，如：细腻均匀无颗粒" style="flex:1 1 180px" maxlength="120" />
                </template>
                <template v-else>
                  <el-input-number v-model="ipc.ipcMin" :aria-label="`第 ${i + 1} 道工序第 ${j + 1} 项过程检验下限`" :disabled="!editable" size="small" :controls="false" placeholder="下限" style="width:82px" />
                  <el-input-number v-model="ipc.ipcMax" :aria-label="`第 ${i + 1} 道工序第 ${j + 1} 项过程检验上限`" :disabled="!editable" size="small" :controls="false" placeholder="上限" style="width:82px" />
                  <el-input v-model="ipc.ipcUnit" :aria-label="`第 ${i + 1} 道工序第 ${j + 1} 项过程检验单位`" :disabled="!editable" size="small" placeholder="单位" style="width:64px" maxlength="20" />
                </template>
                <el-button v-if="editable" text size="small" type="danger" @click="s.ipcs.splice(j, 1)">删</el-button>
              </div>
              <div v-if="editable">
                <el-button size="small" text type="primary" @click="s.ipcs.push(emptyIpc())">+ 添加过程检验项（支持多参数/定性）</el-button>
              </div>
            </div>
          </div>
          <div v-if="editable" class="sops">
            <el-button text size="small" :disabled="i === 0" aria-label="上移" @click="move(i, -1)">↑</el-button>
            <el-button text size="small" :disabled="i === steps.length - 1" aria-label="下移" @click="move(i, 1)">↓</el-button>
            <el-button text size="small" @click="steps.splice(i, 1)">删除</el-button>
          </div>
        </div>
        <el-empty v-if="!steps.length" description="还没有工序" :image-size="60" />
        <div v-if="editable" class="toolbar actions">
          <el-button size="small" @click="steps.push(emptyStep())">添加工序</el-button>
          <el-input id="rt-note" v-model="note" aria-label="变更说明" placeholder="变更说明，如：首版；乳化温度上限按验证结果放宽" maxlength="300" style="flex:1 1 240px" />
          <el-button size="small" type="primary" :loading="saving" :disabled="!steps.length" @click="submit">提交签批</el-button>
        </div>

        <details v-if="past.length" class="past">
          <summary>以前的版本（{{ past.length }}）</summary>
          <div v-for="v in past" :key="v.id" class="ver">
            <div class="vh"><el-tag :type="TAG[v.status]" size="small" disable-transitions>{{ v.statusLabel }}</el-tag><b>第 {{ v.versionNo }} 版</b>
              <span class="muted small">{{ v.submittedBy }} · {{ fmtTime(v.submittedAt) }} 提交<template v-if="v.decidedBy">，{{ v.decidedBy }} · {{ fmtTime(v.decidedAt) }} {{ DONE[v.status] }}</template></span></div>
            <div class="small">变更说明：{{ v.changeNote }}<template v-if="v.decideNote">；意见：{{ v.decideNote }}</template></div>
            <ul v-if="v.changes.length" class="small"><li v-for="c in v.changes" :key="c">{{ c }}</li></ul>
            <ol class="small muted">
              <li v-for="s in v.steps" :key="s.stepNo">
                {{ s.name }}<template v-if="s.critical">（关键）</template>
                <template v-if="s.ipcs && s.ipcs.length">，{{ s.ipcs.map(formatIpcBrief).join('；') }}</template>
                <template v-else-if="s.ipcName">，{{ s.ipcName }} {{ s.ipcMin ?? '' }}–{{ s.ipcMax ?? '' }} {{ s.ipcUnit || '' }}</template>
              </li>
            </ol>
          </div>
        </details>
      </template>
    </el-card>

    <WorkAreaPane />

    <el-dialog v-model="d.visible" :title="`签批工艺路线：第 ${pending?.versionNo ?? ''} 版`" width="500px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="结论">
          <el-radio-group v-model="d.approve" aria-label="结论"><el-radio :value="true">批准，马上生效</el-radio><el-radio :value="false">退回修改</el-radio></el-radio-group>
        </el-form-item>
        <el-form-item :label="d.approve ? '意见（选填）' : '退回原因'"><el-input id="rd-note" v-model="d.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="rd-pwd" v-model="d.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="d.visible = false">取消</el-button>
        <el-button type="primary" :loading="d.saving" @click="decide">{{ d.approve ? '批准工艺路线' : '退回工艺路线' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import ExportButton from './ExportButton.vue'
import WorkAreaPane from './WorkAreaPane.vue'
import { useAuth } from '../stores/auth'
import { fmtTime } from '../utils/format'
import { latestOnly } from '../utils/latest'

const props = defineProps({ rd: { type: Object, required: true }, initial: { type: Number, default: null } })
const TAG = { SUPERSEDED: 'info', REJECTED: 'danger', WITHDRAWN: 'info' }
const DONE = { SUPERSEDED: '签批', REJECTED: '退回', WITHDRAWN: '撤回' }

const auth = useAuth()
const canRoute = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'PRODUCTION'))
const isQso = computed(() => auth.hasAny('QSO'))
const fg = ref(props.initial)
const loaded = ref(false)
const versions = ref([])
const steps = ref([])
const note = ref('')
const saving = ref(false)
const effective = computed(() => versions.value.find((v) => v.status === 'EFFECTIVE'))
const pending = computed(() => versions.value.find((v) => v.status === 'PENDING'))
const past = computed(() => versions.value.filter((v) => v.status !== 'EFFECTIVE' && v.status !== 'PENDING'))
// 有一版在等签批时不能再改，先撤回
const editable = computed(() => canRoute.value && !pending.value)

const emptyIpc = () => ({ name: '', valueType: 'NUMERIC', ipcMin: undefined, ipcMax: undefined, ipcUnit: '', expectedText: '' })
const emptyStep = () => ({ name: '', instruction: '', critical: false, requiresEquipment: false, bulkStep: false, ipcs: [] })
function copyIpc(x) {
  return {
    name: x.name || '',
    valueType: x.valueType || 'NUMERIC',
    ipcMin: x.ipcMin ?? undefined,
    ipcMax: x.ipcMax ?? undefined,
    ipcUnit: x.ipcUnit || '',
    expectedText: x.expectedText || ''
  }
}
function copy(s) {
  let ipcs = (s.ipcs || []).map(copyIpc)
  if (!ipcs.length && s.ipcName) {
    ipcs = [{ name: s.ipcName, valueType: 'NUMERIC', ipcMin: s.ipcMin ?? undefined, ipcMax: s.ipcMax ?? undefined, ipcUnit: s.ipcUnit || '', expectedText: '' }]
  }
  return {
    name: s.name || '',
    instruction: s.instruction || '',
    critical: !!s.critical,
    requiresEquipment: !!s.requiresEquipment,
    bulkStep: !!s.bulkStep,
    ipcs
  }
}
function formatIpcBrief(x) {
  if (x.valueType === 'QUALITATIVE') return `${x.name}${x.expectedText ? `（${x.expectedText}）` : '（定性）'}`
  return `${x.name} ${x.ipcMin ?? ''}–${x.ipcMax ?? ''} ${x.ipcUnit || ''}`.trim()
}
const req = latestOnly()

// from：退回、撤回以后接着改那一版，不用从现行版本重填
function show(list, from) {
  versions.value = list
  const source = pending.value || list.find((v) => v.id === from) || effective.value
  steps.value = (source?.steps || []).map(copy)
  loaded.value = true
}
async function load() {
  const current = req()
  loaded.value = false
  note.value = ''
  const list = await http.get(`/mes/routings/${fg.value}/versions`)
  // 换了成品后旧响应才回来时要丢掉，否则 A 的工序会被存到 B 上
  if (current()) show(list, list[0]?.status === 'REJECTED' ? list[0].id : null)
}
function move(i, by) {
  const [s] = steps.value.splice(i, 1)
  steps.value.splice(i + by, 0, s)
}
async function submit() {
  if (steps.value.some((s) => !s.name.trim())) return ElMessage.warning('每道工序都要填名称')
  if (!note.value.trim()) return ElMessage.warning('请填写变更说明')
  saving.value = true
  try {
    show(await http.post(`/mes/routings/${fg.value}/versions`, {
      changeNote: note.value,
      steps: steps.value.map((s) => {
        const cleanIpcs = (s.ipcs || []).filter((x) => x.name && x.name.trim()).map((x) => ({
          name: x.name.trim(),
          valueType: x.valueType || 'NUMERIC',
          ipcMin: x.valueType === 'QUALITATIVE' ? null : (x.ipcMin ?? null),
          ipcMax: x.valueType === 'QUALITATIVE' ? null : (x.ipcMax ?? null),
          ipcUnit: x.valueType === 'QUALITATIVE' ? '' : (x.ipcUnit || ''),
          expectedText: x.valueType === 'QUALITATIVE' ? (x.expectedText || '') : ''
        }))
        const firstNum = cleanIpcs.find((x) => x.valueType === 'NUMERIC')
        return {
          name: s.name,
          instruction: s.instruction,
          critical: s.critical,
          ipcName: firstNum ? firstNum.name : '',
          ipcMin: firstNum ? firstNum.ipcMin : null,
          ipcMax: firstNum ? firstNum.ipcMax : null,
          ipcUnit: firstNum ? firstNum.ipcUnit : '',
          requiresEquipment: s.requiresEquipment,
          bulkStep: !!s.bulkStep,
          ipcs: cleanIpcs
        }
      })
    }))
    note.value = ''
    ElMessage.success('已提交，等质量安全负责人签批后生效')
  } finally {
    saving.value = false
  }
}
async function withdraw() {
  const id = pending.value.id
  show(await http.post(`/mes/routings/${fg.value}/versions/${id}/withdraw`), id)
  ElMessage.success('已撤回，可以接着改')
}

const d = reactive({ visible: false, saving: false, approve: true, note: '', password: '' })
const openDecide = () => Object.assign(d, { visible: true, saving: false, approve: true, note: '', password: '' })
async function decide() {
  if (!d.approve && !d.note.trim()) return ElMessage.warning('请填写退回原因')
  if (!d.password) return ElMessage.warning('请输入签批密码')
  d.saving = true
  try {
    const id = pending.value.id
    show(await http.post(`/mes/routings/${fg.value}/versions/${id}/decision`, { approve: d.approve, note: d.note, password: d.password }), id)
    ElMessage.success(d.approve ? '工艺路线已生效，之后发料的工单按这一版' : '已退回')
    d.visible = false
  } finally {
    d.saving = false
  }
}

onMounted(() => { if (fg.value) load() })
</script>

<style scoped>
.panes { display: grid; gap: 14px; }
.ph { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
.vh { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 13px; }
.pend { display: grid; gap: 6px; padding: 12px 14px; border-radius: 12px; border: 1px solid var(--el-color-warning-light-5); background: var(--lg-fill); }
.pend ul, .ver ul, .ver ol { margin: 0; padding-left: 20px; }
.sec { margin: 16px 0 4px; font-size: 14px; }
.actions { margin-top: 10px; }
.past { margin-top: 16px; font-size: 13px; }
.past summary { cursor: pointer; }
.ver { display: grid; gap: 4px; padding: 10px 0; border-top: 1px solid var(--lg-stroke); }
.step { display: grid; grid-template-columns: 28px minmax(0, 1fr) auto; gap: 10px; padding: 10px 0; border-top: 1px solid var(--lg-stroke); }
.sno { width: 26px; height: 26px; border-radius: 50%; display: grid; place-items: center; background: var(--lg-fill); font-size: 12px; }
.sbody { display: grid; gap: 6px; min-width: 0; }
.srow { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.ipc-list { display: grid; gap: 6px; }
.ipc-row { padding: 6px 8px; border-radius: 8px; background: var(--lg-fill); }
.sops { display: flex; flex-direction: column; align-items: flex-end; }
.sops .el-button + .el-button { margin-left: 0; }
@media (max-width: 640px) {
  .step { grid-template-columns: 28px minmax(0, 1fr); }
  .sops { grid-column: 2; flex-direction: row; justify-content: flex-end; }
}
</style>
