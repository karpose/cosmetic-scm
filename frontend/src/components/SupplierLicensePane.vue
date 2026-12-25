<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <el-card v-else shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="head">
        <b>供应商证照</b>
        <div class="toolbar">
          <el-checkbox v-model="showOld">显示已换证和作废的</el-checkbox>
          <ExportButton report="supplier-licenses" /><el-button v-if="canEdit" type="primary" @click="openEdit()">登记证照</el-button>
        </div>
      </div>
    </template>
    <p class="muted small intro">一家供应商可以登记多种证照，各看各的有效期，提前 60 天提醒。标了“下单必需”的过期后不能下单，其他的只提醒。主数据里登记的资质也列在这里，换证到<router-link class="link" to="/master">主数据</router-link>里改。</p>
    <el-table :data="pg.paged.value" v-loading="loader.loading.value" empty-text="还没有登记证照" scrollbar-tabindex="0">
      <el-table-column label="供应商和证照" :min-width="narrow ? 130 : 190">
        <template #default="{ row }">{{ row.supplierName }}<div class="muted small">{{ row.typeLabel }}：{{ row.licenseNo }}</div><div v-if="row.scopeText" class="muted small">{{ row.scopeText }}</div><div v-if="narrow" class="muted small">{{ row.expiresOn ? `有效期至 ${row.expiresOn}` : '长期' }}{{ row.required ? '，下单必需' : '' }}</div></template>
      </el-table-column>
      <el-table-column v-if="!narrow" label="有效期至" min-width="130">
        <template #default="{ row }"><span class="mono">{{ row.expiresOn || '长期' }}</span><div v-if="row.required" class="muted small">下单必需</div></template>
      </el-table-column>
      <el-table-column label="状态" width="130">
        <template #default="{ row }"><el-tag :type="TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag><div v-if="row.replacedByNo" class="muted small">换成 {{ row.replacedByNo }}</div><div v-if="row.voidReason" class="muted small">{{ row.voidReason }}</div></template>
      </el-table-column>
      <el-table-column label="" :width="narrow ? 90 : 130">
        <template #default="{ row }">
          <template v-if="row.id">
            <el-button size="small" text @click="dt.row = row; dt.visible = true">详情</el-button>
            <el-button v-if="canEdit && current(row)" size="small" text type="primary" @click="openEdit(row)">换证</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>
    <ListPager v-model:page="pg.page.value" v-model:size="pg.size.value" :total="pg.total.value" />

    <el-dialog append-to-body v-model="ed.visible" :title="ed.old ? `换证：${ed.old.supplierName} ${ed.old.typeLabel}` : '登记证照'" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p v-if="ed.old" class="small" style="margin-top:0">原来的编号 {{ ed.old.licenseNo }}，{{ ed.old.expiresOn ? `有效期至 ${ed.old.expiresOn}` : '长期有效' }}。签发新证照后保留原记录。</p>
        <template v-else>
          <el-form-item label="供应商">
            <el-select id="sl-supplier" v-model="ed.supplierId" placeholder="选择供应商" filterable style="width:100%"><el-option v-for="p in rd.suppliers.value" :key="p.id" :value="p.id" :label="p.name" /></el-select>
          </el-form-item>
          <el-form-item label="证照种类">
            <el-select id="sl-type" v-model="ed.licenseType" placeholder="请选择" style="width:100%"><el-option v-for="t in data?.types || []" :key="t.code" :value="t.code" :label="t.label" /></el-select>
          </el-form-item>
        </template>
        <el-form-item label="证照编号"><el-input id="sl-no" v-model="ed.licenseNo" maxlength="100" /></el-form-item>
        <div class="form-row">
          <el-form-item label="发证日期（选填）"><el-date-picker id="sl-issued" v-model="ed.issuedOn" value-format="YYYY-MM-DD" :disabled-date="(d) => d > endOfToday" style="width:100%" /></el-form-item>
          <el-form-item label="有效期至（长期的留空）"><el-date-picker id="sl-expires" v-model="ed.expiresOn" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="许可范围（选填）"><el-input id="sl-scope" v-model="ed.scopeText" maxlength="300" /></el-form-item>
        <el-checkbox v-if="!ed.old" v-model="ed.required">下单必需，过期后不能下单</el-checkbox>
        <p class="muted small">保存后内容不能改，登记错了由质量部门作废重登。扫描件在详情里上传。</p>
      </el-form>
      <template #footer>
        <el-button @click="ed.visible = false">取消</el-button>
        <el-button type="primary" :loading="ed.saving" @click="save">{{ ed.old ? '登记新证照' : '登记证照' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog append-to-body v-model="dt.visible" :title="dt.row ? `${dt.row.supplierName} ${dt.row.typeLabel}` : ''" width="560px">
      <template v-if="dt.row">
        <p style="margin-top:0"><el-tag :type="TAG[dt.row.state]" size="small" disable-transitions>{{ dt.row.stateLabel }}</el-tag> {{ dt.row.licenseNo }}</p>
        <p class="small">{{ dt.row.issuedOn ? `${dt.row.issuedOn} 发证，` : '' }}{{ dt.row.expiresOn ? `有效期至 ${dt.row.expiresOn}` : '长期有效' }}{{ dt.row.required ? '，下单必需' : '' }}</p>
        <p class="muted small">{{ dt.row.createdBy }} {{ fmtTime(dt.row.createdAt) }} 登记<template v-if="dt.row.voidedBy">；{{ dt.row.voidedBy }} {{ fmtTime(dt.row.voidedAt) }} 作废：{{ dt.row.voidReason }}</template></p>
        <AttachmentList owner-type="SUPPLIER_LICENSE" :owner-id="dt.row.id" :can-upload="canEdit && current(dt.row)" title="证照扫描件" empty-text="还没有上传" />
      </template>
      <template #footer>
        <el-button v-if="canVoid && dt.row && current(dt.row)" type="danger" plain @click="voidIt">作废</el-button>
        <el-button @click="dt.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtTime, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const TAG = { OK: 'success', LONG_TERM: 'success', EXPIRING: 'warning', EXPIRED: 'danger', REPLACED: 'info', VOIDED: 'info' }
const current = (r) => !['REPLACED', 'VOIDED'].includes(r.state)

const auth = useAuth()
const rd = useRefData()
const canEdit = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'PURCHASE', 'QA', 'QSO'))
const canVoid = computed(() => auth.hasAny('QA', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)
const showOld = ref(false)
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/supplier-files/licenses') })
const load = () => loader.run()
const pg = usePaged(computed(() => data.value?.licenses.filter((r) => showOld.value || current(r))))
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const ed = reactive({ visible: false, saving: false, old: null, supplierId: null, licenseType: null, licenseNo: '', scopeText: '', issuedOn: '', expiresOn: '', required: false })
async function openEdit(old = null) {
  await rd.ready()
  Object.assign(ed, { visible: true, saving: false, old, supplierId: null, licenseType: null, licenseNo: old?.licenseNo || '', scopeText: old?.scopeText || '', issuedOn: '', expiresOn: '', required: false })
}
async function save() {
  if (ed.saving) return
  if (!ed.old && (!ed.supplierId || !ed.licenseType)) return ElMessage.warning('请选择供应商和证照种类')
  if (!ed.licenseNo.trim()) return ElMessage.warning('请填写证照编号')
  ed.saving = true
  try {
    const body = { licenseNo: ed.licenseNo, scopeText: ed.scopeText, issuedOn: ed.issuedOn || null, expiresOn: ed.expiresOn || null }
    const r = ed.old ? await http.post(`/supplier-files/licenses/${ed.old.id}/renew`, body)
      : await http.post('/supplier-files/licenses', { ...body, supplierId: ed.supplierId, licenseType: ed.licenseType, required: ed.required })
    ElMessage.success(ed.old ? '新证照已登记' : '证照已登记')
    ed.visible = false
    load()
    Object.assign(dt, { row: r, visible: true })
  } finally {
    ed.saving = false
  }
}

const dt = reactive({ visible: false, row: null })
async function voidIt() {
  const answer = await ElMessageBox.prompt('记录会保留。要改内容的，作废后重新登记。', `作废 ${dt.row.licenseNo}`, {
    confirmButtonText: '作废', cancelButtonText: '不了', inputPlaceholder: '作废原因', inputValidator: (v) => (!!v?.trim() && v.length <= 300) || '请填写不超过 300 字的原因'
  }).catch(() => null)
  if (!answer) return
  dt.row = await http.post(`/supplier-files/licenses/${dt.row.id}/void`, { reason: answer.value })
  ElMessage.success('证照已作废')
  load()
}
</script>

<style scoped>
.link { color: var(--el-color-primary); }
.intro { margin: 12px 16px; line-height: 1.7; }
.head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 200px; }
</style>
