<template>
  <div>
    <!-- 顶部协同待办提醒条 -->
    <el-alert v-if="todoTotal > 0" type="warning" :closable="false" show-icon style="margin-bottom:12px"
              :title="`当前有 ${todoTotal} 项协同待办：待确认标签设计稿 ${tech.pendingArtworkCount || 0} 份 · 待回复监督问题 ${unrepliedFindings} 项 · 待确认绩效通报 ${unackedPerf} 份`" />

    <div class="bar">
      <el-radio-group v-model="sub" size="small">
        <el-radio-button value="tech">合同与技术资料</el-radio-button>
        <el-radio-button value="exec">首件与发运 (ASN)</el-radio-button>
        <el-radio-button value="disp">余料退回/销毁申请</el-radio-button>
        <el-radio-button value="qms">监督整改 · 条件变化 · 绩效通报</el-radio-button>
      </el-radio-group>
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
    </div>

    <!-- 1. 合同与技术资料 -->
    <template v-if="sub === 'tech'">
      <el-card shadow="never" style="margin-top:10px" header="本厂委托生产合同摘要">
        <el-table :data="contracts" empty-text="暂无生效或历史委托生产合同" scrollbar-tabindex="0">
          <el-table-column label="合同编号" width="150"><template #default="{ row }"><span class="mono">{{ row.contractNo }}</span><div v-if="row.extNo" class="muted small">{{ row.extNo }}</div></template></el-table-column>
          <el-table-column label="合同名称与覆盖成品" min-width="200"><template #default="{ row }">{{ row.title }}<div class="muted small">{{ row.productNames || '—' }}</div></template></el-table-column>
          <el-table-column label="有效期" width="175"><template #default="{ row }"><span class="mono small">{{ row.validFrom }} ~ {{ row.validTo }}</span><div v-if="row.expiringSoon" style="color:var(--el-color-danger)" class="small">{{ row.daysLeft }} 天后到期</div></template></el-table-column>
          <el-table-column label="供料分工 / 损耗上限" min-width="190"><template #default="{ row }">原料{{ row.rmSupplyLabel }}（≤{{ row.rmLossLimitPct ?? 5 }}%）<div class="muted small">包材{{ row.pkSupplyLabel }}（≤{{ row.pkLossLimitPct ?? 3 }}%）</div></template></el-table-column>
          <el-table-column label="状态" width="90"><template #default="{ row }"><el-tag size="small" :type="row.state === 'IN_EFFECT' ? 'success' : 'info'">{{ row.stateLabel }}</el-tag></template></el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" style="margin-top:10px" header="已批准标签设计稿版本确认">
        <el-table :data="tech.artworks" empty-text="暂无已批准标签设计稿" scrollbar-tabindex="0">
          <el-table-column label="设计稿编号" width="150"><template #default="{ row }"><span class="mono">{{ row.artworkNo }}</span> v{{ row.versionNo }}</template></el-table-column>
          <el-table-column label="成品 / 包材" min-width="200"><template #default="{ row }">{{ row.fgName }}<div class="muted small">包材：{{ row.pkCode }} {{ row.pkName }}</div></template></el-table-column>
          <el-table-column label="改版说明 / 生产企业标注" min-width="190"><template #default="{ row }">{{ row.changeNote || '—' }}<div v-if="row.makerMarkLabel" class="muted small">{{ row.makerMarkLabel }}</div></template></el-table-column>
          <el-table-column label="设计稿附件" min-width="160">
            <template #default="{ row }">
              <div v-if="row.files && row.files.length">
                <el-link v-for="f in row.files" :key="f.id" type="primary" class="small" style="display:block" @click="downloadFile(f)">{{ f.fileName }}</el-link>
              </div>
              <span v-else class="muted small">暂无附件</span>
            </template>
          </el-table-column>
          <el-table-column label="签收状态" width="150">
            <template #default="{ row }">
              <el-tag v-if="row.acked" type="success" size="small">已签收 v{{ row.versionNo }}</el-tag>
              <el-button v-else size="small" type="primary" @click="ackArtwork(row)">确认按此版执行</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" style="margin-top:10px" header="成品出厂检验标准">
        <el-table :data="tech.fgSpecs" empty-text="暂无生效成品检验标准" scrollbar-tabindex="0">
          <el-table-column label="标准编号" width="145"><template #default="{ row }"><span class="mono">{{ row.specNo }}</span> v{{ row.versionNo }}</template></el-table-column>
          <el-table-column label="成品" min-width="160"><template #default="{ row }">{{ row.fgCode }} {{ row.fgName }}</template></el-table-column>
          <el-table-column label="检验项目（★为每批出厂必检）" min-width="280">
            <template #default="{ row }">
              <div v-for="l in row.lines" :key="l.lineNo" class="small">
                <span v-if="l.factoryTest" style="color:var(--el-color-danger)">★ </span>{{ l.name }}：{{ l.criteria || `${l.minValue ?? ''}~${l.maxValue ?? ''} ${l.unit || ''}` }}
              </div>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 2. 首件与发运 (ASN) -->
    <template v-if="sub === 'exec'">
      <el-card shadow="never" style="margin-top:10px">
        <template #header>
          <div class="bar"><span>产前首件确认</span><el-button size="small" type="primary" @click="openFaDlg">提交首件确认</el-button></div>
        </template>
        <el-table :data="faRows" empty-text="暂无首件确认记录" scrollbar-tabindex="0">
          <el-table-column label="单号" width="140"><template #default="{ row }"><span class="mono">{{ row.checkNo }}</span></template></el-table-column>
          <el-table-column label="委托单 / 成品" min-width="180"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span> · {{ row.fgName }}</template></el-table-column>
          <el-table-column label="抽检数" width="80" prop="sampleQty" />
          <el-table-column label="状态 / 审核意见" min-width="180"><template #default="{ row }"><el-tag size="small" :type="row.status === 'APPROVED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'warning'">{{ row.statusLabel }}</el-tag> <span class="muted small">{{ row.reviewNote || '' }}</span></template></el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" style="margin-top:10px">
        <template #header>
          <div class="bar"><span>成品发运通知单（ASN）</span><el-button size="small" type="primary" @click="openShipDlg">登记成品发货</el-button></div>
        </template>
        <el-table :data="shipRows" empty-text="暂无发货记录" scrollbar-tabindex="0">
          <el-table-column label="发运单" width="140"><template #default="{ row }"><span class="mono">{{ row.shipNo }}</span><div class="muted small">{{ row.shipDate }}</div></template></el-table-column>
          <el-table-column label="委托单 / 数量" min-width="170"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span> · {{ row.shipQty }}<div class="muted small">{{ row.cartonCount ?? '—' }} 箱 / {{ row.palletCount ?? '—' }} 托</div></template></el-table-column>
          <el-table-column label="物流 / 温控" min-width="180"><template #default="{ row }">{{ row.carrier }} <span class="mono">{{ row.trackingNo }}</span><div class="muted small">{{ row.tempCondition || '' }}</div></template></el-table-column>
          <el-table-column label="状态" width="95"><template #default="{ row }"><el-tag size="small" :type="row.status === 'RECEIVED' ? 'success' : 'warning'">{{ row.statusLabel }}</el-tag></template></el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 3. 余料退回/销毁申请 -->
    <template v-if="sub === 'disp'">
      <el-card shadow="never" style="margin-top:10px">
        <template #header>
          <div class="bar"><span>寄存仓余料退回 / 就地销毁申请</span><el-button size="small" type="primary" @click="openDispDlg">发起余料处理申请</el-button></div>
        </template>
        <el-table :data="dispRows" empty-text="暂无余料处理申请" scrollbar-tabindex="0">
          <el-table-column label="申请单" width="140"><template #default="{ row }"><span class="mono">{{ row.requestNo }}</span></template></el-table-column>
          <el-table-column label="类型" width="90"><template #default="{ row }"><el-tag size="small" :type="row.kind === 'DESTROY' ? 'danger' : 'primary'">{{ row.kindLabel }}</el-tag></template></el-table-column>
          <el-table-column label="批次与数量" min-width="190"><template #default="{ row }"><span class="mono">{{ row.batchNo }}</span> · {{ row.itemName }}（{{ row.qty }} {{ row.unit }}）</template></el-table-column>
          <el-table-column label="原因" min-width="160" prop="reason" show-overflow-tooltip />
          <el-table-column label="审批状态" width="150"><template #default="{ row }"><el-tag size="small" :type="row.status === 'APPROVED' ? 'success' : row.status === 'REJECTED' ? 'danger' : 'warning'">{{ row.statusLabel }}</el-tag> <span class="muted small">{{ row.reviewNote || '' }}</span></template></el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 4. 监督整改 / 条件变化 / 绩效通报 -->
    <template v-if="sub === 'qms'">
      <el-card shadow="never" style="margin-top:10px" header="品牌方监督记录与整改回复">
        <div v-if="!supRows.length" class="muted small">暂无品牌方监督记录</div>
        <div v-for="s in supRows" :key="s.id" class="sup-block">
          <div><b class="mono">{{ s.supervisionNo }}</b> · {{ s.supervisedOn }} {{ s.methodLabel }} <el-tag size="small">{{ s.conclusionLabel }}</el-tag></div>
          <div v-for="f in s.findings" :key="f.id" class="finding-row">
            <span><el-tag size="small" :type="f.severity === 'MAJOR' ? 'danger' : 'warning'">{{ f.severityLabel }}</el-tag> 问题 {{ f.seq }}：{{ f.description }}</span>
            <div v-if="f.oemReply" class="small" style="color:var(--el-color-success)">已回复：{{ f.oemReply }}</div>
            <el-button v-else size="small" text type="primary" @click="replyFinding(s, f)">提交整改回复</el-button>
          </div>
        </div>
      </el-card>

      <el-card shadow="never" style="margin-top:10px">
        <template #header>
          <div class="bar"><span>生产条件/能力变化主动申报（GMP 第五十三条）</span><el-button size="small" type="primary" @click="openChangeDlg">主动申报变化</el-button></div>
        </template>
        <el-table :data="changeRows" empty-text="暂无条件变化申报记录" scrollbar-tabindex="0">
          <el-table-column label="单号" width="140"><template #default="{ row }"><span class="mono">{{ row.changeNo }}</span><div class="muted small">{{ row.foundOn }}</div></template></el-table-column>
          <el-table-column label="变化类别" min-width="150" prop="typeLabels" />
          <el-table-column label="变化说明" min-width="200" prop="description" show-overflow-tooltip />
          <el-table-column label="品牌方评估" width="140"><template #default="{ row }"><el-tag size="small" :type="row.status === 'STOPPED' ? 'danger' : row.status === 'PENDING' ? 'warning' : 'success'">{{ row.statusLabel }}</el-tag></template></el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" style="margin-top:10px" header="受托厂绩效改进通报">
        <el-table :data="perfRows" empty-text="暂无品牌方发布的绩效通报" scrollbar-tabindex="0">
          <el-table-column label="周期" width="110" prop="periodLabel" />
          <el-table-column label="指标与评级" min-width="210"><template #default="{ row }">合格 {{ row.passRatePct }}% · 准交 {{ row.onTimeRatePct }}% · {{ row.score }} 分（{{ row.grade }} 级）</template></el-table-column>
          <el-table-column label="改进要求" min-width="180" prop="improvementNote" />
          <el-table-column label="确认状态" width="150">
            <template #default="{ row }">
              <span v-if="row.oemAckNote" class="small" style="color:var(--el-color-success)">已确认：{{ row.oemAckNote }}</span>
              <el-button v-else size="small" type="primary" @click="ackPerf(row)">确认改进计划</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 弹窗：提交首件 -->
    <el-dialog v-model="faDlg.visible" title="提交产前首件确认" width="480px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="委托单（仅已发料生产中）">
          <el-select v-model="faDlg.moId" filterable style="width:100%">
            <el-option v-for="o in issuedOrders" :key="o.id" :value="o.id" :label="`${o.moNo} ${o.fgName}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="首件抽检数量"><el-input-number v-model="faDlg.sampleQty" :min="1" style="width:100%" /></el-form-item>
        <el-form-item label="首件五项核对">
          <el-checkbox v-model="faDlg.packagingOk">包材与标签核对无误</el-checkbox>
          <el-checkbox v-model="faDlg.codingOk">批号/限用日期打码清晰</el-checkbox>
          <el-checkbox v-model="faDlg.netContentOk">净含量合格</el-checkbox>
          <el-checkbox v-model="faDlg.sealingOk">密封/真空测试合格</el-checkbox>
          <el-checkbox v-model="faDlg.appearanceOk">外观感官合格</el-checkbox>
        </el-form-item>
        <el-form-item label="备注（选填）"><el-input v-model="faDlg.note" maxlength="1000" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="faDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="faDlg.saving" @click="submitFa">提交品牌方审核</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗：登记成品发运 ASN -->
    <el-dialog v-model="shipDlg.visible" title="登记委外成品发运通知单（ASN）" width="520px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="委托单">
          <el-select v-model="shipDlg.moId" filterable style="width:100%">
            <el-option v-for="o in activeOrders" :key="o.id" :value="o.id" :label="`${o.moNo} ${o.fgName}`" />
          </el-select>
        </el-form-item>
        <div class="grid2">
          <el-form-item label="发货数量"><el-input-number v-model="shipDlg.shipQty" :min="1" style="width:100%" /></el-form-item>
          <el-form-item label="发货日期"><el-date-picker v-model="shipDlg.shipDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <div class="grid2">
          <el-form-item label="承运物流商"><el-input v-model="shipDlg.carrier" placeholder="如：顺丰冷运" /></el-form-item>
          <el-form-item label="运单号"><el-input v-model="shipDlg.trackingNo" /></el-form-item>
        </div>
        <div class="grid2">
          <el-form-item label="箱数 / 托数">
            <div style="display:flex;gap:8px"><el-input-number v-model="shipDlg.cartonCount" :min="0" placeholder="箱" /><el-input-number v-model="shipDlg.palletCount" :min="0" placeholder="托" /></div>
          </el-form-item>
          <el-form-item label="运输温控条件"><el-input v-model="shipDlg.tempCondition" placeholder="如：常温 15-25℃" /></el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="shipDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="shipDlg.saving" @click="submitShip">提交发运通知</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗：余料退回/销毁申请 -->
    <el-dialog v-model="dispDlg.visible" title="发起寄存仓余料处理申请" width="480px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="申请类型">
          <el-radio-group v-model="dispDlg.kind">
            <el-radio-button value="RETURN">余料退回品牌方</el-radio-button>
            <el-radio-button value="DESTROY">就地销毁</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="本厂寄存仓可用余料批次">
          <el-select v-model="dispDlg.batchId" filterable style="width:100%">
            <el-option v-for="b in consignBatches" :key="b.batchId" :value="b.batchId" :label="`${b.batchNo} ${b.itemName}（可用余料 ${b.onHand} ${b.unit}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="申请数量"><el-input-number v-model="dispDlg.qty" :min="0.01" :precision="2" style="width:100%" /></el-form-item>
        <el-form-item label="原因"><el-input v-model="dispDlg.reason" type="textarea" :rows="2" maxlength="500" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dispDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="dispDlg.saving" @click="submitDisp">提交审批</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗：主动申报生产条件变化 -->
    <el-dialog v-model="chgDlg.visible" title="主动申报生产条件/能力变化" width="500px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="变化类别">
          <el-checkbox-group v-model="chgDlg.types">
            <el-checkbox value="LICENSE">生产许可/场地</el-checkbox>
            <el-checkbox value="EQUIPMENT">关键设备/产线</el-checkbox>
            <el-checkbox value="PERSONNEL">质量安全负责人/关键人员</el-checkbox>
            <el-checkbox value="CAPACITY">产能/外协</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="发生/发现日期"><el-date-picker v-model="chgDlg.foundOn" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="变化详细说明"><el-input v-model="chgDlg.description" type="textarea" :rows="3" maxlength="1000" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="chgDlg.visible = false">取消</el-button>
        <el-button type="primary" :loading="chgDlg.saving" @click="submitChange">提交品牌方评估</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import { today } from '../utils/format'

const props = defineProps({ activeOrders: { type: Array, default: () => [] } })
const issuedOrders = computed(() => props.activeOrders.filter((o) => !o.status || o.status === 'ISSUED'))
const sub = ref('tech')
const loading = ref(false)
const contracts = ref([])
const tech = ref({ fgSpecs: [], artworks: [], pendingArtworkCount: 0 })
const faRows = ref([])
const shipRows = ref([])
const consignBatches = ref([])
const dispRows = ref([])
const supRows = ref([])
const changeRows = ref([])
const perfRows = ref([])

const unrepliedFindings = computed(() => supRows.value.flatMap((s) => s.findings || []).filter((f) => !f.oemReply).length)
const unackedPerf = computed(() => perfRows.value.filter((p) => !p.oemAckNote).length)
const todoTotal = computed(() => (tech.value.pendingArtworkCount || 0) + unrepliedFindings.value + unackedPerf.value)

async function load() {
  loading.value = true
  try {
    const [cs, tc, fa, sh, cb, dp, sp, ch, pf] = await Promise.all([
      http.get('/portal/oem/contracts'),
      http.get('/portal/oem/tech'),
      http.get('/portal/oem/execution/first-articles'),
      http.get('/portal/oem/execution/shipments'),
      http.get('/portal/oem/execution/consign-batches'),
      http.get('/portal/oem/execution/disposal-requests'),
      http.get('/portal/oem/supervisions'),
      http.get('/portal/oem/changes'),
      http.get('/portal/oem/execution/perf-notices'),
    ])
    contracts.value = cs
    tech.value = tc
    faRows.value = fa
    shipRows.value = sh
    consignBatches.value = cb
    dispRows.value = dp
    supRows.value = sp
    changeRows.value = ch
    perfRows.value = pf
  } finally {
    loading.value = false
  }
}
onMounted(load)

async function downloadFile(f) {
  const res = await http.get(`/portal/oem/attachments/${f.id}/download`, { responseType: 'blob' })
  const url = URL.createObjectURL(res)
  const a = document.createElement('a')
  a.href = url
  a.download = f.fileName || 'artwork'
  a.click()
  URL.revokeObjectURL(url)
}

async function ackArtwork(row) {
  await http.post(`/portal/oem/tech/artworks/${row.artworkId}/ack`, { note: '已核对最新版标签设计稿并按此执行' })
  ElMessage.success(`设计稿 ${row.artworkNo} v${row.versionNo} 已签收`)
  load()
}

const faDlg = reactive({ visible: false, saving: false, moId: null, sampleQty: 5, packagingOk: true, codingOk: true, netContentOk: true, sealingOk: true, appearanceOk: true, note: '' })
function openFaDlg() {
  Object.assign(faDlg, { visible: true, saving: false, moId: issuedOrders.value[0]?.id || null, sampleQty: 5, packagingOk: true, codingOk: true, netContentOk: true, sealingOk: true, appearanceOk: true, note: '' })
}
async function submitFa() {
  if (!faDlg.moId) return ElMessage.warning('请选择委托单')
  faDlg.saving = true
  try {
    await http.post('/portal/oem/execution/first-articles', { ...faDlg })
    ElMessage.success('首件确认已提交，等待品牌方审核')
    faDlg.visible = false
    load()
  } finally { faDlg.saving = false }
}

const shipDlg = reactive({ visible: false, saving: false, moId: null, shipQty: 100, shipDate: today(), carrier: '', trackingNo: '', cartonCount: 1, palletCount: 1, tempCondition: '常温' })
function openShipDlg() {
  Object.assign(shipDlg, { visible: true, saving: false, moId: props.activeOrders[0]?.id || null, shipQty: 100, shipDate: today(), carrier: '', trackingNo: '', cartonCount: 1, palletCount: 1, tempCondition: '常温' })
}
async function submitShip() {
  if (!shipDlg.moId || !shipDlg.carrier.trim() || !shipDlg.trackingNo.trim()) return ElMessage.warning('请选择委托单并填写物流商与运单号')
  shipDlg.saving = true
  try {
    await http.post('/portal/oem/execution/shipments', { ...shipDlg })
    ElMessage.success('发运通知单已提交')
    shipDlg.visible = false
    load()
  } finally { shipDlg.saving = false }
}

const dispDlg = reactive({ visible: false, saving: false, kind: 'RETURN', batchId: null, qty: 1, reason: '' })
function openDispDlg() {
  Object.assign(dispDlg, { visible: true, saving: false, kind: 'RETURN', batchId: consignBatches.value[0]?.batchId || null, qty: 1, reason: '' })
}
async function submitDisp() {
  if (!dispDlg.batchId || !dispDlg.reason.trim()) return ElMessage.warning('请选择批次并填写原因')
  dispDlg.saving = true
  try {
    await http.post('/portal/oem/execution/disposal-requests', { ...dispDlg })
    ElMessage.success('余料处理申请已提交品牌方审批')
    dispDlg.visible = false
    load()
  } finally { dispDlg.saving = false }
}

async function replyFinding(s, f) {
  let reply
  try {
    reply = (await ElMessageBox.prompt('请填写整改措施与落实情况', `回复 ${s.supervisionNo} 问题 ${f.seq}`, { inputValidator: (v) => !!v?.trim() || '请填写整改回复' })).value
  } catch { return }
  await http.post(`/portal/oem/supervisions/${s.id}/findings/${f.id}/reply`, { reply })
  ElMessage.success('整改回复已提交')
  load()
}

const chgDlg = reactive({ visible: false, saving: false, types: ['EQUIPMENT'], foundOn: today(), description: '' })
function openChangeDlg() {
  Object.assign(chgDlg, { visible: true, saving: false, types: ['EQUIPMENT'], foundOn: today(), description: '' })
}
async function submitChange() {
  if (!chgDlg.types.length || !chgDlg.description.trim()) return ElMessage.warning('请勾选变化类别并填写说明')
  chgDlg.saving = true
  try {
    await http.post('/portal/oem/changes', { types: chgDlg.types, foundOn: chgDlg.foundOn, description: chgDlg.description })
    ElMessage.success('已向品牌方提交生产条件变化申报')
    chgDlg.visible = false
    load()
  } finally { chgDlg.saving = false }
}

async function ackPerf(row) {
  let note
  try {
    note = (await ElMessageBox.prompt('请填写本厂针对该期绩效的确认与改进计划', `确认 ${row.periodLabel} 绩效通报`, { inputValidator: (v) => !!v?.trim() || '请填写确认说明' })).value
  } catch { return }
  await http.post(`/portal/oem/execution/perf-notices/${row.id}/ack`, { note })
  ElMessage.success('已确认绩效改进通报')
  load()
}
</script>

<style scoped>
.bar { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.sup-block { padding: 8px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.finding-row { margin: 6px 0 0 12px; line-height: 1.6; }
</style>
