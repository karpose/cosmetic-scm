<template>
  <div v-if="rec" class="br">
    <div class="br-h">
      <h4 class="sec">批生产记录</h4>
      <el-button v-if="rec.hasRecord" size="small" :icon="Printer" @click="printIt">打印批记录</el-button>
    </div>
    <p v-if="!rec.hasRecord" class="muted small">
      {{ rec.moStatus === 'PLANNED' ? '发料后按签批过的工艺路线生成批生产记录。' : '这张单没有批生产记录：发料时成品还没有工艺路线。上市放行时要写明纸质批记录放在哪里、谁审核过。' }}
    </p>
    <template v-else>
      <el-alert v-if="rec.missing.length && rec.moStatus === 'ISSUED'" type="warning" :closable="false" show-icon title="完工入库前还需要完成" style="margin-bottom:10px">
        <div v-for="m in rec.missing" :key="m" class="small">{{ m }}</div>
      </el-alert>

      <el-alert v-if="rec.materialProblems.length && open" type="error" :closable="false" show-icon title="这张单用的物料有问题，继续做之前先问质量部门" style="margin-bottom:10px">
        <div v-for="m in rec.materialProblems" :key="m" class="small">{{ m }}</div>
      </el-alert>

      <el-alert v-if="rec.healthWarnings && rec.healthWarnings.length && open" type="warning" :closable="false" show-icon title="健康证明提示" style="margin-bottom:10px">
        <div v-for="w in rec.healthWarnings" :key="w" class="small">{{ w }}</div>
      </el-alert>

      <p v-if="rec.routingVersionNo" class="muted small" style="margin:0 0 8px">按第 {{ rec.routingVersionNo }} 版工艺路线生成</p>

      <!-- 开工前清场 -->
      <div class="clr" :class="{ done: before }">
        <el-icon><component :is="before ? CircleCheckFilled : Clock" /></el-icon>
        <div class="grow">
          <b>开工前清场</b>
          <div v-if="before" class="muted small">
            {{ before.area }} · {{ before.signedBy }} · {{ fmtTime(before.signedAt) }}
            <template v-if="before.prevProduct"> · 上批 {{ before.prevProduct }}</template>
            <template v-if="before.note"> · 备注：{{ before.note }}</template>
          </div>
        </div>
        <el-button v-if="!before && running && canClear" size="small" type="primary" @click="openClearance('BEFORE')">确认清场</el-button>
        <el-button v-if="before && running && canVoid && !anyStepDone" size="small" text @click="openVoid('BEFORE')">作废清场</el-button>
      </div>

      <!-- 称量复核 -->
      <div v-if="running || (rec.weighings && rec.weighings.length)" class="subsec">
        <div class="subsec-h">
          <b>称量投料复核</b>
          <el-button v-if="running && canOperate && issuedBatches.length" size="small" @click="openWeigh">登记称量</el-button>
        </div>
        <div v-if="rec.weighings && rec.weighings.length" class="wlist">
          <div v-for="w in rec.weighings" :key="w.id" class="wrow">
            <div class="grow">
              <span><b>{{ w.itemName }}</b> <span class="mono small muted">{{ w.batchNo }}</span></span>
              <span class="small"> · 理论 <span class="mono">{{ fmtQty(w.theoreticalQty) }}</span> / 实称 <b class="mono">{{ fmtQty(w.actualQty) }}</b> {{ w.unit }}</span>
              <div class="muted small">
                称量 {{ w.weighedByName || w.weighedBy }} · {{ fmtTime(w.weighedAt) }}
                <template v-if="w.verifiedBy"> ｜ 复核 {{ w.verifiedByName || w.verifiedBy }} · {{ fmtTime(w.verifiedAt) }}</template>
                <el-tag v-else size="small" type="warning" disable-transitions style="margin-left:6px">待复核</el-tag>
                <template v-if="w.note"> · {{ w.note }}</template>
              </div>
            </div>
            <el-button v-if="!w.verifiedBy && running && canClear" size="small" @click="openVerifyWeigh(w)">复核</el-button>
          </div>
        </div>
        <div v-else class="muted small">尚无称量复核记录</div>
      </div>

      <!-- 工序列表 -->
      <div v-for="s in rec.steps" :key="s.stepNo" class="stp" :class="s.status">
        <div class="sno mono">{{ s.stepNo }}</div>
        <div class="grow">
          <div><b>{{ s.name }}</b> <el-tag v-if="s.critical" type="warning" size="small" disable-transitions>关键</el-tag> <StatusTag :status="STEP_TAG[s.status]" :label="s.statusLabel" /></div>
          <div v-if="s.instruction" class="muted small">{{ s.instruction }}</div>
          <!-- 多参数/定性 IPC -->
          <template v-if="s.ipcs && s.ipcs.length">
            <div v-for="item in s.ipcs" :key="item.id || item.seqNo" class="small">
              过程检验：{{ item.name }}
              <template v-if="item.valueType === 'QUALITATIVE'">
                <span v-if="item.expectedText" class="muted">（标准：{{ item.expectedText }}）</span>
                <template v-if="item.textValue || item.ipcPass != null">
                  <b :class="{ bad: item.ipcPass === false }"> {{ item.textValue || (item.ipcPass ? '合格' : '不合格') }}</b>
                  <el-tag v-if="item.ipcPass === false" type="danger" size="small" disable-transitions> 不合格</el-tag>
                  <el-tag v-else-if="item.ipcPass === true" type="success" size="small" disable-transitions> 合格</el-tag>
                </template>
              </template>
              <template v-else>
                （{{ limits(item) }}）
                <template v-if="item.ipcValue != null">
                  <b class="mono" :class="{ bad: item.ipcPass === false }">实测 {{ fmtQty(item.ipcValue) }} {{ item.ipcUnit || '' }}</b>
                  <el-tag v-if="item.ipcPass === false" type="danger" size="small" disable-transitions> 超限</el-tag>
                </template>
              </template>
              <span v-if="item.deviationNo" class="bad"> · 偏差 <router-link class="mono" to="/qms">{{ item.deviationNo }}</router-link></span>
            </div>
          </template>
          <div v-else-if="s.ipcName" class="small">过程检验：{{ s.ipcName }}（{{ limits(s) }}）
            <template v-if="s.ipcValue != null"><b class="mono" :class="{ bad: s.ipcPass === false }">实测 {{ fmtQty(s.ipcValue) }} {{ s.ipcUnit || '' }}</b><el-tag v-if="s.ipcPass === false" type="danger" size="small" disable-transitions> 超限</el-tag></template>
          </div>
          <div v-if="s.deviationNo && !(s.ipcs && s.ipcs.some((x) => x.deviationNo === s.deviationNo))" class="small bad">已生成偏差 <router-link class="mono" to="/qms">{{ s.deviationNo }}</router-link>，关闭前这批不能上市放行</div>
          <div v-if="(s.equipmentNames && s.equipmentNames.length) || s.equipmentName" class="small">
            设备：<span class="mono">{{ (s.equipmentNames && s.equipmentNames.length) ? s.equipmentNames.join('、') : s.equipmentName }}</span>
          </div>
          <div v-if="s.note" class="small">备注：{{ s.note }}</div>
          <div v-if="s.startedAt || s.operator" class="muted small">
            <template v-if="s.startedAt">开始 {{ fmtTime(s.startedAt) }}</template>
            <template v-if="s.operator">{{ s.startedAt ? ' · ' : '' }}{{ s.operatorName || s.operator }} 完成 {{ fmtTime(s.doneAt) }}</template>
            <template v-if="s.reviewer"> ｜ 复核 {{ s.reviewer }} · {{ fmtTime(s.reviewedAt) }}</template>
          </div>
        </div>
        <div class="ops">
          <template v-if="running">
            <el-button v-if="s.status === 'PENDING' && canOperate && s.stepNo === nextStep && !s.startedAt" size="small" :disabled="!before" @click="doStartStep(s)">开始</el-button>
            <el-button v-if="s.status === 'PENDING' && canOperate && s.stepNo === nextStep" size="small" type="primary" :disabled="!before" @click="openStep(s)">执行</el-button>
            <el-button v-if="s.status === 'DONE' && s.critical && canClear" size="small" @click="openReview(s)">复核</el-button>
            <el-button v-if="s.status !== 'PENDING' && canClear" size="small" text @click="openCorrection(s)">划改</el-button>
          </template>
          <el-button v-if="s.id" size="small" text @click="openStepAtt(s)">附件{{ s.attachmentCount ? `(${s.attachmentCount})` : '' }}</el-button>
        </div>
      </div>

      <!-- 划改留痕 -->
      <div v-if="rec.corrections && rec.corrections.length" class="subsec">
        <div class="subsec-h"><b>记录划改留痕</b></div>
        <div class="wlist">
          <div v-for="c in rec.corrections" :key="c.id" class="wrow">
            <div class="grow small">
              <el-tag size="small" :type="c.status === 'APPROVED' ? 'success' : c.status === 'REJECTED' ? 'danger' : 'warning'" disable-transitions>{{ c.statusLabel }}</el-tag>
              <b> 第 {{ c.stepNo }} 道 · {{ c.fieldLabel }}</b>：
              <span class="muted">{{ c.oldValue || '空' }}</span> → <b>{{ c.newValue }}</b>
              <div class="muted">原因：{{ c.reason }} · 申请 {{ c.requestedByName || c.requestedBy }} {{ fmtTime(c.requestedAt) }}<template v-if="c.decidedBy"> ｜ 审批 {{ c.decidedByName || c.decidedBy }} {{ fmtTime(c.decidedAt) }}<template v-if="c.decideNote">（{{ c.decideNote }}）</template></template></div>
            </div>
            <el-button v-if="c.status === 'PENDING' && canVoid" size="small" type="primary" @click="openDecideCorr(c)">审批</el-button>
          </div>
        </div>
      </div>

      <!-- 生产期间环境快照 -->
      <div v-if="rec.envSnapshot" class="subsec">
        <div class="subsec-h">
          <b>生产期间环境监测快照（{{ rec.envSnapshot.storageAreaName }}）</b>
          <span class="muted small mono">{{ rec.envSnapshot.fromDate }} ~ {{ rec.envSnapshot.toDate }}</span>
        </div>
        <div class="small">
          共 <b class="mono">{{ rec.envSnapshot.recordCount }}</b> 条记录
          <template v-if="rec.envSnapshot.recordCount > 0">
            · 温度 <span class="mono">{{ fmtQty(rec.envSnapshot.minTemp) }}–{{ fmtQty(rec.envSnapshot.maxTemp) }} °C</span>
            · 湿度 <span class="mono">{{ fmtQty(rec.envSnapshot.minRh) }}–{{ fmtQty(rec.envSnapshot.maxRh) }} %RH</span>
            · 超限 <b class="mono" :class="{ bad: rec.envSnapshot.excursionCount > 0 }">{{ rec.envSnapshot.excursionCount }}</b> 次
          </template>
          <span v-else class="muted">（生产期间暂无温湿度记录）</span>
        </div>
      </div>

      <!-- 完工后清场 -->
      <div class="clr" :class="{ done: after }">
        <el-icon><component :is="after ? CircleCheckFilled : Clock" /></el-icon>
        <div class="grow">
          <b>完工后清场</b>
          <div v-if="after" class="muted small">{{ after.area }} · {{ after.signedBy }} · {{ fmtTime(after.signedAt) }}<template v-if="after.note"> · 备注：{{ after.note }}</template></div>
        </div>
        <el-button v-if="!after && before && canClear && (running || scrapped)" size="small" :disabled="running && !allStepsDone" @click="openClearance('AFTER')">确认清场</el-button>
        <el-button v-if="after && running && canVoid" size="small" text @click="openVoid('AFTER')">作废清场</el-button>
      </div>
      <p v-if="scrapped && before && !after" class="small bad" style="margin:0">这张单已整批报废，完工后清场没做之前，{{ before.area }}不能给别的单子用。</p>
      <div v-for="c in rec.voided" :key="c.id" class="muted small">已作废的{{ c.phaseLabel }}：{{ c.area }}，{{ c.signedBy }} · {{ fmtTime(c.signedAt) }}；{{ c.voidedByName || c.voidedBy }} 于 {{ fmtTime(c.voidedAt) }} 作废，{{ c.voidReason }}</div>
    </template>

    <!-- 执行工序 -->
    <el-dialog v-model="st.visible" :title="`第 ${st.step?.stepNo} 道：${st.step?.name}`" width="520px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p v-if="st.step?.instruction" class="muted small" style="margin-top:0">{{ st.step.instruction }}</p>
        <template v-if="st.ipcValues.length">
          <div v-for="(item, idx) in st.ipcValues" :key="item.ipcItemId || idx" class="ipc-box">
            <el-form-item v-if="item.valueType === 'QUALITATIVE'" :label="`${item.name}${item.expectedText ? `（标准：${item.expectedText}）` : ''}`">
              <div class="ipc-qual">
                <el-input v-model="item.textValue" placeholder="填写实际观察现象" maxlength="200" style="flex:1" />
                <el-radio-group v-model="item.ipcPass" size="small">
                  <el-radio-button :value="true">合格</el-radio-button>
                  <el-radio-button :value="false">不合格</el-radio-button>
                </el-radio-group>
              </div>
            </el-form-item>
            <el-form-item v-else :label="`${item.name} 实测值（${limits(item)}）`">
              <el-input-number v-model="item.ipcValue" :controls="false" style="width:100%" />
            </el-form-item>
          </div>
        </template>
        <el-form-item v-else-if="st.step?.ipcName" :label="`${st.step.ipcName} 实测值（${limits(st.step)}）`">
          <el-input-number id="st-value" v-model="st.ipcValue" :controls="false" style="width:100%" />
        </el-form-item>
        <el-alert v-if="outOfSpec" type="error" :closable="false" show-icon title="存在超限或不合格项：会自动生成重大偏差，关闭前这批不能上市放行。请在备注里写明现场情况。" style="margin-bottom:12px" />
        <el-form-item v-if="st.step?.requiresEquipment" label="使用的设备（支持多选，校准过期或停用的不能选）">
          <el-select id="st-equipment" v-model="st.equipmentIds" multiple filterable placeholder="选择设备" style="width:100%">
            <el-option v-for="e in equipment" :key="e.id" :value="e.id" :label="`${e.code} ${e.name}${e.usable ? '' : '（不可用）'}`" :disabled="!e.usable" />
          </el-select>
        </el-form-item>
        <el-form-item :label="outOfSpec ? '备注（必填）' : '备注（选填）'"><el-input id="st-note" v-model="st.note" type="textarea" :rows="2" maxlength="500" /></el-form-item>
        <p class="muted small" style="margin:0">记录提交后不可直接编辑；如确有笔误需走“划改”双人签批流程。</p>
      </el-form>
      <template #footer>
        <el-button @click="st.visible = false">取消</el-button>
        <el-button type="primary" :loading="st.saving" @click="saveStep">提交工序记录</el-button>
      </template>
    </el-dialog>

    <!-- 清场 -->
    <el-dialog v-model="cl.visible" :title="cl.phase === 'BEFORE' ? '开工前清场确认' : '完工后清场确认'" width="480px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item v-if="cl.phase === 'BEFORE'" label="生产区域">
          <el-select id="cl-area" v-model="cl.areaId" placeholder="选择生产区域" style="width:100%">
            <el-option v-for="a in areas" :key="a.id" :value="a.id" :label="`${a.name}${a.usedBy ? `（在做 ${a.usedBy}）` : ''}`" :disabled="!!a.usedBy" />
          </el-select>
          <div v-if="!areas.length" class="muted small">还没有生产区域，先到<router-link to="/formulas?tab=routing">工艺路线页</router-link>登记</div>
        </el-form-item>
        <p v-else class="small" style="margin-top:0">生产区域：<b>{{ before?.area }}</b></p>
        <el-form-item v-if="cl.phase === 'BEFORE'" label="上批产品（不填的按这个区域上一张单自动带出）"><el-input id="cl-prev" v-model="cl.prevProduct" maxlength="100" /></el-form-item>
        <el-form-item label="确认事项">
          <div class="checks">
            <el-checkbox v-model="cl.materialsCleared">{{ cl.phase === 'BEFORE' ? '上批' : '本批' }}物料、中间产品已清离现场</el-checkbox>
            <el-checkbox v-model="cl.equipmentCleaned">设备和工器具已清洁</el-checkbox>
            <el-checkbox v-model="cl.documentsCleared">{{ cl.phase === 'BEFORE' ? '上批' : '本批' }}文件和标识已清离现场</el-checkbox>
          </div>
        </el-form-item>
        <el-form-item label="清场备注（选填）"><el-input id="cl-note" v-model="cl.note" maxlength="300" placeholder="如：更换滤芯、清洁管路" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="cl-pwd" v-model="cl.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cl.visible = false">取消</el-button>
        <el-button type="primary" :loading="cl.saving" @click="saveClearance">签批确认清场</el-button>
      </template>
    </el-dialog>

    <!-- 作废清场（开工前 / 完工后） -->
    <el-dialog v-model="vd.visible" :title="vd.phase === 'BEFORE' ? '作废开工前清场' : '作废完工后清场'" width="440px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p class="muted small" style="margin-top:0">
          {{ vd.phase === 'BEFORE' ? '尚未执行任何工序时可作废开工前清场，作废后释放生产区域并可取消工单或重新选区清场。原记录会留痕。' : '清场以后还要补料、退料的才作废。处理完要重新清场，原来的记录会留着。' }}
        </p>
        <el-form-item label="作废原因"><el-input id="vd-reason" v-model="vd.reason" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="vd-pwd" v-model="vd.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="vd.visible = false">取消</el-button>
        <el-button type="primary" :loading="vd.saving" @click="saveVoid">作废清场</el-button>
      </template>
    </el-dialog>

    <!-- 复核关键工序 -->
    <el-dialog v-model="rv.visible" :title="`复核第 ${rv.step?.stepNo} 道：${rv.step?.name}`" width="420px" append-to-body>
      <el-form label-position="top" @submit.prevent="saveReview">
        <p class="muted small" style="margin-top:0">操作人 {{ rv.step?.operatorName || rv.step?.operator }}。复核要由操作人以外的人进行。</p>
        <el-form-item label="签批密码"><el-input id="rv-pwd" v-model="rv.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rv.visible = false">取消</el-button>
        <el-button type="primary" :loading="rv.saving" @click="saveReview">签批复核</el-button>
      </template>
    </el-dialog>

    <!-- 申请划改 -->
    <el-dialog v-model="cr.visible" :title="`申请划改第 ${cr.step?.stepNo} 道：${cr.step?.name}`" width="480px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="划改字段">
          <el-select v-model="cr.fieldName" style="width:100%" @change="onCorrFieldChange">
            <el-option v-if="cr.step?.ipcs?.length" value="IPC_ITEM" label="过程检验项（多参数/定性）" />
            <el-option v-else-if="cr.step?.ipcName" value="IPC_VALUE" label="过程检验实测值" />
            <el-option value="NOTE" label="工序备注" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="cr.fieldName === 'IPC_ITEM'" label="选择检验项">
          <el-select v-model="cr.ipcItemId" style="width:100%">
            <el-option v-for="x in cr.step?.ipcs || []" :key="x.id" :value="x.id" :label="x.name" />
          </el-select>
        </el-form-item>
        <template v-if="cr.fieldName === 'IPC_VALUE' || (cr.fieldName === 'IPC_ITEM' && selectedCorrIpc?.valueType !== 'QUALITATIVE')">
          <el-form-item label="更正后的实测数值"><el-input-number v-model="cr.newIpcValue" :controls="false" style="width:100%" /></el-form-item>
        </template>
        <template v-else-if="cr.fieldName === 'IPC_ITEM' && selectedCorrIpc?.valueType === 'QUALITATIVE'">
          <el-form-item label="更正后的定性现象"><el-input v-model="cr.newValue" maxlength="200" /></el-form-item>
          <el-form-item label="更正后结论">
            <el-radio-group v-model="cr.newIpcPass"><el-radio :value="true">合格</el-radio><el-radio :value="false">不合格</el-radio></el-radio-group>
          </el-form-item>
        </template>
        <el-form-item v-else label="更正后的备注"><el-input v-model="cr.newValue" type="textarea" :rows="2" maxlength="500" /></el-form-item>
        <el-form-item label="划改原因（必填）"><el-input v-model="cr.reason" type="textarea" :rows="2" maxlength="300" placeholder="说明笔误或重测原因" /></el-form-item>
        <p class="muted small" style="margin:0">提交后须由另一位质量人员（QA/QSO）电子签批生效；待审批期间不能完工入库。</p>
      </el-form>
      <template #footer>
        <el-button @click="cr.visible = false">取消</el-button>
        <el-button type="primary" :loading="cr.saving" @click="saveCorrection">提交划改申请</el-button>
      </template>
    </el-dialog>

    <!-- 审批划改 -->
    <el-dialog v-model="cd.visible" :title="`审批划改：第 ${cd.row?.stepNo} 道`" width="460px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <p class="small" style="margin-top:0"><b>{{ cd.row?.fieldLabel }}</b>：{{ cd.row?.oldValue || '空' }} → <b>{{ cd.row?.newValue }}</b><br><span class="muted">原因：{{ cd.row?.reason }}（{{ cd.row?.requestedByName || cd.row?.requestedBy }}）</span></p>
        <el-form-item label="结论">
          <el-radio-group v-model="cd.approve"><el-radio :value="true">批准更正</el-radio><el-radio :value="false">驳回</el-radio></el-radio-group>
        </el-form-item>
        <el-form-item label="审批意见（驳回时必填）"><el-input v-model="cd.note" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input v-model="cd.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cd.visible = false">取消</el-button>
        <el-button type="primary" :loading="cd.saving" @click="saveDecideCorr">确认签批</el-button>
      </template>
    </el-dialog>

    <!-- 登记称量 -->
    <el-dialog v-model="wg.visible" title="登记车间称量" width="460px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="已发物料批次">
          <el-select v-model="wg.batchId" filterable style="width:100%" @change="onWeighBatchChange">
            <el-option v-for="b in issuedBatches" :key="b.batchId" :value="b.batchId" :label="`${b.itemName} · ${b.batchNo}（净发 ${fmtQty(b.qty)} ${b.unit}）`" />
          </el-select>
        </el-form-item>
        <div class="grid2">
          <el-form-item label="理论称量"><el-input-number v-model="wg.theoreticalQty" :min="0.0001" :precision="4" :controls="false" style="width:100%" /></el-form-item>
          <el-form-item label="实际称量"><el-input-number v-model="wg.actualQty" :min="0.0001" :precision="4" :controls="false" style="width:100%" /></el-form-item>
        </div>
        <el-form-item label="备注（选填）"><el-input v-model="wg.note" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="wg.visible = false">取消</el-button>
        <el-button type="primary" :loading="wg.saving" @click="saveWeigh">保存称量记录</el-button>
      </template>
    </el-dialog>

    <!-- 复核称量 -->
    <el-dialog v-model="wv.visible" :title="`复核称量：${wv.row?.itemName || ''}`" width="420px" append-to-body>
      <el-form label-position="top" @submit.prevent="saveVerifyWeigh">
        <p class="small" style="margin-top:0">批号 <span class="mono">{{ wv.row?.batchNo }}</span> · 实称 <b class="mono">{{ fmtQty(wv.row?.actualQty) }} {{ wv.row?.unit }}</b>（称量人 {{ wv.row?.weighedByName || wv.row?.weighedBy }}）。复核须由称量人以外的同事完成。</p>
        <el-form-item label="签批密码"><el-input v-model="wv.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="wv.visible = false">取消</el-button>
        <el-button type="primary" :loading="wv.saving" @click="saveVerifyWeigh">签批复核</el-button>
      </template>
    </el-dialog>

    <!-- 工序附件 -->
    <el-dialog v-model="att.visible" :title="`第 ${att.step?.stepNo} 道工序附件：${att.step?.name || ''}`" width="560px" append-to-body @close="load">
      <AttachmentList v-if="att.step?.id" owner-type="BATCH_RECORD_STEP" :owner-id="att.step.id" :can-upload="auth.canAttach()" title="现场照片、打印条、过程记录单" />
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CircleCheckFilled, Clock, Printer } from '@element-plus/icons-vue'
import http from '../api'
import AttachmentList from './AttachmentList.vue'
import StatusTag from './StatusTag.vue'
import { useAuth } from '../stores/auth'
import { fmtQty, fmtTime } from '../utils/format'
import { latestOnly } from '../utils/latest'

const props = defineProps({
  moId: { type: Number, required: true },
  requirements: { type: Array, default: () => [] }
})
const emit = defineEmits(['changed'])
const STEP_TAG = { PENDING: 'CLOSED', DONE: 'PARTIAL', REVIEWED: 'RELEASED' }

const auth = useAuth()
const router = useRouter()
const rec = ref(null)
const canOperate = computed(() => auth.hasAny('PRODUCTION'))
const canClear = computed(() => auth.hasAny('PRODUCTION', 'QA', 'QSO'))
const canVoid = computed(() => auth.hasAny('QA', 'QSO'))
const running = computed(() => rec.value?.moStatus === 'ISSUED')
const scrapped = computed(() => rec.value?.moStatus === 'SCRAPPED')
const open = computed(() => running.value || rec.value?.moStatus === 'PLANNED')
const before = computed(() => rec.value?.clearances.find((c) => c.phase === 'BEFORE'))
const after = computed(() => rec.value?.clearances.find((c) => c.phase === 'AFTER'))
const anyStepDone = computed(() => rec.value?.steps.some((s) => s.status !== 'PENDING'))
const nextStep = computed(() => rec.value?.steps.find((s) => s.status === 'PENDING')?.stepNo)
const allStepsDone = computed(() => rec.value?.steps.every((s) => s.status === 'REVIEWED' || (s.status === 'DONE' && !s.critical)))

const issuedBatches = computed(() => {
  const list = []
  for (const r of props.requirements || []) {
    if (r.supplyMode !== 'BRAND') continue
    for (const p of r.picks || []) {
      if (Number(p.qty) > 0) {
        list.push({ batchId: p.batchId, batchNo: p.batchNo, itemName: r.itemName, unit: r.unit, qty: Number(p.qty) })
      }
    }
  }
  return list
})

const recordReq = latestOnly()

async function load() {
  const current = recordReq()
  const res = await http.get(`/mes/records/${props.moId}`)
  if (current()) rec.value = res
}
const applied = (r) => {
  rec.value = r
  emit('changed')
}
function limits(s) {
  const u = s.ipcUnit ? ` ${s.ipcUnit}` : ''
  if (s.ipcMin != null && s.ipcMax != null) return `${fmtQty(s.ipcMin)}–${fmtQty(s.ipcMax)}${u}`
  return s.ipcMin != null ? `不低于 ${fmtQty(s.ipcMin)}${u}` : `不高于 ${fmtQty(s.ipcMax)}${u}`
}
const printIt = () => router.push({ path: '/batch-record', query: { mo: props.moId } })

async function doStartStep(step) {
  const r = await http.post(`/mes/records/${props.moId}/steps/${step.stepNo}/start`)
  applied(r)
  ElMessage.success(`第 ${step.stepNo} 道工序已记录开始时间`)
}

const st = reactive({ visible: false, saving: false, step: null, ipcValue: undefined, ipcValues: [], note: '', equipmentIds: [] })
const equipment = ref([])
async function openStep(step) {
  const ipcValues = (step.ipcs || []).map((x) => ({
    ipcItemId: x.id,
    seqNo: x.seqNo,
    name: x.name,
    valueType: x.valueType || 'NUMERIC',
    ipcMin: x.ipcMin,
    ipcMax: x.ipcMax,
    ipcUnit: x.ipcUnit,
    expectedText: x.expectedText,
    ipcValue: undefined,
    textValue: '',
    ipcPass: x.valueType === 'QUALITATIVE' ? true : null
  }))
  Object.assign(st, { visible: true, step, ipcValue: undefined, ipcValues, note: '', equipmentIds: [] })
  if (step.requiresEquipment) equipment.value = await http.get('/equipment')
}
const outOfSpec = computed(() => {
  if (st.ipcValues.length) {
    return st.ipcValues.some((x) => {
      if (x.valueType === 'QUALITATIVE') return x.ipcPass === false
      if (x.ipcValue == null) return false
      const v = Number(x.ipcValue)
      return (x.ipcMin != null && v < Number(x.ipcMin)) || (x.ipcMax != null && v > Number(x.ipcMax))
    })
  }
  const s = st.step
  if (!s?.ipcName || st.ipcValue == null) return false
  const v = Number(st.ipcValue)
  return (s.ipcMin != null && v < Number(s.ipcMin)) || (s.ipcMax != null && v > Number(s.ipcMax))
})
async function saveStep() {
  st.saving = true
  try {
    const payload = {
      ipcValue: st.ipcValues.length ? null : (st.ipcValue ?? null),
      ipcValues: st.ipcValues.length ? st.ipcValues.map((x) => ({
        ipcItemId: x.ipcItemId,
        seqNo: x.seqNo,
        ipcValue: x.valueType === 'QUALITATIVE' ? null : (x.ipcValue ?? null),
        textValue: x.valueType === 'QUALITATIVE' ? x.textValue : null,
        ipcPass: x.valueType === 'QUALITATIVE' ? x.ipcPass : null
      })) : null,
      note: st.note,
      equipmentIds: st.equipmentIds.length ? st.equipmentIds : null
    }
    const r = await http.post(`/mes/records/${props.moId}/steps/${st.step.stepNo}`, payload)
    applied(r)
    ElMessage.success(outOfSpec.value ? '已记录并生成偏差' : '工序已记录')
    st.visible = false
  } finally {
    st.saving = false
  }
}

const cl = reactive({ visible: false, saving: false, phase: 'BEFORE', areaId: null, prevProduct: '', materialsCleared: false, equipmentCleaned: false, documentsCleared: false, note: '', password: '' })
const areas = ref([])
async function openClearance(phase) {
  if (phase === 'BEFORE') areas.value = (await http.get('/mes/areas')).filter((a) => a.active)
  const free = areas.value.filter((a) => !a.usedBy)
  Object.assign(cl, { visible: true, phase, areaId: phase === 'AFTER' ? before.value.areaId : free.length === 1 ? free[0].id : null, prevProduct: '', materialsCleared: false, equipmentCleaned: false, documentsCleared: false, note: '', password: '' })
}
async function saveClearance() {
  if (!cl.areaId && cl.phase === 'BEFORE') return ElMessage.warning('请选择生产区域')
  cl.saving = true
  try {
    const { visible, saving, ...body } = cl
    applied(await http.post(`/mes/records/${props.moId}/clearance`, body))
    ElMessage.success('清场已确认')
    cl.visible = false
  } finally {
    cl.saving = false
  }
}

const vd = reactive({ visible: false, saving: false, phase: 'AFTER', reason: '', password: '' })
const openVoid = (phase = 'AFTER') => Object.assign(vd, { visible: true, saving: false, phase, reason: '', password: '' })
async function saveVoid() {
  if (!vd.reason.trim() || !vd.password) return ElMessage.warning('请填写作废原因和签批密码')
  vd.saving = true
  try {
    const url = vd.phase === 'BEFORE' ? `/mes/records/${props.moId}/before-clearance/void` : `/mes/records/${props.moId}/final-clearance/void`
    applied(await http.post(url, { reason: vd.reason, password: vd.password }))
    ElMessage.success('清场已作废')
    vd.visible = false
  } finally {
    vd.saving = false
  }
}

const rv = reactive({ visible: false, saving: false, step: null, password: '' })
const openReview = (step) => Object.assign(rv, { visible: true, step, password: '' })
async function saveReview() {
  rv.saving = true
  try {
    applied(await http.post(`/mes/records/${props.moId}/steps/${rv.step.stepNo}/review`, { password: rv.password }))
    ElMessage.success('已复核')
    rv.visible = false
  } finally {
    rv.saving = false
  }
}

// 划改
const cr = reactive({ visible: false, saving: false, step: null, fieldName: 'NOTE', ipcItemId: null, newIpcValue: undefined, newIpcPass: true, newValue: '', reason: '' })
const selectedCorrIpc = computed(() => cr.step?.ipcs?.find((x) => x.id === cr.ipcItemId))
function openCorrection(step) {
  const defaultField = step.ipcs?.length ? 'IPC_ITEM' : step.ipcName ? 'IPC_VALUE' : 'NOTE'
  Object.assign(cr, {
    visible: true, saving: false, step, fieldName: defaultField,
    ipcItemId: step.ipcs?.[0]?.id ?? null, newIpcValue: undefined, newIpcPass: true, newValue: '', reason: ''
  })
}
function onCorrFieldChange() {
  cr.newIpcValue = undefined
  cr.newValue = ''
  cr.newIpcPass = true
}
async function saveCorrection() {
  if (!cr.reason.trim()) return ElMessage.warning('请填写划改原因')
  cr.saving = true
  try {
    const isQual = cr.fieldName === 'IPC_ITEM' && selectedCorrIpc.value?.valueType === 'QUALITATIVE'
    const r = await http.post(`/mes/records/${props.moId}/steps/${cr.step.stepNo}/corrections`, {
      fieldName: cr.fieldName,
      ipcItemId: cr.fieldName === 'IPC_ITEM' ? cr.ipcItemId : null,
      newIpcValue: (cr.fieldName === 'IPC_VALUE' || (cr.fieldName === 'IPC_ITEM' && !isQual)) ? (cr.newIpcValue ?? null) : null,
      newIpcPass: isQual ? cr.newIpcPass : null,
      newValue: (cr.fieldName === 'NOTE' || isQual) ? cr.newValue : null,
      reason: cr.reason
    })
    applied(r)
    ElMessage.success('划改申请已提交，待质量人员审批')
    cr.visible = false
  } finally {
    cr.saving = false
  }
}

const cd = reactive({ visible: false, saving: false, row: null, approve: true, note: '', password: '' })
const openDecideCorr = (row) => Object.assign(cd, { visible: true, saving: false, row, approve: true, note: '', password: '' })
async function saveDecideCorr() {
  if (!cd.approve && !cd.note.trim()) return ElMessage.warning('驳回请填写原因')
  if (!cd.password) return ElMessage.warning('请输入签批密码')
  cd.saving = true
  try {
    applied(await http.post(`/mes/records/${props.moId}/corrections/${cd.row.id}/decision`, { approve: cd.approve, note: cd.note, password: cd.password }))
    ElMessage.success(cd.approve ? '划改已批准生效' : '划改已驳回')
    cd.visible = false
  } finally {
    cd.saving = false
  }
}

// 称量复核
const wg = reactive({ visible: false, saving: false, batchId: null, theoreticalQty: undefined, actualQty: undefined, note: '' })
function openWeigh() {
  const first = issuedBatches.value[0]
  Object.assign(wg, { visible: true, saving: false, batchId: first?.batchId ?? null, theoreticalQty: first?.qty, actualQty: first?.qty, note: '' })
}
function onWeighBatchChange(id) {
  const b = issuedBatches.value.find((x) => x.batchId === id)
  if (b) { wg.theoreticalQty = b.qty; wg.actualQty = b.qty }
}
async function saveWeigh() {
  if (!wg.batchId || !(wg.theoreticalQty > 0) || !(wg.actualQty > 0)) return ElMessage.warning('请选择批次并填写理论/实际称量')
  wg.saving = true
  try {
    applied(await http.post(`/mes/records/${props.moId}/weighings`, { batchId: wg.batchId, theoreticalQty: wg.theoreticalQty, actualQty: wg.actualQty, note: wg.note }))
    ElMessage.success('称量已登记，待另一位同事复核')
    wg.visible = false
  } finally {
    wg.saving = false
  }
}

const wv = reactive({ visible: false, saving: false, row: null, password: '' })
const openVerifyWeigh = (row) => Object.assign(wv, { visible: true, saving: false, row, password: '' })
async function saveVerifyWeigh() {
  if (!wv.password) return ElMessage.warning('请输入签批密码')
  wv.saving = true
  try {
    applied(await http.post(`/mes/records/${props.moId}/weighings/${wv.row.id}/verify`, { password: wv.password }))
    ElMessage.success('称量复核已签批')
    wv.visible = false
  } finally {
    wv.saving = false
  }
}

// 工序附件
const att = reactive({ visible: false, step: null })
const openStepAtt = (step) => Object.assign(att, { visible: true, step })

defineExpose({ load })
watch(() => props.moId, load)
onMounted(load)
</script>

<style scoped>
.sec { margin: 20px 0 10px; font-size: 14px; }
.br-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.clr, .stp { display: flex; gap: 10px; align-items: flex-start; padding: 10px 12px; border-radius: 12px; border: 1px solid var(--lg-stroke); background: var(--lg-fill); margin-bottom: 8px; font-size: 13px; }
.clr .el-icon { font-size: 18px; margin-top: 1px; color: var(--el-text-color-secondary); }
.clr.done .el-icon { color: var(--el-color-success); }
.sno { width: 24px; height: 24px; flex: none; border-radius: 50%; display: grid; place-items: center; background: var(--lg-surface-pop); font-size: 12px; }
.grow { flex: 1; min-width: 0; display: grid; gap: 3px; }
.ops { flex: none; display: flex; gap: 4px; flex-wrap: wrap; justify-content: flex-end; }
.subsec { padding: 10px 12px; border-radius: 12px; border: 1px solid var(--lg-stroke); background: var(--lg-fill); margin-bottom: 8px; display: grid; gap: 6px; font-size: 13px; }
.subsec-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.wlist { display: grid; gap: 6px; }
.wrow { display: flex; gap: 8px; align-items: center; padding-top: 6px; border-top: 1px solid var(--lg-stroke); }
.wrow:first-child { padding-top: 0; border-top: none; }
.ipc-box { margin-bottom: 4px; }
.ipc-qual { display: flex; gap: 8px; width: 100%; align-items: center; }
.grid2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 12px; }
.bad { color: var(--el-color-danger); }
.checks { display: grid; gap: 2px; }
</style>
