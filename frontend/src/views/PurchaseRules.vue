<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>采购规则</h2>
        <p>采购和供应商审核按这里的设置判断。改了马上生效，不用重启；每次修改要写原因、输入签批密码，并留下记录。</p>
      </div>
    </div>

    <LoadError v-if="loader.error.value" :message="loader.error.value" :loading="loader.loading.value" @retry="loader.run" />
    <template v-else-if="data">
      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>“有条件合格”的供应商能不能下单</b>
            <el-button v-if="canConditional" size="small" @click="openConditional">{{ data.conditionalQualifies ? '改为不能下单' : '改为可以下单' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.conditionalQualifies ? '可以下单' : '不能下单' }}</b></p>
        <p class="muted small">{{ data.conditionalQualifies
          ? '审核结论是“有条件合格”的供应商和受托厂也列入合格名录，和“合格”一样可以下单。'
          : '审核结论是“有条件合格”的不改变合格名录：原来在名录内的可以继续下单，新供应商要等审核合格。' }}{{ canConditional ? '' : '由质量安全负责人修改。' }}</p>
        <PurchaseRuleHistory :rows="data.conditionalChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>没列入合格名录的来源怎么处理</b>
            <el-button v-if="canConditional" size="small" @click="openListed">{{ data.requireListedSource ? '改为只提醒' : '改为拦住下单和放行' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.requireListedSource ? '不能下单，不能检验放行' : '只提醒' }}</b></p>
        <p class="muted small">来源指哪家供应商供的哪种物料、由哪家企业生产，在<router-link to="/qms?tab=approved" class="link">质量体系的合格名录</router-link>里登记和签批。移出名录的来源不看这条设置，一律不能下单。{{ canConditional ? '' : '由质量安全负责人修改。' }}</p>
        <PurchaseRuleHistory :rows="data.listedSourceChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>没有来料验收记录的物料能不能放行</b>
            <el-button v-if="canConditional" size="small" @click="openReceiptCheck">{{ data.requireReceiptCheck ? '改为只提醒' : '改为不能放行' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.requireReceiptCheck ? '不能检验放行' : '只提醒' }}</b></p>
        <p class="muted small">采购来的每批物料都要登记来料验收（送货票证、标签、出厂合格证明、外包装）。验收有不符的不看这条设置，放行时一律要写处理说明。{{ canConditional ? '' : '由质量安全负责人修改。' }}</p>
        <PurchaseRuleHistory :rows="data.receiptCheckChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>没有留样的关键原料能不能放行</b>
            <el-button v-if="canConditional" size="small" @click="openSample">{{ data.requireRawSample ? '改为只提醒' : '改为不能放行' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.requireRawSample ? '不能检验放行' : '只提醒' }}</b></p>
        <p class="muted small">哪些是关键原料、每批留多少，在<router-link to="/qms?tab=keyMaterials" class="link">质量体系的关键原料目录</router-link>里登记和签批。{{ canConditional ? '' : '由质量安全负责人修改。' }}</p>
        <PurchaseRuleHistory :rows="data.rawSampleChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>没有采购合同的供应商能不能下单</b>
            <el-button v-if="canConditional" size="small" @click="openContract">{{ data.requireContract ? '改为只提醒' : '改为不能下单' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.requireContract ? '不能下单' : '只提醒' }}</b></p>
        <p class="muted small">要有签批过、在有效期内的采购合同，并写明物料验收标准和双方质量责任，在<router-link to="/supplier-files" class="link">供应商合同和证照</router-link>里登记。{{ canConditional ? '' : '由质量安全负责人修改。' }}</p>
        <PurchaseRuleHistory :rows="data.contractChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>起订量与订货倍数不合时怎么处理</b>
            <el-button v-if="canRaiseFree" size="small" @click="openSupplyTerm">{{ data.enforceSupplyTerm ? '改为只提醒' : '改为不能下单' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.enforceSupplyTerm ? '不能下单' : '只提醒' }}</b></p>
        <p class="muted small">在采购目录登记了供应商物料的起订量（MOQ）或订货倍数后，下单及采购单加量不满足条件时默认记录提醒；开启拦住后将禁止下单与加量变更。{{ canRaiseFree ? '' : '由财务或管理员修改。' }}</p>
        <PurchaseRuleHistory :rows="data.supplyTermChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>允许超收多少</b>
            <el-button v-if="canRaiseFree" size="small" @click="openOver">修改超收比例</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.overReceiptText }}</b></p>
        <p class="muted small">按采购单每一行的订购数量算，分几次收的累加。超收的部分对账时按实收数量结算。超过比例的不能收，要留下的先由采购改采购单数量。{{ canRaiseFree ? '' : '由财务或管理员修改。' }}</p>
        <PurchaseRuleHistory :rows="data.overReceiptChanges" />
      </el-card>

      <el-card v-if="data.raiseFreeMode" shadow="never">
        <template #header>
          <div class="head">
            <b>采购改价的免签额度</b>
            <el-button v-if="canRaiseFree" size="small" @click="openRaiseFree">修改免签额度</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.raiseFreeText }}</b></p>
        <p class="muted small">改后单价高于定标价或协议价时，另一位同事签批后才生效；整张采购单累计多付的金额没超过免签额度的，写明原因后直接生效。按整张单累计算，分几次小额抬价也会累加。委外加工费改高时用同一个额度，按每张委托单算。{{ canRaiseFree ? '' : '由财务或管理员修改。' }}</p>
        <PurchaseRuleHistory :rows="data.raiseFreeChanges" />
      </el-card>

      <el-card v-if="data.approvalText" shadow="never">
        <template #header>
          <div class="head">
            <b>采购单按金额审批</b>
            <el-button v-if="canRaiseFree" size="small" @click="openApproval">修改审批线</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.approvalText }}</b></p>
        <p class="muted small">按整张采购单的含税金额算。达到审批线的，另一位有采购价格权限的同事批准后供应商才能看到、才能收货；加数量、加物料或改价使金额变大的也要审批。没设审批线时，下单价高于协议价超出免签额度的仍要审批。{{ canRaiseFree ? '' : '由财务或管理员修改。' }}</p>
        <PurchaseRuleHistory :rows="data.approvalChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>委托单按数量审批</b>
            <el-button v-if="canOem" size="small" @click="openOem">修改委托单审批线</el-button>
          </div>
        </template>
        <p class="now">现在：<b>{{ data.oemApprovalText }}</b></p>
        <p class="muted small">按委托单的计划数量算，只管委托生产，不管自有工厂。达到审批线的，另一位生产或管理员账号批准后受托厂才能看到、才能发料；下单以后加量达到审批线的也要批准。{{ canOem ? '' : '由管理员修改。' }}</p>
        <PurchaseRuleHistory :rows="data.oemApprovalChanges" />
      </el-card>

      <el-card shadow="never">
        <template #header>
          <div class="head">
            <b>分段委托的成品有效期从哪天算</b>
            <el-button v-if="canConditional" size="small" @click="openShelf">{{ data.fgShelfFrom === 'BULK' ? '改为从灌装日期算' : '改为从配制日期算' }}</el-button>
          </div>
        </template>
        <p class="now">现在：<b>从{{ data.fgShelfFromText }}算</b></p>
        <p class="muted small">只管用料体灌装的成品。从配制日期算的，料体放得越久，成品剩下的有效期越短；从灌装日期算的，不扣料体存放的时间。已经发料的灌装单按发料时的设置，不受修改影响。{{ canConditional ? '' : '由质量安全负责人修改。' }}</p>
        <PurchaseRuleHistory :rows="data.shelfFromChanges" />
      </el-card>
    </template>

    <el-dialog v-model="rc.visible" :title="rc.required ? '改为：没有验收记录的不能放行' : '改为：没有验收记录的只提醒'" width="560px">
      <p v-if="rc.required" class="muted small" style="margin-top:0">签批后，已收货、还在待检的批次也要先补登验收记录才能放行，在“采购入库 → 来料验收”里补登。判不合格不受限制。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="rc-rule-reason" v-model="rc.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="rc-rule-password" v-model="rc.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rc.visible = false">取消</el-button>
        <el-button type="primary" :loading="rc.saving" @click="submitReceiptCheck">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ks.visible" :title="ks.required ? '改为：没有留样的关键原料不能放行' : '改为：没有留样的关键原料只提醒'" width="560px">
      <p v-if="ks.required" class="muted small" style="margin-top:0">签批后，已收货、还在待检的关键原料也要先登记留样才能放行。判不合格不受限制。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="ks-reason" v-model="ks.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="ks-password" v-model="ks.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ks.visible = false">取消</el-button>
        <el-button type="primary" :loading="ks.saving" @click="submitSample">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="sf.visible" :title="sf.from === 'BULK' ? '改为：成品有效期从料体配制日期算' : '改为：成品有效期从灌装日期算'" width="560px">
      <el-alert v-if="sf.from === 'FILLING'" type="warning" :closable="false" show-icon style="margin-bottom:12px"
                title="请先确认稳定性数据" description="保质期的试验样品要包括料体放到使用期限最后一天再灌装的，才能不扣料体存放的时间。" />
      <p class="muted small" style="margin-top:0">签批后发料的灌装单按新设置算；已经发料的、已经入库的不变。</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="sf-reason" v-model="sf.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="sf-password" v-model="sf.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sf.visible = false">取消</el-button>
        <el-button type="primary" :loading="sf.saving" @click="submitShelf">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ct.visible" :title="ct.required ? '改为：没有采购合同的不能下单' : '改为：没有采购合同的只提醒'" width="560px">
      <template v-if="ct.required">
        <el-alert v-if="ct.error" type="error" :closable="false" show-icon :title="ct.error" style="margin-bottom:12px" />
        <el-alert v-else-if="ct.gaps?.length" type="warning" :closable="false" show-icon :title="`有 ${ct.gaps.length} 家合格供应商还缺合同，签批后不能再下单`" style="margin-bottom:12px">
          <div v-for="g in ct.gaps.slice(0, 8)" :key="g.supplierId">{{ g.supplierName }}：{{ g.text }}</div>
          <div v-if="ct.gaps.length > 8">等 {{ ct.gaps.length }} 家</div>
        </el-alert>
        <el-alert v-else-if="ct.gaps" type="info" :closable="false" show-icon title="合格供应商都有有效的采购合同" style="margin-bottom:12px" />
        <p v-else class="muted small">正在核对哪些供应商还缺合同……</p>
      </template>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="ct-reason" v-model="ct.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="ct-password" v-model="ct.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ct.visible = false">取消</el-button>
        <el-button type="primary" :loading="ct.saving" :disabled="ct.required && !ct.gaps" @click="submitContract">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ov.visible" title="修改超收比例" width="560px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="包材最多超收（%，填 0 不能超收）"><el-input-number id="ov-pk" v-model="ov.pkPct" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="原料最多超收（%，填 0 不能超收）"><el-input-number id="ov-rm" v-model="ov.rmPct" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="修改原因"><el-input id="ov-reason" v-model="ov.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="ov-password" v-model="ov.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ov.visible = false">取消</el-button>
        <el-button type="primary" :loading="ov.saving" @click="submitOver">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ap.visible" title="修改采购单审批线" width="560px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="含税金额达到多少元要审批（留空不按金额审批）"><el-input-number id="ap-from" v-model="ap.approveFrom" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item label="达到多少元要由财务或管理员审批（留空不分档）"><el-input-number id="ap-senior" v-model="ap.seniorFrom" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <p class="muted small" style="margin-top:0">只影响之后的下单、改价和变更，已经在等审批的采购单照旧要批。</p>
        <el-form-item label="修改原因"><el-input id="ap-reason" v-model="ap.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="ap-password" v-model="ap.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ap.visible = false">取消</el-button>
        <el-button type="primary" :loading="ap.saving" @click="submitApproval">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="oa.visible" title="修改委托单审批线" width="560px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="计划数量达到多少要审批（留空不审批，填 0 每张都审批）"><el-input-number id="oa-rule-qty" v-model="oa.approveQty" :min="0" :precision="0" :controls="false" style="width:100%" /></el-form-item>
        <p class="muted small" style="margin-top:0">只影响之后的下单和变更，已经在等审批的委托单照旧要批。</p>
        <el-form-item label="修改原因"><el-input id="oa-rule-reason" v-model="oa.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="oa-rule-password" v-model="oa.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="oa.visible = false">取消</el-button>
        <el-button type="primary" :loading="oa.saving" @click="submitOem">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="cd.visible" :title="cd.qualifies ? '改为：有条件合格可以下单' : '改为：有条件合格不能下单'" width="560px">
      <el-alert v-if="cd.error" type="error" :closable="false" show-icon :title="cd.error" style="margin-bottom:12px" />
      <template v-else-if="cd.affected">
        <el-alert v-if="cd.affected.length" type="warning" :closable="false" show-icon
                  :title="`签批后有 ${cd.affected.length} 家单位会${cd.qualifies ? '列入合格名录，可以下单' : '移出合格名录，不能再下单'}`" style="margin-bottom:12px">
          <div v-for="p in cd.affected" :key="p.partnerId"><span class="mono">{{ p.code }}</span> {{ p.name }}</div>
        </el-alert>
        <el-alert v-else type="info" :closable="false" show-icon title="现有供应商和受托厂的名录状态不会变，以后登记的审核按新规则判断" style="margin-bottom:12px" />
      </template>
      <p v-else class="muted small">正在核对哪些单位会受影响……</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="cd-reason" v-model="cd.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="cd-password" v-model="cd.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cd.visible = false">取消</el-button>
        <el-button type="primary" :loading="cd.saving" :disabled="!cd.affected" @click="submitConditional">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="ls.visible" :title="ls.required ? '改为：没列入名录的不能下单和放行' : '改为：没列入名录的只提醒'" width="560px">
      <template v-if="ls.required">
        <el-alert v-if="ls.error" type="error" :closable="false" show-icon :title="ls.error" style="margin-bottom:12px" />
        <el-alert v-else-if="ls.gaps?.length" type="warning" :closable="false" show-icon :title="`近一年买过的来源里，有 ${ls.gaps.length} 种还没列入名录，签批后不能再下单`" style="margin-bottom:12px">
          <div v-for="g in ls.gaps.slice(0, 8)" :key="`${g.supplierId}-${g.itemId}`">{{ g.supplierName }}：{{ g.itemName }}</div>
          <div v-if="ls.gaps.length > 8">等 {{ ls.gaps.length }} 种</div>
        </el-alert>
        <el-alert v-else-if="ls.gaps" type="info" :closable="false" show-icon title="近一年买过的来源都在名录内" style="margin-bottom:12px" />
        <p v-else class="muted small">正在核对还有哪些来源没列入名录……</p>
      </template>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="ls-reason" v-model="ls.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="ls-password" v-model="ls.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ls.visible = false">取消</el-button>
        <el-button type="primary" :loading="ls.saving" :disabled="ls.required && !ls.gaps" @click="submitListed">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="rf.visible" title="修改免签额度" width="560px">
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="免签方式">
          <el-radio-group v-model="rf.mode" @change="rf.value = undefined">
            <el-radio value="NONE">不免签</el-radio>
            <el-radio value="AMOUNT">按金额</el-radio>
            <el-radio value="PCT">按比例</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="rf.mode === 'AMOUNT'" label="每张采购单累计多付不超过（元，含税）"><el-input-number id="rf-amount" v-model="rf.value" :min="0" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <el-form-item v-if="rf.mode === 'PCT'" label="每张采购单累计多付不超过基准金额的（%）"><el-input-number id="rf-pct" v-model="rf.value" :min="0" :max="100" :precision="2" :controls="false" style="width:100%" /></el-form-item>
        <p v-if="rf.mode === 'PCT'" class="muted small" style="margin-top:0">基准金额是这张单按定标价或协议价算的总金额，没有定标价和协议价的行不算。</p>
        <el-form-item label="修改原因"><el-input id="rf-reason" v-model="rf.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="rf-password" v-model="rf.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rf.visible = false">取消</el-button>
        <el-button type="primary" :loading="rf.saving" @click="submitRaiseFree">签批修改</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="st.visible" :title="st.enforce ? '改为：不合起订量或订货倍数的不能下单' : '改为：不合起订量或订货倍数的只提醒'" width="560px">
      <p class="muted small" style="margin-top:0">{{ st.enforce ? '签批后，新建采购单及采购单加量变更低于起订量或不是订货倍数时将直接拦截。' : '签批后，不满足起订量或订货倍数时仅记录审计提醒，不拦截下单。' }}</p>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="修改原因"><el-input id="st-reason" v-model="st.reason" type="textarea" :rows="2" maxlength="300" /></el-form-item>
        <el-form-item label="签批密码"><el-input id="st-password" v-model="st.password" type="password" show-password autocomplete="current-password" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="st.visible = false">取消</el-button>
        <el-button type="primary" :loading="st.saving" @click="submitSupplyTerm">签批修改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import LoadError from '../components/LoadError.vue'
import PurchaseRuleHistory from '../components/PurchaseRuleHistory.vue'
import { useAuth } from '../stores/auth'
import { latestOnly } from '../utils/latest'
import { useLoader } from '../utils/loader'

const auth = useAuth()
const canConditional = computed(() => auth.hasAny('QSO'))
const canOem = computed(() => auth.hasAny('ADMIN'))
const canRaiseFree = computed(() => auth.hasAny('ADMIN', 'FINANCE'))

const data = ref(null)
const loader = useLoader(async () => { data.value = await http.get('/purchase-rules') })
onMounted(loader.run)

const cd = reactive({ visible: false, saving: false, qualifies: true, affected: null, error: '', reason: '', password: '' })
const latestAffected = latestOnly()
// 名单带出来之前不能签批：签批人要先看到哪些单位会变
async function openConditional() {
  const current = latestAffected()
  Object.assign(cd, { visible: true, saving: false, qualifies: !data.value.conditionalQualifies, affected: null, error: '', reason: '', password: '' })
  try {
    const rows = await http.get('/purchase-rules/conditional-affected', { params: { qualifies: cd.qualifies }, silent: true })
    if (current()) cd.affected = rows
  } catch {
    if (current()) cd.error = '没能查到受影响的单位，请关闭后重新打开'
  }
}
async function submitConditional() {
  if (!cd.reason.trim() || !cd.password) return ElMessage.warning('请填写修改原因和签批密码')
  cd.saving = true
  try {
    const { qualifies, reason, password } = cd
    const changed = await http.post('/purchase-rules/conditional', { qualifies, reason, password })
    ElMessage.success(changed.length ? `规则已修改，${changed.length} 家单位已${qualifies ? '列入' : '移出'}合格名录` : '规则已修改')
    cd.visible = false
    loader.run()
  } finally {
    cd.saving = false
  }
}

const ls = reactive({ visible: false, saving: false, required: true, gaps: null, error: '', reason: '', password: '' })
const latestGaps = latestOnly()
// 改成拦住之前，先让签批人看到哪些来源会受影响
async function openListed() {
  const current = latestGaps()
  Object.assign(ls, { visible: true, saving: false, required: !data.value.requireListedSource, gaps: null, error: '', reason: '', password: '' })
  if (!ls.required) return
  try {
    const { gaps } = await http.get('/approved-materials', { silent: true })
    if (current()) ls.gaps = gaps
  } catch {
    if (current()) ls.error = '没能查到还没列入名录的来源，请关闭后重新打开'
  }
}
async function submitListed() {
  if (!ls.reason.trim() || !ls.password) return ElMessage.warning('请填写修改原因和签批密码')
  ls.saving = true
  try {
    const { required, reason, password } = ls
    data.value = await http.post('/purchase-rules/listed-source', { required, reason, password })
    ElMessage.success(required ? '已改为不能下单和放行' : '已改为只提醒')
    ls.visible = false
  } finally {
    ls.saving = false
  }
}

const rf = reactive({ visible: false, saving: false, mode: 'NONE', value: undefined, reason: '', password: '' })
function openRaiseFree() {
  const { raiseFreeMode: mode, raiseFreeValue } = data.value
  Object.assign(rf, { visible: true, saving: false, mode, value: mode === 'NONE' ? undefined : raiseFreeValue, reason: '', password: '' })
}
async function submitRaiseFree() {
  if (rf.mode !== 'NONE' && !(rf.value > 0)) return ElMessage.warning('请填写大于 0 的免签额度')
  if (!rf.reason.trim() || !rf.password) return ElMessage.warning('请填写修改原因和签批密码')
  rf.saving = true
  try {
    const { mode, value, reason, password } = rf
    data.value = await http.post('/purchase-rules/raise-free', { mode, value: mode === 'NONE' ? null : value, reason, password })
    ElMessage.success('免签额度已修改')
    rf.visible = false
  } finally {
    rf.saving = false
  }
}

const rc = reactive({ visible: false, saving: false, required: true, reason: '', password: '' })
function openReceiptCheck() {
  Object.assign(rc, { visible: true, saving: false, required: !data.value.requireReceiptCheck, reason: '', password: '' })
}
async function submitReceiptCheck() {
  if (!rc.reason.trim() || !rc.password) return ElMessage.warning('请填写修改原因和签批密码')
  rc.saving = true
  try {
    const { required, reason, password } = rc
    data.value = await http.post('/purchase-rules/receipt-check', { required, reason, password })
    ElMessage.success(required ? '已改为不能放行' : '已改为只提醒')
    rc.visible = false
  } finally {
    rc.saving = false
  }
}

const ks = reactive({ visible: false, saving: false, required: true, reason: '', password: '' })
function openSample() {
  Object.assign(ks, { visible: true, saving: false, required: !data.value.requireRawSample, reason: '', password: '' })
}
async function submitSample() {
  if (!ks.reason.trim() || !ks.password) return ElMessage.warning('请填写修改原因和签批密码')
  ks.saving = true
  try {
    const { required, reason, password } = ks
    data.value = await http.post('/purchase-rules/raw-sample', { required, reason, password })
    ElMessage.success(required ? '已改为不能放行' : '已改为只提醒')
    ks.visible = false
  } finally {
    ks.saving = false
  }
}

const sf = reactive({ visible: false, saving: false, from: 'FILLING', reason: '', password: '' })
function openShelf() {
  Object.assign(sf, { visible: true, saving: false, from: data.value.fgShelfFrom === 'BULK' ? 'FILLING' : 'BULK', reason: '', password: '' })
}
async function submitShelf() {
  if (!sf.reason.trim() || !sf.password) return ElMessage.warning('请填写修改原因和签批密码')
  sf.saving = true
  try {
    const { from, reason, password } = sf
    data.value = await http.post('/purchase-rules/shelf-from', { from, reason, password })
    ElMessage.success(from === 'BULK' ? '已改为从料体配制日期算' : '已改为从灌装日期算')
    sf.visible = false
  } finally {
    sf.saving = false
  }
}

const ct = reactive({ visible: false, saving: false, required: true, gaps: null, error: '', reason: '', password: '' })
const latestContractGaps = latestOnly()
// 改成拦住之前，先让签批人看到哪些供应商会受影响
async function openContract() {
  const current = latestContractGaps()
  Object.assign(ct, { visible: true, saving: false, required: !data.value.requireContract, gaps: null, error: '', reason: '', password: '' })
  if (!ct.required) return
  try {
    const { gaps } = await http.get('/supplier-files/contracts', { silent: true })
    if (current()) ct.gaps = gaps
  } catch {
    if (current()) ct.error = '没能查到还缺合同的供应商，请关闭后重新打开'
  }
}
async function submitContract() {
  if (!ct.reason.trim() || !ct.password) return ElMessage.warning('请填写修改原因和签批密码')
  ct.saving = true
  try {
    const { required, reason, password } = ct
    data.value = await http.post('/purchase-rules/contract', { required, reason, password })
    ElMessage.success(required ? '已改为不能下单' : '已改为只提醒')
    ct.visible = false
  } finally {
    ct.saving = false
  }
}

const ov = reactive({ visible: false, saving: false, rmPct: 0, pkPct: 0, reason: '', password: '' })
function openOver() {
  Object.assign(ov, { visible: true, saving: false, rmPct: data.value.overReceiptRmPct, pkPct: data.value.overReceiptPkPct, reason: '', password: '' })
}
async function submitOver() {
  if (ov.rmPct == null || ov.pkPct == null) return ElMessage.warning('请填写超收比例，不能超收的填 0')
  if (!ov.reason.trim() || !ov.password) return ElMessage.warning('请填写修改原因和签批密码')
  ov.saving = true
  try {
    const { rmPct, pkPct, reason, password } = ov
    data.value = await http.post('/purchase-rules/over-receipt', { rmPct, pkPct, reason, password })
    ElMessage.success('超收比例已修改')
    ov.visible = false
  } finally {
    ov.saving = false
  }
}

const oa = reactive({ visible: false, saving: false, approveQty: undefined, reason: '', password: '' })
function openOem() {
  Object.assign(oa, { visible: true, saving: false, approveQty: data.value.oemApproveQty ?? undefined, reason: '', password: '' })
}
async function submitOem() {
  if (!oa.reason.trim() || !oa.password) return ElMessage.warning('请填写修改原因和签批密码')
  oa.saving = true
  try {
    data.value = await http.post('/purchase-rules/oem-approval', { approveQty: oa.approveQty ?? null, reason: oa.reason, password: oa.password })
    ElMessage.success('委托单审批线已修改')
    oa.visible = false
  } finally {
    oa.saving = false
  }
}

const ap = reactive({ visible: false, saving: false, approveFrom: undefined, seniorFrom: undefined, reason: '', password: '' })
function openApproval() {
  Object.assign(ap, { visible: true, saving: false, approveFrom: data.value.approveFrom ?? undefined, seniorFrom: data.value.seniorFrom ?? undefined, reason: '', password: '' })
}
async function submitApproval() {
  if (!ap.reason.trim() || !ap.password) return ElMessage.warning('请填写修改原因和签批密码')
  ap.saving = true
  try {
    data.value = await http.post('/purchase-rules/po-approval', {
      approveFrom: ap.approveFrom > 0 ? ap.approveFrom : null, seniorFrom: ap.seniorFrom > 0 ? ap.seniorFrom : null, reason: ap.reason, password: ap.password
    })
    ElMessage.success('审批线已修改')
    ap.visible = false
  } finally {
    ap.saving = false
  }
}

const st = reactive({ visible: false, saving: false, enforce: true, reason: '', password: '' })
function openSupplyTerm() {
  Object.assign(st, { visible: true, saving: false, enforce: !data.value.enforceSupplyTerm, reason: '', password: '' })
}
async function submitSupplyTerm() {
  if (!st.reason.trim() || !st.password) return ElMessage.warning('请填写修改原因和签批密码')
  st.saving = true
  try {
    const { enforce, reason, password } = st
    data.value = await http.post('/purchase-rules/supply-term', { enforce, reason, password })
    ElMessage.success(enforce ? '已改为不能下单' : '已改为只提醒')
    st.visible = false
  } finally {
    st.saving = false
  }
}
</script>

<style scoped>
.head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.now { margin: 0 0 6px; }
.link { color: var(--el-color-primary); }
</style>
