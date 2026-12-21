<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>组织机构</h2>
        <p>法定代表人、被委托人和各部门的质量安全职责（检查要点委托生产版第 1、3 项，《企业落实化妆品质量安全主体责任监督管理规定》第四至六条）。法定代表人对化妆品质量安全工作全面负责，可以书面委托他人代为履行；注册备案、生产质量管理、产品销售等环节要有负责的部门和负责人，书面写明职责。</p>
      </div>
      <div class="toolbar">
        <el-button :loading="loader.loading.value" @click="load">刷新</el-button>
        <ExportButton report="org-structure" />
        <el-button v-if="isAdmin" @click="openRep">登记法定代表人</el-button>
        <el-button v-if="canDept" type="primary" @click="openDept()">新增部门</el-button>
      </div>
    </div>

    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else-if="data">
      <el-alert v-if="data.problems.length" type="warning" :closable="false" show-icon class="block" title="要处理的事项">
        <ul class="problems"><li v-for="(p, i) in data.problems" :key="i">{{ p }}</li></ul>
      </el-alert>

      <el-card shadow="never" class="block">
        <template #header><b>法定代表人</b><span class="muted small"> · 没有法定代表人的企业登记主要负责人</span></template>
        <template v-if="cur">
          <div class="kv-grid">
            <div class="kv"><span class="muted small">{{ cur.titleLabel }}</span><b>{{ cur.personName }}</b><span v-if="cur.username" class="muted small">账号 {{ cur.username }}</span></div>
            <div class="kv"><span class="muted small">任职日期</span>{{ cur.appointedOn }}<span class="muted small">{{ cur.createdBy }} {{ fmtTime(cur.createdAt) }} 登记</span></div>
            <div v-if="cur.note" class="kv"><span class="muted small">说明</span>{{ cur.note }}</div>
          </div>
          <AttachmentList owner-type="LEGAL_REP" :owner-id="cur.id" :can-upload="isAdmin" title="任职证明（营业执照或任命文件）" />
          <div v-if="isAdmin" class="actions"><el-button size="small" type="danger" text @click="endRep(cur)">卸任</el-button></div>
        </template>
        <el-alert v-else type="warning" :closable="false" show-icon title="还没有登记法定代表人"
                  :description="isAdmin ? '点“登记法定代表人”录入姓名和任职日期，再上传营业执照或任命文件。' : '请管理员在本页登记。'" />
      </el-card>

      <el-card shadow="never" class="block">
        <template #header>
          <b>被委托人</b><span class="muted small"> · 法定代表人书面委托代为履行质量安全全面管理职责的人，按授权委托书登记</span>
          <el-button v-if="isAdmin && cur" size="small" style="float:right" @click="openProxy">登记授权委托</el-button>
        </template>
        <el-table :data="data.proxies" empty-text="没有委托他人代为履行" scrollbar-tabindex="0">
          <el-table-column label="编号" width="140"><template #default="{ row }"><span class="mono">{{ row.proxyNo }}</span><div class="muted small">{{ row.repName }} 委托</div></template></el-table-column>
          <el-table-column label="被委托人" min-width="120"><template #default="{ row }">{{ row.personName }}<div class="muted small">{{ row.jobTitle }}</div></template></el-table-column>
          <el-table-column label="职责和权限" min-width="220"><template #default="{ row }">{{ row.duties }}<div class="muted small">权限：{{ row.powers }}</div></template></el-table-column>
          <el-table-column label="期限" width="180"><template #default="{ row }"><span class="mono small">{{ row.validFrom }} 至 {{ row.validTo || '长期' }}</span><div class="muted small">{{ row.signedOn }} 签订</div></template></el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag :type="STATE_TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag>
              <div v-if="row.status === 'ACTIVE' && !row.hasFile" class="warn small">缺授权委托书</div>
              <div v-if="row.revokeReason" class="muted small">{{ row.revokeReason }}</div>
            </template>
          </el-table-column>
          <el-table-column label="" width="130" :fixed="narrow ? false : 'right'">
            <template #default="{ row }">
              <el-button size="small" text @click="openProxyFiles(row)">授权委托书</el-button>
              <el-button v-if="isAdmin && row.status === 'ACTIVE'" size="small" text type="danger" @click="revokeProxy(row)">撤销</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" class="block">
        <template #header><b>部门和质量安全职责</b><span class="muted small"> · 带“必须有”的环节要有在用的负责部门</span></template>
        <div class="coverage">
          <div v-for="c in data.coverage" :key="c.function" class="cov">
            <el-tag :type="c.departments.length ? 'success' : c.required ? 'danger' : 'info'" size="small" disable-transitions>{{ c.departments.length ? '有' : '没有' }}</el-tag>
            <span>{{ c.label }}<span v-if="c.required" class="muted small">（必须有）</span></span>
            <span class="muted small">{{ c.departments.join('、') }}</span>
          </div>
        </div>
        <el-table :data="data.departments" empty-text="还没有登记部门" scrollbar-tabindex="0">
          <el-table-column label="部门" min-width="130">
            <template #default="{ row }">{{ row.name }}<el-tag v-if="!row.active" size="small" type="info" disable-transitions style="margin-left:4px">停用</el-tag><div class="muted small">{{ row.functionLabels }}</div></template>
          </el-table-column>
          <el-table-column label="负责人" min-width="120">
            <template #default="{ row }">{{ row.head.name }}<div class="muted small mono">{{ row.head.username }}</div><div v-if="!row.head.usable" class="warn small">账号已停用</div></template>
          </el-table-column>
          <el-table-column label="管理人员" min-width="140"><template #default="{ row }"><span class="small">{{ row.staff.map((p) => p.name).join('、') || '—' }}</span></template></el-table-column>
          <el-table-column label="职责" min-width="240"><template #default="{ row }"><span class="small pre">{{ row.duties }}</span></template></el-table-column>
          <el-table-column v-if="canDept" label="" width="80" :fixed="narrow ? false : 'right'">
            <template #default="{ row }"><el-button size="small" text @click="openDept(row)">修改</el-button></template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card v-if="data.reps.length > 1" shadow="never" class="block">
        <template #header><b>历任</b></template>
        <el-table :data="data.reps" scrollbar-tabindex="0">
          <el-table-column label="编号" width="140"><template #default="{ row }"><span class="mono">{{ row.repNo }}</span></template></el-table-column>
          <el-table-column label="姓名" min-width="120"><template #default="{ row }">{{ row.personName }}<div class="muted small">{{ row.titleLabel }}</div></template></el-table-column>
          <el-table-column label="任职" min-width="200"><template #default="{ row }"><span class="small">{{ row.appointedOn }} 起<template v-if="row.endedOn">，{{ row.endedOn }} 卸任（{{ row.endReason }}）</template></span></template></el-table-column>
          <el-table-column label="状态" width="90"><template #default="{ row }"><el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" disable-transitions>{{ row.statusLabel }}</el-tag></template></el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 登记法定代表人 -->
    <el-dialog v-model="rp.visible" title="登记法定代表人" width="520px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="身份">
          <el-radio-group v-model="rp.title" aria-label="身份">
            <el-radio v-for="t in data?.titles || []" :key="t.code" :value="t.code">{{ t.label }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <div class="form-row">
          <el-form-item label="姓名"><el-input id="rp-name" v-model="rp.personName" maxlength="60" /></el-form-item>
          <el-form-item label="任职日期"><el-date-picker id="rp-date" v-model="rp.appointedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="系统账号（没有可不选）">
          <el-select id="rp-user" v-model="rp.username" clearable filterable placeholder="不选" style="width:100%">
            <el-option v-for="u in data?.staff || []" :key="u.code" :value="u.code" :label="`${u.label}（${u.code}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="说明"><el-input id="rp-note" v-model="rp.note" maxlength="300" placeholder="如：营业执照登记的法定代表人" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="rp-pwd" v-model="rp.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="submitRep" /></el-form-item>
        <p v-if="cur" class="muted small">登记后 {{ cur.personName }} 自动卸任，其签订的授权委托书一并撤销，需要的话由新任重新委托。</p>
      </el-form>
      <template #footer>
        <el-button @click="rp.visible = false">取消</el-button>
        <el-button type="primary" :loading="rp.saving" @click="submitRep">登记</el-button>
      </template>
    </el-dialog>

    <!-- 登记授权委托 -->
    <el-dialog v-model="px.visible" title="登记法定代表人授权委托" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-row">
          <el-form-item label="被委托人姓名"><el-input id="px-name" v-model="px.personName" maxlength="60" /></el-form-item>
          <el-form-item label="职务"><el-input id="px-job" v-model="px.jobTitle" maxlength="60" placeholder="如：常务副总经理" /></el-form-item>
        </div>
        <el-form-item label="系统账号（没有可不选）">
          <el-select id="px-user" v-model="px.username" clearable filterable placeholder="不选" style="width:100%">
            <el-option v-for="u in data?.staff || []" :key="u.code" :value="u.code" :label="`${u.label}（${u.code}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="代为履行的质量安全职责"><el-input id="px-duties" v-model="px.duties" type="textarea" :rows="2" maxlength="500" placeholder="照授权委托书填写" /></el-form-item>
        <el-form-item label="授予的权限"><el-input id="px-powers" v-model="px.powers" type="textarea" :rows="2" maxlength="500" placeholder="照授权委托书填写，如：批准质量方针和目标、配备质量安全负责人" /></el-form-item>
        <div class="form-row">
          <el-form-item label="签订日期"><el-date-picker id="px-signed" v-model="px.signedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
          <el-form-item label="开始日期"><el-date-picker id="px-from" v-model="px.validFrom" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
          <el-form-item label="结束日期（长期可不填）"><el-date-picker id="px-to" v-model="px.validTo" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <p class="muted small">同一时间只登记一位被委托人。登记后请上传授权委托书扫描件。</p>
      </el-form>
      <template #footer>
        <el-button @click="px.visible = false">取消</el-button>
        <el-button type="primary" :loading="px.saving" @click="submitProxy">登记授权委托</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="pf.visible" :title="`授权委托书 ${pf.row?.proxyNo || ''}`" width="560px" @closed="load">
      <AttachmentList v-if="pf.row" owner-type="LEGAL_REP_PROXY" :owner-id="pf.row.id" :can-upload="isAdmin && pf.row.status === 'ACTIVE'" title="授权委托书扫描件" />
    </el-dialog>

    <!-- 部门 -->
    <el-dialog v-model="dp.visible" :title="dp.id ? '修改部门和职责' : '新增部门'" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="部门名称"><el-input id="dp-name" v-model="dp.name" maxlength="60" /></el-form-item>
        <el-form-item label="负责的环节">
          <el-checkbox-group v-model="dp.functions" aria-label="负责的环节">
            <el-checkbox v-for="f in data?.functions || []" :key="f.code" :value="f.code">{{ f.label }}</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <div class="form-row">
          <el-form-item label="部门负责人">
            <el-select id="dp-head" v-model="dp.headUsername" filterable placeholder="选择内部账号" style="width:100%">
              <el-option v-for="u in data?.staff || []" :key="u.code" :value="u.code" :label="`${u.label}（${u.code}）`" />
            </el-select>
          </el-form-item>
          <el-form-item label="管理人员">
            <el-select id="dp-staff" v-model="dp.staffUsernames" multiple filterable placeholder="可多选" style="width:100%">
              <el-option v-for="u in data?.staff || []" :key="u.code" :value="u.code" :label="`${u.label}（${u.code}）`" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="质量安全职责"><el-input id="dp-duties" v-model="dp.duties" type="textarea" :rows="4" maxlength="1000" placeholder="照质量安全责任制写明本部门和负责人的职责" /></el-form-item>
        <el-form-item v-if="dp.id" label="状态"><el-switch v-model="dp.active" active-text="在用" inactive-text="停用" aria-label="部门在用" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dp.visible = false">取消</el-button>
        <el-button type="primary" :loading="dp.saving" @click="submitDept">{{ dp.id ? '保存修改' : '新增部门' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import AttachmentList from '../components/AttachmentList.vue'
import ExportButton from '../components/ExportButton.vue'
import LoadError from '../components/LoadError.vue'
import { useAuth } from '../stores/auth'
import { fmtTime, today } from '../utils/format'
import { useLoader } from '../utils/loader'

const STATE_TAG = { IN_EFFECT: 'success', NOT_STARTED: 'warning', EXPIRED: 'info', REVOKED: 'info' }

const auth = useAuth()
const isAdmin = computed(() => auth.hasAny('ADMIN'))
const canDept = computed(() => auth.hasAny('ADMIN', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const afterToday = (d) => d > endOfToday
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }

const data = ref(null)
const cur = computed(() => data.value?.current || null)
const loader = useLoader(async () => {
  data.value = await http.get('/org')
})
const load = () => loader.run()
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

// 法定代表人
const rp = reactive({ visible: false, saving: false, title: 'LEGAL_REP', personName: '', username: '', appointedOn: '', note: '', password: '' })
function openRep() {
  Object.assign(rp, { visible: true, saving: false, title: 'LEGAL_REP', personName: '', username: '', appointedOn: today(), note: '', password: '' })
}
async function submitRep() {
  if (!rp.personName.trim() || !rp.appointedOn) return ElMessage.warning('请填写姓名和任职日期')
  if (!rp.password) return ElMessage.warning('请输入签批密码')
  if (rp.saving) return
  rp.saving = true
  try {
    const r = await http.post('/org/legal-reps', { title: rp.title, personName: rp.personName, username: rp.username || null, appointedOn: rp.appointedOn, note: rp.note, password: rp.password })
    ElMessage.success(`已登记 ${r.personName}，请上传任职证明`)
    rp.visible = false
    load()
  } finally {
    rp.saving = false
  }
}
async function endRep(row) {
  let note
  try {
    note = (await ElMessageBox.prompt(`${row.personName} 卸任后，其签订的授权委托书一并撤销。有接任的人直接“登记法定代表人”即可。`, '卸任', { confirmButtonText: '卸任', cancelButtonText: '不了', inputPlaceholder: '卸任原因', inputValidator: (v) => !!v?.trim() || '请写明原因' })).value
  } catch {
    return
  }
  await http.post(`/org/legal-reps/${row.id}/end`, { note })
  ElMessage.success('已卸任')
  load()
}

// 被委托人
const px = reactive({ visible: false, saving: false, personName: '', username: '', jobTitle: '', duties: '', powers: '', signedOn: '', validFrom: '', validTo: '' })
function openProxy() {
  Object.assign(px, { visible: true, saving: false, personName: '', username: '', jobTitle: '', duties: '', powers: '', signedOn: today(), validFrom: today(), validTo: '' })
}
async function submitProxy() {
  if (!px.personName.trim() || !px.jobTitle.trim() || !px.duties.trim() || !px.powers.trim()) return ElMessage.warning('请填写被委托人、职务、职责和权限')
  if (!px.signedOn || !px.validFrom) return ElMessage.warning('请选择签订日期和开始日期')
  if (px.saving) return
  px.saving = true
  try {
    const p = await http.post('/org/proxies', {
      personName: px.personName, username: px.username || null, jobTitle: px.jobTitle, duties: px.duties, powers: px.powers,
      signedOn: px.signedOn, validFrom: px.validFrom, validTo: px.validTo || null
    })
    ElMessage.success(`授权委托 ${p.proxyNo} 已登记，请上传授权委托书`)
    px.visible = false
    await load()
    openProxyFiles(p)
  } finally {
    px.saving = false
  }
}
const pf = reactive({ visible: false, row: null })
function openProxyFiles(row) {
  Object.assign(pf, { visible: true, row })
}
async function revokeProxy(row) {
  let note
  try {
    note = (await ElMessageBox.prompt(`撤销 ${row.personName} 的授权委托。`, '撤销授权委托', { confirmButtonText: '撤销', cancelButtonText: '不了', inputPlaceholder: '撤销原因', inputValidator: (v) => !!v?.trim() || '请写明原因' })).value
  } catch {
    return
  }
  await http.post(`/org/proxies/${row.id}/revoke`, { note })
  ElMessage.success('已撤销')
  load()
}

// 部门
const dp = reactive({ visible: false, saving: false, id: null, name: '', functions: [], headUsername: '', staffUsernames: [], duties: '', active: true })
function openDept(row) {
  if (row) {
    Object.assign(dp, { visible: true, saving: false, id: row.id, name: row.name, functions: [...row.functions], headUsername: row.head.username, staffUsernames: row.staff.map((p) => p.username), duties: row.duties, active: row.active })
  } else {
    Object.assign(dp, { visible: true, saving: false, id: null, name: '', functions: [], headUsername: '', staffUsernames: [], duties: '', active: true })
  }
}
async function submitDept() {
  if (!dp.name.trim() || !dp.functions.length || !dp.headUsername || !dp.duties.trim()) return ElMessage.warning('请填写部门名称、负责的环节、负责人和职责')
  if (dp.saving) return
  dp.saving = true
  try {
    const body = { name: dp.name, functions: dp.functions, headUsername: dp.headUsername, staffUsernames: dp.staffUsernames, duties: dp.duties, active: dp.active }
    if (dp.id) await http.put(`/org/departments/${dp.id}`, body)
    else await http.post('/org/departments', body)
    ElMessage.success(dp.id ? '已保存' : `已新增部门 ${dp.name}`)
    dp.visible = false
    load()
  } finally {
    dp.saving = false
  }
}
</script>

<style scoped>
.block { margin-bottom: 12px; }
.problems { margin: 4px 0 0; padding-left: 18px; }
.kv-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 8px 16px; margin-bottom: 8px; }
.kv { display: flex; flex-direction: column; gap: 2px; }
.actions { margin-top: 4px; }
.coverage { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 6px 16px; margin-bottom: 12px; }
.cov { display: flex; align-items: baseline; gap: 6px; flex-wrap: wrap; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 160px; }
.warn { color: var(--el-color-danger); }
.pre { white-space: pre-wrap; }
</style>
