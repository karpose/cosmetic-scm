<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>合规资料</h2>
        <p>产品的安全评估、检验报告、功效依据和标签，都对应配方版本，配方变了要重新评估。法规目录决定配方、下单和询价能不能过校验。</p>
      </div>
      <div class="toolbar">
        <ExportButton v-if="tab === 'products'" report="compliance-status" label="导出合规台账" />
        <ExportButton v-else-if="tab === 'evidence'" report="product-evidence" label="导出检验和功效台账" />
        <ExportButton v-else-if="tab === 'regulatory' && auth.canSeeFormula()" report="regulatory-violations" label="导出冲突清单" />
        <el-button :loading="loader.loading.value" @click="refresh">刷新</el-button>
        <el-button v-if="tab === 'products'" @click="openAssessors">安全评估人员</el-button>
        <el-button v-if="tab === 'products' && canRegister" type="primary" @click="openCreate()">登记资料</el-button>
        <el-button v-if="tab === 'regulatory' && canEditCatalog" type="primary" @click="importOpen = true">导入法规目录</el-button>
      </div>
    </div>

    <div v-if="summary" class="kpi-grid">
      <div class="kpi-card">
        <div class="muted small">成品合规齐套率</div>
        <div class="kpi-val mono">{{ summary.completeRatePct != null ? `${summary.completeRatePct}%` : '—' }} <span class="muted small">（{{ summary.completeCount }}/{{ summary.totalWithFormula }}）</span></div>
      </div>
      <div class="kpi-card" :class="{ warn: summary.staleCount > 0 }">
        <div class="muted small">配方变更待重评 / 待签批</div>
        <div class="kpi-val mono">{{ summary.staleCount }} <span class="muted small">/ {{ summary.pendingDocCount }}</span></div>
      </div>
      <div class="kpi-card" :class="{ warn: summary.violationCount > 0 }">
        <div class="muted small">生效配方法规冲突</div>
        <div class="kpi-val mono">{{ summary.violationCount }} <span class="muted small">（物料差异 {{ summary.gapCount }}）</span></div>
      </div>
      <div class="kpi-card">
        <div class="muted small">有效法规目录条目</div>
        <div class="kpi-val mono">{{ summary.activeRuleCount }}</div>
      </div>
    </div>

    <el-tabs v-model="tab" class="seg">
      <el-tab-pane :label="`产品档案（${incomplete} 个不全）`" name="products" />
      <el-tab-pane :label="`检验和功效（${evidenceOpen} 个没齐）`" name="evidence" />
      <el-tab-pane :label="`法规目录（${activeRules} 条）`" name="regulatory" />
      <el-tab-pane v-if="auth.canSeeFormula()" label="原料资料" name="materials" />
    </el-tabs>

    <RawMaterialPane v-if="tab === 'materials'" ref="materials" @changed="load" />
    <LoadError v-else-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />

    <template v-else-if="tab === 'products' || tab === 'evidence'">
      <EvidencePane v-if="tab === 'evidence'" :rows="evidence" :docs="docs" :versions="versions" @changed="load" @created="created" />
      <el-card v-else shadow="never" body-style="padding:0 0 8px">
        <template #header><div class="filters"><el-input v-model="pt.keyword.value" placeholder="搜索编码、成品名称" clearable /></div></template>
        <el-table :data="pt.paged.value" v-loading="loader.loading.value" empty-text="还没有成品">
          <el-table-column label="成品" min-width="190"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }}</div></template></el-table-column>
          <el-table-column label="生效配方" width="90"><template #default="{ row }"><span class="mono">{{ row.versionNo ? `V${row.versionNo}` : '—' }}</span></template></el-table-column>
          <el-table-column label="安全评估" width="130"><template #default="{ row }"><el-tag :type="STATE[row.safety].tag" size="small" disable-transitions>{{ STATE[row.safety].label }}</el-tag></template></el-table-column>
          <el-table-column label="标签" width="130"><template #default="{ row }"><el-tag :type="STATE[row.label].tag" size="small" disable-transitions>{{ STATE[row.label].label }}</el-tag></template></el-table-column>
          <el-table-column label="" width="190" :fixed="narrow ? false : 'right'">
            <template #default="{ row }">
              <el-button v-if="row.versionId && auth.canSeeFormula()" size="small" text @click="openIngredients(row)">全成分表</el-button>
              <el-button v-if="row.versionId && canRegister" size="small" text @click="openCreate(row)">登记</el-button>
            </template>
          </el-table-column>
        </el-table>
        <ListPager v-model:page="pt.page.value" v-model:size="pt.size.value" :total="pt.total.value" />
      </el-card>

      <el-card shadow="never" body-style="padding:0 0 8px" style="margin-top:14px">
        <template #header><b>资料记录</b></template>
        <el-table :data="dt.paged.value" empty-text="还没有登记资料">
          <el-table-column label="编号" width="150"><template #default="{ row }"><a href="#" class="mono" @click.prevent="openFiles(row)">{{ row.docNo }}</a><div class="muted small mono">{{ row.docDate }}</div></template></el-table-column>
          <el-table-column label="成品和版本" min-width="170"><template #default="{ row }">{{ row.fgName }} <span class="mono muted small">V{{ row.versionNo }}</span></template></el-table-column>
          <el-table-column label="资料" min-width="220"><template #default="{ row }"><b>{{ row.docTypeLabel }}</b> {{ row.title }}<div v-if="row.claim && !row.evals?.length" class="small">宣称：{{ row.claim }}</div><div class="muted small">{{ row.evaluator }}</div><EvidenceDetail :doc="row" /></template></el-table-column>
          <el-table-column label="状态" width="130"><template #default="{ row }"><StatusTag :status="row.status" :label="row.statusLabel" /><div v-if="row.signedBy" class="muted small">{{ row.signedBy }}</div><div v-if="row.rejectNote || row.voidReason" class="muted small">{{ row.rejectNote || row.voidReason }}</div></template></el-table-column>
          <el-table-column label="" width="190" :fixed="narrow ? false : 'right'">
            <template #default="{ row }">
              <el-button v-if="row.status === 'PENDING' && isQso" size="small" type="primary" @click="openApprove(row)">签批</el-button>
              <el-button v-if="row.status === 'PENDING' && isQso" size="small" text @click="note(row, 'reject', '退回', '写明退回原因。')">退回</el-button>
              <el-button v-if="row.status === 'APPROVED' && row.evals?.length && !row.summaryDate && canRegister" size="small" text type="primary" @click="openSummary(row)">登记摘要公布</el-button>
              <el-button v-if="row.status === 'APPROVED' && isQso" size="small" text @click="note(row, 'void', '作废', '作废后要重新登记。记录会保留。')">作废</el-button>
            </template>
          </el-table-column>
        </el-table>
        <ListCapHint :count="docs.length" />
        <ListPager v-model:page="dt.page.value" v-model:size="dt.size.value" :total="dt.total.value" />
      </el-card>
    </template>

    <template v-else>
      <el-alert type="warning" :closable="false" show-icon title="系统不内置法规内容。目录要按官方发布的版本导入，并写明来源；法规更新时要重新导入。按 INCI 名称、别名和 CAS 号对照，复配原料按签批过的组分对照。还没施行的新规填上施行日期就可以先导入：现在不拦，到那天自动生效。" />
      <el-card v-if="compare?.violations.length" shadow="never" class="block" body-style="padding:0 0 8px">
        <template #header><b class="late">生效配方不符合目录（{{ compare.violations.length }}）</b></template>
        <el-table :data="compare.violations" size="small">
          <el-table-column label="成品" min-width="180"><template #default="{ row }">{{ row.fgName }}<div class="muted small mono">{{ row.fgCode }}</div></template></el-table-column>
          <el-table-column prop="itemCode" label="物料" width="140" />
          <el-table-column prop="message" label="问题" min-width="260" />
        </el-table>
      </el-card>
      <el-card v-for="u in compare?.upcoming || []" :key="u.effectiveFrom" shadow="never" class="block" body-style="padding:0 0 8px">
        <template #header>
          <b><span class="mono">{{ u.effectiveFrom }}</span> 起施行（{{ u.ruleCount }} 条，还有 {{ u.daysLeft }} 天）</b>
          <div class="muted small">{{ u.issues.length ? `${upcomingProducts(u)} 个成品的配方到时会不符合，请在施行前调整配方并办变更。施行前已经生产的能卖到什么时候，以公告为准。` : '现在的配方到时都符合。' }}</div>
        </template>
        <el-table v-if="u.issues.length" :data="u.issues" size="small" max-height="280" scrollbar-tabindex="0">
          <el-table-column label="成品和配方" min-width="180"><template #default="{ row }">{{ row.fgName }}<div class="muted small"><span class="mono">{{ row.fgCode }} V{{ row.versionNo }}</span> {{ row.statusLabel }}</div></template></el-table-column>
          <el-table-column v-if="auth.canSeeFormula()" prop="itemCode" label="物料" width="140" />
          <el-table-column prop="message" label="施行后的问题" min-width="240" />
        </el-table>
        <template v-if="u.materials.length">
          <p class="sub small"><b>处理方式会变的原料（{{ u.materials.length }}）</b></p>
          <el-table :data="u.materials" size="small" max-height="240" scrollbar-tabindex="0">
            <el-table-column label="物料" min-width="170"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}</div></template></el-table-column>
            <el-table-column prop="from" label="现在" min-width="130" />
            <el-table-column prop="to" label="施行后" min-width="130" />
          </el-table>
        </template>
      </el-card>
      <el-card v-if="compare?.gaps.length" shadow="never" class="block" body-style="padding:0 0 8px">
        <template #header><b>物料和目录不一致（{{ compare.gaps.length }}）</b></template>
        <el-table :data="compare.gaps" size="small" max-height="280" scrollbar-tabindex="0">
          <el-table-column label="物料" min-width="170"><template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.code }}</div></template></el-table-column>
          <el-table-column prop="inci" label="INCI" min-width="150" />
          <el-table-column prop="detail" label="问题" min-width="280" />
        </el-table>
      </el-card>
      <el-card shadow="never" class="block" body-style="padding:0 0 8px">
        <template #header><div class="filters"><el-input v-model="rt.keyword.value" placeholder="搜索 INCI、中文名、CAS、来源" clearable /></div></template>
        <el-table :data="rt.paged.value" empty-text="还没有导入法规目录">
          <el-table-column label="INCI" min-width="190"><template #default="{ row }">{{ row.inciName }}<div class="muted small">{{ row.cnName }} <span class="mono">{{ row.casNo }}</span></div><div v-if="row.aliases" class="muted small">别名：{{ row.aliases }}</div></template></el-table-column>
          <el-table-column label="类别" width="90"><template #default="{ row }"><el-tag :type="row.catalog === 'BANNED' ? 'danger' : 'warning'" size="small" disable-transitions>{{ row.catalogLabel }}</el-tag></template></el-table-column>
          <el-table-column label="上限" width="90" align="right"><template #default="{ row }"><span class="mono">{{ row.maxPct != null ? `${fmtQty(row.maxPct)}%` : '—' }}</span></template></el-table-column>
          <el-table-column prop="conditions" label="条件" min-width="150" />
          <el-table-column prop="source" label="来源" min-width="170" />
          <el-table-column label="状态" width="170"><template #default="{ row }"><el-tag :type="RULE_TAG[row.state]" size="small" disable-transitions>{{ row.stateLabel }}</el-tag> <el-button v-if="canEditCatalog && ['IN_FORCE', 'UPCOMING'].includes(row.state)" size="small" text @click="retire(row)">停用</el-button><div v-if="row.effectiveFrom" class="muted small"><span class="mono">{{ row.effectiveFrom }}</span> 施行</div></template></el-table-column>
        </el-table>
        <ListPager v-model:page="rt.page.value" v-model:size="rt.size.value" :total="rt.total.value" />
      </el-card>
    </template>

    <el-dialog v-model="cr.visible" title="登记合规资料" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-grid">
          <el-form-item label="成品">
            <el-select id="cd-fg" v-model="cr.fgItemId" filterable placeholder="选择成品" style="width:100%" @change="cr.formulaVersionId = null">
              <el-option v-for="p in withFormula" :key="p.fgItemId" :value="p.fgItemId" :label="`${p.fgName}（${p.fgCode}）`" />
            </el-select>
          </el-form-item>
          <el-form-item label="资料类型">
            <el-select id="cd-type" v-model="cr.docType" style="width:100%">
              <el-option value="SAFETY" label="安全评估" />
              <el-option value="LABEL" label="标签" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="对应配方版本（默认当前生效版本；配方变更时可以先为新版本做评估）">
          <el-select id="cd-version" v-model="cr.formulaVersionId" clearable placeholder="当前生效版本" style="width:100%">
            <el-option v-for="v in versionOptions" :key="v.id" :value="v.id" :label="`V${v.versionNo} · ${v.statusLabel}`" />
          </el-select>
        </el-form-item>
        <el-form-item label="标题"><el-input id="cd-title" v-model="cr.title" maxlength="120" placeholder="如：安全评估报告 2026-01" /></el-form-item>
        <div class="form-grid">
          <el-form-item label="评估人或出具机构"><el-input id="cd-evaluator" v-model="cr.evaluator" maxlength="100" /></el-form-item>
          <el-form-item label="日期"><el-date-picker id="cd-date" v-model="cr.docDate" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="(d) => d > startOfToday" /></el-form-item>
        </div>
        <template v-if="cr.docType === 'SAFETY'">
          <div class="form-grid">
            <el-form-item label="评估版本（选填）">
              <el-select v-model="cr.safetyVersion" clearable placeholder="默认不限" style="width:100%">
                <el-option value="FULL" label="完整版（2025.5.1 强制）" />
                <el-option value="SIMPLIFIED" label="简化版" />
              </el-select>
            </el-form-item>
            <el-form-item label="关联安全评估人员（选填）">
              <el-select v-model="cr.assessorId" clearable filterable placeholder="从资质档案选择" style="width:100%" @change="onPickAssessor">
                <el-option v-for="a in activeAssessors" :key="a.id" :value="a.id" :label="`${a.name}（${a.experienceYears}年${a.expired ? '·已过期' : ''}）`" />
              </el-select>
            </el-form-item>
          </div>
          <div v-if="cr.safetyVersion === 'FULL'" class="form-grid">
            <el-form-item label="防腐挑战试验">
              <el-select v-model="cr.preservativeStatus" placeholder="完整版签批必填" style="width:100%">
                <el-option value="PASS" label="已通过" />
                <el-option value="WAIVED" label="豁免（须写依据）" />
                <el-option value="NA" label="不适用" />
              </el-select>
            </el-form-item>
            <el-form-item label="防腐挑战依据（豁免时必填）"><el-input v-model="cr.preservativeBasis" maxlength="300" placeholder="报告号或豁免依据" /></el-form-item>
            <el-form-item label="包材相容性评估">
              <el-select v-model="cr.compatibilityStatus" placeholder="完整版签批必填" style="width:100%">
                <el-option value="PASS" label="已通过" />
                <el-option value="WAIVED" label="豁免（须写依据）" />
                <el-option value="NA" label="不适用" />
              </el-select>
            </el-form-item>
            <el-form-item label="包材相容性依据（豁免时必填）"><el-input v-model="cr.compatibilityBasis" maxlength="300" placeholder="相容性报告号或豁免依据" /></el-form-item>
          </div>
        </template>
        <el-form-item label="备注（选填）"><el-input id="cd-note" v-model="cr.note" type="textarea" :rows="2" maxlength="500" /></el-form-item>
        <p class="muted small">保存后点编号上传报告文件，再由质量安全负责人签批。检验报告和功效依据在“检验和功效”页签登记。</p>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="submitCreate">保存资料</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ap.visible" :title="`签批：${ap.row?.docNo || ''}`" width="480px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p style="margin-top:0">{{ ap.row?.fgName }} V{{ ap.row?.versionNo }}：{{ ap.row?.docTypeLabel }} {{ ap.row?.title }}</p>
        <EvidenceDetail v-if="ap.row" :doc="ap.row" />
        <AttachmentList v-if="ap.row" owner-type="COMPLIANCE_DOC" :owner-id="ap.row.id" title="报告文件" empty-text="还没有上传文件，上传后才能签批" />
        <p v-if="ap.row?.createdBy === auth.user?.username" class="late small">这份资料是您登记的，要由另一位质量安全负责人签批。</p>
        <el-form-item label="签批密码"><el-input id="cd-password" v-model="ap.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ap.visible = false">取消</el-button>
        <el-button type="primary" :loading="ap.saving" @click="submitApprove">签批</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="sm.visible" :title="`登记摘要公布：${sm.row?.docNo || ''}`" width="480px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">注册人、备案人要在国家药监局指定的专门网站公布功效宣称依据的摘要。登记后不能改，请核对后再保存。</p>
        <el-form-item label="公布日期"><el-date-picker v-model="sm.publishedOn" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="(d) => d > startOfToday" /></el-form-item>
        <el-form-item label="公布在哪里"><el-input id="cd-summary-ref" v-model="sm.ref" maxlength="200" placeholder="如：备案平台的产品页" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sm.visible = false">取消</el-button>
        <el-button type="primary" :loading="sm.saving" @click="submitSummary">登记摘要公布</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="fl.visible" :title="`报告文件：${fl.row?.docNo || ''}`" width="560px">
      <p v-if="!auth.canSeeFormula()" class="muted small">安全评估等报告含配方，不对销售和只读账号开放。</p>
      <AttachmentList v-else-if="fl.row" owner-type="COMPLIANCE_DOC" :owner-id="fl.row.id" :can-upload="auth.canAttach() && fl.row.status !== 'VOID'" title="报告文件" />
      <template #footer><el-button @click="fl.visible = false">关闭</el-button></template>
    </el-dialog>

    <el-dialog v-model="ing.visible" :title="`全成分表草稿：${ing.data?.fgName || ''}`" width="680px">
      <template v-if="ing.data">
        <el-alert type="warning" :closable="false" show-icon title="这只是草稿，不能直接用于标签。" :description="ing.data.problems.join('；')" />
        <el-table :data="ing.data.lines" size="small" max-height="300" style="margin-top:12px" scrollbar-tabindex="0">
          <el-table-column label="原料" min-width="150"><template #default="{ row }">{{ row.itemName }}<div v-if="row.from" class="muted small">来自 {{ row.from }}</div></template></el-table-column>
          <el-table-column prop="inci" label="INCI" min-width="170" />
          <el-table-column label="含量" width="100" align="right"><template #default="{ row }"><span class="mono">{{ row.pct != null ? `${fmtQty(row.pct)}%` : '—' }}</span></template></el-table-column>
        </el-table>
        <p class="small" style="margin-bottom:0"><b>排序：</b>{{ ing.data.text }}</p>
      </template>
      <template #footer><el-button @click="ing.visible = false">关闭</el-button></template>
    </el-dialog>

    <ImportDialog v-model="importOpen" kind="regulated" @done="load" />

    <el-dialog v-model="as.visible" title="安全评估人员资质档案" width="760px">
      <div v-if="canEditAssessor" class="form-grid" style="margin-bottom:10px">
        <el-input v-model="as.name" placeholder="姓名" maxlength="80" />
        <el-input v-model="as.qualification" placeholder="专业背景与学历（如毒理学硕士）" maxlength="200" />
        <el-input-number v-model="as.experienceYears" :min="5" :max="60" :controls="false" placeholder="从业年限（≥5）" style="width:100%" />
        <el-input v-model="as.certNo" placeholder="证书/编号（选填）" maxlength="80" />
        <el-date-picker v-model="as.validUntil" type="date" value-format="YYYY-MM-DD" placeholder="资质有效期（选填）" style="width:100%" />
        <el-button type="primary" :loading="as.saving" @click="saveAssessor">新增人员</el-button>
      </div>
      <el-table :data="assessors" size="small" empty-text="还没有登记安全评估人员">
        <el-table-column prop="name" label="姓名" width="110" />
        <el-table-column prop="qualification" label="专业背景与学历" min-width="180" />
        <el-table-column label="年限" width="70"><template #default="{ row }">{{ row.experienceYears }} 年</template></el-table-column>
        <el-table-column prop="certNo" label="证书编号" width="130" />
        <el-table-column label="有效期" width="115"><template #default="{ row }"><span class="mono" :class="{ late: row.expired }">{{ row.validUntil || '长期' }}</span></template></el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.active ? (row.expired ? 'warning' : 'success') : 'info'" size="small" disable-transitions>{{ row.active ? (row.expired ? '已过期' : '有效') : '已停用' }}</el-tag>
            <el-button v-if="canEditAssessor" size="small" text @click="toggleAssessor(row)">{{ row.active ? '停用' : '启用' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <template #footer><el-button @click="as.visible = false">关闭</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import AttachmentList from '../components/AttachmentList.vue'
import EvidenceDetail from '../components/EvidenceDetail.vue'
import EvidencePane from '../components/EvidencePane.vue'
import ExportButton from '../components/ExportButton.vue'
import ImportDialog from '../components/ImportDialog.vue'
import ListCapHint from '../components/ListCapHint.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import RawMaterialPane from '../components/RawMaterialPane.vue'
import StatusTag from '../components/StatusTag.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, startOfBusinessDay, today } from '../utils/format'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'

const STATE = {
  OK: { tag: 'success', label: '已签批' },
  PENDING: { tag: 'warning', label: '待签批' },
  STALE: { tag: 'danger', label: '要重新评估' },
  MISSING: { tag: 'info', label: '未登记' }
}
const RULE_TAG = { IN_FORCE: 'success', UPCOMING: 'warning', REPLACED: 'info', RETIRED: 'info' }
const route = useRoute()
const auth = useAuth()
const tab = ref(['regulatory', 'evidence'].includes(route.query.tab) || (route.query.tab === 'materials' && auth.canSeeFormula()) ? route.query.tab : 'products')
const materials = ref(null)
const canRegister = computed(() => auth.hasAny('MASTER_DATA', 'RD', 'RA', 'QA', 'QSO'))
const canEditCatalog = computed(() => auth.hasAny('QA', 'QSO', 'RA'))
const canEditAssessor = computed(() => auth.hasAny('ADMIN', 'QA', 'QSO', 'RA'))
const isQso = computed(() => auth.hasAny('QSO'))
const products = ref([])
const docs = ref([])
const evidence = ref([])
const rules = ref([])
const assessors = ref([])
const activeAssessors = computed(() => assessors.value.filter((a) => a.active))
const compare = ref(null)
const summary = ref(null)
const versions = ref([])
const importOpen = ref(false)
const loader = useLoader(async () => {
  const [p, d, r, c, v, s, e, asList] = await Promise.all([
    http.get('/compliance/products'),
    http.get('/compliance/docs'),
    http.get('/regulatory'),
    http.get('/regulatory/comparison'),
    http.get('/plm/formulas'),
    http.get('/compliance/summary'),
    http.get('/compliance/evidence'),
    http.get('/plm/assessors', { silent: true }).catch(() => [])
  ])
  assessors.value = asList || []
  products.value = p
  docs.value = d
  rules.value = r
  compare.value = c
  versions.value = v
  summary.value = s
  evidence.value = e
})
const load = () => loader.run()
function refresh() {
  load()
  materials.value?.load()
}
const pt = usePaged(products, { match: textMatch('fgCode', 'fgName') })
const EVIDENCE_TYPES = ['TEST_REPORT', 'EFFICACY']
const dt = usePaged(computed(() => docs.value.filter((d) => EVIDENCE_TYPES.includes(d.docType) === (tab.value === 'evidence'))), { pageSize: 10 })
const rt = usePaged(rules, { match: textMatch('inciName', 'cnName', 'casNo', 'source', 'aliases') })
const incomplete = computed(() => products.value.filter((p) => p.versionId && !(p.safety === 'OK' && p.label === 'OK')).length)
const evidenceOpen = computed(() => evidence.value.filter((e) => e.needs.some((n) => n.state === 'MISSING' || n.state === 'PENDING')).length)
const activeRules = computed(() => rules.value.filter((r) => r.state === 'IN_FORCE').length)
const upcomingProducts = (u) => new Set(u.issues.map((i) => i.fgItemId)).size
const withFormula = computed(() => products.value.filter((p) => p.versionId))
const startOfToday = startOfBusinessDay()
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const cr = reactive({ visible: false, saving: false, fgItemId: null, docType: 'SAFETY', formulaVersionId: null, title: '', evaluator: '', docDate: null, note: '', assessorId: null, safetyVersion: '', preservativeStatus: '', preservativeBasis: '', compatibilityStatus: '', compatibilityBasis: '' })
const versionOptions = computed(() => versions.value.filter((v) => v.fgItemId === cr.fgItemId && ['DRAFT', 'PENDING', 'EFFECTIVE'].includes(v.status)))
function openCreate(row) {
  Object.assign(cr, { visible: true, saving: false, fgItemId: row?.fgItemId || null, docType: 'SAFETY', formulaVersionId: null, title: '', evaluator: '', docDate: today(), note: '', assessorId: null, safetyVersion: '', preservativeStatus: '', preservativeBasis: '', compatibilityStatus: '', compatibilityBasis: '' })
}
function onPickAssessor(id) {
  const a = assessors.value.find((x) => x.id === id)
  if (a && !cr.evaluator.trim()) cr.evaluator = a.name
}
async function submitCreate() {
  if (!cr.fgItemId) return ElMessage.warning('请选择成品')
  if (!cr.title.trim() || !cr.evaluator.trim() || !cr.docDate) return ElMessage.warning('请填写标题、评估人和日期')
  cr.saving = true
  try {
    const d = await http.post('/compliance/docs', {
      fgItemId: cr.fgItemId, docType: cr.docType, formulaVersionId: cr.formulaVersionId, title: cr.title, evaluator: cr.evaluator, docDate: cr.docDate, note: cr.note,
      assessorId: cr.docType === 'SAFETY' ? cr.assessorId : null,
      safetyVersion: cr.docType === 'SAFETY' && cr.safetyVersion ? cr.safetyVersion : null,
      preservativeStatus: cr.docType === 'SAFETY' && cr.preservativeStatus ? cr.preservativeStatus : null,
      preservativeBasis: cr.docType === 'SAFETY' && cr.preservativeBasis ? cr.preservativeBasis : null,
      compatibilityStatus: cr.docType === 'SAFETY' && cr.compatibilityStatus ? cr.compatibilityStatus : null,
      compatibilityBasis: cr.docType === 'SAFETY' && cr.compatibilityBasis ? cr.compatibilityBasis : null
    })
    ElMessage.success(`资料 ${d.docNo} 已登记，请上传报告文件`)
    cr.visible = false
    await created(d)
  } finally {
    cr.saving = false
  }
}

const as = reactive({ visible: false, saving: false, name: '', qualification: '', experienceYears: 5, certNo: '', validUntil: null })
async function openAssessors() {
  as.visible = true
  assessors.value = await http.get('/plm/assessors')
}
async function saveAssessor() {
  if (!as.name.trim() || !as.qualification.trim()) return ElMessage.warning('请填写姓名与专业背景')
  as.saving = true
  try {
    await http.post('/plm/assessors', { name: as.name, qualification: as.qualification, experienceYears: as.experienceYears || 5, certNo: as.certNo || null, validUntil: as.validUntil || null })
    ElMessage.success('已登记安全评估人员')
    Object.assign(as, { name: '', qualification: '', experienceYears: 5, certNo: '', validUntil: null })
    assessors.value = await http.get('/plm/assessors')
  } finally {
    as.saving = false
  }
}
async function toggleAssessor(row) {
  await http.post(`/plm/assessors/${row.id}/active`, null, { params: { active: !row.active } })
  assessors.value = await http.get('/plm/assessors')
}

async function created(d) {
  await load()
  openFiles(d)
}

const sm = reactive({ visible: false, saving: false, row: null, publishedOn: null, ref: '' })
function openSummary(row) {
  Object.assign(sm, { visible: true, saving: false, row, publishedOn: today(), ref: '' })
}
async function submitSummary() {
  if (!sm.publishedOn || !sm.ref.trim()) return ElMessage.warning('请填写公布日期和公布在哪里')
  sm.saving = true
  try {
    await http.post(`/compliance/docs/${sm.row.id}/summary`, { publishedOn: sm.publishedOn, ref: sm.ref })
    ElMessage.success('摘要公布已登记')
    sm.visible = false
    load()
  } finally {
    sm.saving = false
  }
}

const fl = reactive({ visible: false, row: null })
function openFiles(row) {
  Object.assign(fl, { visible: true, row })
}

const ap = reactive({ visible: false, saving: false, row: null, password: '' })
function openApprove(row) {
  Object.assign(ap, { visible: true, saving: false, row, password: '' })
}
async function submitApprove() {
  if (!ap.password) return ElMessage.warning('请输入签批密码')
  ap.saving = true
  try {
    await http.post(`/compliance/docs/${ap.row.id}/approve`, { password: ap.password })
    ElMessage.success('已签批')
    ap.visible = false
    load()
  } finally {
    ap.saving = false
  }
}

async function note(row, action, title, hint) {
  let text
  try {
    text = (await ElMessageBox.prompt(hint, `${title} ${row.docNo}`, { confirmButtonText: title, cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请写明原因' })).value
  } catch {
    return
  }
  await http.post(`/compliance/docs/${row.id}/${action}`, { note: text })
  ElMessage.success(`已${title}`)
  load()
}

const ing = reactive({ visible: false, data: null })
async function openIngredients(row) {
  ing.data = await http.get(`/compliance/products/${row.fgItemId}/ingredients`)
  ing.visible = true
}

async function retire(row) {
  let reason
  try {
    reason = (await ElMessageBox.prompt(row.state === 'UPCOMING' ? '停用后到施行日也不会生效，现行的一版不受影响，记录会保留。' : '停用后不再校验，记录会保留。', `停用 ${row.inciName}${row.state === 'UPCOMING' ? `（${row.effectiveFrom} 施行）` : ''}`, { confirmButtonText: '停用', cancelButtonText: '取消', inputValidator: (v) => !!v?.trim() || '请写明停用原因' })).value
  } catch {
    return
  }
  await http.post(`/regulatory/${row.id}/retire`, { reason })
  ElMessage.success('已停用')
  load()
}
</script>

<style scoped>
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 12px; }
.kpi-card { padding: 14px 16px; border-radius: 14px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 4px; }
.kpi-card.warn { border-color: var(--el-color-danger-light-5); }
.kpi-val { font-size: 20px; font-weight: 600; }
.block { margin-top: 14px; }
.sub { margin: 14px 12px 6px; }
.late { color: var(--el-color-danger); }
</style>
