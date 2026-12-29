<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>委托生产协同</h2>
        <p>{{ auth.user?.partnerName }}：这里列出品牌方委托给本厂的生产单。请及时回传接单、排产和生产进度；生产完成、出厂检验合格后提交完工申报，品牌方核对后入库。</p>
      </div>
      <div class="toolbar">
        <el-input v-if="tab === 'active' || tab === 'done'" v-model="keyword" size="default" placeholder="搜索委托单号、成品名称" clearable style="width:220px" />
        <el-button :loading="loader.loading.value" @click="load">刷新</el-button>
      </div>
    </div>

    <div class="kpi-grid">
      <div class="kpi-card" @click="tab = 'active'">
        <div class="kpi-label">进行中委托单</div>
        <div class="kpi-val mono">{{ active.length }} <span class="kpi-unit">/ {{ orders.length }}</span></div>
        <div class="kpi-sub">已结束 {{ finished.length }} 单</div>
      </div>
      <div class="kpi-card" :class="{ warn: unconfirmedCount > 0 }" @click="tab = 'active'">
        <div class="kpi-label">待确认接单</div>
        <div class="kpi-val mono">{{ unconfirmedCount }}</div>
        <div class="kpi-sub">新委托单和品牌方改过的单子</div>
      </div>
      <div class="kpi-card" :class="{ warn: pendingReviewCount > 0 }" @click="tab = 'active'">
        <div class="kpi-label">完工申报待核对</div>
        <div class="kpi-val mono">{{ pendingReviewCount }}</div>
        <div class="kpi-sub">已提交品牌方等待核对入库</div>
      </div>
      <div class="kpi-card" :class="{ warn: pendingStatementCount > 0 }" @click="tab = 'statements'">
        <div class="kpi-label">待确认委外对账单</div>
        <div class="kpi-val mono">{{ pendingStatementCount }}</div>
        <div class="kpi-sub">共 {{ statements.length }} 张加工费对账单</div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane :label="`进行中（${active.length}）`" name="active" />
      <el-tab-pane :label="`已结束（${finished.length}）`" name="done" />
      <el-tab-pane :label="`委外对账（${statements.length}）`" name="statements" />
      <el-tab-pane v-if="returns.length || charges.length" :label="`退回和扣款${returnTodo ? `（${returnTodo} 项待办）` : ''}`" name="returns" />
      <el-tab-pane :label="`物料验收标准${specsToAck ? `（${specsToAck} 份待确认）` : `（${specs.length}）`}`" name="specs" />
      <el-tab-pane :label="`物料验收结果${resultsToAck.length ? `（${resultsToAck.length} 批待确认）` : `（${results.length}）`}`" name="results" />
      <el-tab-pane :label="`来料和料账${materialTodo ? `（${materialTodo} 项待办）` : ''}`" name="materials" />
      <el-tab-pane label="合同·首件·发运·整改" name="collab" />
    </el-tabs>

    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <template v-else-if="tab === 'specs'">
      <p class="muted small">品牌方提供给本厂的原料、包材（品牌供料）的验收标准和原料成分，按在做的委托单列出。请按标准做来料验收，收到后点“确认收到”；品牌方修订标准后要重新确认。</p>
      <el-empty v-if="!specs.length && !loader.loading.value" description="在做的委托单没有品牌方提供的物料" />
      <div v-else class="cards">
        <section v-for="m in specs" :key="m.itemId" class="order glass">
          <header class="oh">
            <div>
              <div class="mono muted small">{{ m.itemCode }} · {{ m.itemTypeLabel }} · 委托单 {{ m.moNos.join('、') }}</div>
              <h3>{{ m.itemName }}</h3>
              <div v-if="m.inci || m.casNo" class="small">成分：{{ m.inci || '—' }}<span v-if="m.casNo" class="mono muted">（CAS {{ m.casNo }}）</span></div>
              <div v-else-if="m.compositionMissing" class="small muted">成分：品牌方还没有登记，请向品牌方索取</div>
            </div>
            <div class="tags">
              <span v-if="m.specNo" class="mono muted small">{{ m.specNo }} 第 {{ m.specVersion }} 版</span>
              <el-tag :type="ACK_TAG[m.state]" size="small" disable-transitions>{{ m.state === 'NO_SPEC' ? '品牌方还没有提供标准' : m.stateLabel }}</el-tag>
            </div>
          </header>
          <template v-if="m.specId">
            <el-table :data="m.lines" size="small" scrollbar-tabindex="0">
              <el-table-column prop="name" label="项目" min-width="110" />
              <el-table-column label="方法" min-width="110"><template #default="{ row }">{{ row.method || '—' }}</template></el-table-column>
              <el-table-column label="限度" min-width="110"><template #default="{ row }">{{ row.limitText || '—' }}</template></el-table-column>
              <el-table-column label="判定标准" min-width="140"><template #default="{ row }">{{ row.criteria || '—' }}</template></el-table-column>
            </el-table>
            <p v-if="m.samplingPlan" class="small" style="margin:0">取样要求：{{ m.samplingPlan }}</p>
            <footer class="toolbar">
              <el-button v-if="m.state !== 'ACKED'" type="primary" size="small" :loading="ackingId === m.specId" @click="ackSpec(m)">确认收到第 {{ m.specVersion }} 版</el-button>
              <span v-else class="muted small">{{ m.ackedBy }} 于 {{ fmtTime(m.ackedAt) }} 确认收到</span>
              <span v-if="m.state === 'OUTDATED'" class="muted small">品牌方已修订标准，之前确认的是旧版</span>
            </footer>
          </template>
          <p v-else class="muted small" style="margin:0">品牌方还没有为这个物料制定验收标准，有疑问请联系品牌方质量部。</p>
        </section>
      </div>
    </template>
    <template v-else-if="tab === 'results'">
      <p class="muted small">品牌方发给本厂的每一批原料、包材的检验放行结论和检验结果。请和到货批号核对，收到后点“确认收到结果”；有疑问请联系品牌方质量部。</p>
      <div v-if="resultsToAck.length > 1" class="toolbar"><el-button type="primary" size="small" :loading="ackingResult === 'all'" @click="ackResults(resultsToAck, 'all')">确认收到全部 {{ resultsToAck.length }} 批的结果</el-button></div>
      <el-empty v-if="!results.length && !loader.loading.value" description="还没有发给本厂的品牌供料" />
      <div v-else class="cards">
        <section v-for="r in results" :key="r.batchId" class="order glass">
          <header class="oh">
            <div>
              <div class="mono muted small">{{ r.itemCode }} · {{ r.itemTypeLabel }} · 委托单 {{ r.moNos.join('、') }}</div>
              <h3>{{ r.itemName }}</h3>
              <div class="small">批号 <span class="mono">{{ r.batchNo }}</span><template v-if="r.extBatchNo">（原厂批号 <span class="mono">{{ r.extBatchNo }}</span>）</template> · {{ fmtQty(r.qty) }} {{ r.unit }}<template v-if="r.itemTypeLabel === '半成品'"> · 配制日期 {{ r.mfgDate }} · 使用期限至 {{ r.expDate }}</template><template v-else-if="r.expDate"> · 有效期至 {{ r.expDate }}</template></div>
              <div class="small">{{ r.releasedOn ? `${r.releasedOn} 检验合格放行，报告 ${r.reportNo || '—'}` : '没有放行记录，请联系品牌方质量部' }}</div>
            </div>
            <div class="tags"><el-tag :type="r.acked ? 'success' : 'warning'" size="small" disable-transitions>{{ r.acked ? '已确认' : '待确认' }}</el-tag></div>
          </header>
          <MaterialResultLines :row="r" />
          <footer class="toolbar">
            <el-button v-if="!r.acked" type="primary" size="small" :loading="ackingResult === r.batchId" @click="ackResults([r], r.batchId)">确认收到结果</el-button>
            <span v-else class="muted small">{{ r.receiver }} 于 {{ fmtTime(r.ackedAt) }} 确认收到（{{ r.ackMethodLabel }}）</span>
          </footer>
        </section>
      </div>
    </template>
    <PortalReturns v-else-if="tab === 'returns'" :returns="returns" :charges="charges" @changed="load" />
    <PortalMaterials v-else-if="tab === 'materials' && materials" :data="materials" @update="(d) => { materials = d }" />
    <OemPortalV112Pane v-else-if="tab === 'collab'" :active-orders="active" />
    <template v-else-if="tab === 'statements'">
      <el-empty v-if="!statements.length && !loader.loading.value" description="还没有委外加工费对账单" />
      <div v-else class="cards">
        <section v-for="s in statements" :key="s.id" class="order glass">
          <header class="oh">
            <div>
              <div class="mono muted small">{{ s.statementNo }} · 截止 {{ s.periodTo }} · 到期 {{ s.dueDate }}</div>
              <h3>合计 <span class="mono">{{ fmtMoney(s.totalAmount) }}</span> <span class="muted small">（已结 {{ fmtMoney(s.paidAmount) }}）</span></h3>
            </div>
            <div class="tags">
              <StatusTag :status="s.status" :label="s.statusLabel" />
            </div>
          </header>
          <el-table :data="s.lines" size="small">
            <el-table-column prop="poNo" label="委托单号" width="150" />
            <el-table-column label="产出批号" width="150"><template #default="{ row }">{{ row.batchNo || '—' }}</template></el-table-column>
            <el-table-column label="成品" min-width="140"><template #default="{ row }">{{ row.itemName }}<div v-if="row.returnNo" class="small">退货冲减 {{ row.returnNo }}</div><div v-if="row.chargeNo" class="small">{{ row.chargeLabel }} {{ row.chargeNo }}</div><div v-if="row.feeNo" class="small">{{ row.feeNote }} {{ row.feeNo }}</div></template></el-table-column>
            <el-table-column label="数量" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.qty) }}</span></template></el-table-column>
            <el-table-column label="加工费" width="95" align="right"><template #default="{ row }"><span class="mono">¥{{ fmtQty(row.unitPrice) }}</span></template></el-table-column>
            <el-table-column label="税率" width="75" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.taxRate) }}%</span></template></el-table-column>
            <el-table-column label="含税金额" width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtMoney(row.amount) }}</span></template></el-table-column>
          </el-table>
          <footer class="toolbar" style="margin-top:8px">
            <el-button v-if="s.status === 'SENT'" type="primary" size="small" @click="confirmStatement(s)">确认对账</el-button>
            <el-button v-if="s.status === 'SENT'" size="small" @click="disputeStatement(s)">提出异议</el-button>
            <el-button v-if="s.status === 'CONFIRMED'" type="primary" size="small" @click="openStInvoice(s)">登记加工费发票</el-button>
            <span v-if="s.invoiceNo" class="muted small mono">发票：{{ s.invoiceNo }}（{{ s.invoiceDate }}）</span>
          </footer>
        </section>
      </div>
    </template>
    <el-empty v-else-if="!shown.length && !loader.loading.value" :description="tab === 'active' ? '目前没有进行中的委托单' : '还没有已结束的委托单'" />

    <div v-else class="cards">
      <section v-for="o in shown" :key="o.id" class="order glass">
        <header class="oh">
          <div>
            <div class="mono muted small">{{ o.moNo }}</div>
            <h3>{{ o.fgName }} <span class="mono">× {{ fmtQty(o.plannedQty) }}{{ o.workStage === 'BULK' ? ` ${o.unit}` : '' }}</span></h3>
            <div v-if="o.workStage !== 'WHOLE'" class="small">本厂做：<b>{{ o.workLabel }}</b><template v-if="o.workStage === 'BULK'">，用于 {{ o.productName }}</template></div>
            <div v-if="o.doneQty && !isClosed(o)" class="small">已完工入库 <b class="mono">{{ fmtQty(o.doneQty) }}</b>，还有后续批次</div>
            <div class="muted small">第 {{ o.revisionNo }} 版 · 计划完工 {{ o.plannedDate || '—' }}<template v-if="o.promiseDate"> · 本厂承诺交期 <b>{{ o.promiseDate }}</b><template v-if="o.firstPromiseDate !== o.promiseDate">（第一次承诺 {{ o.firstPromiseDate }}）</template></template></div>
          </div>
          <div class="tags">
            <StatusTag :status="o.status" :label="o.status === 'PLANNED' ? '待品牌方发料' : o.statusLabel" />
            <el-tag v-if="!isClosed(o) && o.replyState !== 'CONFIRMED'" :type="o.replyState === 'DISPUTED' ? 'danger' : 'warning'" size="small" disable-transitions>{{ o.replyStateLabel }}</el-tag>
            <el-tag v-if="!isClosed(o) && o.promisePassed && !latestSubmitted(o)" type="danger" size="small" disable-transitions>承诺交期已过</el-tag>
            <el-tag v-if="o.rework" type="warning" size="small" disable-transitions>返工</el-tag>
            <el-tag v-if="o.stage" type="info" size="small" disable-transitions>{{ o.stageLabel }}</el-tag>
            <StatusTag v-if="latestReport(o)" :status="latestReport(o).status" :label="`申报${latestReport(o).statusLabel}`" />
          </div>
        </header>

        <div v-for="st in o.recallStops" :key="st.recallId" class="stop">
          <el-alert type="error" :closable="false" show-icon :title="`停止生产通知：品牌方正在召回 ${o.fgName}（${st.recallNo}，批号 ${st.batchNo}）`">
            <div class="small">召回原因：{{ st.reason }}。请立即停止生产本单产品，等品牌方通知恢复。</div>
            <div v-if="st.ackedAt && st.offline" class="small">品牌方已登记 {{ st.receiver }} 收到停产通知<template v-if="st.ackNote">：{{ st.ackNote }}</template></div>
            <div v-else-if="st.ackedAt" class="small">已于 {{ fmtTime(st.ackedAt) }} 由 {{ st.ackedBy }} 确认收到<template v-if="st.ackNote">：{{ st.ackNote }}</template></div>
            <div v-else class="stop-ack">
              <el-input v-model="stopNote[`${o.id}/${st.recallId}`]" size="small" maxlength="300" aria-label="停产情况说明（可选）" placeholder="停产情况（可选），如：已停线，在制品隔离" @keydown.enter.prevent="ackStop(o, st)" />
              <el-button type="danger" size="small" :loading="stopAcking === `${o.id}/${st.recallId}`" @click="ackStop(o, st)">确认收到停产通知</el-button>
            </div>
          </el-alert>
        </div>

        <el-alert v-if="!isClosed(o) && o.revisionNo > 1 && o.replyState === 'WAITING'" type="warning" :closable="false" show-icon :title="`品牌方改了这张单，请确认第 ${o.revisionNo} 版`">
          <div class="small">{{ o.revisions[o.revisions.length - 1]?.text }}</div>
        </el-alert>
        <el-alert v-else-if="o.replyState === 'ANSWERED' && !isClosed(o)" type="warning" :closable="false" show-icon title="品牌方答复了本厂的异议，请重新确认">
          <div class="small">{{ o.replies[o.replies.length - 1].handledNote }}</div>
        </el-alert>

        <el-alert v-if="latestReport(o)?.status === 'RETURNED'" type="error" :closable="false" show-icon
                  :title="`品牌方退回了申报：${latestReport(o).reviewNote}`" description="请核对后重新申报。" />
        <el-alert v-else-if="latestReport(o)?.acceptDiff" type="warning" :closable="false" show-icon title="品牌方入库登记和本厂申报不一致">
          <div class="small">{{ latestReport(o).acceptDiff }}。原因：{{ latestReport(o).acceptNote }}</div>
        </el-alert>

        <div v-if="o.rework">
          <h4>返工内容</h4>
          <ReworkInfo :rework="o.rework" />
        </div>

        <div class="grid">
          <div>
            <h4>物料</h4>
            <div v-for="r in o.requirements" :key="r.itemId" class="mat">
              <span>{{ r.itemName }} <span v-if="Number(r.requiredQty) > 0" class="muted small mono">{{ fmtQty(r.requiredQty) }} {{ r.unit }}</span></span>
              <span v-if="r.supplyMode === 'BRAND'" class="small">
                <el-tag size="small" :type="o.rework && r.itemName === o.fgName ? 'warning' : 'primary'" disable-transitions>{{ o.rework && r.itemName === o.fgName ? '待返工成品' : '品牌供料' }}</el-tag>
                <template v-if="o.status !== 'PLANNED'"> <span v-for="p in r.picks" :key="p.batchId" class="mono muted"> {{ p.batchNo }}</span></template>
                <span v-else class="muted"> 待发料</span>
              </span>
              <el-tag v-else size="small" type="warning" disable-transitions>{{ o.rework ? '返工用到了，申报时登记批号' : '本厂代采，申报时登记批号' }}</el-tag>
            </div>
          </div>
          <div>
            <h4>进度</h4>
            <el-timeline v-if="o.progress.length" class="tl">
              <el-timeline-item v-for="p in o.progress.slice(-4)" :key="p.id" :timestamp="fmtTime(p.createdAt)" placement="top">
                <b>{{ p.stageLabel }}</b><span v-if="p.promiseDate" class="muted small"> · 交期 {{ p.promiseDate }}</span><span v-if="p.delayCauseLabel" class="muted small"> · 延期：{{ p.delayCauseLabel }}</span><span v-if="p.offline" class="muted small"> · 品牌方登记（{{ p.factoryPerson }}）</span>
                <div v-if="p.note" class="small">{{ p.note }}</div>
              </el-timeline-item>
            </el-timeline>
            <p v-else class="muted small">还没有回传进度，请先“确认接单”。</p>
            <template v-if="o.revisions.length || o.replies.length">
              <h4 style="margin-top:10px">版本和确认</h4>
              <div v-for="v in o.revisions" :key="`v${v.revisionNo}`" class="small">第 {{ v.revisionNo }} 版：{{ v.text }} <span class="muted">{{ fmtTime(v.at) }}</span></div>
              <div v-for="(r, i) in o.replies" :key="`r${i}`" class="small muted">第 {{ r.revisionNo }} 版 {{ r.replyLabel }}<template v-if="r.note">：{{ r.note }}</template>（{{ r.offline ? '品牌方登记' : r.createdBy }} {{ fmtTime(r.createdAt) }}）<div v-if="r.handledNote">品牌方答复：{{ r.handledNote }}</div></div>
            </template>
          </div>
        </div>

        <AttachmentList portal owner-type="MFG_ORDER" :owner-id="o.id" :can-upload="!isClosed(o)"
                        title="附件（出厂检验报告、批生产记录）" empty-text="申报时请上传出厂检验报告扫描件" />

        <footer v-if="!isClosed(o)" class="toolbar">
          <el-button v-if="toConfirm(o)" type="primary" plain :loading="replying === o.id" @click="confirmOrder(o)">确认接单</el-button>
          <el-button v-if="o.replyState !== 'DISPUTED' && !latestSubmitted(o)" :loading="replying === o.id" @click="disputeOrder(o)">提出异议</el-button>
          <el-button v-if="o.progress.length" @click="openProgress(o)">回传进度</el-button>
          <el-button type="primary" :disabled="!canReport(o)" @click="openReport(o)">申报完工与出厂放行</el-button>
          <span v-if="o.status === 'PLANNED'" class="muted small">品牌方发料后才能申报完工</span>
          <span v-else-if="latestReport(o)?.status === 'SUBMITTED'" class="muted small">申报已提交，等品牌方核对入库</span>
        </footer>
        <footer v-else-if="o.outBatchNo" class="muted small">已入库 {{ fmtQty(o.doneQty) }}，品牌方成品批号 <span class="mono">{{ o.outBatchNo }}</span></footer>
        <footer v-else class="muted small">{{ o.status === 'SCRAPPED' ? '品牌方已登记整批报废，本单结束' : '品牌方已取消，本单结束' }}</footer>
      </section>
    </div>

    <!-- 回传进度 -->
    <el-dialog v-model="pg.visible" :title="pg.confirming ? `确认 ${pg.order?.moNo} 第 ${pg.order?.revisionNo} 版` : `回传进度：${pg.order?.moNo || ''}`" width="480px">
      <p v-if="pg.confirming" class="small" style="margin-top:0">{{ pg.order.fgName }}，计划 {{ fmtQty(pg.order.plannedQty) }}{{ pg.order.workStage === 'BULK' ? ` ${pg.order.unit}` : '' }}，{{ pg.order.plannedDate }} 完工。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item v-if="!pg.confirming" label="当前进度">
          <el-radio-group v-model="pg.stage">
            <el-radio-button v-for="(v, k) in OEM_STAGES" :key="k" :value="k" :disabled="waitingIssue && NEEDS_ISSUE.has(k)">{{ v }}</el-radio-button>
          </el-radio-group>
          <div v-if="waitingIssue" class="muted small">品牌方还没有发料，生产中和检验中要等发料后才能回传。</div>
        </el-form-item>
        <PromiseFields v-model:date="pg.promiseDate" v-model:cause="pg.delayCause" id-prefix="pg" :planned="pg.order?.plannedDate" :current="pg.order?.promiseDate" />
        <el-form-item :label="noteLabel"><el-input id="pg-note" v-model="pg.note" type="textarea" :rows="2" maxlength="300" placeholder="如：排在 3 号灌装线，预计周四开始灌装" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pg.visible = false">取消</el-button>
        <el-button type="primary" :loading="pg.saving" @click="submitProgress">{{ pg.confirming ? '确认接单' : '回传给品牌方' }}</el-button>
      </template>
    </el-dialog>

    <!-- 登记委外加工费发票 -->
    <el-dialog v-model="stInv.visible" :title="`登记加工费发票：${stInv.s?.statementNo || ''}`" width="460px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="发票号"><el-input v-model="stInv.invoiceNo" maxlength="60" /></el-form-item>
        <el-form-item label="开票日期"><el-date-picker v-model="stInv.invoiceDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="税率 %"><el-input-number v-model="stInv.taxRate" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="含税金额"><el-input-number v-model="stInv.amount" :precision="2" :controls="false" style="width:100%" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="stInv.visible = false">取消</el-button>
        <el-button type="primary" :loading="stInv.saving" @click="submitStInvoice">提交发票</el-button>
      </template>
    </el-dialog>

    <!-- 申报完工 -->
    <el-dialog v-model="rp.visible" :title="`完工与出厂放行申报：${rp.order?.moNo || ''}`" width="700px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-alert v-if="rp.noFiles" type="warning" :closable="false" show-icon style="margin-bottom:12px"
                  title="这张单还没有上传出厂检验报告" description="品牌方上市放行时要看报告文件。完工入库后本单不能再上传，请先取消，在单子的“附件”里上传报告后再申报。" />
        <el-checkbox id="rp-more" v-model="rp.more" style="margin-bottom:8px">这张单还有后续批次，这次只申报先完工的一批</el-checkbox>
        <div class="form-grid">
          <el-form-item :label="rpBulk ? `本厂留样数量（${rp.order.unit}）` : '本厂留样数量'" required>
            <el-input-number id="rp-retain" placeholder="留在本厂，不随货发出" v-model="rp.oemRetainQty" :min="rpBulk ? 0.0001 : 1" :precision="rpBulk ? undefined : 0" :controls="false" style="width:100%" />
            <div v-if="rpBulk" class="muted small">料体留样要密封，标签写产品名称、企业名称、规格、贮存条件和使用期限。</div>
          </el-form-item>
          <el-form-item :label="`${rp.more || rp.before ? '这一批的' : ''}实际产量（计划 ${fmtQty(rp.order?.plannedQty)}${rpBulk ? ` ${rp.order.unit}` : ''}${rp.before ? `，已完工 ${fmtQty(rp.before)}` : ''}）`"><el-input-number v-model="rp.actualQty" :min="rpBulk ? 0.0001 : 1" :precision="rpBulk ? undefined : 0" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item :label="rp.order?.rework ? '返工日期' : rpBulk ? '配制日期' : rp.order?.workStage === 'FILLING' ? '灌装日期' : '生产日期'"><el-date-picker v-model="rp.mfgDate" type="date" value-format="YYYY-MM-DD" :disabled-date="(d) => d > startOfBusinessDay()" style="width:100%" /><div v-if="rp.order?.shelfFrom" class="muted small">成品有效期从{{ SHELF_FROM[rp.order.shelfFrom] }}算，标签照此标注</div></el-form-item>
          <el-form-item :label="rpBulk ? '本厂料体批号' : '本厂成品批号'"><el-input v-model="rp.extBatchNo" maxlength="60" /></el-form-item>
          <el-form-item label="出厂检验报告编号"><el-input v-model="rp.releaseReportNo" maxlength="60" /></el-form-item>
          <el-form-item label="质量放行人"><el-input v-model="rp.releasedBy" maxlength="64" placeholder="本厂质量负责人姓名" /></el-form-item>
        </div>
        <div class="form-grid">
          <el-form-item label="审核人姓名" required><el-input v-model="rp.qsoReviewer" maxlength="64" placeholder="审核当天在任的质量安全负责人姓名" /></el-form-item>
          <el-form-item label="负责人审核日期" required><el-date-picker v-model="rp.qsoReviewedDate" value-format="YYYY-MM-DD" /></el-form-item>
        </div>
        <el-form-item v-if="rpEarly" :label="`${rp.order.rework ? '返工' : '生产'}日期早于品牌方发料日期（${rp.order.issuedOn}）的说明`">
          <el-input id="rp-mfg-note" v-model="rp.mfgDateNote" maxlength="300" placeholder="日期填错的请改；没错的说明原因，如：发料单是后来补登的" />
        </el-form-item>
        <el-form-item v-if="rpOutOfRange" :label="`物料平衡说明（${rp.before ? '各批合计的' : ''}实际产量超出计划的 95%–102%）`">
          <el-input v-model="rp.balanceNote" type="textarea" :rows="2" maxlength="300" placeholder="说明偏差原因，例如灌装损耗、取样量" />
        </el-form-item>
        <el-form-item v-if="rp.materials.length" :label="rp.order?.rework ? '返工时本厂另外用的物料（没用的不填）' : '本厂代采原料：登记实际使用的原料批号和用量'">
          <ExtLotRows :rows="rp.materials" id-prefix="rp" />
        </el-form-item>
        <el-form-item v-if="rp.more && rp.used.length" label="这一批用掉的品牌供料">
          <LeftoverRows :rows="rp.used" id-prefix="rp" used hint="按这一批的产量带出理论用量，请改成实际投料的数量。剩下的留给后面的批次。" />
        </el-form-item>
        <el-form-item v-if="!rp.more && rp.left.length" label="留在本厂的余料">
          <LeftoverRows :rows="rp.left" id-prefix="rp" hint="品牌方的料没用完、还放在本厂的填数量，下一张委托单先用；用完的留空。报废、丢失的不要填，在物料平衡说明里写明并通知品牌方。" />
        </el-form-item>
        <div><el-checkbox v-model="rp.qsoReviewed">本厂质量安全负责人已审核批准生产和质量记录</el-checkbox></div>
        <el-checkbox v-model="rp.confirm">本厂已完成出厂检验并合格，批生产记录已审核，同意放行</el-checkbox>
      </el-form>
      <template #footer>
        <el-button @click="rp.visible = false">取消</el-button>
        <el-button type="primary" :loading="rp.saving" :disabled="!rp.oemRetainQty || !rp.confirm || !rp.qsoReviewed || !rp.qsoReviewer?.trim() || !rp.qsoReviewedDate" @click="submitReport">提交申报</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { latestOnly } from '../utils/latest'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import LoadError from '../components/LoadError.vue'
import ExtLotRows from '../components/ExtLotRows.vue'
import MaterialResultLines from '../components/MaterialResultLines.vue'
import PortalReturns from '../components/PortalReturns.vue'
import ReworkInfo from '../components/ReworkInfo.vue'
import PortalMaterials from '../components/PortalMaterials.vue'
import LeftoverRows from '../components/LeftoverRows.vue'
import { extMaterials, extProblem, extRows, rescaleExt } from '../utils/extLots'
import { leftoverRows, leftovers } from '../utils/leftovers'
import { missingUsed, suggestUsed, usedRows } from '../utils/batchUse'
import StatusTag from '../components/StatusTag.vue'
import OemPortalV112Pane from '../components/OemPortalV112Pane.vue'
import AttachmentList from '../components/AttachmentList.vue'
import PromiseFields from '../components/PromiseFields.vue'
import { needsDelayReason, promiseProblem } from '../utils/promise'
import { useAuth } from '../stores/auth'
import { MO_STAGE, SHELF_FROM, fmtMoney, OEM_STAGES, fmtQty, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { useLoader } from '../utils/loader'

const auth = useAuth()
const orders = ref([])
const statements = ref([])
const specs = ref([])
const results = ref([])
const materials = ref(null)
const returns = ref([])
const charges = ref([])
const returnTodo = computed(() => returns.value.filter((r) => r.shippedAt && !r.supplierConfirmedAt).length + charges.value.filter((c) => c.status === 'PENDING').length)
// 待签收的委托单，加上该对账的寄存仓
const materialTodo = computed(() => !materials.value ? 0
  : new Set(materials.value.waiting.map((w) => w.moId)).size + materials.value.sites.filter((s) => s.countDue).length)
const ACK_TAG = { ACKED: 'success', UNACKED: 'warning', OUTDATED: 'warning', NO_SPEC: 'info' }
const tab = ref('active')
const keyword = ref('')
const loader = useLoader(async () => {
  const [o, s, m, r, mt, rt, ch] = await Promise.all([http.get('/portal/oem/orders'), http.get('/portal/oem/statements'), http.get('/portal/oem/material-specs'), http.get('/portal/oem/material-results'), http.get('/portal/oem/materials'), http.get('/portal/oem/returns'), http.get('/portal/oem/charges')])
  orders.value = o
  statements.value = s
  specs.value = m
  results.value = r
  materials.value = mt
  returns.value = rt
  charges.value = ch
})
const load = () => loader.run()

const isClosed = (o) => o.status === 'COMPLETED' || o.status === 'CANCELLED' || o.status === 'SCRAPPED'
const active = computed(() => orders.value.filter((o) => !isClosed(o)))
const finished = computed(() => orders.value.filter(isClosed))
// 新下的、品牌方改过的、异议已答复的，都要本厂确认
const toConfirm = (o) => o.replyState === 'WAITING' || o.replyState === 'ANSWERED'
const latestReport = (o) => o.reports[o.reports.length - 1] || null
const unconfirmedCount = computed(() => active.value.filter(toConfirm).length)
const pendingReviewCount = computed(() => active.value.filter((o) => latestReport(o)?.status === 'SUBMITTED').length)
const pendingStatementCount = computed(() => statements.value.filter((s) => s.status === 'SENT' || s.status === 'CONFIRMED').length)
const shown = computed(() => {
  const base = tab.value === 'active' ? active.value : finished.value
  const q = keyword.value.trim().toLowerCase()
  return q ? base.filter((o) => (o.moNo || '').toLowerCase().includes(q) || (o.fgName || '').toLowerCase().includes(q)) : base
})
const specsToAck = computed(() => specs.value.filter((m) => m.specId && m.state !== 'ACKED').length)
const ackingId = ref(null)
async function ackSpec(m) {
  if (ackingId.value) return
  ackingId.value = m.specId
  try {
    specs.value = await http.post(`/portal/oem/material-specs/${m.specId}/ack`, {})
    ElMessage.success(`已确认收到 ${m.itemName} 第 ${m.specVersion} 版验收标准`)
  } finally {
    ackingId.value = null
  }
}
const resultsToAck = computed(() => results.value.filter((r) => !r.acked))
const ackingResult = ref(null)
async function ackResults(rows, key) {
  if (ackingResult.value) return
  ackingResult.value = key
  try {
    results.value = await http.post('/portal/oem/material-results/ack', { batchIds: rows.map((r) => r.batchId).slice(0, 200) })
    ElMessage.success(rows.length > 1 ? '已确认收到这些批次的验收结果' : `已确认收到 ${rows[0].batchNo} 的验收结果`)
  } finally {
    ackingResult.value = null
  }
}
const stopNote = reactive({})
const stopAcking = ref(null)
async function ackStop(o, st) {
  const key = `${o.id}/${st.recallId}`
  if (stopAcking.value) return
  stopAcking.value = key
  try {
    const v = await http.post(`/portal/oem/orders/${o.id}/recall-stops/${st.recallId}/ack`, { note: stopNote[key] || '' })
    const i = orders.value.findIndex((x) => x.id === o.id)
    if (i >= 0) orders.value[i] = v
    ElMessage.success('已确认收到停产通知')
  } finally {
    stopAcking.value = null
  }
}
const latestSubmitted = (o) => latestReport(o)?.status === 'SUBMITTED'

// 第一次接单顺带报承诺交期；之后品牌方改过的，确认的是现在这一版
const replying = ref(null)
async function reply(o, body, done) {
  replying.value = o.id
  try {
    const v = await http.post(`/portal/oem/orders/${o.id}/reply`, body)
    const i = orders.value.findIndex((x) => x.id === o.id)
    if (i >= 0) orders.value[i] = v
    ElMessage.success(done)
  } finally {
    replying.value = null
  }
}
const confirmOrder = (o) => openProgress(o, o.progress.length > 0)
async function disputeOrder(o) {
  let note
  try {
    note = (await ElMessageBox.prompt('写清对什么有异议，品牌方处理后会改单或答复，之后本厂再确认。', `对 ${o.moNo} 提出异议`, {
      inputPlaceholder: '如：月底前最多做 800 瓶', confirmButtonText: '提交异议', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请填写异议内容'
    })).value
  } catch { return }
  await reply(o, { reply: 'DISPUTED', note }, '异议已提交，等品牌方处理')
}
const canReport = (o) => o.status === 'ISSUED' && latestReport(o)?.status !== 'SUBMITTED'

// ---------- 回传进度 ----------
const pg = reactive({ visible: false, saving: false, order: null, confirming: false, stage: 'CONFIRMED', promiseDate: null, delayCause: null, note: '' })
const NEXT = { CONFIRMED: 'SCHEDULED', SCHEDULED: 'PRODUCING', PRODUCING: 'TESTING', TESTING: 'TESTING' }
const NEEDS_ISSUE = new Set(['PRODUCING', 'TESTING'])
const waitingIssue = computed(() => pg.order?.status === 'PLANNED')

const pgLate = computed(() => needsDelayReason(pg.order?.plannedDate, pg.order?.promiseDate, pg.promiseDate))
const STAGE_ORDER = ['CONFIRMED', 'SCHEDULED', 'PRODUCING', 'TESTING']
// 分批完工后做下一批的不算往回退
const pgBack = computed(() => !pg.confirming && !!pg.order?.stage && !pg.order.doneQty && pg.stage !== 'NOTE' && STAGE_ORDER.indexOf(pg.stage) < STAGE_ORDER.indexOf(pg.order.stage)
  && !(pg.stage === 'CONFIRMED' && toConfirm(pg.order)))
const noteLabel = computed(() => (!pg.confirming && pg.stage === 'NOTE' ? '备注' : pgLate.value ? '说明（写清延期的情况）' : pgBack.value ? '说明（写清为什么改回这一步）' : '说明（可选）'))

/** confirming：品牌方改过单或答复了异议，只确认现在这一版，不动进度。还没承诺过交期的带出计划日期。 */
function openProgress(o, confirming = false) {
  const next = o.stage ? NEXT[o.stage] : 'CONFIRMED'
  const promiseDate = o.promiseDate || (toConfirm(o) && o.plannedDate >= today() ? o.plannedDate : null)
  Object.assign(pg, { visible: true, saving: false, order: o, confirming, delayCause: null, stage: o.status === 'PLANNED' && NEEDS_ISSUE.has(next) ? o.stage : next, promiseDate, note: '' })
}

async function submitProgress() {
  const o = pg.order
  const problem = promiseProblem({ planned: o.plannedDate, current: o.promiseDate, next: pg.promiseDate, cause: pg.delayCause, note: pg.note })
  if (problem) return ElMessage.warning(problem)
  if (pgBack.value && !pg.note.trim()) return ElMessage.warning('进度往回改，请在说明里写清原因')
  const body = { promiseDate: pg.promiseDate, delayCause: pgLate.value ? pg.delayCause : null, note: pg.note }
  pg.saving = true
  try {
    if (pg.confirming) {
      await reply(o, { reply: 'CONFIRMED', ...body }, `已确认 ${o.moNo} 第 ${o.revisionNo} 版`)
      pg.visible = false
      return
    }
    await http.post(`/portal/oem/orders/${o.id}/progress`, { stage: pg.stage, ...body })
    ElMessage.success('已回传给品牌方')
    pg.visible = false
    load()
  } finally {
    pg.saving = false
  }
}

// ---------- 申报完工 ----------
const rp = reactive({ visible: false, saving: false, order: null, oemRetainQty: null, actualQty: null, mfgDate: today(), extBatchNo: '', releaseReportNo: '', releasedBy: '', balanceNote: '', mfgDateNote: '', materials: [], left: [], used: [], more: false, before: 0, confirm: false, noFiles: false })
const rpOutOfRange = computed(() => {
  if (!rp.order || !rp.actualQty) return false
  const r = (rp.before + rp.actualQty) / Number(rp.order.plannedQty)
  return (!rp.more && r < 0.95) || r > 1.02
})
watch(() => [rp.more, rp.actualQty], () => {
  if (!(rp.actualQty > 0)) return
  const share = rp.actualQty / Number(rp.order.plannedQty)
  if (rp.more) suggestUsed(rp.used, rp.order.requirements, share)
  if (rp.more || rp.before) rescaleExt(rp.materials, rp.order.requirements, share)
})

// 只配制料体的，产量和留样按重量填
const rpBulk = computed(() => rp.order?.workStage === 'BULK')
const rpEarly = computed(() => !!rp.order?.issuedOn && !!rp.mfgDate && rp.mfgDate < rp.order.issuedOn)

const prefill = latestOnly()
async function openReport(o) {
  const current = prefill()
  const [qso, files] = await Promise.all([http.get('/portal/oem/qso'), http.get(`/portal/oem/orders/${o.id}/attachments`, { silent: true }).catch(() => null)])
  if (!current()) return
  // 只带出退回的申报；已经入库的是前面的批次
  const last = latestReport(o)?.status === 'RETURNED' ? latestReport(o) : null
  const before = Number(o.doneQty || 0)
  const qty = Number(last?.actualQty ?? (Math.max(Number(o.plannedQty) - before, 0) || o.plannedQty))
  Object.assign(rp, {
    before, more: !!last?.moreBatches, used: usedRows(o.requirements, last?.used),
    visible: true, saving: false, order: o, confirm: false, noFiles: files?.length === 0,
    qsoReviewed: false, qsoReviewer: qso.name || '', qsoReviewedDate: today(),
    oemRetainQty: last?.oemRetainQty ?? null,
    actualQty: qty, mfgDate: last?.mfgDate || today(), extBatchNo: last?.extBatchNo || '',
    releaseReportNo: last?.releaseReportNo || '', releasedBy: last?.releasedBy || '', balanceNote: last?.balanceNote || '',
    mfgDateNote: last?.mfgDateNote || '', materials: extRows(o.requirements, last?.materials, qty / Number(o.plannedQty)),
    left: materials.value?.sites.length ? leftoverRows(o.requirements, last?.leftovers) : []
  })
}

async function submitReport() {
  if (rpOutOfRange.value && !rp.balanceNote.trim()) return ElMessage.warning('请填写物料平衡说明')
  if (rpEarly.value && !rp.mfgDateNote.trim()) return ElMessage.warning('生产日期早于品牌方发料日期，请核对日期或填写说明')
  const problem = extProblem(rp.materials)
  if (problem) return ElMessage.warning(problem)
  const noUse = rp.more ? missingUsed(rp.used) : []
  if (noUse.length) return ElMessage.warning(`请填写这一批用了多少：${noUse.join('、')}`)
  rp.saving = true
  try {
    const { actualQty, mfgDate, extBatchNo, releaseReportNo, releasedBy, balanceNote } = rp
    await http.post(`/portal/oem/orders/${rp.order.id}/report`, {
      actualQty, oemRetainQty: rp.oemRetainQty, mfgDate, extBatchNo, releaseReportNo, releasedBy, balanceNote,
      qsoReviewed: rp.qsoReviewed, qsoReviewer: rp.qsoReviewer, qsoReviewedDate: rp.qsoReviewedDate,
      mfgDateNote: rpEarly.value ? rp.mfgDateNote : null, materials: extMaterials(rp.materials),
      moreBatches: rp.more, leftovers: rp.more ? [] : leftovers(rp.left), used: rp.more ? leftovers(rp.used) : []
    })
    ElMessage.success('申报已提交，品牌方核对后入库')
    rp.visible = false
    load()
  } finally {
    rp.saving = false
  }
}

async function confirmStatement(s) {
  await http.post(`/portal/oem/statements/${s.id}/confirm`)
  ElMessage.success('已确认委外对账单，请登记加工费发票')
  load()
}
async function disputeStatement(s) {
  let note
  try {
    note = (await ElMessageBox.prompt('请写明异议原因，品牌方采购会跟进核对。', `对账异议 ${s.statementNo}`,
      { confirmButtonText: '提交异议', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请填写异议内容' })).value
  } catch { return }
  await http.post(`/portal/oem/statements/${s.id}/dispute`, { note })
  ElMessage.success('已提交异议')
  load()
}
const stInv = reactive({ visible: false, saving: false, s: null, invoiceNo: '', invoiceDate: today(), taxRate: 6, amount: 0 })
function openStInvoice(s) {
  Object.assign(stInv, { visible: true, saving: false, s, invoiceNo: '', invoiceDate: today(), taxRate: Number(s.taxBreakdown?.[0]?.taxRate ?? 6), amount: Number(s.totalAmount) })
}
async function submitStInvoice() {
  if (!stInv.invoiceNo.trim() || !stInv.invoiceDate) return ElMessage.warning('请填写发票号与开票日期')
  stInv.saving = true
  try {
    await http.post(`/portal/oem/statements/${stInv.s.id}/invoices`, {
      invoices: [{ invoiceNo: stInv.invoiceNo, invoiceType: stInv.amount < 0 ? 'RED' : 'BLUE', invoiceDate: stInv.invoiceDate, taxRate: stInv.taxRate, amount: stInv.amount }]
    })
    ElMessage.success('加工费发票已提交，等待品牌方财务审批')
    stInv.visible = false
    load()
  } finally { stInv.saving = false }
}

onMounted(load)
</script>

<style scoped>
.stop { margin-bottom: 8px; }
.stop-ack { display: flex; gap: 8px; align-items: center; margin-top: 6px; flex-wrap: wrap; }
.stop-ack .el-input { flex: 1 1 220px; }
.kpi-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 12px; }
.kpi-card { background: var(--el-bg-color); border: 1px solid var(--el-border-color-light); border-radius: 8px; padding: 12px 14px; cursor: pointer; transition: border-color 0.15s; }
.kpi-card:hover { border-color: var(--el-color-primary-light-5); }
.kpi-card.warn { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.kpi-label { font-size: 12px; color: var(--el-text-color-secondary); }
.kpi-val { font-size: 22px; font-weight: 700; margin: 4px 0 2px; line-height: 1.2; }
.kpi-unit { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.cards { display: grid; gap: 16px; }
@media (max-width: 900px) { .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.order { padding: 18px 20px; display: grid; gap: 14px; }
.oh { display: flex; justify-content: space-between; gap: 12px; flex-wrap: wrap; align-items: flex-start; }
.oh h3 { margin: 4px 0; font-size: 18px; letter-spacing: -0.01em; }
.tags { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; }
h4 { margin: 0 0 8px; font-size: 13px; color: var(--el-text-color-secondary); font-weight: 600; }
.mat { display: flex; justify-content: space-between; gap: 8px; padding: 6px 0; border-bottom: 1px solid var(--lg-hairline); flex-wrap: wrap; }
.mat:last-child { border-bottom: 0; }
.tl { padding-left: 2px; }
footer { padding-top: 4px; }
@media (max-width: 760px) { .grid { grid-template-columns: minmax(0, 1fr); } }
</style>
