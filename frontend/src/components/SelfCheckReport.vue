<template>
  <section class="after">
    <div class="line">
      <el-tag :type="report.receivedOn ? 'success' : 'warning'" size="small" disable-transitions>{{ report.receivedOn ? '已报告法定代表人' : '待报告法定代表人' }}</el-tag>
      <span v-if="report.receivedOn" class="small">{{ report.receiverTitle }} {{ report.receiverName }}，{{ report.receivedOn }} {{ report.receiptOnline ? '在系统里签收' : `在纸质报告上签字（${report.receivedBy} 登记）` }}<template v-if="report.receiverOpinion">，批示：{{ report.receiverOpinion }}</template></span>
      <template v-else>
        <el-button v-if="canSign" size="small" type="primary" @click="open('sign')">以{{ report.signAs }}身份签收</el-button>
        <el-button v-else-if="canRegister" size="small" @click="open('receipt')">登记纸质签收</el-button>
      </template>
    </div>
    <div class="line">
      <el-tag :type="report.feedbackOn ? 'success' : 'warning'" size="small" disable-transitions>{{ report.feedbackOn ? '已反馈相关部门' : '待反馈相关部门' }}</el-tag>
      <span v-if="report.feedbackOn" class="small">{{ report.feedbackOn }}，{{ report.feedbackNote }}（{{ report.feedbackBy }} 登记）</span>
      <el-button v-else-if="canFeedback" size="small" @click="open('feedback')">登记反馈</el-button>
    </div>
    <div v-if="report.capaTotal" class="line">
      <el-tag :type="report.capaOpen ? 'warning' : 'success'" size="small" disable-transitions>{{ report.capaOpen ? '整改中' : '整改都已验证' }}</el-tag>
      <span class="small">CAPA {{ report.capaTotal }} 项，还有 {{ report.capaOpen }} 项没有验证</span>
    </div>
    <AttachmentList owner-type="SELF_CHECK" :owner-id="check.id" :can-upload="canRegister" title="签字的自查报告扫描件" empty-text="还没有上传" />

    <el-dialog v-model="f.visible" :title="TITLES[f.mode]" width="480px" append-to-body>
      <el-form label-position="top" @submit.prevent>
        <template v-if="f.mode === 'receipt'">
          <p class="muted small">打印自查报告请法定代表人签字，上传扫描件后在这里登记。在“组织机构”里关联了账号的，可以自己登录签收。</p>
          <el-form-item label="签收人">
            <el-radio-group v-model="f.byProxy" aria-label="签收人"><el-radio :value="false">法定代表人</el-radio><el-radio :value="true">被委托人</el-radio></el-radio-group>
          </el-form-item>
        </template>
        <el-form-item v-if="f.mode !== 'sign'" :label="f.mode === 'receipt' ? '签收日期' : '反馈日期'"><el-date-picker id="scr-date" v-model="f.day" value-format="YYYY-MM-DD" :disabled-date="(d) => d > endOfToday" style="width:100%" /></el-form-item>
        <el-form-item :label="f.mode === 'feedback' ? '反馈给哪些部门、怎么反馈的' : '批示意见（选填）'"><el-input id="scr-text" v-model="f.text" type="textarea" :rows="3" maxlength="500" :placeholder="f.mode === 'feedback' ? '如：质量部、供应链部、销售部，质量例会通报并发送报告' : ''" /></el-form-item>
        <el-form-item v-if="f.mode === 'sign'" label="签批密码"><el-input id="scr-password" v-model="f.password" type="password" show-password autocomplete="current-password" @keydown.enter.prevent="save" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="f.visible = false">取消</el-button>
        <el-button type="primary" :loading="f.saving" @click="save">{{ BUTTONS[f.mode] }}</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../api'
import { useAuth } from '../stores/auth'
import { today } from '../utils/format'
import AttachmentList from './AttachmentList.vue'

/** 年度自查签批以后：报告法定代表人、反馈相关部门、整改进度（主体责任规定第二十条）。 */
const props = defineProps({ check: { type: Object, required: true }, report: { type: Object, required: true } })
const emit = defineEmits(['changed'])
const TITLES = { sign: '签收自查报告', receipt: '登记纸质签收', feedback: '登记反馈相关部门' }
const BUTTONS = { sign: '签收自查报告', receipt: '登记签收', feedback: '登记反馈' }
const auth = useAuth()
const canSign = computed(() => !!props.report.signAs && props.check.approvedBy !== auth.user?.username)
const canRegister = computed(() => auth.hasAny('ADMIN', 'QSO'))
const canFeedback = computed(() => auth.hasAny('QA', 'QSO'))
const endOfToday = new Date(`${today()}T23:59:59`)

const f = reactive({ visible: false, saving: false, mode: 'sign', day: '', byProxy: false, text: '', password: '' })
function open(mode) {
  Object.assign(f, { visible: true, saving: false, mode, day: today(), byProxy: false, text: '', password: '' })
}
async function save() {
  if (f.saving) return
  if (f.mode === 'sign' && !f.password) return ElMessage.warning('请输入签批密码')
  if (f.mode !== 'sign' && !f.day) return ElMessage.warning('请选择日期')
  if (f.mode === 'feedback' && !f.text.trim()) return ElMessage.warning('请写明反馈给哪些部门、怎么反馈的')
  const body = f.mode === 'sign' ? { opinion: f.text, password: f.password }
    : f.mode === 'receipt' ? { receivedOn: f.day, byProxy: f.byProxy, opinion: f.text } : { feedbackOn: f.day, note: f.text }
  f.saving = true
  try {
    const d = await http.post(`/qms/self-checks/${props.check.id}/${f.mode}`, body)
    ElMessage.success(f.mode === 'feedback' ? '已登记反馈' : '自查报告已签收')
    f.visible = false
    emit('changed', d)
  } finally {
    f.saving = false
  }
}
</script>

<style scoped>
.after { margin: 10px 0; padding: 10px 14px; border-radius: 12px; background: var(--lg-fill); border: 1px solid var(--lg-stroke); display: grid; gap: 8px; grid-template-columns: minmax(0, 1fr); }
.line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
</style>
