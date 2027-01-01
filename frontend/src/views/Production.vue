<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>生产与委托</h2>
        <p>{{ own.enabled ? '委托代工和自有工厂走同一张单：' : '' }}品牌供料部分按“先到期先出”从自有仓发料（受托厂配置寄存仓时同步记入寄售料账，完工自动核销，厂里有上一张单的余料先用余料），已发料工单支持超耗补料与余料退库；寄存仓里的料报废、整批没有做成的，由质量部门在明细里登记。完工批次一律进入“待上市放行”。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'efficiency'" report="production-efficiency" label="导出效率对比" />
        <ExportButton v-else-if="tab === 'variance'" report="material-variance" label="导出超耗台账" />
        <template v-else-if="tab !== 'consignment'">
          <ExportButton report="production" />
          <ExportButton report="mo-changes" label="导出变更记录" />
          <ExportButton report="rework-orders" label="导出返工单" />
        </template>
        <OwnProductionSwitch v-if="auth.hasAny('ADMIN')" />
        <el-button v-if="canCreate" type="primary" @click="openCreate">{{ own.enabled ? '新建生产 / 委托单' : '新建委托单' }}</el-button>
      </div>
    </div>

    <div v-if="eff" class="kpi-grid">
      <div class="kpi-card">
        <div class="muted small">已完工 / 在制工单</div>
        <div class="kpi-val mono">{{ eff.completedOrders }} <span class="muted small">/ {{ eff.wipOrders }}</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">整体平均收率</div>
        <div class="kpi-val mono">{{ eff.overallAvgYieldPct != null ? `${eff.overallAvgYieldPct}%` : '—' }}</div>
      </div>
      <div class="kpi-card" :class="{ warn: eff.overdueWipOrders > 0 }">
        <div class="muted small">超期在制工单</div>
        <div class="kpi-val mono">{{ eff.overdueWipOrders }}</div>
      </div>
      <div class="kpi-card" :class="{ warn: eff.pendingOemReports > 0 }">
        <div class="muted small">受托厂申报待确认入库</div>
        <div class="kpi-val mono">{{ eff.pendingOemReports }}</div>
      </div>
    </div>

    <OrderApprovals v-if="canCreate" ref="approvals" @decided="onDecided" />
    <ReworkApprovals ref="reworks" @decided="onDecided" />
    <FeeChangePane v-if="canSetFee" ref="feePane" @changed="load" />

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane label="生产与委托单" name="orders" />
      <el-tab-pane v-if="own.enabled" label="车间执行工作台" name="workbench" />
      <el-tab-pane label="投产准备" name="readiness" />
      <el-tab-pane v-if="auth.canSeeFormula()" :label="`受托厂物料（${consignment.length}）`" name="consignment" />
      <el-tab-pane v-if="auth.canSeeFormula()" :label="`物料超耗与平衡（${overuseCount}）`" name="variance" />
      <el-tab-pane label="工厂收率对比" name="efficiency" />
      <el-tab-pane label="委外执行协同" name="execution" />
    </el-tabs>

    <MesWorkbenchPane v-if="tab === 'workbench'" ref="workbench" @open-order="openOrderById" />

    <el-card v-else-if="tab === 'readiness'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="rt.keyword.value" aria-label="搜索投产准备" placeholder="搜索单号、生产方、成品" clearable />
          <el-switch v-model="onlyOpen" active-text="只看没准备好的" aria-label="只看没准备好的" />
        </div>
      </template>
      <LoadError v-if="readyListError" :message="readyListError" :loading="readyListLoading" @retry="loadReadyList" />
      <el-table v-else :data="rt.paged.value" v-loading="readyListLoading" row-key="moId" scrollbar-tabindex="0"
                :empty-text="onlyOpen && readyList.length ? '没完工的生产单都准备好了' : '没有未完工的生产单'">
        <el-table-column type="expand">
          <template #default="{ row }"><div class="expand"><ReadinessList :view="row" /></div></template>
        </el-table-column>
        <el-table-column label="生产单" min-width="170">
          <template #default="{ row }">
            <span class="mono">{{ row.moNo }}</span>
            <div class="muted small">{{ row.fgName }}<template v-if="row.stageLabel !== MO_STAGE.WHOLE">（{{ row.stageLabel }}）</template><template v-if="narrow"> · {{ row.factoryName }}</template></div>
            <div v-if="narrow" class="small">{{ openText(row) }}</div>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" prop="factoryName" label="生产方" min-width="120" />
        <el-table-column v-if="!narrow" label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" :label="row.statusLabel" /></template></el-table-column>
        <el-table-column v-if="!narrow" label="计划日期" width="120"><template #default="{ row }"><span class="mono">{{ row.plannedDate }}</span></template></el-table-column>
        <el-table-column label="会卡在" width="130">
          <template #default="{ row }">
            <el-tag v-if="row.openCount" :type="row.gate ? 'danger' : 'warning'" size="small" disable-transitions>{{ row.gateLabel || '只是提醒' }}</el-tag>
            <el-tag v-else type="success" size="small" disable-transitions>已就绪</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="!narrow" label="没准备好的" min-width="240"><template #default="{ row }">{{ openText(row) || '—' }}</template></el-table-column>
      </el-table>
      <ListPager v-model:page="rt.page.value" v-model:size="rt.size.value" :total="rt.total.value" />
    </el-card>

    <OemMaterialPane v-else-if="tab === 'consignment'" :rows="consignment" @changed="load" />

    <el-card v-else-if="tab === 'variance'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="vt.keyword.value" placeholder="搜索单号、生产方、成品、物料" clearable />
          <el-select v-model="varState" placeholder="全部差异状态" clearable>
            <el-option value="OVERUSE" label="超耗" />
            <el-option value="SAVING" label="节余" />
            <el-option value="BALANCED" label="平衡" />
          </el-select>
        </div>
      </template>
      <el-table :data="vt.paged.value" v-loading="loading" size="small" empty-text="暂无已发料或已完工生产单的领料数据">
        <el-table-column label="生产单" width="155">
          <template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="muted small">{{ row.moTypeLabel }} · {{ row.moStatusLabel }}</div></template>
        </el-table-column>
        <el-table-column prop="factoryName" label="生产方" min-width="120" />
        <el-table-column label="成品" min-width="140"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.actualQty ? `实产 ${fmtQty(row.actualQty)}` : `计划 ${fmtQty(row.plannedQty)}` }}</div></template></el-table-column>
        <el-table-column label="品牌供料" min-width="140"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="理论标耗" width="105" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.standardQty) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column label="净发料量" width="105" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.netIssuedQty) }} {{ row.unit }}</span></template></el-table-column>
        <el-table-column label="差异 / 比例" width="130" align="right">
          <template #default="{ row }">
            <span class="mono" :style="{ color: row.state === 'OVERUSE' ? 'var(--el-color-danger)' : row.state === 'SAVING' ? 'var(--el-color-success)' : '' }">
              {{ Number(row.varianceQty) > 0 ? `+${fmtQty(row.varianceQty)}` : fmtQty(row.varianceQty) }} {{ row.unit }}
            </span>
            <div v-if="row.variancePct != null" class="muted small mono">{{ Number(row.variancePct) > 0 ? `+${row.variancePct}%` : `${row.variancePct}%` }}</div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }"><el-tag size="small" :type="row.state === 'OVERUSE' ? 'danger' : row.state === 'SAVING' ? 'success' : 'info'" disable-transitions>{{ row.stateLabel }}</el-tag></template>
        </el-table-column>
        <el-table-column v-if="varianceHasPrice" label="差异金额" width="115" align="right">
          <template #default="{ row }"><span class="mono" :style="{ color: Number(row.varianceCost) > 0 ? 'var(--el-color-danger)' : '' }">{{ row.varianceCost != null ? `¥${fmtQty(row.varianceCost)}` : '—' }}</span></template>
        </el-table-column>
      </el-table>
      <p v-if="varianceCapped" class="cap-hint muted small">
        共 {{ varianceMeta.orderCount }} 张已发料或已完工的单子，这里显示最近 {{ varianceMeta.recentOrderCount }} 张的明细和全部超耗项；节余、平衡的旧明细请用“导出超耗台账”查看。
      </p>
      <ListPager v-model:page="vt.page.value" v-model:size="vt.size.value" :total="vt.total.value" />
    </el-card>

    <OemExecutionPane v-else-if="tab === 'execution'" />
    <div v-else-if="tab === 'efficiency' && eff" class="ana-grid">
      <el-card shadow="never" body-style="padding:0">
        <template #header><b>自产 / 受托厂效率对比</b></template>
        <el-table :data="eff.byFactory" size="small" empty-text="暂无生产记录">
          <el-table-column prop="factoryName" label="生产方" min-width="130" />
          <el-table-column prop="moTypeLabel" label="类型" width="80" />
          <el-table-column prop="completedCount" label="完工批" width="75" align="right" />
          <el-table-column prop="wipCount" label="在制" width="65" align="right" />
          <el-table-column prop="overdueCount" label="超期" width="65" align="right" />
          <el-table-column label="平均收率" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.avgYieldPct != null ? `${row.avgYieldPct}%` : '—' }}</span></template></el-table-column>
        </el-table>
      </el-card>
      <el-card shadow="never" body-style="padding:0">
        <template #header><b>按成品收率汇总</b></template>
        <el-table :data="eff.byItem" size="small" empty-text="暂无完工批次">
          <el-table-column label="成品" min-width="150"><template #default="{ row }">{{ row.fgName }} <span class="muted small mono">{{ row.fgCode }}</span></template></el-table-column>
          <el-table-column prop="completedCount" label="完工批" width="75" align="right" />
          <el-table-column label="实际总产量" width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.totalActualQty) }}</span></template></el-table-column>
          <el-table-column label="平均收率" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.avgYieldPct != null ? `${row.avgYieldPct}%` : '—' }}</span></template></el-table-column>
        </el-table>
      </el-card>
    </div>

    <el-card v-else shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="t.keyword.value" placeholder="搜索单号、生产方、成品、批号" clearable />
          <el-select aria-label="按状态筛选" v-model="filterBy" placeholder="全部状态" clearable filterable>
            <el-option v-for="o in filterOptions" :key="o.value" :value="o.value" :label="o.label" />
          </el-select>
        </div>
      </template>
      <LoadError v-if="loadError" :message="loadError" :loading="loading" @retry="load" />
      <el-table v-else :data="t.paged.value" v-loading="loading" empty-text="还没有生产或委托单">
        <el-table-column label="单号" width="150"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span></template></el-table-column>
        <el-table-column label="类型" width="90">
          <template #default="{ row }"><el-tag size="small" :type="row.moType === 'OEM' ? 'primary' : 'info'" disable-transitions>{{ row.moTypeLabel }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="factoryName" label="生产方" min-width="120" />
        <el-table-column label="成品 / 半成品" min-width="150"><template #default="{ row }">{{ row.fgName }}<div v-if="row.stage !== 'WHOLE'" class="small"><el-tag size="small" type="info" disable-transitions>{{ row.stageLabel }}</el-tag></div><div v-if="row.rework" class="small"><el-tag size="small" type="warning" disable-transitions>返工</el-tag> <span class="mono muted">{{ row.rework.batchNo }}</span></div></template></el-table-column>
        <el-table-column label="计划数量" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.plannedQty) }}{{ row.stage === 'BULK' ? ` ${row.unit}` : '' }}</span><div v-if="partlyDone(row)" class="muted small">已完工 <span class="mono">{{ fmtQty(row.actualQty) }}</span></div></template></el-table-column>
        <el-table-column label="计划日期" width="120"><template #default="{ row }"><span class="mono">{{ row.plannedDate }}</span><div v-if="row.revisionNo > 1" class="muted small">第 {{ row.revisionNo }} 版</div><div v-if="promiseLate(row)" class="small late">承诺 {{ row.promisedDate }}</div></template></el-table-column>
        <el-table-column label="状态" width="100"><template #default="{ row }"><el-tag v-if="row.approvalStatus === 'PENDING'" size="small" type="warning" disable-transitions>待审批</el-tag><StatusTag v-else :status="row.status" :label="row.statusLabel" /><div v-if="row.changePending" class="muted small">变更待审批</div><div v-if="row.cancelReason" class="muted small" :title="`${row.cancelledBy} 于 ${fmtTime(row.cancelledAt)}`">{{ row.cancelReason }}</div><div v-if="row.scrapReason" class="muted small" :title="`${row.scrappedBy} 于 ${fmtTime(row.scrappedAt)}`">{{ row.scrapReason }}</div></template></el-table-column>
        <el-table-column label="受托厂协同" width="130">
          <template #default="{ row }">
            <template v-if="row.moType === 'OEM'">
              <div class="small">{{ row.oemStageLabel || '未接单' }}</div>
              <el-tag v-if="open(row) && row.approvalStatus !== 'PENDING' && row.replyState !== 'CONFIRMED' && (row.oemStageLabel || row.replyState !== 'WAITING')" size="small" :type="row.replyState === 'DISPUTED' ? 'danger' : 'warning'" disable-transitions>{{ row.replyStateLabel }}</el-tag>
              <StatusTag v-if="row.oemReportStatus" :status="row.oemReportStatus" :label="row.oemReportStatusLabel" />
            </template>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="产出批次" min-width="170">
          <template #default="{ row }">
            <div v-for="b in row.outputs" :key="b.id"><BatchNo :no="b.batchNo" /></div>
            <span v-if="!row.outputs.length" class="muted">—</span>
            <span v-if="row.yieldPct" class="muted small"> 收率 {{ row.yieldPct }}%</span>
            <div v-if="row.moType === 'OEM' && row.processingUnitFee != null" class="muted small mono">加工费 ¥{{ fmtQty(row.processingUnitFee) }}（{{ fmtQty(row.processingTaxRate ?? 0) }}%）</div>
          </template>
        </el-table-column>
        <el-table-column label="" width="340" fixed="right">
          <template #default="{ row }">
            <div class="toolbar">
              <el-button size="small" @click="openDetail(row)">明细</el-button>
              <el-button v-if="row.moType === 'OEM' && row.status !== 'CANCELLED' && row.status !== 'SCRAPPED' && canSetFee" size="small" text @click="openFee(row)">加工费</el-button>
              <el-button v-if="row.status === 'PLANNED' && row.approvalStatus !== 'PENDING' && canOperate" size="small" @click="openDetail(row, 'issue')">发料</el-button>
              <el-button v-if="row.status === 'ISSUED' && canOperate" size="small" text @click="openSupplementFromRow(row)">补料</el-button>
              <el-button v-if="row.status === 'ISSUED' && canOperate" size="small" text @click="openReturnFromRow(row)">退库</el-button>
              <el-button v-if="row.status === 'ISSUED' && canOperate" size="small" type="primary" @click="openComplete(row)">完工入库</el-button>
              <el-button v-if="open(row) && !partlyDone(row) && canCancel" size="small" text @click="cancelOrder(row)">取消</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <ListCapHint :count="orders.length" />
      <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />
    </el-card>

    <!-- 新建 -->
    <el-dialog v-model="create.visible" :title="own.enabled ? '新建生产 / 委托单' : '新建委托单'" width="560px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="生产方">
          <el-select id="mo-factory" v-model="create.factoryId" placeholder="选择生产方" style="width:100%">
            <el-option v-for="p in orderFactories" :key="p.id" :value="p.id" :disabled="!p.usable"
                       :label="`${p.name}（${p.kindLabel}）${p.usable ? '' : ' 资质不可用'}`" />
          </el-select>
          <div v-if="factory" class="muted small">许可证：{{ factory.licenseNo || '—' }}{{ factory.licenseScope ? `；许可项目：${factory.licenseScope}` : '' }}{{ factoryMarks ? `；标注具备${factoryMarks}生产条件` : '' }}。请确认成品类别在许可范围内。</div>
        </el-form-item>
        <el-form-item label="做哪些工序">
          <el-radio-group id="mo-stage" v-model="create.stage"><el-radio v-for="(v, k) in MO_STAGE" :key="k" :value="k">{{ v }}</el-radio></el-radio-group>
          <div v-if="create.stage === 'BULK'" class="muted small">只配制料体。做好的料体是半成品，检验放行后发给灌装的那家。</div>
          <div v-else-if="create.stage === 'FILLING'" class="muted small">用检验放行的料体灌装和包装，发料时发料体和包材。</div>
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="成品">
            <el-select id="mo-fg" v-model="create.fgItemId" placeholder="选择成品" style="width:100%">
              <el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" />
            </el-select>
          </el-form-item>
          <el-form-item :label="create.stage === 'BULK' ? `配制多少料体${createBulk ? `（${createBulk.unit}）` : ''}` : '计划数量'"><el-input-number id="mo-qty" v-model="create.plannedQty" :min="create.stage === 'BULK' ? 0.0001 : 1" :precision="create.stage === 'BULK' ? undefined : 0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="计划日期"><el-date-picker id="mo-date" v-model="create.plannedDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <p v-if="termNote" class="small" :class="termNote.warn ? 'late' : 'muted'" style="margin-top:0">{{ termNote.text }}</p>
        <p v-if="bulkHint" class="muted small" style="margin-top:0">{{ bulkHint }}</p>
        <ReadinessList v-if="ready" :view="ready" />
        <p v-if="readyFailed" class="muted small">投产准备没有查出来，保存时系统会再核对。</p>
      </el-form>
      <template #footer>
        <el-button @click="create.visible = false">取消</el-button>
        <el-button type="primary" :loading="create.saving" :disabled="readyLoading || ready?.gate === 'ORDER'" @click="submitCreate">保存</el-button>
      </template>
    </el-dialog>

    <!-- 明细 / 发料预览 -->
    <el-drawer v-model="detail.visible" :title="detail.data ? `${detail.data.mo.moNo} · ${detail.data.mo.fgName} × ${fmtQty(detail.data.mo.plannedQty)}${bulkOrder ? ` ${detail.data.mo.unit}` : ''}` : '明细'" size="min(800px, 100%)">
      <template v-if="detail.data">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item label="生产方">{{ detail.data.mo.factoryName }}（{{ detail.data.mo.moTypeLabel }}）</el-descriptions-item>
          <el-descriptions-item label="状态">{{ detail.data.mo.statusLabel }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.stage !== 'WHOLE'" label="委托的工序">{{ detail.data.mo.stageLabel }}（{{ bulkOrder ? `用于 ${detail.data.mo.productName}` : `用料体 ${detail.data.mo.bulkName}` }}）</el-descriptions-item>
          <el-descriptions-item label="配方版本">V{{ detail.data.formulaVersionNo ?? '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.rework && detail.data.mo.outputs.length === 1" label="返工日期">{{ detail.data.mo.outputs[0].reworkDate }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.oemWarehouseName" label="委外寄存仓">{{ detail.data.oemWarehouseName }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.actualQty" label="入库数量">{{ fmtQty(detail.data.mo.receivedQty) }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.receivedNote && detail.data.mo.outputs.length === 1" label="差额去向">{{ detail.data.mo.receivedNote }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.actualQty" label="实际产量">{{ fmtQty(detail.data.mo.actualQty) }}{{ detail.data.mo.yieldPct == null ? '，还有后续批次' : `（收率 ${detail.data.mo.yieldPct}%）` }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.outputs.length === 1" label="产出批次"><BatchNo :no="detail.data.mo.outputs[0].batchNo" /></el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.approvedBy" label="审批">{{ detail.data.mo.approvalStatusLabel }}（{{ detail.data.mo.approvedBy }} · {{ fmtTime(detail.data.mo.approvedAt) }}）</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.finishNote" label="提前结束的原因">{{ detail.data.mo.finishNote }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.issuedOn" label="发料日期">{{ detail.data.mo.issuedOn }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.balanceNote" label="物料平衡说明">{{ detail.data.mo.balanceNote }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.mfgDateNote" label="生产日期的说明">{{ detail.data.mo.mfgDateNote }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.data.mo.scrapReason" label="报废原因">{{ detail.data.mo.scrapReason }}（{{ detail.data.mo.scrappedBy }} · {{ fmtTime(detail.data.mo.scrappedAt) }}）</el-descriptions-item>
        </el-descriptions>
        <template v-if="detail.data.mo.rework">
          <h4 class="sec">返工内容</h4>
          <ReworkInfo :rework="detail.data.mo.rework" />
        </template>
        <el-alert v-if="detail.data.factoryProblems.length && open(detail.data.mo)" type="warning" :closable="false" show-icon style="margin-top:12px" :title="`生产方要核对：${detail.data.factoryProblems.join('；')}`" />
        <div v-if="printable(detail.data.mo) || (detail.data.mo.status === 'ISSUED' && (canOperate || canJudge))" class="toolbar" style="margin-top:12px">
          <el-button v-if="printable(detail.data.mo)" size="small" @click="printOrder(detail.data.mo)">打印委托单</el-button>
          <template v-if="canOperate && detail.data.mo.status === 'ISSUED'">
            <el-button v-if="needTopUp" size="small" type="primary" :loading="detail.saving" @click="topUp">按新数量补发</el-button>
            <el-button size="small" @click="openSupplement(detail.data)">生产补料（超耗领料）</el-button>
            <el-button size="small" @click="openReturn(detail.data)">生产余料退库</el-button>
          </template>
          <el-button v-if="partlyDone(detail.data.mo) && canCancel" size="small" @click="finishOrder(detail.data)">结束委托单</el-button>
          <template v-if="canJudge && detail.data.mo.status === 'ISSUED'">
            <el-button v-if="detail.data.oemWarehouseName" size="small" @click="exceptions.openLoss(detail.data)">登记寄存仓损耗</el-button>
            <el-button v-if="!partlyDone(detail.data.mo)" size="small" type="danger" plain @click="exceptions.openScrap(detail.data)">整批报废</el-button>
          </template>
        </div>
        <template v-if="detail.data.mo.outputs.length > 1 || partlyDone(detail.data.mo)">
          <h4 class="sec">完工批次</h4>
          <el-table :data="detail.data.mo.outputs" size="small" scrollbar-tabindex="0">
            <el-table-column label="批次" min-width="190"><template #default="{ row }">第 {{ row.seqNo }} 批 <BatchNo :no="row.batchNo" /><div class="muted small">{{ row.reworkDate ? `返工 ${row.reworkDate}` : `生产 ${row.mfgDate}` }}<template v-if="row.extBatchNo"> · 受托厂批号 <span class="mono">{{ row.extBatchNo }}</span></template></div></template></el-table-column>
            <el-table-column label="实际产量" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.actualQty) }}</span></template></el-table-column>
            <el-table-column label="入库数量" min-width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.receivedQty) }}</span><div v-if="row.receivedNote" class="muted small">{{ row.receivedNote }}</div></template></el-table-column>
            <el-table-column label="状态" width="110"><template #default="{ row }"><StatusTag :status="row.batchStatus" :label="row.batchStatusLabel" /></template></el-table-column>
          </el-table>
        </template>
        <OrderVersions :key="`v${detail.data.mo.id}-${detail.loadedAt}`" :mo="detail.data.mo" :can-edit="canCreate" @changed="reloadDetail" />
        <ReadinessList v-if="detail.ready" :view="detail.ready" style="margin-top:12px" />
        <p v-if="!auth.canSeeFormula()" class="muted small">物料需求和领料数量不对销售和只读账号开放。</p>
        <p v-else-if="detail.data.mo.status === 'PLANNED'" class="muted small">{{ detail.data.mo.rework ? '发出的是要返工的这批不合格成品。要换包材的，发料后用“生产补料”另外领。' : '下表是按“先到期先出”从自有仓已放行库存中预分配的批次，点“确认发料”后才实际扣减。' }}</p>
        <el-table v-if="auth.canSeeFormula()" :data="detail.data.requirements" size="small" style="margin-top:12px">
          <el-table-column label="物料" min-width="140"><template #default="{ row }">{{ row.itemName }} <div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
          <el-table-column label="供料方式" width="90">
            <template #default="{ row }"><el-tag v-if="isReworked(row)" size="small" type="warning" disable-transitions>待返工成品</el-tag><el-tag v-else size="small" :type="row.supplyMode === 'BRAND' ? 'primary' : 'info'" disable-transitions>{{ row.supplyLabel }}</el-tag></template>
          </el-table-column>
          <el-table-column label="理论 / 净发" width="135" align="right">
            <template #default="{ row }">
              <div v-if="Number(row.requiredQty) > 0" class="mono">{{ fmtQty(row.requiredQty) }} {{ row.unit }}</div>
              <div v-else class="muted small">按需领用</div>
              <div v-if="row.supplyMode === 'BRAND' && detail.data.mo.status !== 'PLANNED'" class="muted small mono">净发 {{ fmtQty(row.issuedQty) }}<template v-if="Number(row.usedQty) > 0">，已用 {{ fmtQty(row.usedQty) }}</template></div>
            </template>
          </el-table-column>
          <el-table-column label="批次" min-width="220">
            <template #default="{ row }">
              <template v-if="row.supplyMode === 'BRAND'">
                <div v-for="p in row.picks" :key="p.batchId + '-' + p.warehouseId">
                  <BatchNo :no="p.batchNo" /> <span class="mono small">{{ fmtQty(p.qty) }}</span>
                  <span class="muted small"> {{ p.warehouseName }} · 效期 {{ p.expDate || '—' }}</span>
                </div>
                <el-tag v-if="Number(row.shortQty) > 0" type="danger" size="small" disable-transitions>缺 {{ fmtQty(row.shortQty) }} {{ row.unit }}</el-tag>
                <span v-if="!row.picks.length && !(Number(row.shortQty) > 0)" class="muted">—</span>
              </template>
              <template v-else-if="row.extLots.length"><div v-for="x in row.extLots" :key="x.extBatchNo" class="mono small">受托厂批号 {{ x.extBatchNo }} · {{ fmtQty(x.qty) }}</div></template>
              <span v-else-if="detail.data.mo.status === 'SCRAPPED'" class="muted small">工厂代采</span>
              <span v-else class="muted small">{{ detail.data.mo.rework ? '返工用到了，完工时登记批号' : '工厂代采，完工时登记批号' }}</span>
            </template>
          </el-table-column>
        </el-table>

        <template v-if="detail.data.issueLogs && detail.data.issueLogs.length">
          <h4 class="sec">发料 / 补料 / 退库 / 留厂 / 损耗 / 分批核销流水</h4>
          <el-table :data="detail.data.issueLogs" size="small">
            <el-table-column label="类型" width="105">
              <template #default="{ row }">
                <el-tag size="small" :type="{ SUPPLEMENT: 'warning', CHANGE: 'warning', RETURN: 'success', KEEP: 'success', LOSS: 'danger' }[row.issueType] || 'info'" disable-transitions>{{ row.issueTypeLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="物料 / 批号" min-width="180">
              <template #default="{ row }">{{ row.itemName }} <div class="small"><BatchNo :no="row.batchNo" /> · {{ row.warehouseName }}</div></template>
            </el-table-column>
            <el-table-column label="数量" width="110" align="right">
              <template #default="{ row }"><span class="mono">{{ Number(row.qty) > 0 ? `+${fmtQty(row.qty)}` : fmtQty(row.qty) }} {{ row.unit }}</span></template>
            </el-table-column>
            <el-table-column label="原因 / 操作人" min-width="160">
              <template #default="{ row }">
                <div>{{ row.reason || '—' }}</div>
                <div v-if="row.createdBy" class="muted small">{{ row.createdBy }} · {{ fmtTime(row.createdAt) }}</div>
              </template>
            </el-table-column>
          </el-table>
        </template>

        <MaterialReturns v-if="detail.data.returns.length" :rows="detail.data.returns" @decided="onReturnDecided" />

        <BatchRecord v-if="detail.data.mo.moType === 'OWN'" ref="record" :key="detail.data.mo.id" :mo-id="detail.data.mo.id" :requirements="detail.data.requirements" @changed="onBatchRecordChanged" />
        <h4 class="sec">附件</h4>
        <AttachmentList owner-type="MFG_ORDER" :owner-id="detail.data.mo.id" :can-upload="auth.canAttach()"
                        :notice="detail.data.mo.moType === 'OEM' ? '受托厂能在门户里看到这里的所有附件。内部调查、成本这类文件请不要传到这里，可以传到对应批次上。' : ''"
                        :title="detail.data.mo.moType === 'OEM' ? '受托厂出厂报告、批生产记录等（受托厂可在门户上传）' : '批生产记录、检验报告等'" />
        <template v-if="detail.data.mo.moType === 'OEM' && detail.trail">
          <h4 class="sec">受托厂进度和交期</h4>
          <el-timeline v-if="detail.trail.progress.length" class="tl">
            <el-timeline-item v-for="p in detail.trail.progress" :key="p.id" :timestamp="`${fmtTime(p.createdAt)} · ${p.createdBy}`" placement="top">
              <b>{{ p.stageLabel }}</b><span v-if="p.promiseDate" class="muted small"> · 承诺交期 {{ p.promiseDate }}</span><span v-if="p.delayCauseLabel" class="muted small"> · 延期：{{ p.delayCauseLabel }}</span><span v-if="p.offline" class="muted small"> · 受托厂 {{ p.factoryPerson }}，品牌方登记</span>
              <div v-if="p.note" class="small">{{ p.note }}</div>
            </el-timeline-item>
          </el-timeline>
          <p v-else class="muted small">受托厂还没有回传进度。</p>
          <div v-for="r in detail.trail.reports" :key="r.id" class="report glass">
            <div class="report-h">
              <b>完工申报{{ r.moreBatches ? '（还有后续批次）' : '' }}</b> <StatusTag :status="r.status" :label="r.statusLabel" />
              <span class="muted small">{{ r.submittedBy }} · {{ fmtTime(r.submittedAt) }}</span>
            </div>
            <div class="small">产量 <b class="mono">{{ fmtQty(r.actualQty) }}</b> · 受托厂留样数量 {{ r.oemRetainQty ?? '未填写' }} · {{ detail.data.mo.rework ? '返工日期' : '生产日期' }} {{ fmtDate(r.mfgDate) }} · 受托厂批号 <span class="mono">{{ r.extBatchNo }}</span></div>
            <div class="small">出厂检验报告 <span class="mono">{{ r.releaseReportNo }}</span> · 放行人 {{ r.releasedBy }}</div>
            <div v-if="r.qsoReviewed" class="small">负责人 {{ r.qsoReviewer }} 于 {{ r.qsoReviewedDate }} 审核批准生产和质量记录</div>
            <OemQsoReview :review="r.qsoReview" />
            <div v-if="r.mfgDateNote" class="small">生产日期早于发料日期：{{ r.mfgDateNote }}</div>
            <div v-for="m in r.materials" :key="`${m.itemId}-${m.extBatchNo}`" class="small muted">代采 {{ m.itemName }}：批号 <span class="mono">{{ m.extBatchNo }}</span> · {{ fmtQty(m.qty) }} {{ m.unit }}</div>
            <div v-for="l in r.leftovers" :key="`l${l.batchId}`" class="small muted">余料留厂 {{ l.itemName }}：批号 <span class="mono">{{ l.batchNo }}</span> · {{ fmtQty(l.qty) }} {{ l.unit }}</div>
            <div v-for="u in r.used" :key="`u${u.batchId}`" class="small muted">本批用料 {{ u.itemName }}：批号 <span class="mono">{{ u.batchNo }}</span> · {{ fmtQty(u.qty) }} {{ u.unit }}</div>
            <div v-if="r.balanceNote" class="small">物料平衡说明：{{ r.balanceNote }}</div>
            <div v-if="r.acceptDiff" class="small">完工登记和申报不一致：{{ r.acceptDiff }}。原因：{{ r.acceptNote }}（{{ r.reviewedBy }}）</div>
            <div v-if="r.reviewNote" class="small" style="color: var(--el-color-danger)">退回原因：{{ r.reviewNote }}（{{ r.reviewedBy }}）</div>
            <div v-if="r.status === 'SUBMITTED' && canReview" class="toolbar" style="margin-top:6px">
              <el-button size="small" type="danger" plain @click="returnReport">退回申报</el-button>
              <span class="muted small">确认无误请点列表里的“完工入库”，会自动带出申报数据。</span>
            </div>
          </div>
        </template>
        <div v-if="detail.mode === 'issue' && detail.data.mo.status === 'PLANNED'" class="toolbar" style="margin-top:16px;justify-content:flex-end">
          <el-alert v-if="shortage" type="error" :closable="false" title="有物料可用库存不足，请先收货并完成检验放行。" />
          <el-alert v-if="issueBlocked" type="error" :closable="false" title="投产准备里有不能发料的项，处理后再发料。" />
          <el-button type="primary" :disabled="shortage || issueBlocked" :loading="detail.saving" @click="submitIssue">确认发料</el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 生产补料（超耗领料） -->
    <el-dialog v-model="sup.visible" :title="`生产补料：${sup.moNo}`" width="480px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">按“先到期先出”从自有仓已放行库存追加发料；委托单绑定了受托厂寄存仓的，先用厂里的余料，不够再从自有仓发，同时记入寄售料账。</p>
        <el-form-item label="品牌供料物料">
          <el-select v-model="sup.itemId" placeholder="选择需补料的物料" style="width:100%">
            <el-option v-for="r in sup.items" :key="r.itemId" :value="r.itemId"
                       :label="r.requiredQty == null ? `${r.itemCode} ${r.itemName}（${r.unit}）` : `${r.itemCode} ${r.itemName}（理论 ${fmtQty(r.requiredQty)} / 净发 ${fmtQty(r.issuedQty)} ${r.unit}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="补料数量">
          <el-input-number v-model="sup.qty" :min="0.0001" :precision="4" :controls="false" style="width:100%" />
        </el-form-item>
        <el-form-item label="补料原因（必填）">
          <el-input v-model="sup.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：灌装机调试损耗、瓶盖破损补领" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sup.visible = false">取消</el-button>
        <el-button type="primary" :loading="sup.saving" @click="submitSupplement">确认补料</el-button>
      </template>
    </el-dialog>

    <!-- 生产余料退库 -->
    <el-dialog v-model="ret.visible" :title="`生产余料退库：${ret.moNo}`" width="500px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p v-if="ret.own" class="muted small" style="margin-top:0">这张单不再用的料。退回要由质量部门确认包装完好、没有污染，确认以后才回到原来的仓库；不能退回的留在这张单上，按报废处理。</p>
        <p v-else class="muted small" style="margin-top:0">这张单不再用的料。退回的从受托厂寄存仓减掉、回到原发料仓；留在受托厂的变成余料，下一张委托单先用。完工时都按净用量计入批次谱系与成本。</p>
        <el-form-item label="已发物料批次">
          <el-select v-model="ret.pickKey" placeholder="选择需退回的批次" style="width:100%" @change="onRetPickChange">
            <el-option v-for="p in ret.picks" :key="p.key" :value="p.key"
                       :label="`${p.itemName} · ${p.batchNo}（${p.warehouseName}，可退 ${fmtQty(p.qty)} ${p.unit}）`" />
          </el-select>
        </el-form-item>
        <el-form-item label="退库数量">
          <el-input-number v-model="ret.qty" :min="0.0001" :max="ret.maxQty || undefined" :precision="4" :controls="false" style="width:100%" />
        </el-form-item>
        <el-form-item v-if="ret.oemWarehouseName" label="料放在哪里">
          <el-radio-group v-if="!retAtFactory" v-model="ret.keep" aria-label="料放在哪里">
            <el-radio :value="false">已退回自有仓</el-radio><el-radio :value="true">留在受托厂给下一张单</el-radio>
          </el-radio-group>
          <span v-else class="small">这批用的是受托厂的余料，仍留在 {{ ret.oemWarehouseName }}</span>
        </el-form-item>
        <el-form-item label="退库原因（必填）">
          <el-input v-model="ret.reason" type="textarea" :rows="2" maxlength="300" placeholder="如：本批实际投料节余、包材未开箱退回" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ret.visible = false">取消</el-button>
        <el-button type="primary" :loading="ret.saving" @click="submitReturn">{{ ret.own ? '申请退库' : ret.keep || retAtFactory ? '确认留厂' : '确认退库' }}</el-button>
      </template>
    </el-dialog>

    <!-- 完工入库 -->
    <el-dialog v-model="done.visible" :title="`完工入库：${done.mo?.moNo || ''}`" width="720px">
      <el-alert v-if="done.report" type="success" :closable="false" show-icon style="margin-bottom:14px"
                :title="`已按受托厂 ${fmtTime(done.report.submittedAt)} 的申报预填：出厂检验报告 ${done.report.releaseReportNo}，放行人 ${done.report.releasedBy}，受托厂留样 ${done.report.oemRetainQty ?? '未填写'}。请核对后入库。`" />
      <el-alert v-else-if="done.returned" type="warning" :closable="false" show-icon style="margin-bottom:14px" title="受托厂的申报已退回，还没有重新申报。有门户账号的受托厂要重新申报后才能完工；没有启用账号的按线下资料登记。" />
      <el-alert v-if="done.problems.length" type="warning" :closable="false" show-icon style="margin-bottom:14px" :title="`生产方要核对：${done.problems.join('；')}。可以入库，上市放行时由质量安全负责人判断`" />
      <OemQsoReview :review="done.report?.qsoReview" />
      <el-form label-position="top" @submit.prevent>
        <el-checkbox v-if="done.mo?.moType === 'OEM'" id="cp-more" v-model="done.more" style="margin-bottom:8px">这张单还有后续批次（分批完工）</el-checkbox>
        <div class="form-grid">
          <el-form-item :label="`${done.more || done.before ? '这一批的' : ''}实际产量（计划 ${fmtQty(done.mo?.plannedQty)}${doneBulk ? ` ${done.mo.unit}` : ''}${done.before ? `，已完工 ${fmtQty(done.before)}` : ''}）`"><el-input-number id="cp-qty" v-model="done.actualQty" :min="doneBulk ? 0.0001 : 1" :precision="doneBulk ? undefined : 0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="入库数量">
            <el-input-number id="cp-received" v-model="receivedQty" :controls="false" placeholder="留空按实际产量入库" style="width:100%" />
          </el-form-item>
          <el-form-item :label="done.mo?.rework ? '返工日期' : doneBulk ? '配制日期' : done.mo?.stage === 'FILLING' ? '灌装日期' : '生产日期'"><el-date-picker id="cp-mfg" v-model="done.mfgDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /><div v-if="done.mo?.shelfFrom" class="muted small">成品有效期从{{ SHELF_FROM[done.mo.shelfFrom] }}算</div></el-form-item>
          <el-form-item :label="done.mo?.moType === 'OEM' ? '受托厂批号' : '车间批号'"><el-input id="cp-ext" maxlength="60" v-model="done.extBatchNo" placeholder="选填" /></el-form-item>
          <el-form-item label="入库仓">
            <el-select id="cp-wh" v-model="done.warehouseId" style="width:100%">
              <el-option v-for="w in doneWarehouses" :key="w.id" :value="w.id" :label="w.name" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="差额去向" :required="receivedQty != null && receivedQty !== done.actualQty">
          <el-input id="cp-received-note" v-model="done.receivedNote" maxlength="300" placeholder="入库数量与实际产量不同时必填，例如受托厂留样 6" />
        </el-form-item>
        <el-form-item v-if="earlyMfg || offRecord" :label="offRecord ? `生产日期和批生产记录对不上的说明（工序做在 ${done.firstStepOn} 至 ${done.lastStepOn}）` : `${done.mo.rework ? '返工' : '生产'}日期早于发料日期（${done.mo.issuedOn}）的说明`">
          <el-input id="cp-mfg-note" v-model="done.mfgDateNote" maxlength="300" placeholder="日期填错的请改；没错的说明原因，如：发料单是后来补登的" />
        </el-form-item>
        <el-form-item v-if="outOfRange || fewIssued.length" :label="`物料平衡说明（${balanceReason}）`">
          <el-input id="cp-balance" v-model="done.balanceNote" type="textarea" :rows="2" placeholder="说明偏差原因，例如灌装损耗、取样量" />
          <div v-if="done.mo?.moType === 'OWN' && outOfRange" class="small late">产量超出计划的 95%–102%，入库时会自动生成重大偏差，关闭前这批不能上市放行。</div>
        </el-form-item>
        <el-form-item v-if="done.ext.length" :label="done.mo?.rework ? '返工时受托厂另外用的代采物料（没用的不填）' : '工厂代采物料：登记受托厂实际使用的原料批号'">
          <ExtLotRows :rows="done.ext" id-prefix="cp" placeholder="受托厂原料批号" />
        </el-form-item>
        <el-form-item v-if="done.more && done.used.length" label="这一批用掉的品牌供料">
          <LeftoverRows :rows="done.used" id-prefix="cp" used hint="按这一批的产量带出理论用量，请按受托厂的实际投料核对。剩下的留给后面的批次，最后一批完工时全部核销。" />
        </el-form-item>
        <el-form-item v-if="!done.more && done.left.length" label="留在受托厂的余料（下一张委托单先用）">
          <LeftoverRows :rows="done.left" id-prefix="cp" hint="没用完、实物还在厂里的填数量，会从这张单上减掉。已经退回自有仓的先做“余料退库”；报废、丢失的由质量部门登记寄存仓损耗。不填的按全部用完核销。" />
        </el-form-item>
        <el-form-item v-if="reportDiffs.length" :label="`和受托厂申报不一致的原因（${reportDiffs.join('、')}）`">
          <el-input id="cp-diff-note" v-model="done.diffNote" maxlength="300" placeholder="如：到货清点少 2 瓶，以实收为准" />
        </el-form-item>
        <el-checkbox v-if="done.mo?.moType === 'OEM'" id="cp-oemrel" v-model="done.oemReleased">受托厂已完成出厂放行（出厂检验合格，批生产记录已审核）</el-checkbox>
        <el-alert type="info" :closable="false" style="margin-top:12px" :title="done.mo?.rework ? '返工后是新的成品批次，状态为“待上市放行”。生产日期和有效期沿用原批次，返工不延长有效期。' : '成品批号由系统按生产方批号前缀自动生成，状态为“待上市放行”，有效期按成品保质期计算。'" />
      </el-form>
      <template #footer>
        <el-button @click="done.visible = false">取消</el-button>
        <el-button type="primary" :loading="done.saving" @click="submitComplete">确认入库</el-button>
      </template>
    </el-dialog>
    <!-- 委外加工费 -->
    <el-dialog v-model="fee.visible" :title="`委外加工费：${fee.mo?.moNo || ''}`" width="440px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">按入库数量 × 含税单位加工费参与委外对账结算。改高已有的加工费要另一位同事签批后才生效，在免签额度内的除外。</p>
        <el-form-item label="含税单位加工费（元）"><el-input-number v-model="fee.unitFee" :min="0" :precision="4" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="税率 %"><el-input-number v-model="fee.taxRate" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="修改原因（改已有加工费时必填）"><el-input v-model="fee.reason" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="fee.visible = false">取消</el-button>
        <el-button type="primary" :loading="fee.saving" @click="submitFee">保存加工费</el-button>
      </template>
    </el-dialog>
    <OrderExceptions ref="exceptions" @changed="onException" />
  </div>
</template>

<script setup>
import OemQsoReview from '../components/OemQsoReview.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import BatchNo from '../components/BatchNo.vue'
import StatusTag from '../components/StatusTag.vue'
import OemExecutionPane from '../components/OemExecutionPane.vue'
import AttachmentList from '../components/AttachmentList.vue'
import BatchRecord from '../components/BatchRecord.vue'
import MesWorkbenchPane from '../components/MesWorkbenchPane.vue'
import MaterialReturns from '../components/MaterialReturns.vue'
import OwnProductionSwitch from '../components/OwnProductionSwitch.vue'
import ReadinessList from '../components/ReadinessList.vue'
import ExportButton from '../components/ExportButton.vue'
import ExtLotRows from '../components/ExtLotRows.vue'
import OrderApprovals from '../components/OrderApprovals.vue'
import ReworkApprovals from '../components/ReworkApprovals.vue'
import ReworkInfo from '../components/ReworkInfo.vue'
import OrderVersions from '../components/OrderVersions.vue'
import FeeChangePane from '../components/FeeChangePane.vue'
import OrderExceptions from '../components/OrderExceptions.vue'
import OemMaterialPane from '../components/OemMaterialPane.vue'
import LeftoverRows from '../components/LeftoverRows.vue'
import { leftoverRows, leftovers, sameLeftovers } from '../utils/leftovers'
import { missingUsed, suggestUsed, usedRows } from '../utils/batchUse'
import { extMaterials, extProblem, extRows, rescaleExt, sameExt } from '../utils/extLots'
import ListCapHint from '../components/ListCapHint.vue'
import { useAuth } from '../stores/auth'
import { useOwnProduction } from '../utils/own'
import { useRefData } from '../utils/refdata'
import { arrivalOf, lotNote, useSupplyTerms } from '../utils/supplyTerms'
import { textMatch, usePaged } from '../utils/table'
import { MO_STAGE, SHELF_FROM, fmtDate, fmtQty, fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'

const auth = useAuth()
const route = useRoute()
const rd = useRefData()
const { own, load: loadOwn, orderFactories } = useOwnProduction(rd)
const narrow = window.innerWidth < 640
const VALID_TABS = new Set(['orders', 'workbench', 'readiness', 'consignment', 'variance', 'efficiency'])
const tab = ref(VALID_TABS.has(route.query.tab) && (!['variance', 'consignment'].includes(route.query.tab) || auth.canSeeFormula()) ? route.query.tab : 'orders')
const orders = ref([])
const consignment = ref([])
const variances = ref([])
// 单子多时后端只带最近 300 张单的明细和全部超耗；单数、超耗项数按全部算
const varianceMeta = ref({ orderCount: 0, recentOrderCount: 0, overuseCount: 0 })
const varState = ref('')
const eff = ref(null)
const loading = ref(false)
const loadError = ref('')
const filterBy = ref('')
const filterOptions = computed(() => [...new Map(orders.value.map((r) => [r.status, r.statusLabel])).entries()]
  .map(([value, label]) => ({ value, label })))
const t = usePaged(orders, {
  match: textMatch('moNo', 'factoryName', 'fgName', 'outBatchNo'),
  extra: (r) => !filterBy.value || r.status === filterBy.value
})
const vt = usePaged(variances, {
  match: textMatch('moNo', 'factoryName', 'fgCode', 'fgName', 'itemCode', 'itemName'),
  extra: (r) => !varState.value || r.state === varState.value
})
const varianceHasPrice = computed(() => variances.value.some((r) => r.varianceCost != null))
const overuseCount = computed(() => varianceMeta.value.overuseCount)
const varianceCapped = computed(() => varianceMeta.value.orderCount > varianceMeta.value.recentOrderCount)

// 投产准备清单只在打开页签时查
const readyList = ref([])
const readyListLoading = ref(false)
const readyListError = ref('')
const onlyOpen = ref(true)
const rt = usePaged(readyList, { match: textMatch('moNo', 'factoryName', 'fgName', 'fgCode'), extra: (r) => !onlyOpen.value || r.openCount > 0 })
const openText = (row) => row.checks.filter((c) => !c.ok).map((c) => c.title).join('、')
async function loadReadyList() {
  readyListLoading.value = true
  readyListError.value = ''
  try {
    readyList.value = await http.get('/mfg-orders/readiness/open')
  } catch (e) {
    readyListError.value = e.message
  } finally {
    readyListLoading.value = false
  }
}
watch(tab, (v) => { if (v === 'readiness') loadReadyList() }, { immediate: true })
const canCreate = computed(() => auth.hasAny('ADMIN', 'PRODUCTION'))
const canOperate = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'WAREHOUSE'))
const canCancel = computed(() => auth.hasAny('ADMIN', 'PRODUCTION'))
const canReview = computed(() => auth.hasAny('ADMIN', 'PRODUCTION'))
// 寄存仓损耗、整批报废是质量决定
const canJudge = computed(() => auth.hasAny('QA', 'QSO'))
const open = (mo) => mo.status === 'PLANNED' || mo.status === 'ISSUED'
// 分批完工：有批次入库了，还没有结束
const partlyDone = (mo) => mo.status === 'ISSUED' && mo.outputs.length > 0
const exceptions = ref()
const approvals = ref()
const reworks = ref()
// 返工单里要返工的那批成品
const isReworked = (r) => detail.data?.mo.rework && r.itemId === detail.data.mo.fgItemId
const feePane = ref()

const create = reactive({ visible: false, saving: false, factoryId: null, fgItemId: null, stage: 'WHOLE', plannedQty: null, plannedDate: today(), autoDate: today() })
const detail = reactive({ visible: false, saving: false, mode: 'view', data: null, trail: null, ready: null, loadedAt: 0 })
const sup = reactive({ visible: false, saving: false, moId: null, moNo: '', items: [], itemId: null, qty: null, reason: '' })
const ret = reactive({ visible: false, saving: false, moId: null, moNo: '', picks: [], pickKey: '', batchId: null, warehouseId: null, maxQty: null, qty: null, reason: '', oemWarehouseName: '', keep: false, own: false })
// 用的是上一张单留下的余料，本来就在受托厂
const retAtFactory = computed(() => !!ret.oemWarehouseName && ret.picks.find((p) => p.key === ret.pickKey)?.warehouseName === ret.oemWarehouseName)
const done = reactive({
  visible: false, saving: false, mo: null, report: null, receivedQty: undefined, receivedNote: '', actualQty: null, mfgDate: today(), extBatchNo: '',
  warehouseId: null, oemReleased: false, balanceNote: '', ext: [], left: [], used: [], requirements: [], before: 0, more: false, problems: [], returned: false, diffNote: '', mfgDateNote: '', firstStepOn: null, lastStepOn: null
})

const bulkOrder = computed(() => detail.data?.mo.stage === 'BULK')
const doneBulk = computed(() => done.mo?.stage === 'BULK')
// 选的成品用哪个料体：几个规格共用主规格的
const createFg = computed(() => rd.item(create.fgItemId))
const createBulk = computed(() => createFg.value && rd.bulks.value.find((b) => b.bulkOfItemId === (createFg.value.mainItemId || createFg.value.id)))
// 料体和件数按净含量折算，写出来免得算错
const bulkHint = computed(() => {
  const net = Number(createFg.value?.netG)
  if (create.stage === 'WHOLE' || !createBulk.value || !(create.plannedQty > 0) || !(net > 0)) return ''
  const grams = /^(kg|千克|公斤)$/i.test(createBulk.value.unit) ? 1000 : 1
  return create.stage === 'BULK'
    ? `按净含量 ${fmtQty(net)} g 算，能灌 ${createFg.value.name} 约 ${fmtQty(Math.floor(create.plannedQty * grams / net + 1e-9))} 件。`
    : `按净含量 ${fmtQty(net)} g 算，要用 ${createBulk.value.name} ${fmtQty(create.plannedQty * net / grams)} ${createBulk.value.unit}。`
})
const factory = computed(() => rd.s.partners.find((p) => p.id === create.factoryId))
const factoryMarks = computed(() => [factory.value?.licenseEyeCare && '眼部护肤类', factory.value?.licenseChildCare && '儿童护肤类'].filter(Boolean).join('、'))
// 生产方登记的周期和起订量，只提醒。没动过计划日期时跟着周期走
const terms = useSupplyTerms()
const madeItem = computed(() => (create.stage === 'BULK' ? createBulk.value : createFg.value))
const term = computed(() => terms.of(create.factoryId, madeItem.value?.id))
watch(() => create.visible && madeItem.value?.id, (id) => { if (id) terms.load([id]) })
watch(() => arrivalOf(term.value), (d) => {
  if (create.visible && create.plannedDate === create.autoDate) create.plannedDate = create.autoDate = d || today()
})
const termNote = computed(() => {
  if (!term.value) return null
  const lot = lotNote(create.plannedQty, term.value, madeItem.value?.unit)
  const earliest = arrivalOf(term.value)
  const early = earliest && create.plannedDate && create.plannedDate < earliest
  const parts = [lot && `数量${lot}`, early ? `计划日期早于按生产周期 ${term.value.leadDays} 天算的 ${earliest}` : earliest && `生产周期 ${term.value.leadDays} 天，最快 ${earliest} 完工入库`].filter(Boolean)
  return parts.length ? { warn: !!(lot || early), text: parts.join('；') } : null
})
// 投产准备：选了生产方和成品就把下单、发料、放行各步会核对的前提一次列出来，不能下单的不让保存
const ready = ref(null)
const readyLoading = ref(false)
const readyFailed = ref(false)
const readyReq = latestOnly()
watch(() => [create.visible, create.factoryId, create.fgItemId, create.stage], async ([visible, factoryId, fgItemId, stage]) => {
  const current = readyReq()
  ready.value = null
  readyFailed.value = false
  readyLoading.value = false
  if (!visible || !factoryId || !fgItemId) return
  readyLoading.value = true
  try {
    const r = await http.get('/mfg-orders/readiness', { params: { factoryId, fgItemId, stage }, silent: true })
    if (current()) ready.value = r
  } catch {
    // 核对失败不挡下单，后端保存时还会再核对
    if (current()) readyFailed.value = true
  } finally {
    if (current()) readyLoading.value = false
  }
})
const issueBlocked = computed(() => detail.ready?.gate === 'ISSUE')
const shortage = computed(() => (detail.data?.requirements || []).some((r) => Number(r.shortQty) > 0))
// 没有申报留样时，入库数量随实际产量变化，直到用户手工修改。
const receivedQty = computed({
  get: () => done.receivedQty === undefined ? done.actualQty : done.receivedQty,
  set: (value) => { done.receivedQty = value ?? null }
})
const doneWarehouses = computed(() => rd.s.warehouses.filter((w) => w.kind === 'OWN' || (w.kind === 'OEM' && w.partnerId === done.mo?.factoryId)))
// 分批完工的按各批合计看；还有后续批次时只看有没有超出上限
const outOfRange = computed(() => {
  if (!done.mo || !done.actualQty) return false
  const r = (done.before + done.actualQty) / Number(done.mo.plannedQty)
  return (!done.more && r < 0.95) || r > 1.02
})
// 这一批的用料明显少于按实际产量算的理论用量：漏登补料，或确实少用
const fewIssued = computed(() => {
  if (!done.mo || !done.actualQty) return []
  const ratio = done.actualQty / Number(done.mo.plannedQty)
  const sum = (rows, id, key) => rows.filter((l) => l.itemId === id).reduce((s, l) => s + (l[key] || 0), 0)
  return done.requirements.filter((r) => r.supplyMode === 'BRAND' && Number(r.issuedQty) > 0).filter((r) => {
    const have = done.more ? sum(done.used, r.itemId, 'qty') : r.picks.reduce((s, p) => s + Number(p.qty), 0) - sum(done.left, r.itemId, 'qty')
    return have < Number(r.requiredQty) * ratio * 0.95
  }).map((r) => r.itemName)
})
watch(() => [done.more, done.actualQty], () => {
  if (!(done.actualQty > 0)) return
  const share = done.actualQty / Number(done.mo.plannedQty)
  if (done.more) suggestUsed(done.used, done.requirements, share)
  // 受托厂申报过的以申报为准
  if ((done.more || done.before) && !done.report) rescaleExt(done.ext, done.requirements, share)
})
const balanceReason = computed(() => [
  outOfRange.value && `${done.before ? '各批合计的' : ''}实际产量超出计划的 95%–102%`,
  fewIssued.value.length && `${fewIssued.value.join('、')} ${done.more ? '这一批的用料' : '净发料'}少于理论用量的 95%`
].filter(Boolean).join('；'))
const earlyMfg = computed(() => !!done.mo?.issuedOn && !!done.mfgDate && done.mfgDate < done.mo.issuedOn)
// 自产的按批记录核对：生产日期应该在第一道和最后一道工序之间
const offRecord = computed(() => !!done.firstStepOn && !!done.mfgDate && (done.mfgDate < done.firstStepOn || done.mfgDate > done.lastStepOn))
// 和受托厂申报对不上的项，要写原因
const reportDiffs = computed(() => {
  const r = done.report
  if (!r) return []
  return [
    Number(r.actualQty) !== Number(done.actualQty) && '实际产量',
    r.mfgDate !== done.mfgDate && '生产日期',
    (r.extBatchNo || '').trim() !== (done.extBatchNo || '').trim() && '成品批号',
    !sameExt(r.materials, extMaterials(done.ext)) && '代采批号和用量',
    r.moreBatches !== done.more ? '有没有后续批次'
      : done.more ? !sameLeftovers(r.used, leftovers(done.used)) && '这一批的用料'
        : !sameLeftovers(r.leftovers, leftovers(done.left)) && '留厂余料'
  ].filter(Boolean)
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const [os, ef, cs, vs] = await Promise.all([
      http.get('/mfg-orders'),
      http.get('/analytics/production-efficiency'),
      auth.canSeeFormula() ? http.get('/mfg-orders/oem-consignment') : [],
      auth.canSeeFormula() ? http.get('/mfg-orders/material-variance') : { rows: [], orderCount: 0, recentOrderCount: 0, overuseCount: 0 }
    ])
    orders.value = os
    eff.value = ef
    consignment.value = cs
    variances.value = vs.rows
    varianceMeta.value = { orderCount: vs.orderCount, recentOrderCount: vs.recentOrderCount, overuseCount: vs.overuseCount }
  } catch (e) {
    loadError.value = e.message
  } finally {
    loading.value = false
  }
}

function openCreate() {
  Object.assign(create, { visible: true, factoryId: null, fgItemId: null, stage: 'WHOLE', plannedQty: null, plannedDate: today(), autoDate: today() })
}

async function submitCreate() {
  if (!create.factoryId || !create.fgItemId || !(create.plannedQty > 0)) return ElMessage.warning('请选择生产方、成品并填写计划数量')
  create.saving = true
  try {
    const mo = await http.post('/mfg-orders', {
      factoryId: create.factoryId, fgItemId: create.fgItemId, stage: create.stage, plannedQty: create.plannedQty, plannedDate: create.plannedDate
    })
    if (mo.approvalStatus === 'PENDING') ElMessage.warning(`${mo.moNo} 已保存，等另一位同事审批后受托厂才能看到`)
    else ElMessage.success(`已保存 ${mo.moNo}`)
    create.visible = false
    approvals.value?.load()
    load()
  } finally {
    create.saving = false
  }
}

async function cancelOrder(row) {
  const issued = row.status === 'ISSUED'
  let reason
  try {
    reason = (await ElMessageBox.prompt(
      issued ? '已发的物料会退回原批次和原仓库，请确认实物已退回。已开工的单子不能取消，要登记偏差。' : '取消后不能恢复，单据和记录都会保留。',
      `取消 ${row.moNo}`,
      { inputPlaceholder: '取消原因', confirmButtonText: issued ? '退回物料并取消' : '取消这张单', cancelButtonText: '不取消', inputValidator: (v) => !!v?.trim() || '请填写取消原因' }
    )).value
  } catch {
    return
  }
  await http.post(`/mfg-orders/${row.id}/cancel`, { reason })
  ElMessage.success(issued ? '已取消，物料已退回' : '已取消')
  reworks.value?.load()
  approvals.value?.load()
  load()
}

const detailReq = latestOnly()
async function openDetail(row, mode = 'view') {
  const current = detailReq()
  Object.assign(detail, { visible: true, mode, data: null, trail: null, ready: null })
  const unfinished = open(row)
  const [d, trail, ready] = await Promise.all([
    http.get(`/mfg-orders/${row.id}`), row.moType === 'OEM' ? http.get(`/mfg-orders/${row.id}/oem`) : null,
    unfinished ? http.get(`/mfg-orders/${row.id}/readiness`, { silent: true }).catch(() => null) : null, rd.ready()
  ])
  if (!current()) return
  detail.data = d
  detail.trail = trail
  detail.ready = ready
  detail.loadedAt = Date.now()
}

function reloadDetail() {
  approvals.value?.load()
  load()
  return openDetail(detail.data.mo, detail.mode)
}

function onDecided() {
  load()
  if (detail.visible && detail.data) openDetail(detail.data.mo, detail.mode)
}

// 没完工的委托单，承诺的交期晚于计划或者已经过了
const promiseLate = (mo) => open(mo) && !!mo.promisedDate && (mo.promisedDate > mo.plannedDate || mo.promisedDate < today())

// 没批准和取消的委托单不能给受托厂，不打印
const printable = (mo) => mo.moType === 'OEM' && mo.approvalStatus !== 'PENDING' && mo.status !== 'CANCELLED'
const printOrder = (mo) => window.open(`/mo-print?id=${mo.id}`, '_blank')

// 加量以后，品牌供料还没按新数量发够
const needTopUp = computed(() => detail.data?.mo.status === 'ISSUED' && detail.data.mo.revisionNo > 1
  && detail.data.requirements.some((r) => r.supplyMode === 'BRAND' && Number(r.issuedQty) < Number(r.requiredQty)))
async function topUp() {
  detail.saving = true
  try {
    await http.post(`/mfg-orders/${detail.data.mo.id}/top-up`)
    ElMessage.success('已按新的计划数量补发')
    await reloadDetail()
  } finally {
    detail.saving = false
  }
}

async function finishOrder(d) {
  let note
  try {
    note = (await ElMessageBox.prompt(
      `计划 ${fmtQty(d.mo.plannedQty)}，已完工 ${fmtQty(d.mo.actualQty)}，剩下的不再生产。${d.oemWarehouseName ? '没用完的料记成留在受托厂的余料，下一张委托单先用；报废、丢失的请质量部门先登记损耗。' : '没用完的料请先做余料退库。'}结束后不能恢复。`,
      `结束 ${d.mo.moNo}`,
      { inputPlaceholder: '为什么不再生产，如：后续改由新配方生产', confirmButtonText: '结束委托单', cancelButtonText: '不结束', inputValidator: (v) => !!v?.trim() || '请填写原因' }
    )).value
  } catch {
    return
  }
  await http.post(`/mfg-orders/${d.mo.id}/finish`, { note })
  ElMessage.success(`${d.mo.moNo} 已结束`)
  reloadDetail()
}

function openSupplement(d) {
  // 返工单从成品配方里选要换的包材；被返工的成品本身不能补
  const brandItems = d.mo.rework ? d.reworkMaterials : (d.requirements || []).filter((r) => r.supplyMode === 'BRAND')
  if (!brandItems.length) return ElMessage.warning('该生产单没有品牌供料物料，无需补料')
  Object.assign(sup, {
    visible: true, saving: false, moId: d.mo.id, moNo: d.mo.moNo, items: brandItems,
    itemId: brandItems[0].itemId, qty: null, reason: ''
  })
}

async function openSupplementFromRow(row) {
  const d = await http.get(`/mfg-orders/${row.id}`)
  openSupplement(d)
}

async function submitSupplement() {
  if (!sup.itemId || !(sup.qty > 0)) return ElMessage.warning('请选择物料并填写补料数量')
  if (!sup.reason.trim()) return ElMessage.warning('请填写补料原因')
  sup.saving = true
  try {
    const updated = await http.post(`/mfg-orders/${sup.moId}/supplement`, {
      itemId: sup.itemId, qty: sup.qty, reason: sup.reason
    })
    ElMessage.success('补料已完成')
    sup.visible = false
    if (detail.visible && detail.data?.mo.id === sup.moId) detail.data = updated
    load()
  } finally {
    sup.saving = false
  }
}

function openReturn(d) {
  const picks = []
  for (const r of (d.requirements || [])) {
    if (r.supplyMode !== 'BRAND') continue
    for (const p of (r.picks || [])) {
      if (Number(p.qty) > 0) {
        picks.push({
          key: `${p.batchId}-${p.warehouseId}`,
          batchId: p.batchId,
          warehouseId: p.warehouseId,
          batchNo: p.batchNo,
          warehouseName: p.warehouseName,
          itemName: r.itemName,
          unit: r.unit,
          qty: Number(p.qty)
        })
      }
    }
  }
  if (!picks.length) return ElMessage.warning('该生产单当前没有可退库的已发物料')
  const first = picks[0]
  Object.assign(ret, {
    visible: true, saving: false, moId: d.mo.id, moNo: d.mo.moNo, picks,
    pickKey: first.key, batchId: first.batchId, warehouseId: first.warehouseId,
    maxQty: first.qty, qty: first.qty, reason: '', oemWarehouseName: d.oemWarehouseName || '', keep: false, own: d.mo.moType === 'OWN'
  })
}

async function openReturnFromRow(row) {
  const d = await http.get(`/mfg-orders/${row.id}`)
  openReturn(d)
}

function onRetPickChange(key) {
  const p = ret.picks.find((x) => x.key === key)
  if (p) {
    ret.batchId = p.batchId
    ret.warehouseId = p.warehouseId
    ret.maxQty = p.qty
    ret.qty = p.qty
  }
}

async function submitReturn() {
  if (!ret.batchId || !ret.warehouseId || !(ret.qty > 0)) return ElMessage.warning('请选择退库批次并填写数量')
  if (!ret.reason.trim()) return ElMessage.warning('请填写退库原因')
  ret.saving = true
  try {
    const updated = await http.post(`/mfg-orders/${ret.moId}/return-material`, {
      batchId: ret.batchId, warehouseId: ret.warehouseId, qty: ret.qty, reason: ret.reason, keepAtFactory: ret.keep || retAtFactory.value
    })
    ElMessage.success(ret.own ? '已申请退库，等质量部门确认' : ret.keep || retAtFactory.value ? '余料已留在受托厂，下一张单先用' : '余料已退回原仓')
    ret.visible = false
    if (detail.visible && detail.data?.mo.id === ret.moId) detail.data = updated
    load()
  } finally {
    ret.saving = false
  }
}

async function returnReport() {
  let note
  try {
    note = (await ElMessageBox.prompt('写明退回原因，受托厂会在门户里看到并修改后重报。', '退回受托厂申报', {
      inputPlaceholder: '如：出厂检验报告编号与附件不符', confirmButtonText: '退回申报', cancelButtonText: '取消',
      inputValidator: (v) => !!v?.trim() || '请写明退回原因'
    })).value
  } catch {
    return
  }
  detail.trail = await http.post(`/mfg-orders/${detail.data.mo.id}/oem/return`, { note })
  ElMessage.success('已退回，等待受托厂重新申报')
  load()
}

async function submitIssue() {
  detail.saving = true
  try {
    await http.post(`/mfg-orders/${detail.data.mo.id}/issue`)
    ElMessage.success('已按先到期先出发料')
    detail.visible = false
    load()
  } finally {
    detail.saving = false
  }
}

const completeReq = latestOnly()

async function openComplete(row) {
  const current = completeReq()
  const [d, trail, rec] = await Promise.all([
    http.get(`/mfg-orders/${row.id}`), row.moType === 'OEM' ? http.get(`/mfg-orders/${row.id}/oem`) : null,
    row.moType === 'OWN' ? http.get(`/mes/records/${row.id}`) : null, rd.ready()
  ])
  // 弹窗是响应回来才打开的，这之前可能又点了另一张单：以最后点的为准
  if (!current()) return
  const own = rd.s.warehouses.find((w) => w.kind === 'OWN')
  // 受托厂已在门户申报的，用申报数据预填，品牌方核对即可
  const rep = trail?.reports.find((r) => r.status === 'SUBMITTED') || null
  const before = Number(d.mo.actualQty || 0)
  const qty = Number(rep?.actualQty ?? (Math.max(Number(d.mo.plannedQty) - before, 0) || d.mo.plannedQty))
  const share = qty / Number(d.mo.plannedQty)
  const more = !!rep?.moreBatches
  const used = usedRows(d.requirements, rep?.used)
  Object.assign(done, {
    visible: true, mo: d.mo, report: rep, before, more, used, requirements: d.requirements,
    receivedQty: rep?.oemRetainQty == null ? undefined : Number((rep.actualQty - rep.oemRetainQty).toFixed(4)),
    receivedNote: rep?.oemRetainQty == null ? '' : `受托厂留样 ${fmtQty(rep.oemRetainQty)}${d.mo.stage === 'BULK' ? ` ${d.mo.unit}` : ''}`,
    actualQty: qty, mfgDate: rep?.mfgDate || rec?.firstStepOn || today(), firstStepOn: rec?.firstStepOn ?? null, lastStepOn: rec?.lastStepOn ?? null, extBatchNo: rep?.extBatchNo || '',
    warehouseId: own?.id || null, oemReleased: !!rep, balanceNote: rep?.balanceNote || '',
    ext: extRows(d.requirements, rep?.materials, share), left: d.oemWarehouseName ? leftoverRows(d.requirements, rep?.leftovers) : [], diffNote: '', mfgDateNote: rep?.mfgDateNote || '',
    problems: d.factoryProblems,
    returned: !rep && !!trail?.reports.some((r) => r.status === 'RETURNED')
  })
}

async function submitComplete() {
  if (done.mo.moType === 'OEM' && !done.oemReleased) return ElMessage.warning('委托生产须在受托厂出厂放行后才能入库')
  const problem = extProblem(done.ext)
  if (problem) return ElMessage.warning(problem)
  if (offRecord.value && !done.mfgDateNote.trim()) return ElMessage.warning('生产日期和批生产记录对不上，请核对日期或填写说明')
  if (earlyMfg.value && !done.mfgDateNote.trim()) return ElMessage.warning('生产日期早于发料日期，请核对日期或填写说明')
  const noUse = done.more ? missingUsed(done.used) : []
  if (noUse.length) return ElMessage.warning(`请填写这一批用了多少：${noUse.join('、')}`)
  if ((outOfRange.value || fewIssued.value.length) && !done.balanceNote.trim()) return ElMessage.warning('请填写物料平衡说明')
  if (reportDiffs.value.length && !done.diffNote.trim()) return ElMessage.warning('登记内容和受托厂申报不一致，请写明原因')
  done.saving = true
  try {
    const mo = await http.post(`/mfg-orders/${done.mo.id}/complete`, {
      receivedQty: receivedQty.value, receivedNote: done.receivedNote,
      actualQty: done.actualQty, mfgDate: done.mfgDate, extBatchNo: done.extBatchNo, warehouseId: done.warehouseId,
      oemReleased: done.oemReleased, balanceNote: done.balanceNote,
      extMaterials: extMaterials(done.ext), diffNote: reportDiffs.value.length ? done.diffNote : null, mfgDateNote: earlyMfg.value || offRecord.value ? done.mfgDateNote : null,
      moreBatches: done.more, leftovers: done.more ? [] : leftovers(done.left), used: done.more ? leftovers(done.used) : []
    })
    ElMessage.success(`${doneBulk.value ? '半成品' : '成品'}批次 ${mo.outputs[mo.outputs.length - 1].batchNo} 已入库，${doneBulk.value ? '待检验放行' : '待上市放行'}`)
    done.visible = false
    load()
  } finally {
    done.saving = false
  }
}

const canSetFee = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'FINANCE'))
const fee = reactive({ visible: false, saving: false, mo: null, unitFee: undefined, taxRate: 13, reason: '' })
function openFee(row) {
  Object.assign(fee, {
    visible: true, saving: false, mo: row,
    unitFee: row.processingUnitFee != null ? Number(row.processingUnitFee) : undefined,
    taxRate: row.processingTaxRate != null ? Number(row.processingTaxRate) : 13,
    reason: ''
  })
}
async function submitFee() {
  if (!(fee.unitFee > 0)) return ElMessage.warning('请填写大于 0 的单位加工费')
  fee.saving = true
  try {
    const r = await http.post(`/mfg-orders/${fee.mo.id}/processing-fee`, {
      processingUnitFee: fee.unitFee, processingTaxRate: fee.taxRate, reason: fee.reason
    })
    ElMessage.success(r.change ? '改高加工费要另一位同事签批，已提交申请，签批前仍按原加工费' : '委外加工费已保存')
    fee.visible = false
    feePane.value?.load()
    load()
  } finally { fee.saving = false }
}

const record = ref()
const workbench = ref()
function openOrderById(moId) {
  const mo = orders.value.find((x) => x.id === moId)
  if (mo) openDetail(mo)
}
function onBatchRecordChanged() {
  workbench.value?.load()
}
// 退料确认后领料明细和批记录（还差什么）都会变
function onReturnDecided(d) {
  if (detail.visible && detail.data?.mo.id === d.mo.id) {
    detail.data = d
    record.value?.load()
  }
  load()
}

function onException(d) {
  if (detail.visible && detail.data?.mo.id === d.mo.id) Object.assign(detail, { data: d, ready: open(d.mo) ? detail.ready : null })
  load()
}

onMounted(async () => {
  loadOwn()
  await Promise.all([load(), rd.load()])
  // 从总览待办进来的，直接打开那张单
  const mo = orders.value.find((x) => x.id === Number(route.query.mo))
  if (mo) openDetail(mo)
})
</script>

<style scoped>
.late { color: var(--el-color-danger); }
.expand { padding: 4px 16px; }
.cap-hint { margin: 8px 16px 0; }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.kpi-card { padding: 14px 16px; border-radius: 14px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; }
.kpi-card.warn { border-color: var(--el-color-danger-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
.ana-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(360px, 1fr)); gap: 14px; }
.sec { margin: 20px 0 10px; font-size: 14px; }
.tl { padding-left: 4px; }
.report { padding: 12px 14px; margin-top: 10px; border-radius: 14px; display: grid; gap: 4px; }
.report-h { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
</style>
