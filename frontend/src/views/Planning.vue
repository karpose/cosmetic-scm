<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>APS / MRP 计划中心</h2>
        <p>覆盖需求预测（含 S&OP 人工修正）、再订货点与确定性订货核算、含损耗/安全库存/寄售余料的 MRP 与分时段计划、齐套预检、有限产能排程（APS）及 ATP/CTP 交期承诺。</p>
      </div>
      <div class="toolbar">
        <el-button size="small" @click="openParamsDialog">计划参数与产能</el-button>
        <ExportButton v-if="tab === 'kitting'" report="planning-kitting" label="导出齐套预检" />
        <ExportButton v-else-if="tab === 'timephased'" report="planning-mrp-timephased" label="导出分时段 MRP" />
        <ExportButton v-else-if="tab === 'aps'" report="planning-aps-schedule" label="导出 APS 排程" />
        <el-button v-else size="small" :loading="exportingFg" @click="exportFgCustom">导出补货建议</el-button>
      </div>
    </div>

    <div v-if="rows.length" class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">在售成品 SKU</div>
        <div class="kpi-val mono">{{ planSummary.totalFg }}</div>
        <div class="kpi-sub">待审订货需求 {{ fmtQty(planSummary.totalFirmDemand) }}</div>
      </div>
      <div class="kpi-card" :class="{ danger: planSummary.belowRop > 0 }">
        <div class="kpi-label">低于再订货点</div>
        <div class="kpi-val mono">{{ planSummary.belowRop }} <span class="kpi-unit">个</span></div>
        <div class="kpi-sub">已自动勾选待补产 SKU</div>
      </div>
      <div class="kpi-card" :class="{ warn: planSummary.nearExpirySkus > 0 }">
        <div class="kpi-label">含临期库存成品</div>
        <div class="kpi-val mono">{{ planSummary.nearExpirySkus }} <span class="kpi-unit">个</span></div>
        <div class="kpi-sub">临期总量 {{ fmtQty(planSummary.totalNearExpiry) }}</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">建议补产总量</div>
        <div class="kpi-val mono">{{ fmtQty(planSummary.totalSuggested) }}</div>
        <div class="kpi-sub">按起订量与倍数取整后汇总</div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg" @tab-change="onTabChange">
      <el-tab-pane label="成品补货与 MRP" name="replenish" />
      <el-tab-pane v-if="auth.canSeeFormula()" :label="`齐套预检（${kittingShortageCount} 预警）`" name="kitting" />
      <el-tab-pane v-if="auth.canSeeFormula()" label="分时段 MRP" name="timephased" />
      <el-tab-pane label="APS 排程与 ATP" name="aps" />
      <el-tab-pane label="S&OP 预测与快照" name="governance" />
    </el-tabs>

    <!-- TAB 1: 成品补货与 MRP -->
    <template v-if="tab === 'replenish'">
      <el-card shadow="never" body-style="padding:14px 18px">
        <div class="params">
          <label>观察近 <el-input-number v-model="p.windowDays" :min="7" :max="365" :controls="false" size="small" /> 天出库</label>
          <label>默认周期 <el-input-number v-model="p.leadDays" :min="0" :max="180" :controls="false" size="small" /> 天</label>
          <label>安全库存 <el-input-number v-model="p.safetyDays" :min="0" :max="180" :controls="false" size="small" /> 天</label>
          <label>每次补够 <el-input-number v-model="p.coverDays" :min="0" :max="365" :controls="false" size="small" /> 天</label>
          <label><el-switch id="pl-forecast" v-model="p.useForecast" @change="load" /> 按未来 3 个月预测（含修正）</label>
          <label><el-switch id="pl-excl-near" v-model="p.excludeNearExpiry" @change="load" /> 剔除临期库存</label>
          <el-button :loading="loader.loading.value" @click="load">重新计算</el-button>
          <el-button v-if="canMo || canPo" type="success" plain size="small" @click="openSnapshotDialog">保存计划快照</el-button>
        </div>
        <p class="muted small formula">再订货点 = 日均 × 综合周期（生产 + 备料 + 检验）+ 日均 × 安全天数；净可用已扣减待审核经销商订货单；勾选「剔除临期库存」时将排除剩余效期不足 50% 的批次。</p>
      </el-card>

      <el-card shadow="never" body-style="padding:0 0 8px">
        <template #header>
          <div class="card-h">
            <span><b>成品补货建议</b> <span v-if="fgPlanValue" class="muted small">勾选计划物料成本约 <b class="mono">{{ fmtMoney(fgPlanValue) }}</b></span></span>
            <span class="toolbar">
              <span class="muted small">已选 {{ chosen.length }} 个</span>
              <el-button v-if="auth.canSeeFormula()" :disabled="!chosen.length" :loading="m.loading" @click="calcMaterials">计算物料需求</el-button>
              <el-button v-if="canMo" type="primary" :disabled="!chosen.length" :loading="creatingMo" @click="createMos">原子生成生产 / 委托单</el-button>
            </span>
          </div>
        </template>
        <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
        <el-table v-else ref="fgTable" :data="rows" v-loading="loader.loading.value" empty-text="没有在售成品" @selection-change="(s) => (chosen = s)">
          <el-table-column type="selection" width="44" />
          <el-table-column label="成品" min-width="165"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}</div></template></el-table-column>
          <el-table-column label="近 3 月净出库" width="205">
            <template #default="{ row }"><span v-for="mq in row.monthly" :key="mq.month" class="mq"><span class="muted small">{{ mq.month.slice(5) }}月</span> <span class="mono">{{ fmtQty(mq.qty) }}</span></span></template>
          </el-table-column>
          <el-table-column label="未来 3 个月预测" width="210">
            <template #default="{ row }">
              <template v-if="row.forecastMethod !== '无历史'"><span v-for="mq in row.forecast" :key="mq.month" class="mq"><span class="muted small">{{ mq.month.slice(5) }}月</span> <span class="mono">{{ fmtQty(mq.qty) }}</span></span></template>
              <div class="small" :class="row.hasForecastOverride ? 'primary-txt' : 'muted'">{{ row.forecastMethod }}</div>
            </template>
          </el-table-column>
          <el-table-column label="日均" width="75" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(Number(row.dailyDemand).toFixed(1)) }}</span></template></el-table-column>
          <el-table-column label="可售 / 待审订货" width="135" align="right">
            <template #default="{ row }">
              <span class="mono">{{ fmtQty(row.available) }}</span>
              <div v-if="Number(row.nearExpiry)" class="small warn">临期 {{ fmtQty(row.nearExpiry) }}</div>
              <div v-if="Number(row.firmDemand) > 0" class="small danger-txt">待审订货 {{ fmtQty(row.firmDemand) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="待放行 / 在制" width="115" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.pendingRelease) }} / {{ fmtQty(row.wip) }}</span></template></el-table-column>
          <el-table-column label="可售天" width="75" align="right"><template #default="{ row }"><span class="mono">{{ row.daysOfSupply ?? '—' }}</span></template></el-table-column>
          <el-table-column label="再订货点 / 周期" width="155" align="right">
            <template #default="{ row }">
              <span class="mono">{{ fmtQty(row.reorderPoint) }}</span>
              <div class="muted small">{{ row.leadDays }} 天</div>
              <div class="muted small">
                {{ row.factoryLeadDays == null ? '默认周期' : `生产 ${row.factoryLeadDays} 天` }}
                <template v-if="row.factoryLeadDays != null && row.materialLeadDays"> + 备料 {{ row.materialLeadDays }} 天</template>
                <template v-if="row.qcLeadDays"> + 检验 {{ row.qcLeadDays }} 天</template>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="判断" width="100">
            <template #default="{ row }">
              <el-tag v-if="row.belowReorderPoint" type="danger" size="small" disable-transitions><el-icon class="ti"><WarningFilled /></el-icon>需补货</el-tag>
              <el-tag v-else-if="Number(row.dailyDemand) === 0" type="info" size="small" disable-transitions>无需求</el-tag>
              <el-tag v-else type="success" size="small" disable-transitions><el-icon class="ti"><CircleCheckFilled /></el-icon>充足</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="计划数量" width="145">
            <template #default="{ row }">
              <el-input-number aria-label="建议生产数量" v-model="qty[row.itemId]" :min="0" :step="100" :precision="0" :controls="false" size="small" style="width:100%" />
              <div v-if="fgNote(row)" class="small warn">{{ fgNote(row) }}</div>
              <div v-else-if="raised(row)" class="muted small">取整后够卖 {{ row.coverAfterDays }} 天</div>
            </template>
          </el-table-column>
          <el-table-column label="生产方" width="160">
            <template #default="{ row }">
              <el-select aria-label="生产方" v-model="factory[row.itemId]" size="small" placeholder="选择生产方">
                <el-option v-for="f in orderFactories" :key="f.id" :value="f.id" :label="f.name" :disabled="!f.usable" />
              </el-select>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card v-if="m.rows" shadow="never" body-style="padding:0 0 8px">
        <template #header>
          <div class="card-h">
            <span><b>品牌供料物料需求（含损耗、安全库存与寄售余料）</b> <span v-if="buyValue" class="muted small">采购金额约 <b class="mono">{{ fmtMoney(buyValue) }}</b></span></span>
            <span class="toolbar">
              <span class="muted small">需采 {{ toBuy.length }} 种，{{ supplierGroups.length }} 家供应商</span>
              <el-button v-if="canPo" type="primary" :disabled="!toBuy.length" :loading="creatingPo" @click="createPos">原子生成采购单</el-button>
              <el-button v-else-if="canApply(auth)" type="primary" :disabled="!toBuy.length" @click="requestMaterials">提交采购申请</el-button>
            </span>
          </div>
        </template>
        <el-table :data="m.rows" empty-text="所选成品没有品牌供料物料">
          <el-table-column label="物料" min-width="155"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}</div></template></el-table-column>
          <el-table-column label="用于" min-width="155"><template #default="{ row }"><div v-for="u in row.usedBy" :key="u" class="small">{{ u }}</div></template></el-table-column>
          <el-table-column label="毛需求(含损)" width="115" align="right">
            <template #default="{ row }">
              <span class="mono">{{ fmtQty(row.gross) }}</span>
              <div v-if="Number(row.scrapQty) > 0" class="muted small">损耗 +{{ fmtQty(row.scrapQty) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="占用 / 安全库存" width="125" align="right">
            <template #default="{ row }">
              <span class="mono">{{ fmtQty(row.openOrders) }}</span>
              <div v-if="Number(row.safetyStock) > 0" class="small primary-txt">安全 {{ fmtQty(row.safetyStock) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="在库 / 余料 / 待检 / 在途" width="185" align="right">
            <template #default="{ row }">
              <span class="mono">{{ fmtQty(row.onHand) }} / {{ fmtQty(row.consignmentFree) }} / {{ fmtQty(row.quarantine) }} / {{ fmtQty(row.onOrder) }}</span>
              <div v-if="Number(row.requested) > 0" class="small"><router-link to="/purchase?tab=requests" class="link">已申请 {{ fmtQty(row.requested) }}</router-link></div>
            </template>
          </el-table-column>
          <el-table-column label="净需求" width="95" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.need) }}</span></template></el-table-column>
          <el-table-column label="采购数量" width="145">
            <template #default="{ row }">
              <el-input-number aria-label="建议采购数量" v-model="buy[row.itemId]" :min="0" :precision="row.itemType === 'PK' ? 0 : 4" :controls="false" size="small" style="width:100%" /> <span class="muted small">{{ row.unit }}</span>
              <div v-if="buyNote(row)" class="small warn">{{ buyNote(row) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="最快到货" width="115">
            <template #default="{ row }"><template v-if="row.leadDays != null"><span class="mono">{{ daysFromToday(row.leadDays) }}</span><div class="muted small">{{ row.leadDays }}天{{ row.qcLeadDays > 0 ? `(含检${row.qcLeadDays})` : '' }}</div></template><span v-else class="muted small">没登记周期</span></template>
          </el-table-column>
          <el-table-column label="供应商" width="180">
            <template #default="{ row }">
              <el-select aria-label="供应商" v-model="supplier[row.itemId]" size="small" placeholder="选择供应商" @change="resize(row)">
                <el-option v-for="s in rd.suppliers.value" :key="s.id" :value="s.id" :label="s.name" :disabled="!s.usable" />
              </el-select>
              <div v-if="sources.note(supplier[row.itemId], row.itemId)" class="small warn">{{ sources.of(supplier[row.itemId], row.itemId).stateLabel }}{{ sources.of(supplier[row.itemId], row.itemId).blocked ? '，不能下单' : '' }}</div>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- TAB 2: 待发料工单齐套预检 -->
    <el-card v-else-if="tab === 'kitting'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="card-h">
          <span><b>待发料生产 / 委托单齐套预检</b> <span class="muted small">按优先级与计划日期模拟占料，自动核对 PO 交期与开工前效期。</span></span>
          <span class="toolbar">
            <el-radio-group v-model="kittingFilter" size="small">
              <el-radio-button value="">全部（{{ kitting.length }}）</el-radio-button>
              <el-radio-button value="READY">已齐套</el-radio-button>
              <el-radio-button value="WAIT_INBOUND">待检/在途可补</el-radio-button>
              <el-radio-button value="SHORTAGE">缺料需采购</el-radio-button>
            </el-radio-group>
            <el-button size="small" :loading="kittingLoading" @click="loadKitting">刷新预检</el-button>
          </span>
        </div>
      </template>
      <el-table :data="filteredKitting" v-loading="kittingLoading" size="small" empty-text="当前没有待发料的生产或委托单">
        <el-table-column label="生产单 / 优先级" width="165">
          <template #default="{ row }">
            <span class="mono">{{ row.moNo }}</span>
            <el-tag size="small" type="info" style="margin-left:4px">P{{ row.priority }}</el-tag>
            <div class="muted small">{{ row.moTypeLabel }} · 完工 {{ row.plannedDate }}</div>
            <div v-if="row.needBy" class="muted small">最晚齐料 {{ row.needBy }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="factoryName" label="生产方" min-width="110" />
        <el-table-column label="成品 / 计划量" min-width="150">
          <template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }} × {{ fmtQty(row.plannedQty) }}</div></template>
        </el-table-column>
        <el-table-column label="齐套率" width="105" align="right">
          <template #default="{ row }"><span class="mono">{{ row.kittingPct }}%</span><div class="muted small mono">{{ row.readyItems }} / {{ row.totalBrandItems }} 项</div></template>
        </el-table-column>
        <el-table-column label="状态" width="115">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'READY' ? 'success' : row.status === 'WAIT_INBOUND' ? 'warning' : 'danger'" disable-transitions>{{ row.statusLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="缺料明细、交期与效期预警" min-width="290">
          <template #default="{ row }">
            <template v-if="row.shortages?.length">
              <div v-for="s in row.shortages" :key="s.itemId" class="small" style="margin-bottom:3px">
                <b>{{ s.itemName }}</b> 缺 <span class="mono danger-txt">{{ fmtQty(s.shortQty) }} {{ s.unit }}</span>
                <el-tag v-if="s.poLate" size="small" type="danger" style="margin-left:4px">在途交期晚于齐料日</el-tag>
                <el-tag v-if="Number(s.expiringBeforePlanQty) > 0" size="small" type="warning" style="margin-left:4px">开工前过期 {{ fmtQty(s.expiringBeforePlanQty) }}</el-tag>
                <div class="muted">{{ s.supplyHint }}</div>
              </div>
            </template>
            <span v-else class="muted small">品牌供料已全部齐套，可直接发料</span>
          </template>
        </el-table-column>
        <el-table-column label="" width="95" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canApply(auth) && toRequest(row).length" size="small" :aria-label="`${row.moNo} 申请采购`" @click="requestFor(row)">申请采购</el-button>
            <router-link v-else to="/production" class="small">去发料 →</router-link>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- TAB 3: 分时段 MRP -->
    <el-card v-else-if="tab === 'timephased'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="card-h">
          <span><b>分时段 MRP（按周时间栅格）</b> <span class="muted small">结合在制工单最晚齐料日、在途采购承诺交期与安全库存，按周推演预计结存与最早建议下单日。</span></span>
          <span class="toolbar">
            <el-select v-model="tpWeeks" size="small" style="width:105px" @change="loadTimePhased">
              <el-option :value="4" label="未来 4 周" />
              <el-option :value="8" label="未来 8 周" />
              <el-option :value="12" label="未来 12 周" />
            </el-select>
            <el-button size="small" :loading="tpLoading" @click="loadTimePhased">刷新时间栅格</el-button>
          </span>
        </div>
      </template>
      <el-table :data="tpRows" v-loading="tpLoading" size="small" empty-text="当前未来周期内无待消耗物料需求">
        <el-table-column label="物料" min-width="150" fixed="left">
          <template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }} ({{ row.unit }})</div></template>
        </el-table-column>
        <el-table-column label="期初 / 安全" width="110" align="right">
          <template #default="{ row }"><span class="mono">{{ fmtQty(row.openingAvailable) }}</span><div class="muted small">安全 {{ fmtQty(row.safetyStock) }}</div></template>
        </el-table-column>
        <el-table-column label="总缺口 / 建议下单" width="135" align="right">
          <template #default="{ row }">
            <span class="mono" :class="{ 'danger-txt': Number(row.totalShortage) > 0 }">{{ fmtQty(row.totalShortage) }}</span>
            <div v-if="row.earliestOrderDate" class="small warn">下单 {{ row.earliestOrderDate }}</div>
          </template>
        </el-table-column>
        <el-table-column v-for="(b, idx) in tpWeekHeaders" :key="b.weekLabel" :label="`${b.weekLabel} (${b.weekStart.slice(5)})`" min-width="115" align="right">
          <template #default="{ row }">
            <template v-if="row.buckets && row.buckets[idx]">
              <div class="mono small">需 {{ fmtQty(row.buckets[idx].grossReq) }} / 到 {{ fmtQty(row.buckets[idx].scheduledReceipt) }}</div>
              <div class="mono small" :class="Number(row.buckets[idx].netShortage) > 0 ? 'danger-txt bold' : 'muted'">
                {{ Number(row.buckets[idx].netShortage) > 0 ? `缺 ${fmtQty(row.buckets[idx].netShortage)}` : `余 ${fmtQty(row.buckets[idx].projectedEnd)}` }}
              </div>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- TAB 4: APS 有限产能排程与 ATP -->
    <template v-else-if="tab === 'aps'">
      <div v-if="apsBoard" class="kpi-grid" style="grid-template-columns: repeat(5, minmax(0, 1fr))">
        <div class="kpi-card"><div class="kpi-label">在制 / 待排工单</div><div class="kpi-val mono">{{ apsBoard.summary.totalOpenMos }}</div><div class="kpi-sub">自产 {{ apsBoard.summary.ownOpenMos }} · OEM {{ apsBoard.summary.oemOpenMos }}</div></div>
        <div class="kpi-card" :class="{ warn: apsBoard.summary.unassignedWorkAreaMos > 0 }"><div class="kpi-label">未指派产线自产单</div><div class="kpi-val mono">{{ apsBoard.summary.unassignedWorkAreaMos }}</div><div class="kpi-sub">建议指派生产区域</div></div>
        <div class="kpi-card" :class="{ danger: apsBoard.summary.overloadedDays > 0 }"><div class="kpi-label">产能超载日</div><div class="kpi-val mono">{{ apsBoard.summary.overloadedDays }}</div><div class="kpi-sub">超日标准产能上限</div></div>
        <div class="kpi-card" :class="{ danger: apsBoard.summary.conflictDays > 0 }"><div class="kpi-label">产线重叠冲突日</div><div class="kpi-val mono">{{ apsBoard.summary.conflictDays }}</div><div class="kpi-sub">同一产线同日多单</div></div>
        <div class="kpi-card"><div class="kpi-label">已冻结工单</div><div class="kpi-val mono">{{ apsBoard.summary.lockedMos }}</div><div class="kpi-sub">自动重排时跳过</div></div>
      </div>

      <!-- ATP / CTP 交期承诺试算 -->
      <el-card shadow="never" style="margin-bottom:12px" body-style="padding:12px 16px">
        <div class="params">
          <b>ATP / CTP 交期试算</b>
          <el-select v-model="atpForm.itemId" size="small" placeholder="选择成品" style="width:200px" filterable>
            <el-option v-for="r in rows" :key="r.itemId" :value="r.itemId" :label="`${r.code} ${r.name}`" />
          </el-select>
          <label>需求量 <el-input-number v-model="atpForm.qty" :min="1" :step="100" :controls="false" size="small" style="width:90px" /></label>
          <label>效期门槛(%) <el-input-number v-model="atpForm.minShelfPct" :min="0" :max="95" :controls="false" size="small" style="width:70px" /></label>
          <el-button type="primary" size="small" :loading="atpLoading" @click="runAtp">试算最早交期</el-button>
          <span v-if="atpResult" class="small">
            <el-tag :type="atpResult.immediateAtp ? 'success' : atpResult.basis === 'ATP_WIP' ? 'warning' : 'danger'" size="small">{{ atpResult.earliestPromiseDate }}</el-tag>
            <span style="margin-left:6px">{{ atpResult.detail }}</span>
          </span>
        </div>
      </el-card>

      <!-- 资源负荷矩阵（前 14 天） -->
      <el-card shadow="never" style="margin-bottom:12px" body-style="padding:0 0 8px">
        <template #header>
          <div class="card-h">
            <span><b>产线与工厂每日负荷矩阵（近 14 天）</b> <span class="muted small">红色表示超载或产线同日冲突</span></span>
            <span class="toolbar">
              <el-button v-if="canMo" type="primary" size="small" :loading="autoSchedLoading" @click="previewAutoSchedule">智能有限产能重排（预览）</el-button>
              <el-button size="small" :loading="apsLoading" @click="loadAps">刷新排程</el-button>
            </span>
          </div>
        </template>
        <el-table v-if="apsBoard" :data="apsBoard.resources" v-loading="apsLoading" size="small" empty-text="暂无生产资源负荷数据">
          <el-table-column prop="resourceName" label="生产资源" min-width="150" fixed="left" />
          <el-table-column label="日产能 / 换产" width="120" align="right">
            <template #default="{ row }">
              <span class="mono">{{ row.dailyCapacity ? fmtQty(row.dailyCapacity) : '未设' }}</span>
              <div v-if="Number(row.changeoverHours) > 0" class="muted small">清场 {{ row.changeoverHours }}h</div>
            </template>
          </el-table-column>
          <el-table-column v-for="(d, idx) in apsDayHeaders" :key="d" :label="d.slice(5)" width="76" align="center">
            <template #default="{ row }">
              <template v-if="row.days && row.days[idx] && Number(row.days[idx].scheduledQty) > 0">
                <el-tooltip :content="row.days[idx].moNos.join('、')" placement="top">
                  <div class="load-pill" :class="{ bad: row.days[idx].overloaded || row.days[idx].conflict, warn: !row.days[idx].overloaded && row.days[idx].loadPct >= 85 }">
                    {{ row.days[idx].loadPct != null ? `${Math.round(row.days[idx].loadPct)}%` : fmtQty(row.days[idx].scheduledQty) }}
                  </div>
                </el-tooltip>
              </template>
              <span v-else class="muted small">—</span>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 工单排程明细 -->
      <el-card shadow="never" body-style="padding:0 0 8px">
        <template #header><b>工单排程清单</b></template>
        <el-table v-if="apsBoard" :data="apsBoard.orders" size="small" empty-text="当前无在制或待排工单">
          <el-table-column label="工单 / 优先级" width="160">
            <template #default="{ row }"><span class="mono">{{ row.moNo }}</span> <el-tag size="small" type="info">P{{ row.priority }}</el-tag> <el-tag v-if="row.scheduleLocked" size="small" type="warning">锁</el-tag></template>
          </el-table-column>
          <el-table-column prop="factoryName" label="生产方" min-width="110" />
          <el-table-column label="排产产线" width="120"><template #default="{ row }">{{ row.workAreaName || '—' }}</template></el-table-column>
          <el-table-column label="成品 / 剩余量" min-width="150"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ fmtQty(row.remainingQty) }}</div></template></el-table-column>
          <el-table-column label="计划起止" width="180"><template #default="{ row }"><span class="mono">{{ row.plannedStartDate }} ~ {{ row.plannedDate }}</span> <span class="muted small">({{ row.durationDays }}天)</span></template></el-table-column>
          <el-table-column label="状态预警" width="130">
            <template #default="{ row }">
              <el-tag v-if="row.areaConflict" size="small" type="danger">产线冲突</el-tag>
              <el-tag v-else-if="row.overloaded" size="small" type="warning">产能超载</el-tag>
              <el-tag v-else size="small" type="success">正常</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="" width="90" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canMo" size="small" @click="openEditSchedule(row)">调排程</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- TAB 5: S&OP 预测修正与计划快照 -->
    <template v-else-if="tab === 'governance'">
      <el-card shadow="never" style="margin-bottom:12px" body-style="padding:12px 16px">
        <template #header>
          <div class="card-h">
            <span><b>S&OP 人工月度需求预测修正</b> <span class="muted small">用于大促峰值叠加或 NPD 新品首批备货（开启「按未来 3 个月预测」即生效）</span></span>
          </div>
        </template>
        <div v-if="canForecastEdit" class="params" style="margin-bottom:12px">
          <el-select v-model="ovForm.itemId" size="small" placeholder="选择成品" style="width:190px" filterable>
            <el-option v-for="r in rows" :key="r.itemId" :value="r.itemId" :label="`${r.code} ${r.name}`" />
          </el-select>
          <el-input v-model="ovForm.planMonth" size="small" placeholder="月份 YYYY-MM" style="width:120px" />
          <el-input-number v-model="ovForm.forecastQty" :min="0" :step="100" :controls="false" size="small" placeholder="预测量" style="width:100px" />
          <el-input v-model="ovForm.reason" size="small" placeholder="原因（如 618 大促 / 新品首铺）" style="width:220px" />
          <el-button type="primary" size="small" @click="saveOverride">保存修正</el-button>
        </div>
        <el-table :data="overrides" size="small" empty-text="暂无人工预测修正记录">
          <el-table-column prop="planMonth" label="月份" width="100" />
          <el-table-column label="成品" min-width="160"><template #default="{ row }">{{ row.itemName }} <span class="muted small mono">{{ row.itemCode }}</span></template></el-table-column>
          <el-table-column label="修正预测量" width="120" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.forecastQty) }} {{ row.unit }}</span></template></el-table-column>
          <el-table-column prop="reason" label="原因" min-width="180" />
          <el-table-column prop="updatedBy" label="维护人" width="100" />
          <el-table-column label="" width="80">
            <template #default="{ row }"><el-button v-if="canForecastEdit" size="small" type="danger" link @click="removeOverride(row.id)">删除</el-button></template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" body-style="padding:0 0 8px">
        <template #header>
          <div class="card-h">
            <span><b>计划快照与达成率追踪</b></span>
            <el-button v-if="canMo || canPo" type="primary" size="small" @click="openSnapshotDialog">保存当前快照</el-button>
          </div>
        </template>
        <el-table :data="snapshots" size="small" empty-text="暂无已保存的计划快照">
          <el-table-column prop="snapshotNo" label="快照编号" width="170" />
          <el-table-column prop="title" label="标题" min-width="180" />
          <el-table-column label="SKU / 缺货" width="110" align="right"><template #default="{ row }"><span class="mono">{{ row.fgCount }} / {{ row.belowRopCount }}</span></template></el-table-column>
          <el-table-column label="建议总量" width="110" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.totalSuggested) }}</span></template></el-table-column>
          <el-table-column prop="createdBy" label="创建人" width="100" />
          <el-table-column label="操作" width="110">
            <template #default="{ row }"><el-button size="small" @click="viewSnapshot(row.id)">查看达成率</el-button></template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 弹窗：保存计划快照 -->
    <el-dialog v-model="snapDialog" title="保存计划快照" width="440px">
      <el-form label-width="80px" size="small">
        <el-form-item label="快照标题"><el-input v-model="snapForm.title" placeholder="如：2027-01 月度主生产计划" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="snapForm.note" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="snapDialog = false">取消</el-button>
        <el-button type="primary" :loading="snapSaving" @click="confirmSnapshot">保存快照</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗：快照达成率详情 -->
    <el-dialog v-model="snapDetailDialog" title="计划快照达成率追踪" width="880px">
      <template v-if="snapDetail">
        <div class="kpi-grid" style="margin-bottom:12px">
          <div class="kpi-card"><div class="kpi-label">计划总量</div><div class="kpi-val mono">{{ fmtQty(snapDetail.totalPlanned) }}</div></div>
          <div class="kpi-card"><div class="kpi-label">实际已下单</div><div class="kpi-val mono">{{ fmtQty(snapDetail.totalOrdered) }}</div><div class="kpi-sub">下单达成率 {{ snapDetail.overallOrderAttainmentPct ?? '—' }}%</div></div>
          <div class="kpi-card"><div class="kpi-label">实际已完工</div><div class="kpi-val mono">{{ fmtQty(snapDetail.totalCompleted) }}</div><div class="kpi-sub">完工达成率 {{ snapDetail.overallCompletionAttainmentPct ?? '—' }}%</div></div>
          <div class="kpi-card"><div class="kpi-label">快照编号</div><div class="kpi-val mono" style="font-size:14px">{{ snapDetail.header.snapshotNo }}</div><div class="kpi-sub">{{ snapDetail.header.title }}</div></div>
        </div>
        <el-table :data="snapDetail.lines" size="small" max-height="380">
          <el-table-column label="成品" min-width="150"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
          <el-table-column label="建议量" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.suggestedQty) }}</span></template></el-table-column>
          <el-table-column label="确认计划" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.plannedQty) }}</span></template></el-table-column>
          <el-table-column label="实际下单" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.actualOrderedQty) }}</span></template></el-table-column>
          <el-table-column label="下单达成%" width="95" align="right"><template #default="{ row }"><span class="mono">{{ row.orderAttainmentPct ?? '—' }}%</span></template></el-table-column>
          <el-table-column label="实际完工" width="90" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.actualCompletedQty) }}</span></template></el-table-column>
          <el-table-column label="完工达成%" width="95" align="right"><template #default="{ row }"><span class="mono">{{ row.completionAttainmentPct ?? '—' }}%</span></template></el-table-column>
        </el-table>
      </template>
    </el-dialog>

    <!-- 弹窗：调整工单排程 -->
    <el-dialog v-model="schedDialog" :title="`调整排程 · ${schedForm.moNo}`" width="460px">
      <el-form label-width="95px" size="small">
        <el-form-item label="计划开工日"><el-date-picker v-model="schedForm.plannedStartDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="计划完工日"><el-date-picker v-model="schedForm.plannedDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item v-if="schedForm.moType === 'OWN'" label="排产区域">
          <el-select v-model="schedForm.workAreaId" clearable placeholder="选择生产区域" style="width:100%">
            <el-option v-for="w in planParams.workAreas" :key="w.id" :value="w.id" :label="w.name" :disabled="!w.active" />
          </el-select>
        </el-form-item>
        <el-form-item label="优先级(1-100)"><el-input-number v-model="schedForm.priority" :min="1" :max="100" /></el-form-item>
        <el-form-item label="冻结排程"><el-switch v-model="schedForm.scheduleLocked" /> <span class="muted small" style="margin-left:8px">冻结后自动重排不移动该单</span></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="schedDialog = false">取消</el-button>
        <el-button type="primary" :loading="schedSaving" @click="saveSchedule">保存排程</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗：智能重排预览 -->
    <el-dialog v-model="autoDialog" title="APS 有限产能自动顺排预览" width="820px">
      <template v-if="autoPreview">
        <p class="small muted" style="margin-top:0">共评估 {{ autoPreview.evaluatedCount }} 张未冻结待发料工单，其中 <b>{{ autoPreview.changedCount }}</b> 张排期发生调整。</p>
        <el-table :data="autoPreview.moves" size="small" max-height="360">
          <el-table-column prop="moNo" label="工单" width="135" />
          <el-table-column prop="fgName" label="成品" min-width="130" />
          <el-table-column prop="resourceName" label="资源" width="130" />
          <el-table-column label="原排期" width="160"><template #default="{ row }"><span class="mono">{{ row.oldStart || '—' }} ~ {{ row.oldEnd }}</span></template></el-table-column>
          <el-table-column label="新排期" width="160"><template #default="{ row }"><span class="mono" :class="{ 'primary-txt bold': row.changed }">{{ row.newStart }} ~ {{ row.newEnd }}</span></template></el-table-column>
          <el-table-column prop="note" label="依据" min-width="160" />
        </el-table>
      </template>
      <template #footer>
        <el-button @click="autoDialog = false">取消</el-button>
        <el-button type="primary" :disabled="!autoPreview?.changedCount" :loading="autoSchedLoading" @click="applyAutoSchedule">确认应用重排</el-button>
      </template>
    </el-dialog>

    <!-- 弹窗：计划参数与产能主数据维护 -->
    <el-dialog v-model="paramsDialog" title="计划参数与 APS 产能主数据" width="820px">
      <el-tabs v-model="paramsTab">
        <el-tab-pane label="物料安全库存与检验周期" name="items">
          <el-table :data="planParams.items" size="small" max-height="380">
            <el-table-column label="物料" min-width="160"><template #default="{ row }">{{ row.name }} <span class="muted small mono">{{ row.code }} ({{ row.itemType }})</span></template></el-table-column>
            <el-table-column label="安全库存" width="140">
              <template #default="{ row }"><el-input-number v-model="row.safetyStock" :min="0" :controls="false" size="small" style="width:110px" /></template>
            </el-table-column>
            <el-table-column label="标准检验(天)" width="120">
              <template #default="{ row }"><el-input-number v-model="row.qcLeadDays" :min="0" :max="90" :controls="false" size="small" style="width:85px" /></template>
            </el-table-column>
            <el-table-column label="" width="80">
              <template #default="{ row }"><el-button size="small" type="primary" link @click="saveItemParam(row)">保存</el-button></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="自有产线（WorkArea）产能" name="areas">
          <el-table :data="planParams.workAreas" size="small" max-height="380">
            <el-table-column prop="name" label="生产区域" min-width="150" />
            <el-table-column label="日标准产能" width="140"><template #default="{ row }"><el-input-number v-model="row.dailyCapacity" :min="0" :controls="false" size="small" style="width:110px" /></template></el-table-column>
            <el-table-column label="换产清场(小时)" width="130"><template #default="{ row }"><el-input-number v-model="row.changeoverHours" :min="0" :max="72" :controls="false" size="small" style="width:95px" /></template></el-table-column>
            <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" type="primary" link @click="saveAreaCap(row)">保存</el-button></template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="工厂 / OEM 日产能" name="factories">
          <el-table :data="planParams.factories" size="small" max-height="380">
            <el-table-column label="工厂" min-width="180"><template #default="{ row }">{{ row.name }} <span class="muted small mono">{{ row.code }}</span></template></el-table-column>
            <el-table-column label="日标准产能（件/天）" width="160"><template #default="{ row }"><el-input-number v-model="row.dailyCapacity" :min="0" :controls="false" size="small" style="width:120px" /></template></el-table-column>
            <el-table-column label="" width="80"><template #default="{ row }"><el-button size="small" type="primary" link @click="savePartnerCap(row)">保存</el-button></template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-dialog>

    <PurchaseRequestDialog ref="applying" :rd="rd" @saved="onRequested" />
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CircleCheckFilled, WarningFilled } from '@element-plus/icons-vue'
import http from '../api'
import ExportButton from '../components/ExportButton.vue'
import LoadError from '../components/LoadError.vue'
import PurchaseRequestDialog from '../components/PurchaseRequestDialog.vue'
import { useAuth } from '../stores/auth'
import { daysFromToday, fmtMoney, fmtQty, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { useOwnProduction } from '../utils/own'
import { canApply } from '../utils/purchaseRequest'
import { useRefData } from '../utils/refdata'
import { useSourceCheck } from '../utils/sources'
import { lotNote, roundOrder, useSupplyTerms } from '../utils/supplyTerms'

const auth = useAuth()
const router = useRouter()
const rd = useRefData()
const { load: loadOwn, orderFactories } = useOwnProduction(rd)
loadOwn()

const tab = ref('replenish')
const kitting = ref([])
const kittingLoading = ref(false)
const kittingFilter = ref('')
const kittingShortageCount = computed(() => kitting.value.filter((r) => r.status !== 'READY' || r.shortages?.some((s) => s.poLate)).length)
const filteredKitting = computed(() => !kittingFilter.value ? kitting.value : kitting.value.filter((r) => r.status === kittingFilter.value))

async function loadKitting() {
  if (!auth.canSeeFormula()) return
  kittingLoading.value = true
  try { kitting.value = await http.get('/planning/kitting') } finally { kittingLoading.value = false }
}

const p = reactive({ windowDays: 90, leadDays: 30, safetyDays: 15, coverDays: 60, useForecast: false, excludeNearExpiry: false })
const rows = ref([])
const chosen = ref([])
const fgTable = ref(null)
const planSummary = computed(() => ({
  totalFg: rows.value.length,
  belowRop: rows.value.filter((r) => r.belowReorderPoint).length,
  nearExpirySkus: rows.value.filter((r) => Number(r.nearExpiry) > 0).length,
  totalNearExpiry: rows.value.reduce((a, r) => a + Number(r.nearExpiry || 0), 0),
  totalSuggested: rows.value.reduce((a, r) => a + Number(r.suggested || 0), 0),
  totalFirmDemand: rows.value.reduce((a, r) => a + Number(r.firmDemand || 0), 0)
}))
const qty = reactive({})
const factory = reactive({})
const canMo = computed(() => auth.hasAny('ADMIN', 'PRODUCTION'))
const canPo = computed(() => auth.hasAny('ADMIN', 'PURCHASE'))
const canForecastEdit = computed(() => auth.hasAny('ADMIN', 'PRODUCTION', 'SALES'))

const loader = useLoader(async (fresh = false) => {
  rows.value = await http.get('/planning/finished-goods', { params: { ...p, fresh } })
  for (const r of rows.value) {
    qty[r.itemId] = Number(r.suggested)
    factory[r.itemId] = factory[r.itemId] ?? r.factoryId
  }
  fgTerms.load(rows.value.map((r) => r.itemId))
  await nextTick()
  rows.value.filter((r) => r.belowReorderPoint).forEach((r) => fgTable.value?.toggleRowSelection(r, true))
})
const load = () => loader.run(true)

const exportingFg = ref(false)
async function exportFgCustom() {
  exportingFg.value = true
  try {
    const blob = await http.get('/planning/export/fg', { params: { ...p }, responseType: 'blob' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `成品补货建议-${today()}.xlsx`
    a.click()
    URL.revokeObjectURL(url)
  } finally { exportingFg.value = false }
}

const fgTerms = useSupplyTerms()
const fgTerm = (row) => fgTerms.of(factory[row.itemId], row.itemId)
const fgNote = (row) => lotNote(qty[row.itemId], fgTerm(row), row.unit)
const raised = (row) => (row.minOrderQty != null || row.orderMultiple != null) && Number(row.suggested) > Number(row.need) && qty[row.itemId] === Number(row.suggested) && factory[row.itemId] === row.factoryId
const planDays = (row) => {
  const lead = fgTerm(row)?.leadDays
  return (lead == null ? p.leadDays : lead + (row.materialLeadDays || 0)) + (row.qcLeadDays || 0)
}
const planLines = () => chosen.value.filter((r) => qty[r.itemId] > 0).map((r) => ({ fgItemId: r.itemId, qty: qty[r.itemId], factoryId: factory[r.itemId] }))

// ---------- 物料 MRP ----------
const m = reactive({ loading: false, rows: null })
const buy = reactive({})
const supplier = reactive({})
const toBuy = computed(() => (m.rows || []).filter((r) => buy[r.itemId] > 0))
const buyValue = computed(() => toBuy.value.reduce((a, r) => {
  const pr = r.contractPrice ?? r.unitCost
  return a + (pr != null ? Number(pr) * buy[r.itemId] : 0)
}, 0))
const fgPlanValue = computed(() => chosen.value.reduce((a, r) => a + (r.unitCost != null ? Number(r.unitCost) * (qty[r.itemId] || 0) : 0), 0))
const supplierGroups = computed(() => [...new Set(toBuy.value.map((r) => supplier[r.itemId]).filter(Boolean))])

const sources = useSourceCheck()
watch(() => (m.rows || []).map((r) => supplier[r.itemId]).join(), () => sources.check((m.rows || []).map((r) => supplier[r.itemId]), (m.rows || []).map((r) => r.itemId)))

const buyTerms = useSupplyTerms()
const buyTerm = (row) => buyTerms.of(supplier[row.itemId], row.itemId)
const buyNote = (row) => lotNote(buy[row.itemId], buyTerm(row), row.unit)
const resize = (row) => { buy[row.itemId] = roundOrder(row.need, buyTerm(row), row.itemType === 'PK' ? 1 : 0) }

async function calcMaterials() {
  const lines = planLines()
  if (!lines.length) return ElMessage.warning('所选成品的计划数量都是 0')
  m.loading = true
  try {
    m.rows = await http.post('/planning/materials', { lines })
    for (const r of m.rows) {
      buy[r.itemId] = Number(r.suggested)
      supplier[r.itemId] = r.supplierUsable ? r.supplierId : null
    }
    await buyTerms.load(m.rows.map((r) => r.itemId))
  } finally { m.loading = false }
}

// ---------- 批量原子生单 ----------
const creatingMo = ref(false)
const creatingPo = ref(false)

async function createMos() {
  const lines = planLines()
  const days = Object.fromEntries(chosen.value.map((r) => [r.itemId, planDays(r)]))
  if (lines.some((l) => !l.factoryId)) return ElMessage.warning('请为每个勾选的成品选择生产方')
  if (!lines.length) return ElMessage.warning('所选成品的计划数量都是 0')
  creatingMo.value = true
  try {
    const res = await http.post('/planning/batch-mos', {
      lines: lines.map((l) => ({ factoryId: l.factoryId, fgItemId: l.fgItemId, plannedQty: l.qty, plannedDate: daysFromToday(days[l.fgItemId]) }))
    })
    ElMessage.success(`已原子生成 ${res.docNos.join('、')}，请到“生产与委托”发料`)
    router.push('/production')
  } finally { creatingMo.value = false }
}

async function createPos() {
  if (toBuy.value.some((r) => !supplier[r.itemId])) return ElMessage.warning('请为每个要采购的物料选择供应商')
  creatingPo.value = true
  try {
    const res = await http.post('/planning/batch-pos', {
      lines: toBuy.value.map((r) => ({
        supplierId: supplier[r.itemId],
        itemId: r.itemId,
        qty: buy[r.itemId],
        unitPrice: r.supplierId === supplier[r.itemId] && r.contractPrice != null ? r.contractPrice : null,
        taxRate: r.supplierId === supplier[r.itemId] && r.contractTaxRate != null ? r.contractTaxRate : null,
        expectedDate: r.leadDays != null ? daysFromToday(r.leadDays) : null
      }))
    })
    ElMessage.success(`已原子生成采购单 ${res.docNos.join('、')}`)
    router.push('/purchase')
  } finally { creatingPo.value = false }
}

// ---------- 分时段 MRP ----------
const tpWeeks = ref(8)
const tpRows = ref([])
const tpLoading = ref(false)
const tpWeekHeaders = computed(() => tpRows.value[0]?.buckets || [])
async function loadTimePhased() {
  if (!auth.canSeeFormula()) return
  tpLoading.value = true
  try {
    tpRows.value = await http.post('/planning/time-phased-mrp', { weeks: tpWeeks.value, lines: planLines() })
  } finally { tpLoading.value = false }
}

// ---------- APS 排程与 ATP ----------
const apsBoard = ref(null)
const apsLoading = ref(false)
const apsDayHeaders = computed(() => (apsBoard.value?.resources?.[0]?.days || []).slice(0, 14).map((d) => d.date))
async function loadAps() {
  apsLoading.value = true
  try { apsBoard.value = await http.get('/planning/aps/board', { params: { days: 28 } }) } finally { apsLoading.value = false }
}

const atpForm = reactive({ itemId: null, qty: 1000, minShelfPct: 50 })
const atpLoading = ref(false)
const atpResult = ref(null)
async function runAtp() {
  if (!atpForm.itemId) return ElMessage.warning('请选择成品')
  atpLoading.value = true
  try { atpResult.value = await http.get('/planning/aps/atp', { params: { ...atpForm } }) } finally { atpLoading.value = false }
}

const schedDialog = ref(false)
const schedSaving = ref(false)
const schedForm = reactive({ moId: null, moNo: '', moType: '', plannedStartDate: null, plannedDate: null, workAreaId: null, priority: 50, scheduleLocked: false })
async function openEditSchedule(row) {
  if (!planParams.workAreas.length) await loadPlanParams()
  Object.assign(schedForm, {
    moId: row.moId, moNo: row.moNo, moType: row.moType,
    plannedStartDate: row.plannedStartDate, plannedDate: row.plannedDate,
    workAreaId: row.workAreaId, priority: row.priority, scheduleLocked: row.scheduleLocked
  })
  schedDialog.value = true
}
async function saveSchedule() {
  schedSaving.value = true
  try {
    await http.put(`/planning/aps/orders/${schedForm.moId}/schedule`, {
      plannedStartDate: schedForm.plannedStartDate, plannedDate: schedForm.plannedDate,
      workAreaId: schedForm.workAreaId, priority: schedForm.priority, scheduleLocked: schedForm.scheduleLocked
    })
    ElMessage.success('排程已更新')
    schedDialog.value = false
    loadAps()
  } finally { schedSaving.value = false }
}

const autoDialog = ref(false)
const autoSchedLoading = ref(false)
const autoPreview = ref(null)
async function previewAutoSchedule() {
  autoSchedLoading.value = true
  try {
    autoPreview.value = await http.post('/planning/aps/auto-schedule', { apply: false })
    autoDialog.value = true
  } finally { autoSchedLoading.value = false }
}
async function applyAutoSchedule() {
  autoSchedLoading.value = true
  try {
    const res = await http.post('/planning/aps/auto-schedule', { apply: true })
    ElMessage.success(`已完成 ${res.changedCount} 张工单有限产能重排`)
    autoDialog.value = false
    loadAps()
  } finally { autoSchedLoading.value = false }
}

// ---------- S&OP 预测修正与计划快照 ----------
const overrides = ref([])
const ovForm = reactive({ itemId: null, planMonth: today().slice(0, 7), forecastQty: 1000, reason: '' })
const snapshots = ref([])
const snapDialog = ref(false)
const snapSaving = ref(false)
const snapForm = reactive({ title: '', note: '' })
const snapDetailDialog = ref(false)
const snapDetail = ref(null)

async function loadGovernance() {
  const [ov, sn] = await Promise.all([http.get('/planning/forecast-overrides'), http.get('/planning/snapshots')])
  overrides.value = ov
  snapshots.value = sn
}
async function saveOverride() {
  if (!ovForm.itemId || !ovForm.planMonth) return ElMessage.warning('请选择成品并填写月份')
  await http.post('/planning/forecast-overrides', { ...ovForm })
  ElMessage.success('预测修正已保存')
  ovForm.reason = ''
  loadGovernance()
}
async function removeOverride(id) {
  await http.delete(`/planning/forecast-overrides/${id}`)
  ElMessage.success('已删除修正')
  loadGovernance()
}
function openSnapshotDialog() {
  snapForm.title = `${today().slice(0, 7)} 主生产与补货计划`
  snapForm.note = ''
  snapDialog.value = true
}
async function confirmSnapshot() {
  if (!snapForm.title.trim()) return ElMessage.warning('请填写快照标题')
  snapSaving.value = true
  try {
    await http.post('/planning/snapshots', {
      title: snapForm.title,
      params: { ...p },
      note: snapForm.note,
      planLines: rows.value.map((r) => ({ itemId: r.itemId, plannedQty: qty[r.itemId] || 0, factoryId: factory[r.itemId] }))
    })
    ElMessage.success('计划快照已冻结保存')
    snapDialog.value = false
    loadGovernance()
  } finally { snapSaving.value = false }
}
async function viewSnapshot(id) {
  snapDetail.value = await http.get(`/planning/snapshots/${id}`)
  snapDetailDialog.value = true
}

// ---------- 计划参数与产能维护 ----------
const paramsDialog = ref(false)
const paramsTab = ref('items')
const planParams = reactive({ items: [], workAreas: [], factories: [] })
async function loadPlanParams() {
  const res = await http.get('/planning/params')
  planParams.items = res.items || []
  planParams.workAreas = res.workAreas || []
  planParams.factories = res.factories || []
}
async function openParamsDialog() {
  await loadPlanParams()
  paramsDialog.value = true
}
async function saveItemParam(row) {
  await http.put(`/planning/params/items/${row.itemId}`, { safetyStock: row.safetyStock || 0, qcLeadDays: row.qcLeadDays || 0 })
  ElMessage.success(`${row.code} 计划参数已保存`)
}
async function saveAreaCap(row) {
  await http.put(`/planning/params/work-areas/${row.id}/capacity`, { dailyCapacity: row.dailyCapacity, changeoverHours: row.changeoverHours || 0 })
  ElMessage.success(`${row.name} 产能参数已保存`)
}
async function savePartnerCap(row) {
  await http.put(`/planning/params/partners/${row.id}/capacity`, { dailyCapacity: row.dailyCapacity })
  ElMessage.success(`${row.name} 日产能已保存`)
}

// ---------- 采购申请 ----------
const applying = ref(null)
const tidy = (v, type) => (type === 'PK' ? Math.ceil(v) : Math.round(v * 10000) / 10000)
function requestMaterials() {
  applying.value.open({
    reason: `补货：${chosen.value.map((r) => r.name).join('、')}`.slice(0, 300),
    lines: toBuy.value.map((r) => ({ itemId: r.itemId, qty: buy[r.itemId] }))
  })
}
const toRequest = (row) => (row.shortages || []).map((s) => {
  const type = rd.materials.value.find((i) => i.id === s.itemId)?.itemType
  return { itemId: s.itemId, qty: type ? tidy(Number(s.shortQty) - Number(s.quarantineQty) - Number(s.onOrderQty), type) : 0 }
}).filter((l) => l.qty > 0)
function requestFor(row) {
  applying.value.open({ moId: row.moId, reason: `${row.fgName} 备料`, neededBy: row.needBy && row.needBy >= today() ? row.needBy : null, lines: toRequest(row) })
}
function onRequested() {
  loadKitting()
  if (m.rows) calcMaterials()
}

function onTabChange(name) {
  if (name === 'timephased') loadTimePhased()
  else if (name === 'aps') loadAps()
  else if (name === 'governance') loadGovernance()
}

onMounted(() => Promise.all([loader.run(false), loadKitting(), rd.load()]))
</script>

<style scoped>
.link { color: var(--el-color-primary); }
.kpi-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 12px; }
.kpi-card { background: var(--el-bg-color); border: 1px solid var(--el-border-color-light); border-radius: 8px; padding: 12px 14px; }
.kpi-card.danger { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.kpi-card.warn { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.kpi-label { font-size: 12px; color: var(--el-text-color-secondary); }
.kpi-val { font-size: 22px; font-weight: 700; margin: 4px 0 2px; line-height: 1.2; }
.kpi-unit { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.params { display: flex; gap: 14px; flex-wrap: wrap; align-items: center; }
.params label { display: inline-flex; gap: 6px; align-items: center; font-size: 13px; color: var(--el-text-color-regular); }
.params .el-input-number { width: 72px; }
.formula { margin: 10px 0 0; }
.card-h { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
.mq { display: inline-block; margin-right: 8px; }
.warn { color: var(--el-color-warning); }
.danger-txt { color: var(--el-color-danger); }
.primary-txt { color: var(--el-color-primary); }
.bold { font-weight: 700; }
.ti { vertical-align: -2px; margin-right: 2px; }
.load-pill { display: inline-block; padding: 2px 6px; border-radius: 4px; font-size: 11px; font-family: monospace; background: var(--el-color-success-light-9); color: var(--el-color-success); }
.load-pill.warn { background: var(--el-color-warning-light-9); color: var(--el-color-warning); }
.load-pill.bad { background: var(--el-color-danger-light-9); color: var(--el-color-danger); font-weight: 700; }
@media (max-width: 900px) { .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)) !important; } }
</style>
