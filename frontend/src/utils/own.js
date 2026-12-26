import { computed, reactive } from 'vue'
import http from '../api'

// 自有生产的开关，全站共用一份。没读到之前按关着处理：自产的入口晚一点出现，好过闪一下又消失
const own = reactive({ enabled: false, reason: '', changedBy: '', changedAt: null, openOrders: 0 })

export function useOwnProduction(rd) {
  async function load() {
    Object.assign(own, await http.get('/own-production', { silent: true }).catch(() => ({})))
  }
  // 能下单的生产方：没打开自有生产时不列自有工厂。填报、标签上的生产企业照旧用 rd.factories
  const orderFactories = computed(() => (rd ? rd.factories.value.filter((p) => own.enabled || p.kind !== 'OWN_FACTORY') : []))
  return { own, load, orderFactories }
}
