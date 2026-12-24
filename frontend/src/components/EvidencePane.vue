<template>
  <el-card shadow="never" body-style="padding:0 0 8px">
    <template #header>
      <div class="filters">
        <el-input v-model="pt.keyword.value" placeholder="搜索编码、成品名称" aria-label="搜索成品" clearable />
        <el-checkbox v-model="onlyOpen">只看没齐的</el-checkbox>
      </div>
      <p class="muted small hint">按生效配方版本判断：每家填报的生产企业都要有微生物与理化检验报告，每项宣称都要有够用的依据，注册备案完成后还要登记功效依据摘要的公布情况。缺的只提醒，新品批准上市时必须齐。</p>
    </template>
    <el-table :data="pt.paged.value" row-key="fgItemId" scrollbar-tabindex="0" :empty-text="onlyOpen ? '成品的检验报告和功效依据都齐了' : '还没有带生效配方的成品'">
      <el-table-column label="成品" min-width="170">
        <template #default="{ row }">{{ row.fgName }}<div class="muted small"><span class="mono">{{ row.fgCode }}</span> 配方 V{{ row.versionNo }}</div><div v-if="row.special" class="muted small">特殊化妆品</div></template>
      </el-table-column>
      <el-table-column label="宣称的功效" min-width="130">
        <template #default="{ row }">
          <div v-for="c in row.claims" :key="c.claim">{{ c.label }}<span v-if="c.detail" class="muted small"> {{ c.detail }}</span><span v-if="c.physicalOnly" class="muted small"> 仅物理作用</span><span v-if="c.hairOnly" class="muted small"> 用于头发</span></div>
          <span v-if="!row.claims.length" class="muted">未登记</span>
        </template>
      </el-table-column>
      <el-table-column v-for="k in KINDS" :key="k.label" :label="k.label" min-width="250">
        <template #default="{ row }">
          <div v-for="n in row.needs.filter((x) => x.test === k.test)" :key="n.title" class="need">
            <el-tag :type="STATE[n.state].tag" size="small" disable-transitions>{{ n.test && n.state === 'NA' ? '自行判断' : STATE[n.state].label }}</el-tag> {{ n.title }}<div class="muted small">{{ n.detail }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column v-if="canRegister" label="" width="130" :fixed="narrow ? false : 'right'">
        <template #default="{ row }">
          <div class="acts">
            <el-button size="small" text type="primary" :aria-label="`登记宣称 ${row.fgCode}`" @click="openClaims(row)">登记宣称</el-button>
            <el-button size="small" text type="primary" :aria-label="`登记检验报告 ${row.fgCode}`" @click="form.open(row, 'TEST_REPORT')">登记检验报告</el-button>
            <el-button size="small" text type="primary" :disabled="!row.claims.some((c) => !c.exempt)" :aria-label="`登记功效依据 ${row.fgCode}`" @click="form.open(row, 'EFFICACY')">登记功效依据</el-button>
          </div>
        </template>
      </el-table-column>
    </el-table>
    <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
  </el-card>

  <EvidenceFormDialog ref="form" :docs="docs" :versions="versions" @saved="(d) => $emit('created', d)" />

  <el-dialog v-model="cl.visible" :title="`登记宣称的功效：${cl.row?.fgName || ''}`" width="620px" :close-on-click-modal="false">
    <el-form label-position="top" @submit.prevent>
      <p class="muted small" style="margin-top:0">照标签、备案资料和宣传内容选全。每项要什么依据，按《化妆品功效宣称评价规范》附表列出。</p>
      <el-form-item label="宣称的功效（可多选）">
        <el-select v-model="cl.picked" multiple filterable style="width:100%"><el-option v-for="o in cl.options" :key="o.value" :value="o.value" :label="o.label" /></el-select>
      </el-form-item>
      <div v-for="o in chosen" :key="o.value" class="block">
        <b>{{ o.label }}</b> <el-tag v-if="o.special" type="warning" size="small" disable-transitions>特殊化妆品</el-tag>
        <div class="muted small">{{ o.requirement }}</div>
        <el-input v-if="o.needsDetail" v-model="cl.extra[o.value].detail" maxlength="200" :aria-label="`${o.label}的具体宣称`" placeholder="写明具体怎么宣称" />
        <el-checkbox v-if="o.physical" v-model="cl.extra[o.value].physicalOnly">只靠物理遮盖、附着、摩擦起作用，标签已写明</el-checkbox>
        <el-checkbox v-if="o.hair" v-model="cl.extra[o.value].hairOnly">只用于头发</el-checkbox>
      </div>
    </el-form>
    <template #footer>
      <el-button @click="cl.visible = false">取消</el-button>
      <el-button type="primary" :loading="cl.saving" @click="saveClaims">保存宣称</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import EvidenceFormDialog from './EvidenceFormDialog.vue'
import ListPager from './ListPager.vue'
import { useAuth } from '../stores/auth'
import { textMatch, usePaged } from '../utils/table'

const props = defineProps({ rows: { type: Array, required: true }, docs: { type: Array, required: true }, versions: { type: Array, required: true } })
const emit = defineEmits(['changed', 'created'])

const KINDS = [{ label: '检验报告', test: true }, { label: '功效依据', test: false }]
const STATE = {
  OK: { tag: 'success', label: '已有' },
  PENDING: { tag: 'warning', label: '待签批' },
  MISSING: { tag: 'danger', label: '缺' },
  NA: { tag: 'info', label: '不要求' }
}
const auth = useAuth()
const canRegister = computed(() => auth.hasAny('MASTER_DATA', 'QA', 'QSO'))
const form = ref(null)
const onlyOpen = ref(false)
const shown = computed(() => (onlyOpen.value ? props.rows.filter((r) => r.needs.some((n) => n.state === 'MISSING' || n.state === 'PENDING')) : props.rows))
const pt = usePaged(shown, { match: textMatch('fgCode', 'fgName') })
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
onMounted(() => window.addEventListener('resize', onResize))
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const cl = reactive({ visible: false, saving: false, row: null, options: [], picked: [], extra: {} })
const chosen = computed(() => cl.options.filter((o) => cl.picked.includes(o.value)))
// 先补好附加内容再渲染，取消又选回来时保留填过的
watch(() => cl.picked, (list) => list.forEach((c) => { cl.extra[c] ||= { detail: '', physicalOnly: false, hairOnly: false } }), { flush: 'sync' })
async function openClaims(row) {
  if (!cl.options.length) cl.options = (await http.get('/compliance/evidence/options')).claims
  cl.extra = Object.fromEntries(row.claims.map((c) => [c.claim, { detail: c.detail || '', physicalOnly: c.physicalOnly, hairOnly: c.hairOnly }]))
  Object.assign(cl, { visible: true, saving: false, row, picked: row.claims.map((c) => c.claim) })
}
async function saveClaims() {
  if (!chosen.value.length) return ElMessage.warning('请选择宣称的功效')
  const missing = chosen.value.find((o) => o.needsDetail && !cl.extra[o.value].detail.trim())
  if (missing) return ElMessage.warning(`请写明${missing.label}的具体内容`)
  cl.saving = true
  try {
    await http.put(`/compliance/products/${cl.row.fgItemId}/claims`, {
      claims: chosen.value.map((o) => {
        const x = cl.extra[o.value]
        return { claim: o.value, detail: o.needsDetail ? x.detail : null, physicalOnly: o.physical && x.physicalOnly, hairOnly: o.hair && x.hairOnly }
      })
    })
    ElMessage.success('宣称已保存')
    cl.visible = false
    emit('changed')
  } finally {
    cl.saving = false
  }
}
</script>

<style scoped>
.hint { margin: 8px 0 0; }
.need + .need { margin-top: 8px; }
.acts { display: grid; justify-items: start; gap: 2px; }
.acts .el-button { margin-left: 0; }
.block { padding: 10px 12px; margin-bottom: 10px; border-radius: 12px; border: 1px solid var(--lg-stroke); display: grid; gap: 6px; }
</style>
