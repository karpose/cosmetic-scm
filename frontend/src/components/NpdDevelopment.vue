<template>
  <section v-if="board" class="dev">
    <div class="heading"><b>研发协作</b><span>{{ completed }} / {{ plan.length }} 项完成 · {{ overdue }} 项逾期</span></div>
    <el-tabs v-model="tab">
      <el-tab-pane label="阶段与任务" name="plan" />
      <el-tab-pane label="打样送审" name="sample" />
      <el-tab-pane label="系列规格" name="spec" />
      <el-tab-pane label="法规影响" name="rules" />
      <el-tab-pane v-if="board.finance" label="项目费用" name="money" />
      <el-tab-pane label="上市记录" name="history" />
    </el-tabs>
    <template v-if="tab === 'spec'">
      <p class="muted">在产品与规格中建立规格关系。主规格项目可纳入同系列的规格项目，各规格独立试制和签批。</p>
      <div class="entry" v-for="s in board.specs" :key="s.id">
        <span>{{ s.code }} · {{ s.name }}</span>
        <el-button v-if="s.projectId && s.projectId !== project.id" link type="primary" @click="$emit('open',s.projectId)">{{ s.projectNo }} · {{ s.status }}</el-button>
        <span v-else>{{ s.status }}</span>
        <el-button v-if="active && editor && s.projectId && s.projectId!==project.id && !linked.some(w=>w.specProjectId===s.projectId)" size="small"
          :loading="saving" @click="save('',{kind:'SPEC',title:s.code,specProjectId:s.projectId})">纳入上市计划</el-button>
      </div>
      <div v-for="w in linked" :key="w.id" class="entry">
        <span>已纳入 · {{ w.title }}（需先独立批准上市）</span>
        <el-button v-if="active && editor" text @click="select(w)">移出计划</el-button>
      </div>
      <el-empty v-if="!board.specs.length" description="关联成品后显示同系列规格" :image-size="44" />
    </template>
    <template v-else-if="tab === 'rules'">
      <p>按已导入目录分析同系列产品。请在法规目录维护来源、别名及施行日期，使用条件由质量人员复核。</p>
      <el-button size="small" :loading="loadingRules" @click="compare">重新核对</el-button>
      <div class="entry" v-for="(r,i) in impacts" :key="i">
        <span>{{ r.date }} · {{ r.fgCode }} · {{ r.message }}</span>
        <el-button v-if="active && editor" link type="primary" @click="planRule(r)">安排整改</el-button>
      </div>
      <p v-if="impacts && !impacts.length" class="muted">本系列未检出当前或待施行的配方违规项。</p>
    </template>
    <template v-else-if="tab === 'history'">
      <details v-for="(r,i) in board.history" :key="i"><summary>{{ r.actionname }} · {{ r.signedby }} · {{ fmtTime(r.signedat) }}</summary><pre>{{ r.evidence }}</pre></details>
      <p v-if="!board.history.length" class="muted">提交和批准上市时分别留存检查结果。</p>
    </template>
    <template v-else>
      <div v-if="tab === 'money'" class="heading">
        <b>预算 ¥{{ money(budget) }}</b><span>已支出 ¥{{ money(cost) }}</span>
        <b :class="{late:cost>budget}">结余 ¥{{ money(budget-cost) }}</b>
      </div>
      <div v-if="tab==='sample'" class="muted">选择已通过且有配方版本的试制记录。每次送样独立留痕，末轮须由其他质量安全负责人签样通过。</div>
      <div v-if="tab==='plan' && plan.length" class="heading muted"><span>{{ first }}</span><span>{{ last }}</span></div>
      <article v-for="w in rows" :key="w.id">
        <div class="entry">
          <div><b>{{ labels[w.kind] }} · {{ w.title }}</b>
            <div v-if="w.ownerName" :class="isLate(w)?'late':'muted'">{{ w.ownerName }} · {{ w.startOn }} 至 {{ w.dueOn }} {{ isLate(w)?'已逾期':'' }}</div>
            <div v-if="w.trialId">试制单 {{ trials.find(t=>t.id===w.trialId)?.trialNo }}</div>
            <small>{{ w.createdBy }} · {{ fmtTime(w.createdAt) }} {{ w.decidedBy ? ' / '+w.decidedBy+' · '+fmtTime(w.decidedAt)+' · '+w.decisionNote : '' }}</small>
          </div>
          <strong v-if="w.amount">¥{{ money(Math.round(w.amount*100)) }}</strong>
          <el-button v-else-if="active && w.state==='OPEN' && (w.kind==='SAMPLE'?qso:editor)" size="small" @click="select(w)">{{ w.kind==='SAMPLE'?'签样':'登记完成' }}</el-button>
          <span v-else>{{ {OPEN:'待处理',DONE:'已通过',RETURNED:'已退回'}[w.state] }}</span>
        </div>
        <div v-if="tab==='plan'" class="track"><div :style="bar(w)" :class="{done:w.state==='DONE',red:isLate(w)}"></div></div>
      </article>
      <p v-if="!rows.length" class="muted">暂未登记</p>
      <div v-if="active && (tab==='money' || editor)" class="form">
        <el-select v-model="form.kind"><el-option v-for="k in types[tab]" :key="k" :value="k" :label="labels[k]" /></el-select>
        <el-input v-model="form.title" maxlength="180" placeholder="名称、阶段或用途" />
        <el-input-number v-if="tab==='money'" v-model="form.amount" :min="0.01" :precision="2" placeholder="金额（元）" />
        <template v-else>
          <el-input v-model="form.ownerName" placeholder="负责人" maxlength="80" />
          <el-select v-if="tab==='sample'" v-model="form.trialId" placeholder="选择试制单">
            <el-option v-for="t in trials.filter(t=>t.result==='PASS' && t.formulaVersionId)" :key="t.id" :value="t.id" :label="t.trialNo+' · V'+t.versionNo" />
          </el-select>
          <el-date-picker v-model="form.startOn" value-format="YYYY-MM-DD" placeholder="开始日期" />
          <el-date-picker v-model="form.dueOn" value-format="YYYY-MM-DD" placeholder="截止日期" />
        </template>
        <el-button type="primary" plain :loading="saving" @click="save('',form)">{{ tab==='sample'?'提交样品':'新增记录' }}</el-button>
      </div>
    </template>
    <el-dialog v-model="dialog" append-to-body title="处理研发记录" width="420px">
      <p>{{ selected?.title }}</p>
      <el-input v-model="review.note" type="textarea" maxlength="500" placeholder="完成情况或签样意见" />
      <el-input v-if="selected?.kind==='SAMPLE'" type="password" v-model="review.password" placeholder="签批密码" />
      <template #footer>
        <el-button v-if="selected?.kind==='SAMPLE'" :disabled="saving" @click="decide(false)">退回</el-button>
        <el-button v-if="selected?.kind==='SPEC'" type="primary" :loading="saving" @click="decide(false)">确认移出</el-button>
        <el-button v-else type="primary" :loading="saving" @click="decide(true)">确认通过</el-button>
      </template>
    </el-dialog>
  </section>
</template>
<script setup>
import { ref, computed, watch } from 'vue'
import { useAuth } from '../stores/auth'
import { fmtTime,today } from '../utils/format'
import http from '../api'
const props=defineProps({ project:Object,trials:Array })
const emit=defineEmits(['open','refresh'])
const auth=useAuth()
const editor=auth.hasAny('ADMIN','QA','QSO','PRODUCTION','MASTER_DATA')
const qso=auth.hasAny('QSO')
const active=computed(()=>props.project.status==='ACTIVE')
const labels={TASK:'任务',MILESTONE:'阶段里程碑',SAMPLE:'样品',BUDGET:'预算',COST:'支出'}
const types={plan:['TASK','MILESTONE'],sample:['SAMPLE'],money:['BUDGET','COST']}
const tab=ref('plan'), board=ref(),form=ref({}),saving=ref(false),dialog=ref(false),selected=ref(),review=ref({})
const path=computed(()=>'/npd/projects/'+props.project.id+'/development')
const reset=()=>{ form.value={kind:types[tab.value]?.[0],startOn:today(),dueOn:props.project.targetLaunch} }
watch(tab,reset,{immediate:true,flush:'sync'})
watch(()=>props.project,async (_,old,onCleanup)=>{
  let stale=false
  onCleanup(()=>{stale=true})
  const result=await http.get(path.value)
  if(!stale) {
    board.value=result
    if(tab.value==='rules') compare()
  }
},{immediate:true})
const linked=computed(()=>board.value.entries.filter(w=>w.kind==='SPEC' && w.state==='OPEN'))
const impacts=ref(),loadingRules=ref(false)
async function compare(){
  loadingRules.value=true
  impacts.value=null
  try{
    const c=await http.get('/regulatory/comparison')
    const ids=new Set(board.value.specs.map(s=>s.id))
    impacts.value=[...c.violations.map(x=>({...x,date:'已生效'})),...c.upcoming.flatMap(u=>u.issues.map(x=>({...x,date:u.effectiveFrom})))].filter(x=>ids.has(x.fgItemId))
  }finally{loadingRules.value=false}
}
watch(tab,v=>{if(v==='rules') compare()})
function planRule(r){
  tab.value='plan'
  form.value={kind:'TASK',title:('法规复核 '+r.fgCode+' '+r.date).slice(0,180),startOn:today(),dueOn:r.date==='已生效'?today():r.date}
}
const plan=computed(()=>board.value.entries.filter(w=>types.plan.includes(w.kind)).sort((a,b)=>a.startOn.localeCompare(b.startOn)))
const rows=computed(()=>tab.value==='plan'?plan.value:board.value.entries.filter(w=>types[tab.value]?.includes(w.kind)))
const isLate=w=>w.state==='OPEN' && w.dueOn<today()
const completed=computed(()=>plan.value.filter(w=>w.state==='DONE').length)
const overdue=computed(()=>plan.value.filter(isLate).length)
const first=computed(()=>plan.value[0]?.startOn)
const last=computed(()=>plan.value.map(w=>w.dueOn).sort().at(-1))
function bar(w){
  const day=s=>Date.parse(s)/86400000
  const n=day(last.value)-day(first.value)+1
  return {marginLeft:100*(day(w.startOn)-day(first.value))/n+'%',width:100*(day(w.dueOn)-day(w.startOn)+1)/n+'%'}
}
const sum=k=>board.value.entries.filter(w=>w.kind===k).reduce((s,w)=>s+Math.round(w.amount*100),0)
const budget=computed(()=>sum('BUDGET')),cost=computed(()=>sum('COST'))
const money=n=>(n/100).toFixed(2)
function select(w){selected.value=w;review.value={};dialog.value=true}
const decide=accept=>save('/'+selected.value.id,{...review.value,accept})
async function save(suffix,body){
  if(saving.value)return
  saving.value=true
  try{
    await http.post(path.value+suffix,body)
    dialog.value=false
    review.value={}
    reset()
    emit('refresh',props.project.id)
  }finally{saving.value=false}
}
</script>
<style scoped>
.dev{margin:18px 0;padding:16px;border:1px solid var(--el-border-color);border-radius:10px}
.heading,.entry{display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap}
article,details{padding:10px 0;border-bottom:1px solid var(--el-border-color-lighter);overflow-wrap:anywhere}
summary{cursor:pointer}pre{white-space:pre-wrap;font:inherit;line-height:1.8}
.form{margin-top:12px;display:grid;grid-template-columns:repeat(auto-fit,minmax(165px,1fr));gap:8px}
.form>*{width:100%!important;min-width:0}.late{color:var(--el-color-danger)}
.track{margin-top:6px;background:var(--el-fill-color-light)}.track div{height:6px;background:var(--el-color-primary);border-radius:4px}.track .done{background:var(--el-color-success)}.track .red{background:var(--el-color-danger)}
</style>
