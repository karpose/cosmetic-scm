<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>配方与备案</h2>
        <p>配方修改走版本：发起变更 → 提交 → 质量安全负责人签批后生效。原料有变化时，要先完成这个版本的备案；备案资料由质量安全负责人审核通过才能提交；只换包材不需要。首版配方在主数据录入后也要签批才生效。还没发料的生产单改用新版本，已发料的保留当时的版本。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'versions'" report="plm-readiness" label="导出合规就绪度" />
        <ExportButton v-if="tab === 'versions'" report="pqr" label="导出年度质量回顾" />
        <ExportButton v-if="tab === 'filings'" report="filings" label="导出备案台账" />
        <ExportButton v-if="tab === 'where-used'" report="where-used" label="导出反查清单" />
        <el-button v-if="tab === 'versions' && isQso && firstPending" type="primary" @click="openFirst">批量签批首版配方（{{ firstPending }}）</el-button>
        <el-button v-if="tab === 'filings' && canFile" type="primary" @click="openFiling()">备案资料送审</el-button>
      </div>
    </div>

    <div v-if="summary" class="kpi-grid">
      <div class="kpi-card" @click="tab = 'versions'">
        <div class="kpi-label">生效配方覆盖</div>
        <div class="kpi-val mono">{{ summary.effectiveFormulaFgCount }} <span class="kpi-unit">/ {{ summary.activeFgCount }} 成品</span></div>
        <div class="kpi-sub">在研草稿 {{ summary.draftCount }} 个</div>
      </div>
      <div class="kpi-card" :class="{ warn: summary.pendingApprovalCount > 0 }" @click="tab = 'versions'">
        <div class="kpi-label">配方待 QSO 签批</div>
        <div class="kpi-val mono">{{ summary.pendingApprovalCount }}</div>
        <div class="kpi-sub">签批生效后自动同步 BOM</div>
      </div>
      <div class="kpi-card" @click="tab = 'filings'">
        <div class="kpi-label">已完成备案 / 注册</div>
        <div class="kpi-val mono">{{ summary.filedCount }}</div>
        <div class="kpi-sub">已提交办理中 {{ summary.submittedFilingCount }} 件</div>
      </div>
      <div class="kpi-card" :class="{ danger: summary.expiringOrExpiredFilingCount > 0 }" @click="tab = 'filings'">
        <div class="kpi-label">注册证临期 / 已到期</div>
        <div class="kpi-val mono">{{ summary.expiringOrExpiredFilingCount }}</div>
        <div class="kpi-sub">特妆注册证提前 180 天预警</div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <!-- ================= 配方版本 ================= -->
      <el-tab-pane :label="`配方版本（${pendingCount} 个待签批）`" name="versions">
        <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
        <div v-else v-loading="loader.loading.value" class="products">
          <el-alert v-if="!canSee" type="info" :closable="false" title="配方和用量不对销售和只读账号开放，这里只显示版本和状态" />
          <el-empty v-if="!products.length" description="还没有录入配方：先到主数据的 BOM 录入首版" :image-size="60" />
          <el-card v-for="p in products" :key="p.fgItemId" shadow="never">
            <template #header>
              <div class="ph">
                <span><b>{{ p.fgName }}</b> <span class="mono muted small">{{ p.fgCode }}</span></span>
                <span class="toolbar">
                  <el-button v-if="canSee && p.versions.length >= 2" size="small" @click="openCompare(p)">版本对比</el-button>
                  <el-button v-if="canSee" size="small" @click="openPif(p.fgItemId)">打印 PIF 档案</el-button>
                  <el-button size="small" @click="openPqr(p.fgItemId)">打印 PQR</el-button>
                  <el-button v-if="canEdit && !p.inProgress && p.versions.some((v) => v.status === 'EFFECTIVE')" size="small" @click="openDraft(p)">发起配方变更</el-button>
                </span>
              </div>
            </template>
            <div v-for="v in p.versions" :key="v.id" class="ver" :class="v.status">
              <div class="vh">
                <span class="vno mono">V{{ v.versionNo }}</span>
                <el-tag :type="STATUS[v.status]" size="small" disable-transitions>{{ v.statusLabel }}</el-tag>
                <span class="grow">{{ v.changeNote }}<router-link v-if="v.changeNo" to="/changes" class="mono small"> · 变更 {{ v.changeNo }}</router-link></span>
                <span class="muted small">{{ v.createdBy }} · {{ fmtTime(v.createdAt) }}</span>
              </div>
              <el-alert v-if="v.rejectNote" type="warning" :closable="false" :title="`被退回：${v.rejectNote}`" style="margin:6px 0" />

              <!-- 进行中的版本：显示和生效版本的差异 -->
              <template v-if="v.status === 'DRAFT' || v.status === 'PENDING'">
                <template v-if="!canSee" />
                <el-table v-else-if="v.changes.length" :data="v.changes" size="small" class="changes">
                  <el-table-column label="变化" width="120"><template #default="{ row }">{{ row.kindLabel }}</template></el-table-column>
                  <el-table-column label="物料" min-width="180"><template #default="{ row }">{{ row.itemName }} <span class="mono muted small">{{ row.itemCode }}</span></template></el-table-column>
                  <el-table-column label="单耗" min-width="170"><template #default="{ row }"><span class="mono">{{ qty(row.oldQty) }} → {{ qty(row.newQty) }} {{ row.unit }}</span></template></el-table-column>
                  <el-table-column label="涉及配方" width="90"><template #default="{ row }"><el-tag v-if="row.affectsFormula" type="warning" size="small" disable-transitions>是</el-tag><span v-else class="muted">否</span></template></el-table-column>
                </el-table>
                <p v-else class="muted small">和生效版本没有区别。</p>
                <p v-if="v.firstVersion" class="muted small">首版配方，签批后才能下生产单；备案可以在签批后办，没有备案编号不能上市放行。</p>
                <p v-if="v.filingLocked && v.status === 'DRAFT'" class="muted small">备案已提交或完成，配方行不能再改，只能改变更说明。</p>
                <div v-if="v.needsFiling" class="filing small">
                  <template v-if="v.filingNo"><el-icon class="ok"><CircleCheckFilled /></el-icon> 备案已完成：<span class="mono">{{ v.filingNo }}</span></template>
                  <template v-else><el-icon class="warn"><WarningFilled /></el-icon> 改了原料，需要先完成这个版本的备案才能生效。
                    <a v-if="canFile" href="#" @click.prevent="openFiling(v)">备案资料送审</a></template>
                </div>
                <div class="toolbar actions">
                  <template v-if="v.status === 'DRAFT' && canEdit">
                    <el-button size="small" @click="openDraft(p, v)">修改</el-button>
                    <el-button size="small" type="primary" @click="submit(v)">提交签批</el-button>
                    <el-button size="small" text @click="discard(v)">作废</el-button>
                  </template>
                  <template v-if="v.status === 'PENDING' && isQso">
                    <el-button size="small" type="primary" @click="openSign(v, 'approve')">签批生效</el-button>
                    <el-button size="small" @click="openSign(v, 'reject')">退回</el-button>
                  </template>
                  <span v-if="v.status === 'PENDING' && !isQso" class="muted small">等待质量安全负责人签批</span>
                </div>
              </template>

              <el-collapse v-else-if="canSee" class="lines">
                <el-collapse-item :title="`配方明细（${v.lines.length} 行）· 批准人 ${v.approvedBy || '—'}`">
                  <div v-for="l in v.lines" :key="l.itemId" class="line small"><span>{{ l.itemName }} <span class="mono muted">{{ l.itemCode }}</span></span><span class="mono">{{ qty(l.qtyPer) }} {{ l.unit }}</span></div>
                </el-collapse-item>
              </el-collapse>
            </div>
          </el-card>
        </div>
      </el-tab-pane>

      <!-- ================= 备案 ================= -->
      <el-tab-pane label="备案登记" name="filings">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <template #header><el-input v-model="ft.keyword.value" placeholder="搜索产品、编号" clearable style="width:240px" /></template>
          <el-table :data="ft.paged.value" empty-text="还没有备案记录">
            <el-table-column label="产品" min-width="165"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }}<template v-if="row.versionNo"> · 配方 V{{ row.versionNo }}</template></div></template></el-table-column>
            <el-table-column label="类型" width="135"><template #default="{ row }">{{ row.filingTypeLabel }}<div v-if="row.applyKindLabel" class="muted small">{{ row.applyKindLabel }}{{ row.changes.length ? `：${row.changes.map((c) => c.itemLabel).join('、')}` : '' }}</div></template></el-table-column>
            <el-table-column label="编号" min-width="140"><template #default="{ row }"><span class="mono">{{ row.filingNo || '—' }}</span></template></el-table-column>
            <el-table-column label="生产企业" min-width="150"><template #default="{ row }"><span class="small" :class="{ bad: row.current && !row.factories.length }">{{ row.factories.map((x) => x.name).join('、') || (row.current ? '还没有登记' : '—') }}</span></template></el-table-column>
            <el-table-column label="提交 / 完成" width="115"><template #default="{ row }"><span class="mono small">{{ row.submittedDate || '—' }}</span><div class="mono small muted">{{ row.filedDate || '—' }}</div></template></el-table-column>
            <el-table-column label="有效期" width="115"><template #default="{ row }"><span class="mono" :class="{ bad: row.expiryDaysLeft != null && row.expiryDaysLeft < 0 }">{{ row.expiryDate || '—' }}</span><div v-if="row.expiryDaysLeft != null && row.expiryDaysLeft < 0" class="bad small">已到期</div><div v-else-if="row.renewal && row.renewal.state !== 'EARLY'" class="bad small">{{ row.renewal.renewing ? '延续在办' : row.renewal.state === 'MISSED' ? '已过延续申请期' : '可以申请延续' }}</div></template></el-table-column>
            <el-table-column label="状态" width="150"><template #default="{ row }"><el-tag :type="REVIEW_TAG[row.status]" size="small" disable-transitions>{{ row.statusLabel }}</el-tag> <el-tag v-if="row.current" type="success" effect="plain" size="small" disable-transitions>现行</el-tag><div v-if="row.reviewedBy" class="muted small">{{ row.reviewedBy }} 审核</div></template></el-table-column>
            <el-table-column label="" width="225" :fixed="narrow ? false : 'right'">
              <template #default="{ row }">
                <el-button v-if="row.status === 'SUBMITTED' && canFile" size="small" type="primary" @click="openComplete(row)">登记完成</el-button>
                <el-button v-if="needDates(row)" size="small" :type="row.dateNeeded ? 'primary' : ''" :text="!row.dateNeeded" @click="openComplete(row)">补登日期</el-button>
                <el-button size="small" :type="nextLabel(row) === '详情' ? '' : 'primary'" :text="nextLabel(row) === '详情'" @click="filingDialog.open(row)">{{ nextLabel(row) }}</el-button>
                <el-button v-if="canFile && !['FILED', 'WITHDRAWN', 'CANCELLED'].includes(row.status)" size="small" text @click="withdraw(row)">撤回</el-button>
              </template>
            </el-table-column>
          </el-table>
          <ListPager v-model:page="ft.page.value" v-model:size="ft.size.value" :total="ft.total.value" />
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="产品执行的标准" name="standards" lazy><ProductStandardPane :rd="rd" :versions="versions" /></el-tab-pane>
      <el-tab-pane label="产品和规格" name="products" lazy><ProductSpecPane @changed="reloadProducts" /></el-tab-pane>
      <el-tab-pane label="年度报告" name="annual" lazy><AnnualReportPane /></el-tab-pane>
      <el-tab-pane label="生产一致性审核" name="consistency" lazy><ConsistencyPane /></el-tab-pane>

      <el-tab-pane v-if="canSee" label="成本试算" name="cost" lazy><FormulaTrialPane :rd="rd" :versions="versions" :can-edit="canEdit" @draft="openFromTrial" /></el-tab-pane>

      <!-- ================= 工艺路线 ================= -->
      <el-tab-pane label="工艺路线" name="routing">
        <el-card shadow="never">
          <template #header>
            <div class="ph">
              <el-select aria-label="选择成品" id="rt-fg" v-model="rt.fgItemId" placeholder="选择成品" filterable style="width:min(320px, 100%)" @change="loadRouting">
                <el-option v-for="f in rd.finished.value" :key="f.id" :value="f.id" :label="`${f.code} ${f.name}`" />
              </el-select>
              <span class="muted small">自产工单发料时按这里生成批生产记录；之后修改不影响已发料的单子。委托生产不用这张表。分段生产的，勾上配制料体的工序，配制单和灌装单各取自己的几道。</span>
            </div>
          </template>
          <el-empty v-if="!rt.fgItemId" description="先选择一个成品" :image-size="60" />
          <template v-else>
            <div v-for="(s, i) in rt.steps" :key="i" class="step">
              <div class="sno mono">{{ i + 1 }}</div>
              <div class="sbody">
                <div class="srow">
                  <el-input v-model="s.name" :disabled="!canRoute" placeholder="工序名称" style="flex:1 1 180px" maxlength="100" />
                  <el-checkbox v-model="s.critical" :disabled="!canRoute">关键工序（须他人复核）</el-checkbox>
                  <el-checkbox v-model="s.requiresEquipment" :disabled="!canRoute">须记录设备</el-checkbox>
                  <el-checkbox v-model="s.bulkStep" :disabled="!canRoute">配制料体的工序</el-checkbox>
                </div>
                <el-input v-model="s.instruction" :disabled="!canRoute" placeholder="操作要求（选填）" maxlength="500" />
                <div class="srow">
                  <el-input v-model="s.ipcName" :disabled="!canRoute" placeholder="过程检验项目（选填）" style="flex:1 1 160px" maxlength="60" />
                  <el-input-number aria-label="过程检验下限" v-model="s.ipcMin" :disabled="!canRoute" :controls="false" placeholder="下限" style="width:90px" />
                  <el-input-number aria-label="过程检验上限" v-model="s.ipcMax" :disabled="!canRoute" :controls="false" placeholder="上限" style="width:90px" />
                  <el-input v-model="s.ipcUnit" :disabled="!canRoute" placeholder="单位" style="width:70px" maxlength="20" />
                </div>
              </div>
              <div v-if="canRoute" class="sops">
                <el-button text size="small" :disabled="i === 0" aria-label="上移" @click="move(i, -1)">↑</el-button>
                <el-button text size="small" :disabled="i === rt.steps.length - 1" aria-label="下移" @click="move(i, 1)">↓</el-button>
                <el-button text size="small" @click="rt.steps.splice(i, 1)">删除</el-button>
              </div>
            </div>
            <el-empty v-if="!rt.steps.length" description="还没有工序，这个成品发料时不会生成批生产记录" :image-size="60" />
            <div v-if="canRoute" class="toolbar actions">
              <el-button size="small" @click="rt.steps.push(emptyStep())">添加工序</el-button>
              <el-button size="small" type="primary" :loading="rt.saving" :disabled="!rt.steps.length" @click="saveRouting">保存工艺路线</el-button>
            </div>
          </template>
        </el-card>
      </el-tab-pane>

      <!-- ================= 原料反查 ================= -->
      <el-tab-pane v-if="canSee" label="原料反查" name="where-used">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <template #header>
            <div class="ph">
              <el-select v-model="wu.itemId" filterable placeholder="选择原料或包材，反查全部关联成品" style="width:min(360px, 100%)" @change="loadWhereUsed">
                <el-option v-for="m in rd.materials.value" :key="m.id" :value="m.id" :label="`${m.code} ${m.name}`" />
              </el-select>
              <span class="muted small">用于原料停供、涨价或限用浓度调整时快速评估受影响成品。</span>
            </div>
          </template>
          <el-table :data="wu.rows" v-loading="wu.loading" empty-text="选择原料/包材查看受影响的成品配方">
            <el-table-column label="受影响成品" min-width="170"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }} · {{ row.filingNo || '未备案' }}</div></template></el-table-column>
            <el-table-column label="配方版本" width="120"><template #default="{ row }"><span class="mono">V{{ row.versionNo }}</span> <el-tag size="small" :type="STATUS[row.status]" disable-transitions>{{ row.statusLabel }}</el-tag></template></el-table-column>
            <el-table-column label="每件单耗" width="120" align="right"><template #default="{ row }"><span class="mono">{{ qty(row.qtyPer) }} {{ row.unit }}</span></template></el-table-column>
            <el-table-column label="浓度" width="95" align="right"><template #default="{ row }"><span class="mono">{{ row.concentrationPct != null ? `${row.concentrationPct}%` : '—' }}</span></template></el-table-column>
            <el-table-column prop="supplyModeLabel" label="供料" width="95" />
            <el-table-column label="合规校验" min-width="180"><template #default="{ row }"><span :class="{ bad: row.checkLevel === 'BANNED' || row.checkLevel === 'OVER_LIMIT' }">{{ row.checkMessage }}</span></template></el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <!-- 配方草稿 -->
    <el-dialog v-model="dr.visible" :title="`${dr.first ? '录入首版配方' : dr.id ? '修改配方变更' : '发起配方变更'}：${dr.fgName}`" width="780px">
      <el-form label-position="top" @submit.prevent>
        <p v-if="dr.first" class="muted small" style="margin-top:0">包材在这里补上。保存后由质量安全负责人签批，签批后才生效、才能下生产单。</p>
        <el-form-item v-if="!dr.id && !dr.first" :label="dr.changeRequired ? '关联的变更（必选）' : '关联的变更（选填）'">
          <el-select id="dr-change" v-model="dr.changeId" clearable :placeholder="dr.options ? (dr.options.length ? '选择实施中的配方或原料变更' : '没有实施中的配方或原料变更') : '正在读取…'" style="width:100%">
            <el-option v-for="o in dr.options || []" :key="o.id" :value="o.id" :label="`${o.changeNo} ${o.title}（${o.changeTypeLabel}）`" />
          </el-select>
          <p v-if="dr.changeRequired && dr.options && !dr.options.length" class="small bad" style="margin:4px 0 0">要先到“变更控制”提出配方变更并批准。</p>
        </el-form-item>
        <el-form-item v-if="!dr.first" label="变更内容和原因"><el-input id="dr-note" v-model="dr.changeNote" type="textarea" :rows="2" maxlength="500" show-word-limit /></el-form-item>
        <p v-if="drSpec" class="muted small">这是其他规格，原料要和主规格的生效配方一致（按净含量折算），这里只改包材。
          <el-button v-if="!dr.locked" size="small" :loading="dr.scaling" @click="scaleRaw">按主规格重算原料</el-button></p>
        <p v-if="dr.locked" class="muted small">这个版本的备案已提交或完成，配方行不能改。</p>
        <div v-for="(l, i) in dr.lines" :key="i" class="bom-row">
          <el-select aria-label="物料" :disabled="dr.locked" v-model="l.itemId" placeholder="选择物料" filterable @change="check">
            <el-option v-for="m in rd.materials.value" :key="m.id" :value="m.id" :label="`${m.code} ${m.name}${m.banned ? '（禁用）' : ''}`" />
          </el-select>
          <el-input-number aria-label="每件单耗" :disabled="dr.locked" v-model="l.qtyPer" :min="0" :precision="6" :controls="false" placeholder="每件单耗" @change="check" />
          <el-select aria-label="供料方式" :disabled="dr.locked" v-model="l.supplyMode"><el-option value="BRAND" label="品牌供料" /><el-option value="OEM" label="工厂代采" /></el-select>
          <el-button text :disabled="dr.locked || dr.lines.length === 1" @click="dr.lines.splice(i, 1); check()">删除</el-button>
        </div>
        <el-button size="small" :disabled="dr.locked" @click="dr.lines.push({ itemId: null, qtyPer: null, supplyMode: 'BRAND' })">添加一行</el-button>
        <div class="checks">
          <div v-for="c in dr.problems" :key="c.itemId" class="small bad">{{ c.itemName }}：{{ c.checkMessage }}</div>
        </div>
        <FormulaCost v-if="dr.visible" :fg-item-id="dr.fgItemId" :lines="dr.lines" />
      </el-form>
      <template #footer>
        <el-button @click="dr.visible = false">取消</el-button>
        <el-button type="primary" :loading="dr.saving" :disabled="dr.problems.length > 0 || (!dr.id && !dr.first && !dr.options)" @click="saveDraft">{{ dr.first ? '保存首版配方' : '保存草稿' }}</el-button>
      </template>
    </el-dialog>

    <!-- 签批 / 退回 -->
    <el-dialog v-model="sg.visible" :title="sg.mode === 'approve' ? `签批生效：V${sg.v?.versionNo}` : `退回：V${sg.v?.versionNo}`" width="480px">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">{{ sg.v?.fgName }}：{{ sg.v?.changeNote }}</p>
        <el-form-item v-if="sg.mode === 'reject'" label="退回原因"><el-input id="sg-reason" v-model="sg.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="sg-pwd" v-model="sg.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sg.visible = false">取消</el-button>
        <el-button type="primary" :loading="sg.saving" @click="sign">{{ sg.mode === 'approve' ? '签批生效' : '确认退回' }}</el-button>
      </template>
    </el-dialog>

    <!-- 登记备案 -->
    <FilingFormDialog ref="filingForm" :versions="versions" :filings="filings" @saved="filingSaved" />

    <FilingReviewDialog ref="filingDialog" @changed="load" @edit="(row) => filingForm.edit(row)" />

    <!-- 批量签批首版 -->
    <el-dialog v-model="ff.visible" title="批量签批首版配方" width="860px">
      <p class="muted small" style="margin-top:0">逐个核对物料和每件单耗，不对的不要勾选，到版本卡片上退回。签批后写入 BOM，才能下生产单。</p>
      <el-table ref="ffTable" :data="ff.rows" v-loading="ff.loading" max-height="50vh" scrollbar-tabindex="0" row-key="id" empty-text="没有待签批的首版配方" @selection-change="(s) => (ff.chosen = s)">
        <el-table-column type="selection" width="44" />
        <el-table-column label="成品" min-width="150"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }} · V{{ row.versionNo }}</div></template></el-table-column>
        <el-table-column label="配方" min-width="320"><template #default="{ row }"><span class="small">{{ row.content }}</span></template></el-table-column>
        <el-table-column label="录入" width="120"><template #default="{ row }"><span class="small">{{ row.createdBy }}</span><div class="muted small">{{ fmtTime(row.createdAt) }}</div></template></el-table-column>
      </el-table>
      <el-form label-position="top" style="margin-top:12px" @submit.prevent>
        <el-form-item label="签批密码"><el-input id="ff-pwd" v-model="ff.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ff.visible = false">取消</el-button>
        <el-button type="primary" :loading="ff.saving" :disabled="!ff.chosen.length" @click="signFirst">签批 {{ ff.chosen.length }} 个首版配方</el-button>
      </template>
    </el-dialog>

    <!-- 备案完成 -->
    <el-dialog v-model="fc.visible" :title="`${fc.fill ? '补登类型和日期' : '备案完成'}：${fc.row?.fgName || ''}`" width="480px">
      <el-form label-position="top" @submit.prevent>
        <template v-if="fc.fill">
          <p class="muted small" style="margin-top:0">编号 {{ fc.row?.filingNo }} 是从主数据带出来的，请照备案凭证或注册证填，登记后不能再改。</p>
          <el-form-item label="类型"><el-select v-model="fc.filingType" style="width:100%"><el-option value="GENERAL" label="普通化妆品备案" /><el-option value="SPECIAL" label="特殊化妆品注册" /></el-select></el-form-item>
        </template>
        <el-form-item v-else label="备案 / 注册编号"><el-input id="fc-no" v-model="fc.filingNo" class="mono" maxlength="60" /></el-form-item>
        <el-form-item label="完成日期"><el-date-picker v-model="fc.filedDate" value-format="YYYY-MM-DD" :clearable="false" style="width:100%" /></el-form-item>
        <p v-if="keepsExpiry" class="muted small">变更不改变注册证的有效期，按现行的 {{ keepsExpiry }}。</p>
        <el-form-item v-else :label="fc.filingType === 'SPECIAL' ? '注册证有效期（到期后不能上市放行）' : '有效期（普通备案不用填）'"><el-date-picker v-model="fc.expiryDate" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <p v-if="!fc.fill" class="muted small" style="margin:0">编号会同步到物料的备案编号。</p>
      </el-form>
      <template #footer>
        <el-button @click="fc.visible = false">取消</el-button>
        <el-button type="primary" :loading="fc.saving" @click="completeFiling">{{ fc.fill ? '补登日期' : '登记完成' }}</el-button>
      </template>
    </el-dialog>

    <!-- 配方多版本对比 -->
    <el-dialog v-model="cmp.visible" :title="`配方版本对比：${cmp.p?.fgName || ''}`" width="820px">
      <div v-if="cmp.p" class="toolbar" style="margin-bottom:12px">
        <el-select v-model="cmp.fromId" placeholder="基准版本" style="width:170px" @change="runCompare">
          <el-option v-for="v in cmp.p.versions" :key="v.id" :value="v.id" :label="`V${v.versionNo}（${v.statusLabel}）`" />
        </el-select>
        <span>对比</span>
        <el-select v-model="cmp.toId" placeholder="目标版本" style="width:170px" @change="runCompare">
          <el-option v-for="v in cmp.p.versions" :key="v.id" :value="v.id" :label="`V${v.versionNo}（${v.statusLabel}）`" />
        </el-select>
        <el-tag v-if="cmp.data?.requiresRefiling" type="warning" size="small" disable-transitions>涉及原料变动，需重新备案</el-tag>
        <span v-if="cmp.data?.costDelta != null" class="small mono">
          物料成本：¥{{ cmp.data.fromMaterialCost }} → ¥{{ cmp.data.toMaterialCost }}（{{ Number(cmp.data.costDelta) >= 0 ? '+' : '' }}{{ cmp.data.costDelta }} / {{ cmp.data.costDeltaPct ?? 0 }}%）
        </span>
      </div>
      <el-table :data="cmp.data?.lines || []" v-loading="cmp.loading" size="small" max-height="360">
        <el-table-column label="变化" width="80"><template #default="{ row }"><el-tag size="small" :type="row.changeKind === 'ADDED' ? 'success' : row.changeKind === 'REMOVED' ? 'danger' : row.changeKind === 'CHANGED' ? 'warning' : 'info'" disable-transitions>{{ row.changeKindLabel }}</el-tag></template></el-table-column>
        <el-table-column label="物料" min-width="160"><template #default="{ row }">{{ row.itemName }}<div class="muted small mono">{{ row.itemCode }}</div></template></el-table-column>
        <el-table-column label="基准单耗" width="115" align="right"><template #default="{ row }"><span class="mono">{{ qty(row.fromQty) }}</span></template></el-table-column>
        <el-table-column label="目标单耗" width="115" align="right"><template #default="{ row }"><span class="mono">{{ qty(row.toQty) }}</span></template></el-table-column>
        <el-table-column label="浓度变化" width="150" align="right"><template #default="{ row }"><span class="mono">{{ row.fromPct != null || row.toPct != null ? `${row.fromPct ?? '—'}% → ${row.toPct ?? '—'}%` : '—' }}</span></template></el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CircleCheckFilled, WarningFilled } from '@element-plus/icons-vue'
import http from '../api'
import AnnualReportPane from '../components/AnnualReportPane.vue'
import ConsistencyPane from '../components/ConsistencyPane.vue'
import ExportButton from '../components/ExportButton.vue'
import FilingFormDialog from '../components/FilingFormDialog.vue'
import FormulaCost from '../components/FormulaCost.vue'
import FormulaTrialPane from '../components/FormulaTrialPane.vue'
import FilingReviewDialog from '../components/FilingReviewDialog.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import ProductSpecPane from '../components/ProductSpecPane.vue'
import ProductStandardPane from '../components/ProductStandardPane.vue'
import { useAuth } from '../stores/auth'
import { REVIEW_TAG } from '../utils/filing'
import { fmtQty, fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { useRefData } from '../utils/refdata'
import { textMatch, usePaged } from '../utils/table'

const STATUS = { DRAFT: 'info', PENDING: 'warning', EFFECTIVE: 'success', RETIRED: 'info', DISCARDED: 'info' }
// 备案行上的下一步；没有下一步的只看详情
const NEXT = { REVIEWING: '审核', REJECTED: '整改', APPROVED: '登记提交' }

const auth = useAuth()
const route = useRoute()
const rd = useRefData()
const tab = ref(['filings', 'standards', 'products', 'annual', 'consistency', 'routing', ...(auth.canSeeFormula() ? ['cost'] : [])].includes(route.query.tab) ? route.query.tab : 'versions')
const canEdit = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA'))
const canFile = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'QA', 'QSO'))
const canRoute = computed(() => auth.hasAny('ADMIN', 'MASTER_DATA', 'PRODUCTION'))
const isQso = computed(() => auth.hasAny('QSO'))
const canSee = computed(() => auth.canSeeFormula())
const nextLabel = (row) => (row.status === 'REVIEWING' ? isQso.value : canFile.value) && NEXT[row.status] || '详情'
const narrow = window.innerWidth <= 768
const filingDialog = ref(null)
const qty = (v) => (v == null ? '—' : fmtQty(v, 6))

const versions = ref([])
const filings = ref([])
const summary = ref(null)
const ft = usePaged(filings, { match: textMatch('fgName', 'fgCode', 'filingNo') })
const pendingCount = computed(() => versions.value.filter((v) => v.status === 'PENDING').length)

// 按成品分组，版本从新到旧；已作废的不显示
const products = computed(() => {
  const map = new Map()
  for (const v of versions.value) {
    if (v.status === 'DISCARDED') continue
    if (!map.has(v.fgItemId)) map.set(v.fgItemId, { fgItemId: v.fgItemId, fgName: v.fgName, fgCode: v.fgCode, versions: [], inProgress: false })
    const p = map.get(v.fgItemId)
    p.versions.push(v)
    if (v.status === 'DRAFT' || v.status === 'PENDING') p.inProgress = true
  }
  const list = [...map.values()]
  list.forEach((p) => p.versions.sort((a, b) => b.versionNo - a.versionNo))
  return list.sort((a, b) => a.fgCode.localeCompare(b.fgCode))
})

const loader = useLoader(async () => {
  const [a, b, s] = await Promise.all([
    http.get('/plm/formulas'),
    http.get('/plm/filings'),
    http.get('/plm/formulas/summary', { silent: true }).catch(() => null)
  ])
  versions.value = a
  filings.value = b
  summary.value = s
})
const load = () => loader.run()
const reloadProducts = () => { load(); rd.load() }

// ---------- 配方草稿 ----------
const dr = reactive({ visible: false, saving: false, scaling: false, id: null, first: false, locked: false, fgItemId: null, fgName: '', changeNote: '', lines: [], problems: [], changeId: null, options: null, changeRequired: false })
const optionsReq = latestOnly()
// 成本试算里的配方：已有生效配方的发起变更，没有的录入首版
const openFromTrial = ({ fg, first, lines }) => openDraft({ fgItemId: fg.id, fgName: fg.name, versions: [] }, null, { first, lines })
function openDraft(p, v, trial) {
  const source = v || p.versions.find((x) => x.status === 'EFFECTIVE')
  Object.assign(dr, {
    visible: true, id: v?.id ?? null, first: !!trial?.first, locked: !!v?.filingLocked, fgItemId: p.fgItemId, fgName: p.fgName, changeNote: v?.changeNote ?? '', problems: [], changeId: null, options: null, changeRequired: false,
    lines: (trial?.lines || source?.lines || []).map((l) => ({ itemId: l.itemId, qtyPer: Number(l.qtyPer), supplyMode: l.supplyMode }))
  })
  check()
  // 新草稿才能关联变更；可选的变更读完之前不能保存，否则开关打开时一定报错
  if (!dr.id && !dr.first) loadChangeOptions()
}
async function loadChangeOptions() {
  const current = optionsReq()
  const o = await http.get('/changes/formula-options')
  if (!current()) return
  dr.options = o.changes
  dr.changeRequired = o.required
}
const drSpec = computed(() => !!rd.item(dr.fgItemId)?.mainItemId)
// 原料换成主规格折算过来的，包材保留正在填的
async function scaleRaw() {
  const fg = dr.fgItemId
  dr.scaling = true
  try {
    const list = await http.get(`/plm/products/${fg}/formula-lines`)
    if (dr.fgItemId !== fg) return
    const isRaw = (l) => rd.item(l.itemId)?.itemType === 'RM'
    dr.lines = [...list.filter(isRaw).map((l) => ({ ...l, qtyPer: Number(l.qtyPer) })), ...dr.lines.filter((l) => !isRaw(l))]
    check()
  } finally {
    dr.scaling = false
  }
}
const draftLines = () => dr.lines.filter((l) => l.itemId && l.qtyPer > 0)
let seq = 0
async function check() {
  const lines = draftLines()
  if (!lines.length) {
    dr.problems = []
    return
  }
  const mine = ++seq
  try {
    const res = await http.post(`/boms/${dr.fgItemId}/check`, { lines }, { silent: true })
    if (mine === seq) dr.problems = res.filter((c) => c.checkLevel === 'BANNED' || c.checkLevel === 'OVER_LIMIT')
  } catch {
    if (mine === seq) dr.problems = []
  }
}
async function saveDraft() {
  const body = { changeNote: dr.changeNote, lines: draftLines(), changeId: dr.id ? undefined : dr.changeId }
  if (!body.lines.length) return ElMessage.warning('至少填写一行物料')
  if (!dr.id && dr.changeRequired && !dr.changeId) return ElMessage.warning('请选择关联的变更')
  dr.saving = true
  try {
    if (dr.first) await http.put(`/boms/${dr.fgItemId}`, { lines: body.lines })
    else if (dr.id) await http.put(`/plm/versions/${dr.id}`, body)
    else await http.post(`/plm/formulas/${dr.fgItemId}/draft`, body)
    ElMessage.success(dr.first ? '首版配方已保存，等待质量安全负责人签批' : '草稿已保存，确认后提交签批')
    dr.visible = false
    load()
  } finally {
    dr.saving = false
  }
}
async function submit(v) {
  await http.post(`/plm/versions/${v.id}/submit`)
  ElMessage.success('已提交，等待质量安全负责人签批')
  load()
}
async function discard(v) {
  try {
    await ElMessageBox.confirm(`作废 ${v.fgName} 的 V${v.versionNo}？版本号不会复用，记录会保留。`, '作废配方变更', { confirmButtonText: '作废', cancelButtonText: '取消', type: 'warning' })
  } catch {
    return
  }
  await http.post(`/plm/versions/${v.id}/discard`)
  ElMessage.success('已作废')
  load()
}

// ---------- 签批 ----------
const sg = reactive({ visible: false, saving: false, v: null, mode: 'approve', reason: '', password: '' })
const openSign = (v, mode) => Object.assign(sg, { visible: true, v, mode, reason: '', password: '' })
async function sign() {
  sg.saving = true
  try {
    if (sg.mode === 'approve') await http.post(`/plm/versions/${sg.v.id}/approve`, { password: sg.password })
    else await http.post(`/plm/versions/${sg.v.id}/reject`, { reason: sg.reason, password: sg.password })
    ElMessage.success(sg.mode === 'approve' ? `V${sg.v.versionNo} 已生效` : '已退回')
    sg.visible = false
    load()
  } finally {
    sg.saving = false
  }
}

// 上线时一批首版配方一起签；配方变更要逐个看变化，不在这里
const firstPending = computed(() => versions.value.filter((v) => v.status === 'PENDING' && v.firstVersion).length)
const ffTable = ref(null)
const ff = reactive({ visible: false, loading: false, saving: false, rows: [], chosen: [], password: '' })
async function openFirst() {
  Object.assign(ff, { visible: true, loading: true, rows: [], chosen: [], password: '' })
  try {
    ff.rows = await http.get('/plm/versions/pending-first')
  } finally {
    ff.loading = false
  }
}
async function signFirst() {
  ff.saving = true
  try {
    const r = await http.post('/plm/versions/approve-first', { ids: ff.chosen.map((v) => v.id), password: ff.password })
    ElMessage.success(`${r.approved} 个首版配方已生效`)
    ff.visible = false
    load()
  } finally {
    ff.saving = false
  }
}

// ---------- 备案 ----------
const filingForm = ref(null)
const openFiling = (v) => filingForm.value.open(v)
async function filingSaved(row) {
  tab.value = 'filings'
  await load()
  // 改完内容回到整改窗口，接着填整改情况送审
  if (row.status === 'REJECTED') filingDialog.value.open(row)
}
const needDates = (row) => canFile.value && row.status === 'FILED' && !row.filedDate
const fc = reactive({ visible: false, saving: false, fill: false, row: null, filingType: 'GENERAL', filingNo: '', filedDate: '', expiryDate: '' })
const currentOf = (row) => filings.value.find((x) => x.fgItemId === row?.fgItemId && x.current)
const keepsExpiry = computed(() => !fc.fill && fc.row?.applyKind === 'CHANGE' && currentOf(fc.row)?.expiryDate)
const openComplete = (row) => Object.assign(fc, { visible: true, fill: row.status === 'FILED', row, filingType: row.filingType, filingNo: row.applyKind === 'CHANGE' ? currentOf(row)?.filingNo ?? '' : '', filedDate: row.status === 'FILED' ? '' : today(), expiryDate: '' })
async function completeFiling() {
  fc.saving = true
  try {
    if (fc.fill) await http.post(`/plm/filings/${fc.row.id}/dates`, { filingType: fc.filingType, filedDate: fc.filedDate || null, expiryDate: fc.expiryDate || null })
    else await http.post(`/plm/filings/${fc.row.id}/complete`, { filingNo: fc.filingNo, filedDate: fc.filedDate, expiryDate: fc.expiryDate || null })
    ElMessage.success(fc.fill ? '类型和日期已登记' : '备案已完成')
    fc.visible = false
    load()
  } finally {
    fc.saving = false
  }
}
async function withdraw(row) {
  let reason
  try {
    reason = (await ElMessageBox.prompt('写明撤回原因。', `撤回 ${row.fgName} 的备案`, { confirmButtonText: '撤回', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请填写撤回原因' })).value
  } catch {
    return
  }
  await http.post(`/plm/filings/${row.id}/withdraw`, { reason })
  ElMessage.success('已撤回')
  load()
}

// ---------- 工艺路线 ----------
const emptyStep = () => ({ name: '', instruction: '', critical: false, ipcName: '', ipcMin: undefined, ipcMax: undefined, ipcUnit: '', requiresEquipment: false, bulkStep: false })
const rt = reactive({ fgItemId: null, steps: [], saving: false })
const routingReq = latestOnly()

async function loadRouting() {
  const current = routingReq()
  const list = await http.get(`/mes/routings/${rt.fgItemId}`)
  // 换了成品后旧响应才回来时要丢掉，否则 A 的工序会被存到 B 上
  if (!current()) return
  rt.steps = list.map((s) => ({ ...s, ipcMin: s.ipcMin ?? undefined, ipcMax: s.ipcMax ?? undefined, ipcName: s.ipcName || '', ipcUnit: s.ipcUnit || '', instruction: s.instruction || '' }))
}
function move(i, d) {
  const [s] = rt.steps.splice(i, 1)
  rt.steps.splice(i + d, 0, s)
}
async function saveRouting() {
  rt.saving = true
  try {
    await http.put(`/mes/routings/${rt.fgItemId}`, { steps: rt.steps.map(({ name, instruction, critical, ipcName, ipcMin, ipcMax, ipcUnit, requiresEquipment, bulkStep }) => ({ name, instruction, critical, ipcName, ipcMin: ipcMin ?? null, ipcMax: ipcMax ?? null, ipcUnit, requiresEquipment, bulkStep: !!bulkStep })) })
    ElMessage.success('工艺路线已保存，之后发料的工单按新路线')
    loadRouting()
  } finally {
    rt.saving = false
  }
}

// ---------- 配方版本对比 / PIF / 原料反查 ----------
const openPif = (fgItemId) => window.open(`/pif-report?fg=${fgItemId}`, '_blank')
const openPqr = (fgItemId) => window.open(`/pqr-print?fg=${fgItemId}`, '_blank')
const cmp = reactive({ visible: false, loading: false, p: null, fromId: null, toId: null, data: null })
function openCompare(p) {
  cmp.p = p
  cmp.toId = p.versions[0]?.id ?? null
  cmp.fromId = p.versions[1]?.id ?? p.versions[0]?.id ?? null
  cmp.visible = true
  runCompare()
}
async function runCompare() {
  if (!cmp.fromId || !cmp.toId) return
  cmp.loading = true
  try { cmp.data = await http.get('/plm/formulas/compare', { params: { fromVersionId: cmp.fromId, toVersionId: cmp.toId } }) } finally { cmp.loading = false }
}
const wu = reactive({ itemId: null, loading: false, rows: [] })
async function loadWhereUsed() {
  if (!wu.itemId) { wu.rows = []; return }
  wu.loading = true
  try { wu.rows = await http.get(`/plm/where-used/${wu.itemId}`) } finally { wu.loading = false }
}

onMounted(() => {
  load()
  rd.load()
})
</script>

<style scoped>
.kpi-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 12px; }
.kpi-card { background: var(--el-bg-color); border: 1px solid var(--el-border-color-light); border-radius: 8px; padding: 12px 14px; cursor: pointer; transition: border-color 0.15s; }
.kpi-card:hover { border-color: var(--el-color-primary-light-5); }
.kpi-card.danger { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.kpi-card.warn { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.kpi-label { font-size: 12px; color: var(--el-text-color-secondary); }
.kpi-val { font-size: 22px; font-weight: 700; margin: 4px 0 2px; line-height: 1.2; }
.kpi-unit { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.kpi-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.products { display: grid; gap: 14px; min-height: 80px; }
@media (max-width: 900px) { .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.ph { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; }
.ver { padding: 10px 0; border-top: 1px solid var(--lg-stroke); }
.ver:first-child { border-top: 0; padding-top: 0; }
.ver.RETIRED { opacity: .65; }
.vh { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 13px; }
.vno { font-weight: 700; }
.grow { flex: 1 1 200px; min-width: 0; }
.changes { margin: 8px 0; }
.filing { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin: 6px 0; }
.actions { margin-top: 8px; }
.lines { margin-top: 6px; border: 0; }
.line { display: flex; justify-content: space-between; gap: 12px; padding: 2px 0; }
.ok { color: var(--el-color-success); }
.warn { color: var(--el-color-warning); }
.bad { color: var(--el-color-danger); }
.bom-row { display: grid; grid-template-columns: minmax(0, 1fr) 130px 110px auto; gap: 8px; margin-bottom: 8px; }
.bom-row .el-input-number { width: 100%; }
.checks { margin-top: 8px; display: grid; gap: 4px; }
.step { display: grid; grid-template-columns: 28px minmax(0, 1fr) auto; gap: 10px; padding: 10px 0; border-top: 1px solid var(--lg-stroke); }
.step:first-child { border-top: 0; padding-top: 0; }
.sno { width: 26px; height: 26px; border-radius: 50%; display: grid; place-items: center; background: var(--lg-fill); font-size: 12px; }
.sbody { display: grid; gap: 6px; min-width: 0; }
.srow { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.sops { display: flex; flex-direction: column; align-items: flex-end; }
.sops .el-button + .el-button { margin-left: 0; }
@media (max-width: 640px) {
  .bom-row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
  .step { grid-template-columns: 28px minmax(0, 1fr); }
  .sops { grid-column: 2; flex-direction: row; justify-content: flex-end; }
}
</style>
