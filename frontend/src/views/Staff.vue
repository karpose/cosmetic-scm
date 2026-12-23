<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>人员健康和培训</h2>
        <p>从业人员健康检查和培训档案（GMP 第十、十一条，检查要点委托生产版第 11 项）。直接从事化妆品生产活动的人员上岗前和每年要健康检查，新入职和调岗的考核合格后才能上岗。含个人健康信息，只有管理员和质量部门能看。</p>
      </div>
      <div class="toolbar">
        <el-button :loading="loader.loading.value" @click="load">刷新</el-button>
        <el-button v-if="tab === 'staff'" type="primary" @click="openStaff()">登记人员</el-button>
        <el-button v-if="tab === 'plans'" type="primary" @click="createPlan">编制年度计划</el-button>
        <el-button v-if="tab === 'sessions'" type="primary" :disabled="!data" @click="openSession()">登记培训</el-button>
      </div>
    </div>

    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="load" />
    <el-tabs v-else-if="data" v-model="tab" class="seg">
      <el-tab-pane label="人员档案" name="staff">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <div class="toolbar bar">
            <el-input v-model="people.keyword.value" class="search" clearable placeholder="姓名、工号、岗位" aria-label="筛选人员" />
            <el-select v-model="due" class="pick" aria-label="筛选要处理的人员">
              <el-option value="active" label="在职人员" />
              <el-option value="health" :label="`健康检查要处理（${data.healthProblems + data.healthDueSoon}）`" />
              <el-option value="training" :label="`没有上岗考核记录（${data.postMissing}）`" />
              <el-option value="left" label="已离职" />
            </el-select>
            <ExportButton report="staff-files" label="导出人员档案" />
            <ExportButton report="staff-health-checks" label="导出健康检查" />
          </div>
          <el-table :data="people.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="没有符合条件的人员">
            <el-table-column label="人员" min-width="140">
              <template #default="{ row }">{{ row.name }}<div class="muted small mono">{{ row.staffNo }}<template v-if="row.username"> · {{ row.username }}</template></div><div v-if="narrow" class="muted small">{{ row.postName }}</div></template>
            </el-table-column>
            <el-table-column v-if="!narrow" label="岗位" min-width="150"><template #default="{ row }">{{ row.postName }}<div class="muted small">{{ row.departmentName || '没有选部门' }}</div></template></el-table-column>
            <el-table-column v-if="!narrow" label="上岗日期" width="130"><template #default="{ row }">{{ row.postSince }}<div v-if="row.leftOn" class="muted small">{{ row.leftOn }} 离职</div></template></el-table-column>
            <el-table-column label="健康检查" min-width="130">
              <template #default="{ row }">
                <el-tag :type="HEALTH_TAG[row.health]" size="small" disable-transitions>{{ row.healthLabel }}</el-tag>
                <div v-if="row.directProduction && row.validUntil" class="muted small">至 {{ row.validUntil }}</div>
              </template>
            </el-table-column>
            <el-table-column v-if="!narrow" label="上岗考核" min-width="130">
              <template #default="{ row }">
                <template v-if="row.postPassedOn">{{ row.postPassedOn }} 合格<div v-if="row.postPassedLate" class="warn small">晚于上岗日期</div></template>
                <span v-else class="warn small">没有合格记录</span>
              </template>
            </el-table-column>
            <el-table-column label="" width="80" :fixed="narrow ? false : 'right'"><template #default="{ row }"><el-button size="small" text type="primary" @click="openDetail(row)">档案</el-button></template></el-table-column>
          </el-table>
          <ListPager v-model:page="people.page.value" v-model:size="people.size.value" :total="people.total.value" />
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="培训计划" name="plans">
        <div class="stack">
          <el-card v-if="!training.plans.length" shadow="never"><p class="muted">还没有培训计划。点“编制年度计划”，列出入职培训和年度培训，提交后由质量安全负责人批准。</p></el-card>
          <el-card v-for="p in training.plans" :key="p.id" shadow="never">
            <template #header>
              <div class="toolbar">
                <b class="grow">{{ p.planYear }} 年培训计划 <span class="muted small">第 {{ p.versionNo }} 版</span> <el-tag :type="PLAN_TAG[p.status]" size="small" disable-transitions>{{ p.statusLabel }}</el-tag></b>
                <template v-if="p.status === 'DRAFT'">
                  <el-button size="small" @click="openItem(p)">添加培训项</el-button>
                  <el-button size="small" type="primary" @click="planAction(p, 'submit', '已提交，等质量安全负责人批准')">提交批准</el-button>
                </template>
                <template v-if="p.status === 'SUBMITTED' && isQso">
                  <el-button size="small" @click="planReason(p, 'return', '退回计划', '退回意见')">退回</el-button>
                  <el-button size="small" type="primary" @click="approve(p)">批准计划</el-button>
                </template>
                <el-button v-if="p.status === 'APPROVED'" size="small" @click="planReason(p, 'adjust', '调整计划', '调整原因')">调整计划</el-button>
              </div>
            </template>
            <p v-if="p.note" class="small">{{ p.note }}</p>
            <p v-if="p.approvedBy" class="muted small">{{ p.approvedBy }} {{ fmtTime(p.approvedAt) }} 批准{{ p.status === 'APPROVED' ? '' : '过上一版' }}</p>
            <p v-if="p.gaps.length" class="warn small">计划里还没有：{{ p.gaps.join('、') }}</p>
            <el-table :data="p.items" row-key="id" scrollbar-tabindex="0" empty-text="还没有培训项">
              <el-table-column label="培训主题" :min-width="narrow ? 125 : 180"><template #default="{ row }">{{ row.topic }}<div class="muted small">{{ row.kindLabel }} · {{ row.categoryLabel }} · {{ row.hours }} 学时</div></template></el-table-column>
              <el-table-column v-if="!narrow" label="培训对象" min-width="130" prop="audience" />
              <el-table-column label="计划完成" :min-width="narrow ? 105 : 110"><template #default="{ row }">{{ row.dueOn || '入职时' }}<div v-if="row.overdue" class="warn small">过期没做</div><div v-else-if="row.done" class="muted small">已培训</div></template></el-table-column>
              <el-table-column label="" :width="narrow ? 96 : 110">
                <template #default="{ row }">
                  <el-button v-if="p.status === 'APPROVED'" size="small" text type="primary" @click="openSession(row)">登记培训</el-button>
                  <el-button v-if="p.status === 'DRAFT'" size="small" text type="danger" @click="removeItem(p, row)">去掉</el-button>
                </template>
              </el-table-column>
            </el-table>
          </el-card>
          <div v-if="training.plans.length"><ExportButton report="staff-training-plans" label="导出培训计划" /></div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="培训记录" name="sessions">
        <el-card shadow="never" body-style="padding:0 0 8px">
          <div class="toolbar bar">
            <el-input v-model="sessions.keyword.value" class="search" clearable placeholder="主题、编号、参加人员" aria-label="筛选培训记录" />
            <ExportButton report="staff-training-records" label="导出培训档案" />
          </div>
          <el-table :data="sessions.paged.value" row-key="id" scrollbar-tabindex="0" empty-text="还没有培训记录">
            <el-table-column label="培训" min-width="190"><template #default="{ row }">{{ row.topic }}<div class="muted small"><span class="mono">{{ row.sessionNo }}</span> · {{ row.kindLabel }}</div></template></el-table-column>
            <el-table-column label="日期" width="120"><template #default="{ row }">{{ row.trainedOn }}<div class="muted small">{{ row.hours }} 学时</div></template></el-table-column>
            <el-table-column v-if="!narrow" label="参加人员" min-width="180"><template #default="{ row }"><div class="ellipsis">{{ row.attendees.map((a) => a.name).join('、') }}</div><div class="muted small">{{ row.attendees.length }} 人<span v-if="failed(row)" class="warn">，{{ failed(row) }} 人不合格</span></div></template></el-table-column>
            <el-table-column v-if="!narrow" label="状态" width="90"><template #default="{ row }">{{ row.voidedAt ? '已作废' : '有效' }}</template></el-table-column>
            <el-table-column label="" width="80" :fixed="narrow ? false : 'right'"><template #default="{ row }"><el-button size="small" text type="primary" @click="Object.assign(sd, { visible: true, row })">详情</el-button></template></el-table-column>
          </el-table>
          <ListPager v-model:page="sessions.page.value" v-model:size="sessions.size.value" :total="sessions.total.value" />
          <ListCapHint :count="training.sessions.length" :cap="300" />
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <!-- 已有岗位的输入提示。没用 el-autocomplete：下拉没打开时它的 aria-controls 指向不存在的元素，axe 不过 -->
    <datalist id="staff-posts"><option v-for="p in data?.posts || []" :key="p" :value="p" /></datalist>

    <!-- 登记、修改人员 -->
    <el-dialog v-model="sf.visible" :title="sf.id ? '修改人员' : '登记人员'" width="600px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-row">
          <el-form-item label="工号"><el-input id="sf-no" v-model="sf.staffNo" maxlength="32" /></el-form-item>
          <el-form-item label="姓名"><el-input id="sf-name" v-model="sf.name" maxlength="60" /></el-form-item>
        </div>
        <div class="form-row">
          <el-form-item label="部门（选填）"><el-select id="sf-dept" v-model="sf.departmentId" clearable placeholder="在“组织机构”里登记" style="width:100%"><el-option v-for="d in data?.departments || []" :key="d.id" :value="d.id" :label="d.name" /></el-select></el-form-item>
          <el-form-item label="系统账号（选填）"><el-select id="sf-user" v-model="sf.username" clearable filterable placeholder="不用系统的不选" style="width:100%"><el-option v-for="u in data?.accounts || []" :key="u.code" :value="u.code" :label="`${u.label}（${u.code}）`" /></el-select></el-form-item>
        </div>
        <el-form-item label="岗位"><el-input id="sf-post" v-model="sf.postName" list="staff-posts" maxlength="60" placeholder="如：研发打样" style="width:100%" /></el-form-item>
        <el-form-item label="是否直接从事化妆品生产活动">
          <el-radio-group v-model="sf.directProduction" aria-label="是否直接从事化妆品生产活动"><el-radio :value="true">是，上岗前和每年要健康检查</el-radio><el-radio :value="false">否</el-radio></el-radio-group>
        </el-form-item>
        <div class="form-row">
          <el-form-item label="入职日期"><el-date-picker id="sf-hired" v-model="sf.hiredOn" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
          <el-form-item label="现岗位上岗日期"><el-date-picker id="sf-post-since" v-model="sf.postSince" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        </div>
        <p class="muted small">哪些岗位算直接从事生产活动由质量部认定，系统不判断。调岗时改岗位和上岗日期，并登记新岗位的调岗培训。</p>
      </el-form>
      <template #footer>
        <el-button @click="sf.visible = false">取消</el-button>
        <el-button type="primary" :loading="sf.saving" @click="saveStaff">{{ sf.id ? '保存修改' : '登记人员' }}</el-button>
      </template>
    </el-dialog>

    <!-- 个人档案 -->
    <el-dialog v-model="dt.visible" :title="`档案 ${dt.data?.staff.name || ''}`" width="760px" destroy-on-close>
      <template v-if="dt.data">
        <p>{{ dt.data.staff.staffNo }} · {{ dt.data.staff.postName }} · {{ dt.data.staff.postSince }} 上岗 · {{ dt.data.staff.directProduction ? '直接从事生产活动' : '不直接从事生产活动' }}<template v-if="dt.data.staff.leftOn"> · {{ dt.data.staff.leftOn }} 离职 {{ dt.data.staff.leaveReason }}</template></p>
        <div class="toolbar">
          <template v-if="!dt.data.staff.leftOn">
            <el-button size="small" @click="openStaff(dt.data.staff)">修改</el-button>
            <el-button size="small" @click="leave">登记离职</el-button>
          </template>
          <el-button v-else size="small" @click="rejoin">重新入职</el-button>
        </div>
        <div class="toolbar sub"><h4>健康检查</h4><el-button size="small" type="primary" @click="openHealth">登记健康检查</el-button></div>
        <el-table :data="dt.data.healthChecks" row-key="id" scrollbar-tabindex="0" empty-text="还没有健康检查记录">
          <el-table-column label="检查日期" :min-width="narrow ? 105 : 120"><template #default="{ row }">{{ row.checkedOn }}<div class="muted small">有效期至 {{ row.validUntil }}</div></template></el-table-column>
          <el-table-column label="结论" :min-width="narrow ? 100 : 150"><template #default="{ row }"><span v-if="row.voidedAt" class="muted">已作废：{{ row.voidReason }}</span><template v-else>{{ row.fit ? '可以直接从事生产' : '不宜直接从事生产' }}<div v-if="row.handling" class="muted small">{{ row.handling }}</div></template></template></el-table-column>
          <el-table-column v-if="!narrow" label="机构和证明编号" min-width="150"><template #default="{ row }">{{ row.institution }}<div class="muted small">{{ row.certNo }}</div></template></el-table-column>
          <el-table-column label="" :width="narrow ? 124 : 130"><template #default="{ row }"><el-button size="small" text @click="dt.fileId = dt.fileId === row.id ? null : row.id">附件</el-button><el-button v-if="!row.voidedAt" size="small" text type="danger" @click="voidHealth(row)">作废</el-button></template></el-table-column>
        </el-table>
        <AttachmentList v-if="dt.fileId" :key="dt.fileId" owner-type="HEALTH_CHECK" :owner-id="dt.fileId" can-upload :title="`${dt.data.healthChecks.find((c) => c.id === dt.fileId)?.checkedOn} 的健康证明`" notice="只传健康证明，不要传含病情的体检报告。" />
        <h4>培训</h4>
        <el-table :data="dt.data.trainings" row-key="sessionNo" scrollbar-tabindex="0" empty-text="还没有培训记录">
          <el-table-column label="培训" :min-width="narrow ? 135 : 180"><template #default="{ row }">{{ row.topic }}<div class="muted small">{{ row.kindLabel }} · {{ row.categoryLabel }} · {{ row.methodLabel }}<template v-if="row.targetPost"> · 岗位 {{ row.targetPost }}</template></div></template></el-table-column>
          <el-table-column label="日期" :width="narrow ? 112 : 120"><template #default="{ row }">{{ row.trainedOn }}<div class="muted small">{{ row.hours }} 学时</div></template></el-table-column>
          <el-table-column label="考核" :min-width="narrow ? 80 : 100"><template #default="{ row }">{{ row.voided ? '记录已作废' : passText(row.passed) }}<div v-if="row.score" class="muted small">{{ row.score }}</div></template></el-table-column>
        </el-table>
      </template>
      <template #footer><el-button @click="dt.visible = false">关闭</el-button></template>
    </el-dialog>

    <!-- 健康检查 -->
    <el-dialog v-model="hc.visible" title="登记健康检查" width="520px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <div class="form-row">
          <el-form-item label="检查日期"><el-date-picker id="hc-on" v-model="hc.checkedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
          <el-form-item label="有效期至（选填）"><el-date-picker id="hc-until" v-model="hc.validUntil" type="date" value-format="YYYY-MM-DD" placeholder="不填按 1 年" style="width:100%" /></el-form-item>
        </div>
        <div class="form-row">
          <el-form-item label="检查机构"><el-input id="hc-org" v-model="hc.institution" maxlength="100" /></el-form-item>
          <el-form-item label="健康证明编号（选填）"><el-input id="hc-cert" v-model="hc.certNo" maxlength="60" /></el-form-item>
        </div>
        <el-form-item label="检查结论">
          <el-radio-group v-model="hc.fit" aria-label="检查结论"><el-radio :value="true">可以直接从事生产活动</el-radio><el-radio :value="false">不宜直接从事生产活动</el-radio></el-radio-group>
        </el-form-item>
        <el-form-item v-if="hc.fit === false" label="岗位安排"><el-input id="hc-handling" v-model="hc.handling" type="textarea" :rows="2" maxlength="500" placeholder="如：调离打样岗位，改做资料整理。不要写病名" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="hc.visible = false">取消</el-button>
        <el-button type="primary" :loading="hc.saving" @click="saveHealth">保存健康检查</el-button>
      </template>
    </el-dialog>

    <!-- 计划项 -->
    <el-dialog v-model="pi.visible" title="添加培训项" width="560px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="类型"><el-radio-group v-model="pi.kind" aria-label="类型"><el-radio value="ANNUAL">年度培训</el-radio><el-radio value="ONBOARD">入职培训</el-radio></el-radio-group></el-form-item>
        <el-form-item label="内容类别"><el-radio-group v-model="pi.category" aria-label="内容类别"><el-radio v-for="c in training.categories" :key="c.code" :value="c.code">{{ c.label }}</el-radio></el-radio-group></el-form-item>
        <el-form-item label="培训主题"><el-input id="pi-topic" v-model="pi.topic" maxlength="100" /></el-form-item>
        <el-form-item label="培训对象"><el-input id="pi-audience" v-model="pi.audience" maxlength="200" placeholder="如：质量部全体" /></el-form-item>
        <div class="form-row">
          <el-form-item v-if="pi.kind === 'ANNUAL'" label="计划完成日期"><el-date-picker id="pi-due" v-model="pi.dueOn" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
          <el-form-item label="学时"><el-input-number id="pi-hours" v-model="pi.hours" :min="0.5" :max="999" :step="0.5" :precision="1" style="width:100%" /></el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="pi.visible = false">取消</el-button>
        <el-button type="primary" :loading="pi.saving" @click="saveItem">添加到计划</el-button>
      </template>
    </el-dialog>

    <!-- 批准计划 -->
    <el-dialog v-model="ap.visible" :title="`批准 ${ap.plan?.planYear || ''} 年培训计划`" width="420px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="签批密码"><el-input id="ap-pwd" v-model="ap.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="submitApprove" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ap.visible = false">取消</el-button>
        <el-button type="primary" :loading="ap.saving" @click="submitApprove">签批批准</el-button>
      </template>
    </el-dialog>

    <!-- 登记培训 -->
    <el-dialog v-model="ts.visible" title="登记培训" width="720px" :close-on-click-modal="false">
      <el-form label-position="top" @submit.prevent>
        <p v-if="ts.planItemId" class="small">按计划登记：{{ ts.planTopic }}</p>
        <div class="form-row">
          <el-form-item label="培训类型"><el-select id="ts-kind" v-model="ts.kind" :disabled="!!ts.planItemId" style="width:100%"><el-option v-for="k in training.kinds" :key="k.code" :value="k.code" :label="k.label" /></el-select></el-form-item>
          <el-form-item label="内容类别"><el-select id="ts-category" v-model="ts.category" style="width:100%"><el-option v-for="k in training.categories" :key="k.code" :value="k.code" :label="k.label" /></el-select></el-form-item>
          <el-form-item label="培训方式"><el-select id="ts-method" v-model="ts.method" style="width:100%"><el-option v-for="k in training.methods" :key="k.code" :value="k.code" :label="k.label" /></el-select></el-form-item>
        </div>
        <el-form-item v-if="forPost" label="培训岗位"><el-input id="ts-post" v-model="ts.targetPost" list="staff-posts" maxlength="60" placeholder="和人员档案里的岗位写法一致" style="width:100%" /></el-form-item>
        <el-form-item label="培训主题"><el-input id="ts-topic" v-model="ts.topic" maxlength="100" /></el-form-item>
        <el-form-item label="培训内容"><el-input id="ts-content" v-model="ts.content" type="textarea" :rows="2" maxlength="1000" /></el-form-item>
        <div class="form-row">
          <el-form-item label="培训日期"><el-date-picker id="ts-on" v-model="ts.trainedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="afterToday" style="width:100%" /></el-form-item>
          <el-form-item label="学时"><el-input-number id="ts-hours" v-model="ts.hours" :min="0.5" :max="999" :step="0.5" :precision="1" style="width:100%" /></el-form-item>
          <el-form-item label="讲师或培训机构"><el-input id="ts-trainer" v-model="ts.trainer" maxlength="100" /></el-form-item>
        </div>
        <el-form-item label="考核方式（没有考核的不填）"><el-input id="ts-assess" v-model="ts.assessMethod" maxlength="100" placeholder="如：笔试、现场提问、实操" /></el-form-item>
        <el-form-item label="参加人员">
          <el-select id="ts-people" v-model="ts.staffIds" multiple filterable placeholder="选择人员" style="width:100%">
            <el-option v-for="s in data?.staff || []" :key="s.id" :value="s.id" :label="`${s.name}（${s.postName}）${s.leftOn ? '，已离职' : ''}`" />
          </el-select>
        </el-form-item>
        <div v-for="id in ts.staffIds" :key="id" class="attendee">
          <span class="grow">{{ nameOf(id) }}</span>
          <el-radio-group :model-value="ts.results[id]?.passed ?? null" :aria-label="`${nameOf(id)} 的考核结果`" @update:model-value="(v) => setResult(id, 'passed', v)">
            <el-radio :value="true">合格</el-radio><el-radio :value="false">不合格</el-radio><el-radio v-if="!forPost" :value="null">没有考核</el-radio>
          </el-radio-group>
          <el-input class="score" :model-value="ts.results[id]?.score || ''" maxlength="60" placeholder="成绩（选填）" :aria-label="`${nameOf(id)} 的成绩`" @update:model-value="(v) => setResult(id, 'score', v)" />
        </div>
      </el-form>
      <template #footer>
        <el-button @click="ts.visible = false">取消</el-button>
        <el-button type="primary" :loading="ts.saving" @click="saveSession">保存培训记录</el-button>
      </template>
    </el-dialog>

    <!-- 培训详情 -->
    <el-dialog v-model="sd.visible" :title="`培训记录 ${sd.row?.sessionNo || ''}`" width="640px" destroy-on-close>
      <template v-if="sd.row">
        <p><b>{{ sd.row.topic }}</b>（{{ sd.row.kindLabel }}，{{ sd.row.categoryLabel }}，{{ sd.row.methodLabel }}）</p>
        <p class="pre">{{ sd.row.content }}</p>
        <p>{{ sd.row.trainedOn }} · {{ sd.row.hours }} 学时 · {{ sd.row.trainer }}<template v-if="sd.row.targetPost"> · 培训岗位 {{ sd.row.targetPost }}</template><template v-if="sd.row.assessMethod"> · 考核方式 {{ sd.row.assessMethod }}</template></p>
        <el-table :data="sd.row.attendees" row-key="staffId" scrollbar-tabindex="0">
          <el-table-column label="参加人员" min-width="140"><template #default="{ row }">{{ row.name }}<div class="muted small">{{ row.postName }}</div></template></el-table-column>
          <el-table-column label="考核" min-width="120"><template #default="{ row }">{{ passText(row.passed) }}<template v-if="row.score">（{{ row.score }}）</template></template></el-table-column>
        </el-table>
        <p class="muted small">{{ sd.row.createdBy }} {{ fmtTime(sd.row.createdAt) }} 登记</p>
        <p v-if="sd.row.voidedAt">{{ sd.row.voidedBy }} {{ fmtTime(sd.row.voidedAt) }} 作废：{{ sd.row.voidReason }}</p>
        <AttachmentList owner-type="TRAINING_SESSION" :owner-id="sd.row.id" :can-upload="!sd.row.voidedAt" title="签到表、课件和试卷" />
      </template>
      <template #footer>
        <el-button v-if="sd.row && !sd.row.voidedAt" type="danger" plain @click="voidSession">作废</el-button>
        <el-button @click="sd.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../api'
import AttachmentList from '../components/AttachmentList.vue'
import ExportButton from '../components/ExportButton.vue'
import ListCapHint from '../components/ListCapHint.vue'
import ListPager from '../components/ListPager.vue'
import LoadError from '../components/LoadError.vue'
import { useAuth } from '../stores/auth'
import { fmtTime, today } from '../utils/format'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'
import { textMatch, usePaged } from '../utils/table'

const HEALTH_TAG = { NOT_REQUIRED: 'info', MISSING: 'danger', UNFIT: 'danger', EXPIRED: 'danger', DUE_SOON: 'warning', OK: 'success' }
const PLAN_TAG = { DRAFT: 'info', SUBMITTED: 'warning', APPROVED: 'success' }
const NEED_HEALTH = ['MISSING', 'UNFIT', 'EXPIRED', 'DUE_SOON']
const passText = (v) => (v === null || v === undefined ? '没有考核' : v ? '合格' : '不合格')
const failed = (row) => row.attendees.filter((a) => a.passed === false).length

const route = useRoute()
const auth = useAuth()
const isQso = computed(() => auth.hasAny('QSO'))
const TABS = ['staff', 'plans', 'sessions']
const DUES = ['health', 'training']
const tab = ref(TABS.includes(route.query.tab) ? route.query.tab : 'staff')
const due = ref(DUES.includes(route.query.due) ? route.query.due : 'active')
watch(() => route.query, (q) => {
  if (route.name !== 'staff') return
  tab.value = TABS.includes(q.tab) ? q.tab : 'staff'
  if (DUES.includes(q.due)) due.value = q.due
})
const narrow = ref(window.innerWidth <= 768)
const onResize = () => { narrow.value = window.innerWidth <= 768 }
const endOfToday = new Date(`${today()}T23:59:59`)
const afterToday = (d) => d > endOfToday

const data = ref(null)
const training = ref({ plans: [], sessions: [], kinds: [], categories: [], methods: [] })
const loader = useLoader(async () => {
  const [s, t] = await Promise.all([http.get('/staff'), http.get('/staff/training')])
  training.value = t
  data.value = s
})
const load = () => loader.run()
onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => window.removeEventListener('resize', onResize))

const shown = computed(() => (data.value?.staff || []).filter((s) => {
  if (due.value === 'left') return !!s.leftOn
  if (s.leftOn) return false
  if (due.value === 'health') return NEED_HEALTH.includes(s.health)
  return due.value !== 'training' || !s.postPassedOn
}))
const people = usePaged(shown, { match: textMatch('name', 'staffNo', 'postName', 'username') })
const sessions = usePaged(computed(() => training.value.sessions), { match: textMatch('topic', 'sessionNo', (r) => r.attendees.map((a) => a.name).join(' ')) })
const nameOf = (id) => data.value?.staff.find((s) => s.id === id)?.name || ''

async function askReason(message, title, placeholder, type) {
  const r = await ElMessageBox.prompt(message, title, {
    type, confirmButtonText: title, cancelButtonText: '取消', inputPlaceholder: placeholder,
    inputValidator: (v) => (!!v?.trim() && v.length <= 500) || '请填写不超过 500 字的原因'
  }).catch(() => null)
  return r?.value
}

// 人员
const sf = reactive({ visible: false, saving: false })
function openStaff(s) {
  Object.assign(sf, {
    visible: true, saving: false, id: s?.id || null, staffNo: s?.staffNo || '', name: s?.name || '', username: s?.username || '', departmentId: s?.departmentId || null,
    postName: s?.postName || '', directProduction: s ? s.directProduction : null, hiredOn: s?.hiredOn || today(), postSince: s?.postSince || today()
  })
}
async function saveStaff() {
  if (!sf.staffNo.trim() || !sf.name.trim() || !sf.postName.trim()) return ElMessage.warning('请填写工号、姓名和岗位')
  if (sf.directProduction === null) return ElMessage.warning('请选择是否直接从事化妆品生产活动')
  if (!sf.hiredOn || !sf.postSince) return ElMessage.warning('请选择入职日期和上岗日期')
  if (sf.saving) return
  sf.saving = true
  try {
    const body = { staffNo: sf.staffNo, name: sf.name, username: sf.username || null, departmentId: sf.departmentId || null, postName: sf.postName, directProduction: sf.directProduction, hiredOn: sf.hiredOn, postSince: sf.postSince }
    const s = sf.id ? await http.put(`/staff/${sf.id}`, body) : await http.post('/staff', body)
    ElMessage.success(sf.id ? '已保存' : `已登记 ${s.name}`)
    sf.visible = false
    await Promise.all([load(), openDetail(s)])
  } finally {
    sf.saving = false
  }
}

const dt = reactive({ visible: false, data: null, fileId: null })
const detailReq = latestOnly()
async function openDetail(s) {
  const current = detailReq()
  const d = await http.get(`/staff/${s.id}`)
  if (current()) Object.assign(dt, { visible: true, data: d, fileId: null })
}
const refresh = () => Promise.all([load(), openDetail(dt.data.staff)])
async function askDate(message, title) {
  const r = await ElMessageBox.prompt(message, title, { confirmButtonText: title, cancelButtonText: '取消', inputType: 'date', inputValue: today(), inputValidator: (v) => !!v || '请选择日期' }).catch(() => null)
  return r?.value
}
async function leave() {
  const leftOn = await askDate(`${dt.data.staff.name} 的离职日期。档案会保留，不会删除。`, '登记离职')
  if (!leftOn) return
  await http.post(`/staff/${dt.data.staff.id}/leave`, { leftOn })
  ElMessage.success('已登记离职')
  await refresh()
}
async function rejoin() {
  const postSince = await askDate(`${dt.data.staff.name} 重新上岗的日期。`, '重新入职')
  if (!postSince) return
  await http.post(`/staff/${dt.data.staff.id}/rejoin`, { postSince })
  ElMessage.success('已登记重新入职')
  await refresh()
}

// 健康检查
const hc = reactive({ visible: false, saving: false })
function openHealth() {
  Object.assign(hc, { visible: true, saving: false, checkedOn: today(), validUntil: '', institution: '', certNo: '', fit: null, handling: '' })
}
async function saveHealth() {
  if (!hc.checkedOn || !hc.institution.trim()) return ElMessage.warning('请填写检查日期和检查机构')
  if (hc.fit === null) return ElMessage.warning('请选择检查结论')
  if (!hc.fit && !hc.handling.trim()) return ElMessage.warning('请写明岗位安排')
  if (hc.saving) return
  hc.saving = true
  try {
    await http.post(`/staff/${dt.data.staff.id}/health-checks`, { checkedOn: hc.checkedOn, validUntil: hc.validUntil || null, institution: hc.institution, certNo: hc.certNo, fit: hc.fit, handling: hc.fit ? null : hc.handling })
    ElMessage.success('已登记健康检查')
    hc.visible = false
    await refresh()
  } finally {
    hc.saving = false
  }
}
async function voidHealth(row) {
  const reason = await askReason(`作废 ${row.checkedOn} 的健康检查记录。`, '作废记录', '作废原因', 'warning')
  if (!reason) return
  await http.post(`/staff/${dt.data.staff.id}/health-checks/${row.id}/void`, { reason })
  ElMessage.success('已作废')
  await refresh()
}

// 培训计划
async function createPlan() {
  const r = await ElMessageBox.prompt('一年一份，列入职培训和年度培训。', '编制年度计划', {
    confirmButtonText: '编制计划', cancelButtonText: '取消', inputValue: today().slice(0, 4), inputPlaceholder: '年份', inputValidator: (v) => /^20\d\d$/.test(v || '') || '请填写 4 位年份'
  }).catch(() => null)
  if (!r) return
  const p = await http.post('/staff/training/plans', { planYear: Number(r.value) })
  ElMessage.success(`已建 ${p.planYear} 年培训计划，请添加培训项`)
  await load()
}
async function planAction(p, action, message, body = {}) {
  await http.post(`/staff/training/plans/${p.id}/${action}`, body)
  ElMessage.success(message)
  await load()
}
async function planReason(p, action, title, placeholder) {
  const reason = await askReason(action === 'adjust' ? '计划会回到编制中，改完要重新提交批准。' : '计划会回到编制中。', title, placeholder)
  if (reason) await planAction(p, action, action === 'adjust' ? '已转为调整，请修改后重新提交' : '已退回', { reason })
}
const pi = reactive({ visible: false, saving: false })
function openItem(p) {
  Object.assign(pi, { visible: true, saving: false, planId: p.id, kind: 'ANNUAL', category: 'LAW', topic: '', audience: '', dueOn: `${p.planYear}-12-31`, hours: 2 })
}
async function saveItem() {
  if (!pi.topic.trim() || !pi.audience.trim()) return ElMessage.warning('请填写培训主题和培训对象')
  if (pi.kind === 'ANNUAL' && !pi.dueOn) return ElMessage.warning('请选择计划完成日期')
  if (!pi.hours) return ElMessage.warning('请填写学时')
  if (pi.saving) return
  pi.saving = true
  try {
    await http.post(`/staff/training/plans/${pi.planId}/items`, { kind: pi.kind, category: pi.category, topic: pi.topic, audience: pi.audience, dueOn: pi.kind === 'ANNUAL' ? pi.dueOn : null, hours: pi.hours })
    ElMessage.success('已添加')
    pi.visible = false
    await load()
  } finally {
    pi.saving = false
  }
}
async function removeItem(p, row) {
  const yes = await ElMessageBox.confirm(`从计划里去掉“${row.topic}”？`, '去掉培训项', { confirmButtonText: '去掉', cancelButtonText: '取消' }).catch(() => false)
  if (yes) await planAction(p, `items/${row.id}/remove`, '已去掉')
}
const ap = reactive({ visible: false, saving: false, plan: null, password: '' })
function approve(p) {
  Object.assign(ap, { visible: true, saving: false, plan: p, password: '' })
}
async function submitApprove() {
  if (!ap.password) return ElMessage.warning('请输入签批密码')
  if (ap.saving) return
  ap.saving = true
  try {
    await planAction(ap.plan, 'approve', '已批准', { password: ap.password })
    ap.visible = false
  } finally {
    ap.saving = false
  }
}

// 培训记录
const ts = reactive({ visible: false, saving: false, staffIds: [], results: {} })
const forPost = computed(() => ['ONBOARD', 'TRANSFER'].includes(ts.kind))
function openSession(item) {
  Object.assign(ts, {
    visible: true, saving: false, planItemId: item?.id || null, planTopic: item?.topic || '', kind: item?.kind || 'ONBOARD', category: item?.category || 'SKILL', method: 'LECTURE',
    targetPost: '', topic: item?.topic || '', content: '', trainedOn: today(), hours: item ? Number(item.hours) : 2, trainer: '', assessMethod: '', staffIds: [], results: {}
  })
}
function setResult(id, key, value) {
  ts.results[id] = { passed: null, score: '', ...ts.results[id], [key]: value }
}
async function saveSession() {
  if (!ts.topic.trim() || !ts.content.trim() || !ts.trainer.trim()) return ElMessage.warning('请填写培训主题、内容和讲师')
  if (forPost.value && !ts.targetPost.trim()) return ElMessage.warning('请填写培训岗位')
  if (!ts.trainedOn || !ts.hours) return ElMessage.warning('请填写培训日期和学时')
  if (!ts.staffIds.length) return ElMessage.warning('请选择参加人员')
  const attendees = ts.staffIds.map((staffId) => ({ staffId, passed: ts.results[staffId]?.passed ?? null, score: ts.results[staffId]?.score || null }))
  if (forPost.value && attendees.some((a) => a.passed === null)) return ElMessage.warning('入职和调岗培训每个人都要有考核结果')
  if (attendees.some((a) => a.passed !== null) && !ts.assessMethod.trim()) return ElMessage.warning('请填写考核方式')
  if (ts.saving) return
  ts.saving = true
  try {
    const t = await http.post('/staff/training/sessions', {
      planItemId: ts.planItemId, kind: ts.kind, category: ts.category, topic: ts.topic, content: ts.content, method: ts.method, trainedOn: ts.trainedOn, hours: ts.hours,
      trainer: ts.trainer, assessMethod: ts.assessMethod || null, targetPost: forPost.value ? ts.targetPost : null, attendees
    })
    ElMessage.success(`培训记录 ${t.sessionNo} 已保存，可在详情里上传签到表`)
    ts.visible = false
    tab.value = 'sessions'
    await load()
  } finally {
    ts.saving = false
  }
}
const sd = reactive({ visible: false, row: null })
async function voidSession() {
  const reason = await askReason(`作废培训记录 ${sd.row.sessionNo}，录错的作废后重新登记。`, '作废记录', '作废原因', 'warning')
  if (!reason) return
  await http.post(`/staff/training/sessions/${sd.row.id}/void`, { reason })
  ElMessage.success('已作废')
  sd.visible = false
  await load()
}
</script>

<style scoped>
.bar { padding: 12px 14px; }
.search { width: 220px; }
.pick { width: 230px; }
.stack { display: grid; gap: 12px; grid-template-columns: minmax(0, 1fr); }
.grow { flex: 1 1 auto; }
.sub { margin-top: 16px; justify-content: space-between; }
h4 { margin: 16px 0 8px; }
.sub h4 { margin: 0; }
.form-row { display: flex; flex-wrap: wrap; gap: 0 12px; }
.form-row > * { flex: 1 1 180px; }
.attendee { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; padding: 4px 0; }
.score { width: 130px; }
.warn { color: var(--el-color-danger); }
.pre { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
