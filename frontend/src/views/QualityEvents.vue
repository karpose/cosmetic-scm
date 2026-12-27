<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>投诉与召回</h2>
        <p>投诉登记后指定处理人调查，质量部门评价后关闭；不良反应从获知起，一般的 30 日、严重的 15 日、可能引发较大社会影响的 3 日内上报监测系统。召回由质量安全负责人发起：同时冻结批次，并按出库记录列出每个收货客户，逐个通知、登记回收，全部通知到位后才能关闭。召回演练是模拟召回，定期检验能不能及时找到在外的产品。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'complaints'" report="complaints" />
        <ExportButton v-if="tab === 'complaints' && canLog" report="adverse-records" label="导出不良反应记录" />
        <ExportButton v-if="tab === 'recalls'" report="recalls" label="导出召回记录" />
        <ExportButton v-if="tab === 'analytics'" report="quality-events-summary" label="导出分析汇总" />
        <ExportButton v-if="tab === 'closure'" report="quality-event-closure" label="导出闭环监控" />
        <el-button v-if="tab === 'complaints' && canLog" type="primary" @click="openComplaint">登记投诉</el-button>
        <el-button v-if="tab === 'recalls' && isQso" type="danger" @click="openRecall()">发起召回</el-button>
      </div>
    </div>

    <div v-if="evReport" class="kpi-grid">
      <div class="kpi-card">
        <div class="muted small">近一年客诉 / 闭环率</div>
        <div class="kpi-val mono">{{ evReport.totalComplaints }} <span class="muted small">（{{ evReport.closeRatePct != null ? `${evReport.closeRatePct}%` : '—' }}）</span></div>
      </div>
      <div class="kpi-card" :class="{ warn: evReport.adverseOverdue > 0 }">
        <div class="muted small">不良反应按时上报率</div>
        <div class="kpi-val mono">{{ evReport.adverseOnTimeRatePct != null ? `${evReport.adverseOnTimeRatePct}%` : '—' }} <span class="muted small">（超期 {{ evReport.adverseOverdue }}）</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">召回平均通知完成率</div>
        <div class="kpi-val mono">{{ evReport.avgRecallNotifyRatePct != null ? `${evReport.avgRecallNotifyRatePct}%` : '—' }} <span class="muted small">（共 {{ evReport.recallTotal }} 次）</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">召回平均实际回收率</div>
        <div class="kpi-val mono">{{ evReport.avgRecallRecoveryRatePct != null ? `${evReport.avgRecallRecoveryRatePct}%` : '—' }}</div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <!-- ================= 投诉 ================= -->
      <el-tab-pane :label="`投诉（${openComplaintCount} 件处理中）`" name="complaints">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <template #header>
            <div class="filters">
              <el-radio-group v-model="cf.status" size="small">
                <el-radio-button value="OPEN">处理中</el-radio-button>
                <el-radio-button value="CLOSED">已关闭</el-radio-button>
                <el-radio-button value="">全部</el-radio-button>
              </el-radio-group>
              <el-select aria-label="按类别筛选" v-model="cf.category" placeholder="全部类别" clearable size="default">
                <el-option v-for="(v, k) in COMPLAINT_CATEGORY" :key="k" :value="k" :label="v" />
              </el-select>
              <el-input v-model="ct.keyword.value" placeholder="搜索编号、产品、批号、内容" clearable />
            </div>
          </template>
          <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
          <el-table v-else :data="ct.paged.value" v-loading="loader.loading.value" row-key="id" empty-text="没有符合条件的投诉">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="detail">
                  <div><span class="muted">投诉内容：</span>{{ row.description }}</div>
                  <div v-if="row.consumer"><span class="muted">投诉人：</span>{{ row.consumer }}</div>
                  <div v-if="row.reportNo"><span class="muted">监测上报：</span>{{ row.reportNo }}（{{ row.reportedDate }}）</div>
                  <div v-if="row.investigation"><span class="muted">调查情况：</span>{{ row.investigation }}</div>
                  <div v-if="row.evaluation"><span class="muted">质量评价：</span>和产品质量{{ row.relationLabel }}。{{ row.evaluation }}</div>
                  <div v-if="row.conclusion"><span class="muted">调查结论：</span>{{ row.conclusion }}</div>
                  <div v-if="row.capa"><span class="muted">纠正预防措施：</span>{{ row.capa }}</div>
                  <div v-if="row.closedBy" class="muted small">{{ row.closedBy }} 于 {{ fmtTime(row.closedAt) }} 关闭</div>
                  <AttachmentList owner-type="COMPLAINT" :owner-id="row.id" :can-upload="auth.canAttach()" title="投诉附件（照片、聊天记录、留样复检报告）" />
                </div>
              </template>
            </el-table-column>
            <el-table-column label="编号" width="140">
              <template #default="{ row }"><span class="mono">{{ row.complaintNo }}</span><div class="muted small mono">{{ row.receivedDate }}</div></template>
            </el-table-column>
            <el-table-column label="产品 / 批号" min-width="180">
              <template #default="{ row }">{{ row.itemName }}<div><BatchNo :no="row.batchNo" /></div></template>
            </el-table-column>
            <el-table-column label="类别" width="150">
              <template #default="{ row }">
                <el-tag :type="row.category === 'ADVERSE' ? 'danger' : 'info'" size="small" disable-transitions>{{ row.categoryLabel }}</el-tag>
                <el-tag v-if="row.severity !== 'NORMAL'" type="danger" effect="dark" size="small" disable-transitions style="margin-left:4px">{{ row.severity === 'SOCIAL' ? '较大社会影响' : '严重' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="来源" min-width="140">
              <template #default="{ row }">{{ row.channel }}<div class="muted small">{{ row.customerName || '—' }}</div></template>
            </el-table-column>
            <el-table-column prop="description" label="内容" min-width="180" show-overflow-tooltip />
            <el-table-column label="监测上报" width="140">
              <template #default="{ row }">
                <span v-if="row.reportState === 'NONE'" class="muted">—</span>
                <el-tag v-else-if="row.reportState === 'DONE'" type="success" size="small" disable-transitions>已上报</el-tag>
                <template v-else>
                  <el-tag :type="row.reportState === 'OVERDUE' ? 'danger' : 'warning'" size="small" disable-transitions>
                    {{ row.reportState === 'OVERDUE' ? `超期 ${-row.reportDaysLeft} 天` : `剩 ${row.reportDaysLeft} 天` }}
                  </el-tag>
                  <div class="muted small mono">截止 {{ row.reportDeadline }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="130">
              <template #default="{ row }">
                <StatusTag :status="row.status" :label="row.stageLabel" />
                <div v-if="row.status === 'OPEN' && row.handlerName" class="muted small">{{ row.handlerName }}</div>
                <div v-if="row.recallNo"><el-link type="danger" class="small" @click="showRecall(row.recallId)">召回 {{ row.recallNo }}</el-link></div>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="290" fixed="right">
              <template #default="{ row }">
                <el-button size="small" @click="handle(row)">{{ row.status === 'OPEN' ? '处理' : '详情' }}</el-button>
                <template v-if="row.status === 'OPEN'">
                  <el-button v-if="isQa && row.category === 'ADVERSE' && row.reportState !== 'DONE'" size="small" @click="openReport(row)">登记上报</el-button>
                  <el-button v-if="isQa" size="small" @click="createComplaintCapa(row)">转 CAPA</el-button>
                  <el-button v-if="isQso && !row.recallId && row.batchNo" size="small" type="danger" plain @click="openRecall(row)">召回</el-button>
                  <el-button v-if="isQa" size="small" type="primary" plain @click="openClose(row)">关闭</el-button>
                  <el-button v-if="isQa" size="small" text type="danger" @click="voidComplaint(row)">作废</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
          <ListCapHint :count="complaints.length" />
          <ListPager v-model:page="ct.page.value" v-model:size="ct.size.value" :total="ct.total.value" />
        </el-card>
      </el-tab-pane>

      <!-- ================= 处理和监测人员 ================= -->
      <el-tab-pane label="处理和监测人员" name="staff" lazy>
        <VigilanceStaffPane @changed="load" />
      </el-tab-pane>

      <!-- ================= 有因启动自查 ================= -->
      <el-tab-pane label="有因启动自查" name="causeChecks" lazy>
        <CauseCheckPane :open-id="checkId" :complaints="complaints" @changed="load" />
      </el-tab-pane>

      <!-- ================= 召回 ================= -->
      <el-tab-pane :label="`召回（${openRecallCount} 个进行中）`" name="recalls">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <template #header>
            <div class="filters">
              <el-radio-group v-model="rf.status" size="small">
                <el-radio-button value="">全部</el-radio-button>
                <el-radio-button value="OPEN">召回中</el-radio-button>
                <el-radio-button value="CLOSED">已关闭</el-radio-button>
              </el-radio-group>
              <el-input v-model="rt.keyword.value" placeholder="搜索召回单、产品、批号" clearable />
            </div>
          </template>
          <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
          <el-table v-else :data="rt.paged.value" v-loading="loader.loading.value" empty-text="还没有召回">
            <el-table-column label="召回单" width="150">
              <template #default="{ row }"><span class="mono">{{ row.recallNo }}</span><div class="muted small mono">{{ fmtTime(row.openedAt) }}</div></template>
            </el-table-column>
            <el-table-column label="产品 / 批号" min-width="180">
              <template #default="{ row }">{{ row.itemName }}<div><BatchNo :no="row.batchNo" /> <span class="muted small">{{ row.batchStatusLabel }}</span></div></template>
            </el-table-column>
            <el-table-column prop="reason" label="原因" min-width="180" show-overflow-tooltip />
            <el-table-column label="进度" min-width="220">
              <template #default="{ row }">
                <div class="prog"><span class="muted small">通知</span><el-progress aria-label="已通知客户比例" :percentage="pctOf(row.notifiedCount, row.notices.length)" :stroke-width="8" :show-text="false" /><span class="mono small">{{ row.notifiedCount }}/{{ row.notices.length }}</span></div>
                <div class="prog"><span class="muted small">回收</span><el-progress aria-label="已回收数量比例" :percentage="pctOf(row.recoveredQty, outstanding(row))" :stroke-width="8" :show-text="false" status="success" /><span class="mono small">{{ fmtQty(row.recoveredQty) }}/{{ fmtQty(outstanding(row)) }}</span></div>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag :type="row.status === 'OPEN' ? 'danger' : 'info'" size="small" disable-transitions>{{ row.statusLabel }}</el-tag>
                <div v-if="row.stopActive"><el-tag type="danger" effect="plain" size="small" disable-transitions>停产中</el-tag></div>
                <div v-if="reportMissing(row)"><el-tag type="warning" effect="plain" size="small" disable-transitions>{{ row.status === 'OPEN' ? '未报告监管' : '未报总结' }}</el-tag></div>
              </template>
            </el-table-column>
            <el-table-column label="" width="100" fixed="right"><template #default="{ row }"><el-button size="small" @click="showRecall(row.id)">详情</el-button></template></el-table-column>
          </el-table>
          <ListPager v-model:page="rt.page.value" v-model:size="rt.size.value" :total="rt.total.value" />
        </el-card>
      </el-tab-pane>

      <!-- ================= 召回演练 ================= -->
      <el-tab-pane label="召回演练" name="drills" lazy>
        <RecallDrillPane />
      </el-tab-pane>

      <!-- ================= 深度分析 ================= -->
      <el-tab-pane label="客诉与召回分析" name="analytics">
        <div v-if="evReport" class="ana-grid">
          <el-card shadow="never" body-style="padding:0">
            <template #header><b>按投诉类别分布（{{ evReport.from }} ~ {{ evReport.to }}）</b></template>
            <el-table :data="evReport.byCategory" size="small" empty-text="暂无投诉记录">
              <el-table-column prop="label" label="类别" />
              <el-table-column prop="count" label="件数" width="75" align="right" />
              <el-table-column prop="seriousCount" label="严重" width="70" align="right" />
              <el-table-column prop="openCount" label="处理中" width="75" align="right" />
              <el-table-column label="占比" width="80" align="right"><template #default="{ row }"><span class="mono">{{ row.sharePct != null ? `${row.sharePct}%` : '—' }}</span></template></el-table-column>
            </el-table>
          </el-card>
          <el-card shadow="never" body-style="padding:0">
            <template #header><b>按来源渠道分布</b></template>
            <el-table :data="evReport.byChannel" size="small" empty-text="暂无投诉记录">
              <el-table-column prop="label" label="渠道" />
              <el-table-column prop="count" label="件数" width="75" align="right" />
              <el-table-column prop="adverseCount" label="不良反应" width="85" align="right" />
              <el-table-column label="占比" width="80" align="right"><template #default="{ row }"><span class="mono">{{ row.sharePct != null ? `${row.sharePct}%` : '—' }}</span></template></el-table-column>
            </el-table>
          </el-card>
          <el-card shadow="never" body-style="padding:0">
            <template #header><b>按成品分布</b></template>
            <el-table :data="evReport.byItem" size="small" empty-text="暂无投诉记录">
              <el-table-column prop="label" label="成品" min-width="140" />
              <el-table-column prop="count" label="件数" width="75" align="right" />
              <el-table-column prop="adverseCount" label="不良反应" width="85" align="right" />
              <el-table-column prop="seriousCount" label="严重" width="70" align="right" />
            </el-table>
          </el-card>
          <el-card shadow="never" body-style="padding:0" style="grid-column:1 / -1">
            <template #header><b>召回通知与回收效率复盘</b></template>
            <el-table :data="evReport.recalls" size="small" empty-text="统计区间内无召回记录">
              <el-table-column prop="recallNo" label="召回单" width="140" />
              <el-table-column label="产品 / 批号" min-width="180"><template #default="{ row }">{{ row.itemName }} · <BatchNo :no="row.batchNo" /></template></el-table-column>
              <el-table-column prop="statusLabel" label="状态" width="90" />
              <el-table-column label="客户通知率" width="130" align="right"><template #default="{ row }"><span class="mono">{{ row.notifiedCount }}/{{ row.customerCount }}（{{ row.notifyRatePct != null ? `${row.notifyRatePct}%` : '—' }}）</span></template></el-table-column>
              <el-table-column label="实际回收率" width="160" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.recoveredQty) }}/{{ fmtQty(row.outstandingQty) }}（{{ row.recoveryRatePct != null ? `${row.recoveryRatePct}%` : '—' }}）</span></template></el-table-column>
            </el-table>
          </el-card>
        </div>
      </el-tab-pane>

      <!-- ================= 合规闭环监控 ================= -->
      <el-tab-pane :label="`合规闭环监控（${closureBoard?.totalCount ?? 0}）`" name="closure">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <template #header>
            <div class="filters">
              <el-radio-group v-model="closureFilter" size="small">
                <el-radio-button value="ALL">全部 ({{ closureBoard?.totalCount ?? 0 }})</el-radio-button>
                <el-radio-button value="OVERDUE">超期 / 滞后 ({{ closureBoard?.overdueCount ?? 0 }})</el-radio-button>
                <el-radio-button value="DUE_SOON">3天内须上报 ({{ closureBoard?.dueSoonCount ?? 0 }})</el-radio-button>
                <el-radio-button value="RECALL_LAG">召回跟进中 ({{ closureBoard?.recallLagCount ?? 0 }})</el-radio-button>
              </el-radio-group>
              <el-button size="small" @click="load">刷新</el-button>
            </div>
            <div v-if="closureBoard" class="muted small" style="margin-top:8px">
              待闭环监管与召回事项 <b class="mono">{{ closureBoard.totalCount }}</b> 项 · 超期/通知滞后 <b class="mono" :style="{ color: closureBoard.overdueCount > 0 ? 'var(--el-color-danger)' : undefined }">{{ closureBoard.overdueCount }}</b> 项 · 3天内临期上报 <b class="mono">{{ closureBoard.dueSoonCount }}</b> 项 · 召回跟进中 <b class="mono">{{ closureBoard.recallLagCount }}</b> 项 · 处理中客诉共 <b class="mono">{{ closureBoard.openComplaintCount }}</b> 件
            </div>
          </template>
          <el-table :data="filteredClosureRows" v-loading="loader.loading.value" size="small" empty-text="当前无待上报不良反应或进行中召回事项">
            <el-table-column label="风险分级" width="120" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.riskLevel === 'OVERDUE' ? 'danger' : row.riskLevel === 'DUE_SOON' ? 'warning' : row.riskLevel === 'RECALL_LAG' ? 'primary' : 'success'" disable-transitions>{{ row.riskLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="itemTypeLabel" label="事项类型" width="115" />
            <el-table-column label="单号 / 批号" width="165">
              <template #default="{ row }"><span class="mono">{{ row.refNo }}</span><div v-if="row.batchNo" class="muted small mono">{{ row.batchNo }}</div></template>
            </el-table-column>
            <el-table-column label="成品 / 进度明细" min-width="190">
              <template #default="{ row }">{{ row.itemName }}<div class="muted small">{{ row.detail }}</div></template>
            </el-table-column>
            <el-table-column label="时限 / 回收率" width="130" align="right">
              <template #default="{ row }">
                <template v-if="row.dueDate">
                  <span class="mono">{{ row.dueDate }}</span>
                  <div class="small mono" :style="{ color: row.daysLeft < 0 ? 'var(--el-color-danger)' : undefined }">{{ row.daysLeft < 0 ? `超期 ${-row.daysLeft} 天` : `剩 ${row.daysLeft} 天` }}</div>
                </template>
                <span v-else-if="row.progressPct != null" class="mono">回收 {{ row.progressPct }}%</span>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <el-table-column prop="recommendedAction" label="合规处置建议" min-width="230" />
            <el-table-column label="" width="90" fixed="right">
              <template #default="{ row }">
                <el-button size="small" @click="openClosureItem(row)">去处理</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <ComplaintDrawer v-model="hd.visible" :complaint="hd.row" @changed="onHandled" @check="openCheck" />

    <!-- 登记投诉 -->
    <el-dialog v-model="cd.visible" title="登记投诉" width="680px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="受理日期"><el-date-picker v-model="cd.receivedDate" type="date" value-format="YYYY-MM-DD" :disabled-date="(d) => d > new Date()" style="width:100%" /></el-form-item>
          <el-form-item label="来源渠道">
            <el-select v-model="cd.channel" filterable allow-create style="width:100%">
              <el-option v-for="ch in COMPLAINT_CHANNELS" :key="ch" :value="ch" :label="ch" />
            </el-select>
          </el-form-item>
          <el-form-item label="客户渠道（可选）">
            <el-select v-model="cd.customerId" clearable filterable style="width:100%">
              <el-option v-for="cu in rd.customers.value" :key="cu.id" :value="cu.id" :label="cu.name" />
            </el-select>
          </el-form-item>
          <el-form-item label="投诉人及联系方式"><el-input v-model="cd.consumer" maxlength="100" placeholder="如：王女士 138****0000" /></el-form-item>
          <el-form-item label="产品">
            <el-select v-model="cd.itemId" filterable style="width:100%" @change="cd.batchNo = ''">
              <el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" />
            </el-select>
          </el-form-item>
          <el-form-item label="批号（瓶身或包装上的批号）">
            <el-select v-model="cd.batchNo" filterable allow-create clearable :disabled="!cd.itemId" placeholder="选择或输入" style="width:100%">
              <el-option v-for="b in batchesOfItem" :key="b.id" :value="b.batchNo" :label="`${b.batchNo}（${b.statusLabel}）`" />
            </el-select>
          </el-form-item>
          <el-form-item label="类别">
            <el-select v-model="cd.category" style="width:100%">
              <el-option v-for="(v, k) in COMPLAINT_CATEGORY" :key="k" :value="k" :label="v" />
            </el-select>
          </el-form-item>
          <el-form-item label="严重程度">
            <el-radio-group v-model="cd.severity" aria-label="严重程度"><el-radio v-for="(v, k) in SEVERITY" :key="k" :value="k">{{ v }}</el-radio></el-radio-group>
          </el-form-item>
        </div>
        <el-alert v-if="cd.category === 'ADVERSE'" type="warning" :closable="false" show-icon style="margin-bottom:12px"
                  :title="`不良反应须在受理后 ${ADVERSE_REPORT_DAYS[cd.severity]} 日内完成监测上报。${cd.severity === 'NORMAL' ? '' : '还要马上启动有因自查。'}下面的监测记录可以先填知道的，关闭前补齐。`" />
        <el-form-item label="投诉内容"><el-input v-model="cd.description" type="textarea" :rows="3" maxlength="1000" show-word-limit placeholder="症状、使用情况、包装问题等" /></el-form-item>
        <AdverseFields v-if="cd.category === 'ADVERSE'" v-model="cd.adverse" />
      </el-form>
      <template #footer>
        <el-button @click="cd.visible = false">取消</el-button>
        <el-button type="primary" :loading="cd.saving" @click="submitComplaint">登记投诉</el-button>
      </template>
    </el-dialog>

    <!-- 登记上报 -->
    <el-dialog v-model="rp.visible" title="登记不良反应监测上报" width="440px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="监测报告编号"><el-input v-model="rp.reportNo" maxlength="60" /></el-form-item>
        <el-form-item label="上报日期"><el-date-picker v-model="rp.reportedDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rp.visible = false">取消</el-button>
        <el-button type="primary" :loading="rp.saving" @click="submitReport">登记上报</el-button>
      </template>
    </el-dialog>

    <!-- 关闭投诉 -->
    <el-dialog v-model="cl.visible" title="关闭投诉" width="560px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="调查结论"><el-input v-model="cl.conclusion" type="textarea" :rows="3" maxlength="1000" placeholder="原因分析：是否与产品质量有关、留样复检结果等" /></el-form-item>
        <el-form-item label="纠正预防措施（CAPA，可选）"><el-input v-model="cl.capa" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
        <el-form-item label="签批密码（本人登录密码）"><el-input v-model="cl.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cl.visible = false">取消</el-button>
        <el-button type="primary" :loading="cl.saving" @click="submitClose">签批关闭</el-button>
      </template>
    </el-dialog>

    <!-- 发起召回 -->
    <el-dialog v-model="rc.visible" title="发起召回" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="成品批号">
          <el-input v-model="rc.batchNo" placeholder="如 A3-261103-01" :disabled="!!rc.complaint" @change="previewRecall" />
        </el-form-item>
        <div v-if="rc.complaint" class="muted small" style="margin:-8px 0 12px">来自投诉 {{ rc.complaint.complaintNo }}：{{ rc.complaint.description }}</div>
        <div v-if="rc.preview" class="impact glass">
          <b>{{ rc.preview.batch.itemName }} {{ rc.preview.batch.batchNo }}</b>
          <span class="muted small">（{{ rc.preview.batch.statusLabel }}，在库 {{ fmtQty(rc.preview.batch.onHand) }}）</span>
          <div v-if="impact.customers.length">将冻结该批次，并通知 <b>{{ impact.customers.length }}</b> 个客户，共出库 <b class="mono">{{ fmtQty(impact.total) }}</b>：</div>
          <div v-else-if="rc.preview.source.type === '期初导入'">这是期初导入的批次，系统里没有发货记录。上线前如果已发货，可以发起召回；通知名单请到旧系统或台账核对。</div>
          <div v-else class="muted">该批次还没有出库记录，在库冻结即可，无需召回。</div>
          <div class="muted small">{{ impact.customers.join('、') }}</div>
        </div>
        <div class="form-grid">
          <el-form-item label="召回分级">
            <el-select v-model="rc.recallLevel" style="width:100%">
              <el-option value="LEVEL_1" label="一级召回（24小时内上报监管）" />
              <el-option value="LEVEL_2" label="二级召回（48小时内上报监管）" />
              <el-option value="LEVEL_3" label="三级召回（72小时内上报监管）" />
            </el-select>
          </el-form-item>
          <el-form-item label="关联同源批号（选填，逗号分隔）">
            <el-input v-model="rc.extraBatchNos" placeholder="如 B-02, B-03（同步冻结）" />
          </el-form-item>
        </div>
        <el-form-item label="召回原因"><el-input v-model="rc.reason" type="textarea" :rows="3" maxlength="500" show-word-limit /></el-form-item>
        <div class="rc-opts">
          <el-checkbox v-model="rc.qualityIssue">因产品质量问题召回（要向所在地省级药品监督管理部门报告召回和处理情况）</el-checkbox>
          <el-checkbox v-model="rc.stopProduction">停止这个产品的生产（召回期间不能新建生产单、发料和补料，受托厂要在门户确认停产通知）</el-checkbox>
        </div>
        <el-form-item label="签批密码（本人登录密码）"><el-input v-model="rc.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rc.visible = false">取消</el-button>
        <el-button type="danger" :loading="rc.saving" :disabled="!impact.customers.length && rc.preview?.source.type !== '期初导入'" @click="submitRecall">签批发起召回</el-button>
      </template>
    </el-dialog>

    <!-- 登记线下停产通知 -->
    <el-dialog v-model="sn.visible" :title="`登记线下停产通知：${sn.row?.moNo || ''}`" width="480px">
      <p class="muted small" style="margin-top:0">{{ sn.row?.factoryName }} 没有在门户确认停产。请先联系上受托厂，再登记谁在什么时间收到通知；书面或邮件通知的，把往来文件上传到召回附件。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="通知方式"><el-select id="sn-method" v-model="sn.method" style="width:100%"><el-option v-for="m in STOP_NOTICE_METHODS" :key="m.value" :value="m.value" :label="m.label" /></el-select></el-form-item>
        <el-form-item label="受托厂接收人"><el-input id="sn-receiver" v-model="sn.receiver" maxlength="100" placeholder="姓名和职务" /></el-form-item>
        <el-form-item label="通知时间"><el-date-picker id="sn-at" v-model="sn.notifiedAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="选择实际通知的时间" style="width:100%" /></el-form-item>
        <el-form-item label="停产情况（选填）"><el-input id="sn-note" v-model="sn.note" maxlength="300" placeholder="如：已停线，在制品隔离" @keydown.enter.prevent="saveStopNotice" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sn.visible = false">取消</el-button>
        <el-button type="primary" :loading="sn.saving" @click="saveStopNotice">登记停产通知</el-button>
      </template>
    </el-dialog>

    <!-- 召回详情 -->
    <el-drawer v-model="dr.visible" :title="dr.recall ? `召回 ${dr.recall.recallNo}` : ''" size="min(720px, 100%)">
      <template v-if="dr.recall">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="产品">{{ dr.recall.itemName }}</el-descriptions-item>
          <el-descriptions-item label="批号"><BatchNo :no="dr.recall.batchNo" />（{{ dr.recall.batchStatusLabel }}）</el-descriptions-item>
          <el-descriptions-item label="发起">{{ dr.recall.openedByName }} · {{ fmtTime(dr.recall.openedAt) }}</el-descriptions-item>
          <el-descriptions-item label="状态"><el-tag :type="dr.recall.status === 'OPEN' ? 'danger' : 'info'" size="small" disable-transitions>{{ dr.recall.statusLabel }}</el-tag></el-descriptions-item>
          <el-descriptions-item label="净含量">{{ dr.recall.netContent || '—' }}</el-descriptions-item>
          <el-descriptions-item label="限期使用日期">{{ dr.recall.expDate || '—' }}</el-descriptions-item>
          <el-descriptions-item label="原因" :span="2">{{ dr.recall.reason }}<span class="muted small">（{{ dr.recall.qualityIssue ? '因产品质量问题' : '非产品质量问题' }}）</span></el-descriptions-item>
          <el-descriptions-item v-if="dr.recall.disposition" label="回收处理" :span="2">{{ dr.recall.disposition }}</el-descriptions-item>
          <el-descriptions-item v-if="dr.recall.complaintNo" label="来源投诉" :span="2">{{ dr.recall.complaintNo }}</el-descriptions-item>
          <el-descriptions-item v-if="dr.recall.recallLevel" label="召回分级">{{ dr.recall.recallLevel }}<span v-if="dr.recall.reportDeadline" class="muted small">（上报截止 {{ fmtTime(dr.recall.reportDeadline) }}）</span></el-descriptions-item>
          <el-descriptions-item v-if="dr.recall.extraBatchNos" label="关联同源批号">{{ dr.recall.extraBatchNos }}</el-descriptions-item>
          <el-descriptions-item v-if="dr.recall.conclusion" label="召回总结" :span="2">{{ dr.recall.conclusion }}（{{ dr.recall.closedByName }} · {{ fmtTime(dr.recall.closedAt) }}）</el-descriptions-item>
        </el-descriptions>
        <div v-if="isQa" style="margin-top:8px"><el-button size="small" plain @click="createRecallCapa(dr.recall)">由此召回发起 CAPA</el-button></div>

        <el-alert v-if="dr.recall.openingBatch" type="warning" show-icon :closable="false" style="margin-bottom:12px"
                  title="这是期初导入的批次：上线前发给哪些客户不在系统里，下面的名单可能不全。请到旧系统或台账核对，线下通知后写进召回总结。" />
        <h4 class="sec">收货客户（已回收 {{ fmtQty(dr.recall.recoveredQty) }} / 在外 {{ fmtQty(outstanding(dr.recall)) }}<template v-if="Number(dr.recall.returnedQty)">，另有 {{ fmtQty(dr.recall.returnedQty) }} 按普通退货退回</template>）</h4>
        <el-table :data="dr.recall.notices" size="small">
          <el-table-column label="客户" min-width="150"><template #default="{ row }">{{ row.customerName }}<div class="muted small">{{ row.channel }} · {{ row.contact || '—' }}</div></template></el-table-column>
          <el-table-column label="已回收 / 在外" width="120" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.recoveredQty) }} / {{ fmtQty(outstanding(row)) }}</span></template></el-table-column>
          <el-table-column label="通知" min-width="150">
            <template #default="{ row }">
              <template v-if="row.notifiedAt"><el-tag type="success" size="small" disable-transitions>已通知</el-tag><div class="muted small">{{ row.notifiedBy }} · {{ fmtTime(row.notifiedAt) }}</div><div v-if="row.note" class="muted small">{{ row.note }}</div></template>
              <el-tag v-else type="warning" size="small" disable-transitions>未通知</el-tag>
            </template>
          </el-table-column>
          <el-table-column v-if="dr.recall.status === 'OPEN'" label="" width="170">
            <template #default="{ row }">
              <el-button v-if="!row.notifiedAt && canNotify" size="small" @click="notify(row)">标记已通知</el-button>
              <el-button v-if="canReturn && Number(row.recoveredQty) < outstanding(row)" size="small" type="primary" plain @click="goRecover(row)">登记回收</el-button>
            </template>
          </el-table-column>
        </el-table>

        <h4 class="sec">停止生产</h4>
        <div v-if="!dr.recall.stopProduction" class="muted small">发起时没有选择停止生产。</div>
        <template v-else>
          <el-alert v-if="dr.recall.stopActive" type="error" show-icon :closable="false" style="margin-bottom:8px"
                    title="停产中：这个产品不能新建生产单、发料和补料，受托厂不能回传“生产中”。召回关闭后自动结束，评估后也可以签批解除。" />
          <div v-else class="muted small" style="margin-bottom:8px">
            <template v-if="dr.recall.stopLiftedAt">{{ dr.recall.stopLiftedBy }} 于 {{ fmtTime(dr.recall.stopLiftedAt) }} 解除停产：{{ dr.recall.stopLiftReason }}</template>
            <template v-else>召回已关闭，停产已结束。</template>
          </div>
          <el-table v-if="dr.recall.stopOrders.length" :data="dr.recall.stopOrders" size="small">
            <el-table-column label="生产单" :min-width="narrow ? 140 : 150"><template #default="{ row }"><span class="mono">{{ row.moNo }}</span><div class="muted small">{{ row.moTypeLabel }} · {{ row.statusLabel }}</div><div v-if="narrow" class="muted small">{{ row.factoryName }}</div></template></el-table-column>
            <el-table-column v-if="!narrow" prop="factoryName" label="生产方" min-width="140" />
            <el-table-column label="停产通知" min-width="160">
              <template #default="{ row }">
                <template v-if="!row.oem"><span class="muted small">自有工厂，无需确认</span></template>
                <template v-else-if="row.ackedAt"><el-tag type="success" size="small" disable-transitions>{{ row.notifiedAt ? `已线下通知（${row.methodLabel}）` : '受托厂已确认' }}</el-tag><div v-if="row.notifiedAt" class="muted small">{{ row.receiver }} · {{ fmtTime(row.notifiedAt) }}，{{ row.ackedBy }} 登记</div><div v-else class="muted small">{{ row.ackedBy }} · {{ fmtTime(row.ackedAt) }}</div><div v-if="row.ackNote" class="muted small">{{ row.ackNote }}</div></template>
                <template v-else><el-tag type="warning" size="small" disable-transitions>受托厂未确认</el-tag><div v-if="isQa && dr.recall.stopActive"><el-button size="small" @click="openStopNotice(row)">登记线下通知</el-button></div></template>
              </template>
            </el-table-column>
          </el-table>
          <div v-else-if="dr.recall.stopActive" class="muted small">这个产品没有在做的生产单。</div>
          <el-form v-if="dr.recall.stopActive && isQso" label-position="top" style="margin-top:8px" @submit.prevent>
            <el-form-item label="解除停产的评估结论"><el-input v-model="ls.reason" maxlength="300" placeholder="如：确认问题只涉及这一批，生产线已清洁消毒" /></el-form-item>
            <el-form-item label="签批密码（本人登录密码）"><el-input v-model="ls.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="liftStop" /></el-form-item>
            <el-button :loading="ls.saving" @click="liftStop">签批解除停产</el-button>
          </el-form>
        </template>

        <h4 class="sec">向监管部门报告</h4>
        <div v-if="!dr.recall.qualityIssue && !dr.recall.reports.length" class="muted small">非产品质量问题的召回，不要求报告；需要时也可以登记。</div>
        <el-table v-if="dr.recall.reports.length" :data="dr.recall.reports" size="small">
          <el-table-column label="类型" width="100"><template #default="{ row }">{{ row.kindLabel }}</template></el-table-column>
          <el-table-column prop="reportDate" label="报告日期" width="110" />
          <el-table-column label="报告部门 / 回执" min-width="180"><template #default="{ row }">{{ row.authority }}<div v-if="row.reportRef" class="muted small mono">{{ row.reportRef }}</div><div v-if="row.note" class="muted small">{{ row.note }}</div></template></el-table-column>
          <el-table-column label="登记" width="140"><template #default="{ row }"><span class="small">{{ row.createdBy }}</span><div class="muted small">{{ fmtTime(row.createdAt) }}</div></template></el-table-column>
        </el-table>
        <el-alert v-else-if="dr.recall.qualityIssue" type="warning" show-icon :closable="false"
                  title="因产品质量问题的召回，要向所在地省级药品监督管理部门报告召回和处理情况。关闭召回前至少要登记一次报告，关闭后再登记召回总结。" />
        <el-form v-if="isQa" label-position="top" class="rp-form" style="margin-top:8px" @submit.prevent>
          <el-form-item label="报告类型">
            <el-select v-model="rr.kind" style="width:100%">
              <el-option v-for="k in reportKinds" :key="k.value" :label="k.label" :value="k.value" :disabled="k.value === 'SUMMARY' && dr.recall.status === 'OPEN'" />
            </el-select>
          </el-form-item>
          <el-form-item label="报告日期"><el-date-picker v-model="rr.reportDate" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="(d) => d > new Date()" /></el-form-item>
          <el-form-item label="报告的部门"><el-input v-model="rr.authority" maxlength="100" placeholder="如：某省药品监督管理局" /></el-form-item>
          <el-form-item label="回执或文号（可选）"><el-input v-model="rr.reportRef" maxlength="100" /></el-form-item>
          <el-form-item label="说明（可选）" class="rp-wide"><el-input v-model="rr.note" maxlength="500" placeholder="报告方式、内容要点" @keydown.enter.prevent="addReport" /></el-form-item>
          <div class="rp-wide"><el-button type="primary" plain :loading="rr.saving" @click="addReport">登记报告</el-button><span class="muted small" style="margin-left:8px">报告回执可以传到下面的附件</span></div>
        </el-form>

        <h4 class="sec">附件</h4>
        <AttachmentList owner-type="RECALL" :owner-id="dr.recall.id" :can-upload="auth.canAttach()" title="召回附件（通知函、回收与销毁记录）" />

        <template v-if="dr.recall.status === 'OPEN' && isQso">
          <h4 class="sec">关闭召回</h4>
          <el-form label-position="top" @submit.prevent>
            <el-form-item label="召回总结"><el-input v-model="dr.conclusion" type="textarea" :rows="3" maxlength="1000" placeholder="回收情况、未回收部分的处理、批次最终处置" /></el-form-item>
            <el-form-item label="签批密码（本人登录密码）"><el-input v-model="dr.password" type="password" show-password autocomplete="current-password" /></el-form-item>
            <el-button type="primary" :loading="dr.saving" :disabled="dr.recall.qualityIssue && !dr.recall.reports.length" @click="closeRecall">签批关闭召回</el-button>
          </el-form>
        </template>
      </template>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import BatchNo from '../components/BatchNo.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import StatusTag from '../components/StatusTag.vue'
import AttachmentList from '../components/AttachmentList.vue'
import ExportButton from '../components/ExportButton.vue'
import ListCapHint from '../components/ListCapHint.vue'
import AdverseFields from '../components/AdverseFields.vue'
import CauseCheckPane from '../components/CauseCheckPane.vue'
import ComplaintDrawer from '../components/ComplaintDrawer.vue'
import VigilanceStaffPane from '../components/VigilanceStaffPane.vue'
import RecallDrillPane from '../components/RecallDrillPane.vue'
import { useAuth } from '../stores/auth'
import { ADVERSE_REPORT_DAYS, COMPLAINT_CATEGORY, COMPLAINT_CHANNELS, SEVERITY, daysFromToday, fmtQty, fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

const narrow = window.innerWidth < 640 // 手机上把生产方并进第一列，登记按钮不用横向滚动就能看到

const auth = useAuth()
const route = useRoute()
const router = useRouter()
const rd = useRefData()
const tab = ref(['staff', 'causeChecks', 'recalls', 'drills', 'analytics', 'closure'].includes(route.query.tab) ? route.query.tab : 'complaints')
const complaints = ref([])
const recalls = ref([])
const evReport = ref(null)
const closureBoard = ref(null)
const closureFilter = ref('ALL')
const filteredClosureRows = computed(() => {
  const list = closureBoard.value?.rows || []
  return closureFilter.value === 'ALL' ? list : list.filter((r) => r.riskLevel === closureFilter.value)
})
function openClosureItem(row) {
  if (row.itemType === 'ADVERSE_REPORT') {
    tab.value = 'complaints'
    cf.status = 'OPEN'
    cf.category = 'ADVERSE'
  } else {
    tab.value = 'recalls'
    const target = recalls.value.find((r) => r.recallNo === row.refNo)
    if (target) showRecall(target.id)
  }
}
const fgBatches = ref([])

const isQa = computed(() => auth.hasAny('QA', 'QSO'))
const isQso = computed(() => auth.hasAny('QSO'))
const canLog = computed(() => auth.hasAny('ADMIN', 'SALES', 'QA', 'QSO'))
const canNotify = computed(() => auth.hasAny('QA', 'QSO', 'SALES'))
const canReturn = computed(() => auth.hasAny('ADMIN', 'SALES', 'WAREHOUSE'))

const loader = useLoader(async () => {
  const [cs, rs, rep, cb] = await Promise.all([
    http.get('/complaints'),
    http.get('/recalls'),
    http.get('/analytics/quality-events'),
    http.get('/analytics/quality-events/closure-board')
  ])
  complaints.value = cs
  recalls.value = rs
  evReport.value = rep
  closureBoard.value = cb
  if (dr.recall) dr.recall = rs.find((r) => r.id === dr.recall.id) || null
})
const load = () => loader.run()

const cf = reactive({ status: 'OPEN', category: '' })
const ct = usePaged(complaints, {
  match: textMatch('complaintNo', 'itemName', 'batchNo', 'description', 'channel', 'customerName'),
  extra: (r) => (!cf.status || r.status === cf.status) && (!cf.category || r.category === cf.category)
})
const rf = reactive({ status: '' })
const rt = usePaged(recalls, {
  match: textMatch('recallNo', 'itemName', 'batchNo', 'reason'),
  extra: (r) => !rf.status || r.status === rf.status
})
const openComplaintCount = computed(() => complaints.value.filter((c) => c.status === 'OPEN').length)
const openRecallCount = computed(() => recalls.value.filter((r) => r.status === 'OPEN').length)
// 还在外面的量：发出减去不是这次召回收回的退货。否则退货转可售再发出的，回收率永远到不了 100%
const outstanding = (r) => Number(r.shippedQty) - Number(r.returnedQty || 0)
const pctOf = (a, b) => (Number(b) > 0 ? Math.min(100, Math.round((Number(a) / Number(b)) * 100)) : 0)

// ---------- 投诉 ----------
const cd = reactive({ visible: false, saving: false })
const batchesOfItem = computed(() => fgBatches.value.filter((b) => b.itemId === cd.itemId))

async function openComplaint() {
  Object.assign(cd, {
    visible: true, saving: false, receivedDate: today(), channel: '电商平台', customerId: null, consumer: '',
    itemId: null, batchNo: '', category: 'QUALITY', severity: 'NORMAL', description: '', adverse: {}
  })
  if (!fgBatches.value.length) fgBatches.value = (await http.get('/batches')).filter((b) => b.itemType === 'FG')
}

async function submitComplaint() {
  cd.saving = true
  try {
    const { receivedDate, channel, customerId, consumer, itemId, batchNo, category, severity, description, adverse } = cd
    const c = await http.post('/complaints', { receivedDate, channel, customerId, consumer, itemId, batchNo, category, severity, description, adverse: category === 'ADVERSE' ? adverse : null })
    ElMessage.success(`投诉 ${c.complaintNo} 已登记`)
    cd.visible = false
    cf.status = 'OPEN'
    load()
  } finally {
    cd.saving = false
  }
}

// 投诉的处理步骤（指定处理人、监测记录、调查、评价、启动自查）
const hd = reactive({ visible: false, row: null })
const checkId = ref(Number(route.query.check) || 0)
function handle(row) {
  Object.assign(hd, { visible: true, row })
}
function onHandled(v) {
  hd.row = v
  load()
}
function openCheck(id) {
  hd.visible = false
  checkId.value = id
  tab.value = 'causeChecks'
  load()
}

const rp = reactive({ visible: false, saving: false, row: null, reportNo: '', reportedDate: '' })
function openReport(row) {
  Object.assign(rp, { visible: true, saving: false, row, reportNo: '', reportedDate: today() })
}
async function submitReport() {
  rp.saving = true
  try {
    await http.post(`/complaints/${rp.row.id}/report`, { reportNo: rp.reportNo, reportedDate: rp.reportedDate })
    ElMessage.success('已登记监测上报')
    rp.visible = false
    load()
  } finally {
    rp.saving = false
  }
}

const cl = reactive({ visible: false, saving: false, row: null, conclusion: '', capa: '', password: '' })
function openClose(row) {
  Object.assign(cl, { visible: true, saving: false, row, conclusion: '', capa: row.capa || '', password: '' })
}
async function submitClose() {
  cl.saving = true
  try {
    await http.post(`/complaints/${cl.row.id}/close`, { conclusion: cl.conclusion, capa: cl.capa, password: cl.password })
    ElMessage.success('投诉已关闭')
    cl.visible = false
    load()
  } finally {
    cl.saving = false
  }
}

async function voidComplaint(row) {
  const res = await ElMessageBox.prompt('请填写作废原因', `作废投诉 ${row.complaintNo}`, { inputPattern: /\S/, inputErrorMessage: '请填写原因' }).catch(() => null)
  if (!res) return
  const pwd = await ElMessageBox.prompt('请输入签批密码', `确认作废 ${row.complaintNo}`, { inputType: 'password', inputPattern: /\S/, inputErrorMessage: '请输入密码' }).catch(() => null)
  if (!pwd) return
  await http.post(`/complaints/${row.id}/void`, { reason: res.value, password: pwd.value })
  ElMessage.success('投诉已作废')
  load()
}

async function createComplaintCapa(row) {
  const desc = await ElMessageBox.prompt('请填写纠正预防措施内容', `由投诉 ${row.complaintNo} 发起 CAPA`, { inputType: 'textarea', inputPattern: /\S/, inputErrorMessage: '请填写措施内容' }).catch(() => null)
  if (!desc) return
  const owner = await ElMessageBox.prompt('请填写负责人', `CAPA 负责人 · ${row.complaintNo}`, { inputPattern: /\S/, inputErrorMessage: '请填写负责人' }).catch(() => null)
  if (!owner) return
  await http.post(`/qms/complaints/${row.id}/capa`, { sourceType: 'COMPLAINT', actionType: 'CORRECTIVE', description: desc.value, owner: owner.value, dueDate: daysFromToday(30) })
  ElMessage.success('已从投诉发起 CAPA')
}

async function createRecallCapa(recall) {
  const desc = await ElMessageBox.prompt('请填写纠正预防措施内容', `由召回 ${recall.recallNo} 发起 CAPA`, { inputType: 'textarea', inputPattern: /\S/, inputErrorMessage: '请填写措施内容' }).catch(() => null)
  if (!desc) return
  const owner = await ElMessageBox.prompt('请填写负责人', `CAPA 负责人 · ${recall.recallNo}`, { inputPattern: /\S/, inputErrorMessage: '请填写负责人' }).catch(() => null)
  if (!owner) return
  await http.post(`/qms/recalls/${recall.id}/capa`, { sourceType: 'RECALL', actionType: 'CORRECTIVE', description: desc.value, owner: owner.value, dueDate: daysFromToday(30) })
  ElMessage.success('已从召回发起 CAPA')
}

// ---------- 召回 ----------
const rc = reactive({ visible: false, saving: false, complaint: null, batchNo: '', recallLevel: 'LEVEL_2', extraBatchNos: '', reason: '', password: '', preview: null, qualityIssue: true, stopProduction: true })
const impact = computed(() => {
  const byCustomer = {}
  for (const s of rc.preview?.shipments || []) byCustomer[s.customerName] = (byCustomer[s.customerName] || 0) + Number(s.qty)
  return { customers: Object.keys(byCustomer), total: Object.values(byCustomer).reduce((a, b) => a + b, 0) }
})

function openRecall(complaint = null) {
  Object.assign(rc, {
    visible: true, saving: false, complaint, batchNo: complaint?.batchNo || '', recallLevel: 'LEVEL_2', extraBatchNos: '', password: '', preview: null, qualityIssue: true, stopProduction: true,
    reason: complaint ? `${complaint.categoryLabel}投诉 ${complaint.complaintNo}：${complaint.description}` : ''
  })
  previewRecall()
}

const previewReq = latestOnly()

async function previewRecall() {
  const current = previewReq()
  rc.preview = null
  if (!rc.batchNo.trim()) return
  try {
    const tr = await http.get(`/trace/${encodeURIComponent(rc.batchNo.trim())}`, { silent: true })
    // 预览决定签批人看到的客户名单，不能是上一个批号的
    if (!current()) return
    if (tr.batch.itemType !== 'FG') return ElMessage.warning('召回针对成品批次；物料问题请在批次追溯里冻结受影响批次')
    rc.preview = tr
  } catch (e) {
    if (current()) ElMessage.warning(e.message)
  }
}

async function submitRecall() {
  rc.saving = true
  try {
    const extra = rc.extraBatchNos.split(/[,，\s]+/).map(s => s.trim()).filter(Boolean)
    const r = await http.post('/recalls', {
      batchNo: rc.batchNo.trim(), complaintId: rc.complaint?.id || null, reason: rc.reason, password: rc.password,
      qualityIssue: rc.qualityIssue, stopProduction: rc.stopProduction, recallLevel: rc.recallLevel, extraBatchNos: extra
    })
    ElMessage.success(`召回 ${r.recallNo} 已发起，批次已冻结${r.stopProduction ? '，已停止生产' : ''}`)
    rc.visible = false
    tab.value = 'recalls'
    await load()
    showRecall(r.id)
  } finally {
    rc.saving = false
  }
}

const dr = reactive({ visible: false, saving: false, recall: null, conclusion: '', password: '' })
const reportKinds = [{ value: 'PLAN', label: '召回计划' }, { value: 'PROGRESS', label: '进展报告' }, { value: 'SUMMARY', label: '召回总结' }]
const rr = reactive({ saving: false, kind: 'PLAN', reportDate: '', authority: '', reportRef: '', note: '' })
const ls = reactive({ saving: false, reason: '', password: '' })
function showRecall(id) {
  const r = recalls.value.find((x) => x.id === id)
  if (!r) return
  Object.assign(dr, { visible: true, saving: false, recall: r, conclusion: '', password: '' })
  resetReportForm(r)
  Object.assign(ls, { saving: false, reason: '', password: '' })
}

function resetReportForm(r) {
  Object.assign(rr, { saving: false, kind: r.status === 'OPEN' ? (r.reports.length ? 'PROGRESS' : 'PLAN') : 'SUMMARY', reportDate: today(),
    authority: r.reports.length ? r.reports[r.reports.length - 1].authority : '', reportRef: '', note: '' })
}

function reportMissing(r) {
  if (!r.qualityIssue) return false
  return r.status === 'OPEN' ? !r.reports.length : !r.reports.some((x) => x.kind === 'SUMMARY')
}

async function addReport() {
  if (rr.saving) return
  rr.saving = true
  try {
    dr.recall = await http.post(`/recalls/${dr.recall.id}/reports`, { kind: rr.kind, reportDate: rr.reportDate, authority: rr.authority, reportRef: rr.reportRef, note: rr.note })
    ElMessage.success('已登记报告')
    resetReportForm(dr.recall)
    load()
  } finally {
    rr.saving = false
  }
}

// 受托厂没在门户确认的，登记线下通知停产的情况
const sn = reactive({ visible: false, saving: false, row: null, method: 'PHONE', receiver: '', notifiedAt: '', note: '' })
const STOP_NOTICE_METHODS = [{ value: 'PHONE', label: '电话' }, { value: 'WRITTEN', label: '书面或邮件' }, { value: 'ON_SITE', label: '当面' }]
function openStopNotice(row) {
  Object.assign(sn, { visible: true, saving: false, row, method: 'PHONE', receiver: '', notifiedAt: '', note: '' })
}
async function saveStopNotice() {
  if (sn.saving) return
  if (!sn.receiver.trim() || !sn.notifiedAt) return ElMessage.warning('请填写接收人和通知时间')
  sn.saving = true
  try {
    dr.recall = await http.post(`/recalls/${dr.recall.id}/stop-orders/${sn.row.moId}/notice`, { method: sn.method, receiver: sn.receiver, notifiedAt: sn.notifiedAt, note: sn.note })
    ElMessage.success('已登记停产通知')
    sn.visible = false
    load()
  } finally {
    sn.saving = false
  }
}

async function liftStop() {
  if (ls.saving) return
  ls.saving = true
  try {
    dr.recall = await http.post(`/recalls/${dr.recall.id}/lift-stop`, { reason: ls.reason, password: ls.password })
    ElMessage.success('已解除停产')
    load()
  } finally {
    ls.saving = false
  }
}

async function notify(row) {
  let note
  try {
    const res = await ElMessageBox.prompt(`确认已通知 ${row.customerName} 停止销售并退回批次 ${dr.recall.batchNo}？`, '标记已通知', {
      inputPlaceholder: '通知方式和对接人（可选），如：电话通知采购张经理', confirmButtonText: '标记已通知', cancelButtonText: '取消'
    })
    note = res.value
  } catch {
    return
  }
  await http.post(`/recalls/notices/${row.id}/notify`, { note })
  ElMessage.success('已记录通知')
  load()
}

function goRecover(row) {
  router.push({ path: '/returns', query: { customerId: row.customerId, recallId: dr.recall.id } })
}

async function closeRecall() {
  dr.saving = true
  try {
    dr.recall = await http.post(`/recalls/${dr.recall.id}/close`, { conclusion: dr.conclusion, password: dr.password })
    ElMessage.success(dr.recall.qualityIssue ? '召回已关闭，请向监管部门报告处理情况后登记召回总结' : '召回已关闭')
    resetReportForm(dr.recall)
    load()
  } finally {
    dr.saving = false
  }
}

onMounted(async () => {
  await Promise.all([load(), rd.load()])
  if (route.query.recall) showRecall(Number(route.query.recall))
})
</script>

<style scoped>
.rc-opts { display: grid; gap: 4px; margin: -4px 0 12px; }
.rc-opts :deep(.el-checkbox) { white-space: normal; height: auto; align-items: flex-start; }
.rc-opts :deep(.el-checkbox__label) { line-height: 1.5; }
.rp-form { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 12px; }
.rp-wide { grid-column: 1 / -1; }
@media (max-width: 768px) { .rp-form { grid-template-columns: 1fr; } }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.kpi-card { padding: 14px 16px; border-radius: 14px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; }
.kpi-card.warn { border-color: var(--el-color-danger-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
.ana-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 14px; }
.detail { display: grid; gap: 6px; padding: 4px 56px 8px; line-height: 1.6; }
.prog { display: grid; grid-template-columns: 32px 1fr auto; gap: 8px; align-items: center; }
.impact { padding: 12px 16px; margin-bottom: 14px; display: grid; gap: 4px; border-radius: 14px; }
.sec { margin: 20px 0 10px; font-size: 14px; }
</style>
