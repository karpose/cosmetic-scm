<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <!-- 弹窗放在卡片外面：卡片有毛玻璃效果，放里面会被裁掉 -->
  <div v-else>
    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="toolbar">
          <el-input v-model="pt.keyword.value" placeholder="搜索产品、规格、编号" aria-label="搜索产品和规格" clearable style="width:240px" />
          <el-checkbox v-model="onlyMulti">只看有几个规格的</el-checkbox>
          <span class="grow" />
          <ExportButton report="product-specs" label="导出产品和规格" />
        </div>
        <p class="muted small note">只有净含量、包装不同的几个成品是同一个产品。选一个作主规格，其他的关联过来，注册备案、合规资料、执行的标准只在主规格登记一次；主规格改配方时，其他规格按净含量折算一起更新。</p>
      </template>
      <el-table v-loading="loader.loading.value" :data="pt.paged.value" :row-key="(r) => r.main.itemId" scrollbar-tabindex="0" :empty-text="onlyMulti ? '还没有关联规格的产品' : '还没有成品'">
        <el-table-column label="产品（主规格）" min-width="180"><template #default="{ row }">{{ row.main.name }}<div class="muted small mono">{{ row.main.code }}</div></template></el-table-column>
        <el-table-column label="备案 / 注册编号" min-width="140"><template #default="{ row }"><span class="mono">{{ row.filingNo || '—' }}</span></template></el-table-column>
        <el-table-column label="规格" min-width="290">
          <template #default="{ row }">
            <div v-for="(s, i) in [row.main, ...row.specs]" :key="s.itemId" class="spec">
              <span>{{ s.netG ? `${fmtQty(s.netG)} g` : '没填净含量' }}<template v-if="i"> · {{ s.name }} <span class="mono muted small">{{ s.code }}</span></template><span v-else class="muted small"> · 主规格</span></span>
              <span class="small" :class="s.versionNo ? 'muted' : 'warn'">{{ s.versionNo ? `配方 V${s.versionNo}` : '还没有生效配方' }}{{ s.active ? '' : '，已停用' }}</span>
              <el-button v-if="i && isQso" size="small" text :aria-label="`解除 ${s.code}`" @click="openUnlink(row, s)">解除</el-button>
            </div>
          </template>
        </el-table-column>
        <el-table-column v-if="isQso" label="" width="130"><template #default="{ row }"><el-button size="small" text type="primary" :aria-label="`给 ${row.main.code} 关联规格`" @click="openLink(row)">关联规格</el-button></template></el-table-column>
      </el-table>
      <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
    </el-card>

    <el-dialog v-model="f.visible" :title="f.spec ? `解除规格：${f.spec.name}` : `关联规格：${f.row?.main.name || ''}`" width="520px">
      <el-form label-position="top" @submit.prevent>
        <template v-if="f.spec">
          <p class="muted small" style="margin-top:0">解除后 {{ f.spec.name }} 是另一个产品，要自己办注册备案、登记合规资料，办好之前不能上市放行。配方保留现在的内容。</p>
        </template>
        <template v-else>
          <p class="muted small" style="margin-top:0">确认配方、注册备案都相同，只有净含量或包装不同。保质期要一致；已经有配方的，原料要和主规格按净含量折算后一致。</p>
          <el-form-item label="其他规格">
            <el-select v-model="f.itemId" filterable placeholder="选择成品" style="width:100%"><el-option v-for="p in candidates" :key="p.main.itemId" :value="p.main.itemId" :label="`${p.main.code} ${p.main.name}（${p.main.netG ? `${fmtQty(p.main.netG)} g` : '没填净含量'}）`" /></el-select>
          </el-form-item>
        </template>
        <el-form-item :label="f.spec ? '原因' : '依据'"><el-input id="ps-reason" v-model="f.reason" maxlength="300" :placeholder="f.spec ? '' : '例如：同一备案凭证，备案资料列了两个净含量'" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="ps-pwd" v-model="f.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="save" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="f.visible = false">取消</el-button>
        <el-button type="primary" :loading="f.saving" @click="save">{{ f.spec ? '签批解除' : '签批关联' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtQty } from '../utils/format'
import { useLoader } from '../utils/loader'
import { usePaged } from '../utils/table'
import ExportButton from './ExportButton.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'

const emit = defineEmits(['changed'])
const isQso = computed(() => useAuth().hasAny('QSO'))
const rows = ref([])
const onlyMulti = ref(false)
const shown = computed(() => (onlyMulti.value ? rows.value.filter((r) => r.specs.length) : rows.value))
const pt = usePaged(shown, { match: (r, k) => [r.filingNo, ...[r.main, ...r.specs].flatMap((s) => [s.code, s.name])].some((t) => (t || '').toLowerCase().includes(k.toLowerCase())) })
const loader = useLoader(async () => { rows.value = await http.get('/plm/products') })
const load = () => loader.run()
onMounted(load)

const f = reactive({ visible: false, saving: false, row: null, spec: null, itemId: null, reason: '', password: '' })
// 自己带着其他规格的不能再挂到别人下面
const candidates = computed(() => rows.value.filter((r) => !r.specs.length && r.main.itemId !== f.row?.main.itemId))
const openLink = (row) => Object.assign(f, { visible: true, row, spec: null, itemId: null, reason: '', password: '' })
const openUnlink = (row, spec) => Object.assign(f, { visible: true, row, spec, itemId: null, reason: '', password: '' })
async function save() {
  if (f.saving) return
  if (!f.spec && !f.itemId) return ElMessage.warning('请选择其他规格')
  if (!f.reason.trim()) return ElMessage.warning(f.spec ? '请写明原因' : '请写明依据')
  if (!f.password) return ElMessage.warning('请输入签批密码')
  const url = `/plm/products/${f.row.main.itemId}/specs`
  f.saving = true
  try {
    if (f.spec) await http.post(`${url}/${f.spec.itemId}/unlink`, { reason: f.reason, password: f.password })
    else await http.post(url, { itemId: f.itemId, reason: f.reason, password: f.password })
    ElMessage.success(f.spec ? '已解除关联' : '规格已关联')
    f.visible = false
    load()
    emit('changed')
  } finally {
    f.saving = false
  }
}
</script>

<style scoped>
.note { margin: 8px 0 0; }
.grow { flex: 1; }
.spec { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; min-height: 26px; }
.warn { color: var(--el-color-warning); }
</style>
