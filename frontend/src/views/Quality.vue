<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>质量放行</h2>
        <p>物料须检验放行后才能发料；成品在受托厂出厂放行之后，还须由品牌方质量安全负责人审核签批才可上市销售。每次签批都要再次输入本人密码，并记录签批人、时间和理由。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'ncr'" report="ncr-disposition" label="导出不合格品处置台账" />
        <ExportButton v-else-if="tab === 'corrections'" report="batch-corrections" label="导出批次更正" />
        <ExportButton v-else report="release-decisions" label="导出签批台账" />
        <el-button :loading="loading" @click="tab === 'corrections' ? corrections?.load() : load()">刷新</el-button>
      </div>
    </div>

    <div v-if="summary" class="kpi-grid">
      <div class="kpi-card" :class="{ warn: summary.quarantineCount + summary.pendingReleaseCount > 0 }">
        <div class="muted small">物料待检 / 成品待放行</div>
        <div class="kpi-val mono">{{ summary.quarantineCount }} <span class="muted small">/ {{ summary.pendingReleaseCount }}</span></div>
      </div>
      <div class="kpi-card" :class="{ warn: summary.frozenCount > 0 }">
        <div class="muted small">当前冻结批次</div>
        <div class="kpi-val mono">{{ summary.frozenCount }}</div>
      </div>
      <div class="kpi-card">
        <div class="muted small">近 30 天来料检验合格率</div>
        <div class="kpi-val mono">{{ summary.material30dPassRatePct != null ? `${summary.material30dPassRatePct}%` : '—' }} <span class="muted small">（拒收 {{ summary.material30dRejected }}）</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">近 30 天成品上市放行率</div>
        <div class="kpi-val mono">{{ summary.market30dPassRatePct != null ? `${summary.market30dPassRatePct}%` : '—' }} <span class="muted small">（不予 {{ summary.market30dRejected }}）</span></div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane label="检验与放行队列" name="queue" />
      <el-tab-pane label="OOS 超标调查" name="oos" />
      <el-tab-pane :label="`不合格品处置闭环（${pendingNcrCount}）`" name="ncr" />
      <el-tab-pane label="批次更正" name="corrections" />
    </el-tabs>

    <OosPanel v-if="tab === 'oos'" />
    <BatchCorrections v-else-if="tab === 'corrections'" ref="corrections" @changed="load" />
    <el-card v-else-if="tab === 'ncr'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="ncrKeyword" placeholder="搜索批号、物料、往来单位、原因" clearable />
          <el-select v-model="ncrState" placeholder="全部闭环状态" clearable>
            <el-option value="PENDING" label="待处置" />
            <el-option value="IN_PROGRESS" label="处置中 / 待关偏差" />
            <el-option value="CLOSED" label="已清零闭环" />
          </el-select>
        </div>
      </template>
      <el-table :data="filteredNcr" v-loading="loading" size="small" empty-text="当前没有不合格或冻结批次">
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column label="物料 / 成品" min-width="160">
          <template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }} · {{ row.partnerName || '—' }}</div></template>
        </el-table-column>
        <el-table-column label="批次状态" width="95">
          <template #default="{ row }"><el-tag size="small" :type="row.batchStatus === 'REJECTED' ? 'danger' : 'warning'" disable-transitions>{{ row.batchStatusLabel }}</el-tag></template>
        </el-table-column>
        <el-table-column label="在库待处置" width="115" align="right">
          <template #default="{ row }"><span class="mono" :style="{ color: Number(row.onHand) > 0 ? 'var(--el-color-danger)' : '' }">{{ fmtQty(row.onHand) }} {{ row.unit }}</span></template>
        </el-table-column>
        <el-table-column label="关联退供 / 返工 / 偏差" min-width="180">
          <template #default="{ row }">
            <div v-if="row.supplierReturnNos?.length" class="small">退供：<span class="mono">{{ row.supplierReturnNos.join('、') }}</span>（{{ fmtQty(row.returnedQty) }}）</div>
            <div v-if="row.reworkNos?.length" class="small">返工：<span class="mono">{{ row.reworkNos.join('、') }}</span></div>
            <div v-if="row.deviationNos?.length" class="small">偏差：<span class="mono">{{ row.deviationNos.join('、') }}</span><span v-if="row.openDeviationCount > 0" style="color:var(--el-color-danger)">（未关 {{ row.openDeviationCount }}）</span></div>
            <span v-if="!row.supplierReturnNos?.length && !row.reworkNos?.length && !row.deviationNos?.length" class="muted small">尚未发起退供、返工或偏差</span>
          </template>
        </el-table-column>
        <el-table-column label="闭环状态" width="105">
          <template #default="{ row }"><el-tag size="small" :type="row.closureState === 'CLOSED' ? 'success' : row.closureState === 'PENDING' ? 'danger' : 'warning'" disable-transitions>{{ row.closureStateLabel }}</el-tag></template>
        </el-table-column>
        <el-table-column label="建议处置 / 原因" min-width="180">
          <template #default="{ row }"><div>{{ row.recommendedAction }}</div><div v-if="row.reason" class="muted small">{{ row.reason }}</div></template>
        </el-table-column>
        <el-table-column label="" width="190" fixed="right">
          <template #default="{ row }">
            <div class="toolbar">
              <router-link v-if="row.sourceType === 'PO' && Number(row.onHand) > 0" to="/supplier-returns" class="small">发起退供</router-link>
              <template v-if="row.outsourced && row.batchStatus === 'REJECTED' && Number(row.onHand) > 0">
                <el-button v-if="canRework && row.itemType !== 'SF'" size="small" @click="rework.open(row.batchId)">下返工单</el-button>
                <router-link to="/supplier-returns" class="small">退回受托厂</router-link>
              </template>
              <router-link v-if="row.closureState !== 'CLOSED'" to="/qms" class="small">偏差管理</router-link>
              <router-link v-if="Number(row.onHand) > 0" to="/inventory-ops" class="small">报废清零</router-link>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <template v-else>
    <el-card shadow="never" body-style="padding:0">
      <template #header><b>物料和半成品待检</b> <span class="muted small">{{ q.quarantine.length }} 个批次</span></template>
      <el-table :data="q.quarantine" empty-text="没有待检的物料和半成品">
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column prop="itemName" label="物料" min-width="130" />
        <el-table-column label="供应商或生产方 / 批号" min-width="190"><template #default="{ row }">{{ row.partnerName }} <span class="mono muted small">{{ row.extBatchNo }}</span></template></el-table-column>
        <el-table-column label="生产企业" min-width="170">
          <template #default="{ row }">
            <template v-if="sources[row.id]">
              {{ row.makerName || '—' }}
              <el-button v-if="canMaker" text size="small" type="primary" :aria-label="`${row.makerName ? '更正' : '登记'} ${row.batchNo} 的生产企业`" @click="openMaker(row)">{{ row.makerName ? '更正' : '登记' }}</el-button>
              <div v-if="sources[row.id].text" class="small" :class="sources[row.id].blocked ? 'late' : 'warn-text'">{{ sources[row.id].stateLabel }}</div>
            </template>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="数量" width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qtyIn) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column label="生产 → 有效期" width="200"><template #default="{ row }"><span class="mono small">{{ fmtDate(row.mfgDate) }} → {{ fmtDate(row.expDate) }}</span></template></el-table-column>
        <el-table-column label="" width="110" fixed="right">
          <template #default="{ row }"><el-button size="small" type="primary" :disabled="!canQc" @click="openQc(row)">检验放行</el-button></template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card v-if="q.outdated.length" shadow="never" body-style="padding:0">
      <template #header><b>过期未用完的物料和半成品</b> <span class="muted small">{{ q.outdated.length }} 个批次，不能再发料，按不合格品处理</span></template>
      <el-table :data="q.outdated">
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column prop="itemName" label="物料 / 半成品" min-width="150" />
        <el-table-column label="当前库存" width="130" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.onHand) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column label="期限到" width="120"><template #default="{ row }"><span class="mono late">{{ fmtDate(row.expDate) }}</span></template></el-table-column>
        <el-table-column label="" width="110" fixed="right">
          <template #default="{ row }"><el-button size="small" :disabled="!canQc" @click="openQc(row, true)">判不合格</el-button></template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" body-style="padding:0">
      <template #header>
        <b>成品待上市放行</b> <span class="muted small">{{ q.pendingRelease.length }} 个批次</span>
        <span v-if="!canRelease" class="muted small">　只有质量安全负责人可以签批上市放行</span>
      </template>
      <el-table :data="q.pendingRelease" empty-text="没有待放行的成品批次">
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column prop="itemName" label="成品" min-width="150" />
        <el-table-column prop="partnerName" label="生产方" min-width="130" />
        <el-table-column label="数量" width="100" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qtyIn) }}</span></template></el-table-column>
        <el-table-column label="受托厂放行" width="130">
          <template #default="{ row }">
            <el-tag v-if="row.oemReleased" type="success" size="small" disable-transitions>已出厂放行</el-tag>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="生产 → 有效期" width="200"><template #default="{ row }"><span class="mono small">{{ fmtDate(row.mfgDate) }} → {{ fmtDate(row.expDate) }}</span></template></el-table-column>
        <el-table-column label="" width="130" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canRelease" size="small" type="primary" @click="openRelease(row)">上市放行审核</el-button>
            <el-button v-else size="small" :disabled="!canQc" @click="openInspect(row)">检验记录</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card v-if="q.frozen.length" shadow="never" body-style="padding:0">
      <template #header><b>已冻结批次</b></template>
      <el-table :data="q.frozen">
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column prop="itemName" label="物料 / 成品" min-width="150" />
        <el-table-column label="当前库存" width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.onHand) }}</span></template></el-table-column>
        <el-table-column prop="freezeReason" label="冻结原因" min-width="200" />
        <el-table-column label="" width="90" fixed="right">
          <template #default="{ row }"><el-button size="small" :disabled="!canRelease" @click="openUnfreeze(row)">解冻</el-button>
            <el-button v-if="row.itemType !== 'FG' && canQc" size="small" text type="danger" @click="openQc(row, true)">判不合格</el-button>
            <el-button v-if="row.itemType === 'FG' && canRelease" size="small" text type="danger" @click="openReject(row)">判不合格</el-button></template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" body-style="padding:0">
      <template #header><b>近期签批记录</b></template>
      <el-table :data="q.recent" empty-text="还没有签批记录">
        <el-table-column label="批号" width="150"><template #default="{ row }"><BatchNo :no="row.batchNo" /></template></el-table-column>
        <el-table-column prop="itemName" label="物料 / 成品" min-width="140" />
        <el-table-column prop="stageLabel" label="环节" width="120" />
        <el-table-column label="结论" width="90">
          <template #default="{ row }"><el-tag size="small" :type="row.decision === 'RELEASED' ? 'success' : 'danger'" disable-transitions>{{ row.decisionLabel }}</el-tag></template>
        </el-table-column>
        <el-table-column label="报告" width="150"><template #default="{ row }"><span class="mono small">{{ row.reportNo || '—' }}</span></template></el-table-column>
        <el-table-column prop="signedByName" label="签批人" width="150" />
        <el-table-column label="时间" width="140"><template #default="{ row }"><span class="mono small">{{ fmtTime(row.signedAt) }}</span></template></el-table-column>
        <el-table-column label="说明" min-width="200"><template #default="{ row }">{{ row.note }}<div v-if="row.factoryNote" class="muted small">放行时生产方：{{ row.factoryNote }}</div></template></el-table-column>
        <el-table-column label="" width="96" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.stage === 'MARKET_RELEASE' && row.decision === 'RELEASED' && row.batchId" size="small" link type="primary" @click="$router.push({ path: '/coa-print', query: { batchId: row.batchId } })">打印 COA</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    </template>

    <!-- 物料检验 -->
    <el-dialog v-model="qc.visible" :title="`${qc.frozen ? (qc.batch?.status === 'FROZEN' ? '冻结物料判不合格' : '过期批次判不合格') : qc.batch?.itemType === 'SF' ? '半成品检验放行' : '物料检验放行'}：${qc.batch?.batchNo || ''}`" width="520px">
      <el-descriptions v-if="qc.batch" :column="1" size="small" border>
        <el-descriptions-item :label="qc.batch.itemType === 'SF' ? '半成品' : '物料'">{{ qc.batch.itemName }}（{{ qc.batch.itemCode }}）</el-descriptions-item>
        <el-descriptions-item :label="qc.batch.itemType === 'SF' ? '配制方' : '供应商'">{{ qc.batch.partnerName }} · {{ qc.batch.itemType === 'SF' ? '配制批号' : '来料批号' }} {{ qc.batch.extBatchNo || '—' }}</el-descriptions-item>
        <el-descriptions-item v-if="qc.batch.itemType === 'SF'" label="使用期限">{{ fmtDate(qc.batch.mfgDate) }} 配制，最晚 {{ fmtDate(qc.batch.expDate) }} 灌装</el-descriptions-item>
        <el-descriptions-item v-if="qcSource" label="生产企业">{{ qcSource.makerName || '没有登记' }}
          <el-button v-if="canMaker" text size="small" type="primary" @click="openMaker(qc.batch)">{{ qcSource.makerName ? '更正生产企业' : '登记生产企业' }}</el-button></el-descriptions-item>
        <el-descriptions-item label="数量">{{ fmtQty(qc.batch.qtyIn) }} {{ qc.batch.unit }}</el-descriptions-item>
        <el-descriptions-item v-if="qc.receipt" label="来料验收">{{ qc.receipt.statusLabel }}{{ qc.receipt.check?.issueNote ? `：${qc.receipt.check.issueNote}` : '' }}
          <el-button text size="small" type="primary" @click="receiptDialog.open(qc.batch.id)">{{ qc.receipt.check || !qc.receipt.editable ? '查看验收记录' : '登记来料验收' }}</el-button></el-descriptions-item>
        <el-descriptions-item v-if="qc.sample?.listed" label="关键原料留样">{{ qc.sample.sample ? `${qc.sample.sample.sampleNo}，${fmtQty(qc.sample.sample.qty)} ${qc.sample.unit}，存于 ${qc.sample.sample.location}` : '还没有留样' }}
          <el-button v-if="qc.sample.canTake && canQc" text size="small" type="primary" @click="sampleDialog.open(qc.batch.id)">登记留样</el-button></el-descriptions-item>
      </el-descriptions>
      <InspectionPanel v-if="qc.batch" :batch-id="qc.batch.id" :batch-no="qc.batch.batchNo" :can-record="canQc" :can-void="canRelease" @loaded="onQcPanel" @saved="qc.attKey++" />
      <el-alert v-if="qc.artwork && qc.artwork.stale" type="error" :closable="false" show-icon style="margin-top:12px"
                :title="`设计稿 ${qc.artwork.artworkNo} 对应的成品配方已变，要先重新评审设计稿，这批包材不能放行（可以拒收）`" />
      <div v-else-if="qc.artwork" class="artwork-check">
        <el-checkbox id="qc-artwork" v-model="qc.artworkConfirmed">印刷内容与已批准的设计稿 {{ qc.artwork.artworkNo }} 第 {{ qc.artwork.versionNo }} 版一致</el-checkbox>
        <router-link to="/artworks" class="small">查看设计稿</router-link>
        <div v-if="qc.proofRequired" class="small proof-line">
          <template v-if="qc.proof">签样 <span class="mono">{{ qc.proof.proofNo }}</span>：{{ qc.proof.supplierName }} 第 {{ qc.proof.roundNo }} 次打样，{{ qc.proof.signedBy }} 签样。请对照签样核对颜色和印刷质量。</template>
          <span v-else class="late">{{ qc.supplierName }} 还没有这一版设计稿的签样，先在“标签设计稿”里登记打样并签样，才能放行（可以拒收）。</span>
        </div>
      </div>
      <AttachmentList v-if="qc.batch" :key="qc.attKey" style="margin-top:12px" owner-type="BATCH" :owner-id="qc.batch.id" :can-upload="auth.canAttach()"
                      :title="qc.batch.itemType === 'SF' ? '检验报告' : '供应商 COA / 检验报告'" empty-text="还没有上传 COA 或检验报告" />
      <el-form label-position="top" style="margin-top:12px" @submit.prevent>
        <el-alert v-if="qc.batch?.itemType !== 'FG' && supplierNote && qc.decision === 'RELEASED'" type="warning" :closable="false" show-icon :title="supplierNote" style="margin-bottom:12px" />
        <el-alert v-if="qcSource?.text && qc.decision === 'RELEASED'" :type="qcSource.blocked ? 'error' : 'warning'" :closable="false" show-icon :title="qcSource.text + (qcSource.blocked ? '，不能放行（可以拒收）' : '，请核对后再放行')" style="margin-bottom:12px" />
        <el-alert v-if="qc.receipt?.status === 'MISSING' && qc.decision === 'RELEASED'" type="warning" :closable="false" show-icon title="这批还没有来料验收记录，请先补登再放行" style="margin-bottom:12px" />
        <el-alert v-if="qc.sample?.state === 'MISSING' && qc.decision === 'RELEASED'" :type="qc.sample.required ? 'error' : 'warning'" :closable="false" show-icon :title="qc.sample.required ? '这种原料是关键原料，还没有留样，不能放行（可以拒收）' : '这种原料是关键原料，还没有留样，请先登记留样再放行'" style="margin-bottom:12px" />
        <el-form-item label="结论">
          <el-radio-group id="qc-decision" v-model="qc.decision">
            <el-radio v-if="!qc.frozen" value="RELEASED">合格，放行</el-radio>
            <el-radio value="REJECTED">不合格，{{ qc.frozen ? '不再使用' : '拒收' }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="qc.receipt?.status === 'ISSUE' && qc.decision === 'RELEASED'" label="来料验收不符的处理说明">
          <el-input id="qc-receipt-note" v-model="qc.receiptNote" type="textarea" :rows="2" maxlength="300" placeholder="如：供应商补发了更正后的检验报告；受潮的 2 箱已挑出退回" />
        </el-form-item>
        <el-form-item label="检验报告编号"><el-input id="qc-report" v-model="qc.reportNo" placeholder="内部检验或供应商 COA 编号" /></el-form-item>
        <el-form-item label="签批说明"><el-input id="qc-note" v-model="qc.note" type="textarea" :rows="2" placeholder="例如：外观、气味、含量检测符合内控标准" /></el-form-item>
        <el-form-item label="签批密码（本人登录密码）"><el-input id="qc-password" v-model="qc.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="qc.visible = false">取消</el-button>
        <el-button type="primary" :loading="qc.saving" :disabled="!qc.panel || qc.artwork === undefined || qc.receipt === undefined || qc.sample === undefined || (qc.decision === 'RELEASED' && (!!qc.panel.blocker || artworkBlocks || qcSource?.blocked || (qc.sample?.required && qc.sample.state === 'MISSING')))" @click="submitQc">签批</el-button>
      </template>
    </el-dialog>

    <RawSampleDialog ref="sampleDialog" @saved="loadSample(qc.batch)" />
    <ReceiptCheckDialog ref="receiptDialog" @saved="loadReceipt(qc.batch)" />

    <!-- 登记物料的生产企业 -->
    <el-dialog v-model="mk.visible" :title="`登记生产企业：${mk.batch?.batchNo || ''}`" width="460px">
      <p class="muted small" style="margin-top:0">{{ mk.batch?.itemName }}，{{ mk.batch?.partnerName }} 供货。按包装标签上的生产企业填写，放行后不能再改。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="生产企业"><el-input id="mk-maker" v-model="mk.makerName" maxlength="100" list="mk-makers" @keydown.enter.prevent="submitMaker" /></el-form-item>
      </el-form>
      <datalist id="mk-makers"><option v-for="m in mk.makers" :key="m" :value="m" /></datalist>
      <p v-if="mk.makers.length" class="muted small">名录内的是 {{ mk.makers.join('、') }}</p>
      <template #footer>
        <el-button @click="mk.visible = false">取消</el-button>
        <el-button type="primary" :loading="mk.saving" @click="submitMaker">保存生产企业</el-button>
      </template>
    </el-dialog>

    <!-- 冻结的成品直接判不合格，不用先解冻 -->
    <el-dialog v-model="rej.visible" :title="`冻结成品判不合格：${rej.batch?.batchNo || ''}`" width="480px">
      <p v-if="rej.batch" style="margin:0 0 8px">{{ rej.batch.itemName }} · 当前库存 {{ fmtQty(rej.batch.onHand) }}<span class="muted small">　冻结原因：{{ rej.batch.freezeReason }}</span></p>
      <p class="muted small">签批后这批不能再解冻和出库，在库的到“库存作业”报废。已经发出去的要召回。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="检验或调查报告编号（选填）"><el-input id="rej-report" v-model="rej.reportNo" maxlength="60" /></el-form-item>
        <el-form-item label="判定依据"><el-input id="rej-note" v-model="rej.note" type="textarea" :rows="2" maxlength="500" placeholder="如：复检菌落总数超标，调查确认是产品质量问题" /></el-form-item>
        <el-form-item label="签批密码（本人登录密码）"><el-input id="rej-password" v-model="rej.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rej.visible = false">取消</el-button>
        <el-button type="danger" :loading="rej.saving" @click="submitReject">签批判不合格</el-button>
      </template>
    </el-dialog>

    <!-- 上市放行 -->
    <el-dialog v-model="rel.visible" :title="`成品上市放行：${rel.batch?.batchNo || ''}`" width="640px">
      <el-descriptions v-if="rel.batch" :column="1" size="small" border>
        <el-descriptions-item label="成品">{{ rel.batch.itemName }}</el-descriptions-item>
        <el-descriptions-item label="生产方">{{ rel.batch.partnerName }} · 生产单 {{ rel.batch.sourceNo }}</el-descriptions-item>
        <el-descriptions-item label="数量 / 效期">{{ fmtQty(rel.batch.qtyIn) }} · {{ fmtDate(rel.batch.mfgDate) }} 至 {{ fmtDate(rel.batch.expDate) }}</el-descriptions-item>
        <el-descriptions-item label="批次追溯"><BatchNo :no="rel.batch.batchNo" /> <span class="muted small">点击查看所用物料批次</span></el-descriptions-item>
      </el-descriptions>
      <el-alert v-if="rel.factoryProblems.length" type="warning" :closable="false" show-icon style="margin-top:12px"
                :title="`${rel.batch?.partnerName} ${rel.factoryProblems.join('；')}`" description="不影响签批，请判断这批能不能放行；签批时系统会把这条记在放行记录里。" />
      <OemQsoReview :review="rel.batch?.qsoReview" :batch-id="rel.batch?.id" :can-edit="canQc" @changed="refreshReview(rel)" />
      <LabelMakerCheck v-if="rel.batch" :key="`rel-${rel.batch.id}`" :batch-id="rel.batch.id" @loaded="(c) => { rel.label = c }" />
      <el-alert v-if="rel.record && !rel.record.hasRecord" type="warning" :closable="false" show-icon style="margin-top:12px" title="这批是自有工厂做的，系统里没有批生产记录" description="准予放行的，要在下面写明纸质批记录放在哪里、谁审核过。" />
      <p v-else-if="rel.record" class="small" style="margin:12px 0 0">批生产记录：{{ rel.record.steps }} 道工序{{ rel.record.outOfLimit ? `，${rel.record.outOfLimit} 道过程检验超限` : '，过程检验都在限度内' }}；计划 {{ fmtQty(rel.record.plannedQty) }}，实际 {{ fmtQty(rel.record.actualQty) }}<template v-if="rel.record.balanceNote">；物料平衡说明：{{ rel.record.balanceNote }}</template>。<router-link :to="`/batch-record?mo=${rel.record.moId}`" target="_blank">打开批生产记录</router-link></p>
      <InspectionPanel v-if="rel.batch" :batch-id="rel.batch.id" :batch-no="rel.batch.batchNo" :can-record="canQc" :can-void="canRelease" @loaded="onRelPanel" />
      <ReleaseReports v-if="rel.batch && rel.decision === 'RELEASED'" :key="`rf-${rel.batch.id}`" v-model="rel.reportFileIds" :batch-id="rel.batch.id" :can-upload="canQc"
                      @loaded="(x) => { rel.reportRequired = x.required }" />
      <el-form label-position="top" style="margin-top:12px" @submit.prevent>
        <el-form-item label="放行检查">
          <div class="checks">
            <el-checkbox v-if="rel.batch?.oemReleased" id="rel-c1" v-model="rel.oemReleaseReviewed">受托厂出厂放行记录已审核</el-checkbox>
            <el-checkbox id="rel-c2" v-model="rel.inspectionPassed">出厂检验合格，报告已审核</el-checkbox>
            <el-checkbox id="rel-c3" v-model="rel.recordsComplete">批生产记录完整，物料平衡在限度内</el-checkbox>
            <el-checkbox id="rel-c4" v-model="rel.consistentWithFiling">配方、工艺、标签与注册备案资料一致</el-checkbox>
          </div>
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="出厂检验报告编号"><el-input id="rel-report" v-model="rel.reportNo" /></el-form-item>
          <el-form-item label="留样数量"><el-input-number id="rel-rq" v-model="rel.retainQty" :min="0" :precision="0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item v-if="rel.decision === 'RELEASED'" label="留样从哪个仓扣" required>
            <el-select id="rel-wh" v-model="rel.retainWarehouseId" style="width:100%"
                       :placeholder="rel.warehouses.length ? '请选择留样扣减仓库' : '暂无可扣库存'">
              <el-option v-for="w in rel.warehouses" :key="w.id" :value="w.id" :label="`${w.name}（库存 ${fmtQty(w.qty)}）`" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="rel.sites.length" label="留样地点">
            <el-select id="rel-site" v-model="rel.retainSiteId" style="width:100%">
              <el-option v-for="x in rel.sites" :key="x.id" :value="x.id" :label="`${x.name}（${x.kindLabel}）`" />
            </el-select>
          </el-form-item>
          <el-form-item :label="rel.sites.length ? '存放位置' : '留样地点'"><el-input id="rel-rl" v-model="rel.retainLocation" :placeholder="rel.sites.length ? '如：B-01 柜第 3 层' : '如：品质部留样室 A-03'" /></el-form-item>
        </div>
        <p v-if="relSite?.kind === 'OTHER_PREMISES' && !relSite.reportDate" class="warn-text small" style="margin-top:-6px">
          {{ relSite.name }}不是住所或主要经营场所，要在首次留样之日起 20 个工作日内向所在地药品监督管理部门报告{{ relSite.deadline ? `（截止 ${relSite.deadline}）` : '' }}。
        </p>
        <p class="muted small" style="margin-top:-6px">留样数量至少为出厂检验需求量的 2 倍，保存至产品有效期届满后 6 个月。</p>
        <el-form-item label="结论">
          <el-radio-group id="rel-decision" v-model="rel.decision">
            <el-radio value="RELEASED">准予上市放行</el-radio>
            <el-radio value="REJECTED">不予放行</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="rel.decision === 'RELEASED' && rel.label && rel.label.status !== 'OK' && !rel.label.blocking" label="标签人工核对说明">
          <el-input id="rel-label-note" v-model="rel.labelNote" maxlength="300" placeholder="如：已对照成品实物，彩盒上标注的是这家受托厂" />
        </el-form-item>
        <el-form-item v-if="rel.decision === 'RELEASED' && rel.record && !rel.record.hasRecord" label="纸质批生产记录在哪里、谁审核的">
          <el-input id="rel-record-note" v-model="rel.batchRecordNote" maxlength="300" placeholder="如：品质部 3 号文件柜 2026-012 号，李工 12 月 20 日审核" />
        </el-form-item>
        <el-form-item label="签批说明"><el-input id="rel-note" v-model="rel.note" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="签批密码（本人登录密码）"><el-input id="rel-password" v-model="rel.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rel.visible = false">取消</el-button>
        <el-button type="primary" :loading="rel.saving" :disabled="!rel.panel || rel.label === undefined || (rel.decision === 'RELEASED' && (!!rel.label?.blocking || !!rel.panel.blocker || !rel.retainWarehouseId))" @click="submitRelease">签批</el-button>
      </template>
    </el-dialog>

    <!-- 成品检验（质检员录结果，上市放行由 QSO 签） -->
    <el-dialog v-model="ins.visible" :title="`检验记录：${ins.batch?.batchNo || ''}`" width="560px">
      <p v-if="ins.batch" style="margin:0">{{ ins.batch.itemName }} · {{ fmtQty(ins.batch.qtyIn) }}</p>
      <OemQsoReview :review="ins.batch?.qsoReview" :batch-id="ins.batch?.id" :can-edit="canQc" @changed="refreshReview(ins)" />
      <LabelMakerCheck v-if="ins.batch" :key="`ins-${ins.batch.id}`" :batch-id="ins.batch.id" />
      <InspectionPanel v-if="ins.batch" :batch-id="ins.batch.id" :batch-no="ins.batch.batchNo" :can-record="canQc" :can-void="canRelease" />
      <template #footer><el-button @click="ins.visible = false">关闭</el-button></template>
    </el-dialog>

    <ReworkDialog ref="rework" @created="load" />

    <!-- 解冻 -->
    <el-dialog v-model="unf.visible" :title="`解冻：${unf.batch?.batchNo || ''}`" width="460px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="解冻原因"><el-input id="unf-reason" v-model="unf.reason" type="textarea" :rows="2" placeholder="例如：调查结论为非产品质量问题" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="unf-password" v-model="unf.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="unf.visible = false">取消</el-button>
        <el-button type="primary" :loading="unf.saving" @click="submitUnfreeze">解冻</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import OemQsoReview from '../components/OemQsoReview.vue'
import BatchCorrections from '../components/BatchCorrections.vue'
import OosPanel from '../components/OosPanel.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import http from '../api'
import BatchNo from '../components/BatchNo.vue'
import AttachmentList from '../components/AttachmentList.vue'
import ExportButton from '../components/ExportButton.vue'
import LabelMakerCheck from '../components/LabelMakerCheck.vue'
import ReleaseReports from '../components/ReleaseReports.vue'
import ReworkDialog from '../components/ReworkDialog.vue'
import RawSampleDialog from '../components/RawSampleDialog.vue'
import ReceiptCheckDialog from '../components/ReceiptCheckDialog.vue'
import InspectionPanel from '../components/InspectionPanel.vue'
import { useAuth } from '../stores/auth'
import { fmtDate, fmtQty, fmtTime } from '../utils/format'
import { latestOnly } from '../utils/latest'

const auth = useAuth()
const route = useRoute()
const corrections = ref()
const rework = ref()
const canRework = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'QA'))
const tab = ref('queue')
watch(() => route.query.tab, value => {
  tab.value = ['ncr', 'corrections', 'oos'].includes(value) ? value : 'queue'
}, { immediate: true })
const loading = ref(false)
const q = reactive({ quarantine: [], pendingRelease: [], frozen: [], outdated: [], recent: [] })
const ncr = ref([])
const ncrKeyword = ref('')
const ncrState = ref('')
const summary = ref(null)
const pendingNcrCount = computed(() => ncr.value.filter((r) => r.closureState !== 'CLOSED').length)
const filteredNcr = computed(() => {
  const kw = ncrKeyword.value.trim().toLowerCase()
  return ncr.value.filter((r) => {
    if (ncrState.value && r.closureState !== ncrState.value) return false
    if (!kw) return true
    return [r.batchNo, r.itemCode, r.itemName, r.partnerName, r.reason].filter(Boolean).join(' ').toLowerCase().includes(kw)
  })
})
const canQc = computed(() => auth.hasAny('QA', 'QSO'))
const canRelease = computed(() => auth.hasAny('QSO'))

const receiptDialog = ref(null)
const sampleDialog = ref(null)
const qc = reactive({ visible: false, saving: false, attKey: 0, receipt: undefined, receiptNote: '', sample: undefined, batch: null, frozen: false, panel: null, decision: 'RELEASED', reportNo: '', note: '', password: '', artwork: undefined, artworkConfirmed: false, proof: null, proofRequired: false, supplierName: '' })
// 下单以后供应商可能被移出名录或资质过期，放行前提醒
const partners = ref([])
const supplierNote = computed(() => {
  const p = partners.value.find((x) => x.id === qc.batch?.partnerId)
  if (!p || p.usable || p.kind !== 'SUPPLIER') return ''
  return p.qualified ? `${p.name} 的资质已过期，请核对后再放行` : `${p.name} 已不在合格供应商名录内，请核对后再放行`
})
// 待检批次的来源和合格物料供应商名录的核对结果，按批次 id
const sources = ref({})
const qcSource = computed(() => sources.value[qc.batch?.id])
const canMaker = computed(() => auth.hasAny('WAREHOUSE', 'QA', 'QSO'))
const mk = reactive({ visible: false, saving: false, batch: null, makerName: '', makers: [] })
function openMaker(batch) {
  const s = sources.value[batch.id]
  Object.assign(mk, { visible: true, saving: false, batch, makerName: s.makerName || '', makers: s.makers })
}
async function submitMaker() {
  if (mk.saving) return
  if (!mk.makerName.trim()) return ElMessage.warning('请填写生产企业名称')
  mk.saving = true
  try {
    const v = await http.post(`/approved-materials/batches/${mk.batch.id}/maker`, { makerName: mk.makerName })
    sources.value = { ...sources.value, [v.batchId]: v }
    const row = q.quarantine.find((b) => b.id === v.batchId)
    if (row) row.makerName = v.makerName
    ElMessage.success(v.text ? `已登记。${v.text}` : '已登记，来源在合格名录内')
    mk.visible = false
  } finally {
    mk.saving = false
  }
}
// 包材有已批准的设计稿时要确认印刷内容，供应商收货的还要有这家供应商的签样；设计稿读完之前不能签批
const artworkBlocks = computed(() => !!qc.artwork && (qc.artwork.stale || !qc.artworkConfirmed || (qc.proofRequired && !qc.proof)))
const artworkReq = latestOnly()
async function loadArtwork(batch) {
  const current = artworkReq()
  if (batch.itemType !== 'PK') {
    qc.artwork = null
    return
  }
  const c = await http.get(`/artworks/release-check/${batch.id}`)
  if (!current()) return
  Object.assign(qc, { proof: c?.proof || null, proofRequired: !!c?.proofRequired, supplierName: c?.supplierName || '' })
  qc.artwork = c?.artwork || null
}
// 采购来的批次核对来料验收记录；读完之前不能签批。读不到时由后端判断
const receiptReq = latestOnly()
async function loadReceipt(batch) {
  const current = receiptReq()
  if (batch.sourceType !== 'PO' || qc.frozen) {
    qc.receipt = null
    return
  }
  const r = await http.get(`/receipt-checks/batches/${batch.id}`, { silent: true }).catch(() => null)
  if (current()) qc.receipt = r?.row || null
}
// 关键原料要留样；同样读完之前不能签批，读不到时由后端判断
const sampleReq = latestOnly()
async function loadSample(batch) {
  const current = sampleReq()
  if (batch.itemType !== 'RM' || qc.frozen) {
    qc.sample = null
    return
  }
  const r = await http.get(`/key-materials/batches/${batch.id}`, { silent: true }).catch(() => null)
  if (current()) qc.sample = r
}
const rel = reactive({
  visible: false, saving: false, batch: null, panel: null, decision: 'RELEASED', reportNo: '', note: '', password: '',
  oemReleaseReviewed: false, inspectionPassed: false, recordsComplete: false, consistentWithFiling: false,
  retainQty: null, retainLocation: '', retainSiteId: null, sites: [], retainWarehouseId: null, warehouses: [], label: undefined, labelNote: '', factoryProblems: [], reportFileIds: [], reportRequired: false, record: null, batchRecordNote: ''
})
const rej = reactive({ visible: false, saving: false, batch: null, reportNo: '', note: '', password: '' })
const relSite = computed(() => rel.sites.find((x) => x.id === rel.retainSiteId))
const unf = reactive({ visible: false, saving: false, batch: null, reason: '', password: '' })
const ins = reactive({ visible: false, batch: null })

// 检验面板读完才能签批；最近一次检验合格时，报告编号默认填检验单号
const passedNo = (p) => p?.spec && !p.blocker ? p.inspections.find((i) => i.status === 'VALID')?.inspectionNo : null
function onQcPanel(p) {
  qc.panel = p
  if (passedNo(p) && !qc.reportNo) qc.reportNo = passedNo(p)
}
function onRelPanel(p) {
  rel.panel = p
  if (passedNo(p) && !rel.reportNo) rel.reportNo = passedNo(p)
}
function openInspect(batch) {
  Object.assign(ins, { visible: true, batch })
}
// 登记或作废线下审核后重新读待放行列表，弹窗里换成同一批次的新数据（核对结果随之更新）
async function refreshReview(dialog) {
  const id = dialog.batch?.id
  await load()
  const fresh = q.pendingRelease.find((b) => b.id === id)
  if (fresh && dialog.batch?.id === id) dialog.batch = fresh
}

async function load() {
  loading.value = true
  try {
    const [queueData, sum, ncrData, sourceData] = await Promise.all([
      http.get('/quality/queue'),
      http.get('/quality/summary'),
      http.get('/quality/ncr-dispositions'),
      http.get('/approved-materials/quarantine')
    ])
    sources.value = Object.fromEntries(sourceData.map((s) => [s.batchId, s]))
    Object.assign(q, queueData)
    summary.value = sum
    ncr.value = ncrData
  } finally {
    loading.value = false
  }
}

// frozen：放行后发现问题冻结的，只能判不合格；要继续使用走解冻
function openQc(batch, frozen = false) {
  Object.assign(qc, { visible: true, batch, frozen, panel: null, decision: frozen ? 'REJECTED' : 'RELEASED', reportNo: '', note: '', password: '', artwork: undefined, artworkConfirmed: false, proof: null, proofRequired: false, supplierName: '', receipt: undefined, receiptNote: '', sample: undefined })
  loadArtwork(batch)
  loadReceipt(batch)
  loadSample(batch)
  http.get('/partners', { silent: true }).then((list) => { partners.value = list }).catch(() => {})
}

async function submitQc() {
  if (!qc.reportNo.trim() || !qc.note.trim() || !qc.password) return ElMessage.warning('请填写报告编号、签批说明和签批密码')
  if (qc.decision === 'RELEASED' && qc.receipt?.status === 'ISSUE' && !qc.receiptNote.trim()) return ElMessage.warning('来料验收有不符，请写明怎么处理的')
  qc.saving = true
  try {
    await http.post(`/quality/batches/${qc.batch.id}/material-decision`, {
      decision: qc.decision, reportNo: qc.reportNo, note: qc.note, password: qc.password, artworkConfirmed: qc.artworkConfirmed, receiptNote: qc.receiptNote
    })
    ElMessage.success(qc.decision === 'RELEASED' ? '已放行，可用于发料' : '已判定不合格')
    qc.visible = false
    load()
  } finally {
    qc.saving = false
  }
}

const releaseReq = latestOnly()
async function openRelease(batch) {
  const current = releaseReq()
  const [warehouses, sites, factoryProblems, record] = await Promise.all([
    http.get(`/batches/${batch.id}/retain-warehouses`),
    // 留样地点读不到时照样能放行：不选地点由后端按默认地点处理
    http.get('/qms/retain-sites', { silent: true }).catch(() => []),
    http.get(`/quality/batches/${batch.id}/factory-problems`, { silent: true }).catch(() => []),
    http.get(`/quality/batches/${batch.id}/batch-record`, { silent: true }).catch(() => null)
  ])
  if (!current()) return
  const active = sites.filter((x) => x.active)
  const def = active.find((x) => x.defaultSite) || (active.length === 1 ? active[0] : null)
  Object.assign(rel, {
    visible: true, batch, panel: null, label: undefined, labelNote: '', decision: 'RELEASED', reportNo: '', note: '', password: '',
    oemReleaseReviewed: false, inspectionPassed: false, recordsComplete: false, consistentWithFiling: false,
    retainQty: null, retainLocation: '', retainSiteId: def?.id ?? null, sites: active,
    retainWarehouseId: warehouses.length === 1 ? warehouses[0].id : null, warehouses, factoryProblems, reportFileIds: [], reportRequired: false,
    record: record || null, batchRecordNote: ''
  })
}

async function submitRelease() {
  if (!rel.note.trim() || !rel.password) return ElMessage.warning('请填写签批说明和签批密码')
  if (rel.decision === 'RELEASED' && rel.reportRequired && !rel.reportFileIds.length) return ElMessage.warning('请勾选看过的出厂检验报告文件，还没有的先上传')
  if (rel.decision === 'RELEASED' && rel.record && !rel.record.hasRecord && !rel.batchRecordNote.trim()) return ElMessage.warning('这批没有系统里的批生产记录，请写明纸质记录在哪里、谁审核的')
  rel.saving = true
  try {
    const { visible, saving, batch, panel, sites, warehouses, label, factoryProblems, reportRequired, record, ...body } = rel
    await http.post(`/quality/batches/${rel.batch.id}/market-release`, body)
    ElMessage.success(rel.decision === 'RELEASED' ? '已上市放行，可以出库' : '已判定不予放行')
    rel.visible = false
    load()
  } finally {
    rel.saving = false
  }
}

function openReject(batch) {
  Object.assign(rej, { visible: true, saving: false, batch, reportNo: '', note: '', password: '' })
}

async function submitReject() {
  if (!rej.note.trim() || !rej.password) return ElMessage.warning('请填写判定依据和签批密码')
  rej.saving = true
  try {
    await http.post(`/quality/batches/${rej.batch.id}/market-release`, { decision: 'REJECTED', reportNo: rej.reportNo, note: rej.note, password: rej.password })
    ElMessage.success('已判定不合格')
    rej.visible = false
    load()
  } finally {
    rej.saving = false
  }
}

function openUnfreeze(batch) {
  Object.assign(unf, { visible: true, batch, reason: '', password: '' })
}

async function submitUnfreeze() {
  if (!unf.reason.trim() || !unf.password) return ElMessage.warning('请填写解冻原因和签批密码')
  unf.saving = true
  try {
    await http.post(`/quality/batches/${unf.batch.id}/unfreeze`, { reason: unf.reason, password: unf.password })
    ElMessage.success('已解冻')
    unf.visible = false
    load()
  } finally {
    unf.saving = false
  }
}

onMounted(load)
</script>

<style scoped>
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.kpi-card { padding: 14px 16px; border-radius: 14px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; }
.kpi-card.warn { border-color: var(--el-color-danger-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
.checks { display: grid; gap: 4px; }
.proof-line { flex-basis: 100%; }
.proof-line .late { color: var(--el-color-danger); }
.warn-text { color: var(--el-color-warning); }
.late { color: var(--el-color-danger); }
.artwork-check { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; margin-top: 12px; padding: 8px 12px; border-radius: 12px; background: var(--lg-tint); }
</style>
