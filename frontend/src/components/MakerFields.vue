<template>
  <div>
    <el-form-item label="标签上有没有标注生产企业">
      <el-radio-group v-model="form.makerMark">
        <el-radio value="LISTED">标注了</el-radio>
        <el-radio value="NONE">这个包材不标注，标在别的包材上</el-radio>
      </el-radio-group>
    </el-form-item>
    <template v-if="form.makerMark === 'LISTED'">
      <el-form-item label="标注的生产企业（完成最后一道接触内容物工序的）">
        <el-select :id="`${idPrefix}-makers`" :model-value="form.makers.map((m) => m.partnerId)" multiple filterable placeholder="选择受托厂或自有工厂" style="width:100%" @update:model-value="pick">
          <el-option v-for="p in factories" :key="p.id" :value="p.id" :label="`${p.name}（${p.code}）`" />
        </el-select>
      </el-form-item>
      <el-form-item v-for="m in form.makers.length > 1 ? form.makers : []" :key="m.partnerId" :label="`怎么看出是 ${nameOf(m.partnerId)} 生产的`">
        <el-input v-model="m.codeHint" maxlength="100" placeholder="如：批号以 A3 开头" />
      </el-form-item>
    </template>
  </div>
</template>

<script setup>
const props = defineProps({ form: { type: Object, required: true }, idPrefix: { type: String, required: true }, factories: { type: Array, required: true } })
const nameOf = (id) => props.factories.find((p) => p.id === id)?.name || ''

function pick(ids) {
  const old = props.form.makers
  props.form.makers = ids.map((id) => old.find((m) => m.partnerId === id) || { partnerId: id, codeHint: '' })
}
</script>
