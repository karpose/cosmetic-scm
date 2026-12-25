<template>
  <el-form label-position="top" @submit.prevent>
    <el-form-item label="换货到货日期">
      <el-date-picker id="rr-promised" v-model="model.promisedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x < startOfBusinessDay()" style="width:100%" />
    </el-form-item>
    <el-form-item label="发货日期（还没发货的留空）">
      <el-date-picker id="rr-shipped" v-model="model.shippedOn" type="date" value-format="YYYY-MM-DD" :disabled-date="(x) => x > startOfBusinessDay()" style="width:100%" />
    </el-form-item>
    <template v-if="model.shippedOn">
      <el-form-item label="承运商"><el-input id="rr-carrier" v-model="model.carrier" maxlength="60" /></el-form-item>
      <el-form-item label="运单号"><el-input id="rr-tracking" v-model="model.trackingNo" maxlength="60" /></el-form-item>
    </template>
  </el-form>
</template>

<script setup>
import { startOfBusinessDay } from '../utils/format'

/** 换货什么时候到、发货物流。采购登记和供应商门户共用。 */
const model = defineModel({ type: Object, required: true })
</script>
