<template>
  <div class="content">
    <template v-if="row.changes.length">
      <h4>变更事项</h4>
      <ul class="small"><li v-for="c in row.changes" :key="c.item">{{ c.itemLabel }}<span class="muted">（{{ c.basis }}）</span><template v-if="c.detail">：{{ c.detail }}</template></li></ul>
    </template>
    <h4>填报的生产企业</h4>
    <ul v-if="row.factories.length" class="small">
      <li v-for="x in row.factories" :key="x.factoryId">{{ x.name }}<span class="muted">{{ [x.address, x.licenseNo && `许可证 ${x.licenseNo}`].filter(Boolean).map((t) => `，${t}`).join('') }}</span>
        <div v-if="row.current && x.changed" class="warn">主数据里这家的名称或地址已经改了，核对要不要办理企业信息变更。</div>
      </li>
    </ul>
    <p v-else class="small" :class="row.current ? 'warn' : 'muted'">{{ row.current ? '还没有登记。照备案凭证补登后，下单和放行才能核对生产方。' : row.applyKind === 'CHANGE' || row.applyKind === 'RENEWAL' ? '不变，完成时沿用现行的。' : '没有登记。' }}</p>
    <h4>产品执行的标准</h4>
    <p class="small" :class="row.current && !row.standardVersionNo ? 'warn' : 'muted'">{{ standardText }}</p>
    <p v-if="row.renewal" class="small" :class="['EARLY'].includes(row.renewal.state) ? 'muted' : 'warn'"><b>延续：</b>{{ row.renewal.text }}</p>
    <p v-if="row.cancelledOn" class="small"><b>注销：</b>{{ row.cancelledOn }}，{{ row.cancelKindLabel }}，{{ row.cancelReason }}（{{ row.cancelledBy }} 签批）</p>

    <div v-if="row.current && isQso" class="ops">
      <el-button size="small" :type="row.factories.length ? '' : 'primary'" @click="start('factories')">{{ row.factories.length ? '更正生产企业' : '补登生产企业' }}</el-button>
      <el-button size="small" @click="start('standard')">{{ row.standardVersionNo ? '更正执行的标准' : '登记执行的标准' }}</el-button>
      <el-button size="small" type="danger" plain @click="start('cancel')">注销这个注册备案</el-button>
    </div>
    <el-form v-if="mode" label-position="top" class="form" @submit.prevent>
      <template v-if="mode === 'factories'">
        <p class="muted small">只用来照备案凭证补登或改正登记错的。真的换了、加了生产企业，要送审一条“变更”。</p>
        <el-form-item label="备案凭证上的全部生产企业">
          <el-select v-model="form.factoryIds" multiple filterable style="width:100%"><el-option v-for="p in rd.factories.value" :key="p.id" :value="p.id" :label="p.name" /></el-select>
        </el-form-item>
        <el-form-item label="依据"><el-input v-model="form.reason" maxlength="300" placeholder="例如：按备案平台导出的凭证核对" /></el-form-item>
      </template>
      <template v-else-if="mode === 'standard'">
        <p class="muted small">选现行注册备案资料里的那一版，只用来补登或改正登记错的。标准真的改了，要送审一条“变更”。</p>
        <el-form-item label="已签批的版本">
          <el-select v-model="form.standardId" style="width:100%" placeholder="选择版本" no-data-text="还没有已签批的版本，先在“产品执行的标准”登记"><el-option v-for="s in standards" :key="s.id" :value="s.id" :label="`第 ${s.versionNo} 版（配方 V${s.formulaVersionNo}）`" /></el-select>
        </el-form-item>
        <el-form-item label="依据"><el-input v-model="form.reason" maxlength="300" placeholder="例如：和备案平台上的资料核对一致" /></el-form-item>
      </template>
      <template v-else>
        <p class="warn small">注销后这个成品不能再下单、发料和上市放行，要继续生产得重新注册或备案。已经上市的批次和销售记录不受影响。</p>
        <el-form-item label="注销原因"><el-select v-model="form.kind" style="width:100%"><el-option v-for="[v, l] in KINDS" :key="v" :value="v" :label="l" /></el-select></el-form-item>
        <el-form-item label="注销日期"><el-date-picker v-model="form.cancelledOn" value-format="YYYY-MM-DD" :clearable="false" style="width:100%" /></el-form-item>
        <el-form-item label="注销情况"><el-input v-model="form.reason" maxlength="300" placeholder="例如：配方停产，平台上已取消备案" /></el-form-item>
      </template>
      <el-form-item label="签批密码"><el-input :id="`fk-pwd-${mode}`" v-model="form.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="save" /></el-form-item>
      <el-button :type="mode === 'cancel' ? 'danger' : 'primary'" :loading="saving" @click="save">{{ { cancel: '签批注销', standard: '签批登记执行的标准', factories: '签批登记生产企业' }[mode] }}</el-button>
      <el-button @click="mode = ''">取消</el-button>
    </el-form>
  </div>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { today } from '../utils/format'
import { useRefData } from '../utils/refdata'

// 备案详情里的内容部分：变更事项、生产企业、延续期限、注销
const props = defineProps({ row: { type: Object, required: true } })
const emit = defineEmits(['changed'])
const KINDS = [['VOLUNTARY', '不再生产，主动注销'], ['REFILE', '要重新注册或备案，注销原来的'], ['REVOKED', '监管部门撤销注册或取消备案']]

const auth = useAuth()
const rd = useRefData()
const isQso = computed(() => auth.hasAny('QSO'))
const mode = ref('')
const saving = ref(false)
const standards = ref([])
const standardText = computed(() => {
  const r = props.row
  if (r.standardVersionNo) return `第 ${r.standardVersionNo} 版${r.filingNo ? `，标准编号 ${r.filingNo}` : ''}`
  if (r.current) return '还没有登记填报的是哪一版。'
  return ['REVIEWING', 'REJECTED'].includes(r.status) ? '审核通过时按最近签批的一版记下；没有改标准和配方的变更沿用现行的。' : '不变，或者没有登记。'
})
const form = reactive({ standardId: null, factoryIds: [], reason: '', password: '', kind: '', cancelledOn: '' })
watch(() => props.row.id, () => { mode.value = '' })

async function start(m) {
  if (m === 'standard') standards.value = (await http.get(`/plm/products/${props.row.fgItemId}/standards`)).filter((s) => s.status === 'APPROVED')
  else await rd.ready()
  Object.assign(form, { standardId: null, factoryIds: props.row.factories.map((x) => x.factoryId), reason: '', password: '', kind: '', cancelledOn: today() })
  mode.value = m
}
async function save() {
  if (saving.value) return
  if (mode.value === 'factories' && !form.factoryIds.length) return ElMessage.warning('请选择备案凭证上的生产企业')
  if (mode.value === 'standard' && !form.standardId) return ElMessage.warning('请选择已签批的版本')
  if (mode.value === 'cancel' && !form.kind) return ElMessage.warning('请选择注销原因')
  if (!form.reason.trim()) return ElMessage.warning(mode.value === 'cancel' ? '请写明注销情况' : '请写明依据')
  if (!form.password) return ElMessage.warning('请输入签批密码')
  saving.value = true
  try {
    const r = mode.value === 'factories'
      ? await http.post(`/plm/filings/${props.row.id}/factories`, { factoryIds: form.factoryIds, reason: form.reason, password: form.password })
      : mode.value === 'standard' ? await http.post(`/plm/filings/${props.row.id}/standard`, { standardId: form.standardId, reason: form.reason, password: form.password })
      : await http.post(`/plm/products/${props.row.fgItemId}/cancel-filing`, { kind: form.kind, cancelledOn: form.cancelledOn, reason: form.reason, password: form.password })
    ElMessage.success({ factories: '生产企业已登记', standard: '执行的标准已登记', cancel: '注册备案已注销' }[mode.value])
    mode.value = ''
    emit('changed', r)
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
h4 { margin: 14px 0 4px; }
ul { margin: 2px 0; padding-left: 20px; }
.warn { color: var(--el-color-warning); }
.ops { margin: 8px 0; }
.form { border-left: 2px solid var(--el-border-color); padding-left: 10px; margin: 8px 0; }
</style>
