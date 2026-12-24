<template>
  <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
  <div v-else class="stack">
    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header><b>各受托厂寄存仓</b></template>
      <p class="muted small intro">
        发给受托厂的原料、包材先进它的寄存仓，受托厂签收，完工时核销。没用完的可以留在厂里，下一张委托单会先用这些余料；不用的退回自有仓或销毁。<br>
        发料后 {{ data?.receiptGraceDays ?? 3 }} 天没签收、满 {{ data?.countIntervalMonths ?? 3 }} 个月没对账的会进总览待办。
      </p>
      <el-table :data="sites" row-key="warehouseId" v-loading="loader.loading.value" scrollbar-tabindex="0"
                empty-text="还没有受托厂寄存仓。在“主数据 → 仓库”新增类型为“代工厂寄存仓”的仓库，并关联受托厂">
        <el-table-column label="受托厂" min-width="150">
          <template #default="{ row }">
            {{ row.factoryName }}<div class="muted small">{{ row.warehouseName }}</div>
            <div v-if="row.stoppedBy" class="small bad">已停止委托（{{ row.stoppedBy }}）<template v-if="row.batchCount">，还有 {{ row.batchCount }} 批料要清点处理</template></div>
            <div v-if="narrow" class="small">在厂 {{ row.batchCount }} 批，余料 {{ row.freeCount }} 批 · {{ countText(row) }}</div>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="在厂 / 余料" width="120"><template #default="{ row }"><span class="mono">{{ row.batchCount }} 批 / {{ row.freeCount }} 批</span></template></el-table-column>
        <el-table-column v-if="!narrow" label="对账" min-width="150">
          <template #default="{ row }">
            <el-tag v-if="row.countPending || row.countDue" :type="row.countPending ? 'danger' : 'warning'" size="small" disable-transitions>{{ countText(row) }}</el-tag>
            <span v-else class="small">{{ countText(row) }}</span>
            <div v-if="row.lastCountOn" class="muted small">上次 {{ row.lastCountOn }}</div>
          </template>
        </el-table-column>
        <el-table-column v-if="canEnter || canJudge" label="" :width="narrow ? 110 : 270">
          <template #default="{ row }">
            <div class="acts">
              <el-button v-if="canEnter" size="small" text type="primary" :disabled="!row.batchCount || row.countPending" @click="countDialog.open(row, rowsOf(row))">登记盘点</el-button>
              <el-button v-if="canMove" size="small" text :disabled="!row.freeCount" @click="openDispose(row, 'returns')">退回余料</el-button>
              <el-button v-if="canJudge" size="small" text type="danger" :disabled="!row.freeCount" @click="openDispose(row, 'destroys')">销毁余料</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card v-if="waiting.length || openReceipts.length || openCounts.length" shadow="never">
      <template #header><b>要处理的</b></template>
      <div v-for="c in openCounts" :key="`c${c.id}`" class="todo">
        <div>
          <el-tag type="danger" size="small" disable-transitions>对账差异</el-tag> {{ c.factoryName }} <span class="mono">{{ c.countNo }}</span>
          <div class="muted small">{{ c.countedOn }} 盘点，{{ c.diffCount }} 批和账面不一致<template v-if="c.extraNote">；账上没有的料：{{ c.extraNote }}</template></div>
        </div>
        <el-button v-if="canJudge" size="small" type="primary" plain @click="openCount(c)">处理对账差异</el-button>
        <el-button v-else size="small" text @click="openCount(c)">查看差异</el-button>
      </div>
      <div v-for="r in openReceipts" :key="`r${r.id}`" class="todo">
        <div>
          <el-tag type="danger" size="small" disable-transitions>签收差异</el-tag> {{ r.factoryName }} <span class="mono">{{ r.moNo }}</span> · {{ r.itemName }} <span class="mono">{{ r.batchNo }}</span>
          <div class="muted small">发出 {{ fmtQty(r.sentQty) }}，实收 {{ fmtQty(r.receivedQty) }} {{ r.unit }}：{{ r.problemNote }}。没处理前这张单不能完工和取消</div>
        </div>
        <el-button v-if="canJudge" size="small" type="primary" plain @click="openReceipt(r)">处理签收差异</el-button>
      </div>
      <div v-for="g in waiting" :key="`w${g.moId}`" class="todo">
        <div>
          <el-tag type="warning" size="small" disable-transitions>待签收</el-tag> {{ g.factoryName }} <span class="mono">{{ g.moNo }}</span>
          <div class="muted small">{{ g.sentOn }} 发出 {{ g.rows.length }} 批：{{ g.rows.map((r) => r.itemName).join('、') }}</div>
        </div>
        <el-button v-if="canEnter" size="small" plain @click="signDialog.open(g.rows)">登记线下签收</el-button>
      </div>
    </el-card>

    <el-card shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="head">
          <el-radio-group v-model="view" size="small" aria-label="查看料账或记录">
            <el-radio-button value="ledger">委外寄售料账</el-radio-button>
            <el-radio-button value="receipts">签收记录</el-radio-button>
            <el-radio-button value="counts">对账记录</el-radio-button>
            <el-radio-button value="disposals">退回和销毁</el-radio-button>
          </el-radio-group>
          <ExportButton :key="view" :report="VIEWS[view].report" :label="VIEWS[view].label" />
        </div>
        <el-input v-if="view === 'ledger'" v-model="ct.keyword.value" class="search" aria-label="搜索料账" placeholder="搜索受托厂、物料、批号、委托单" clearable />
      </template>

      <template v-if="view === 'ledger'">
        <el-table :data="ct.paged.value" size="small" empty-text="各受托厂寄存仓当前无在厂余料" scrollbar-tabindex="0">
          <el-table-column label="物料和批号" min-width="190">
            <template #default="{ row }">
              {{ row.itemName }}<div class="small"><BatchNo :no="row.batchNo" /></div>
              <div class="muted small">{{ row.factoryName }} · {{ row.warehouseName }}</div>
              <div v-if="narrow" class="small">余料 {{ fmtQty(row.free) }} {{ row.unit }}<template v-if="hint(row)"> · {{ hint(row) }}</template></div>
            </template>
          </el-table-column>
          <el-table-column label="在厂" width="105" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qty) }} {{ row.unit }}</span></template></el-table-column>
          <el-table-column v-if="!narrow" label="委托单占用" min-width="140">
            <template #default="{ row }"><span class="mono">{{ fmtQty(row.held) }}</span><div v-if="row.moNos.length" class="muted small mono">{{ row.moNos.join('、') }}</div></template>
          </el-table-column>
          <el-table-column v-if="!narrow" label="余料" min-width="150">
            <template #default="{ row }">
              <span class="mono">{{ fmtQty(row.free) }}</span>
              <div v-if="hint(row)" class="small" :class="{ bad: !row.reusable || row.artworkOutdated }">{{ hint(row) }}</div>
            </template>
          </el-table-column>
          <el-table-column v-if="!narrow" label="批次状态" width="110"><template #default="{ row }"><StatusTag :status="row.status" :label="row.statusLabel" /></template></el-table-column>
          <el-table-column v-if="!narrow" label="有效期至" width="115"><template #default="{ row }"><span class="mono">{{ row.expDate || '—' }}</span></template></el-table-column>
          <el-table-column v-if="hasPrice && !narrow" label="在厂货值" width="120" align="right">
            <template #default="{ row }"><span class="mono">{{ row.value != null ? `¥${fmtQty(row.value)}` : '—' }}</span></template>
          </el-table-column>
        </el-table>
        <ListPager v-model:page="ct.page.value" v-model:size="ct.size.value" :total="ct.total.value" />
      </template>

      <template v-else-if="view === 'receipts'">
        <el-table :data="rp.paged.value" size="small" empty-text="还没有签收记录" scrollbar-tabindex="0">
          <el-table-column label="委托单和物料" min-width="190"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="small">{{ row.itemName }} <span class="mono">{{ row.batchNo }}</span></div><div class="muted small">{{ row.factoryName }}</div></template></el-table-column>
          <el-table-column label="发出 / 实收" width="130" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.sentQty) }} / {{ fmtQty(row.receivedQty) }}</span><div class="muted small">{{ row.unit }}</div></template></el-table-column>
          <el-table-column label="签收" min-width="140"><template #default="{ row }">{{ row.receivedOn }}<div class="muted small">{{ row.receiver }}（{{ row.methodLabel }}）</div></template></el-table-column>
          <el-table-column label="差异和处理" min-width="200">
            <template #default="{ row }">
              <span v-if="!row.hasProblem">相符</span>
              <template v-else>{{ row.problemNote }}<div class="small" :class="row.open ? 'bad' : 'muted'">{{ row.open ? '等质量部门处理' : `${row.resolutionLabel}：${row.resolveNote}（${row.resolvedBy}）` }}</div></template>
            </template>
          </el-table-column>
        </el-table>
        <ListPager v-model:page="rp.page.value" v-model:size="rp.size.value" :total="rp.total.value" />
        <ListCapHint :count="data?.receipts.length || 0" />
      </template>

      <template v-else-if="view === 'counts'">
        <el-table :data="cp.paged.value" size="small" empty-text="还没有对过账" scrollbar-tabindex="0">
          <el-table-column label="对账单" min-width="170"><template #default="{ row }"><span class="mono">{{ row.countNo }}</span><div class="small">{{ row.factoryName }}</div><div class="muted small">{{ row.countedOn }} · {{ row.counter }}（{{ row.methodLabel }}）</div></template></el-table-column>
          <el-table-column label="结果" min-width="160">
            <template #default="{ row }">
              <el-tag :type="COUNT_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag>
              <div class="muted small">共 {{ row.batchCount }} 批<template v-if="row.diffCount">，{{ row.diffCount }} 批有差异</template></div>
            </template>
          </el-table-column>
          <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text @click="openCount(row)">详情</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="cp.page.value" v-model:size="cp.size.value" :total="cp.total.value" />
      </template>

      <template v-else>
        <el-table :data="dp.paged.value" size="small" empty-text="还没有退回或销毁过余料" scrollbar-tabindex="0">
          <el-table-column label="单号" min-width="170">
            <template #default="{ row }"><span class="mono">{{ row.disposalNo }}</span> <el-tag :type="row.kind === 'DESTROY' ? 'danger' : 'info'" size="small" disable-transitions>{{ row.kindLabel }}</el-tag><div class="muted small">{{ row.factoryName }} · {{ row.handledOn }}</div></template>
          </el-table-column>
          <el-table-column label="物料" min-width="190"><template #default="{ row }"><div v-for="l in row.lines" :key="l.batchNo" class="small">{{ l.itemName }} <span class="mono">{{ l.batchNo }}</span> · {{ fmtQty(l.qty) }} {{ l.unit }}</div></template></el-table-column>
          <el-table-column label="证明" width="110"><template #default="{ row }"><span v-if="row.kind !== 'DESTROY'" class="muted">—</span><span v-else :class="{ bad: row.proofMissing }">{{ row.proofMissing ? '还没上传' : '已上传' }}</span></template></el-table-column>
          <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" text @click="Object.assign(dv, { visible: true, row })">详情</el-button></template></el-table-column>
        </el-table>
        <ListPager v-model:page="dp.page.value" v-model:size="dp.size.value" :total="dp.total.value" />
      </template>
    </el-card>

    <MaterialSignDialog ref="signDialog" base="/oem-materials" offline @done="refreshed" />
    <MaterialCountDialog ref="countDialog" base="/oem-materials" offline @done="refreshed" />

    <!-- 签收差异 -->
    <el-dialog v-model="rs.visible" :title="`处理签收差异：${rs.row?.moNo || ''}`" width="520px" :close-on-click-modal="false">
      <el-form v-if="rs.row" label-position="top" @submit.prevent>
        <p class="small" style="margin-top:0">{{ rs.row.itemName }} <span class="mono">{{ rs.row.batchNo }}</span>：发出 {{ fmtQty(rs.row.sentQty) }} {{ rs.row.unit }}，实收 {{ fmtQty(rs.row.receivedQty) }}。{{ rs.row.receiver }} 写明：{{ rs.row.problemNote }}</p>
        <el-form-item label="怎么处理">
          <el-radio-group v-model="rs.resolution" aria-label="怎么处理">
            <el-radio value="LOSS" :disabled="!rs.row.canRegisterLoss">差的数量登记成损耗</el-radio>
            <el-radio value="EXPLAINED">核实说明，不改数量</el-radio>
          </el-radio-group>
          <div class="muted small">登记损耗会扣减寄存仓库存，算作这张单的耗用；已经补发或找到实物的写核实说明。</div>
        </el-form-item>
        <el-form-item label="核实情况"><el-input id="om-rs-note" v-model="rs.note" type="textarea" :rows="2" maxlength="300" placeholder="如：运输途中破损，已向承运商索赔" /></el-form-item>
        <el-form-item label="签批密码（本人登录密码）"><el-input id="om-rs-pwd" v-model="rs.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="resolveReceipt" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rs.visible = false">取消</el-button>
        <el-button type="primary" :loading="rs.saving" @click="resolveReceipt">签批处理结果</el-button>
      </template>
    </el-dialog>

    <!-- 对账详情和差异处理 -->
    <el-dialog v-model="cv.visible" :title="`寄存物料对账 ${cv.row?.countNo || ''}`" width="680px" :close-on-click-modal="!cv.judging">
      <template v-if="cv.row">
        <p class="small" style="margin-top:0">{{ cv.row.factoryName }} · {{ cv.row.warehouseName }} · {{ cv.row.countedOn }} 盘点，盘点人 {{ cv.row.counter }}（{{ cv.row.methodLabel }}）</p>
        <p v-if="cv.row.extraNote" class="small bad">账上没有的料：{{ cv.row.extraNote }}</p>
        <div v-for="l in cv.lines" :key="l.id" class="cline">
          <div>{{ l.itemName }} <span class="mono small">{{ l.batchNo }}</span>
            <div class="small" :class="Number(l.diff) ? 'bad' : 'muted'">账面 {{ fmtQty(l.bookQty) }}，实盘 {{ fmtQty(l.countedQty) }} {{ l.unit }}<template v-if="l.note">：{{ l.note }}</template></div>
            <div v-if="l.resolutionLabel" class="muted small">{{ l.resolutionLabel }}<template v-if="l.resolveNote">：{{ l.resolveNote }}</template></div>
          </div>
          <template v-if="cv.judging && Number(l.diff)">
            <el-radio-group v-model="l.resolution" :aria-label="`${l.itemName} ${l.batchNo} 怎么处理`">
              <el-radio value="ADJUST">按实盘调整账面</el-radio><el-radio value="EXPLAINED">不调整，写核实说明</el-radio>
            </el-radio-group>
            <el-input v-if="l.resolution === 'EXPLAINED'" v-model="l.answer" maxlength="300" :aria-label="`${l.itemName} ${l.batchNo} 的核实说明`" placeholder="如：已在委托单上登记损耗" />
          </template>
        </div>
        <el-form v-if="cv.judging" label-position="top" class="judge" @submit.prevent>
          <p class="muted small">记在没完工委托单上的料不能直接调少，先在那张单的明细里登记寄存仓损耗，这里再选“不调整”。</p>
          <el-form-item label="差异原因"><el-input id="om-cv-note" v-model="cv.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
          <el-form-item label="签批密码（本人登录密码）"><el-input id="om-cv-pwd" v-model="cv.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="resolveCount" /></el-form-item>
        </el-form>
        <p v-if="cv.row.resolvedBy" class="small">差异原因：{{ cv.row.resolveNote }}（{{ cv.row.resolvedBy }} 签批）<template v-if="cv.row.invDocNo">，盘点单 <span class="mono">{{ cv.row.invDocNo }}</span></template></p>
      </template>
      <template #footer>
        <el-button @click="cv.visible = false">{{ cv.judging ? '取消' : '关闭' }}</el-button>
        <el-button v-if="cv.judging" type="primary" :loading="cv.saving" @click="resolveCount">签批处理结果</el-button>
      </template>
    </el-dialog>

    <!-- 退回或销毁 -->
    <el-dialog v-model="ds.visible" :title="`${ds.kind === 'returns' ? '退回余料' : '销毁余料'}：${ds.site?.factoryName || ''}`" width="620px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">{{ ds.kind === 'returns' ? '实物回到自有仓、清点以后登记，系统生成调拨单。' : '在受托厂销毁以后登记，系统生成报废单；保存后上传销毁证明。' }}只列出余料，记在没完工委托单上的先在单子上处理。</p>
        <div v-for="l in ds.lines" :key="l.batchId" class="dline">
          <div>{{ l.itemName }}<div class="muted small"><span class="mono">{{ l.batchNo }}</span> · 余料 {{ fmtQty(l.free) }} {{ l.unit }}<template v-if="hint(l)"> · {{ hint(l) }}</template></div></div>
          <el-input-number :id="`om-ds-${l.batchId}`" v-model="l.move" :aria-label="`${l.itemName} ${l.batchNo} 的${ds.kind === 'returns' ? '退回' : '销毁'}数量`" placeholder="不处理留空" :min="0" :max="Number(l.free)" :precision="4" :controls="false" />
        </div>
        <div class="form-row">
          <el-form-item v-if="ds.kind === 'returns'" label="退回到">
            <el-select id="om-ds-wh" v-model="ds.toWarehouseId" placeholder="选择自有仓" style="width:100%"><el-option v-for="w in rd.ownWarehouses.value" :key="w.id" :value="w.id" :label="w.name" /></el-select>
          </el-form-item>
          <el-form-item :label="ds.kind === 'returns' ? '到货日期' : '销毁日期'"><el-date-picker id="om-ds-date" v-model="ds.handledOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" /></el-form-item>
        </div>
        <el-form-item :label="ds.kind === 'returns' ? '退回原因' : '销毁原因'"><el-input id="om-ds-reason" v-model="ds.reason" maxlength="200" :placeholder="ds.kind === 'returns' ? '如：近期不再委托这家生产' : '如：彩盒已换版，旧版不能再用'" /></el-form-item>
        <template v-if="ds.kind === 'destroys'">
          <el-form-item label="销毁方式"><el-input id="om-ds-method" v-model="ds.methodNote" maxlength="300" placeholder="如：粉碎后交有资质的单位处理" /></el-form-item>
          <el-form-item label="见证人"><el-input id="om-ds-witness" v-model="ds.witness" maxlength="100" placeholder="双方在场的人" /></el-form-item>
          <el-form-item label="签批密码（本人登录密码）"><el-input id="om-ds-pwd" v-model="ds.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="dispose" /></el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="ds.visible = false">取消</el-button>
        <el-button :type="ds.kind === 'returns' ? 'primary' : 'danger'" :loading="ds.saving" @click="dispose">{{ ds.kind === 'returns' ? '确认退回' : '签批销毁' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dv.visible" :title="`${dv.row?.kindLabel || ''} ${dv.row?.disposalNo || ''}`" width="560px">
      <template v-if="dv.row">
        <p class="small" style="margin-top:0">{{ dv.row.factoryName }} · {{ dv.row.warehouseName }}<template v-if="dv.row.toWarehouseName"> → {{ dv.row.toWarehouseName }}</template> · {{ dv.row.handledOn }}</p>
        <div v-for="l in dv.row.lines" :key="l.batchNo" class="small">{{ l.itemName }} <span class="mono">{{ l.batchNo }}</span> · {{ fmtQty(l.qty) }} {{ l.unit }}</div>
        <p class="small">原因：{{ dv.row.reason }}<template v-if="dv.row.methodNote"><br>方式：{{ dv.row.methodNote }}<br>见证人：{{ dv.row.witness }}，签批人：{{ dv.row.signedByName }}</template></p>
        <p class="muted small">{{ dv.row.kind === 'DESTROY' ? '报废单' : '调拨单' }} <span class="mono">{{ dv.row.invDocNo }}</span>，{{ dv.row.createdBy }} {{ fmtTime(dv.row.createdAt) }} 登记</p>
        <AttachmentList owner-type="OEM_DISPOSAL" :owner-id="dv.row.id" :can-upload="canEnter" :title="dv.row.kind === 'DESTROY' ? '销毁证明、照片' : '送货单、照片'" :empty-text="dv.row.kind === 'DESTROY' ? '还没有上传销毁证明' : '还没有上传（不是必须的）'" />
      </template>
      <template #footer><el-button @click="closeDisposal">关闭</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'
import AttachmentList from './AttachmentList.vue'
import BatchNo from './BatchNo.vue'
import ExportButton from './ExportButton.vue'
import ListCapHint from './ListCapHint.vue'
import ListPager from './ListPager.vue'
import LoadError from './LoadError.vue'
import MaterialCountDialog from './MaterialCountDialog.vue'
import MaterialSignDialog from './MaterialSignDialog.vue'
import StatusTag from './StatusTag.vue'

/** 受托厂手里的物料：签收、料账、对账、余料退回和销毁。料账（含货值）由生产页传进来，有改动时发 changed 让它重取。 */
const props = defineProps({ rows: { type: Array, required: true } })
const emit = defineEmits(['changed'])

const VIEWS = {
  ledger: { report: 'oem-consignment', label: '导出料账' },
  receipts: { report: 'oem-material-receipts', label: '导出签收记录' },
  counts: { report: 'oem-material-counts', label: '导出对账记录' },
  disposals: { report: 'oem-material-disposals', label: '导出退回和销毁' }
}
const COUNT_TAG = { MATCHED: 'success', PENDING: 'danger', RESOLVED: 'info' }

const auth = useAuth()
const rd = useRefData()
const narrow = window.innerWidth < 640
const canEnter = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'WAREHOUSE', 'QA', 'QSO'))
const canMove = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'WAREHOUSE'))
const canJudge = computed(() => auth.hasAny('QA', 'QSO'))

const data = ref(null)
const view = ref('ledger')
const loader = useLoader(async () => { data.value = await http.get('/oem-materials') })
const load = () => loader.run()
function refreshed(d) {
  data.value = d
  emit('changed')
}
onMounted(load)
defineExpose({ load })

const sites = computed(() => data.value?.sites || [])
const openReceipts = computed(() => (data.value?.receipts || []).filter((r) => r.open))
const openCounts = computed(() => (data.value?.counts || []).filter((c) => c.status === 'PENDING'))
// 待签收按委托单合在一起，一张单一次签
const waiting = computed(() => {
  const by = new Map()
  for (const w of data.value?.waiting || []) {
    if (!by.has(w.moId)) by.set(w.moId, { moId: w.moId, moNo: w.moNo, factoryName: w.factoryName, sentOn: w.sentOn, rows: [] })
    by.get(w.moId).rows.push(w)
  }
  return [...by.values()]
})
const rowsOf = (site) => props.rows.filter((r) => r.warehouseId === site.warehouseId)
const hasPrice = computed(() => props.rows.some((r) => r.value != null))
const ct = usePaged(computed(() => props.rows), { match: textMatch('factoryName', 'warehouseName', 'warehouseCode', 'batchNo', 'itemCode', 'itemName', (r) => r.moNos.join(' ')) })
const rp = usePaged(computed(() => data.value?.receipts))
const cp = usePaged(computed(() => data.value?.counts))
const dp = usePaged(computed(() => data.value?.disposals))
const signDialog = ref()
const countDialog = ref()

function countText(s) {
  if (s.countPending) return '有差异待处理'
  if (s.countDue) return `该对账了（${s.nextCountOn}）`
  return s.nextCountOn ? `下次 ${s.nextCountOn}` : '没有料，不用对账'
}
/** 余料能不能给下一张单用。 */
function hint(r) {
  if (!(Number(r.free) > 0)) return ''
  if (r.expired) return '已过期，不能再用'
  if (!r.reusable) return `${r.statusLabel}，不能再用`
  return r.artworkOutdated ? '按旧版设计稿印的，核对后再用' : '下一张单先用'
}

const rs = reactive({ visible: false, saving: false, row: null, resolution: '', note: '', password: '' })
function openReceipt(row) {
  Object.assign(rs, { visible: true, saving: false, row, resolution: row.canRegisterLoss ? 'LOSS' : 'EXPLAINED', note: '', password: '' })
}
async function resolveReceipt() {
  if (rs.saving) return
  if (!rs.note.trim() || !rs.password) return ElMessage.warning('请填写核实情况和签批密码')
  rs.saving = true
  try {
    refreshed(await http.post(`/oem-materials/receipts/${rs.row.moId}/${rs.row.id}/resolve`, { resolution: rs.resolution, note: rs.note, password: rs.password }))
    ElMessage.success('签收差异已处理')
    rs.visible = false
  } finally {
    rs.saving = false
  }
}

const cv = reactive({ visible: false, saving: false, row: null, lines: [], judging: false, note: '', password: '' })
function openCount(row) {
  Object.assign(cv, {
    visible: true, saving: false, row, judging: canJudge.value && row.status === 'PENDING', note: '', password: '',
    // 有差异的排前面
    lines: row.lines.map((l) => ({ ...l, resolution: 'ADJUST', answer: '' })).sort((a, b) => !!Number(b.diff) - !!Number(a.diff))
  })
}
async function resolveCount() {
  if (cv.saving) return
  const diffs = cv.lines.filter((l) => Number(l.diff))
  const silent = diffs.find((l) => l.resolution === 'EXPLAINED' && !l.answer.trim())
  if (silent) return ElMessage.warning(`请写明 ${silent.itemName} ${silent.batchNo} 的核实说明`)
  if (!cv.note.trim() || !cv.password) return ElMessage.warning('请填写差异原因和签批密码')
  cv.saving = true
  try {
    refreshed(await http.post(`/oem-materials/counts/${cv.row.id}/resolve`, {
      lines: diffs.map((l) => ({ lineId: l.id, resolution: l.resolution, note: l.resolution === 'EXPLAINED' ? l.answer : null })), note: cv.note, password: cv.password
    }))
    ElMessage.success('对账差异已处理')
    cv.visible = false
  } finally {
    cv.saving = false
  }
}

const ds = reactive({ visible: false, saving: false, kind: 'returns', site: null, lines: [], toWarehouseId: null, handledOn: '', reason: '', methodNote: '', witness: '', password: '' })
async function openDispose(site, kind) {
  await rd.ready()
  const own = rd.ownWarehouses.value
  Object.assign(ds, {
    visible: true, saving: false, kind, site, lines: rowsOf(site).filter((r) => Number(r.free) > 0).map((r) => ({ ...r, move: undefined })),
    toWarehouseId: own.length === 1 ? own[0].id : null, handledOn: today(), reason: '', methodNote: '', witness: '', password: ''
  })
}
async function dispose() {
  if (ds.saving) return
  const back = ds.kind === 'returns'
  const lines = ds.lines.filter((l) => l.move > 0).map((l) => ({ batchId: l.batchId, qty: l.move }))
  if (!lines.length) return ElMessage.warning(`请至少填写一批的${back ? '退回' : '销毁'}数量`)
  if (!ds.handledOn || !ds.reason.trim()) return ElMessage.warning('请填写日期和原因')
  if (back && !ds.toWarehouseId) return ElMessage.warning('请选择退回到哪个自有仓')
  if (!back && (!ds.methodNote.trim() || !ds.witness.trim() || !ds.password)) return ElMessage.warning('请填写销毁方式、见证人和签批密码')
  ds.saving = true
  try {
    const { handledOn, reason, toWarehouseId, methodNote, witness, password } = ds
    const body = { warehouseId: ds.site.warehouseId, handledOn, reason, lines }
    refreshed(await http.post(`/oem-materials/${ds.kind}`, back ? { ...body, toWarehouseId } : { ...body, methodNote, witness, password }))
    ds.visible = false
    view.value = 'disposals'
    ElMessage.success(back ? '余料已退回自有仓' : '销毁已登记，请上传销毁证明')
    if (!back) Object.assign(dv, { visible: true, row: data.value.disposals[0] })
  } finally {
    ds.saving = false
  }
}

const dv = reactive({ visible: false, row: null })
function closeDisposal() {
  dv.visible = false
  // 刚传了证明的，列表上的“还没上传”要更新
  if (dv.row.proofMissing) load()
}
</script>

<style scoped>
.stack { display: grid; gap: 14px; grid-template-columns: minmax(0, 1fr); }
.intro { margin: 12px 16px; line-height: 1.7; }
.head { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
.search { margin-top: 10px; max-width: 360px; }
.acts { display: flex; flex-wrap: wrap; }
.acts .el-button { margin-left: 0; }
.bad { color: var(--el-color-danger); }
.todo { font-size: 14px; display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; padding: 10px 0; border-bottom: 1px solid var(--lg-hairline); }
.todo:last-child { border-bottom: 0; }
.todo > div { flex: 1 1 260px; min-width: 0; }
.cline { padding: 8px 0; border-bottom: 1px solid var(--lg-hairline); }
.judge { margin-top: 12px; }
.dline { display: grid; grid-template-columns: minmax(0, 1fr) 140px; gap: 8px; align-items: center; margin-bottom: 10px; }
.dline :deep(.el-input-number) { width: 100%; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 200px; }
</style>
