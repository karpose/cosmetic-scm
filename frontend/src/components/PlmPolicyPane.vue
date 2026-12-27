<template>
  <el-card shadow="never" class="plm-policy">
    <b>研发与备案管控</b>
    <p class="muted">质量人员提出申请，另一位质量安全负责人签批后即时生效。部署配置已强制的项目不能在此关闭。</p>
    <el-table :data="rows" size="small">
      <el-table-column label="管控事项" min-width="180"><template #default="{row}">{{ labels[row.code] }}</template></el-table-column>
      <el-table-column label="执行方式" width="120"><template #default="{row}">{{ row.baseline?'部署强制':row.enforced?'签批强制':'未强制' }}</template></el-table-column>
      <el-table-column label="最新申请与签批" min-width="210"><template #default="{row}">
        <span v-if="row.by">{{ row.by }} · {{ row.reason }}<br>{{ row.proposed!=null ? (row.proposed?'待签批开启':'待签批关闭') : (row.outcome==='APPROVED'?'已批准':'已退回')+' · '+row.reviewer+' · '+fmtTime(row.reviewedAt) }}</span>
      </template></el-table-column>
      <el-table-column label="操作" min-width="140"><template #default="{row}">
        <el-button v-if="row.proposed==null && !row.baseline && auth.hasAny('QA','QSO')" link type="primary" :disabled="busy" @click="act(row)">申请{{ row.enforced?'关闭':'开启' }}</el-button>
        <template v-if="row.proposed!=null && auth.hasAny('QSO')">
          <el-button link type="primary" :disabled="busy" @click="act(row,true)">批准</el-button>
          <el-button link :disabled="busy" @click="act(row,false)">退回</el-button>
        </template>
      </template></el-table-column>
    </el-table>
  </el-card>
</template>
<script setup>
import { ref,onMounted } from 'vue'
import { ElMessageBox,ElMessage } from 'element-plus'
import { fmtTime } from '../utils/format'
import { useAuth } from '../stores/auth'
import http from '../api'
const auth=useAuth(),rows=ref([]),busy=ref(false)
const labels={CHANGE_FOR_FORMULA:'配方改版关联变更单',CHANGE_FOR_ARTWORK:'设计稿改版关联变更单',CHANGE_FOR_PROCESS:'工艺简述改版关联工艺变更单',FILING_REQUIRE_FACTS:'备案审核与提交前七项资料齐备',COMPLIANCE_REQUIRE_DOCS:'放行前安全评估与标签签批',CONSISTENCY_REQUIRE_REVIEW:'首次发料前生产一致性审核'}
const load=async()=>{rows.value=await http.get('/golive/plm')}
onMounted(load)
async function act(r,approve){
  const review=approve!==undefined
  const result=await ElMessageBox.prompt(review?'请输入签批密码':'请填写变更原因',labels[r.code],{inputType:review?'password':'textarea',inputPattern:/\S/,inputErrorMessage:'不能为空'}).catch(()=>null)
  if(!result)return
  busy.value=true
  try{
    await http.post('/golive/plm/'+r.code+(review?'/review':''),review?{approve,password:result.value,requestId:r.requestId}:{enabled:!r.enforced,reason:result.value})
    ElMessage.success(review?'已处理':'已送审')
    await load()
  }finally{busy.value=false}
}
</script>
