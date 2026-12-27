<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>采购入库</h2>
        <p>只能向合格名录内、资质在有效期内的供应商下单；禁用原料不能采购。收货后物料批次进入“待检”，检验放行前不能发料。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'expedite'" report="purchase-expedite" label="导出催货清单" />
        <ExportButton v-else-if="tab === 'receipts'" report="receipt-checks" label="导出验收记录" />
        <ExportButton v-else-if="tab === 'requests'" report="purchase-requests" label="导出采购申请" />
        <ExportButton v-else-if="tab === 'terms'" report="supply-terms" label="导出周期和起订量" />
        <ExportButton v-else report="purchases" />
        <el-button v-if="canSeePrice" @click="openPriceList">协议价</el-button>
        <el-button v-if="canCreate" type="primary" @click="openCreate">新建采购单</el-button>
      </div>
    </div>

    <div v-if="summary" class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">进行中采购单</div>
        <div class="kpi-val mono">{{ summary.openCount + summary.partialCount }} <span class="kpi-unit">/ {{ summary.totalCount }}</span></div>
        <div class="kpi-sub">待收 {{ summary.openCount }} · 部分收货 {{ summary.partialCount }} · 已收齐 {{ summary.receivedCount }}<template v-if="summary.pendingApprovalCount"> · 待审批 {{ summary.pendingApprovalCount }}</template></div>
      </div>
      <div class="kpi-card" :class="{ danger: summary.overdueCount > 0 }">
        <div class="kpi-label">逾期未交</div>
        <div class="kpi-val mono">{{ summary.overdueCount }}</div>
        <div class="kpi-sub">已超供应商承诺或期望到货日</div>
      </div>
      <div class="kpi-card" :class="{ warn: summary.openShipmentsCount > 0 }">
        <div class="kpi-label">已发货待收通知</div>
        <div class="kpi-val mono">{{ summary.openShipmentsCount }}</div>
        <div class="kpi-sub">供应商已发运、待仓库核对收货</div>
      </div>
      <div class="kpi-card" :class="{ danger: summary.unresolvedDisputesCount > 0 || summary.rejectedPortalCount > 0, warn: summary.unresolvedDisputesCount === 0 && !summary.rejectedPortalCount && summary.unconfirmedPortalCount > 0 }">
        <div class="kpi-label">待处理收货异议</div>
        <div class="kpi-val mono">{{ summary.unresolvedDisputesCount }}</div>
        <div class="kpi-sub">门户待供应商确认 {{ summary.unconfirmedPortalCount }} 单<template v-if="summary.rejectedPortalCount"> · <span class="late">已拒单 {{ summary.rejectedPortalCount }} 单</span></template></div>
      </div>
    </div>

    <PurchaseApprovals v-if="canSeePrice" ref="approvals" @decided="load(false)" />
    <PurchaseChangeDialog ref="changing" @saved="load()" />

    <el-card v-if="priceChanges.length" shadow="never" body-style="padding:0" style="margin-bottom:12px">
      <template #header><b>待签批的改价（{{ priceChanges.length }}）</b><span class="muted small">　改后单价高于定标价或协议价，或者金额达到审批线，签批前采购单仍按原价</span></template>
      <el-table :data="priceChanges" size="small" scrollbar-tabindex="0">
        <el-table-column label="采购单 / 供应商" min-width="160"><template #default="{ row }"><span class="mono">{{ row.poNo }}</span><div class="muted small">{{ row.supplierName }}</div></template></el-table-column>
        <el-table-column label="改价内容" min-width="260">
          <template #default="{ row }">
            <div v-for="l in row.lines" :key="l.poLineId">{{ l.itemName }} <span class="mono">{{ l.oldPrice == null ? '未录入' : `¥${fmtQty(l.oldPrice)}` }} → <b>¥{{ fmtQty(l.unitPrice) }}</b></span>
              <span v-if="l.referencePrice != null" class="muted small mono"> · {{ l.referenceLabel }} ¥{{ fmtQty(l.referencePrice) }}</span></div>
          </template>
        </el-table-column>
        <el-table-column label="原因 / 申请人" min-width="180"><template #default="{ row }">{{ row.reason }}<div class="muted small">{{ row.requestedBy }} · {{ fmtTime(row.requestedAt) }}</div></template></el-table-column>
        <el-table-column label="" width="150">
          <template #default="{ row }">
            <span v-if="row.seniorOnly && !auth.hasAny('ADMIN', 'FINANCE')" class="muted small">由财务或管理员签批 </span>
            <el-button v-else-if="row.requestedBy !== auth.user?.username" size="small" type="primary" @click="openDecide(row, true)">同意</el-button>
            <el-button size="small" text @click="openDecide(row, false)">{{ row.requestedBy === auth.user?.username ? '撤回' : '退回' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dec.visible" :title="`${dec.approve ? '同意改价' : dec.own ? '撤回改价申请' : '退回改价'}：${dec.row?.poNo || ''}`" width="480px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item :label="dec.approve ? '说明（选填）' : '原因'"><el-input id="pc-note" v-model="dec.note" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="pc-password" v-model="dec.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dec.visible = false">取消</el-button>
        <el-button :type="dec.approve ? 'primary' : 'warning'" :loading="dec.saving" @click="submitDecide">{{ dec.approve ? '签批新单价' : dec.own ? '撤回申请' : '退回申请' }}</el-button>
      </template>
    </el-dialog>

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane label="采购单列表" name="orders" />
      <el-tab-pane :label="`在途催货看板（${urgentExpediteCount} 项紧急）`" name="expedite" />
      <el-tab-pane v-if="auth.canSeeFormula()" label="采购申请" name="requests" />
      <el-tab-pane label="来料验收" name="receipts" />
      <el-tab-pane label="周期和起订量" name="terms" />
    </el-tabs>

    <ReceiptCheckPane v-if="tab === 'receipts'" ref="receiptPane" :narrow="narrow" />
    <PurchaseRequestPane v-else-if="tab === 'requests'" :narrow="narrow" :rd="rd" @ordered="load()" />
    <SupplyTermPane v-else-if="tab === 'terms'" :narrow="narrow" :rd="rd" />
    <el-card v-else-if="tab === 'expedite'" shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="et.keyword.value" placeholder="搜索单号、供应商、物料" clearable />
          <el-radio-group v-model="expRisk" size="small">
            <el-radio-button value="">全部（{{ expedite.length }}）</el-radio-button>
            <el-radio-button v-if="expedite.some((r) => r.riskLevel === 'REJECTED')" value="REJECTED">供应商拒单</el-radio-button>
            <el-radio-button value="OVERDUE">已超期</el-radio-button>
            <el-radio-button value="DUE_SOON">7天内到期</el-radio-button>
            <el-radio-button value="IN_TRANSIT">已发货待收</el-radio-button>
            <el-radio-button value="ON_TRACK">正常在途</el-radio-button>
            <el-radio-button v-if="expedite.some((r) => r.riskLevel === 'APPROVAL')" value="APPROVAL">待审批</el-radio-button>
          </el-radio-group>
        </div>
      </template>
      <el-table :data="et.paged.value" v-loading="loading" size="small" empty-text="当前没有未收齐的在途采购行">
        <el-table-column label="交付风险" width="105">
          <template #default="{ row }">
            <el-tag size="small" :type="row.riskLevel === 'OVERDUE' || row.riskLevel === 'REJECTED' ? 'danger' : row.riskLevel === 'DUE_SOON' ? 'warning' : row.riskLevel === 'IN_TRANSIT' ? 'primary' : 'info'" disable-transitions>{{ row.riskLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="采购单 / 供应商" min-width="170">
          <template #default="{ row }"><span class="mono">{{ row.poNo }}</span><div class="muted small">{{ row.supplierName }}<span v-if="row.supplierContact"> · {{ row.supplierContact }}</span></div></template>
        </el-table-column>
        <el-table-column label="物料" min-width="160">
          <template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template>
        </el-table-column>
        <el-table-column label="未收 / 订购" width="135" align="right">
          <template #default="{ row }"><span class="mono"><b>{{ fmtQty(row.remainingQty) }}</b> / {{ fmtQty(row.qty) }} {{ row.unit }}</span></template>
        </el-table-column>
        <el-table-column label="交期" width="125">
          <template #default="{ row }">
            <div class="mono" :class="{ late: row.riskLevel === 'OVERDUE' }">{{ row.dueDate || '未设交期' }}</div>
            <div class="muted small">{{ row.dueSource }}</div>
          </template>
        </el-table-column>
        <el-table-column label="催货建议" min-width="210">
          <template #default="{ row }"><div class="small">{{ row.expediteAction }}</div></template>
        </el-table-column>
        <el-table-column v-if="canReceive" label="" width="90" fixed="right">
          <template #default="{ row }"><el-button v-if="row.riskLevel !== 'APPROVAL'" size="small" @click="openReceiveById(row.poId)">收货</el-button></template>
        </el-table-column>
      </el-table>
      <ListPager v-model:page="et.page.value" v-model:size="et.size.value" :total="et.total.value" />
    </el-card>

    <el-card v-else shadow="never" body-style="padding:0 0 8px">
      <template #header>
        <div class="filters">
          <el-input v-model="t.keyword.value" placeholder="搜索单号、供应商、物料" clearable />
          <el-select aria-label="按状态筛选" v-model="filterBy" placeholder="全部状态" clearable filterable>
            <el-option v-for="o in filterOptions" :key="o.value" :value="o.value" :label="o.label" />
          </el-select>
        </div>
      </template>
      <LoadError v-if="loadError" :message="loadError" :loading="loading" @retry="load()" />
      <el-table v-else :data="t.paged.value" v-loading="loading" empty-text="还没有采购单">
        <el-table-column label="单号" width="150"><template #default="{ row }"><span class="mono">{{ row.poNo }}</span><div v-if="row.revisionNo > 1" class="muted small">第 {{ row.revisionNo }} 版</div><div v-if="row.requestNos?.length" class="muted small">来自申请 {{ row.requestNos.join('、') }}</div></template></el-table-column>
        <el-table-column prop="supplierName" label="供应商" min-width="140" />
        <el-table-column label="日期" width="110"><template #default="{ row }"><span class="mono">{{ row.orderDate }}</span></template></el-table-column>
        <el-table-column label="物料（已收 / 订购）" min-width="220">
          <template #default="{ row }">
            <div v-for="l in row.lines.filter((x) => Number(x.qty) > 0)" :key="l.id">
              {{ l.itemName }} <span class="mono muted small">{{ fmtQty(l.receivedQty) }} / {{ fmtQty(l.qty) }} {{ l.unit }}</span>
              <span v-if="l.unitPrice != null" class="mono muted small"> · ¥{{ fmtQty(l.unitPrice) }}</span>
              <div v-if="l.makerName" class="muted small">{{ l.makerName }} 生产</div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="交期" width="150">
          <template #default="{ row }">
            <div v-if="dueOf(row)" class="mono" :class="{ late: isLate(row) }">{{ dueOf(row) }}</div>
            <div v-if="dueOf(row)" class="muted small">{{ row.promisedDate ? '供应商回复' : '采购期望' }}</div>
            <template v-if="row.supplierRejectedAt">
              <el-tag size="small" type="danger" disable-transitions>供应商已拒单</el-tag>
              <div v-if="row.supplierRejectReason" class="late small">{{ row.supplierRejectReason }}</div>
            </template>
            <div v-else-if="isOpen(row) && !waiting(row) && row.supplierHasPortal && !row.supplierConfirmedAt" class="muted small">供应商未确认</div>
            <el-tag v-if="openShipments(row).length" size="small" type="primary" disable-transitions>已发货待收 {{ openShipments(row).length }}</el-tag>
            <el-dropdown v-if="canCreate && receiptDisputesOf(row).length" trigger="click" @command="openReceiptDispute">
              <el-button size="small" text>收货异议（{{ receiptDisputesOf(row).length }}）</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="s in receiptDisputesOf(row)" :key="s.id" :command="s.id">{{ s.shipmentNo }}</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="150"><template #default="{ row }"><StatusTag v-if="waiting(row)" status="PENDING" label="待审批" /><StatusTag v-else :status="row.status" :label="row.statusLabel" />
          <div v-if="waiting(row)" class="muted small">{{ row.approvalReason }}</div>
          <div v-if="row.approvalStatus === 'APPROVED'" class="muted small" :title="row.approvalNote || ''">{{ row.approvedBy }} 已审批</div>
          <div v-if="row.changePending" class="small warn">有变更待审批</div><div v-if="row.closeReason" class="muted small" :title="row.closedBy">{{ row.closeReason }}</div></template></el-table-column>
        <el-table-column label="" width="230" :fixed="narrow ? false : 'right'">
          <template #default="{ row }">
            <el-button v-if="isOpen(row) && !waiting(row) && canReceive" size="small" @click="openReceive(row)">收货</el-button>
            <el-button v-if="row.status !== 'CANCELLED' && canCreate" size="small" text @click="openPrice(row)">单价</el-button>
            <el-button v-if="isOpen(row) && canCreate" size="small" text @click="closeOrder(row)">{{ row.status === 'PARTIAL' ? '关闭' : '取消' }}</el-button>
            <el-dropdown trigger="click" @command="(c) => more(c, row)">
              <el-button size="small" text :aria-label="`${row.poNo} 更多操作`">更多</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="isOpen(row) && canCreate" command="change" :disabled="row.changePending">改数量、加物料</el-dropdown-item>
                  <el-dropdown-item command="history">变更记录</el-dropdown-item>
                  <el-dropdown-item v-if="canSeePrice && !waiting(row) && row.status !== 'CANCELLED'" command="print">打印采购单</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
      </el-table>
      <ListCapHint :count="orders.length" />
      <ListPager v-model:page="t.page.value" v-model:size="t.size.value" :total="t.total.value" />
    </el-card>

    <!-- 新建采购单 -->
    <el-dialog v-model="create.visible" title="新建采购单" width="640px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="供应商">
          <el-select id="po-supplier" v-model="create.supplierId" placeholder="选择供应商" filterable style="width:100%" @change="onSupplier">
            <el-option v-for="p in rd.suppliers.value" :key="p.id" :value="p.id" :disabled="!p.usable"
                       :label="p.name + (p.usable ? '' : (p.qualified ? '（资质已过期）' : '（未进合格名录）'))" />
          </el-select>
          <div class="muted small">灰色选项不在合格名录或资质已过期，不能下单。</div>
          <p v-for="t in create.files.blocks" :key="t" class="small late file-note">{{ t }}，不能下单</p>
          <p v-for="t in create.files.warnings" :key="t" class="small warn file-note">{{ t }}</p>
        </el-form-item>
        <el-form-item label="期望到货日（选填，准时率按它算，直到供应商回复交期）">
          <el-date-picker id="po-expected" v-model="create.expectedDate" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="(d) => d < startOfBusinessDay()" />
          <p v-if="leadNote" class="small file-note" :class="leadNote.early ? 'warn' : 'muted'">{{ leadNote.text }}</p>
        </el-form-item>
        <el-form-item label="物料与数量">
          <div style="width:100%">
            <div v-for="(l, i) in create.lines" :key="i" class="line-row">
              <el-select aria-label="物料" :id="`po-item-${i}`" v-model="l.itemId" placeholder="选择物料" filterable @change="() => fetchContractPrice(l)">
                <el-option v-for="m in rd.materials.value" :key="m.id" :value="m.id" :disabled="m.banned"
                           :label="`${m.code} ${m.name}${m.banned ? '（禁用原料）' : ''}`" />
              </el-select>
              <el-input-number :id="`po-qty-${i}`" v-model="l.qty" :min="0" :precision="4" :controls="false" placeholder="数量" style="width:100%" />
              <el-button text :disabled="create.lines.length === 1" @click="create.lines.splice(i, 1)">删除</el-button>
              <div class="price-row">
                <el-input-number :id="`po-price-${i}`" aria-label="含税单价" v-model="l.unitPrice" :min="0" :precision="4" :controls="false" placeholder="含税单价（留空自动取协议价）" style="width:100%" />
                <el-input-number :id="`po-tax-${i}`" aria-label="税率" v-model="l.taxRate" :min="0" :max="100" :precision="2" :controls="false" :placeholder="`默认 ${fmtQty(createDefaultTaxRate)}%`" style="width:100%" />
              </div>
              <div v-if="create.supplierId && l.itemId" class="maker-row">
                <el-input :id="`po-maker-${i}`" v-model="l.makerName" maxlength="100" :list="`po-makers-${i}`" :aria-label="`第 ${i + 1} 行生产企业`"
                          :placeholder="makersOf(l).length === 1 ? `生产企业：${makersOf(l)[0]}` : makersOf(l).length ? `生产企业（名录内有 ${makersOf(l).length} 家，可以指定）` : '生产企业（选填）'" />
                <datalist :id="`po-makers-${i}`"><option v-for="m in makersOf(l)" :key="m" :value="m" /></datalist>
                <p v-if="noteOf(l)" class="small" :class="blockedOf(l) ? 'late' : 'warn'">{{ noteOf(l) }}{{ blockedOf(l) ? '，不能下单' : '' }}</p>
              </div>
              <p v-if="lotNote(l.qty, termOf(l), rd.item(l.itemId)?.unit)" class="small warn term-note">{{ lotNote(l.qty, termOf(l), rd.item(l.itemId)?.unit) }}</p>
              <div v-if="l.contractPrice != null" class="small" style="grid-column:1 / -1">
                <el-tag size="small" :type="l.unitPrice != null && Number(l.unitPrice) !== Number(l.contractPrice) ? 'warning' : 'success'" disable-transitions>
                  协议价 ¥{{ fmtQty(l.contractPrice) }}（税率 {{ fmtQty(l.contractTaxRate) }}%）{{ l.unitPrice != null && Number(l.unitPrice) !== Number(l.contractPrice) ? ' · 当前单价偏离协议价' : '' }}
                </el-tag>
              </div>
            </div>
            <el-button size="small" @click="create.lines.push(newPurchaseLine())">添加一行</el-button>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="create.visible = false">取消</el-button>
        <el-button type="primary" :loading="create.saving" @click="submitCreate">保存采购单</el-button>
      </template>
    </el-dialog>

    <!-- 单价 -->
    <el-dialog v-model="price.visible" :title="`单价：${price.po?.poNo || ''}`" width="620px">
      <p class="muted small" style="margin-top:0">含税单价，对账按它算。修改已有单价要写原因；改后高于定标价或协议价的，或者采购金额因此达到审批线的，要另一位同事签批后才生效{{ price.free ? `（免签额度：${price.free}）` : '' }}；进了对账单的不能改。</p>
      <el-form label-position="top" @submit.prevent>
        <div v-for="l in price.lines" :key="l.poLineId" class="form-grid">
          <el-form-item :label="`${l.itemName} 含税单价（元 / ${l.unit}）`"><el-input-number :id="`pr-price-${l.poLineId}`" v-model="l.unitPrice" :min="0" :precision="4" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="税率 %"><el-input-number :id="`pr-tax-${l.poLineId}`" v-model="l.taxRate" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="修改原因（改已有单价时必填）"><el-input id="pr-reason" v-model="price.reason" maxlength="300" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="price.visible = false">取消</el-button>
        <el-button type="primary" :loading="price.saving" @click="submitPrice">保存单价</el-button>
      </template>
    </el-dialog>

    <!-- 收货 -->
    <el-dialog v-model="recv.visible" :title="`收货：${recv.po?.poNo || ''}`" width="860px">
      <p class="muted small" style="margin-top:0">供应商：{{ recv.po?.supplierName }}。收货后系统生成内部批号，批次状态为“待检”。有效期留空时按物料保质期推算。</p>
      <el-alert v-for="w in recv.warnings" :key="w" type="warning" :closable="false" show-icon :title="w" style="margin-bottom:8px" />
      <el-form-item v-if="recv.shipments.length" label="按供应商的送货通知收货（带入批号、日期和数量，到货后请和实物核对）" label-position="top">
        <el-select id="rv-shipment" v-model="recv.shipmentId" clearable placeholder="不按通知，手工填写" style="width:100%" @change="applyShipment">
          <el-option v-for="s in recv.shipments" :key="s.id" :value="s.id" :label="`${s.shipmentNo} · 发货 ${s.shipDate}${s.note ? ' · ' + s.note : ''}`" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="receiveLines.length" label="送货单号（选填）" label-position="top"><el-input id="rv-delivery" v-model="recv.deliveryNo" maxlength="60" /></el-form-item>
      <p v-if="!receiveLines.length" class="muted small">该通知的物料已收齐，请选择其他通知或手工收货。</p>
      <el-card v-for="l in receiveLines" :key="l.poLineId" shadow="never" style="margin-bottom:12px">
        <div style="margin-bottom:8px">
          <b>{{ l.itemName }}</b> <span class="muted small">{{ l.itemCode }} · 未收 {{ fmtQty(l.remaining) }} {{ l.unit }}{{ l.overPct > 0 ? `，允许超收 ${fmtQty(l.overPct)}%，最多收 ${fmtQty(l.max)}` : '' }}{{ l.shelfMonths ? ` · 保质期 ${l.shelfMonths} 个月` : '' }}</span>
          <template v-if="l.coaAttachmentId || l.coaNo">
            <el-tag v-if="l.extBatchNo.trim() === l.notifiedBatchNo" size="small" type="success" disable-transitions style="margin-left:8px">已绑定 COA{{ l.coaNo ? `：${l.coaNo}` : '' }}（收货自动挂载）</el-tag>
            <p v-else class="warn small" style="margin:4px 0 0">通知批号为 {{ l.notifiedBatchNo }}，本次不会挂载原 COA。请补传实收批次的报告。</p>
          </template>
        </div>
        <div class="form-grid">
          <el-form-item label="本次收货数量"><el-input-number :id="`rv-qty-${l.poLineId}`" v-model="l.qty" :min="0" :max="l.max" :precision="4" :controls="false" style="width:100%" />
            <p v-if="l.qty > Number(l.remaining)" class="warn small" style="margin:4px 0 0;line-height:1.4">比未收数量多 {{ fmtQty(l.qty - Number(l.remaining)) }} {{ l.unit }}，对账时按实收数量结算</p></el-form-item>
          <el-form-item label="供应商批号"><el-input :id="`rv-ext-${l.poLineId}`" v-model="l.extBatchNo" placeholder="来料标签上的批号" /></el-form-item>
          <el-form-item label="生产日期"><el-date-picker :id="`rv-mfg-${l.poLineId}`" v-model="l.mfgDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
          <el-form-item label="有效期至"><el-date-picker :id="`rv-exp-${l.poLineId}`" v-model="l.expDate" type="date" value-format="YYYY-MM-DD" placeholder="可留空" style="width:100%" /></el-form-item>
          <el-form-item label="入库仓">
            <el-select :id="`rv-wh-${l.poLineId}`" v-model="l.warehouseId" style="width:100%">
              <el-option v-for="w in rd.ownWarehouses.value" :key="w.id" :value="w.id" :label="w.name" />
            </el-select>
          </el-form-item>
          <el-form-item label="生产企业（按包装标签）" style="grid-column:1 / -1">
            <el-input :id="`rv-maker-${l.poLineId}`" v-model="l.makerName" maxlength="100" :list="`rv-makers-${l.poLineId}`" placeholder="没填的，检验放行前要补登" />
            <datalist :id="`rv-makers-${l.poLineId}`"><option v-for="m in recvMakers(l)" :key="m" :value="m" /></datalist>
            <p v-if="recvNote(l)" class="warn small" style="margin:4px 0 0;line-height:1.4">{{ recvNote(l) }}</p>
          </el-form-item>
        </div>
        <div class="check-head">
          <b>来料验收</b><span class="muted small">　对照实物逐项选。现在没空可以先收货，检验放行前到“来料验收”页签补登。</span>
          <el-button size="small" :aria-label="`${l.itemName} 其余各项都符合`" @click="restOk(l)">其余都符合</el-button>
        </div>
        <ReceiptCheckFields v-model="l.check" :items="checkItems(l.itemType)" :name="l.itemName" />
      </el-card>
      <AttachmentList v-if="recv.po" owner-type="PURCHASE_ORDER" :owner-id="recv.po.id" title="这张单的附件（供应商上传的 COA 也在这里）" empty-text="还没有附件" />
      <template #footer>
        <el-button @click="recv.visible = false">取消</el-button>
        <el-button type="primary" :loading="recv.saving" :disabled="!receiveLines.length || recv.checking" @click="submitReceive">确认收货</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="receiptDispute.visible" title="收货异议" width="min(calc(100vw - 32px), 680px)" @closed="clearReceiptDisputeLink">
      <LoadError v-if="receiptDispute.error" :message="receiptDispute.error" :loading="receiptDispute.loading"
                 @retry="openReceiptDispute(receiptDispute.id)" />
      <p v-else-if="receiptDispute.loading" role="status" class="muted">正在加载收货异议</p>
      <template v-else-if="receiptDispute.detail">
        <p class="small">
          <span class="mono">{{ receiptDispute.detail.poNo }}</span> · {{ receiptDispute.detail.supplierName }}<br />
          送货通知 <span class="mono">{{ receiptDispute.detail.shipment.shipmentNo }}</span>
        </p>
        <dl class="receipt-detail">
          <dt>收货差异</dt>
          <dd v-for="d in receiptDispute.detail.differences" :key="d.poLineId">
            {{ d.itemName }} · 通知 {{ fmtQty(d.notifiedQty) }} {{ d.unit }} · 实收 {{ fmtQty(d.receivedQty) }} {{ d.unit }}<template v-if="d.batchChanged"> · 批号有差异</template>
          </dd>
          <dt>送货通知</dt>
          <dd v-for="l in receiptDispute.detail.shipment.lines" :key="l.poLineId">
            {{ l.itemName }} · {{ fmtQty(l.qty) }} {{ l.unit }} · <span class="mono">{{ l.extBatchNo }}</span>
          </dd>
          <dt>实际收货</dt>
          <dd v-for="(l, index) in receiptDispute.detail.received" :key="index">
            {{ l.itemName }} · {{ fmtQty(l.qty) }} {{ l.unit }} · <span class="mono">{{ l.extBatchNo }}</span>
          </dd>
          <dt>供应商异议 · {{ fmtTime(receiptDispute.detail.shipment.receiptDispute.reportedAt) }}</dt>
          <dd class="receipt-note">{{ receiptDispute.detail.shipment.receiptDispute.note }}</dd>
          <template v-if="receiptDispute.detail.shipment.receiptDispute.resolvedAt">
            <dt>采购答复 · {{ fmtTime(receiptDispute.detail.shipment.receiptDispute.resolvedAt) }}</dt>
            <dd class="receipt-note">{{ receiptDispute.detail.shipment.receiptDispute.resolution }}</dd>
          </template>
        </dl>
        <el-form v-if="!receiptDispute.detail.shipment.receiptDispute.resolvedAt" label-position="top" @submit.prevent="resolveReceiptDispute">
          <el-form-item label="处理结果（供应商可见）">
            <el-input id="purchase-receipt-resolution" v-model="receiptDispute.resolution" type="textarea" :rows="4" maxlength="500" show-word-limit />
          </el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="receiptDispute.visible = false">关闭</el-button>
        <el-button v-if="receiptDispute.detail && !receiptDispute.detail.shipment.receiptDispute.resolvedAt" type="primary"
                   :loading="receiptDispute.saving" :disabled="!receiptDispute.resolution.trim()"
                   @click="resolveReceiptDispute">发送答复</el-button>
      </template>
    </el-dialog>
    <!-- 供应商协议价管理 -->
    <el-dialog v-model="pl.visible" title="协议价 / 价目表" width="840px">
      <div class="toolbar" style="margin-bottom:10px;justify-content:flex-end">
        <ExportButton report="supplier-prices" />
      </div>
      <p class="muted small" style="margin-top:0">供应商的是物料单价，下采购单时带入；受托厂的是成品（或只配制料体时的半成品）的单位加工费，下委托单时带入。</p>
      <div v-if="canCreate" class="form-grid" style="margin-bottom:12px;align-items:end">
        <el-select v-model="pl.form.supplierId" aria-label="供应商或受托厂" placeholder="供应商或受托厂" filterable @change="pl.form.itemId = null">
          <el-option v-for="p in rd.settlementPartners.value" :key="p.id" :value="p.id" :label="p.kind === 'OEM' ? `【委外】${p.name}` : p.name" />
        </el-select>
        <el-select v-model="pl.form.itemId" :aria-label="plFactory ? '成品' : '物料'" :placeholder="plFactory ? '成品' : '物料'" filterable>
          <el-option v-for="m in (plFactory ? [...rd.finished.value, ...rd.bulks.value] : rd.materials.value)" :key="m.id" :value="m.id" :label="`${m.code} ${m.name}`" />
        </el-select>
        <el-input-number v-model="pl.form.unitPrice" :aria-label="plFactory ? '含税单位加工费' : '含税协议价'" :min="0" :precision="4" :controls="false" :placeholder="plFactory ? '含税单位加工费' : '含税协议价'" style="width:100%" />
        <el-input-number v-model="pl.form.taxRate" :min="0" :max="100" :precision="2" :controls="false" placeholder="税率 %" style="width:100%" />
        <el-date-picker v-model="pl.form.validFrom" type="date" value-format="YYYY-MM-DD" placeholder="生效日期" style="width:100%" />
        <el-date-picker v-model="pl.form.validTo" type="date" value-format="YYYY-MM-DD" placeholder="失效日期（选填）" clearable style="width:100%" />
        <el-input v-model="pl.form.note" maxlength="300" placeholder="备注（如年度框架协议）" />
        <el-button type="primary" :loading="pl.saving" @click="submitPriceItem">新增协议价</el-button>
      </div>
      <el-table :data="pl.rows" v-loading="pl.loading" size="small" max-height="360" empty-text="暂未维护协议价" scrollbar-tabindex="0">
        <el-table-column prop="supplierName" label="供应商 / 受托厂" min-width="140" />
        <el-table-column label="物料 / 成品" min-width="150"><template #default="{ row }">{{ row.itemName }} <span class="muted small mono">{{ row.itemCode }}</span></template></el-table-column>
        <el-table-column label="含税单价" width="110" align="right"><template #default="{ row }"><span class="mono">¥{{ fmtQty(row.unitPrice) }}</span></template></el-table-column>
        <el-table-column label="税率" width="75" align="right"><template #default="{ row }"><span class="mono">{{ fmtQty(row.taxRate) }}%</span></template></el-table-column>
        <el-table-column label="有效期" width="175"><template #default="{ row }"><span class="mono small">{{ row.validFrom }} ~ {{ row.validTo || '长期' }}</span></template></el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="!row.active ? 'info' : row.effectiveToday ? 'success' : 'warning'" disable-transitions>
              {{ !row.active ? '已停用' : row.effectiveToday ? '生效中' : '未生效/过期' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="canCreate" label="" width="80">
          <template #default="{ row }">
            <el-button v-if="row.active" size="small" text type="danger" @click="deactivatePrice(row)">停用</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import AttachmentList from '../components/AttachmentList.vue'
import PurchaseApprovals from '../components/PurchaseApprovals.vue'
import PurchaseRequestPane from '../components/PurchaseRequestPane.vue'
import ReceiptCheckFields from '../components/ReceiptCheckFields.vue'
import ReceiptCheckPane from '../components/ReceiptCheckPane.vue'
import PurchaseChangeDialog from '../components/PurchaseChangeDialog.vue'
import ExportButton from '../components/ExportButton.vue'
import ListCapHint from '../components/ListCapHint.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import StatusTag from '../components/StatusTag.vue'
import SupplyTermPane from '../components/SupplyTermPane.vue'
import { useAuth } from '../stores/auth'
import { useRefData } from '../utils/refdata'
import { lotNote, useSupplyTerms } from '../utils/supplyTerms'
import { textMatch, usePaged } from '../utils/table'
import { daysFromToday, fmtQty, fmtTime, startOfBusinessDay, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { checkItems, checkProblem, isBlank, newCheck } from '../utils/receiptCheck'
import { makerKey, useSourceCheck } from '../utils/sources'

const auth = useAuth()
const route = useRoute()
const router = useRouter()
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
onMounted(() => window.addEventListener('resize', onResize))
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
const rd = useRefData()
const tab = ref('orders')
const receiptPane = ref(null)
watch(() => route.query.tab, (v) => { if (['expedite', 'receipts', 'terms'].includes(v) || (v === 'requests' && auth.canSeeFormula())) tab.value = v }, { immediate: true })
const orders = ref([])
const expedite = ref([])
const expRisk = ref('')
const summary = ref(null)
const loading = ref(false)
const loadError = ref('')
const filterBy = ref('')
const filterOptions = computed(() => [...new Map(orders.value.map((r) => [r.status, r.statusLabel])).entries()]
  .map(([value, label]) => ({ value, label })))
const t = usePaged(orders, {
  match: textMatch('poNo', 'supplierName', (r) => r.lines.map((l) => l.itemName + l.itemCode).join(' '), (r) => (r.requestNos || []).join(' ')),
  extra: (r) => !filterBy.value || r.status === filterBy.value
})
const et = usePaged(expedite, {
  match: textMatch('poNo', 'supplierName', 'itemCode', 'itemName', 'expediteAction'),
  extra: (r) => !expRisk.value || r.riskLevel === expRisk.value
})
const urgentExpediteCount = computed(() => expedite.value.filter((r) => r.riskLevel === 'REJECTED' || r.riskLevel === 'OVERDUE' || r.riskLevel === 'DUE_SOON').length)
async function openReceiveById(poId) {
  const po = await http.get(`/purchase-orders/${poId}`).catch(() => null)
  if (!po) return
  if (!isOpen(po)) {
    ElMessage.warning(`${po.poNo} 已结束，无法收货`)
    await load()
    return
  }
  if (waiting(po)) return ElMessage.warning(`${po.poNo} 还没审批，批准后才能收货`)
  await openReceive(po)
}
const canCreate = computed(() => auth.hasAny('ADMIN', 'PURCHASE'))
const canSeePrice = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'FINANCE'))
const canReceive = computed(() => auth.hasAny('ADMIN', 'PURCHASE', 'WAREHOUSE'))
const isOpen = (row) => row.status === 'OPEN' || row.status === 'PARTIAL'
// 待审批：批准前不能收货，供应商也看不到
const waiting = (row) => row.approvalStatus === 'PENDING'
const approvals = ref(null)
const changing = ref(null)
function more(command, row) {
  if (command === 'change') changing.value.open(row)
  else if (command === 'history') changing.value.openHistory(row)
  else window.open(`/purchase-order-print?id=${row.id}`, '_blank')
}

async function closeOrder(row) {
  const partial = row.status === 'PARTIAL'
  let reason
  try {
    reason = (await ElMessageBox.prompt(
      partial ? '已收的批次不受影响；没到的余量不再收货，也不再计入补货建议的在途。' : '这张单还没收过货，取消后不能恢复，记录会保留。',
      `${partial ? '关闭' : '取消'} ${row.poNo}`,
      { inputPlaceholder: '原因', confirmButtonText: partial ? '关闭采购单' : '取消采购单', cancelButtonText: '返回', inputValidator: (v) => !!v?.trim() || '请填写原因' }
    )).value
  } catch {
    return
  }
  await http.post(`/purchase-orders/${row.id}/close`, { reason })
  ElMessage.success(partial ? '已关闭' : '已取消')
  load()
}

const NO_FILES = { blocks: [], warnings: [] }
const create = reactive({ visible: false, saving: false, supplierId: null, expectedDate: null, lines: [], files: NO_FILES })
const recv = reactive({ visible: false, saving: false, po: null, lines: [], shipments: [], shipmentId: null, warnings: [], checking: false, deliveryNo: '' })
const selectedShipment = computed(() => recv.shipments.find((s) => s.id === recv.shipmentId))
const receiveLines = computed(() => {
  const shipment = selectedShipment.value
  return shipment ? recv.lines.filter((l) => shipment.lines.some((n) => n.poLineId === l.poLineId)) : recv.lines
})
const price = reactive({ free: '', visible: false, saving: false, po: null, lines: [], reason: '' })
const defaultTaxRateFor = (supplierId) => {
  const s = rd.suppliers.value.find((p) => p.id === supplierId)
  return s?.defaultTaxRate != null ? Number(s.defaultTaxRate) : 13
}
const createDefaultTaxRate = computed(() => defaultTaxRateFor(create.supplierId))
const newPurchaseLine = () => ({ itemId: null, qty: null, unitPrice: undefined, taxRate: undefined, makerName: '' })
// 合格名录：选了供应商和物料就核对，提示名录内的生产企业
const ordering = useSourceCheck()
watch(() => [create.supplierId, ...create.lines.map((l) => l.itemId)].join(), () => {
  if (!create.visible) return
  ordering.check([create.supplierId], create.lines.map((l) => l.itemId))
  terms.load(create.lines.map((l) => l.itemId))
})
// 采购周期、起订量和订货倍数，只提醒；期望到货日留空时后端按最长的周期填
const terms = useSupplyTerms()
const termOf = (l) => terms.of(create.supplierId, l.itemId)
const leadNote = computed(() => {
  const leads = create.lines.map((l) => termOf(l)?.leadDays).filter((d) => d != null)
  if (!leads.length) return null
  const days = Math.max(...leads)
  const earliest = daysFromToday(days)
  const early = !!create.expectedDate && create.expectedDate < earliest
  return { early, text: early ? `早于按采购周期 ${days} 天算的 ${earliest}，请和供应商确认能不能赶上` : `采购周期 ${days} 天，${create.expectedDate ? '来得及' : `留空时按 ${earliest} 算`}` }
})
const makersOf = (l) => ordering.makers(create.supplierId, l.itemId)
const noteOf = (l) => ordering.note(create.supplierId, l.itemId, l.makerName)
const blockedOf = (l) => !!ordering.of(create.supplierId, l.itemId)?.blocked
const receiving = useSourceCheck()
const recvMakers = (l) => receiving.makers(recv.po?.supplierId, l.itemId)
// 供应商和物料本身的提示在弹窗上方，这里只提示填的生产企业
function recvNote(l) {
  if (!l.makerName?.trim()) return ''
  if (l.orderedMaker && makerKey(l.orderedMaker) !== makerKey(l.makerName)) return `采购单写的是 ${l.orderedMaker}`
  return recvMakers(l).length ? receiving.note(recv.po.supplierId, l.itemId, l.makerName) : ''
}
function openPrice(po) {
  price.free = ''
  http.get('/purchase-rules', { silent: true }).then((r) => { if (r.raiseFreeMode !== 'NONE') price.free = r.raiseFreeText }).catch(() => {})
  const fallback = defaultTaxRateFor(po.supplierId)
  Object.assign(price, { visible: true, saving: false, po, reason: '', lines: po.lines.map((l) => ({
    poLineId: l.id, itemName: l.itemName, unit: l.unit, unitPrice: l.unitPrice ?? undefined, taxRate: l.taxRate ?? fallback
  })) })
}
async function submitPrice() {
  const lines = price.lines.filter((l) => l.unitPrice > 0).map(({ poLineId, unitPrice, taxRate }) => ({ poLineId, unitPrice, taxRate: taxRate ?? 0 }))
  if (!lines.length) return ElMessage.warning('请至少填一行单价')
  price.saving = true
  try {
    const res = await http.post(`/purchase-orders/${price.po.id}/prices`, { lines, reason: price.reason })
    if (res.change) ElMessage.warning('改价已提交，等另一位同事签批后生效')
    else ElMessage.success('单价已保存')
    price.visible = false
    load()
  } finally {
    price.saving = false
  }
}
const priceChanges = ref([])
const dec = reactive({ visible: false, saving: false, row: null, approve: true, own: false, note: '', password: '' })
function openDecide(row, approve) {
  Object.assign(dec, { visible: true, saving: false, row, approve, own: row.requestedBy === auth.user?.username, note: '', password: '' })
}
async function submitDecide() {
  if (!dec.password || (!dec.approve && !dec.note.trim())) return ElMessage.warning(dec.approve ? '请输入签批密码' : '请填写原因和签批密码')
  dec.saving = true
  try {
    await http.post(`/purchase-orders/price-changes/${dec.row.id}/decide`, { approve: dec.approve, note: dec.note, password: dec.password })
    ElMessage.success(dec.approve ? '新单价已生效' : dec.own ? '申请已撤回' : '申请已退回')
    dec.visible = false
    load()
  } finally {
    dec.saving = false
  }
}
const dueOf = (po) => po.promisedDate || po.expectedDate
const isLate = (po) => isOpen(po) && dueOf(po) && dueOf(po) < today()
const openShipments = (po) => (po.shipments || []).filter((s) => s.status === 'OPEN')
const receiptDisputesOf = (po) => (po.shipments || []).filter((s) => s.receiptDisputed)
const receiptDispute = reactive({ visible: false, loading: false, saving: false, detail: null, id: null, error: '', resolution: '' })
const latestDispute = latestOnly()
const disputePath = (id) => `/purchase-orders/shipments/${id}/receipt-dispute`

async function openReceiptDispute(id) {
  const current = latestDispute()
  Object.assign(receiptDispute, { visible: true, loading: true, detail: null, id, error: '', resolution: '' })
  try {
    const detail = await http.get(disputePath(id), { silent: true })
    if (current()) receiptDispute.detail = detail
  } catch (e) {
    if (current()) receiptDispute.error = e.message
  } finally {
    if (current()) receiptDispute.loading = false
  }
}

async function resolveReceiptDispute() {
  if (receiptDispute.saving || !receiptDispute.resolution.trim()) return
  const detail = receiptDispute.detail
  receiptDispute.saving = true
  try {
    detail.shipment.receiptDispute = await http.post(`${disputePath(detail.shipment.id)}/resolve`, {
      resolution: receiptDispute.resolution
    })
    ElMessage.success('收货异议已回复')
  } finally {
    receiptDispute.saving = false
  }
}

watch(() => route.query.receiptDispute, (id) => {
  if (canCreate.value && typeof id === 'string' && /^[1-9]\d*$/.test(id)) openReceiptDispute(id)
}, { immediate: true })

function clearReceiptDisputeLink() {
  if (route.query.receiptDispute) router.replace({ query: { ...route.query, receiptDispute: undefined } })
}

// withApprovals=false：审批卡片自己刚刷新过
async function load(withApprovals = true) {
  if (withApprovals) approvals.value?.load()
  loading.value = true
  loadError.value = ''
  try {
    const [list, sum, exp, pc] = await Promise.all([
      http.get('/purchase-orders'),
      http.get('/purchase-orders/summary', { silent: true }).catch(() => null),
      http.get('/purchase-orders/expedite'),
      canSeePrice.value ? http.get('/purchase-orders/price-changes') : []
    ])
    orders.value = list
    summary.value = sum
    expedite.value = exp
    priceChanges.value = pc
  } catch (e) {
    loadError.value = e.message
  } finally {
    loading.value = false
  }
}

function openCreate() {
  Object.assign(create, { visible: true, supplierId: null, expectedDate: null, lines: [newPurchaseLine()], files: NO_FILES })
}

// 供应商的合同、证照和条件变化，只提示；能不能下单由后端判断
const latestFiles = latestOnly()
async function onSupplier() {
  refreshContractPrices()
  const current = latestFiles()
  create.files = NO_FILES
  if (!create.supplierId) return
  const r = await http.get('/supplier-files/check', { params: { supplierId: create.supplierId }, silent: true }).catch(() => NO_FILES)
  if (current()) create.files = r
}

async function submitCreate() {
  const lines = create.lines.filter((l) => l.itemId || l.qty).map((l) => ({
    itemId: l.itemId, qty: l.qty, unitPrice: l.unitPrice > 0 ? l.unitPrice : null,
    taxRate: l.unitPrice > 0 ? (l.taxRate ?? createDefaultTaxRate.value) : null, makerName: l.makerName?.trim() || null
  }))
  if (!create.supplierId) return ElMessage.warning('请选择供应商')
  if (!lines.length || lines.some((l) => !l.itemId || !(l.qty > 0))) return ElMessage.warning('请把每一行的物料和数量填完整')
  create.saving = true
  try {
    const po = await http.post('/purchase-orders', { supplierId: create.supplierId, expectedDate: create.expectedDate, lines })
    if (waiting(po)) ElMessage.warning(`采购单 ${po.poNo} 已保存，等另一位同事审批：${po.approvalReason}`)
    else ElMessage.success(`采购单 ${po.poNo} 已保存`)
    create.visible = false
    load()
  } finally {
    create.saving = false
  }
}

async function openReceive(po) {
  await rd.ready()
  const wh = rd.ownWarehouses.value[0]?.id || null
  recv.po = po
  recv.lines = po.lines.filter((l) => Number(l.remaining) > 0).map((l) => ({
    poLineId: l.id, itemName: l.itemName, itemCode: l.itemCode, unit: l.unit, shelfMonths: l.shelfMonths,
    remaining: l.remaining, qty: Number(l.remaining), extBatchNo: '', mfgDate: today(), expDate: null, warehouseId: wh,
    itemId: l.itemId, orderedMaker: l.makerName, makerName: '',
    itemType: l.itemType, check: newCheck(), max: Number(l.remaining), overPct: 0
  }))
  recv.deliveryNo = ''
  loadReceiptWarnings(po.id)
  receiving.check([po.supplierId], recv.lines.map((l) => l.itemId))
  recv.shipments = openShipments(po)
  // 只有一张通知时直接带入，多张让人选
  recv.shipmentId = recv.shipments.length === 1 ? recv.shipments[0].id : null
  applyShipment()
  recv.visible = true
}
const latestWarnings = latestOnly()
// 弹窗先打开，供应商和物料的提示随后带出；提示没到手之前不能确认收货
async function loadReceiptWarnings(poId) {
  const current = latestWarnings()
  recv.warnings = []
  recv.checking = true
  const [warnings, limits] = await Promise.all([
    http.get(`/purchase-orders/${poId}/receipt-warnings`, { silent: true }).catch(() => ['没能核对供应商名录和禁用物料，请先联系质量部确认再收货']),
    http.get(`/purchase-orders/${poId}/receipt-limits`, { silent: true }).catch(() => [])
  ])
  if (!current()) return
  for (const x of limits) {
    const l = recv.lines.find((r) => r.poLineId === x.poLineId)
    if (l) Object.assign(l, { max: Number(x.max), overPct: Number(x.overPct) })
  }
  recv.warnings = warnings
  recv.checking = false
}
// 选了通知：带入它的批号、日期和数量，它没有的物料这次不收。清空：恢复手工填写
function applyShipment() {
  const s = selectedShipment.value
  for (const l of recv.lines) {
    const n = s?.lines.find((x) => x.poLineId === l.poLineId)
    const notifiedBatchNo = n?.extBatchNo || ''
    Object.assign(l, {
      qty: s ? (n ? Math.min(Number(n.qty), Number(l.remaining)) : 0) : Number(l.remaining),
      notifiedBatchNo, extBatchNo: notifiedBatchNo, mfgDate: n?.mfgDate || today(), expDate: n?.expDate || null,
      coaNo: n?.coaNo || null, coaAttachmentId: n?.coaAttachmentId || null
    })
  }
}

// 还没选的都选符合；进口检验检疫适不适用要自己选
function restOk(l) {
  for (const i of checkItems(l.itemType)) if (i.item !== 'IMPORT' && !l.check.results[i.item]) l.check.results[i.item] = 'OK'
}

async function submitReceive() {
  const lines = receiveLines.value.filter((l) => l.qty > 0)
  if (!lines.length) return ElMessage.warning('没有填写收货数量')
  if (lines.some((l) => !l.extBatchNo.trim())) return ElMessage.warning('请填写每一行的供应商批号')
  // 一项都没选的先收货，之后补登；选了一部分的要选完
  const unfinished = lines.find((l) => !isBlank(l.check) && checkProblem(l.check, l.itemType))
  if (unfinished) return ElMessage.warning(`${unfinished.itemName}：${checkProblem(unfinished.check, unfinished.itemType)}`)
  recv.saving = true
  try {
    const res = await http.post(`/purchase-orders/${recv.po.id}/receipts`, {
      shipmentId: recv.shipmentId,
      lines: lines.map(({ poLineId, qty, extBatchNo, mfgDate, expDate, warehouseId, makerName, check }) => ({
        poLineId, qty, extBatchNo, mfgDate, expDate, warehouseId, makerName: makerName.trim() || null,
        check: isBlank(check) ? null : { ...check, deliveryNo: recv.deliveryNo }
      }))
    })
    const later = lines.filter((l) => isBlank(l.check)).length
    ElMessage.success(`已收货，生成待检批次 ${res.batchNos.join('、')}${later ? `。还有 ${later} 批没登记来料验收，检验放行前请补登` : ''}`)
    recv.visible = false
    receiptPane.value?.load()
    load()
  } finally {
    recv.saving = false
  }
}

onMounted(() => Promise.all([load(false), rd.load()]))
async function fetchContractPrice(line) {
  line.contractPrice = null
  line.contractTaxRate = null
  if (!create.supplierId || !line.itemId) return
  const res = await http.get('/supplier-prices/effective', { params: { supplierId: create.supplierId, itemId: line.itemId } })
  if (res) {
    line.contractPrice = Number(res.unitPrice)
    line.contractTaxRate = Number(res.taxRate)
    if (line.unitPrice == null) line.unitPrice = Number(res.unitPrice)
    if (line.taxRate == null) line.taxRate = Number(res.taxRate)
  }
}
function refreshContractPrices() {
  create.lines.forEach((l) => fetchContractPrice(l))
}

const pl = reactive({
  visible: false, loading: false, saving: false, rows: [],
  form: { supplierId: null, itemId: null, unitPrice: undefined, taxRate: 13, validFrom: today(), validTo: null, note: '' }
})
const plFactory = computed(() => rd.oems.value.some((p) => p.id === pl.form.supplierId))
async function loadPriceList() {
  pl.loading = true
  try { pl.rows = await http.get('/supplier-prices') } finally { pl.loading = false }
}
async function openPriceList() {
  await rd.ready()
  pl.visible = true
  loadPriceList()
}
async function submitPriceItem() {
  if (!pl.form.supplierId || !pl.form.itemId || !(pl.form.unitPrice > 0) || !pl.form.validFrom) {
    return ElMessage.warning('请选择单位和物料，填写协议价与生效日期')
  }
  pl.saving = true
  try {
    await http.post('/supplier-prices', pl.form)
    ElMessage.success('协议价已保存')
    Object.assign(pl.form, { itemId: null, unitPrice: undefined, note: '' })
    loadPriceList()
  } finally { pl.saving = false }
}
async function deactivatePrice(row) {
  await http.post(`/supplier-prices/${row.id}/deactivate`)
  ElMessage.success('已停用')
  loadPriceList()
}
</script>

<style scoped>
.kpi-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 12px; }
.kpi-card { background: var(--el-bg-color); border: 1px solid var(--el-border-color-light); border-radius: 8px; padding: 12px 14px; }
.kpi-card.danger { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.kpi-card.warn { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.kpi-label { font-size: 12px; color: var(--el-text-color-secondary); }
.kpi-val { font-size: 22px; font-weight: 700; margin: 4px 0 2px; line-height: 1.2; }
.kpi-unit { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.price-row { grid-column: 1 / -1; display: grid; grid-template-columns: 2fr 1fr; gap: 8px; margin-bottom: 8px; }
.maker-row { grid-column: 1 / -1; margin-bottom: 8px; }
.maker-row p, .file-note { margin: 4px 0 0; }
.term-note { grid-column: 1 / -1; margin: -4px 0 8px; }
.file-note { width: 100%; line-height: 1.5; }
.check-head { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; margin: 4px 0; }
.check-head .el-button { margin-left: auto; }
.warn { color: var(--el-color-warning); }
.late { color: var(--el-color-danger); font-weight: 600; }
.receipt-detail dt { margin-top: 12px; font-weight: 600; }
.receipt-detail dd { margin: 4px 0; }
.receipt-note { white-space: pre-wrap; overflow-wrap: anywhere; }
@media (max-width: 900px) { .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
