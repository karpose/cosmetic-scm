import { expect, test } from '@playwright/test'

// 冒烟测试：每次都是全新的内存库示例数据，按顺序走一遍主线和本轮新模块。
// 只用页面上用户看得见的文字和控件定位，界面文案改了这里要跟着改。
test.describe.configure({ mode: 'serial' })

const DEMO = 'Demo@12345'

async function login(page, username, password = DEMO, { expectOk = true } = {}) {
  await page.goto('/login')
  await page.evaluate(() => localStorage.clear())
  await page.goto('/login')
  await page.locator('#login-username').fill(username)
  await page.locator('#login-password').fill(password)
  await page.getByRole('button', { name: '登录' }).click()
  // 等登录请求回来、离开登录页，再做下一步；否则紧接着的跳转会因为还没有令牌被送回登录页
  if (expectOk) await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

const toast = (page, text) => expect(page.locator('.el-message').filter({ hasText: text }).first()).toBeVisible()
const dialog = (page, title) => page.locator('.el-dialog').filter({ hasText: title })

// 用当前登录账号直接调接口，取测试要用的数据
const api = (page, url) => page.evaluate(async (u) => {
  const r = await fetch(`/api${u}`, { headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}` } })
  return r.json()
}, url)
// 新建的供应商要经质量部审核合格才能下单：用质检账号登记一次审核，不影响页面当前登录的账号
const qualify = (page, partnerId) => page.evaluate(async ({ partnerId, password }) => {
  const json = { 'Content-Type': 'application/json' }
  const { token } = await (await fetch('/api/auth/login', { method: 'POST', headers: json, body: JSON.stringify({ username: 'qa1', password }) })).json()
  const day = (n) => new Date(Date.now() + (n * 24 + 8) * 3600 * 1000).toISOString().slice(0, 10)
  const r = await fetch('/api/qms/audits', { method: 'POST', headers: { ...json, Authorization: `Bearer ${token}` }, body: JSON.stringify({
    partnerId, auditDate: day(0), auditType: 'INITIAL', result: 'PASS', auditor: '冒烟测试', nextAuditDate: day(365), password }) })
  if (!r.ok) throw new Error((await r.json()).message)
}, { partnerId, password: DEMO })
const pdfFile = (name) => ({ name, mimeType: 'application/pdf', buffer: Buffer.from(`%PDF-1.4 ${name}`) })

// 这一组不改数据，放在最前面：它们要两张还没发料的单子，后面的主线会把单子走完
// 只拖慢第一个匹配的请求：先发的请求晚回来，模拟网络抖动
async function slowFirst(page, match, ms = 2500) {
  let first = true
  await page.route(match, async (route) => {
    if (first) {
      first = false
      await new Promise((r) => setTimeout(r, ms))
    }
    await route.continue()
  })
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

test('网络抖动：盘点切换仓库，先发的请求晚回来不能盖掉当前仓库的盘点表', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const warehouses = await api(page, '/warehouses')
  const main = warehouses.find((w) => w.code === 'WH-MAIN')
  const other = warehouses.find((w) => w.code === 'WH-A3')
  const mainStock = await api(page, `/stock?warehouseId=${main.id}`)
  const otherStock = await api(page, `/stock?warehouseId=${other.id}`)
  expect(mainStock.length).not.toBe(otherStock.length)

  await slowFirst(page, (url) => url.pathname === '/api/stock' && url.searchParams.get('warehouseId') === String(main.id))
  await page.goto('/inventory-ops')
  await page.getByRole('button', { name: '盘点调整' }).click()
  const d = dialog(page, '盘点调整')
  await d.locator('.el-form-item').filter({ hasText: '作业仓' }).locator('.el-select').click()
  await page.getByRole('option', { name: other.name }).click()
  await expect(d.getByText(`共 ${otherStock.length} 个批次在库`)).toBeVisible()
  await sleep(3000)
  await expect(d.getByText(`共 ${otherStock.length} 个批次在库`)).toBeVisible()
})

test('网络抖动：追溯连查两个批号，页面显示最后查的那个', async ({ page }) => {
  await login(page, 'qa1')
  const fg = (await api(page, '/stock')).filter((x) => x.itemType === 'FG')
  const a = fg[0].batchNo
  const b = fg.find((x) => x.batchNo !== a).batchNo
  await slowFirst(page, (url) => url.pathname === `/api/trace/${a}`)
  await page.goto('/trace')
  const input = page.getByPlaceholder(/批号/).first()
  await input.fill(a)
  await input.press('Enter')
  await sleep(300)
  await input.fill(b)
  await input.press('Enter')
  await expect(page.getByText(b).first()).toBeVisible()
  await sleep(3000)
  await expect(page.getByText(b).first()).toBeVisible()
  await expect(page.getByText(a)).toHaveCount(0)
})

test('网络抖动：召回预览显示的是当前填的批号', async ({ page }) => {
  await login(page, 'qso1')
  const fg = (await api(page, '/stock')).filter((x) => x.itemType === 'FG')
  const a = fg[0].batchNo
  const b = fg.find((x) => x.batchNo !== a).batchNo
  await slowFirst(page, (url) => url.pathname === `/api/trace/${a}`)
  await page.goto('/quality-events?tab=recalls')
  await page.getByRole('button', { name: '发起召回' }).first().click()
  const d = dialog(page, '发起召回')
  const input = d.getByPlaceholder('如 A3-261103-01')
  await input.fill(a)
  await input.press('Tab')
  await sleep(300)
  await input.fill(b)
  await input.press('Tab')
  const impact = d.locator('.impact')
  await expect(impact).toContainText(b)
  await sleep(3000)
  await expect(impact).toContainText(b)
})

test('网络抖动：切换核对单据时，加载完之前不能扫码，也不会串单', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const orders = await api(page, '/mfg-orders')
  const details = []
  for (const o of orders.filter((x) => x.status === 'PLANNED' || x.status === 'ISSUED')) {
    const full = await api(page, `/mfg-orders/${o.id}`)
    const n = full.requirements.filter((q) => q.supplyMode === 'BRAND').flatMap((q) => q.picks).length
    details.push({ no: o.moNo, id: o.id, n })
  }
  const a = details.find((x) => x.n > 0)
  const b = details.find((x) => x.n !== a.n)
  expect(a && b).toBeTruthy()

  await page.goto('/scan')
  await page.getByRole('tab', { name: '发料核对' }).click()
  await slowFirst(page, (url) => url.pathname === `/api/mfg-orders/${a.id}`)
  const pick = page.locator('.pick .el-select')
  await pick.click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: a.no }).click()
  // 加载期间扫码枪的输入不能被拿去和上一张单比对
  await expect(page.getByPlaceholder('扫码枪对准标签，或输入批号后回车')).toBeDisabled()
  await pick.click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: b.no }).click()
  await sleep(3500)
  if (b.n) await expect(page.getByText(`应扫 ${b.n} 个批次`)).toBeVisible()
  else await expect(page.getByText(/应扫 \d+ 个批次/)).toHaveCount(0)
})

test('网络抖动：基础数据加载失败后，打开弹窗会重新加载', async ({ page }) => {
  await login(page, 'sales1')
  let first = true
  await page.route('**/api/warehouses', async (route) => {
    if (first) {
      first = false
      await route.fulfill({ status: 500, contentType: 'application/json', body: '{"message":"测试：加载失败"}' })
    } else await route.continue()
  })
  await page.goto('/returns')
  await toast(page, '测试：加载失败')
  await page.getByRole('button', { name: '登记退货' }).click()
  const wh = dialog(page, '登记退货').locator('.el-form-item').filter({ hasText: '入退货隔离区' }).locator('.el-select')
  await expect(wh).toContainText('退货')
})

test('网络抖动：写操作没收到响应时，提示先核对，不要直接重做', async ({ page }) => {
  await login(page, 'prod1')
  const batch = (await api(page, '/stock')).find((s) => s.itemType === 'FG').batchNo
  await page.goto('/qms')
  await page.getByRole('button', { name: '登记偏差' }).click()
  const d = dialog(page, '登记偏差')
  await page.locator('#dv-batch').fill(batch)
  await page.locator('#dv-title').fill('E2E 网络中断')
  await page.locator('#dv-desc').fill('没收到响应')
  await page.route('**/api/qms/deviations', (route) => (route.request().method() === 'POST' ? route.abort('connectionreset') : route.continue()))
  await d.getByRole('button', { name: '登记偏差' }).click()
  await toast(page, '操作可能已经完成')
})

test('升级后旧页面：页面文件下载失败会自动刷新一次', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/')
  await expect(page.getByRole('heading', { name: '总览' })).toBeVisible()
  let first = true
  await page.route(/views\/Stock\.vue/, async (route) => {
    if (first) {
      first = false
      await route.abort('failed')
    } else await route.continue()
  })
  await page.getByRole('link', { name: '库存', exact: true }).click()
  await expect(page).toHaveURL(/\/stock/)
  await expect(page.getByRole('heading', { name: /库存/ }).first()).toBeVisible()
})

test('升级后旧页面：一直下载不了时给出提示，不会反复刷新', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/')
  await expect(page.getByRole('heading', { name: '总览' })).toBeVisible()
  await page.route(/views\/Stock\.vue/, (route) => route.abort('failed'))
  await page.getByRole('link', { name: '库存', exact: true }).click()
  await toast(page, '页面加载失败')
})

test('网络抖动：可退批次加载完之前，确认退货按钮不能点', async ({ page }) => {
  await login(page, 'sales1')
  await slowFirst(page, '**/api/sales-returns/returnable**')
  await page.goto('/returns')
  await page.getByRole('button', { name: '登记退货' }).click()
  const d = dialog(page, '登记退货')
  await d.locator('.el-form-item').filter({ hasText: '客户' }).first().locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').first().click()
  const confirm = d.getByRole('button', { name: '确认退货入库' })
  await expect(confirm).toBeDisabled()
  await expect(confirm).toBeEnabled()
})

test('打印：追溯报告的容器不裁剪，客户多时不丢行；打印时间和提示正确', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const no = (await api(page, '/sales-orders')).find((s) => (s.allocations || []).length).allocations[0].batchNo
  await page.route(`**/api/trace/${no}`, async (route) => {
    const j = await (await route.fetch()).json()
    j.shipments = Array.from({ length: 120 }, (_, i) => ({ ...j.shipments[0], customerName: `客户${i + 1}`, soNo: `SO-${i + 1}` }))
    await route.fulfill({ json: j })
  })
  await page.goto(`/trace?no=${no}`)
  await expect(page.getByText('客户120', { exact: true })).toBeAttached()
  await page.emulateMedia({ media: 'print' })
  // PDF 里的文字这里读不出来，所以查原因：曾因外层 overflow: hidden，120 个客户只印出 98 个
  const clipped = await page.evaluate(() => {
    let el = [...document.querySelectorAll('.el-table__body tr')].find((r) => r.textContent.includes('客户1'))
    const bad = []
    while (el && el !== document.documentElement) {
      const st = getComputedStyle(el)
      if (st.overflowY === 'hidden' || st.overflowY === 'auto' || st.overflowY === 'scroll') bad.push(`${el.className} overflow=${st.overflowY}`)
      if (st.display === 'flex' || st.display === 'inline-block' || st.display === 'grid') bad.push(`${el.className} display=${st.display}`)
      el = el.parentElement
    }
    return bad
  })
  expect(clipped).toEqual([])
  // 按 Ctrl+P 不经过打印按钮，打印时间也不能是空的
  await expect(page.locator('.print-head')).toContainText(/打印时间 \d{4}-\d{2}-\d{2} \d{2}:\d{2}/)
  await expect(page.getByText('单个不超过 20 MB')).toBeHidden()
  await page.emulateMedia({ media: 'screen' })
})

test('打印：没有连字符的长批号在标签上完整换行，没有来源单位时不多一个点', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const no = '20260901001234567'
  await page.route(`**/api/scan/batches/${no}`, (route) => route.fulfill({ json: {
    batch: { batchNo: no, itemName: '烟酰胺精华液', itemCode: 'FG-001', mfgDate: '2026-09-01', expDate: '2029-09-01', partnerName: null, extBatchNo: 'SUP-1' }, warnings: []
  } }))
  await page.goto(`/labels?batches=${no}`)
  const bno = page.locator('.label .bno')
  await expect(bno).toHaveText(no)
  await page.emulateMedia({ media: 'print' })
  const fits = await bno.evaluate((el) => {
    const label = el.closest('.label').getBoundingClientRect()
    const r = document.createRange()
    r.selectNodeContents(el)
    return r.getBoundingClientRect().right <= label.right
  })
  expect(fits).toBe(true)
  await expect(page.locator('.label .src')).toHaveText('SUP-1')
  await page.emulateMedia({ media: 'screen' })
})

test('基础数据加载慢时，弹窗的默认仓库在加载完后补上', async ({ page }) => {
  await login(page, 'sales1')
  // 网络慢或服务器忙时，用户可能比基础数据先点开弹窗
  await page.route('**/api/warehouses', async (route) => {
    await new Promise((r) => setTimeout(r, 2500))
    await route.continue()
  })
  await page.goto('/returns')
  await page.getByRole('button', { name: '登记退货' }).click()
  const wh = dialog(page, '登记退货').locator('.el-form-item').filter({ hasText: '入退货隔离区' }).locator('.el-select')
  await expect(wh).toContainText('退货')
  // 等基础数据到了也不能被冲掉，再确认一次
  await page.waitForTimeout(500)
  await expect(wh).toContainText('退货')
})

test('登录后看到总览和各项待办', async ({ page }) => {
  await login(page, 'qa1')
  await expect(page.getByRole('heading', { name: '总览' })).toBeVisible()
  await expect(page.getByText('投诉处理中')).toBeVisible()
  // 默认只看自己岗位的，切到全部才看到销售、生产的待办
  await expect(page.locator('.list li').first()).toBeVisible()
  await expect(page.getByText('经销商订单待审核')).toHaveCount(0)
  await page.getByText(/^全部待办 \d+$/).click()
  await expect(page.getByText('受托厂已申报完工').or(page.getByText('经销商订单待审核')).first()).toBeVisible()
  // 管理员管所有岗位的，不区分
  await login(page, 'admin', 'Admin@123456')
  await expect(page.locator('.list li').first()).toBeVisible()
  await expect(page.getByText(/^我的待办/)).toHaveCount(0)
})

test('投产准备：下单时列出还缺什么，没完工的单子集中看，不能发料的不让发', async ({ page }) => {
  await login(page, 'prod1')
  await page.goto('/production')
  await page.getByRole('button', { name: '新建生产 / 委托单' }).click()
  const mo = dialog(page, '新建生产 / 委托单')
  const save = mo.getByRole('button', { name: '保存', exact: true })
  const choose = async (id, name) => {
    await mo.locator('.el-form-item').filter({ has: page.locator(id) }).locator('.el-select').click()
    await page.getByRole('option', { name }).click()
  }
  await choose('#mo-factory', /禾川生物/)
  await choose('#mo-fg', /FG-SER-001/)
  const box = mo.getByRole('region', { name: '投产准备' })
  await expect(box.getByText(/没准备好|都准备好了/)).toBeVisible()
  await expect(box).toContainText('没有覆盖这个成品的有效委托生产合同')
  await expect(save).toBeEnabled()
  await box.getByText(/^已就绪 \d+ 项$/).click()
  await expect(box.getByText(/^注册备案：/)).toBeVisible()
  await mo.getByRole('button', { name: '取消' }).click()

  await page.getByRole('tab', { name: '投产准备' }).click()
  const rows = page.locator('main .el-table__row:visible')
  await expect(rows.first()).toContainText('MO')
  await rows.first().locator('.el-table__expand-icon').click()
  await expect(page.locator('main').getByRole('region', { name: '投产准备' })).toBeVisible()
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await page.locator('main').evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])

  // 后端说会卡在下单的，保存按钮不能点
  await page.route('**/api/mfg-orders/readiness?**', async (route) => {
    const res = await route.fetch()
    const v = await res.json()
    v.gate = 'ORDER'
    v.gateLabel = '不能下单'
    Object.assign(v.checks.find((c) => c.key === 'FILING'), { ok: false, gate: 'ORDER', gateLabel: '不能下单', detail: '注册证已到期', owner: '质量', route: '/formulas?tab=filings' })
    await route.fulfill({ response: res, json: v })
  })
  await page.getByRole('button', { name: '新建生产 / 委托单' }).click()
  await choose('#mo-factory', /禾川生物/)
  await choose('#mo-fg', /FG-SER-001/)
  await expect(box).toContainText('注册证已到期')
  await expect(save).toBeDisabled()
})

test('质量检验员签批放行物料', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/quality')
  await page.getByRole('button', { name: '检验放行' }).first().click()
  const d = dialog(page, '物料检验放行')
  await d.getByPlaceholder('内部检验或供应商 COA 编号').fill('COA-E2E-001')
  await d.getByPlaceholder('例如：外观、气味、含量检测符合内控标准').fill('冒烟测试')
  await d.locator('input[type=password]').fill(DEMO)
  await d.getByRole('button', { name: '签批' }).click()
  await toast(page, '已放行')
})

test('受托厂在门户申报完工，品牌方按申报入库', async ({ page }) => {
  await login(page, 'oem1')
  await expect(page).toHaveURL(/\/portal\/oem/)
  const card = page.locator('section.order').filter({ hasText: '已发料' }).first()
  await card.locator('input[type=file]').setInputFiles(pdfFile('QC-OEM-E2E.pdf'))
  await toast(page, '已上传 QC-OEM-E2E.pdf')
  await card.getByRole('button', { name: '申报完工与出厂放行' }).click()
  const d = dialog(page, '完工与出厂放行申报')
  await d.locator('.el-form-item').filter({ hasText: '本厂成品批号' }).locator('input').fill('HC-E2E-01')
  await d.locator('.el-form-item').filter({ hasText: '出厂检验报告编号' }).locator('input').fill('QC-HC-E2E')
  await d.locator('.el-form-item').filter({ hasText: '质量放行人' }).locator('input').fill('禾川 QA')
  for (const input of await d.getByPlaceholder('原料批号').all()) await input.fill('EXT-E2E')
  await expect(d.getByLabel('审核人姓名')).toHaveValue('林清（示例）')
  await expect(d.locator('.el-form-item').filter({ hasText: '负责人审核日期' }).locator('input').first()).not.toHaveValue('')
  await d.locator('#rp-retain').fill('2')
  await d.getByText('本厂质量安全负责人已审核批准生产和质量记录').click()
  await d.getByText('本厂已完成出厂检验并合格').click()
  await d.getByRole('button', { name: '提交申报' }).click()
  await toast(page, '申报已提交')

  await login(page, 'prod1')
  await page.goto('/production')
  const row = page.locator('.el-table__row').filter({ hasText: '待品牌方确认' }).first()
  // 受托厂传的报告，品牌方在委托单明细里能看到
  await row.getByRole('button', { name: '明细' }).click()
  await expect(page.locator('.el-drawer .att a', { hasText: 'QC-OEM-E2E.pdf' })).toBeVisible()
  await page.locator('.el-drawer__close-btn').click()
  await row.getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, '完工入库')
  await expect(done.getByText('已按受托厂')).toBeVisible()
  await expect(page.locator('#cp-received')).toHaveValue('2998')
  await expect(page.locator('#cp-received-note')).toHaveValue('受托厂留样 2')
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '已入库')
})

test('经销商在门户下单，销售审核后按先到期先出发货', async ({ page }) => {
  await login(page, 'dealer1')
  await expect(page).toHaveURL(/\/portal\/dealer/)
  const row = page.locator('.el-table__row').filter({ hasText: '烟酰胺精华液' }).first()
  await row.locator('input').fill('10')
  await page.getByRole('button', { name: '提交订货单' }).click()
  await toast(page, '已提交')

  await login(page, 'sales1')
  await page.goto('/dealer-orders')
  await page.getByRole('button', { name: '审核发货' }).first().click()
  const d = dialog(page, '审核发货')
  await expect(d.getByText('可发').first()).toBeVisible()
  await d.getByRole('button', { name: '审核通过并出库' }).click()
  await toast(page, '已通过')
})

test('质量安全负责人从投诉发起召回', async ({ page }) => {
  await login(page, 'qso1')
  await page.goto('/quality-events')
  await page.locator('.el-table__row').filter({ hasText: '不良反应' }).first().getByRole('button', { name: '召回' }).click()
  const d = dialog(page, '发起召回')
  await expect(d.getByText('将冻结该批次')).toBeVisible()
  const quality = d.locator('.el-checkbox').filter({ hasText: '因产品质量问题召回' })
  const stop = d.locator('.el-checkbox').filter({ hasText: '停止这个产品的生产' })
  await expect(quality).toHaveClass(/is-checked/)
  await expect(stop).toHaveClass(/is-checked/)
  // 后面的用例还要给精华液下生产单、发料，这里不停产；停产和报告在空库走查和后端 RecallReportStopTest 里测
  await stop.click()
  await expect(stop).not.toHaveClass(/is-checked/)
  await d.locator('input[type=password]').fill(DEMO)
  await d.getByRole('button', { name: '签批发起召回' }).click()
  await toast(page, '已发起')
  await expect(page.locator('.el-drawer').getByText('发起时没有选择停止生产')).toBeVisible()
  await expect(page.locator('.el-drawer').getByText('未通知').first()).toBeVisible()
})

test('电商对接里能看到缺货失败的订单和原因', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/integration')
  const row = page.locator('.el-table__row').filter({ hasText: 'TM-DEMO-0001' })
  await expect(row.getByText('出库失败')).toBeVisible()
  await expect(row.getByText('库存不足')).toBeVisible()
})

test('经营看板和补货建议能打开并算出结果', async ({ page }) => {
  await login(page, 'prod1')
  await page.goto('/analytics')
  await expect(page.getByText('成品库存效期分布')).toBeVisible()
  await expect(page.getByText('呆滞库存')).toBeVisible()
  await expect(page.getByText('库存金额', { exact: true })).toBeVisible()
  await page.goto('/master')
  await page.getByRole('tab', { name: 'BOM' }).click()
  await expect(page.getByText('物料成本').first()).toBeVisible()
  await expect(page.getByText('0.00003 kg')).toBeVisible()
  await page.goto('/planning')
  await expect(page.locator('.el-table__row').filter({ hasText: '烟酰胺精华液' }).first()).toBeVisible()
  await page.locator('.el-table__row').filter({ hasText: '角鲨烷修护面霜' }).first().locator('.el-checkbox').click()
  await page.locator('.el-table__row').filter({ hasText: '角鲨烷修护面霜' }).first().locator('.el-input-number input').fill('8000')
  await page.getByRole('button', { name: '计算物料需求' }).click()
  await expect(page.getByText('品牌供料物料需求')).toBeVisible()
  await expect(page.locator('.el-table__row').filter({ hasText: '角鲨烷' }).first()).toBeVisible()
})

test('采购周期和起订量：登记、下单提醒，补货建议按起订量取整并算最快到货', async ({ page }) => {
  const day = (n) => new Date(Date.now() + (n * 24 + 8) * 3600 * 1000).toISOString().slice(0, 10)
  await login(page, 'purchase1')
  await page.goto('/purchase?tab=terms')
  const row = (name, partner) => page.locator('.el-table__row').filter({ hasText: name }).filter({ hasText: partner })
  const bottle = row('30ml 滴管精华瓶', '明瓶包装')
  await expect(bottle).toContainText('25 天')
  await expect(bottle).toContainText('5,000 个')

  // 没登记过的来源也列出来，登记后留在列表里
  await page.getByRole('button', { name: '登记周期和起订量' }).click()
  const pick = dialog(page, '登记周期和起订量')
  await pick.locator('.el-form-item').filter({ hasText: '供应商或生产方' }).locator('.el-select').click()
  await page.getByRole('option', { name: /明瓶包装/ }).click()
  await pick.locator('.el-form-item').filter({ hasText: '物料' }).locator('.el-select').click()
  await page.getByRole('option', { name: /精华彩盒/ }).click()
  // 选到近一年有到货的来源，弹窗换成这个来源的实际到货情况
  const dlg = dialog(page, '周期和起订量：精华彩盒')
  await dlg.getByRole('button', { name: '保存登记' }).click()
  await toast(page, '至少填一项')
  await dlg.locator('#st-lead').fill('12')
  await dlg.locator('#st-min').fill('2000')
  await dlg.locator('#st-multiple').fill('400')
  await dlg.getByRole('button', { name: '保存登记' }).click()
  await toast(page, '周期和起订量已登记')
  await expect(row('精华彩盒', '明瓶包装')).toContainText('2,000 个')

  // 下单：不合起订量只提醒，期望到货日留空时按最长的周期填
  await page.getByRole('button', { name: '新建采购单' }).click()
  const po = dialog(page, '新建采购单')
  await po.locator('.el-form-item').filter({ hasText: '供应商' }).first().locator('.el-select').click()
  await page.getByRole('option', { name: /明瓶包装/ }).click()
  await po.locator('.line-row .el-select').first().click()
  await page.getByRole('option', { name: /精华彩盒/ }).click()
  await po.locator('#po-qty-0').fill('500')
  await page.keyboard.press('Tab')
  await expect(po).toContainText('低于起订量 2,000 个，不是 400 个的整数倍')
  await expect(po).toContainText(`采购周期 12 天，留空时按 ${day(12)} 算`)
  await po.getByRole('button', { name: '取消' }).click()

  // 生产部只能登记生产方的
  await login(page, 'prod1')
  await page.goto('/purchase?tab=terms')
  await expect(row('烟酰胺精华液', '禾川').getByRole('button', { name: /修改/ })).toBeVisible()
  await expect(row('30ml 滴管精华瓶', '明瓶包装').getByRole('button')).toHaveCount(0)

  await page.goto('/planning')
  const serum = page.locator('.el-table__row').filter({ hasText: '烟酰胺精华液' }).first()
  await expect(serum).toContainText(/按登记|生产 20/)
  if (await serum.locator('.el-checkbox.is-checked').count() === 0) await serum.locator('.el-checkbox').click()
  await serum.locator('.el-input-number input').fill('20500')
  await page.keyboard.press('Tab')
  await expect(serum).toContainText('不是 1,000 瓶的整数倍')
  await serum.locator('.el-input-number input').fill('30000')
  await page.getByRole('button', { name: '计算物料需求' }).click()
  const box = page.locator('.el-table__row').filter({ hasText: 'PK-BOX-002' })
  await expect(box).toContainText(day(12))
  const suggested = Number(await box.locator('.el-input-number input').inputValue())
  expect(suggested).toBeGreaterThanOrEqual(2000)
  expect(suggested % 400).toBe(0)
  await box.locator('.el-input-number input').fill('100')
  await page.keyboard.press('Tab')
  await expect(box).toContainText('低于起订量 2,000 个')
})

test('消费者扫码无需登录，召回中的批次提示停止使用', async ({ page }) => {
  await login(page, 'qa1')
  // 示例数据给第一批精华液生成了码；前面的用例已对这批发起召回
  const code = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}` }
    const batches = await fetch('/api/serials/batches', { headers: h }).then((r) => r.json())
    const b = batches.find((x) => x.generated > 0)
    const csv = await fetch(`/api/serials/batches/${b.batchId}/export`, { headers: h }).then((r) => r.text())
    return csv.split('\r\n')[1].split(',')[1]
  })
  await page.evaluate(() => localStorage.clear())
  await page.goto(`/v/${code}`)
  await expect(page.getByRole('heading', { name: '该批次已暂停销售' })).toBeVisible()
  await page.goto('/v/0000-0000-0000')
  await expect(page.getByRole('heading', { name: '未查到此防伪码' })).toBeVisible()
})

test('从库存勾选批次打印带二维码的标签', async ({ page }) => {
  await login(page, 'prod1')
  await page.goto('/stock')
  const row = page.locator('.el-table__row').first()
  await row.locator('.el-checkbox').click()
  await page.getByRole('button', { name: '打印标签（1）' }).click()
  await expect(page).toHaveURL(/\/labels\?batches=/)
  await expect(page.locator('.label svg')).toBeVisible()
  const no = new URL(page.url()).searchParams.get('batches')
  await expect(page.locator('.label .bno')).toHaveText(no)
  await page.getByText('A4 纸').click()
  await page.locator('.el-input-number input').fill('3')
  await page.locator('.el-input-number input').blur()
  await expect(page.locator('.label')).toHaveCount(3)
})

test('发料扫码核对：扫错批次当场拦下，结果记入审计', async ({ page }) => {
  await login(page, 'prod1')
  const fgBatch = (await api(page, '/stock')).find((s) => s.itemType === 'FG').batchNo
  await page.goto('/scan')
  await page.getByRole('tab', { name: '发料核对' }).click()
  await page.locator('.pick .el-select').click()
  await page.locator('.el-select-dropdown__item:visible').first().click()
  const expected = await page.locator('.el-table__row .mono').first().innerText()

  const scan = async (no) => {
    await page.getByPlaceholder('扫码枪对准标签').fill(no)
    await page.getByPlaceholder('扫码枪对准标签').press('Enter')
  }
  await scan(expected)
  await expect(page.locator('.flash')).toContainText(`${expected} 一致`)
  await scan(fgBatch)
  await expect(page.locator('.flash.bad')).toContainText('不是本单的批次')
  await scan('NO-SUCH-BATCH')
  await expect(page.locator('.flash.bad')).toContainText('查不到批号')

  await page.getByRole('button', { name: '提交核对结果' }).click()
  await toast(page, `扫错 ${fgBatch}`)

  await login(page, 'admin', 'Admin@123456')
  await page.goto('/audit')
  await expect(page.getByText('发料扫码核对').first()).toBeVisible()
})

test('附件：上传、下载、拦截假文件，只读账号不能上传', async ({ page }) => {
  await login(page, 'qa1')
  const batch = (await api(page, '/stock'))[0].batchNo
  const openTrace = async () => {
    await page.goto('/trace')
    await page.locator('#trace-no').fill(batch)
    await page.getByRole('button', { name: '追溯' }).click()
    await expect(page.locator('.att').first()).toBeVisible()
  }
  await openTrace()
  const input = page.locator('.att input[type=file]').first()

  await input.setInputFiles({ name: 'fake.pdf', mimeType: 'application/pdf', buffer: Buffer.from('这不是 PDF') })
  await toast(page, '和扩展名 .pdf 不符')

  await input.setInputFiles(pdfFile('COA-E2E.pdf'))
  await toast(page, '已上传 COA-E2E.pdf')
  const link = page.locator('.att a', { hasText: 'COA-E2E.pdf' })
  await expect(link).toBeVisible()

  const [download] = await Promise.all([page.waitForEvent('download'), link.click()])
  expect(download.suggestedFilename()).toBe('COA-E2E.pdf')

  // 下载被拒时（文件被改动）要显示后端的中文原因，不是笼统的“请求失败”
  await page.route('**/api/attachments/*/download', (r) => r.fulfill({
    status: 400, contentType: 'application/json', body: JSON.stringify({ message: '附件校验不一致，已拒绝下载' })
  }))
  await link.click()
  await toast(page, '附件校验不一致')
  await page.unroute('**/api/attachments/*/download')

  await login(page, 'viewer1')
  await openTrace()
  await expect(page.locator('.att a', { hasText: 'COA-E2E.pdf' })).toBeVisible()
  await expect(page.getByRole('button', { name: '上传附件' })).toHaveCount(0)
})

test('配方变更：备案没完成不能生效，完成后质量安全负责人签批', async ({ page }) => {
  await login(page, 'qso1')
  await page.goto('/formulas')
  await expect(page.getByText('透明质酸钠').first()).toBeVisible()
  await expect(page.getByText('需要先完成这个版本的备案')).toBeVisible()
  const signDialog = dialog(page, '签批生效')
  const approve = async () => {
    await page.getByRole('button', { name: '签批生效' }).first().click()
    await signDialog.locator('#sg-pwd').fill(DEMO)
    await signDialog.getByRole('button', { name: '签批生效' }).click()
  }
  await approve()
  await toast(page, '请先在“备案登记”完成')
  await signDialog.getByRole('button', { name: '取消' }).click()

  await page.getByRole('tab', { name: '备案登记' }).click()
  await page.locator('.el-table__row').filter({ hasText: '已提交' }).first().getByRole('button', { name: '登记完成' }).click()
  await page.locator('#fc-no').fill('E2E-备案-002')
  await dialog(page, '备案完成').getByRole('button', { name: '登记完成' }).click()
  await toast(page, '备案已完成')

  await page.getByRole('tab', { name: /配方版本/ }).click()
  await expect(page.getByText('备案已完成：')).toBeVisible()
  await approve()
  await toast(page, 'V2 已生效')
  await expect(page.getByText('生效中').first()).toBeVisible()
})

test('销售和只读账号看不到配方和用量，页面照常打开', async ({ page }) => {
  for (const u of ['sales1', 'viewer1']) {
    await login(page, u)
    await page.goto('/formulas')
    await expect(page.getByText('配方和用量不对销售和只读账号开放').first()).toBeVisible()
    await expect(page.locator('.ver').first()).toBeVisible()
    await expect(page.getByText('配方明细')).toHaveCount(0)
    await expect(page.getByRole('tab', { name: '原料反查' })).toHaveCount(0)
    await page.goto('/planning')
    await expect(page.getByRole('tab', { name: '成品补货与 MRP' })).toBeVisible()
    await expect(page.getByRole('tab', { name: /齐套预检/ })).toHaveCount(0)
    await page.goto('/production')
    await page.locator('.el-table__row').first().getByRole('button', { name: /明细|详情/ }).click()
    await expect(page.getByText('物料需求和领料数量不对销售和只读账号开放')).toBeVisible()
    await expect(page.locator('.el-message--error')).toHaveCount(0)
  }
})

test('备案资料：送审、退回整改、审核通过才能登记提交；年度报告审核后登记', async ({ page }) => {
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => {
      const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)
    })
  }
  await login(page, 'qa1')
  await page.goto('/formulas?tab=filings')
  // 主数据带出来的备案没有日期，补登后才能判断年度报告
  const old = page.locator('.el-table__row').filter({ hasText: '示例备案编号-0002' })
  await old.getByRole('button', { name: '补登日期' }).click()
  const fill = dialog(page, '补登类型和日期')
  await fill.locator('.el-form-item').filter({ hasText: '完成日期' }).locator('input').fill('2024-05-20')
  await page.keyboard.press('Enter')
  await fill.getByRole('button', { name: '补登日期' }).click()
  await toast(page, '类型和日期已登记')
  await expect(old).toContainText('2024-05-20')
  await page.getByRole('button', { name: '备案资料送审' }).click()
  const fl = dialog(page, '备案资料送审')
  await fl.locator('.el-select').first().click()
  await page.getByRole('option', { name: /FG-CRM-002/ }).click()
  await fl.locator('.el-form-item').filter({ hasText: '申请类别' }).locator('.el-select').click()
  await page.getByRole('option', { name: '变更' }).click()
  await fl.locator('.el-form-item').filter({ hasText: '变更哪些事项' }).locator('.el-select').click()
  await page.getByRole('option', { name: '标签样稿' }).click()
  await page.keyboard.press('Escape')
  await expect(fl).toContainText('第四十四条')
  await fl.getByLabel('标签样稿从什么改成什么').fill('E2E 成分表重新排序')
  expect(await axe(fl)).toEqual([])
  await fl.getByRole('button', { name: '送质量安全负责人审核' }).click()
  await toast(page, '备案资料已送审')
  const row = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' }).filter({ hasText: '变更' }).first()
  await expect(row).toContainText('待审核')

  const dt = page.getByRole('dialog', { name: /^备案资料：/ })
  const review = async (fix) => {
    await login(page, 'qso1')
    await page.goto('/formulas?tab=filings')
    await row.getByRole('button', { name: '审核' }).click()
    await expect(dt).toContainText('微生物与理化检验：没有登记报告')
    for (const g of await dt.getByRole('radiogroup').all()) await g.locator('.el-radio-button').filter({ hasText: '符合' }).click()
    if (fix) {
      await dt.getByRole('radiogroup', { name: '产品标签审核结果' }).locator('.el-radio-button').filter({ hasText: '要整改' }).click()
      await dt.getByLabel('产品标签说明').fill('E2E 成分表顺序不对')
      expect(await axe(dt)).toEqual([])
    }
    await dt.locator('#fr-pwd').fill(DEMO)
    await dt.getByRole('button', { name: fix ? '签批退回整改' : '签批审核通过' }).click()
    await toast(page, fix ? '已退回整改' : '审核通过')
  }
  await review(true)
  await login(page, 'qa1')
  await page.goto('/formulas?tab=filings')
  await row.getByRole('button', { name: '整改' }).click()
  await expect(dt).toContainText('E2E 成分表顺序不对')
  await dt.locator('input[type=file]').setInputFiles(pdfFile('备案资料-E2E.pdf'))
  await toast(page, '已上传 备案资料-E2E.pdf')
  await dt.locator('#fr-fix').fill('E2E 已按含量重排')
  await dt.getByRole('button', { name: '整改完成，重新送审' }).click()
  await toast(page, '已重新送审')
  await review(false)
  await dt.getByRole('button', { name: '登记已提交' }).click()
  await toast(page, '已登记提交')
  await expect(row).toContainText('已提交')

  // 年度报告：质量检验登记，质量安全负责人审核后登记提交
  await login(page, 'qa1')
  await page.goto('/formulas?tab=annual')
  await expect(page.locator('.annual .due')).toContainText('角鲨烷修护面霜')
  await page.getByRole('button', { name: '登记年度报告' }).click()
  const cr = dialog(page, '登记年度报告')
  await cr.locator('.el-select').first().click()
  await page.getByRole('option', { name: /FG-SER-001/ }).click()
  await expect(cr).toContainText('系统参考')
  await cr.locator('#ar-production').fill('E2E 上年生产情况')
  await cr.locator('#ar-compliance').fill('E2E 符合')
  expect(await axe(cr)).toEqual([])
  await cr.getByRole('button', { name: '送质量安全负责人审核' }).click()
  await toast(page, '年度报告已送审')
  await login(page, 'qso1')
  await page.goto('/formulas?tab=annual')
  const ar = page.locator('.el-table__row').filter({ hasText: 'FG-SER-001' }).filter({ hasText: '待审核' })
  await ar.getByRole('button', { name: '详情' }).click()
  const ad = page.getByRole('dialog', { name: /年度报告：/ })
  for (const g of await ad.getByRole('radiogroup').all()) await g.locator('.el-radio-button').filter({ hasText: '符合' }).click()
  await ad.locator('#fr-pwd').fill(DEMO)
  await ad.getByRole('button', { name: '签批审核通过' }).click()
  await toast(page, '审核通过')
  await ad.getByRole('button', { name: '登记已提交' }).click()
  await toast(page, '已登记提交')
  await ad.getByRole('button', { name: '关闭', exact: true }).click()
  expect(await axe(page.locator('main'))).toEqual([])
})

test('备案的生产企业：补登后下单能核对，加生产企业走变更，注销要签批', async ({ page }) => {
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const dt = page.getByRole('dialog', { name: /^备案资料：/ })
  const row = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' }).filter({ hasText: '现行' })
  await login(page, 'qso1')
  await page.goto('/formulas?tab=filings')
  await expect(row).toContainText('还没有登记')
  await row.getByRole('button', { name: '详情' }).click()
  await dt.getByRole('button', { name: '补登生产企业' }).click()
  await dt.locator('.el-form-item').filter({ hasText: '备案凭证上的全部生产企业' }).locator('.el-select').click()
  await page.getByRole('option', { name: /自有工厂/ }).click()
  await page.keyboard.press('Escape')
  await dt.locator('.el-form-item').filter({ hasText: '依据' }).locator('input').last().fill('E2E 按备案凭证核对')
  await dt.locator('#fk-pwd-factories').fill(DEMO)
  expect(await axe(dt)).toEqual([])
  await dt.getByRole('button', { name: '签批登记生产企业' }).click()
  await toast(page, '生产企业已登记')
  await expect(row).toContainText('自有工厂')

  // 注销只看表单，不真的注销示例成品
  await dt.getByRole('button', { name: '注销这个注册备案' }).click()
  await expect(dt).toContainText('不能再下单、发料和上市放行')
  expect(await axe(dt)).toEqual([])
  await dt.getByRole('button', { name: '签批注销' }).click()
  await toast(page, '请选择注销原因')

  // 没填报的受托厂：投产准备写明上市放行会被拦
  const ids = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}` }
    const [items, partners] = await Promise.all(['/api/items', '/api/partners'].map((u) => fetch(u, { headers: h }).then((r) => r.json())))
    return { fg: items.find((i) => i.code === 'FG-CRM-002').id, oem: partners.find((p) => p.code === 'OEM-A3').id }
  })
  const view = await api(page, `/mfg-orders/readiness?factoryId=${ids.oem}&fgItemId=${ids.fg}`)
  expect(view.checks.find((c) => c.key === 'FILING_FACTORY')).toMatchObject({ ok: false, gate: 'RELEASE' })

  // 加一家走变更：选了生产企业事项才出现生产企业一栏，现行的先带出来
  await login(page, 'qa1')
  await page.goto('/formulas?tab=filings')
  await page.getByRole('button', { name: '备案资料送审' }).click()
  const fl = dialog(page, '备案资料送审')
  await fl.locator('.el-select').first().click()
  await page.getByRole('option', { name: /FG-CRM-002/ }).click()
  await expect(fl).toContainText('填报的生产企业：')
  await fl.locator('.el-form-item').filter({ hasText: '申请类别' }).locator('.el-select').click()
  await page.getByRole('option', { name: '变更', exact: true }).click()
  await fl.locator('.el-form-item').filter({ hasText: '变更哪些事项' }).locator('.el-select').click()
  await page.getByRole('option', { name: '生产企业、生产场地' }).click()
  await page.keyboard.press('Escape')
  await fl.getByLabel('生产企业、生产场地从什么改成什么').fill('E2E 增加禾川')
  const all = fl.locator('.el-form-item').filter({ hasText: '变更后的全部生产企业' })
  await expect(all).toContainText('自有工厂')
  await all.locator('.el-select').click()
  await page.getByRole('option', { name: /禾川/ }).click()
  await page.keyboard.press('Escape')
  await fl.getByRole('button', { name: '送质量安全负责人审核' }).click()
  await toast(page, '备案资料已送审')
  const moving = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' }).filter({ hasText: '生产企业、生产场地' })
  await expect(moving).toContainText('禾川')
  await moving.getByRole('button', { name: '撤回' }).click()
  await page.locator('.el-message-box input').fill('E2E 撤回')
  await page.locator('.el-message-box').getByRole('button', { name: '撤回' }).click()
  await toast(page, '已撤回')
})

test('生产一致性审核：送审，不一致生成偏差，重新审核一致', async ({ page }) => {
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const pane = page.locator('.consistency')
  const record = pane.locator('.el-card').last().locator('.el-table__row').filter({ hasText: 'FG-CRM-002' }).first()
  const dt = page.getByRole('dialog', { name: /^一致性审核：/ })
  const submit = async () => {
    await login(page, 'qa1')
    await page.goto('/formulas?tab=consistency')
    await pane.getByRole('button', { name: /^送审 FG-CRM-002 自有工厂/ }).click()
    const cr = dialog(page, '一致性审核送审')
    await cr.locator('#cs-basis').fill('E2E 面霜工艺规程 第 1 版')
    expect(await axe(cr)).toEqual([])
    await cr.getByRole('button', { name: '送质量安全负责人审核' }).click()
    await toast(page, '已送审')
    await expect(dt).toContainText('等质量安全负责人审核')
  }
  const review = async (bad) => {
    await login(page, 'qso1')
    await page.goto('/formulas?tab=consistency')
    await record.getByRole('button', { name: '审核' }).click()
    await expect(dt).toContainText('送审时写明的工艺依据：E2E 面霜工艺规程 第 1 版')
    for (const g of await dt.getByRole('radiogroup').all()) await g.getByText('一致', { exact: true }).click()
    if (bad) {
      await dt.getByRole('radiogroup', { name: '产品标签审核结果' }).getByText('不一致', { exact: true }).click()
      await dt.getByLabel('产品标签说明').fill('E2E 标签成分表是旧版')
      await dt.locator('#cs-measures').fill('E2E 暂停投产')
      expect(await axe(dt)).toEqual([])
    }
    await dt.locator('#cs-pwd').fill(DEMO)
    await dt.getByRole('button', { name: bad ? '签批不一致' : '签批审核一致' }).click()
  }
  await submit()
  await review(true)
  await toast(page, '已签批不一致')
  await expect(dt).toContainText('已生成重大偏差')
  await expect(dt).toContainText('E2E 标签成分表是旧版')
  await submit()
  await review(false)
  await toast(page, '审核一致，已签批')
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(record).toContainText('一致')
  expect(await axe(page.locator('main'))).toEqual([])
  await page.setViewportSize({ width: 390, height: 844 })
  await record.getByRole('button', { name: '详情' }).click()
  await expect(dt).toContainText('E2E 面霜工艺规程')
})

test('偏差：CAPA 验证有效后才能关闭，完成人不能验证自己的', async ({ page }) => {
  await login(page, 'prod1')
  const batch = (await api(page, '/stock')).find((s) => s.itemType === 'FG').batchNo
  await page.goto('/qms')
  await page.getByRole('button', { name: '登记偏差' }).click()
  const d = dialog(page, '登记偏差')
  await d.locator('.el-form-item').filter({ hasText: '等级' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '重大偏差' }).click()
  await page.locator('#dv-batch').fill(batch)
  await page.locator('#dv-title').fill('E2E 灌装量偏低')
  await page.locator('#dv-desc').fill('抽检发现装量偏低')
  await d.getByRole('button', { name: '登记偏差' }).click()
  await toast(page, '偏差已登记')
  // 生产岗位不能调查和关闭
  const row = page.locator('.el-table__row').filter({ hasText: 'E2E 灌装量偏低' })
  await expect(row.getByRole('button', { name: '关闭' })).toHaveCount(0)

  await login(page, 'qa1')
  await page.goto('/qms')
  await row.getByRole('button', { name: '调查' }).click()
  await page.locator('.el-message-box textarea').fill('灌装头磨损')
  await page.getByRole('button', { name: '保存调查结果' }).click()
  await toast(page, '调查结果已保存')
  await row.getByRole('button', { name: '加 CAPA' }).click()
  await page.locator('#cp-owner').fill('设备主管')
  await page.locator('#cp-desc').fill('E2E 更换灌装头')
  await dialog(page, '添加 CAPA').getByRole('button', { name: '添加 CAPA' }).click()
  await toast(page, 'CAPA 已添加')

  const close = async () => {
    await row.getByRole('button', { name: '关闭' }).click()
    await page.locator('#cd-conclusion').fill('复检合格')
    await page.locator('#cd-pwd').fill(DEMO)
    await dialog(page, '关闭偏差').getByRole('button', { name: '签批关闭' }).click()
  }
  await close()
  await toast(page, '还有 CAPA 没有验证完成')
  await dialog(page, '关闭偏差').getByRole('button', { name: '取消' }).click()

  await login(page, 'prod1')
  await page.goto('/qms?tab=capas')
  const capa = page.locator('.el-table__row').filter({ hasText: 'E2E 更换灌装头' })
  await capa.getByRole('button', { name: '登记完成' }).click()
  await page.locator('.el-message-box input').fill('已更换')
  await page.locator('.el-message-box').getByRole('button', { name: '登记完成' }).click()
  await toast(page, '等待质量人员验证')

  await login(page, 'qa1')
  await page.goto('/qms?tab=capas')
  await capa.getByRole('button', { name: '验证' }).click()
  await page.locator('#vf-note').fill('连续三批合格')
  await page.locator('#vf-pwd').fill(DEMO)
  await dialog(page, '验证').getByRole('button', { name: '签批验证结论' }).click()
  await toast(page, '已验证有效')

  await page.goto('/qms')
  await close()
  await toast(page, '偏差已关闭')
})

test('自产批生产记录：清场、复核、过程检验超限生成偏差，做完才能入库', async ({ page }) => {
  test.setTimeout(90_000)
  const openDetail = async () => {
    await page.goto('/production')
    await page.locator('.el-table__row').filter({ hasText: '角鲨烷修护面霜' }).filter({ hasText: '已发料' }).getByRole('button', { name: '明细' }).click()
    await expect(page.locator('.el-drawer').getByText('批生产记录').first()).toBeVisible()
  }
  const drawer = page.locator('.el-drawer')
  const step = (name) => drawer.locator('.stp').filter({ hasText: name })
  const clearance = async (name) => {
    await drawer.locator('.clr').filter({ hasText: name }).getByRole('button', { name: '确认清场' }).click()
    const d = dialog(page, name + '确认')
    if (name === '开工前清场') {
      await d.locator('.el-select').click()
      await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '2 号车间' }).click()
    } else await expect(d).toContainText('2 号车间')
    for (const box of await d.locator('.el-checkbox').all()) await box.click()
    await page.locator('#cl-pwd').fill(DEMO)
    await d.getByRole('button', { name: '签批确认清场' }).click()
    await toast(page, '清场已确认')
    await expect(drawer.locator('.clr.done').filter({ hasText: name })).toBeVisible()
  }
  const run = async (name, value, note, equip) => {
    await step(name).getByRole('button', { name: '执行' }).click()
    if (value != null) await page.locator('#st-value').fill(String(value))
    if (equip) {
      await page.locator('.el-dialog').filter({ hasText: name }).locator('.el-select').first().click()
      await page.locator('.el-select-dropdown__item:visible').filter({ hasText: equip }).click()
    }
    if (note) await page.locator('#st-note').fill(note)
    await page.locator('.el-dialog').filter({ hasText: name }).getByRole('button', { name: '提交工序记录' }).click()
  }
  const review = async (name) => {
    await step(name).getByRole('button', { name: '复核' }).click()
    await page.locator('#rv-pwd').fill(DEMO)
    await page.locator('.el-dialog').filter({ hasText: name }).getByRole('button', { name: '签批复核' }).click()
    await toast(page, '已复核')
  }

  await login(page, 'prod1')
  await page.goto('/production')
  await page.locator('.el-table__row').filter({ hasText: '角鲨烷修护面霜' }).getByRole('button', { name: '发料' }).click()
  await page.getByRole('button', { name: '确认发料' }).click()
  await toast(page, '已按先到期先出发料')

  await openDetail()
  await expect(drawer.getByText('版工艺路线生成')).toBeVisible()
  await expect(step('称量投料').getByRole('button', { name: '执行' })).toBeDisabled()
  await clearance('开工前清场')
  await run('称量投料')
  await toast(page, '工序已记录')

  await login(page, 'qa1')
  await openDetail()
  await review('称量投料')

  await login(page, 'prod1')
  await openDetail()
  await run('乳化', 85, '温控失灵，已停机调整', 'EQ-EM-01')
  await toast(page, '已记录并生成偏差')
  await expect(step('乳化').getByText('超限')).toBeVisible()
  await expect(step('乳化').getByText('关闭前这批不能上市放行')).toBeVisible()
  await run('冷却', 6.2)
  await run('灌装', 50.5, null, 'EQ-FL-01')
  await expect(step('灌装').getByText('已执行')).toBeVisible()

  // 记录没做完不能入库：页面列出缺什么
  await expect(drawer.getByText('关键工序“灌装”未复核')).toBeVisible()

  await login(page, 'qa1')
  await openDetail()
  await review('灌装')

  await login(page, 'prod1')
  await openDetail()
  await run('包装贴标')
  await expect(step('包装贴标').getByText('已执行')).toBeVisible()
  await clearance('完工后清场')
  await expect(drawer.getByText('完工入库前还需要完成')).toHaveCount(0)

  await page.goto('/production')
  await page.locator('.el-table__row').filter({ hasText: '角鲨烷修护面霜' }).filter({ hasText: '已发料' }).getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, '完工入库')
  await done.locator('#cp-qty').fill('7999')
  await done.locator('#cp-qty').press('Tab')
  await expect(done.locator('#cp-received')).toHaveValue('7999')
  await done.locator('#cp-qty').fill('8000')
  await done.locator('#cp-qty').press('Tab')
  await expect(done.locator('#cp-received')).toHaveValue('8000')
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '已入库')

  // 偏差已挂到成品批次
  await page.goto('/qms')
  await expect(page.locator('.el-table__row').filter({ hasText: '乳化温度 超限' }).locator('.mono').first()).toBeVisible()
})

test('报表导出 Excel 并写审计，消息提醒页只显示渠道状态', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/stock')
  const [xlsx] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: '导出 Excel' }).click()])
  expect(xlsx.suggestedFilename()).toMatch(/^库存明细-.*\.xlsx$/)
  await page.goto('/audit')
  await expect(page.getByText('导出报表').first()).toBeVisible()

  // 已有备案记录的成品，主数据里不能直接改编号
  await page.goto('/master')
  await page.locator('.el-table__row').filter({ hasText: 'FG-SER-001' }).getByRole('button', { name: '编辑' }).click()
  await expect(page.locator('#it-filing')).toBeDisabled()
  await expect(page.getByText('登记新的备案')).toBeVisible()

  await page.goto('/notifications')
  await expect(page.getByText('未配置').first()).toBeVisible()
  await expect(page.getByRole('button', { name: '立即发送一次' })).toBeDisabled()
  await expect(page.locator('.el-table__row').first()).toBeVisible()

  await login(page, 'prod1')
  await page.goto('/notifications')
  await expect(page).not.toHaveURL(/notifications/)
})

test('开错的单据可以取消：生产单退回物料，采购单关闭后不能再收货', async ({ page }) => {
  await login(page, 'prod1')
  const warehouses = await api(page, '/warehouses')
  const mainWarehouse = warehouses.find((w) => w.code === 'WH-MAIN').id
  const oemWarehouse = warehouses.find((w) => w.code === 'WH-A3').id
  const before = await api(page, '/stock')
  const created = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const j = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const fg = (await j('/items')).find((i) => i.code === 'FG-SER-001')
    const oem = (await j('/partners')).find((p) => p.kind === 'OEM')
    const mo = await fetch('/api/mfg-orders', { method: 'POST', headers: h, body: JSON.stringify({ factoryId: oem.id, fgItemId: fg.id, plannedQty: 10 }) }).then((r) => r.json())
    await fetch(`/api/mfg-orders/${mo.id}/issue`, { method: 'POST', headers: h })
    return mo.moNo
  })
  const onHand = (rows, warehouseId) => rows
    .filter((s) => s.itemCode === 'PK-BTL-001' && s.warehouseId === warehouseId)
    .reduce((sum, s) => sum + Number(s.qty), 0)
  const issued = await api(page, '/stock')
  expect(onHand(issued, mainWarehouse)).toBe(onHand(before, mainWarehouse) - 10)
  expect(onHand(issued, oemWarehouse)).toBe(onHand(before, oemWarehouse) + 10)

  await page.goto('/production')
  const row = page.locator('.el-table__row').filter({ hasText: created })
  await row.getByRole('button', { name: '取消' }).click()
  await page.locator('.el-message-box input').fill('E2E 开错单')
  await page.getByRole('button', { name: '退回物料并取消' }).click()
  await toast(page, '已取消，物料已退回')
  await expect(row.getByText('已取消')).toBeVisible()
  await expect(row.getByText('E2E 开错单')).toBeVisible()
  await expect(row.getByRole('button', { name: '发料' })).toHaveCount(0)
  const cancelled = await api(page, '/stock')
  expect(onHand(cancelled, mainWarehouse)).toBe(onHand(before, mainWarehouse))
  expect(onHand(cancelled, oemWarehouse)).toBe(onHand(before, oemWarehouse))

  await login(page, 'purchase1')
  await page.goto('/purchase')
  const po = page.locator('.el-table__row').filter({ hasText: '部分收货' }).first()
  await po.getByRole('button', { name: '关闭' }).click()
  await page.locator('.el-message-box input').fill('E2E 供应商停产')
  await page.getByRole('button', { name: '关闭采购单' }).click()
  await toast(page, '已关闭')
  const closed = page.locator('.el-table__row').filter({ hasText: 'E2E 供应商停产' })
  await expect(closed.getByText('已关闭')).toBeVisible()
  await expect(closed.getByRole('button', { name: '收货' })).toHaveCount(0)
})

test('催货看板可对采购单列表未加载的订单收货', async ({ page }) => {
  await login(page, 'purchase1')
  const [order] = await api(page, '/purchase-orders/expedite')
  expect(order?.poId).toBeTruthy()
  await page.route('**/api/purchase-orders', (route) => route.fulfill({ json: [] }))

  await page.goto('/purchase')
  await page.getByRole('tab', { name: /^在途催货看板/ }).click()
  const row = page.getByRole('row').filter({ hasText: order.poNo }).first()
  await row.getByRole('button', { name: '收货', exact: true }).click()
  await expect(page.getByRole('dialog', { name: `收货：${order.poNo}` })).toBeVisible()
})

test('审计日志按日期查询，补货建议显示预测', async ({ page }) => {
  await login(page, 'prod1')
  await page.goto('/planning')
  await expect(page.getByText('未来 3 个月预测', { exact: true })).toBeVisible()
  await page.locator('.params .el-switch').click()
  await expect(page.locator('.el-table__row').first()).toBeVisible()

  // 审计日志只给管理员、质量检验和质量安全负责人：生产计划看不到入口，直接打开也回到总览，总览不显示最近操作
  await expect(page.locator('nav').getByRole('link', { name: '审计日志' })).toHaveCount(0)
  await page.goto('/audit')
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByText('最近操作')).toHaveCount(0)

  await login(page, 'qa1')
  await expect(page.getByText('最近操作')).toBeVisible()
  await page.goto('/audit')
  const inputs = page.locator('.el-date-editor input')
  await inputs.nth(0).fill('2020-01-01')
  await inputs.nth(1).fill('2020-01-31')
  await inputs.nth(1).press('Enter')
  await expect(page.getByText('没有记录')).toBeVisible()
})

test('浏览器时区和上海不同：默认日期仍按上海的今天', async ({ browser }) => {
  // 挑一个此刻日期和上海不同的时区：上海 18 点以后比基里巴斯早一天，19 点以前比美属萨摩亚晚一天
  const shanghai = () => new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
  const hour = Number(new Date().toLocaleString('en-GB', { timeZone: 'Asia/Shanghai', hour: '2-digit', hour12: false }))
  const timezoneId = hour >= 18 ? 'Pacific/Kiritimati' : 'Pacific/Pago_Pago'
  expect(new Date().toLocaleDateString('sv-SE', { timeZone: timezoneId })).not.toBe(shanghai())

  const context = await browser.newContext({ timezoneId, locale: 'zh-CN', baseURL: test.info().project.use.baseURL })
  const page = await context.newPage()
  await login(page, 'sales1')
  await page.goto('/quality-events')
  await page.getByRole('button', { name: '登记投诉' }).click()
  const date = dialog(page, '登记投诉').locator('.el-form-item').filter({ hasText: '受理日期' }).locator('input')
  await expect(date).toHaveValue(shanghai())
  await context.close()
})

const ITEM_HEADER = '编码,名称,类型,单位,INCI 名称,限用浓度上限（%）,禁用,保质期（月）,备案编号,净含量（g）,启用,标准成本（元）,指导价（元）'
const csvFile = (lines) => ({ name: 'items.csv', mimeType: 'text/csv', buffer: Buffer.from('﻿' + lines.join('\r\n') + '\r\n') })
const openItemImport = async (page) => {
  await page.goto('/master')
  await page.getByRole('button', { name: '批量导入' }).click()
  return dialog(page, '批量导入物料')
}

test('导入：已有物料留空的格保留原值，真正要改的列在预检里', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.evaluate(async () => {
    await fetch('/api/items', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` },
      body: JSON.stringify({ code: 'E2E-BAN', name: '禁用原料（测试）', itemType: 'RM', unit: 'kg', banned: true, active: true, shelfMonths: 36, stdCost: 12, limitPct: 0.5 })
    })
  })
  const read = async () => (await api(page, '/items')).find((i) => i.code === 'E2E-BAN')
  expect((await read()).banned).toBe(true)

  // 只填必填列重新上传：曾经把禁用改成否，标准成本和保质期清空，预检只显示“修改 1”
  let d = await openItemImport(page)
  await d.locator('input[type=file]').setInputFiles(csvFile([ITEM_HEADER, 'E2E-BAN,禁用原料（测试）,原料,kg,,,,,,,,,']))
  await expect(d.getByText('新增 0，修改 1')).toBeVisible()
  await expect(d.getByText(/会修改已有数据/)).toHaveCount(0)
  await d.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入')
  const kept = await read()
  expect(kept.banned).toBe(true)
  expect(Number(kept.stdCost)).toBe(12)
  expect(kept.shelfMonths).toBe(36)
  expect(Number(kept.limitPct)).toBe(0.5)

  // 明确写了“否”才解禁，确认前要看得见
  d = await openItemImport(page)
  await d.locator('input[type=file]').setInputFiles(csvFile([ITEM_HEADER, 'E2E-BAN,禁用原料（测试）,原料,kg,,,否,24,,,,,']))
  await expect(d.getByText('会修改已有数据 2 处')).toBeVisible()
  const row = d.locator('.changes .el-table__row').filter({ hasText: '禁用' })
  await expect(row).toContainText('是')
  await expect(row).toContainText('否')
  await expect(d.locator('.changes .el-table__row').filter({ hasText: '保质期' })).toContainText('24')
  await d.getByRole('button', { name: '取消' }).click()
  expect((await read()).banned).toBe(true)
})

test('导入：旧模板带的合格名录列不会让供应商进名录，留空保留原值', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const header = '编码,名称,类别,资质编号,资质有效期,许可范围,批号前缀,渠道,最低剩余效期（%）,联系人,地址,合格名录,关键供应商'
  const upload = async (line) => {
    await page.goto('/master')
    await page.getByRole('tab', { name: '往来单位' }).click()
    await page.getByRole('button', { name: '批量导入' }).click()
    const d = dialog(page, '批量导入往来单位')
    await d.locator('input[type=file]').setInputFiles(csvFile([header, line]))
    await expect(d.getByText('合格名录不再从文件导入')).toBeVisible()
    await d.getByRole('button', { name: /确认导入/ }).click()
    await toast(page, '已导入')
  }
  await upload('E2E-SUP,未审核供应商,物料供应商,LIC-1,2030-01-01,,,,,张三,,是,是')
  await upload('E2E-SUP,未审核供应商,物料供应商,,,,,,,,,,')
  const p = (await api(page, '/partners')).find((x) => x.code === 'E2E-SUP')
  expect(p.qualified).toBe(false)
  expect(p.criticalSupplier).toBe(true)
  expect(p.licenseNo).toBe('LIC-1')
  expect(p.contact).toBe('张三')
})

test('导入：Excel 常见问题逐行报出来，行号和 Excel 对得上', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const d = await openItemImport(page)
  await d.locator('input[type=file]').setInputFiles(csvFile([
    ITEM_HEADER,
    'E2E-OK,正常,原料,kg,,,否,36,,,是,,',
    ',,,,,,,,,,,,',
    'E2E-A,填错是否,原料,kg,,,禁用,36,,,是,,', // Excel 第 4 行
    'E2E-B,#N/A,原料,kg,,,否,36,,,是,,',
    'E2E-C,科学计数,原料,kg,,,否,36,2.60901E+11,,是,,',
    'E2E-D,太窄,原料,kg,,,否,#####,,,是,,'
  ]))
  const issue = (code) => d.locator('.issues .el-table__row').filter({ hasText: code })
  await expect(issue('E2E-A')).toContainText('4')
  await expect(issue('E2E-A')).toContainText('禁用“禁用”无法识别')
  await expect(issue('E2E-B')).toContainText('Excel 的错误值')
  await expect(issue('E2E-C')).toContainText('科学计数')
  await expect(issue('E2E-D')).toContainText('列太窄')
  await expect(d.getByRole('button', { name: /确认导入/ })).toBeDisabled()

  // 后端报的错也要按 Excel 行号：第 3 行是空行，类型正确但单位缺失的行在第 4 行
  await d.locator('input[type=file]').setInputFiles(csvFile([
    ITEM_HEADER,
    'E2E-OK,正常,原料,kg,,,否,36,,,是,,',
    ',,,,,,,,,,,,',
    'E2E-E,缺单位,原料,,,,否,36,,,是,,'
  ]))
  await expect(issue('E2E-E')).toContainText('4')
})

test('导入：半角括号的表头也认，不认识的列要说，零宽字符去掉', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const header = ITEM_HEADER.replace('限用浓度上限（%）', '限用浓度上限(%)').replace('保质期（月）', '保质期 (月)') + ',备注'
  const d = await openItemImport(page)
  await d.locator('input[type=file]').setInputFiles(csvFile([header, 'E2E-HALF​,半角表头,原料,kg,,0.5,否,24,,,是,,,给同事看的']))
  await expect(d.getByText('新增 1，修改 0')).toBeVisible()
  await expect(d.getByText('这些列系统不认识，不会导入：备注')).toBeVisible()
  await d.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入')
  const it = (await api(page, '/items')).find((i) => i.code === 'E2E-HALF')
  expect(it.shelfMonths).toBe(24)
  expect(Number(it.limitPct)).toBe(0.5)
})

test('导入：不存在的日期在页面上按行报，不是整批“格式不正确”', async ({ page }) => {
  await login(page, 'qso1')
  await page.goto('/inventory-ops')
  await page.getByRole('button', { name: '期初库存导入' }).click()
  const d = dialog(page, '批量导入期初库存')
  const header = '物料编码,批号,状态,仓库编码,数量,生产日期,有效期,外部批号,来源单位编码,检验报告编号,留样数量,留样地点'
  await d.locator('input[type=file]').setInputFiles(csvFile([
    header,
    'RM-GLY-002,E2E-D1,待检,WH-MAIN,1,2026-02-30,,,,,,',
    'RM-GLY-002,1.23457E+11,待检,WH-MAIN,1,2026-02-01,,,,,,'
  ]))
  await expect(d.locator('.issues .el-table__row').filter({ hasText: '这一天不存在' })).toContainText('2')
  await expect(d.locator('.issues .el-table__row').filter({ hasText: '科学计数' })).toContainText('3')
})

test('供应商门户：确认订单、回复交期、发送货通知、传 COA，采购按通知收货', async ({ page }) => {
  // 要切换很多次账号，每次登录都算一遍密码。CI 比开发机慢 3 倍左右，默认的 45 秒不够
  test.setTimeout(240_000)
  await login(page, 'sup1')
  await expect(page).toHaveURL(/\/portal\/supplier/)
  await expect(page.getByRole('heading', { name: '采购订单协同' })).toBeVisible()
  const card = page.locator('.order').filter({ hasText: '待确认' }).first()
  const poNo = await card.locator('h3').innerText()
  // 没确认前不能发通知
  await expect(card.getByRole('button', { name: '填写送货通知' })).toBeDisabled()
  await card.getByRole('button', { name: '确认订单' }).click()
  await dialog(page, `确认订单：${poNo}`).getByRole('button', { name: '确认订单' }).click()
  await toast(page, '订单已确认')

  const mine = page.locator('.order').filter({ hasText: poNo })
  await mine.getByRole('button', { name: '填写送货通知' }).click()
  const d = dialog(page, `送货通知：${poNo}`)
  await d.getByRole('button', { name: '发送送货通知' }).click()
  await toast(page, '请填写每一行的批号和生产日期')
  await d.locator('[id^=sp-batch-]').first().fill('SUP-E2E-001')
  await d.locator('[id^=sp-coa-]').first().fill('COA-DECLARED-001')
  await d.locator('[id^=sp-mfg-]').first().fill('2026-10-01')
  await d.locator('[id^=sp-mfg-]').first().press('Enter')
  await d.getByRole('button', { name: '发送送货通知' }).click()
  await toast(page, '送货通知已发送')
  await expect(mine).toContainText('SUP-E2E-001')
  await expect(mine.getByRole('button', { name: '填写送货通知' })).toBeDisabled()

  await mine.locator('input[type=file]').setInputFiles(pdfFile('COA-SUP-E2E.pdf'))
  await toast(page, '已上传 COA-SUP-E2E.pdf')
  await expect(mine.getByText('COA-SUP-E2E.pdf')).toBeVisible()

  await page.getByRole('tab', { name: '本单位资料' }).click()
  await expect(page.getByText('资质编号')).toBeVisible()

  // 采购看到已发货待收，打开收货时批号和生产日期已带入，COA 也在
  await login(page, 'purchase1')
  await page.goto('/purchase')
  const row = page.locator('.el-table__row').filter({ hasText: poNo })
  await expect(row).toContainText('已发货待收 1')
  await row.getByRole('button', { name: '收货' }).click()
  const rv = dialog(page, `收货：${poNo}`)
  await expect(rv.locator('[id^=rv-ext-]').first()).toHaveValue('SUP-E2E-001')
  await expect(rv.locator('[id^=rv-mfg-]').first()).toHaveValue('2026-10-01')
  await expect(rv.getByText('COA-SUP-E2E.pdf')).toBeVisible()
  const autoCoa = rv.getByText('已绑定 COA：COA-DECLARED-001（收货自动挂载）', { exact: true })
  await expect(autoCoa).toBeVisible()
  await rv.locator('[id^=rv-ext-]').first().fill('SUP-E2E-ACTUAL')
  await expect(autoCoa).toBeHidden()
  await expect(rv.getByText('通知批号为 SUP-E2E-001，本次不会挂载原 COA。请补传实收批次的报告。')).toBeVisible()
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '生成待检批次')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /已结束/ }).click()
  const done = page.locator('.order').filter({ hasText: poNo })
  await expect(done).toContainText('已收货')
  await expect(done.getByText('批号有差异', { exact: false })).toBeVisible()
  await done.getByText(/收货回执（/).click()
  const receipt = done.locator('.receipts .mat').filter({ hasText: 'SUP-E2E-ACTUAL' })
  await expect(receipt).toContainText('待检')
  await expect(receipt).toContainText('送货通知')

  await done.getByRole('button', { name: '提交收货异议' }).click()
  const report = dialog(page, '提交收货异议')
  await expect(report.getByRole('button', { name: '提交异议' })).toBeDisabled()
  await report.getByLabel('异议说明').fill('请核对外箱上的供应商批号')
  await report.getByRole('button', { name: '提交异议' }).click()
  await toast(page, '收货异议已提交')
  await expect(done.getByText('收货异议待处理')).toBeVisible()

  await login(page, 'purchase1')
  await page.goto('/')
  const todo = page.getByRole('listitem').filter({ hasText: '收货异议待处理' }).filter({ hasText: poNo })
  await todo.getByRole('button', { name: '去处理' }).click()
  const reply = dialog(page, '收货异议')
  await expect(reply).toContainText('SUP-E2E-001')
  await expect(reply).toContainText('SUP-E2E-ACTUAL')
  await expect(reply).toContainText('请核对外箱上的供应商批号')
  await reply.getByLabel('处理结果（供应商可见）').fill('已核对外箱，确认实际批号。')
  await reply.getByRole('button', { name: '发送答复' }).click()
  await toast(page, '收货异议已回复')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /已结束/ }).click()
  await expect(done).toContainText('已核对外箱，确认实际批号。')
  await expect(done.getByText('收货异议已回复')).toBeVisible()
})

test('询价比价到对账付款：询价、报价、开标、定标、收货、放行、对账、发票、审批、付款', async ({ page }) => {
  // 要切换很多次账号，每次登录都算一遍密码。CI 比开发机慢 3 倍左右，默认的 45 秒不够
  test.setTimeout(240_000)
  const title = `E2E 询价 ${Date.now()}`
  await login(page, 'purchase1')
  await page.goto('/sourcing')
  await page.getByRole('button', { name: '发起询价' }).click()
  const cr = dialog(page, '发起询价')
  await cr.locator('#rq-title').fill(title)
  await cr.locator('#rq-deadline').fill(new Date(Date.now() + 5 * 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
  await cr.locator('#rq-deadline').press('Enter')
  await cr.locator('.el-select:has(#rq-suppliers)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '华澄' }).click()
  await page.keyboard.press('Escape')
  await cr.locator('.el-select:has(#rq-item-0)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'RM-PHE-004' }).click()
  await cr.locator('#rq-qty-0').fill('5')
  await cr.getByRole('button', { name: '发起询价' }).click()
  await toast(page, '已发起')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /询价/ }).click()
  const rfq = page.locator('.rfq').filter({ hasText: title })
  await rfq.getByRole('button', { name: '填写报价' }).click()
  const qd = dialog(page, `报价：${title}`)
  await qd.locator('[id^=qt-price-]').fill('12.5')
  await qd.locator('[id^=qt-lead-]').fill('3')
  await qd.getByRole('button', { name: '提交报价' }).click()
  await toast(page, '报价已提交')
  await expect(rfq).toContainText('贵司报价')

  // 开标前内部只知道报了，不知道价
  await login(page, 'purchase1')
  await page.goto('/sourcing')
  const row = page.locator('.el-table__row').filter({ hasText: title })
  await expect(row).toContainText('已报')
  await expect(row.getByRole('button', { name: '比价定标' })).toHaveCount(0)
  await row.getByRole('button', { name: '提前开标' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '提前开标' }).click()
  await toast(page, '已开标')
  await row.getByRole('button', { name: '比价定标' }).click()
  await expect(dialog(page, '比价定标')).toContainText('这张询价是您发起的')
  await expect(dialog(page, '比价定标')).toContainText('12.5')
  await dialog(page, '比价定标').getByRole('button', { name: '转入下一轮议价' }).click()
  const round = dialog(page, '发起下一轮议价')
  await round.locator('#nr-note').fill('请确认本轮报价')
  await round.getByRole('button', { name: '发起第 2 轮议价' }).click()
  await toast(page, '已开启第 2 轮议价')
  await expect(row).toContainText('未报')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /询价/ }).click()
  await expect(rfq).toContainText('本轮未报价')
  await rfq.getByRole('button', { name: '填写报价' }).click()
  await expect(qd.locator('[id^=qt-price-]')).toHaveValue('')
  await qd.getByRole('button', { name: '沿用此前报价' }).click()
  await expect(qd.locator('[id^=qt-price-]')).toHaveValue('12.5000')
  await qd.getByRole('button', { name: '提交报价' }).click()
  await toast(page, '报价已提交')
  await expect(rfq).toContainText('贵司报价')

  await login(page, 'admin', 'Admin@123456')
  await page.goto('/sourcing')
  await row.getByRole('button', { name: '提前开标' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '提前开标' }).click()
  await toast(page, '已开标')
  await row.getByRole('button', { name: '比价定标' }).click()
  const ad = dialog(page, '比价定标')
  await ad.locator('#aw-password').fill('Admin@123456')
  await ad.getByRole('button', { name: '签批定标' }).click()
  await toast(page, '请写明定标原因')
  await ad.locator('#aw-reason').fill('只有一家报价')
  await ad.getByRole('button', { name: '签批定标' }).click()
  await toast(page, '采购单已生成')
  await row.getByRole('button', { name: '比价记录' }).click()
  const poNo = (await dialog(page, '比价记录').getByText(/生成采购单：/).innerText()).replace('生成采购单：', '').trim()
  await dialog(page, '比价记录').getByRole('button', { name: '关闭', exact: true }).click()

  await login(page, 'sup1')
  const order = page.locator('.order').filter({ hasText: poNo })
  await order.getByRole('button', { name: '确认订单' }).click()
  await dialog(page, `确认订单：${poNo}`).getByRole('button', { name: '确认订单' }).click()
  await toast(page, '订单已确认')
  await order.getByRole('button', { name: '填写送货通知' }).click()
  const shipment = dialog(page, `送货通知：${poNo}`)
  await shipment.locator('[id^=sp-batch-]').first().fill('HC-RFQ-NOTICE')
  await shipment.locator('[id^=sp-mfg-]').first().fill('2026-10-01')
  await shipment.locator('[id^=sp-mfg-]').first().press('Enter')
  await shipment.getByRole('button', { name: '发送送货通知' }).click()
  await toast(page, '送货通知已发送')

  // 收货、放行：只有放行的才能结算
  await login(page, 'purchase1')
  await page.goto('/purchase')
  const po = page.locator('.el-table__row').filter({ hasText: poNo })
  await expect(po).toContainText('¥12.5')
  await po.getByRole('button', { name: '收货' }).click()
  const rv = dialog(page, `收货：${poNo}`)
  await rv.locator('[id^=rv-ext-]').first().fill('HC-RFQ-1')
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '生成待检批次')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /已结束/ }).click()
  await order.getByRole('button', { name: '提交收货异议' }).click()
  const receiptDispute = dialog(page, '提交收货异议')
  await receiptDispute.getByLabel('异议说明').fill('请核对询价订单来料批号')
  await receiptDispute.getByRole('button', { name: '提交异议' }).click()
  await toast(page, '收货异议已提交')

  const preview = async () => {
    await page.goto('/settlement')
    await page.getByRole('button', { name: '生成对账单' }).click()
    const d = dialog(page, '生成对账单')
    await d.locator('.el-select:has(#st-supplier)').click()
    await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '华澄' }).click()
    return d
  }
  await login(page, 'purchase1')
  let st = await preview()
  await expect(st.getByText(poNo)).toHaveCount(0)
  await expect(st.getByText('涉及待处理的收货异议')).toHaveCount(0)
  await st.getByRole('button', { name: '取消' }).click()

  await login(page, 'qa1')
  await page.goto('/quality')
  const batch = page.locator('.el-table__row').filter({ hasText: 'HC-RFQ-1' })
  await batch.getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, '物料检验放行')
  await qc.getByPlaceholder('内部检验或供应商 COA 编号').fill('COA-RFQ')
  await qc.getByPlaceholder('例如：外观、气味、含量检测符合内控标准').fill('合格')
  await qc.locator('input[type=password]').fill(DEMO)
  await qc.getByRole('button', { name: '签批' }).click()
  await toast(page, '已放行')

  await login(page, 'purchase1')
  st = await preview()
  await expect(st.locator('.el-table__row').filter({ hasText: poNo })).toBeVisible()
  await expect(st.getByText('涉及待处理的收货异议')).toBeVisible()
  await expect(st.getByRole('link', { name: /^ASN-/ })).toHaveAttribute('href', /\/purchase\?receiptDispute=\d+/)
  await expect(st.locator('.total')).toContainText('62.5')
  await st.locator('#st-credit-days').fill('0')
  const [createdStatement] = await Promise.all([
    page.waitForResponse((res) => res.url().endsWith('/api/statements') && res.request().method() === 'POST'),
    st.getByRole('button', { name: '生成并发给供应商' }).click()
  ])
  await toast(page, '等供应商确认')
  expect((await createdStatement.json()).creditDays).toBe(0)

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /对账/ }).click()
  const card = page.locator('.statement').filter({ hasText: poNo })
  await card.getByRole('button', { name: '确认对账单' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '确认对账单' }).click()
  await toast(page, '对账单已确认')
  await card.getByRole('button', { name: '登记发票' }).click()
  const iv = dialog(page, '登记发票')
  await iv.locator('#iv-no').fill('INV-E2E-1')
  await iv.locator('#iv-rate-0').fill('9')
  await iv.locator('#iv-amount').fill('62.51')
  await iv.getByRole('button', { name: '登记发票' }).click()
  await toast(page, '不一致')
  await iv.locator('#iv-amount').fill('50')
  await iv.getByRole('button', { name: '添加一张发票' }).click()
  await iv.locator('#iv-no-1').fill('INV-E2E-2')
  await iv.locator('#iv-rate-1').fill('6')
  await iv.locator('#iv-amount-1').fill('12.5')
  await iv.getByRole('button', { name: '登记发票' }).click()
  await toast(page, '等品牌方财务审批')
  await expect(card.getByText(/INV-E2E-1.*税率 9%/)).toBeVisible()
  await expect(card.getByText(/INV-E2E-2.*税率 6%/)).toBeVisible()

  await login(page, 'finance1')
  await page.goto('/settlement')
  const sr = page.locator('.el-table__row').filter({ hasText: 'INV-E2E-1' })
  const followUp = page.locator('.el-select').filter({ has: page.getByRole('combobox', { name: '对账跟进' }) })
  await followUp.click()
  await page.getByRole('option', { name: '收货异议待处理', exact: true }).click()
  await expect(sr).toContainText('收货异议 1')
  const statementNo = await sr.getByRole('link', { name: /^ST-/ }).innerText()
  await sr.getByRole('button', { name: '退回发票' }).click()
  const sendBack = dialog(page, '退回发票：')
  await sendBack.locator('#st-return-reason').fill('第二张发票税率需更正')
  await sendBack.locator('#st-return-password').fill(DEMO)
  await sendBack.getByRole('button', { name: '签批退回' }).click()
  await toast(page, '发票已退回')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /对账/ }).click()
  await expect(card).toContainText('发票退回原因：第二张发票税率需更正')
  await card.getByText('发票退回记录（1 次）').click()
  await expect(card.getByText(/INV-E2E-2.*税率 6%/)).toBeVisible()
  await card.getByRole('button', { name: '更正发票' }).click()
  const correction = dialog(page, '更正发票：')
  await expect(correction.locator('#iv-no-1')).toHaveValue('INV-E2E-2')
  await expect(correction.locator('#iv-rate-1')).toHaveValue('6.00')
  await correction.locator('#iv-rate-1').fill('7')
  await correction.getByRole('button', { name: '重新提交发票' }).click()
  await toast(page, '等品牌方财务审批')

  await login(page, 'finance1')
  await page.goto(`/settlement?no=${statementNo}`)
  await sr.getByRole('button', { name: '审批' }).click()
  await expect(dialog(page, '审批：')).toContainText('税率 7%')
  await expect(dialog(page, '审批：').getByText('涉及待处理的收货异议')).toBeVisible()
  await dialog(page, '审批：').locator('#ap-password').fill(DEMO)
  await dialog(page, '审批：').getByRole('button', { name: '签批审批' }).click()
  await toast(page, '已审批')
  await page.getByRole('link', { name: '查看全部对账单' }).click()
  await followUp.click()
  await page.getByRole('option', { name: '待付款', exact: true }).click()
  await expect(sr).toBeVisible()
  await page.goto('/')
  const dueTodo = page.locator('li').filter({ hasText: '对账单付款今日到期' }).filter({ hasText: statementNo })
  await dueTodo.getByRole('button', { name: '去处理' }).click()
  await expect(page).toHaveURL(new RegExp(`/settlement\\?no=${statementNo}$`))
  await sr.getByRole('button', { name: '登记付款' }).click()
  await expect(dialog(page, '登记付款').getByText('涉及待处理的收货异议')).toBeVisible()
  await dialog(page, '登记付款').getByRole('button', { name: '登记付款' }).click()
  await toast(page, '付款已登记')
  await expect(sr).toContainText('已付清')

  // 其它岗位看不到这两页
  await login(page, 'viewer1')
  await page.goto('/settlement')
  await expect(page.getByRole('heading', { name: '对账结算' })).toHaveCount(0)
})

test('多家比价：各报各的互相看不到，每行定最低价，一家一张采购单', async ({ page }) => {
  // 要切换很多次账号，每次登录都算一遍密码。CI 比开发机慢 3 倍左右，默认的 45 秒不够
  test.setTimeout(240_000)
  const title = `E2E 多家比价 ${Date.now()}`
  await login(page, 'admin', 'Admin@123456')
  const parts = await api(page, '/partners')
  const mp = parts.find((p) => p.code === 'SUP-MP')
  // 给第二家开账号
  await page.evaluate(async (id) => {
    await fetch('/api/users', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` },
      body: JSON.stringify({ username: 'sup_mp', displayName: '明瓶销售', password: 'Strong@2026', roles: ['SUPPLIER_PORTAL'], partnerId: id })
    })
  }, mp.id)

  await login(page, 'purchase1')
  await page.goto('/sourcing')
  await page.getByRole('button', { name: '发起询价' }).click()
  const cr = dialog(page, '发起询价')
  await cr.locator('#rq-title').fill(title)
  await cr.locator('#rq-deadline').fill(new Date(Date.now() + 5 * 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
  await cr.locator('#rq-deadline').press('Enter')
  await cr.locator('.el-select:has(#rq-suppliers)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '华澄' }).click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '明瓶' }).click()
  await page.keyboard.press('Escape')
  await expect(page.locator('.el-select-dropdown__item:visible')).toHaveCount(0)
  await cr.getByRole('button', { name: '添加一行' }).click()
  for (const [i, code] of [[0, 'RM-SQU-005'], [1, 'RM-NIA-001']]) {
    await cr.locator(`.el-select:has(#rq-item-${i})`).click()
    await page.locator('.el-select-dropdown__item:visible').filter({ hasText: code }).click()
    // 等下拉收起，否则下一个下拉会点到这个还在消失的选项
    await expect(page.locator('.el-select-dropdown__item:visible')).toHaveCount(0)
    await cr.locator(`#rq-qty-${i}`).fill('4')
  }
  await cr.getByRole('button', { name: '发起询价' }).click()
  await toast(page, '已发起')

  const quote = async (username, password, a, b) => {
    await login(page, username, password)
    await page.getByRole('tab', { name: /询价/ }).click()
    await page.locator('.rfq').filter({ hasText: title }).getByRole('button', { name: '填写报价' }).click()
    const q = dialog(page, `报价：${title}`)
    for (const [i, price] of [[0, a], [1, b]]) {
      await q.locator('[id^=qt-price-]').nth(i).fill(price)
      await q.locator('[id^=qt-lead-]').nth(i).fill('3')
    }
    await q.getByRole('button', { name: '提交报价' }).click()
    await toast(page, '报价已提交')
    // 只能看到自己的报价，别家的名字和价格都不在页面上
    await expect(page.locator('.rfq').filter({ hasText: title })).toContainText(`¥${a}`)
  }
  await quote('sup1', DEMO, '20', '31')
  await expect(page.locator('main')).not.toContainText('明瓶')
  await quote('sup_mp', 'Strong@2026', '25', '30')
  await expect(page.locator('.rfq').filter({ hasText: title })).not.toContainText('¥20')
  await expect(page.locator('main')).not.toContainText('华澄')

  await login(page, 'purchase1')
  await page.goto('/sourcing')
  const row = page.locator('.el-table__row').filter({ hasText: title })
  await row.getByRole('button', { name: '提前开标' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '提前开标' }).click()
  await toast(page, '已开标')

  await login(page, 'admin', 'Admin@123456')
  await page.goto('/sourcing')
  await row.getByRole('button', { name: '比价定标' }).click()
  const ad = dialog(page, '比价定标')
  const lines = ad.locator('.award-line')
  // 默认选了每行最低价：第一行华澄，第二行明瓶
  await expect(lines.nth(0).locator('.el-table__row').first()).toContainText('华澄')
  await expect(lines.nth(0).locator('.el-table__row').first()).toContainText('最低')
  await expect(lines.nth(1).locator('.el-table__row').first()).toContainText('明瓶')
  await expect(lines.nth(0).locator('.el-radio.is-checked')).toHaveCount(1)
  // 不足 3 家要写原因；可以先把一行标为不定标，再选回来
  await expect(ad.getByText('要写明定标原因')).toBeVisible()
  await lines.nth(1).getByRole('button', { name: '本行不定标' }).click()
  await expect(lines.nth(1).getByText('本行不定标，不生成采购单')).toBeVisible()
  await lines.nth(1).locator('.el-radio').first().click()
  await expect(lines.nth(1).getByText('本行不定标，不生成采购单')).toHaveCount(0)
  await ad.locator('#aw-reason').fill('只有两家')
  await ad.locator('#aw-password').fill('Admin@123456')
  await ad.getByRole('button', { name: '签批定标' }).click()
  await toast(page, '采购单已生成')

  await row.getByRole('button', { name: '比价记录' }).click()
  const record = dialog(page, '比价记录')
  const pos = (await record.getByText(/生成采购单：/).innerText()).replace('生成采购单：', '').split('、')
  expect(pos).toHaveLength(2)
  await expect(record.locator('.el-tag').filter({ hasText: '中标' })).toHaveCount(2)
  await record.getByRole('button', { name: '关闭', exact: true }).click()

  const orders = await api(page, '/purchase-orders')
  const byNo = (no) => orders.find((o) => o.poNo === no)
  const got = pos.map((no) => [byNo(no).supplierName, Number(byNo(no).lines[0].unitPrice)]).sort()
  expect(got[0][0]).toContain('华澄')
  expect(got[0][1]).toBe(20)
  expect(got[1][0]).toContain('明瓶')
  expect(got[1][1]).toBe(30)

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /询价/ }).click()
  await expect(page.locator('.rfq').filter({ hasText: title })).toContainText('已中标')
})

test('退货给供应商：质量签批扣库存，登记物流后供应商签收', async ({ page }) => {
  test.setTimeout(240_000)
  await login(page, 'purchase1')
  // 新进一批：不影响前面用例留下的数据
  const parts = await api(page, '/partners')
  const hc = parts.find((p) => p.code === 'SUP-HC').id
  const item = (await api(page, '/items')).find((i) => i.code === 'RM-GLY-002').id
  const wh = (await api(page, '/warehouses')).find((w) => w.code === 'WH-MAIN').id
  const res = await page.evaluate(async ([hc, item, wh]) => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const po = await (await fetch('/api/purchase-orders', { method: 'POST', headers: h, body: JSON.stringify({ supplierId: hc, lines: [{ itemId: item, qty: 8 }] }) })).json()
    return (await fetch(`/api/purchase-orders/${po.id}/receipts`, { method: 'POST', headers: h, body: JSON.stringify({ lines: [{ poLineId: po.lines[0].id, qty: 8, extBatchNo: 'HC-RS-E2E', warehouseId: wh }] }) })).json()
  }, [hc, item, wh])
  const batchNo = res.batchNos[0]

  await page.goto('/supplier-returns')
  await page.getByRole('button', { name: '发起退供' }).click()
  const d = dialog(page, '发起退供')
  await d.locator('.el-select:has(#rs-supplier)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '华澄' }).click()
  await expect(page.locator('.el-select-dropdown__item:visible')).toHaveCount(0)
  await d.locator('.el-select:has(#rs-batch)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: batchNo }).click()
  // 默认带入可退数量
  await expect(d.locator('#rs-qty')).toHaveValue('8.0000')
  await d.locator('#rs-qty').fill('3')
  await d.locator('#rs-reason').fill('来料检验不合格')
  await d.getByRole('button', { name: '提交质量签批' }).click()
  await toast(page, '等质量签批')
  const row = page.locator('.el-table__row').filter({ hasText: batchNo })
  await expect(row).toContainText('待质量签批')
  const returnNo = await row.getByText(/^RS-\d/).innerText()
  // 采购没有签批按钮
  await expect(row.getByRole('button', { name: '签批' })).toHaveCount(0)

  await login(page, 'qa1')
  await page.goto('/supplier-returns')
  await row.getByRole('button', { name: '签批' }).click()
  const ap = dialog(page, '签批退供')
  await ap.locator('#rs-password').fill(DEMO)
  await ap.getByRole('button', { name: '签批并扣库存' }).click()
  await toast(page, '库存已扣减')
  await expect(row).toContainText('已退回')
  const stock = (await api(page, '/stock')).find((x) => x.batchNo === batchNo)
  expect(Number(stock.qty)).toBe(5)

  await page.goto(`/trace?no=${batchNo}`)
  // 只认卡片标题：库存流水表里的流水类型也叫“退回供应商”
  const returnsCard = page.locator('.el-card').filter({ has: page.locator('.el-card__header').getByText('退回供应商', { exact: true }) })
  await expect(returnsCard).toBeVisible()
  await expect(returnsCard).toContainText('来料检验不合格')

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /退货/ }).click()
  const card = page.locator('.return-card').filter({ hasText: 'HC-RS-E2E' })
  await expect(card).toContainText('来料检验不合格')
  await expect(card).toContainText('待品牌方登记物流')
  await expect(card.getByRole('button', { name: '确认收到退货' })).toHaveCount(0)

  await login(page, 'purchase1')
  const shipTodo = page.locator('li').filter({ hasText: '退供待登记物流' }).filter({ hasText: returnNo })
  await shipTodo.getByRole('button', { name: '去处理' }).click()
  await expect(page).toHaveURL(new RegExp(`/supplier-returns\\?no=${returnNo}$`))
  await row.getByRole('button', { name: '登记物流' }).click()
  const ship = dialog(page, `登记退货物流：${returnNo}`)
  await ship.locator('#rs-carrier').fill('快递')
  await ship.locator('#rs-tracking').fill('WAY-RS-E2E')
  await ship.getByRole('button', { name: '保存物流信息' }).click()
  await toast(page, '退货物流已登记')
  await expect(row).toContainText('已发出待签收')
  await expect(row.getByRole('button', { name: '代录签收' })).toHaveCount(0)

  await login(page, 'sup1')
  await page.getByRole('tab', { name: /退货.*待签收/ }).click()
  await expect(card).toContainText('WAY-RS-E2E')
  await card.getByRole('button', { name: '确认收到退货' }).click()
  const receipt = page.locator('.el-message-box')
  await receipt.getByRole('textbox').fill('核对无误')
  await receipt.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '已确认收到退货')
  await expect(card).toContainText('已确认收货')

  await login(page, 'purchase1')
  await page.goto(`/supplier-returns?no=${returnNo}`)
  await expect(row).toContainText('供应商已签收')
  await expect(row).toContainText('核对无误')
  await expect(row.getByRole('button', { name: '改物流' })).toHaveCount(0)
})

test('供应商换货：退供选换货，供应商回复日期，仓库收货后可以不再换货', async ({ page }) => {
  test.setTimeout(240_000)
  const daysLater = (n) => new Date(Date.now() + n * 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  await login(page, 'purchase1')
  const hc = (await api(page, '/partners')).find((p) => p.code === 'SUP-HC').id
  const item = (await api(page, '/items')).find((i) => i.code === 'RM-GLY-002').id
  const wh = (await api(page, '/warehouses')).find((w) => w.code === 'WH-MAIN').id
  const batchNo = await page.evaluate(async ([hc, item, wh]) => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const po = await (await fetch('/api/purchase-orders', { method: 'POST', headers: h, body: JSON.stringify({ supplierId: hc, lines: [{ itemId: item, qty: 9 }] }) })).json()
    const res = await (await fetch(`/api/purchase-orders/${po.id}/receipts`, { method: 'POST', headers: h, body: JSON.stringify({ lines: [{ poLineId: po.lines[0].id, qty: 9, extBatchNo: 'HC-RP-BAD', warehouseId: wh }] }) })).json()
    return res.batchNos[0]
  }, [hc, item, wh])

  await page.goto('/supplier-returns')
  await page.getByRole('button', { name: '发起退供' }).click()
  const d = dialog(page, '发起退供')
  await d.locator('.el-select:has(#rs-supplier)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '华澄' }).click()
  await expect(page.locator('.el-select-dropdown__item:visible')).toHaveCount(0)
  await d.locator('.el-select:has(#rs-batch)').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: batchNo }).click()
  await d.locator('#rs-qty').fill('6')
  await d.locator('.el-radio').filter({ hasText: '让供应商换货' }).click()
  await d.locator('#rs-reason').fill('桶盖破损')
  // 没填期望日期不能提交
  await d.getByRole('button', { name: '提交质量签批' }).click()
  await toast(page, '期望换货什么时候到')
  await d.locator('#rs-replace-on').fill(daysLater(7))
  await d.locator('#rs-replace-on').press('Enter')
  await d.getByRole('button', { name: '提交质量签批' }).click()
  await toast(page, '等质量签批')
  const row = page.locator('.el-table__row').filter({ hasText: batchNo })
  await expect(row).toContainText('换货，期望')
  const returnNo = await row.getByText(/^RS-\d/).innerText()

  await login(page, 'qa1')
  await page.goto(`/supplier-returns?no=${returnNo}`)
  await row.getByRole('button', { name: '签批' }).click()
  const ap = dialog(page, '签批退供')
  await expect(ap).toContainText('换货')
  await ap.locator('#rs-password').fill(DEMO)
  await ap.getByRole('button', { name: '签批并扣库存' }).click()
  await toast(page, '库存已扣减')

  // 供应商回复日期和物流
  await login(page, 'sup1')
  await page.getByRole('tab', { name: /退货.*待回复换货/ }).click()
  const card = page.locator('.return-card').filter({ hasText: returnNo })
  await expect(card).toContainText('请换货 6 kg')
  await card.getByRole('button', { name: '回复换货日期' }).click()
  const rep = dialog(page, `换货：${returnNo}`)
  await rep.locator('#rr-promised').fill(daysLater(3))
  await rep.locator('#rr-promised').press('Enter')
  await rep.locator('#rr-shipped').fill(daysLater(0))
  await rep.locator('#rr-shipped').press('Enter')
  await rep.locator('#rr-carrier').fill('快递')
  await rep.locator('#rr-tracking').fill('WAY-RP-E2E')
  await rep.getByRole('button', { name: '回复品牌方' }).click()
  await toast(page, '换货安排已回复')
  await expect(card).toContainText('WAY-RP-E2E')

  // 从总览进换货跟踪，先收一部分
  await login(page, 'purchase1')
  const todo = page.locator('li').filter({ hasText: '换货已发出，待收货' }).filter({ hasText: returnNo })
  await todo.getByRole('button', { name: '去处理' }).click()
  await expect(page).toHaveURL(/supplier-returns\?tab=replacements$/)
  const waiting = page.locator('.el-table__row').filter({ hasText: returnNo })
  await expect(waiting).toContainText('WAY-RP-E2E')
  // 有门户账号的不能代登记
  await expect(waiting.getByRole('button', { name: '登记回复' })).toHaveCount(0)
  await waiting.getByRole('button', { name: '收货' }).click()
  const rv = dialog(page, `换货收货：${returnNo}`)
  await expect(rv.locator('#rp-qty')).toHaveValue('6.0000')
  await rv.locator('#rp-qty').fill('4')
  await rv.locator('#rp-ext').fill('HC-RP-BAD')
  await expect(rv).toContainText('和退回的那批批号相同')
  await rv.locator('#rp-ext').fill('HC-RP-NEW')
  expect(await axe(rv)).toEqual([])
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '换货已收')
  await expect(waiting).toContainText('已换回 4')

  // 剩下的不换了
  await waiting.getByRole('button', { name: '不再换货' }).click()
  const box = page.locator('.el-message-box')
  await box.getByRole('textbox').fill('供应商没货了')
  await box.getByRole('button', { name: '不再换货' }).click()
  await toast(page, '已改为不再换货')
  await expect(waiting).toHaveCount(0)
  await page.goto(`/supplier-returns?no=${returnNo}`)
  await expect(row).toContainText('不再换货：供应商没货了')
  await expect(row.getByRole('button', { name: '改为换货' })).toBeVisible()

  const [ret] = await api(page, `/supplier-returns?returnNo=${returnNo}`)
  const newNo = ret.replacement.batches[0].batchNo
  expect(Number((await api(page, '/stock')).find((x) => x.batchNo === newNo).qty)).toBe(4)
  await page.goto(`/trace?no=${newNo}`)
  await expect(page.getByText(`顶替退供单 ${returnNo} 退回的批次 ${batchNo}`)).toBeVisible()
})

test('新供应商先审核再下单；改价高于协议价要另一人签批；没有门户账号的凭回签单确认对账，财务可撤回审批', async ({ page }) => {
  test.setTimeout(180_000)
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/master?tab=partners')
  await page.getByRole('button', { name: '新增往来单位' }).click()
  const pt = dialog(page, '往来单位')
  await expect(pt).toContainText('不在名录内，不能下单')
  await expect(pt.locator('#pt-qualified')).toHaveCount(0)
  await pt.locator('#pt-code').fill('SUP-NEW-E2E')
  await pt.locator('#pt-name').fill('新开发供应商')
  await pt.getByRole('button', { name: '保存', exact: true }).click()
  await toast(page, '质量部审核合格后才能下单')

  await login(page, 'qa1')
  await page.goto('/qms?tab=audits')
  await page.locator('.el-table__row').filter({ hasText: 'SUP-NEW-E2E' }).getByRole('button', { name: '登记审核' }).click()
  const ad = dialog(page, '登记供应商审核')
  await expect(ad).toContainText('签批后这家单位列入合格名录')
  await ad.locator('#ad-auditor').fill('质量部')
  await ad.locator('#ad-pwd').fill(DEMO)
  await ad.getByRole('button', { name: '签批审核结论' }).click()
  await toast(page, '审核结论已签批')

  // 协议价 10 元，下单、改价
  await login(page, 'purchase1')
  const poNo = await page.evaluate(async () => {
    const headers = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const call = async (url, body) => {
      const r = await fetch(`/api${url}`, body ? { method: 'POST', headers, body: JSON.stringify(body) } : { headers })
      const j = await r.json()
      if (!r.ok) throw new Error(`${url}: ${j.message}`)
      return j
    }
    const supplierId = (await call('/partners')).find((p) => p.code === 'SUP-NEW-E2E').id
    const itemId = (await call('/items')).find((i) => i.code === 'RM-GLY-002').id
    await call('/supplier-prices', { supplierId, itemId, unitPrice: 10, taxRate: 13, validFrom: '2026-01-01' })
    return (await call('/purchase-orders', { supplierId, lines: [{ itemId, qty: 5 }] })).poNo
  })
  await page.goto('/purchase')
  const order = page.locator('.el-table__row').filter({ hasText: poNo })
  await order.getByRole('button', { name: '单价' }).click()
  const pr = dialog(page, `单价：${poNo}`)
  await pr.locator('input[id^=pr-price]').fill('12')
  await pr.locator('#pr-reason').fill('原料涨价')
  await pr.getByRole('button', { name: '保存单价' }).click()
  await toast(page, '等另一位同事签批后生效')
  const pending = page.locator('.el-card').filter({ hasText: '待签批的改价' })
  await expect(pending).toContainText('协议价 ¥10')
  await expect(pending.getByRole('button', { name: '同意' })).toHaveCount(0)
  await expect(pending.getByRole('button', { name: '撤回' })).toBeVisible()

  await login(page, 'finance1')
  await page.goto('/purchase')
  await pending.getByRole('button', { name: '同意' }).click()
  const dec = dialog(page, `同意改价：${poNo}`)
  await dec.locator('#pc-password').fill(DEMO)
  await dec.getByRole('button', { name: '签批新单价' }).click()
  await toast(page, '新单价已生效')
  await expect(pending).toHaveCount(0)
  await expect(order).toContainText('¥12')

  // 收货、放行后生成对账单：没有门户账号，凭回签单确认
  await login(page, 'purchase1')
  await page.goto('/purchase')
  await order.getByRole('button', { name: '收货' }).click()
  const rv = dialog(page, `收货：${poNo}`)
  await rv.locator('input[id^=rv-ext]').fill('NEW-LOT-1')
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '已收货')
  await login(page, 'qa1')
  await page.goto('/quality')
  await page.locator('.el-table__row').filter({ hasText: 'NEW-LOT-1' }).getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, '物料检验放行')
  await qc.locator('#qc-report').fill('R-NEW-1')
  await qc.locator('#qc-note').fill('合格')
  await qc.locator('#qc-password').fill(DEMO)
  await qc.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已放行')

  await login(page, 'purchase1')
  const statementNo = await page.evaluate(async (no) => {
    const headers = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const po = (await (await fetch('/api/purchase-orders', { headers })).json()).find((x) => x.poNo === no)
    const day = new Date(Date.now() + 8 * 3600 * 1000).toISOString().slice(0, 10)
    const r = await fetch('/api/statements', { method: 'POST', headers, body: JSON.stringify({ supplierId: po.supplierId, periodTo: day }) })
    const j = await r.json()
    if (!r.ok) throw new Error(j.message)
    return j.statementNo
  }, poNo)
  await page.goto('/settlement')
  const st = page.locator('.el-table__row').filter({ hasText: statementNo })
  await st.getByRole('button', { name: '凭回签单确认' }).click()
  const of = dialog(page, `凭回签单确认：${statementNo}`)
  await of.locator('#of-ref').fill('盖章件 2026-12')
  await of.locator('#of-password').fill(DEMO)
  await of.getByRole('button', { name: '确认对账' }).click()
  await toast(page, '已确认，可以登记发票')
  await page.evaluate(async (no) => {
    const headers = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const s = (await (await fetch(`/api/statements?statementNo=${no}`, { headers })).json())[0]
    const day = new Date(Date.now() + 8 * 3600 * 1000).toISOString().slice(0, 10)
    const r = await fetch(`/api/statements/${s.id}/invoice`, { method: 'POST', headers, body: JSON.stringify({ invoiceNo: 'INV-NEW-E2E', invoiceDate: day, amount: s.totalAmount }) })
    if (!r.ok) throw new Error((await r.json()).message)
  }, statementNo)
  await login(page, 'finance1')
  await page.goto('/settlement')
  await st.getByRole('button', { name: '审批', exact: true }).click()
  await page.locator('#ap-password').fill(DEMO)
  await dialog(page, statementNo).getByRole('button', { name: /审批/ }).click()
  await toast(page, '已审批')
  await st.getByRole('button', { name: '撤回审批' }).click()
  const wd = dialog(page, `撤回审批：${statementNo}`)
  await wd.locator('#wd-reason').fill('批次要退货')
  await wd.locator('#wd-password').fill(DEMO)
  await wd.getByRole('button', { name: '签批撤回' }).click()
  await toast(page, '审批已撤回')
  await expect(st.getByRole('button', { name: '审批', exact: true })).toBeVisible()

  // 放行后冻结的物料，质检可以直接判不合格
  const batchNo = await page.evaluate(async (password) => {
    const json = { 'Content-Type': 'application/json' }
    const { token } = await (await fetch('/api/auth/login', { method: 'POST', headers: json, body: JSON.stringify({ username: 'qa1', password }) })).json()
    const headers = { ...json, Authorization: `Bearer ${token}` }
    const batch = (await (await fetch('/api/batches', { headers })).json()).find((b) => b.extBatchNo === 'NEW-LOT-1')
    const r = await fetch('/api/quality/freeze', { method: 'POST', headers, body: JSON.stringify({ batchNos: [batch.batchNo], reason: '投诉调查', password }) })
    if (!r.ok) throw new Error((await r.json()).message)
    return batch.batchNo
  }, DEMO)
  await login(page, 'qa1')
  await page.goto('/quality')
  await page.locator('.el-table__row').filter({ hasText: batchNo }).getByRole('button', { name: '判不合格' }).click()
  const rj = dialog(page, `冻结物料判不合格：${batchNo}`)
  await expect(rj.getByText('合格，放行', { exact: true })).toHaveCount(0)
  await rj.locator('#qc-report').fill('R-NEW-2')
  await rj.locator('#qc-note').fill('复检不合格')
  await rj.locator('#qc-password').fill(DEMO)
  await rj.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已判定不合格')
})

test('采购规则：质量安全负责人改有条件合格能否下单，财务改免签额度，都留下记录', async ({ page }) => {
  test.setTimeout(150_000)
  await login(page, 'admin', 'Admin@123456')
  const supplierId = await page.evaluate(async () => {
    const r = await fetch('/api/partners', { method: 'POST', headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ code: 'SUP-COND-E2E', name: '有条件供应商', kind: 'SUPPLIER' }) })
    return (await r.json()).id
  })
  await login(page, 'qa1')
  await page.goto('/qms?tab=audits')
  await page.locator('.el-table__row').filter({ hasText: 'SUP-COND-E2E' }).getByRole('button', { name: '登记审核' }).click()
  const ad = dialog(page, '登记供应商审核')
  await ad.locator('.el-form-item').filter({ hasText: '结论' }).first().locator('.el-select').click()
  await page.getByRole('option', { name: '有条件合格' }).click()
  await expect(ad).toContainText('仍然不能下单')
  await ad.locator('#ad-auditor').fill('质量部')
  await ad.locator('.el-form-item').filter({ hasText: '发现的问题' }).locator('textarea').fill('缺一份检测报告')
  await ad.locator('#ad-pwd').fill(DEMO)
  await ad.getByRole('button', { name: '签批审核结论' }).click()
  await toast(page, '审核结论已签批')
  // 质量检验能看，不能改；看不到免签额度
  await page.goto('/purchase-rules')
  await expect(page.getByText('由质量安全负责人修改')).toHaveCount(6)
  await expect(page.getByRole('button', { name: '改为可以下单' })).toHaveCount(0)
  await expect(page.getByText('采购改价的免签额度')).toHaveCount(0)

  const usable = async () => (await api(page, '/partners')).find((p) => p.id === supplierId).usable
  const change = async (button, title, note) => {
    await page.goto('/purchase-rules')
    await page.locator('.el-card').filter({ hasText: '有条件合格' }).first().getByRole('button', { name: button }).click()
    const d = dialog(page, title)
    await expect(d).toContainText('SUP-COND-E2E')
    await d.locator('#cd-reason').fill(note)
    await d.locator('#cd-password').fill(DEMO)
    await d.getByRole('button', { name: '签批修改' }).click()
    await toast(page, '规则已修改')
  }
  await login(page, 'qso1')
  expect(await usable()).toBe(false)
  await change('改为可以下单', '改为：有条件合格可以下单', '先小批量试用')
  await expect(page.locator('.el-table__row').filter({ hasText: '先小批量试用' })).toContainText('不能下单 → 可以下单')
  expect(await usable()).toBe(true)
  await change('改为不能下单', '改为：有条件合格不能下单', '试用结束')
  await expect(page.locator('.el-table__row').filter({ hasText: '试用结束' })).toBeVisible()
  expect(await usable()).toBe(false)

  await login(page, 'finance1')
  await page.goto('/purchase-rules')
  await expect(page.getByRole('button', { name: '改为可以下单' })).toHaveCount(0)
  await page.getByRole('button', { name: '修改免签额度' }).click()
  const rf = dialog(page, '修改免签额度')
  await rf.getByText('按金额', { exact: true }).click()
  await rf.locator('#rf-amount').fill('500')
  await rf.locator('#rf-reason').fill('零星涨价')
  await rf.locator('#rf-password').fill(DEMO)
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const axe = (el) => page.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => v.id), el)
  expect(await axe('.el-dialog')).toEqual([])
  await rf.getByRole('button', { name: '签批修改' }).click()
  await toast(page, '免签额度已修改')
  await expect(page.getByText('现在：每张单累计多付不超过 500 元')).toBeVisible()
  expect(await axe('main')).toEqual([])
  await page.getByRole('button', { name: '修改免签额度' }).click()
  await rf.getByText('不免签', { exact: true }).click()
  await rf.locator('#rf-reason').fill('恢复默认')
  await rf.locator('#rf-password').fill(DEMO)
  await rf.getByRole('button', { name: '签批修改' }).click()
  await expect(page.getByText('现在：不免签')).toBeVisible()
})

test('采购单审批和变更：达到审批线的另一人批准后供应商才看得到，变更出新版本并能打印', async ({ page }) => {
  test.setTimeout(180_000)
  await page.addInitScript(() => { window.open = (u) => { window.__opened = u } })
  const setLine = async (amount, note) => {
    await login(page, 'finance1')
    await page.goto('/purchase-rules')
    await page.getByRole('button', { name: '修改审批线' }).click()
    const d = dialog(page, '修改采购单审批线')
    await d.locator('#ap-from').fill(amount)
    await d.locator('#ap-reason').fill(note)
    await d.locator('#ap-password').fill(DEMO)
    await d.getByRole('button', { name: '签批修改' }).click()
    await toast(page, '审批线已修改')
  }
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return page.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id} ${v.nodes[0].target[0]}`), el)
  }
  await setLine('1000', '超过一千元要审批')
  await expect(page.locator('.el-table__row').filter({ hasText: '超过一千元要审批' })).toBeVisible()

  // 下单：10 × 200，没有协议价
  await login(page, 'purchase1')
  const created = await page.evaluate(async () => {
    const headers = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const call = async (url, body) => {
      const r = await fetch(`/api${url}`, body ? { method: 'POST', headers, body: JSON.stringify(body) } : { headers })
      const j = await r.json()
      if (!r.ok) throw new Error(`${url}: ${j.message}`)
      return j
    }
    const from = (await call('/purchase-orders')).find((p) => p.supplierHasPortal && p.lines.some((l) => l.itemCode.startsWith('RM-')))
    const line = from.lines.find((l) => l.itemCode.startsWith('RM-'))
    return call('/purchase-orders', { supplierId: from.supplierId, lines: [{ itemId: line.itemId, qty: 10, unitPrice: 200, taxRate: 13 }] })
  })
  const poNo = created.poNo
  await page.goto('/purchase')
  const card = page.locator('.el-card').filter({ hasText: '待审批的采购单和变更' })
  const wait = card.locator('.el-table__row').filter({ hasText: poNo })
  const order = page.locator('.el-card').filter({ hasNotText: '待审批的采购单和变更' }).locator('.el-table__row').filter({ hasText: poNo }).last()
  await expect(wait).toContainText('等另一位同事审批')
  await expect(wait.getByRole('button', { name: '批准' })).toHaveCount(0)
  await expect(order).toContainText('待审批')
  await expect(order.getByRole('button', { name: '收货' })).toHaveCount(0)
  await login(page, 'sup1')
  await expect(page.locator('body')).toContainText('PO')
  await expect(page.getByText(poNo)).toHaveCount(0)

  await login(page, 'finance1')
  await page.goto('/purchase')
  await wait.getByRole('button', { name: '批准' }).click()
  const pa = dialog(page, `批准采购单：${poNo}`)
  await pa.locator('#pa-password').fill(DEMO)
  await pa.getByRole('button', { name: '批准采购单' }).click()
  await toast(page, `${poNo} 已批准`)
  await expect(wait).toHaveCount(0)
  await expect(order).toContainText('finance1 已审批')

  // 加数量：批准前照原来的内容执行
  await login(page, 'purchase1')
  await page.goto('/purchase')
  const more = async (name) => {
    await order.getByRole('button', { name: `${poNo} 更多操作` }).click()
    await page.getByRole('menuitem', { name }).click()
  }
  await more('改数量、加物料')
  const ch = dialog(page, `变更采购单：${poNo}`)
  await ch.getByRole('button', { name: '加物料' }).click()
  expect(await axe('.el-dialog')).toEqual([])
  await ch.getByRole('button', { name: '删除这一行' }).click()
  await ch.locator('input[id^=ch-qty]').fill('12')
  await ch.locator('#ch-reason').fill('备安全库存')
  await ch.getByRole('button', { name: '保存变更' }).click()
  await toast(page, '等另一位同事批准后生效')
  await expect(order).toContainText('有变更待审批')
  await expect(order).toContainText('/ 10')
  await login(page, 'finance1')
  await page.goto('/purchase')
  await expect(wait).toContainText('备安全库存')
  expect(await axe('main')).toEqual([])
  await wait.getByRole('button', { name: '批准' }).click()
  const pc = dialog(page, `批准变更：${poNo}`)
  await pc.locator('#pa-password').fill(DEMO)
  await pc.getByRole('button', { name: '批准变更' }).click()
  await toast(page, `${poNo} 已批准`)
  await expect(order).toContainText('第 2 版')
  await expect(order).toContainText('/ 12')
  await more('变更记录')
  await expect(dialog(page, `变更记录：${poNo}`)).toContainText('备安全库存')
  await dialog(page, `变更记录：${poNo}`).getByRole('button', { name: '关闭此对话框' }).click()

  await more('打印采购单')
  await page.goto(await page.evaluate(() => window.__opened))
  await expect(page.locator('.doc')).toContainText(`${poNo}（第 2 版）`)
  await expect(page.locator('.doc')).toContainText('2,400')
  await expect(page.locator('.doc')).toContainText('审批：finance1')
  expect(await axe('.print-page')).toEqual([])

  await login(page, 'sup1')
  const mine = page.locator('.el-card, .glass').filter({ hasText: poNo }).last()
  await expect(mine).toContainText('第 2 版')
  await expect(mine).toContainText('采购单有变更，请核对后重新确认')

  await setLine('', '恢复不按金额审批')
})

test('合格名录：采购登记，质量安全负责人批量签批，下单收货放行时核对生产企业', async ({ page }) => {
  test.setTimeout(150_000)
  await login(page, 'admin', 'Admin@123456')
  const { supplierId } = await page.evaluate(async () => {
    const h = { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` }
    const post = async (url, body) => (await (await fetch(`/api${url}`, { method: 'POST', headers: h, body: JSON.stringify(body) })).json()).id
    return {
      supplierId: await post('/partners', { code: 'SUP-AML-E2E', name: '名录供应商', kind: 'SUPPLIER' }),
      itemId: await post('/items', { code: 'RM-AML-E2E', name: '名录原料', itemType: 'RM', unit: 'kg', shelfMonths: 24, active: true })
    }
  })
  await qualify(page, supplierId)
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return page.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => v.id), el)
  }
  const pick = async (locator, name) => {
    await locator.click()
    await page.getByRole('option', { name }).click()
  }

  await login(page, 'purchase1')
  for (const maker of ['甲原料厂', '乙原料厂']) {
    await page.goto('/qms?tab=approved')
    await page.getByRole('button', { name: '登记名录' }).click()
    const d = dialog(page, '登记合格名录')
    await pick(d.locator('.el-form-item').filter({ hasText: '供应商' }).first().locator('.el-select'), 'SUP-AML-E2E 名录供应商')
    await pick(d.locator('.el-form-item').filter({ hasText: '物料' }).first().locator('.el-select'), 'RM-AML-E2E 名录原料')
    await d.locator('#aml-maker').fill(maker)
    await d.locator('#aml-quality').fill('符合内控标准，每批附检验报告')
    await d.locator('#aml-basis').fill('样品检验合格')
    expect(await axe('.el-dialog')).toEqual([])
    await d.getByRole('button', { name: '保存名录' }).click()
    await toast(page, '已登记，待质量安全负责人签批')
  }
  // 关掉的弹窗还留在页面里，只看显示出来的行；弹窗正在关的时候也算显示，先等它关完
  const row = (text) => page.locator('.el-table__row:visible').filter({ hasText: text })
  // 采购看不到签批入口
  await expect(page.getByRole('button', { name: /^批量签批/ })).toHaveCount(0)

  await login(page, 'qso1')
  await page.goto('/qms?tab=approved')
  await page.getByRole('button', { name: /^批量签批/ }).click()
  const sg = dialog(page, '批量签批合格名录')
  await expect(sg.locator('.el-table__row').filter({ hasText: '名录供应商' })).toHaveCount(2)
  await sg.locator('#aml-sign-password').fill(DEMO)
  await sg.getByRole('button', { name: /^签批 \d+ 条$/ }).click()
  await toast(page, '列入合格名录')
  await expect(sg).toBeHidden()
  await expect(row('甲原料厂')).toContainText('在名录内')
  expect(await axe('main')).toEqual([])

  // 下单：名录里有两家，写了别家的要提示
  await login(page, 'purchase1')
  await page.goto('/purchase')
  await page.getByRole('button', { name: '新建采购单' }).click()
  const po = dialog(page, '新建采购单')
  await pick(po.locator('.el-select').filter({ has: page.locator('#po-supplier') }), '名录供应商')
  await pick(po.locator('.el-select').filter({ has: page.locator('#po-item-0') }), 'RM-AML-E2E 名录原料')
  await po.locator('#po-qty-0').fill('10')
  await expect(po.locator('#po-maker-0')).toHaveAttribute('placeholder', /名录内有 2 家/)
  await po.locator('#po-maker-0').fill('丙原料厂')
  await expect(po.getByText('名录内的是 甲原料厂、乙原料厂')).toBeVisible()
  await po.locator('#po-maker-0').fill('甲 原料厂')
  await expect(po.getByText('名录内的是')).toHaveCount(0)
  expect(await axe('.el-dialog')).toEqual([])
  await po.getByRole('button', { name: '保存采购单' }).click()
  await toast(page, '已保存')
  await expect(row('名录供应商')).toContainText('甲原料厂 生产')

  // 收货：实际是另一家生产的，和采购单对不上要提示；先不填，放行前补登
  await row('名录供应商').getByRole('button', { name: '收货' }).click()
  const rv = dialog(page, '收货：')
  await rv.locator('input[id^=rv-ext]').fill('AML-LOT-1')
  await rv.locator('input[id^=rv-maker]').fill('乙原料厂')
  await expect(rv.getByText('采购单写的是 甲原料厂')).toBeVisible()
  await rv.locator('input[id^=rv-maker]').fill('')
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '已收货')

  await login(page, 'qa1')
  await page.goto('/quality')
  await expect(row('名录原料')).toContainText('没有登记生产企业')
  await row('名录原料').getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, '物料检验放行')
  await expect(qc.getByText('没有登记生产企业，名录内的是 甲原料厂、乙原料厂，请核对后再放行')).toBeVisible()
  await qc.getByRole('button', { name: '登记生产企业' }).click()
  const mk = dialog(page, '登记生产企业：')
  await mk.locator('#mk-maker').fill('乙原料厂')
  await mk.getByRole('button', { name: '保存生产企业' }).click()
  await toast(page, '来源在合格名录内')
  await expect(qc.getByText('请核对后再放行')).toHaveCount(0)
  await qc.locator('#qc-report').fill('COA-AML')
  await qc.locator('#qc-note').fill('外观、含量合格')
  await qc.locator('#qc-password').fill(DEMO)
  await qc.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已放行')

  // 移出一家以后，这家不能再下单
  await login(page, 'qso1')
  await page.goto('/qms?tab=approved')
  await page.getByPlaceholder('搜索供应商、物料、生产企业').fill('甲原料厂')
  await row('甲原料厂').getByRole('button', { name: /^查看/ }).click()
  await dialog(page, '合格名录：').getByRole('button', { name: '移出名录' }).click()
  const rt = dialog(page, '移出合格名录')
  await rt.locator('#aml-retire').fill('不再合作')
  await rt.locator('#aml-retire-password').fill(DEMO)
  await rt.getByRole('button', { name: '签批移出' }).click()
  await toast(page, '已移出名录')
  await expect(rt).toBeHidden()
  await expect(row('甲原料厂')).toContainText('已移出')

  // 采购规则：打开后没列入名录的不能下单和放行，签批前先看到会影响哪些来源
  await page.goto('/purchase-rules')
  await page.getByRole('button', { name: '改为拦住下单和放行' }).click()
  const ls = dialog(page, '没列入名录的不能下单和放行')
  await ls.locator('#ls-reason').fill('名录已补齐')
  await ls.locator('#ls-password').fill(DEMO)
  expect(await axe('.el-dialog')).toEqual([])
  await ls.getByRole('button', { name: '签批修改' }).click()
  await toast(page, '已改为不能下单和放行')
  await expect(page.getByText('现在：不能下单，不能检验放行')).toBeVisible()
  await page.getByRole('button', { name: '改为只提醒' }).click()
  const back = dialog(page, '没列入名录的只提醒')
  await back.locator('#ls-reason').fill('恢复默认')
  await back.locator('#ls-password').fill(DEMO)
  await back.getByRole('button', { name: '签批修改' }).click()
  await expect(page.locator('.el-card').filter({ hasText: '没列入合格名录的来源怎么处理' }).getByText('现在：只提醒')).toBeVisible()
})

test('来料验收和超收：收货时逐项登记，有不符的放行要写处理说明，没登记的补登和更正，超收按比例', async ({ page }) => {
  test.setTimeout(180_000)
  await login(page, 'admin', 'Admin@123456')
  const post = (path, body) => page.evaluate(async ([path, body]) => {
    const r = await fetch(`/api${path}`, { method: 'POST', headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
    if (!r.ok) throw new Error(await r.text())
    return r.status === 204 ? null : r.json()
  }, [path, body])
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return page.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}: ${v.nodes[0].html.slice(0, 160)}`), el)
  }
  const row = (text) => page.locator('.el-table__row').filter({ hasText: text })
  const choose = (box, item, result) => box.getByRole('radiogroup', { name: new RegExp(`${item}$`) }).locator('.el-radio-button').filter({ hasText: new RegExp(`^${result}$`) }).click()
  const supplierId = (await api(page, '/partners')).find((p) => p.code === 'SUP-HC').id
  const rm = await post('/items', { code: 'RM-RCK-E2E', name: '验收原料', itemType: 'RM', unit: 'kg', shelfMonths: 24, banned: false, active: true })
  const pk = await post('/items', { code: 'PK-RCK-E2E', name: '验收彩盒', itemType: 'PK', unit: '个', shelfMonths: 24, banned: false, active: true })
  const poNo = (await post('/purchase-orders', { supplierId, lines: [{ itemId: rm.id, qty: 10 }, { itemId: pk.id, qty: 1000 }] })).poNo

  // 财务设超收比例
  await login(page, 'finance1')
  await page.goto('/purchase-rules')
  await page.getByRole('button', { name: '修改超收比例' }).click()
  const ov = dialog(page, '修改超收比例')
  await ov.locator('#ov-pk').fill('3')
  await ov.locator('#ov-reason').fill('印刷包材按批量交货')
  await ov.locator('#ov-password').fill(DEMO)
  expect(await axe('.el-dialog')).toEqual([])
  await ov.getByRole('button', { name: '签批修改' }).click()
  await toast(page, '超收比例已修改')
  await expect(page.getByText('原料不能超收，包材最多超收 3%').first()).toBeVisible()

  // 收货：原料登记验收，标签不符；彩盒多收 20，先不登记
  await login(page, 'purchase1')
  await page.goto('/purchase')
  await row(poNo).getByRole('button', { name: '收货' }).click()
  const rv = dialog(page, '收货：')
  await expect(rv.getByText('允许超收 3%，最多收 1,030')).toBeVisible()
  await rv.locator('#rv-delivery').fill('SH-E2E-1')
  await rv.locator('input[id^=rv-ext]').nth(0).fill('RCK-RM-1')
  await rv.locator('input[id^=rv-ext]').nth(1).fill('RCK-PK-1')
  await rv.locator('input[id^=rv-qty]').nth(1).fill('1020')
  await rv.locator('input[id^=rv-qty]').nth(1).blur()
  await expect(rv.getByText('比未收数量多 20 个')).toBeVisible()
  await choose(rv, '验收原料：物料标签', '不符')
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '来料验收还没选“送货票证”')
  await rv.getByRole('button', { name: '验收原料 其余各项都符合' }).click()
  await choose(rv, '验收原料：进口检验检疫证明', '不适用')
  await rv.getByLabel('验收原料：不符的具体情况').fill('标签批号和检验报告不一致')
  expect(await axe('.el-dialog')).toEqual([])
  await rv.getByRole('button', { name: '确认收货' }).click()
  await toast(page, '还有 1 批没登记来料验收')

  // 补登彩盒，再更正一次
  await page.getByRole('tab', { name: '来料验收' }).click()
  await expect(row('验收原料')).toContainText('有不符')
  await row('验收彩盒').getByRole('button', { name: /^登记/ }).click()
  const rc = dialog(page, '来料验收：')
  for (const item of ['送货票证', '物料标签', '出厂合格证明', '外包装']) await choose(rc, item, '符合')
  expect(await axe('.el-dialog')).toEqual([])
  await rc.getByRole('button', { name: '保存验收记录' }).click()
  await toast(page, '验收记录已保存')
  await expect(rc).toBeHidden()
  await row('验收彩盒').getByRole('button', { name: /^查看/ }).click()
  await rc.getByRole('button', { name: '更正验收记录' }).click()
  await rc.locator('#rc-delivery').fill('SH-E2E-2')
  await rc.locator('#rc-reason').fill('漏填送货单号')
  await rc.getByRole('button', { name: '保存验收记录' }).click()
  await expect(rc).toBeHidden()
  await row('验收彩盒').getByRole('button', { name: /^查看/ }).click()
  await expect(rc.getByText('SH-E2E-2')).toBeVisible()
  await expect(rc.getByText('原因：漏填送货单号')).toBeVisible()
  await rc.getByRole('button', { name: '关闭', exact: true }).click()
  expect(await axe('main')).toEqual([])

  // 放行：有不符的要写处理说明
  await login(page, 'qa1')
  await page.goto('/quality')
  await row('验收原料').getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, '物料检验放行')
  await expect(qc.getByText('有不符：标签批号和检验报告不一致')).toBeVisible()
  await qc.locator('#qc-report').fill('COA-RCK')
  await qc.locator('#qc-note').fill('外观、含量合格')
  await qc.locator('#qc-password').fill(DEMO)
  await qc.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '写明怎么处理的')
  await qc.locator('#qc-receipt-note').fill('供应商补发了更正后的检验报告')
  expect(await axe('.el-dialog')).toEqual([])
  await qc.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已放行')

  // 质量安全负责人改成没有记录的不能放行，再改回来
  await login(page, 'qso1')
  await page.goto('/purchase-rules')
  for (const [button, title] of [['改为不能放行', '没有验收记录的不能放行'], ['改为只提醒', '没有验收记录的只提醒']]) {
    await page.locator('.el-card').filter({ hasText: '验收记录' }).getByRole('button', { name: button }).click()
    const d = dialog(page, title)
    await d.locator('#rc-rule-reason').fill('测试开关')
    await d.locator('#rc-rule-password').fill(DEMO)
    await d.getByRole('button', { name: '签批修改' }).click()
    await expect(d).toBeHidden()
  }
})

test('供应商合同和证照：登记签批合同，换证，评估条件变化，给审核补登整改，没有合同的可以改成不能下单', async ({ page }) => {
  test.setTimeout(180_000)
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return page.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id} ${v.nodes[0].target[0]}`), el)
  }
  const row = (text) => page.locator('main .el-table__row:visible').filter({ hasText: text }).first()
  const pick = async (id, text) => {
    await page.locator('.el-select').filter({ has: page.locator(`#${id}`) }).click()
    await page.locator('.el-select-dropdown__item:visible').filter({ hasText: text }).first().click()
  }
  const dialogBox = '.el-overlay:not([style*="display: none"]) .el-dialog'

  // 新供应商：合格，还没有合同
  await login(page, 'admin', 'Admin@123456')
  const supplierId = await page.evaluate(async () => {
    const r = await fetch('/api/partners', { method: 'POST', headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ code: 'SUP-FILE-E2E', name: '合同走查供应商', kind: 'SUPPLIER' }) })
    return (await r.json()).id
  })
  await qualify(page, supplierId)

  await login(page, 'purchase1')
  await page.goto('/purchase')
  await page.getByRole('button', { name: '新建采购单' }).click()
  await pick('po-supplier', '合同走查供应商')
  await expect(dialog(page, '新建采购单').locator('.file-note').filter({ hasText: '合同' })).toBeVisible()

  // 登记合同、传扫描件、提交
  await page.goto('/supplier-files')
  await expect(page.getByText(/家合格供应商还缺合同/)).toBeVisible()
  await page.getByRole('button', { name: '登记合同' }).click()
  await pick('sc-supplier', '合同走查供应商')
  await page.locator('#sc-title').fill('E2E 原料采购合同')
  expect(await axe(dialogBox)).toEqual([])
  await dialog(page, '登记合同').getByRole('button', { name: '保存草稿' }).click()
  await toast(page, '请上传扫描件后提交签批')
  const ct = page.getByRole('dialog', { name: /^采购合同 CG/ })
  await ct.getByRole('button', { name: '提交签批' }).click()
  // 等这次提交被拒的提示，不能只写“扫描件”：保存草稿的提示里也有，会在提交还没回来时就上传，变成直接提交成功
  await toast(page, '还没有上传双方签字盖章的扫描件')
  await ct.locator('input[type=file]').setInputFiles(pdfFile('采购合同.pdf'))
  await toast(page, '已上传 采购合同.pdf')
  await ct.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '已提交')

  // 证照：登记、换证
  await page.goto('/supplier-files?tab=licenses')
  await page.getByRole('button', { name: '登记证照' }).click()
  await pick('sl-supplier', '合同走查供应商')
  await pick('sl-type', '经营许可证')
  await page.locator('#sl-no').fill('E2E-LIC-1')
  await page.locator('#sl-expires').fill('2020-01-31')
  await page.locator('#sl-expires').press('Enter')
  await dialog(page, '登记证照').getByText('下单必需，过期后不能下单').click()
  expect(await axe(dialogBox)).toEqual([])
  await dialog(page, '登记证照').getByRole('button', { name: '登记证照' }).click()
  await toast(page, '证照已登记')
  await page.getByRole('dialog', { name: '合同走查供应商' }).getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row('E2E-LIC-1')).toContainText('已过期')
  await page.goto('/purchase')
  await page.getByRole('button', { name: '新建采购单' }).click()
  await pick('po-supplier', '合同走查供应商')
  await expect(dialog(page, '新建采购单').getByText(/E2E-LIC-1.*过期，不能下单/)).toBeVisible()
  await page.goto('/supplier-files?tab=licenses')
  await row('E2E-LIC-1').getByRole('button', { name: '换证' }).click()
  await page.locator('#sl-no').fill('E2E-LIC-2')
  await dialog(page, '换证：').getByRole('button', { name: '登记新证照' }).click()
  await toast(page, '新证照已登记')
  await page.getByRole('dialog', { name: '合同走查供应商' }).getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row('E2E-LIC-2')).toContainText('长期')
  await expect(row('E2E-LIC-1')).toHaveCount(0)

  // 条件变化：采购登记
  await page.goto('/supplier-files?tab=changes')
  await page.getByRole('button', { name: '登记变化' }).click()
  await pick('sg-supplier', '合同走查供应商')
  const cr = dialog(page, '登记供应商条件变化')
  await cr.locator('.el-checkbox').first().click()
  await pick('sg-source', '供应商告知')
  await page.locator('#sg-desc').fill('E2E 换了生产车间')
  expect(await axe(dialogBox)).toEqual([])
  await cr.getByRole('button', { name: '登记变化' }).click()
  await toast(page, '等质量部门评估')

  // 质量部评估为需要整改；再给有条件合格的审核补登整改
  await login(page, 'qa1')
  await page.goto('/supplier-files?tab=changes')
  await row('合同走查供应商').getByRole('button', { name: '评估' }).click()
  const as = page.getByRole('dialog', { name: /^评估 GB/ })
  await as.getByText('需要整改', { exact: true }).click()
  await as.locator('#sg-opinion').fill('新车间还没有洁净度检测报告')
  await as.locator('#sg-capa').fill('补交洁净度检测报告')
  await as.locator('#sg-owner').fill('采购部')
  await as.locator('#sg-pwd').fill(DEMO)
  expect(await axe(dialogBox)).toEqual([])
  await as.getByRole('button', { name: '签批评估' }).click()
  await expect(as).toBeHidden()
  await expect(row('合同走查供应商')).toContainText('CAPA CA')

  await page.goto('/qms?tab=audits')
  await row('SUP-FILE-E2E').getByRole('button', { name: '登记审核' }).click()
  const ad = dialog(page, '登记供应商审核')
  await ad.locator('.el-form-item').filter({ hasText: '结论' }).first().locator('.el-select').click()
  await page.getByRole('option', { name: '有条件合格' }).click()
  await ad.locator('#ad-auditor').fill('质量部')
  await ad.locator('.el-form-item').filter({ hasText: '发现的问题' }).locator('textarea').fill('E2E 缺检测报告')
  await ad.locator('#ad-capa').fill('E2E 一个月内补交检测报告')
  await ad.locator('#ad-pwd').fill(DEMO)
  await ad.getByRole('button', { name: '签批审核结论' }).click()
  await toast(page, '请填写整改负责人和期限')
  await ad.locator('#ad-capa-owner').fill('采购部')
  expect(await axe(dialogBox)).toEqual([])
  await ad.locator('#ad-capa').fill('')
  await ad.getByRole('button', { name: '签批审核结论' }).click()
  await toast(page, '审核结论已签批')
  await expect(row('E2E 缺检测报告')).toContainText('还没登记整改')
  await row('E2E 缺检测报告').getByRole('button', { name: '登记整改' }).click()
  const cp = dialog(page, '新建 CAPA')
  await cp.locator('.el-form-item').filter({ hasText: '负责人' }).locator('input').fill('采购部')
  await cp.getByRole('button', { name: '添加 CAPA' }).click()
  await toast(page, 'CAPA 已添加')
  await expect(row('E2E 缺检测报告')).toContainText(/整改：CA/)

  // 质量安全负责人签批合同，再把规则改成没有合同的不能下单、改回来
  await login(page, 'qso1')
  await page.goto('/supplier-files')
  await row('合同走查供应商').getByRole('button', { name: '签批' }).click()
  for (const box of await ct.locator('.el-checkbox').all()) await box.click()
  await ct.locator('#sc-pwd').fill(DEMO)
  expect(await axe(dialogBox)).toEqual([])
  await ct.getByRole('button', { name: '签批生效' }).click()
  await toast(page, '已签批生效')
  await expect(row('合同走查供应商')).toContainText('执行中')

  await page.goto('/purchase-rules')
  for (const [button, title] of [['改为不能下单', '没有采购合同的不能下单'], ['改为只提醒', '没有采购合同的只提醒']]) {
    await page.locator('.el-card').filter({ hasText: '没有采购合同的供应商能不能下单' }).getByRole('button', { name: button }).click()
    const d = dialog(page, title)
    await d.locator('#ct-reason').fill('E2E 测试开关')
    await d.locator('#ct-password').fill(DEMO)
    if (button === '改为不能下单') {
      await expect(d.getByText(/家合格供应商还缺合同/)).toBeVisible()
      expect(await axe(dialogBox)).toEqual([])
    }
    await d.getByRole('button', { name: '签批修改' }).click()
    await expect(d).toBeHidden()
  }
})

test('关键原料：登记签批目录，收到的批次登记留样，打印标签，没有留样的放行时提醒，可以改成不能放行', async ({ page }) => {
  test.setTimeout(180_000)
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return page.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id} ${v.nodes[0].target[0]}`), el)
  }
  const dialogBox = '.el-overlay:not([style*="display: none"]) .el-dialog'
  const row = (text) => page.locator('main .el-table__row:visible').filter({ hasText: text }).first()
  const send = (url, body) => page.evaluate(async ({ url, body }) => {
    const r = await fetch(`/api${url}`, { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` }, body: JSON.stringify(body) })
    if (!r.ok) throw new Error(await r.text())
    return r.json()
  }, { url, body })

  await login(page, 'admin', 'Admin@123456')
  const supplierId = (await send('/partners', { code: 'SUP-KM-E2E', name: '关键原料供应商', kind: 'SUPPLIER' })).id
  const itemId = (await send('/items', { code: 'RM-KM-E2E', name: '走查活性物', itemType: 'RM', unit: 'kg', shelfMonths: 24, active: true })).id
  await qualify(page, supplierId)

  // 质检登记，质量安全负责人签批
  await login(page, 'qa1')
  await page.goto('/qms?tab=keyMaterials')
  await page.getByRole('button', { name: '登记关键原料' }).click()
  const cr = dialog(page, '登记关键原料')
  await cr.locator('.el-select').click()
  await page.getByRole('option', { name: 'RM-KM-E2E 走查活性物' }).click()
  await cr.locator('#km-reason').fill('主要功效原料')
  await cr.locator('#km-spec').fill('纯度不低于 99%')
  await cr.locator('#km-storage').fill('密封避光，常温')
  await cr.locator('#km-qty').fill('0.2')
  await cr.locator('#km-keep').fill('6')
  await cr.locator('#km-basis').fill('全项检验两次的量')
  expect(await axe(dialogBox)).toEqual([])
  await cr.getByRole('button', { name: '保存登记' }).click()
  await toast(page, '待质量安全负责人签批')
  await expect(row('走查活性物')).toContainText('待签批')

  await login(page, 'qso1')
  await page.goto('/qms?tab=keyMaterials')
  await row('走查活性物').getByRole('button', { name: /^签批/ }).click()
  const dt = dialog(page, '关键原料：走查活性物')
  await dt.locator('#km-password').fill(DEMO)
  expect(await axe(dialogBox)).toEqual([])
  await dt.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '列入关键原料目录')
  await expect(row('走查活性物')).toContainText('在目录内')

  // 收两批，一批在台账登记留样，一批在放行时登记
  await login(page, 'admin', 'Admin@123456')
  const po = await send('/purchase-orders', { supplierId, orderDate: '2026-01-05', expectDate: '2027-01-05', lines: [{ itemId, qty: 20, unitPrice: 10 }] })
  const warehouseId = (await api(page, '/warehouses')).find((w) => w.kind === 'OWN').id
  const line = (await api(page, '/purchase-orders')).find((x) => x.id === po.id).lines[0]
  for (const ext of ['KM-LOT-1', 'KM-LOT-2']) {
    await send(`/purchase-orders/${po.id}/receipts`, { lines: [{ poLineId: line.id, warehouseId, qty: 10, extBatchNo: ext, mfgDate: '2026-11-01', makerName: '走查原料厂' }] })
  }

  await login(page, 'qa1')
  await page.goto('/qms?tab=rawSamples')
  await expect(page.getByText(/没有留样的，检验放行时只提醒/)).toBeVisible()
  const more = page.getByRole('button', { name: /^显示全部/ })
  if (await more.isVisible()) await more.click()
  await row('KM-LOT-1').getByRole('button', { name: /^登记/ }).click()
  const take = dialog(page, '登记留样：')
  await expect(take.locator('#rsp-qty')).toHaveValue('0.2000')
  await take.locator('#rsp-location').fill('留样室 原料柜 09')
  await take.getByRole('button', { name: '保存留样' }).click()
  await toast(page, '请确认留样已经密封')
  await take.getByText('留样已经密封、贴好标签').click()
  expect(await axe(dialogBox)).toEqual([])
  await take.getByRole('button', { name: '保存留样' }).click()
  await toast(page, '已登记，保存至')
  await expect(take).toBeHidden()
  await expect(row('留样室 原料柜 09')).toContainText('走查原料厂')

  // 标签有规定的几项
  await row('留样室 原料柜 09').getByRole('button', { name: /^查看/ }).click()
  const sample = dialog(page, '原料留样：')
  const [labels] = await Promise.all([page.waitForEvent('popup'), sample.getByRole('button', { name: '打印标签' }).click()])
  await expect(labels.locator('.label')).toHaveCount(1)
  for (const text of ['走查活性物', 'RM-KM-E2E', '走查原料厂', '纯度不低于 99%', '密封避光，常温', '使用期限至']) await expect(labels.locator('.label')).toContainText(text)
  await labels.close()

  await sample.getByRole('button', { name: '领用' }).click()
  await sample.locator('#rsp-use-qty').fill('0.05')
  await sample.locator('#rsp-reason').fill('含量复检')
  await sample.getByRole('button', { name: '确认领用' }).click()
  await toast(page, '已登记领用')
  await expect(sample).toContainText('含量复检')

  // 改成不能放行以后，没留样的不能签批；登记留样后可以
  await login(page, 'qso1')
  await page.goto('/purchase-rules')
  const flip = async (button, title) => {
    await page.locator('.el-card').filter({ hasText: '没有留样的关键原料能不能放行' }).getByRole('button', { name: button }).click()
    const d = dialog(page, title)
    await d.locator('#ks-reason').fill('E2E 测试开关')
    await d.locator('#ks-password').fill(DEMO)
    expect(await axe(dialogBox)).toEqual([])
    await d.getByRole('button', { name: '签批修改' }).click()
    await expect(d).toBeHidden()
  }
  await flip('改为不能放行', '没有留样的关键原料不能放行')

  await page.goto('/quality')
  await row('KM-LOT-2').getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, '物料检验放行')
  await expect(qc.getByText('还没有留样，不能放行')).toBeVisible()
  await expect(qc.getByRole('button', { name: '签批', exact: true })).toBeDisabled()
  await qc.getByRole('button', { name: '登记留样' }).click()
  await take.locator('#rsp-location').fill('留样室 原料柜 10')
  await take.getByText('留样已经密封、贴好标签').click()
  await take.getByRole('button', { name: '保存留样' }).click()
  await toast(page, '已登记，保存至')
  await expect(qc.getByText('还没有留样，不能放行')).toHaveCount(0)
  await expect(qc.getByText('留样室 原料柜 10')).toBeVisible()
  await expect(qc.getByRole('button', { name: '签批', exact: true })).toBeEnabled()
  expect(await axe(dialogBox)).toEqual([])

  await page.goto('/purchase-rules')
  await flip('改为只提醒', '没有留样的关键原料只提醒')
})

test('退供线下签收：采购从待办进入凭回单代录，批次追溯可查看', async ({ page }) => {
  test.setTimeout(120_000)
  await login(page, 'admin', 'Admin@123456')
  const item = (await api(page, '/items')).find((i) => i.code === 'RM-GLY-002').id
  const warehouseId = (await api(page, '/warehouses')).find((w) => w.code === 'WH-MAIN').id
  const supplierId = await page.evaluate(async () => {
    const response = await fetch('/api/partners', { method: 'POST', headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ code: 'SUP-RS-OFF-E2E', name: '线下回单供应商', kind: 'SUPPLIER' }) })
    return (await response.json()).id
  })
  await qualify(page, supplierId)
  const { batchNo, returnNo } = await page.evaluate(async ({ item, warehouseId, supplierId }) => {
    const headers = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const post = async (url, payload) => {
      const response = await fetch(`/api${url}`, { method: 'POST', headers, body: JSON.stringify(payload) })
      const result = await response.json()
      if (!response.ok) throw new Error(`${url}: ${result.message}`)
      return result
    }
    const po = await post('/purchase-orders', { supplierId, lines: [{ itemId: item, qty: 8 }] })
    const receipt = await post(`/purchase-orders/${po.id}/receipts`, {
      lines: [{ poLineId: po.lines[0].id, qty: 8, extBatchNo: 'OFFLINE-E2E-01', warehouseId }]
    })
    const batchNo = receipt.batchNos[0]
    const candidateResponse = await fetch(`/api/supplier-returns/candidates?supplierId=${supplierId}`, { headers })
    const candidate = (await candidateResponse.json()).find((c) => c.batchNo === batchNo)
    const ret = await post('/supplier-returns', { batchId: candidate.batchId, warehouseId, qty: 2, reason: '外包装破损' })
    return { batchNo, returnNo: ret.returnNo }
  }, { item, warehouseId, supplierId })

  const path = `/supplier-returns?no=${returnNo}`
  const row = page.locator('.el-table__row').filter({ hasText: returnNo })
  await login(page, 'qa1')
  await page.goto(path)
  await row.getByRole('button', { name: '签批', exact: true }).click()
  const approval = dialog(page, '签批退供')
  await approval.locator('#rs-password').fill(DEMO)
  await approval.getByRole('button', { name: '签批并扣库存' }).click()
  await toast(page, '库存已扣减')

  await login(page, 'purchase1')
  await page.goto(path)
  await expect(row.getByRole('button', { name: '代录签收' })).toHaveCount(0)
  await row.getByRole('button', { name: '登记物流' }).click()
  const ship = dialog(page, '登记退货物流：')
  await ship.locator('#rs-carrier').fill('供应商自提')
  await ship.locator('#rs-tracking').fill('HANDOVER-OFFLINE-E2E')
  await ship.getByRole('button', { name: '保存物流信息' }).click()
  await toast(page, '退货物流已登记')
  await page.goto('/')
  const todo = page.locator('li').filter({ hasText: '退供待代录签收' }).filter({ hasText: returnNo })
  await todo.getByRole('button', { name: '去处理' }).click()
  await row.getByRole('button', { name: '代录签收' }).click()
  const sign = dialog(page, '代录签收：')
  await sign.locator('#rs-receipt-reference').fill('POD-OFFLINE-E2E')
  await sign.locator('#rs-receipt-note').fill('纸质回单数量无误')
  await sign.locator('#rs-receipt-password').fill(DEMO)
  await sign.getByRole('button', { name: '登记签收' }).click()
  await toast(page, '线下签收已登记')
  await expect(row).toContainText('采购已代录签收')
  await expect(row).toContainText('POD-OFFLINE-E2E')
  await expect(row.getByRole('button', { name: '代录签收' })).toHaveCount(0)
  await page.goto(`/trace?no=${batchNo}`)
  const trace = page.locator('.el-card').filter({ has: page.locator('.el-card__header').getByText('退回供应商', { exact: true }) })
  await expect(trace).toContainText('采购代录')
  await trace.getByRole('link', { name: returnNo }).click()
  // 追溯页的库存流水表也有这张退供单号：等跳到退供页再找行
  await expect(page).toHaveURL(/supplier-returns/)
  await expect(row).toContainText('纸质回单数量无误')
})

test('合规资料：登记、上传、QSO 签批；全成分表；导入和停用法规目录', async ({ page }) => {
  test.setTimeout(240_000)
  await login(page, 'qa1')
  await page.goto('/compliance')
  // 示例：面霜有配方但没有资料
  const row = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' })
  await expect(row.getByText('未登记').first()).toBeVisible()
  await row.getByRole('button', { name: '全成分表' }).click()
  const ing = dialog(page, '全成分表草稿')
  await expect(ing.getByText('不能直接用于标签')).toBeVisible()
  await expect(ing.locator('.el-table__row').first()).toContainText('角鲨烷')
  await ing.getByRole('button', { name: '关闭', exact: true }).click()

  await row.getByRole('button', { name: '登记' }).click()
  const cr = dialog(page, '登记合规资料')
  await cr.locator('#cd-title').fill('面霜安全评估')
  await cr.locator('#cd-evaluator').fill('第三方机构')
  await cr.getByRole('button', { name: '保存资料' }).click()
  await toast(page, '请上传报告文件')
  const files = page.getByRole('dialog', { name: /报告文件：/ })
  await files.locator('input[type=file]').setInputFiles(pdfFile('安全评估-E2E.pdf'))
  await toast(page, '已上传 安全评估-E2E.pdf')
  await files.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row.getByText('待签批').first()).toBeVisible()
  // 质检没有签批按钮
  const doc = page.locator('.el-table__row').filter({ hasText: '面霜安全评估' })
  await expect(doc.getByRole('button', { name: '签批' })).toHaveCount(0)

  await login(page, 'qso1')
  await page.goto('/compliance')
  await doc.getByRole('button', { name: '签批' }).click()
  const ap = dialog(page, '签批：')
  await expect(ap.getByText('安全评估-E2E.pdf')).toBeVisible()
  await ap.locator('#cd-password').fill(DEMO)
  await ap.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已签批')
  await expect(row.getByText('已签批').first()).toBeVisible()

  // 法规目录：假物质，不是法规原文
  await page.getByRole('tab', { name: /法规目录/ }).click()
  await expect(page.getByText('系统不内置法规内容')).toBeVisible()
  await page.getByRole('button', { name: '导入法规目录' }).click()
  const im = dialog(page, '批量导入法规目录')
  const header = '类别,INCI 名称,中文名,CAS 号,浓度上限（%）,使用条件,来源文件和版本'
  await im.locator('input[type=file]').setInputFiles({ name: 'reg.csv', mimeType: 'text/csv', buffer: Buffer.from('﻿' + [header, '限用,E2E Fake Glycerin,,,0.001,,E2E 测试数据', '禁用,E2E Fake No Source,,,,,'].join('\r\n') + '\r\n') })
  await expect(im.getByText(/问题/).first()).toBeVisible()
  await im.locator('input[type=file]').setInputFiles({ name: 'reg.csv', mimeType: 'text/csv', buffer: Buffer.from('﻿' + [header, '限用,E2E Fake Glycerin,,,0.001,,E2E 测试数据'].join('\r\n') + '\r\n') })
  await im.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入')
  const rule = page.locator('.block .el-table__row').filter({ hasText: 'E2E Fake Glycerin' })
  await expect(rule).toContainText('E2E 测试数据')
  // 再导入同一物质、上限留空：预检要让人看到放宽了。不确认，不改
  await page.getByRole('button', { name: '导入法规目录' }).click()
  await im.locator('input[type=file]').setInputFiles({ name: 'reg2.csv', mimeType: 'text/csv', buffer: Buffer.from('\ufeff' + [header, '限用,e2e fake glycerin,,,,,E2E 第二版'].join('\n')) })
  await expect(im.getByText(/会修改已有数据 1 处/)).toBeVisible()
  await expect(im.getByText('无上限')).toBeVisible()
  await im.getByRole('button', { name: '关闭此对话框' }).click()
  await expect(im).toBeHidden()
  await expect(rule).toContainText('0.001')
  await rule.getByRole('button', { name: '停用' }).click()
  await page.locator('.el-message-box input').fill('测试结束')
  await page.locator('.el-message-box').getByRole('button', { name: '停用' }).click()
  await toast(page, '已停用')
  await expect(rule).toContainText('已停用')

  // 还没施行的新规：现在不拦，先列出到时不符合的配方；取消后现行的不受影响
  const day = new Date(Date.now() + 200 * 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
  const soon = page.locator('.block').filter({ hasText: `${day} 起施行` })
  await page.getByRole('button', { name: '导入法规目录' }).click()
  await im.locator('input[type=file]').setInputFiles({ name: 'reg3.csv', mimeType: 'text/csv', buffer: Buffer.from('\ufeff' + [`${header},施行日期`, `禁用,Squalane,,,,,E2E 待施行,${day}`].join('\n')) })
  await expect(im.getByText('其中 1 条还没到施行日期')).toBeVisible()
  await im.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入')
  await expect(soon).toContainText('FG-CRM-002')
  await expect(soon).toContainText('为禁用原料')
  const planned = page.locator('.block .el-table__row').filter({ hasText: 'E2E 待施行' })
  await expect(planned).toContainText('待施行')
  await planned.getByRole('button', { name: '停用' }).click()
  await page.locator('.el-message-box input').fill('测试结束')
  await page.locator('.el-message-box').getByRole('button', { name: '停用' }).click()
  await expect(planned).toContainText('已停用')
  await expect(soon).toHaveCount(0)
})

test('检验报告和功效依据：登记宣称、检验报告、功效依据，QSO 签批，登记摘要公布', async ({ page }) => {
  test.setTimeout(240_000)
  const pick = async (scope, label, option) => {
    const box = page.getByRole('combobox', { name: label, exact: true })
    await scope.locator('.el-select').filter({ has: box }).click()
    await page.getByRole('option', { name: option, exact: true }).filter({ visible: true }).click()
  }
  await login(page, 'qa1')
  await page.goto('/compliance?tab=evidence')
  // 示例：面霜宣称保湿、修护但没有资料。精华液齐全的情况在后端测试里核对：前面的用例会让它的新配方生效，旧版本的资料就不算了
  const products = page.locator('.el-table').first()
  const row = products.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' })
  await expect(row).toContainText('没有登记报告')

  await row.getByRole('button', { name: '登记宣称 FG-CRM-002' }).click()
  const cl = dialog(page, '登记宣称的功效：')
  await expect(cl.getByText('必须做人体功效评价试验')).toBeVisible()
  await cl.locator('.el-tag').filter({ hasText: '修护' }).getByRole('button', { name: '关闭此标签' }).click()
  await cl.getByRole('button', { name: '保存宣称' }).click()
  await toast(page, '宣称已保存')
  await expect(row).not.toContainText('必须做人体功效评价试验')

  // 检验报告：微生物与理化有报告，毒理学免于提交
  await row.getByRole('button', { name: '登记检验报告 FG-CRM-002' }).click()
  const tr = dialog(page, '登记检验报告：')
  await pick(tr, '微生物与理化检验的结果', '合格')
  await pick(tr, '微生物与理化检验由谁做的', '化妆品注册和备案检验机构')
  await tr.getByRole('textbox', { name: '微生物与理化检验的检验机构' }).fill('示例检测中心')
  await tr.getByRole('textbox', { name: '微生物与理化检验的报告编号' }).fill('E2E-MC-1')
  await tr.getByRole('combobox', { name: '微生物与理化检验的报告日期' }).fill(new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
  await page.keyboard.press('Enter')
  await pick(tr, '毒理学试验的结果', '免于提交')
  await pick(tr, '毒理学试验免于提交的依据', '普通化妆品：生产企业都有质量管理体系资质，安全评估能充分确认安全')
  await tr.getByRole('textbox', { name: '毒理学试验为什么符合条件' }).fill('生产企业有质量管理体系资质证书')
  await tr.locator('.el-select').filter({ has: page.getByRole('combobox', { name: '受检样品的生产企业' }) }).click()
  await page.getByRole('option').filter({ hasText: '自有工厂', visible: true }).click()
  await tr.locator('#ev-lot').fill('E2E-LOT')
  await tr.getByRole('button', { name: '保存资料' }).click()
  await toast(page, '请上传报告文件')
  const files = page.getByRole('dialog', { name: /报告文件：/ })
  await files.locator('input[type=file]').setInputFiles(pdfFile('检验报告-E2E.pdf'))
  await toast(page, '已上传 检验报告-E2E.pdf')
  await files.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row).toContainText('待签批')

  // 功效依据
  await row.getByRole('button', { name: '登记功效依据 FG-CRM-002' }).click()
  const ef = dialog(page, '登记功效依据：')
  await pick(ef, '保湿的评价方式', '实验室试验')
  await page.keyboard.press('Escape')
  await pick(ef, '保湿的方法来源', '其他国家标准、行业标准')
  await pick(ef, '保湿由谁评价', '其他评价机构')
  await ef.getByRole('textbox', { name: '保湿的评价机构' }).fill('示例功效实验室')
  await ef.getByRole('textbox', { name: '保湿的结果和结论' }).fill('皮肤含水量提高，支持保湿宣称')
  await ef.getByRole('button', { name: '保存资料' }).click()
  await toast(page, '请上传报告文件')
  await files.locator('input[type=file]').setInputFiles(pdfFile('功效报告-E2E.pdf'))
  await toast(page, '已上传 功效报告-E2E.pdf')
  await files.getByRole('button', { name: '关闭', exact: true }).click()

  await login(page, 'qso1')
  await page.goto('/compliance?tab=evidence')
  const records = page.locator('.el-table').nth(1)
  for (const text of ['E2E-MC-1', '示例功效实验室']) {
    const doc = records.locator('.el-table__row').filter({ hasText: text })
    await doc.getByRole('button', { name: '签批' }).click()
    const ap = dialog(page, '签批：')
    await expect(ap).toContainText(text)
    await ap.locator('#cd-password').fill(DEMO)
    await ap.getByRole('button', { name: '签批', exact: true }).click()
    await toast(page, '已签批')
    await expect(doc.getByRole('button', { name: '签批' })).toHaveCount(0)
  }
  await expect(row).toContainText('报告 E2E-MC-1')
  const eff = records.locator('.el-table__row').filter({ hasText: '示例功效实验室' })
  await eff.getByRole('button', { name: '登记摘要公布' }).click()
  const sm = dialog(page, '登记摘要公布：')
  await sm.locator('#cd-summary-ref').fill('备案平台产品页')
  await sm.getByRole('button', { name: '登记摘要公布' }).click()
  await toast(page, '摘要公布已登记')
  await expect(eff).toContainText('备案平台产品页')
})

test('原料资料：复配原料登记组分、上传文件、QSO 签批，组分进全成分表；只读账号看不到', async ({ page }) => {
  test.setTimeout(180_000)
  await login(page, 'purchase1')
  await page.goto('/compliance?tab=materials')
  const row = page.locator('.el-table__row').filter({ hasText: 'RM-SQU-005' }).filter({ hasText: '角鲨烷' })
  await expect(row.getByText('未登记')).toBeVisible()
  await row.getByRole('button', { name: '登记 RM-SQU-005' }).click()
  const cr = dialog(page, '登记原料资料')
  await cr.getByLabel('原料类型').click({ force: true })
  await page.getByRole('option', { name: '复配原料（两种以上成分）' }).click()
  await cr.locator('#rm-maker').fill('E2E 原料厂')
  const fill = async (i, cn, inci, pct) => {
    await cr.getByLabel(`第 ${i} 个组分中文名称`).fill(cn)
    await cr.getByLabel(`第 ${i} 个组分 INCI 名称`).fill(inci)
    await cr.getByLabel(`第 ${i} 个组分含量`, { exact: true }).fill(pct)
  }
  await fill(1, '角鲨烷', 'Squalane', '99')
  await fill(2, 'E2E 抗氧剂', 'E2E Antioxidant', '0.5')
  await cr.getByRole('button', { name: '保存资料' }).click()
  await toast(page, '组分含量合计是 99.5%，应为 100%')
  await fill(2, 'E2E 抗氧剂', 'E2E Antioxidant', '1')
  await cr.getByRole('button', { name: '保存资料' }).click()
  await toast(page, '请上传原料安全信息文件')
  const dt = dialog(page, '原料资料：角鲨烷')
  await dt.locator('input[type=file]').setInputFiles(pdfFile('原料安全信息-E2E.pdf'))
  await toast(page, '已上传 原料安全信息-E2E.pdf')
  await expect(dt.getByRole('button', { name: '签批' })).toHaveCount(0)
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  await login(page, 'qso1')
  await page.goto('/compliance?tab=materials')
  await page.locator('.el-table__row').filter({ hasText: 'E2E 原料厂' }).getByRole('button', { name: /^签批 RMF/ }).click()
  await expect(dt.getByText('原料安全信息-E2E.pdf')).toBeVisible()
  await dt.locator('#rm-password').fill(DEMO)
  await dt.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已签批')
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row.getByText('已签批', { exact: true })).toBeVisible()
  // 组分按含量折算进面霜的全成分表
  await page.getByRole('tab', { name: /产品档案/ }).click()
  await page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' }).getByRole('button', { name: '全成分表' }).click()
  await expect(dialog(page, '全成分表草稿').locator('.el-table__row').filter({ hasText: 'E2E Antioxidant' })).toContainText('来自')

  // 批量导入：每行一个组分，预检按行报错；导入后待签批
  await page.goto('/compliance?tab=materials')
  await page.getByRole('button', { name: '批量导入' }).click()
  const im = dialog(page, '批量导入原料资料')
  const csv = (pct) => ({ name: 'rm.csv', mimeType: 'text/csv', buffer: Buffer.from('\ufeff' + ['物料编码,类型,生产商,商品名,质量规格,安全信息文件,使用限制,组分中文名,组分 INCI,CAS 号,复配百分比,含量上限', `RM-HA-003,复配原料,E2E 导入厂,,,,,透明质酸钠,Sodium Hyaluronate,,1,`, `RM-HA-003,复配原料,E2E 导入厂,,,,,水,Water,,${pct},`].join('\r\n') + '\r\n') })
  await im.locator('input[type=file]').setInputFiles(csv('98'))
  await expect(im.getByText(/组分含量合计是 99%/)).toBeVisible()
  await im.locator('input[type=file]').setInputFiles(csv('99'))
  await im.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入')
  await expect(page.locator('.el-table__row').filter({ hasText: 'E2E 导入厂' }).first()).toContainText('透明质酸钠')

  await login(page, 'viewer1')
  await page.goto('/compliance?tab=materials')
  await expect(page.getByRole('tab', { name: /产品档案/ })).toBeVisible()
  await expect(page.getByRole('tab', { name: '原料资料' })).toHaveCount(0)
})

test('稳定性试验报告打印页：结果按时间点排列，未签批的标明仅供参考', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/stability')
  // 示例：精华液长期试验做完了起始和 3 个月，6 个月的还没到
  await page.locator('.el-table__row').filter({ hasText: '长期' }).first().getByRole('link').click()
  const dt = page.getByRole('dialog', { name: /^试验 ST/ })
  const no = (await dt.locator('.el-dialog__title').textContent()).replace('试验 ', '').trim()
  await dt.getByRole('button', { name: '打印报告' }).click()
  await expect(page).toHaveURL(/\/stability-report\?id=\d+/)
  const doc = page.locator('article.doc')
  await expect(doc.getByRole('heading', { name: '稳定性试验报告' })).toBeVisible()
  await expect(doc.getByText('试验进行中，结论未签批，仅供内部参考')).toBeVisible()
  await expect(doc.getByText(no)).toBeVisible()
  const results = doc.locator('table.results')
  await expect(results.locator('thead th')).toHaveText(['检测项目', '限度', '起始', '3 个月', '6 个月'])
  await expect(results.locator('tbody tr').filter({ hasText: 'pH' }).locator('td')).toHaveText(['pH', '5 ~ 7', '6.1', '6', '—'])
  await expect(doc.getByText('未写结论')).toBeVisible()
  await expect(page.getByRole('button', { name: '打印' })).toBeEnabled()
  await page.getByRole('button', { name: '返回' }).click()
  await expect(page).toHaveURL(/\/stability/)
})

test('稳定性方案修改和结果更正：加时间点、取消没做的，录错的结果由另一位 QSO 批准更正', async ({ page }) => {
  test.setTimeout(120_000)
  await login(page, 'qa1')
  const no = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const j = async (r) => { const x = await r.json(); if (!r.ok) throw new Error(JSON.stringify(x)); return x }
    const fg = (await j(await fetch('/api/stability/products', { headers: h })))[0]
    const start = new Date(Date.now() - 40 * 86400000).toISOString().slice(0, 10)
    const d = await j(await fetch('/api/stability/studies', { method: 'POST', headers: h, body: JSON.stringify({ fgItemId: fg.fgItemId, studyType: 'OTHER', sampleRef: 'E2E 更正样品', condition: 'E2E 更正条件', startDate: start,
      timepoints: [{ months: 0, days: 0 }, { months: 3, days: 0 }], tests: [{ name: 'pH', minValue: 5, maxValue: 7 }] }) }))
    await j(await fetch(`/api/stability/studies/${d.study.id}/pulls/${d.pulls[0].id}/record`, { method: 'POST', headers: h, body: JSON.stringify({ doneDate: start, results: [{ testId: d.tests[0].id, value: 6 }] }) }))
    return d.study.studyNo
  })
  await page.goto('/stability')
  await page.getByRole('link', { name: no }).click()
  const dt = page.getByRole('dialog', { name: /^试验 ST/ })

  // 修改方案：加 6 个月，取消 3 个月
  await dt.getByRole('button', { name: '修改方案' }).click()
  const am = page.getByRole('dialog', { name: '修改方案' })
  await am.getByRole('button', { name: '加一个时间点' }).click()
  await am.getByRole('spinbutton', { name: '新时间点 1 的月数' }).fill('6')
  await am.getByText(/^3 个月（计划/).click()
  await am.locator('#st-amend-reason').fill('E2E 延长到 6 个月')
  await am.locator('#st-amend-password').fill(DEMO)
  await am.getByRole('button', { name: '保存修改' }).click()
  await toast(page, '方案已改为第 1 版')
  await expect(dt.locator('.summary-line')).toContainText('方案第 1 版')
  await expect(dt.getByText('加时间点：6 个月；取消时间点：3 个月')).toBeVisible()
  await expect(dt.getByText('方案取消', { exact: true })).toBeVisible()

  // 申请更正起始的 pH：6 → 7.5
  await dt.locator('.el-table__row').filter({ hasText: '起始' }).getByRole('button', { name: '申请更正' }).click()
  const co = page.getByRole('dialog', { name: /申请更正/ })
  await co.locator('.el-select').first().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'pH' }).click()
  await co.locator('#st-co-value').fill('7.5')
  await expect(co.getByText('更正后不合格')).toBeVisible()
  await co.locator('#st-co-reason').fill('E2E 原始记录是 7.5')
  await co.getByRole('button', { name: '提交更正' }).click()
  await toast(page, '等待质量安全负责人批准')
  await expect(dt.getByText('6（合格） → 7.5（不合格）')).toBeVisible()
  // 申请人看不到批准按钮
  await expect(dt.getByRole('button', { name: '批准', exact: true })).toHaveCount(0)

  // 另一位 QSO 批准：结果改为 7.5、标“已更正”、生成偏差
  await login(page, 'qso1')
  await page.goto('/stability')
  await page.getByRole('link', { name: no }).click()
  await dt.getByRole('button', { name: '批准', exact: true }).click()
  const ca = page.getByRole('dialog', { name: '批准结果更正' })
  await ca.locator('#st-co-password').fill(DEMO)
  await ca.getByRole('button', { name: '批准' }).click()
  await toast(page, '已批准更正')
  await expect(dt.getByText('（已更正）')).toBeVisible()
  await expect(dt.getByRole('link', { name: /^DV/ })).toBeVisible()
  await expect(dt.getByText('已更正', { exact: true })).toBeVisible()
  // 打印报告里有方案修改和更正记录
  await dt.getByRole('button', { name: '打印报告' }).click()
  const doc = page.locator('article.doc')
  await expect(doc.getByRole('heading', { name: '方案修改（现为第 1 版）' })).toBeVisible()
  await expect(doc.getByRole('heading', { name: '结果更正' })).toBeVisible()
  await expect(doc.getByText('* 结果经过更正')).toBeVisible()
})

test('稳定性试验：登记方案、录结果、超限生成偏差、写结论、QSO 签批', async ({ page }) => {
  test.setTimeout(240_000)
  await login(page, 'qa1')
  await page.goto('/stability')
  // 示例：面霜的加速试验 1 个月快到期了，总览会提醒
  await page.getByRole('tab', { name: /保质期依据/ }).click()
  const creamRow = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' })
  await expect(creamRow.getByText('试验进行中')).toBeVisible()

  await creamRow.getByRole('button', { name: '登记' }).click()
  const cr = dialog(page, '登记稳定性试验')
  await cr.locator('#st-sample').fill('E2E 小试样品')
  await cr.locator('#st-condition').fill('E2E 条件')
  // 只留一个起始时间点和 pH，上下限 5~7
  await cr.locator('.el-form-item').filter({ hasText: '试验类型' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '其他' }).click()
  const rows = cr.locator('.test-row')
  while (await rows.count() > 1) await rows.first().getByRole('button', { name: '删除' }).click()
  await rows.getByRole('textbox', { name: /名称/ }).fill('pH')
  await rows.getByRole('spinbutton', { name: /下限/ }).fill('5')
  await rows.getByRole('spinbutton', { name: /上限/ }).fill('7')
  await cr.getByRole('button', { name: '保存试验' }).click()
  await toast(page, '已登记')

  const dt = page.getByRole('dialog', { name: /^试验 ST/ })
  await expect(dt.getByText('5 ~ 7')).toBeVisible()
  await expect(dt.getByRole('button', { name: '写结论' })).toBeDisabled()
  await dt.getByRole('button', { name: '录入结果' }).click()
  const rc = page.getByRole('dialog', { name: /录入结果/ })
  await rc.getByRole('spinbutton', { name: /实测值/ }).fill('8')
  await expect(rc.getByText('超限')).toBeVisible()
  // 超限要写现场情况，保存后生成偏差
  await rc.getByRole('button', { name: '保存结果' }).click()
  await toast(page, '请写明现场情况')
  await rc.locator('#st-result-note').fill('E2E 偏高')
  await rc.getByRole('button', { name: '保存结果' }).click()
  await toast(page, '已生成偏差')
  await expect(dt.getByText('（不合格）')).toBeVisible()
  await expect(dt.getByRole('link', { name: /^DV/ })).toBeVisible()
  // 数值趋势：超限的点标出来
  await expect(dt.getByText('数值趋势')).toBeVisible()
  await expect(dt.getByRole('img', { name: /pH：起始 8（超限）/ })).toBeVisible()
  const no = (await dt.locator('.el-dialog__title').textContent()).replace('试验 ', '').trim()

  await dt.getByRole('button', { name: '写结论' }).click()
  const cc = page.getByRole('dialog', { name: '写结论' })
  await cc.locator('#st-conclusion').fill('E2E 不支持')
  await cc.getByRole('button', { name: '提交结论' }).click()
  await toast(page, '等待签批')

  // 偏差没关不能签批
  await login(page, 'qso1')
  await page.goto('/stability')
  await page.getByRole('link', { name: no }).click()
  await dt.getByRole('button', { name: '签批结论' }).click()
  const ap = page.getByRole('dialog', { name: '签批稳定性结论' })
  await ap.locator('#st-password').fill(DEMO)
  await ap.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '没关闭')
  await ap.getByRole('button', { name: '取消' }).click()
  await dt.getByRole('button', { name: '退回' }).click()
  await page.locator('.el-message-box input').fill('E2E 退回')
  await page.locator('.el-message-box').getByRole('button', { name: '退回结论' }).click()
  await toast(page, '已退回结论')
  await expect(dt.getByText('结论被退回')).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  // 导出全部试验结果
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 Excel' }).click()
  expect((await download).suggestedFilename()).toMatch(/^稳定性试验结果-.*\.xlsx$/)
  await page.getByRole('link', { name: no }).click()
  await dt.getByRole('button', { name: '取消试验' }).click()
  await page.locator('.el-message-box input').fill('E2E 结束')
  await page.locator('.el-message-box').getByRole('button', { name: '取消试验' }).click()
  await toast(page, '已取消试验')
})

test('质量标准：新建和修订、QSO 签批；有标准的成品要先录检验结果才能上市放行', async ({ page }) => {
  test.setTimeout(240_000)
  await login(page, 'qa1')
  await page.goto('/specs')
  // 示例：角鲨烷已生效，面霜待签批
  await expect(page.locator('.el-table__row').filter({ hasText: 'RM-SQU-005' }).getByText('生效')).toBeVisible()
  await expect(page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' }).getByText('待签批')).toBeVisible()

  // 修订：带入现行版本的项目
  await page.locator('.el-table__row').filter({ hasText: 'RM-SQU-005' }).getByRole('button', { name: '修订' }).click()
  const rv = dialog(page, '修订标准')
  await expect(rv.getByText('已带入现行 V1')).toBeVisible()
  await expect(rv.locator('.line-row')).toHaveCount(2)
  await rv.locator('#qs-note').fill('E2E 修订')
  await rv.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '等待签批')
  await page.getByRole('dialog', { name: /^质量标准 QS/ }).getByRole('button', { name: '关闭', exact: true }).click()

  // 精华液没有标准：总览提醒，“成品出厂检验”页签列在要处理的里；面霜待签批的标准已经标好
  await page.getByRole('tab', { name: /成品出厂检验/ }).click()
  const factoryPane = page.getByRole('tabpanel', { name: /成品出厂检验/ })
  const serumRow = factoryPane.locator('.el-table__row').filter({ hasText: 'FG-SER-001' })
  await expect(serumRow).toContainText('没有生效的质量标准')
  await expect(factoryPane.locator('.el-table__row').filter({ hasText: 'FG-CRM-002' })).toContainText('待签批，已标出')
  await expect(serumRow.getByRole('button', { name: '新建标准' })).toBeVisible()
  await page.getByRole('tab', { name: '质量标准', exact: true }).click()

  // 新建：精华液 pH 5~7，成品要勾出厂检验项目
  await page.getByRole('button', { name: '新建标准' }).first().click()
  const cr = dialog(page, '新建质量标准')
  await cr.locator('.el-form-item').filter({ hasText: '物料' }).first().locator('.el-select').click()
  await page.keyboard.type('精华液')
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'FG-SER-001' }).click()
  await cr.locator('#qs-note').fill('E2E 首版')
  const line = cr.locator('.line-row')
  await line.getByRole('textbox', { name: /名称/ }).fill('pH')
  await line.getByRole('spinbutton', { name: /下限/ }).fill('5')
  await line.getByRole('spinbutton', { name: /上限/ }).fill('7')
  await cr.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '请勾出哪些是出厂检验项目')
  await line.getByText('出厂检验项目', { exact: true }).click()
  await cr.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '等待签批')
  const detail = page.getByRole('dialog', { name: /^质量标准 QS/ })
  // 质检员没有签批按钮
  await expect(detail.getByRole('button', { name: '签批生效' })).toHaveCount(0)
  await detail.getByRole('button', { name: '关闭', exact: true }).click()

  await login(page, 'qso1')
  await page.goto('/specs')
  for (const name of ['FG-SER-001', 'RM-SQU-005']) {
    await page.locator('.el-table__row').filter({ hasText: name }).filter({ hasText: '待签批' }).getByRole('button', { name: '详情' }).click()
    await detail.locator('#qs-password').fill(DEMO)
    await detail.getByRole('button', { name: '签批生效' }).click()
    await toast(page, '标准生效')
    await detail.getByRole('button', { name: '关闭', exact: true }).click()
  }
  await expect(page.locator('.el-table__row').filter({ hasText: 'RM-SQU-005' })).toHaveCount(1)
  await expect(page.locator('.el-table__row').filter({ hasText: 'RM-SQU-005' })).toContainText('V2')

  // 精华液有了标准：没检验不能放行
  await page.goto('/quality')
  const fgRow = page.locator('.el-table__row').filter({ hasText: '烟酰胺精华液' }).filter({ has: page.getByRole('button', { name: '上市放行审核' }) }).first()
  await fgRow.getByRole('button', { name: '上市放行审核' }).click()
  const rel = dialog(page, '成品上市放行')
  await expect(rel.getByText('请先录入检验结果')).toBeVisible()
  await expect(rel.getByRole('button', { name: '签批', exact: true })).toBeDisabled()
  await rel.getByRole('button', { name: '取消' }).click()

  // 质检员录结果
  await login(page, 'qa1')
  await page.goto('/quality')
  await page.locator('.el-table__row').filter({ hasText: '烟酰胺精华液' }).getByRole('button', { name: '检验记录' }).first().click()
  const ins = dialog(page, '检验记录：')
  await ins.getByRole('button', { name: '录入检验结果' }).click()
  const rc = page.getByRole('dialog', { name: /录入检验结果/ })
  await rc.getByRole('spinbutton', { name: /pH的实测值/ }).fill('6.2')
  await expect(rc.getByText('合格', { exact: true })).toBeVisible()
  await rc.getByRole('button', { name: '保存检验结果' }).click()
  await toast(page, '检验结果已保存')
  await expect(ins.getByText(/QI-/).first()).toBeVisible()
  await ins.getByRole('button', { name: '关闭', exact: true }).click()

  // QSO 再看：不再拦，报告编号带入检验单号
  await login(page, 'qso1')
  await page.goto('/quality')
  await fgRow.getByRole('button', { name: '上市放行审核' }).click()
  await expect(rel.getByText('请先录入检验结果')).toHaveCount(0)
  await expect(rel.locator('#rel-report')).toHaveValue(/^QI-/)
  await expect(rel.getByRole('button', { name: '签批', exact: true })).toBeEnabled()
  await rel.getByRole('button', { name: '取消' }).click()
  // 标出以后不再提醒；检验结果导出
  await page.goto('/specs?tab=factory')
  await expect(serumRow).toContainText('pH')
  await expect(serumRow).not.toContainText('没有生效的质量标准')
  await page.goto('/specs')
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出检验结果' }).click()
  expect((await download).suggestedFilename()).toMatch(/^批次检验结果-.*\.xlsx$/)
})

test('检验：可采用供方报告的项目要填报告编号、有扫描件；自检的项目要写取样情况', async ({ page }) => {
  test.setTimeout(120_000)
  // 采购收一批角鲨烷（示例标准：外观每批自检，含量可采用供方报告，有取样要求；上一个用例修订成了 V2，这些设置要带过来）
  await login(page, 'purchase1')
  const batchNo = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const j = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const squ = (await j('/items')).find((i) => i.code === 'RM-SQU-005')
    const hc = (await j('/partners')).find((p) => p.code === 'SUP-HC')
    const wh = (await j('/warehouses')).find((w) => w.code === 'WH-MAIN')
    const po = await fetch('/api/purchase-orders', { method: 'POST', headers: h, body: JSON.stringify({ supplierId: hc.id, lines: [{ itemId: squ.id, qty: 10, unitPrice: 260, taxRate: 13 }] }) }).then((r) => r.json())
    const rc = await fetch(`/api/purchase-orders/${po.id}/receipts`, { method: 'POST', headers: h, body: JSON.stringify({ lines: [{ poLineId: po.lines[0].id, qty: 10, extBatchNo: 'E2E-SQU-COA', warehouseId: wh.id }] }) }).then((r) => r.json())
    return rc.batchNos[0]
  })

  await login(page, 'qa1')
  await page.goto('/specs')
  const specRow = page.locator('.el-table__row').filter({ hasText: 'RM-SQU-005' })
  await expect(specRow).toContainText('V2')
  await expect(specRow).toContainText('1 项可采用供方报告')
  await specRow.getByRole('button', { name: '详情' }).click()
  const detail = page.getByRole('dialog', { name: /^质量标准 QS/ })
  await expect(detail.getByText('每批随机取 1 桶，取样 50 g（示例）')).toBeVisible()
  await expect(detail.locator('.el-table__row').filter({ hasText: '含量' })).toContainText('可采用供方报告')
  await expect(detail.locator('.el-table__row').filter({ hasText: '外观' })).toContainText('每批自检')
  await detail.getByRole('button', { name: '关闭', exact: true }).click()

  await page.goto('/quality')
  await page.locator('.el-table__row').filter({ hasText: batchNo }).getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, '物料检验放行')
  await expect(qc.getByText('请先录入检验结果')).toBeVisible()
  await qc.getByRole('button', { name: '录入检验结果' }).click()
  const rc = page.getByRole('dialog', { name: /录入检验结果/ })
  await expect(rc.getByText('标准的取样要求：每批随机取 1 桶，取样 50 g（示例）')).toBeVisible()
  // 外观要自检，没有“采用供方报告”
  await expect(rc.getByRole('checkbox', { name: '外观采用供方报告' })).toHaveCount(0)
  await rc.getByRole('textbox', { name: '外观的结果' }).fill('无色透明')
  await rc.getByRole('radiogroup', { name: '外观是否合格' }).getByText('合格', { exact: true }).click()
  // Element Plus 的原生复选框是隐藏的，点文字
  await expect(rc.getByRole('checkbox', { name: '含量采用供方报告' })).toHaveCount(1)
  await rc.getByText('采用供方报告', { exact: true }).click()
  await expect(rc.getByRole('checkbox', { name: '含量采用供方报告' })).toBeChecked()
  await rc.getByRole('spinbutton', { name: '含量的实测值' }).fill('99.2')
  const save = rc.getByRole('button', { name: '保存检验结果' })
  await save.click()
  await toast(page, '请填写取样情况')
  await rc.locator('#qi-sample').fill('1 桶，上中下各取，共 50 g')
  await save.click()
  await toast(page, '请填写供方检验报告编号')
  await rc.locator('#qi-coa').fill('COA-E2E-SQU')
  // 没有报告扫描件，后端不收
  await save.click()
  await toast(page, '请先上传供方检验报告')
  await rc.locator('input[type=file]').setInputFiles(pdfFile('角鲨烷COA.pdf'))
  await toast(page, '已上传')
  await save.click()
  await toast(page, '检验结果已保存')
  await expect(qc.getByText('含量 99.2 %（供方报告）')).toBeVisible()
  await expect(qc.getByText('COA-E2E-SQU')).toBeVisible()
  await expect(qc.getByText('取样：1 桶，上中下各取，共 50 g')).toBeVisible()
  // 弹窗里传的扫描件，外面的附件列表也要看得到
  await expect(qc.getByRole('link', { name: '角鲨烷COA.pdf' })).toBeVisible()
  await expect(qc.getByText('请先录入检验结果')).toHaveCount(0)
  await qc.getByRole('button', { name: '取消' }).click()
})

test('新品立项：申请、管理员批准、关联成品、记录试制；上市检查没通过不能提交', async ({ page }) => {
  test.setTimeout(240_000)
  await login(page, 'qa1')
  await page.goto('/npd')
  const projectRow = (name) => page.locator('.el-table__row').filter({
    hasText: name,
    has: page.getByRole('button', { name: '详情', exact: true })
  })
  // 示例：面膜待批准，面霜开发中
  await expect(projectRow('舒缓修护面膜').getByText('待立项审批')).toBeVisible()
  await expect(projectRow('FG-CRM-002').getByText('开发中')).toBeVisible()

  await page.getByRole('button', { name: '申请立项' }).click()
  const cr = dialog(page, '申请立项')
  await cr.locator('#np-name').fill('E2E 新品精华')
  await cr.locator('#np-category').fill('精华')
  await cr.locator('#np-target').fill(new Date(Date.now() + 90 * 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
  await cr.locator('#np-target').press('Enter')
  await cr.getByRole('button', { name: '提交立项' }).click()
  await toast(page, '等待管理员批准')
  const dt = page.getByRole('dialog', { name: /^新品项目 NP/ })
  await expect(dt.getByText('待立项审批')).toBeVisible()
  await expect(dt.getByRole('button', { name: '批准立项' })).toHaveCount(0)
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  await login(page, 'admin', 'Admin@123456')
  await page.goto('/npd')
  await projectRow('E2E 新品精华').getByRole('button', { name: '详情' }).click()
  await dt.getByRole('button', { name: '批准立项' }).click()
  await toast(page, '已批准立项')
  await expect(dt.getByText('开发中')).toBeVisible()

  await login(page, 'qa1')
  await page.goto('/npd')
  await projectRow('E2E 新品精华').getByRole('button', { name: '详情' }).click()
  await expect(dt.getByText('先在主数据建好成品')).toBeVisible()
  await dt.locator('.link-row .el-select').click()
  await page.keyboard.type('精华液')
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'FG-SER-001' }).click()
  await dt.getByRole('button', { name: '关联成品' }).click()
  await toast(page, '已关联成品')
  // 检查逐项显示；精华液有生效配方，稳定性试验还没结论
  await expect(dt.locator('.check-row')).toHaveCount(11)
  // 结果看前面的用例有没有给精华液建过质量标准，这里只核对有这一项
  await expect(dt.locator('.check-row').filter({ hasText: '产品执行的标准' })).toHaveCount(1)
  await expect(dt.locator('.check-row').filter({ hasText: '包材设计稿' }).getByText('未通过')).toBeVisible()
  await expect(dt.locator('.check-row').filter({ hasText: '生效配方' }).getByText('通过', { exact: true })).toBeVisible()
  await expect(dt.locator('.check-row').filter({ hasText: '稳定性依据' }).getByText('未通过')).toBeVisible()
  await expect(dt.getByRole('button', { name: '提交上市' })).toBeDisabled()

  await dt.getByRole('button', { name: '记录试制' }).click()
  const tr = page.getByRole('dialog', { name: '记录试制' })
  await tr.getByText('中试', { exact: true }).click()
  await tr.locator('#nt-summary').fill('E2E 中试')
  await tr.getByRole('button', { name: '保存试制记录' }).click()
  await toast(page, '中试要选配方版本')
  await tr.getByText('小试', { exact: true }).click()
  await tr.locator('#nt-summary').fill('E2E 小试，肤感偏油')
  await tr.getByText('需调整').click()
  await tr.getByRole('button', { name: '保存试制记录' }).click()
  await toast(page, '试制记录已保存')
  await expect(dt.locator('.el-table__row').filter({ hasText: 'E2E 小试' }).getByText('需调整')).toBeVisible()
})

test('受控文件：没有文件不能签批，上传后 QSO 签批成为现行版本', async ({ page }) => {
  test.setTimeout(240_000)
  await login(page, 'qso1')
  await page.goto('/docs')
  await page.locator('.el-table__row').filter({ hasText: 'SOP-QA-001' }).getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^受控文件 SOP-QA-001/ })
  await expect(dt.getByText('还没有上传文件')).toBeVisible()
  await dt.locator('#dc-password').fill(DEMO)
  await dt.getByRole('button', { name: /签批第 1 版/ }).click()
  await toast(page, '还没有上传文件')
  await dt.locator('input[type=file]').setInputFiles(pdfFile('SOP-QA-001-第1版.pdf'))
  await toast(page, '已上传')
  await dt.locator('#dc-password').fill(DEMO)
  await dt.getByRole('button', { name: /签批第 1 版/ }).click()
  await toast(page, '已签批')
  await expect(dt.getByText('现行', { exact: true })).toBeVisible()
  await expect(dt.getByRole('button', { name: '出新版' })).toBeVisible()
  // 设需要确认的岗位：生产计划
  await dt.locator('.roles-row').getByRole('button', { name: '修改' }).click()
  await dt.locator('.roles-row .el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '生产计划' }).click()
  await page.keyboard.press('Escape')
  await dt.locator('.roles-row').getByRole('button', { name: '保存' }).click()
  await toast(page, '已修改确认岗位')
  await expect(dt.getByText('已读确认 0 / 1')).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(page.locator('.el-table__row').filter({ hasText: 'SOP-QA-001' })).toContainText('第 1 版')

  // 生产计划岗位的人：待我确认 → 打开确认
  await login(page, 'prod1')
  await page.goto('/docs')
  const mine = page.locator('.mine')
  await expect(mine).toContainText('SOP-QA-001')
  await mine.getByRole('link', { name: 'SOP-QA-001' }).click()
  await dt.getByRole('button', { name: /我已阅读并理解第 1 版/ }).click()
  await toast(page, '已确认')
  await expect(dt.getByText('已读确认 1 / 1')).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(page.locator('.mine')).toHaveCount(0)
})

test('受控文件纸质副本：发放现行版本，收回和登记遗失', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/docs')
  await page.locator('.el-table__row').filter({ hasText: 'SOP-QA-001' }).getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^受控文件 SOP-QA-001/ })
  await expect(dt.getByText('还没有发放纸质副本。')).toBeVisible()
  await dt.getByRole('button', { name: '发放纸质副本' }).click()
  const is = page.getByRole('dialog', { name: /发放纸质副本/ })
  await is.locator('#dc-holder').fill('E2E 灌装车间')
  await is.getByRole('spinbutton', { name: '份数' }).fill('2')
  await is.getByRole('button', { name: '发放', exact: true }).click()
  await toast(page, '已发放 2 份')
  await expect(dt.getByText('在用 2 份')).toBeVisible()
  const row = (n) => dt.locator('.el-table__row').filter({ hasText: `第 1 版第 ${n} 份` })
  await row(1).getByRole('button', { name: '收回' }).click()
  await page.locator('.el-message-box input').fill('E2E 已销毁')
  await page.locator('.el-message-box').getByRole('button', { name: '收回' }).click()
  await toast(page, '已收回')
  await expect(row(1)).toContainText('已回收')
  await row(2).getByRole('button', { name: '遗失' }).click()
  await page.locator('.el-message-box input').fill('E2E 车间搬迁时丢失')
  await page.locator('.el-message-box').getByRole('button', { name: '登记遗失' }).click()
  await toast(page, '已登记遗失')
  await expect(row(2)).toContainText('遗失')
  await expect(row(2)).toContainText('E2E 车间搬迁时丢失')
  await expect(dt.getByText('在用 0 份')).toBeVisible()
})

test('GMP 自查（委托生产版）：逐项登记、瑕疵转 CAPA、另一位 QSO 签批、打印报告', async ({ page }) => {
  test.setTimeout(180_000)
  await login(page, 'qa1')
  await page.goto('/self-checks')
  await page.getByRole('button', { name: '发起自查' }).click()
  const cr = dialog(page, '发起 GMP 自查')
  await cr.getByRole('button', { name: '发起自查' }).click()
  await toast(page, '已发起')
  const dt = page.getByRole('dialog', { name: /^GMP 自查 ZC/ })
  await expect(dt.getByText('第 13 项 产品上市放行')).toBeVisible()
  // 系统核对：示例数据里有一件不良反应还没上报
  await expect(dt.locator('.item-card').filter({ hasText: '第 23 项' }).locator('.evidence')).toContainText('还没上报')
  // 先用接口把其余 22 项登记为符合
  const id = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const list = await (await fetch('/api/qms/self-checks', { headers: h })).json()
    const open = list.find((x) => x.status === 'DRAFT')
    for (let n = 1; n <= 24; n++) {
      if (n === 12 || n === 19) continue
      const r = await fetch(`/api/qms/self-checks/${open.id}/items/${n}`, { method: 'POST', headers: h, body: JSON.stringify({ result: 'COMPLIANT' }) })
      if (!r.ok) throw new Error(await r.text())
    }
    return open.id
  })
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await page.getByRole('link', { name: /^ZC/ }).first().click()
  await expect(dt.getByText('未检查 2')).toBeVisible()
  await expect(dt.getByRole('button', { name: '提交签批' })).toBeDisabled()

  // 第 12 项：不提供物料，判不适用
  const it12 = dt.locator('.item-card').filter({ hasText: '第 12 项' })
  await it12.getByText('不适用', { exact: true }).click()
  await it12.getByRole('button', { name: '保存第 12 项' }).click()
  await toast(page, '为什么不适用')
  await it12.locator('#sc-finding-12').fill('E2E 不向受托方提供物料')
  await it12.getByRole('button', { name: '保存第 12 项' }).click()
  await toast(page, '第 12 项已保存')
  // 第 19 项：存在瑕疵，转 CAPA
  const it19 = dt.locator('.item-card').filter({ hasText: '第 19 项' })
  await it19.getByText('存在瑕疵', { exact: true }).click()
  await it19.locator('#sc-finding-19').fill('E2E 两个产品没有维护净含量')
  await it19.getByRole('button', { name: '保存第 19 项' }).click()
  await toast(page, '第 19 项已保存')
  await expect(dt.locator('.verdict')).toContainText('存在缺陷')
  await it19.getByRole('button', { name: '转 CAPA' }).click()
  const cp = page.getByRole('dialog', { name: '第 19 项转 CAPA' })
  await cp.locator('#sc-capa-desc').fill('E2E 补齐净含量并复核销售记录')
  await cp.getByRole('button', { name: '生成 CAPA' }).click()
  await toast(page, '已生成 CAPA')
  await expect(it19.getByRole('link', { name: /CAPA CA/ })).toBeVisible()

  await dt.getByRole('button', { name: '提交签批' }).click()
  const sb = page.getByRole('dialog', { name: '提交签批' })
  await sb.locator('#sc-summary').fill('E2E 年度自查，发现 1 处瑕疵已转 CAPA')
  await sb.locator('#sc-quality').fill('E2E 期间产品质量安全可控')
  await sb.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '等待质量安全负责人签批')

  // 另一位 QSO 签批
  await login(page, 'qso1')
  await page.goto('/self-checks')
  await page.locator('.el-table__row').filter({ hasText: '待签批' }).getByRole('link', { name: /^ZC/ }).click()
  await dt.getByRole('button', { name: '签批', exact: true }).click()
  const ap = page.getByRole('dialog', { name: '签批 GMP 自查' })
  await ap.locator('#sc-password').fill(DEMO)
  await ap.getByRole('button', { name: '签批' }).click()
  await toast(page, '已签批')
  await expect(dt.locator('.summary-line')).toContainText('已签批')
  await dt.getByRole('button', { name: '打印报告' }).click()
  await expect(page).toHaveURL(new RegExp(`/self-check-report\\?id=${id}`))
  const doc = page.locator('article.doc')
  await expect(doc.getByRole('heading', { name: '化妆品生产质量管理规范自查报告' })).toBeVisible()
  await expect(doc.locator('table.items tbody tr')).toHaveCount(24)
  await expect(doc.getByText('E2E 两个产品没有维护净含量')).toBeVisible()
})

test('质量安全负责人：管理员登记任职、上传任命文件签批生效；现任授权协助履职、记录监督、撤销', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/qso')
  await expect(page.getByText('还没有生效的质量安全负责人任职档案')).toBeVisible()
  await page.getByRole('button', { name: '登记任职' }).click()
  const ap = dialog(page, '登记质量安全负责人任职')
  await ap.locator('.el-form-item').filter({ hasText: '对应账号' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'qso1' }).click()
  await expect(ap.locator('#qso-name')).not.toHaveValue('')
  await ap.locator('#qso-name').fill('E2E 张质量')
  await ap.locator('.el-form-item').filter({ hasText: '所学专业类别' }).locator('.el-select').click()
  await page.getByRole('option', { name: '化学', exact: true }).click()
  await ap.locator('#qso-years').fill('4')
  await ap.getByRole('button', { name: '登记' }).click()
  await toast(page, '5 年以上')
  await ap.locator('#qso-years').fill('8')
  await ap.getByRole('button', { name: '登记' }).click()
  await toast(page, '已登记')
  // 登记后直接打开附件和生效：没有任命文件不能生效
  const fl = page.getByRole('dialog', { name: /^任职档案 RZ/ })
  await fl.locator('#qso-activate-pwd').fill('Admin@123456')
  await fl.getByRole('button', { name: '签批生效' }).click()
  await toast(page, '请先上传任命文件')
  await fl.locator('input[type=file]').setInputFiles(pdfFile('任命文件-E2E.pdf'))
  await expect(fl.getByText('任命文件-E2E.pdf')).toBeVisible()
  await fl.getByRole('button', { name: '签批生效' }).click()
  await toast(page, '任职已生效')
  await expect(page.locator('.qso-current')).toContainText('E2E 张质量')
  await expect(page.locator('.el-table__row').filter({ hasText: 'qso1' }).first()).toContainText('有依据')

  // 现任授权 qa1 协助放行
  await login(page, 'qso1')
  await page.goto('/qso')
  await page.getByRole('button', { name: '授权协助履职' }).click()
  const dl = dialog(page, '授权协助履行职责')
  await dl.locator('.el-form-item').filter({ hasText: '被授权人' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'qa1' }).click()
  await dl.getByText('物料放行和产品放行').click()
  await dl.locator('#dl-scope').fill('E2E 出差期间协助签批上市放行')
  await dl.locator('#dl-pwd').fill(DEMO)
  await dl.getByRole('button', { name: '授权', exact: true }).click()
  await toast(page, '资质')
  // 协助履职要写明被授权人资质，书面同意日期默认今天，同意人取在任的法定代表人
  await expect(dl.locator('#dl-consent')).not.toHaveValue('')
  await dl.locator('#dl-qual').fill('E2E 药学本科，3 年放行审核经验')
  await dl.getByRole('button', { name: '授权', exact: true }).click()
  await toast(page, '已签发')
  const row = page.locator('.el-table__row').filter({ hasText: 'E2E 出差期间' })
  await expect(row).toContainText('生效中')
  await expect(row).not.toContainText('没有登记法定代表人书面同意')
  await row.getByRole('button', { name: '详情' }).click()
  const dd = page.getByRole('dialog', { name: /^协助履职授权 / })
  await expect(dd).toContainText('王总（示例）')
  await expect(dd).toContainText('E2E 药学本科')
  await page.keyboard.press('Escape')
  await expect(row).toContainText('还没有监督记录')
  await row.getByRole('button', { name: '监督' }).click()
  const rv = dialog(page, '记录协助履职监督')
  await rv.locator('#rv-note').fill('E2E 抽查 3 批放行记录，无问题')
  await rv.getByRole('button', { name: '保存' }).click()
  await toast(page, '监督记录已保存')
  await expect(row).toContainText('E2E 抽查 3 批放行记录')
  await row.getByRole('button', { name: '撤销' }).click()
  const box = page.locator('.el-message-box')
  await box.locator('input').fill('E2E 出差结束')
  await box.getByRole('button', { name: '撤销' }).click()
  await toast(page, '已撤销')
  await expect(row).toContainText('已撤销')
})

test('质量安全负责人书面报告：现任提交、打印，上传签字件后登记签收，作废留痕', async ({ page }) => {
  // 现任由上一个用例登记
  await login(page, 'qso1')
  await page.goto('/qso?tab=reports')
  await expect(page.getByRole('tab', { name: '书面报告' })).toHaveAttribute('aria-selected', 'true')
  await expect(page.getByText('还没有向法定代表人书面报告过')).toBeVisible()
  await page.getByRole('button', { name: '提交书面报告' }).click()
  const sb = dialog(page, '提交质量管理体系运行报告')
  await expect(sb.locator('.facts')).toContainText('成品上市放行')
  await sb.locator('#qr-operation').fill('E2E 体系运行正常')
  await sb.getByRole('button', { name: '签批并提交报告' }).click()
  await toast(page, '没有问题的写“无”')
  await sb.locator('#qr-problems').fill('E2E 主仓一次超温，已按偏差处理')
  await sb.locator('#qr-suggest').fill('E2E 建议增加备用空调')
  await sb.locator('#qr-pwd').fill(DEMO)
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const violations = await sb.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)
  })
  expect(violations).toEqual([])
  await sb.getByRole('button', { name: '签批并提交报告' }).click()
  await toast(page, '等法定代表人签收')

  // 法定代表人没有账号：打印签字，传扫描件，登记签收
  const dt = page.getByRole('dialog', { name: /^质量管理体系运行报告 TB/ })
  await dt.getByRole('button', { name: '登记签收' }).click()
  await toast(page, '扫描件')
  await dt.locator('input[type=file]').setInputFiles(pdfFile('签字报告-E2E.pdf'))
  await expect(dt.getByRole('link', { name: '签字报告-E2E.pdf' })).toBeVisible()
  await dt.locator('#qr-opinion').fill('E2E 同意')
  await dt.getByRole('button', { name: '登记签收' }).click()
  await toast(page, '已登记签收')
  await expect(dt).toContainText('王总（示例）')
  await dt.getByRole('button', { name: '打印报告' }).click()
  await expect(page).toHaveURL(/\/qso-report-print\?id=\d+/)
  const doc = page.locator('article.doc')
  await expect(doc).toContainText('E2E 建议增加备用空调')
  await expect(doc).toContainText('E2E 同意')

  await page.goto('/qso?tab=reports')
  const row = page.locator('.el-table__row').filter({ hasText: 'E2E 主仓一次超温' })
  await expect(row).toContainText('已签收')
  await row.getByRole('button', { name: '详情' }).click()
  await dt.getByRole('button', { name: '作废' }).click()
  const box = page.locator('.el-message-box')
  await box.locator('input').fill('E2E 报告期写错')
  await box.getByRole('button', { name: '作废报告' }).click()
  await toast(page, '报告已作废')
  await expect(row).toContainText('已作废')

  // 只给管理层和质量部看：销售没有这个页签，直达链接回到授权页签
  await login(page, 'sales1')
  await page.goto('/qso?tab=reports')
  await expect(page.getByRole('tab', { name: /^协助履职授权/ })).toHaveAttribute('aria-selected', 'true')
  await expect(page.getByRole('tab', { name: '书面报告' })).toHaveCount(0)
})

test('人员健康和培训：登记人员、健康检查和上岗考核，调整年度计划后由质量安全负责人批准', async ({ page }) => {
  const axe = async (d) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    const bad = await d.evaluate(async (e) => {
      const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)
    })
    expect(bad).toEqual([])
  }
  await login(page, 'qa1')
  await page.goto('/staff')
  await page.getByRole('button', { name: '登记人员' }).click()
  const sf = page.getByRole('dialog', { name: '登记人员' })
  await sf.locator('#sf-no').fill('E2E-01')
  await sf.locator('#sf-name').fill('E2E 赵打样')
  await sf.locator('#sf-post').fill('E2E 灌装打样')
  await sf.getByRole('button', { name: '登记人员' }).click()
  await toast(page, '请选择是否直接从事化妆品生产活动')
  await sf.getByText('是，上岗前和每年要健康检查').click()
  await axe(sf)
  await sf.getByRole('button', { name: '登记人员' }).click()
  await toast(page, '已登记 E2E 赵打样')

  // 登记后打开个人档案，接着登记健康检查，上传健康证明
  const dt = page.getByRole('dialog', { name: '档案 E2E 赵打样' })
  await dt.getByRole('button', { name: '登记健康检查' }).click()
  const hc = page.getByRole('dialog', { name: '登记健康检查' })
  await hc.locator('#hc-org').fill('E2E 市疾控中心')
  await hc.getByText('可以直接从事生产活动', { exact: true }).click()
  await axe(hc)
  await hc.getByRole('button', { name: '保存健康检查' }).click()
  await toast(page, '已登记健康检查')
  await dt.getByRole('button', { name: '附件' }).click()
  await dt.locator('input[type=file]').setInputFiles(pdfFile('健康证明-E2E.pdf'))
  await expect(dt.getByRole('link', { name: '健康证明-E2E.pdf' })).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).last().click()
  const row = page.locator('.el-table__row').filter({ hasText: 'E2E-01' })
  await expect(row).toContainText('没有合格记录')

  // 入职培训：每个人都要有考核结果
  await page.getByRole('tab', { name: '培训记录' }).click()
  await page.getByRole('button', { name: '登记培训' }).click()
  const ts = page.getByRole('dialog', { name: '登记培训' })
  await ts.locator('#ts-post').fill('E2E 灌装打样')
  await ts.locator('#ts-topic').fill('E2E 灌装打样上岗培训')
  await ts.locator('#ts-content').fill('岗位职责、洁净要求')
  await ts.locator('#ts-trainer').fill('质量部')
  await ts.locator('#ts-assess').fill('实操')
  await ts.locator('.el-form-item').filter({ hasText: '参加人员' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'E2E 赵打样' }).click()
  await page.keyboard.press('Escape')
  await ts.getByRole('button', { name: '保存培训记录' }).click()
  await toast(page, '每个人都要有考核结果')
  await ts.getByText('合格', { exact: true }).click()
  await axe(ts)
  await ts.getByRole('button', { name: '保存培训记录' }).click()
  await toast(page, '已保存，可在详情里上传签到表')
  await page.getByRole('tab', { name: '人员档案' }).click()
  await expect(row).not.toContainText('没有合格记录')

  // 批准过的计划要改：先调整，加一项，重新提交，由质量安全负责人批准
  await page.getByRole('tab', { name: '培训计划' }).click()
  await page.getByRole('button', { name: '调整计划' }).click()
  const box = page.locator('.el-message-box')
  await box.locator('input').fill('E2E 增加不良反应培训')
  await box.getByRole('button', { name: '调整计划' }).click()
  await toast(page, '已转为调整')
  await page.getByRole('button', { name: '添加培训项' }).click()
  const pi = page.getByRole('dialog', { name: '添加培训项' })
  await pi.locator('#pi-topic').fill('E2E 不良反应监测')
  await pi.locator('#pi-audience').fill('客服和质量部')
  await axe(pi)
  await pi.getByRole('button', { name: '添加到计划' }).click()
  await toast(page, '已添加')
  await page.getByRole('button', { name: '提交批准' }).click()
  await toast(page, '等质量安全负责人批准')

  await login(page, 'qso1')
  await page.goto('/staff?tab=plans')
  await page.getByRole('button', { name: '批准计划' }).click()
  const ap = page.getByRole('dialog', { name: /^批准 \d+ 年培训计划/ })
  await ap.locator('#ap-pwd').fill(DEMO)
  await ap.getByRole('button', { name: '签批批准' }).click()
  await toast(page, '已批准')
  await expect(page.getByText('第 2 版')).toBeVisible()

  // 含个人健康信息，其他岗位没有入口
  await login(page, 'viewer1')
  await expect(page.getByRole('navigation').first()).toBeVisible()
  await expect(page.getByRole('link', { name: '人员健康和培训' })).toHaveCount(0)
})

test('质量安全负责人考核评估：管理员登记，不符合要求的要写措施，显示当年培训学时', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/qso?tab=evaluation')
  await expect(page.getByText('每年不少于 40 学时').first()).toBeVisible()
  await page.getByRole('button', { name: '登记考核评估' }).click()
  const d = page.getByRole('dialog', { name: '登记考核评估' })
  await d.locator('#qe-by').fill('E2E 王总')
  await d.locator('#qe-ability').fill('熟悉法规和质量管理')
  await d.locator('#qe-performance').fill('按时完成放行审核和书面报告')
  await d.getByText('不符合要求', { exact: true }).click()
  await d.getByRole('button', { name: '保存考核评估' }).click()
  await toast(page, '请写明法定代表人采取的措施')
  await d.getByText('符合要求', { exact: true }).click()
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await d.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => v.id))
  expect(bad).toEqual([])
  await d.getByRole('button', { name: '保存考核评估' }).click()
  await toast(page, '请上传签字的考核表')
  const dt = page.getByRole('dialog', { name: /^考核评估 KH/ })
  await dt.locator('input[type=file]').setInputFiles(pdfFile('考核表-E2E.pdf'))
  await expect(dt.getByRole('link', { name: '考核表-E2E.pdf' })).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).last().click()
  await expect(page.locator('.el-table__row').filter({ hasText: 'E2E 王总' })).toContainText('符合要求')
})

test('投诉调查和有因启动自查：严重不良反应 15 天上报，调查、评价、自查都完成才能关闭', async ({ page }) => {
  const field = (root, label) => root.locator('.el-form-item').filter({ hasText: label })
  const axe = async (root) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return root.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const row = page.locator('main .el-table__row').filter({ hasText: 'E2E 面部红肿就医' })
  await login(page, 'qa1')
  await page.goto('/quality-events?tab=staff')
  await expect(page.locator('main .el-table__row').filter({ hasText: '不良反应监测 · qa1' })).toBeVisible()

  await page.goto('/quality-events')
  await page.getByRole('button', { name: '登记投诉' }).click()
  const cd = dialog(page, '登记投诉')
  await field(cd, '产品').first().locator('.el-select').click()
  await page.getByRole('option').filter({ hasText: '精华' }).first().click()
  await field(cd, '类别').locator('.el-select').click()
  await page.getByRole('option', { name: '不良反应' }).click()
  await cd.getByText('严重', { exact: true }).click()
  await expect(cd.getByText('受理后 15 日内')).toBeVisible()
  await cd.locator('textarea').first().fill('E2E 面部红肿就医')
  await field(cd, '投诉人及联系方式').locator('input').fill('E2E 李女士')
  await field(cd, '发生不良反应者信息').locator('input').fill('本人')
  await field(cd, '症状或者体征').locator('textarea').fill('面部红肿')
  expect(await axe(cd)).toEqual([])
  await cd.getByRole('button', { name: '登记投诉' }).click()
  await toast(page, '已登记')

  // 指定处理人、补齐监测记录、提交调查、启动自查
  await row.getByRole('button', { name: '处理' }).click()
  const dr = page.locator('.el-drawer').filter({ hasText: 'E2E 面部红肿就医' })
  await dr.locator('.el-select').click()
  await page.getByRole('option', { name: /qa1/ }).click()
  await dr.getByRole('button', { name: '指定处理人' }).click()
  await toast(page, '已指定处理人')
  await expect(dr.getByText(/还缺.*发生/)).toBeVisible()
  await dr.getByRole('button', { name: '补充监测记录' }).click()
  const day = await page.evaluate(() => new Date(Date.now() - 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }))
  for (const label of ['不良反应发生日期', '开始使用日期']) {
    await field(dr, label).locator('input').fill(day)
    await field(dr, label).locator('input').press('Enter')
  }
  await dr.getByRole('button', { name: '保存监测记录' }).click()
  await toast(page, '监测记录已保存')
  await expect(dr.getByText(/还缺/)).toHaveCount(0)
  await field(dr, '调查情况').locator('textarea').fill('核对批记录和留样，未见异常')
  await dr.getByRole('button', { name: '提交调查情况' }).click()
  await toast(page, '调查情况已提交')
  await expect(dr.getByText('评价人不能是调查人')).toBeVisible()
  expect(await axe(dr)).toEqual([])
  await field(dr, '已采取的风险控制措施').locator('textarea').fill('通知渠道暂停销售')
  await dr.getByRole('button', { name: '启动自查' }).click()
  await toast(page, '已启动')

  // 填自查报告并提交
  const kd = page.locator('.el-drawer').filter({ hasText: '有因启动自查 YY' })
  await expect(kd.getByText('E2E 面部红肿就医').first()).toBeVisible()
  await field(kd, '自查方案').locator('textarea').fill('核对原料、配方和批记录')
  await kd.getByText('产品原料', { exact: true }).click()
  await field(kd, '发现的问题').locator('textarea').fill('没有发现质量问题')
  await field(kd, '产品质量安全评价').locator('textarea').fill('个体过敏可能性大')
  await field(kd, '整改措施').locator('textarea').fill('更新使用提示')
  expect(await axe(kd)).toEqual([])
  await kd.getByRole('button', { name: '提交批准' }).click()
  await toast(page, '等待质量安全负责人批准')

  // QSO 批准、登记报告和报送，再评价投诉、上报、关闭
  await login(page, 'qso1')
  const check = (await api(page, '/qms/cause-checks'))[0]
  await page.goto(`/quality-events?tab=causeChecks&check=${check.id}`)
  await kd.locator('input[type=password]').fill(DEMO)
  await kd.getByRole('button', { name: '批准自查报告' }).click()
  await toast(page, '自查报告已批准')
  await field(kd, '反馈了哪些部门').locator('input').fill('质量部、采购部')
  await kd.getByRole('button', { name: '登记报告法定代表人' }).click()
  await toast(page, '已登记向法定代表人报告')
  await field(kd, '报送的监测机构和药监部门').locator('input').fill('省监测中心、省药监局')
  await kd.getByRole('button', { name: '登记报送监管部门' }).click()
  await toast(page, '已登记报送')
  await page.goto(`/cause-check-print?id=${check.id}`)
  await expect(page.locator('.doc')).toContainText('个体过敏可能性大')
  await expect(page.locator('.draft')).toHaveCount(0)

  await page.goto('/quality-events')
  await row.getByRole('button', { name: '关闭' }).click()
  const cl = dialog(page, '关闭投诉')
  await cl.locator('textarea').first().fill('个体过敏')
  await cl.locator('input[type=password]').fill(DEMO)
  await cl.getByRole('button', { name: '签批关闭' }).click()
  await toast(page, '不良反应须先登记监测上报')
  await cl.getByRole('button', { name: '取消' }).click()
  await row.getByRole('button', { name: '登记上报' }).click()
  const rp = dialog(page, '登记不良反应监测上报')
  await field(rp, '监测报告编号').locator('input').fill('E2E-BG-1')
  await rp.getByRole('button', { name: '登记上报' }).click()
  await toast(page, '已登记监测上报')
  await row.getByRole('button', { name: '处理' }).click()
  await dr.getByText('无法判定', { exact: true }).click()
  await field(dr, '分析评价意见').locator('textarea').fill('可能是个体过敏')
  await dr.getByRole('button', { name: '保存评价' }).click()
  await toast(page, '评价已保存')
  await dr.locator('.el-drawer__close-btn').click()
  await row.getByRole('button', { name: '关闭' }).click()
  await cl.locator('textarea').first().fill('个体过敏')
  await cl.locator('input[type=password]').fill(DEMO)
  await cl.getByRole('button', { name: '签批关闭' }).click()
  await toast(page, '投诉已关闭')
})

test('账龄分析：从应付切到应收，晚回来的应付数据不盖掉应收', async ({ page }) => {
  await login(page, 'finance1')
  const aging = (name) => ({ asOf: '2026-01-01', total: 1, notDue: 1, days1to30: 0, days31to60: 0, days61to90: 0, over90: 0,
    rows: [{ partnerName: name, partnerCode: name, openCount: 1, notDue: 1, days1to30: 0, days31to60: 0, days61to90: 0, over90: 0, total: 1 }] })
  let release
  const held = new Promise((resolve) => { release = resolve })
  await page.route('**/api/statements/aging?side=AP', async (route) => { await held; await route.fulfill({ json: aging('E2E 应付单位') }) })
  await page.route('**/api/statements/aging?side=AR', (route) => route.fulfill({ json: aging('E2E 应收客户') }))
  await page.goto('/settlement')
  await page.getByRole('tab', { name: '账龄分析' }).click()
  await page.locator('.el-radio-button').filter({ hasText: '应收账龄（客户）' }).click()
  await expect(page.locator('main .el-table__row').filter({ hasText: 'E2E 应收客户' })).toBeVisible()
  const late = page.waitForResponse('**/api/statements/aging?side=AP')
  release()
  await (await late).finished()
  await page.evaluate(() => new Promise((resolve) => setTimeout(resolve, 200)))
  await expect(page.locator('main .el-table__row').filter({ hasText: 'E2E 应收客户' })).toBeVisible()
  await expect(page.getByText('E2E 应付单位')).toHaveCount(0)
})

test('组织机构：上传法定代表人任职证明、登记授权委托并上传委托书；QSO 新增部门，必需环节覆盖', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/org')
  await expect(page.getByText('王总（示例）').first()).toBeVisible()
  await expect(page.locator('.problems')).toContainText('没有上传任职证明')
  await expect(page.locator('main .el-table__row').filter({ hasText: '质量部（示例）' })).toContainText('注册备案')
  await page.locator('main input[type=file]').first().setInputFiles(pdfFile('营业执照-E2E.pdf'))
  await expect(page.getByRole('link', { name: '营业执照-E2E.pdf' })).toBeVisible()
  await page.getByRole('button', { name: '刷新' }).click()
  await expect(page.getByText('没有上传任职证明')).toHaveCount(0)

  await page.getByRole('button', { name: '登记授权委托' }).click()
  const px = dialog(page, '登记法定代表人授权委托')
  await px.locator('#px-name').fill('E2E 赵副总')
  await px.locator('#px-job').fill('常务副总经理')
  await px.locator('#px-duties').fill('代为履行质量安全全面管理职责')
  await px.locator('#px-powers').fill('批准质量方针和目标')
  await px.getByRole('button', { name: '登记授权委托' }).click()
  await toast(page, '请上传授权委托书')
  const pf = page.getByRole('dialog', { name: /^授权委托书 FW/ })
  await pf.locator('input[type=file]').setInputFiles(pdfFile('授权委托书-E2E.pdf'))
  await expect(pf.getByText('授权委托书-E2E.pdf')).toBeVisible()
  await page.keyboard.press('Escape')
  const proxyRow = page.locator('main .el-table__row').filter({ hasText: 'E2E 赵副总' })
  await expect(proxyRow).toContainText('生效中')
  await expect(proxyRow).not.toContainText('缺授权委托书')

  await login(page, 'qso1')
  await page.goto('/org')
  await expect(page.getByRole('button', { name: '登记法定代表人' })).toHaveCount(0)
  await page.getByRole('button', { name: '新增部门' }).click()
  const dp = dialog(page, '新增部门')
  await dp.locator('#dp-name').fill('E2E 电商运营部')
  await dp.getByText('产品销售', { exact: false }).first().click()
  await dp.locator('.el-form-item').filter({ hasText: '部门负责人' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'sales1' }).click()
  await dp.locator('#dp-duties').fill('负责电商渠道的产品销售记录和退货')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const violations = await dp.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)
  })
  expect(violations).toEqual([])
  await dp.getByRole('button', { name: '新增部门' }).click()
  await toast(page, '已新增部门')
  await expect(page.locator('main .el-table__row').filter({ hasText: 'E2E 电商运营部' })).toContainText('销售')
  await expect(page.locator('.coverage')).toContainText('E2E 电商运营部')
})

test('受托生产企业名录：直达页签，按成品查委托记录和管理档案', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/oem-contracts?tab=roster')
  await expect(page.getByRole('tab', { name: '受托生产企业名录' })).toHaveAttribute('aria-selected', 'true')
  await page.getByRole('textbox', { name: '筛选受托生产企业名录' }).fill('FG-SER-001')
  const entry = page.getByRole('article').filter({ hasText: '禾川生物' }).first()
  await expect(entry).toContainText('FG-SER-001')
  await expect(entry).toContainText('管理档案')
  await expect(entry).toContainText('最近委托')
  await expect(page.getByRole('button', { name: '导出名录 Excel' })).toBeVisible()
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await page.locator('main').evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])
})

test('委托生产合同：登记、上传扫描件、QSO 逐项确认签批；委托单有了合同依据，下单时能看到', async ({ page }) => {
  await login(page, 'purchase1')
  await page.goto('/oem-contracts')
  const demoRow = page.locator('main .el-table__row').filter({ hasText: '委托加工合同及质量协议（示例）' })
  await expect(demoRow).toContainText('待签批')
  await page.getByRole('tab', { name: /委托单核对/ }).click()
  await expect(page.getByText('下单时没有合同').first()).toBeVisible()

  // 登记一份：合同写原料由受托方采购，面霜 BOM 里的原料都是品牌供料，系统标出不一致；登记错了作废
  await page.getByRole('button', { name: '登记合同' }).click()
  const ed = dialog(page, '登记委托生产合同')
  await ed.locator('.el-form-item').filter({ hasText: '委托生产的成品' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'FG-CRM-002' }).click()
  await ed.locator('#oc-title').click()
  await ed.locator('.el-form-item').filter({ hasText: '原料由谁采购' }).locator('.el-select').click()
  await page.getByRole('option', { name: '受托方采购' }).click()
  await ed.getByRole('button', { name: '保存草稿' }).click()
  await toast(page, '已登记')
  const dt = page.getByRole('dialog', { name: /^委托生产合同 HT/ })
  await expect(dt.getByText('合同约定的物料采购分工和成品现行 BOM 不一致')).toBeVisible()
  await expect(dt).toContainText('角鲨烷 在 BOM 里是品牌供料，合同约定原料受托方采购')
  await dt.getByRole('button', { name: '作废' }).click()
  const box = page.locator('.el-message-box')
  await box.locator('input').fill('E2E 采购分工写错')
  await box.getByRole('button', { name: '作废' }).click()
  await toast(page, '已作废')

  // 示例合同上传扫描件
  await page.getByRole('tab', { name: /^合同/ }).click()
  await demoRow.getByRole('button', { name: '详情' }).click()
  await dt.locator('input[type=file]').setInputFiles(pdfFile('委托合同-E2E.pdf'))
  await expect(dt.getByText('委托合同-E2E.pdf')).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  // 质量安全负责人逐项确认后签批
  await login(page, 'qso1')
  await page.goto('/oem-contracts')
  await demoRow.getByRole('button', { name: '签批' }).click()
  await dt.locator('#oc-approve-pwd').fill(DEMO)
  await dt.getByRole('button', { name: '签批生效' }).click()
  await toast(page, '没有全部确认')
  for (const cb of await dt.locator('.el-checkbox').all()) await cb.click()
  await dt.getByRole('button', { name: '签批生效' }).click()
  await toast(page, '已签批生效')
  await expect(demoRow).toContainText('执行中')
  await page.getByRole('tab', { name: /委托单核对/ }).click()
  await expect(page.getByText('下单时没有合同')).toHaveCount(0)

  // 下委托单时显示依据的合同
  await login(page, 'prod1')
  await page.goto('/production')
  await page.getByRole('button', { name: '新建生产 / 委托单' }).click()
  const mo = dialog(page, '新建生产 / 委托单')
  await mo.locator('.el-form-item').filter({ hasText: '生产方' }).locator('.el-select').click()
  await page.getByRole('option', { name: /禾川生物/ }).click()
  await mo.locator('.el-form-item').filter({ has: page.locator('#mo-fg') }).locator('.el-select').click()
  await page.getByRole('option', { name: /FG-SER-001/ }).click()
  await expect(mo.getByText(/依据委托生产合同 HT-/)).toBeVisible()
})

test('受托生产监督：登记驻厂监督和问题，重大问题转 CAPA 后才能提交；质量安全负责人审核', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/oem-supervision')
  const rows = page.locator('main .el-table__row:visible')
  const demoReview = rows.filter({ hasText: '调阅记录' })
  await expect(demoReview).toContainText('待审核')
  await expect(rows.filter({ hasText: '驻厂监督' })).toContainText('发现一般问题')
  // 前面的用例可能已经把在做的委托单都完工了，所以只看最近一次监督和没有到期
  await page.getByRole('tab', { name: /^受托厂/ }).click()
  const he = rows.filter({ hasText: '禾川生物' })
  await expect(he).toContainText(/\d{4}-\d{2}-\d{2}\d+ 次/)
  await expect(he).not.toContainText('该去监督了')

  // 从委托单页签登记驻厂监督
  await page.getByRole('tab', { name: '委托单' }).click()
  const mo = rows.filter({ hasText: '没有针对本单的监督' }).first()
  const moNo = (await mo.locator('.mono').first().textContent()).trim()
  await mo.getByRole('button', { name: '登记监督' }).click()
  const ed = dialog(page, '登记受托生产监督')
  await expect(ed.locator('.el-form-item').filter({ hasText: '委托单（选填）' })).toContainText(moNo)
  await ed.locator('.el-checkbox').filter({ hasText: '生产过程' }).click()
  await ed.locator('.el-checkbox').filter({ hasText: '检验' }).click()
  await ed.locator('#sv-content').fill('E2E 驻厂监督配制和灌装')
  await ed.getByRole('button', { name: '保存记录' }).click()
  await toast(page, '已登记')
  const dt = page.getByRole('dialog', { name: /^监督记录 JD/ })
  await expect(dt).toContainText(moNo)

  // 详情弹窗过一遍 axe（登记问题的表单也在里面）
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await dt.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])

  await dt.locator('.el-radio-button').filter({ hasText: '重大问题' }).click()
  await dt.locator('#sv-finding').fill('E2E 灌装首件未确认')
  await dt.getByRole('button', { name: '登记问题' }).click()
  await toast(page, '已登记问题')
  await expect(dt).toContainText('重大问题要转 CAPA')
  await dt.getByRole('button', { name: '提交审核' }).click()
  await toast(page, '问题 1 是重大问题，要转 CAPA')
  await dt.getByRole('button', { name: '转 CAPA' }).click()
  const cp = page.getByRole('dialog', { name: '问题 1 转 CAPA' })
  await cp.locator('#sv-capa-desc').fill('E2E 受托方修订首件确认规程并培训')
  await cp.getByRole('button', { name: '生成 CAPA' }).click()
  await toast(page, '已生成 CAPA')
  await expect(dt.getByRole('link', { name: /CAPA CA/ })).toBeVisible()
  await dt.getByRole('button', { name: '提交审核' }).click()
  await toast(page, '等质量安全负责人审核')
  await page.getByRole('tab', { name: '委托单' }).click()
  await expect(rows.filter({ hasText: moNo })).toContainText('待审核')

  // 质量安全负责人审核示例的批记录调阅
  await login(page, 'qso1')
  await page.goto('/oem-supervision')
  await demoReview.getByRole('button', { name: '审核' }).click()
  await dt.locator('#sv-review-pwd').fill(DEMO)
  await dt.getByRole('button', { name: '审核通过' }).click()
  await toast(page, '已审核')
  await expect(demoReview).toContainText('已审核')
})

test('召回演练：按出库列出要联系的对象，联系不上的没达标要转 CAPA，质量安全负责人审核', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/quality-events?tab=drills')
  const rows = page.locator('main .el-table__row:visible')
  const demo = rows.filter({ hasText: '已审核' }).first()
  await expect(demo).toContainText('达标')
  const batchNo = (await demo.locator('a.batch').first().textContent()).trim()

  await page.getByRole('button', { name: '发起演练' }).click()
  const st = dialog(page, '发起召回演练')
  await expect(st.getByRole('button', { name: '发起演练' })).toBeDisabled()
  await st.locator('#rd-batch').fill(batchNo)
  await st.getByRole('button', { name: '列出要联系的对象' }).click()
  await expect(st).toContainText('收货客户')
  await expect(st).toContainText('受托生产企业 1：禾川生物')
  await st.locator('#rd-scenario').fill('E2E 假设消费者投诉异味')
  await st.getByRole('button', { name: '发起演练' }).click()
  await toast(page, '开始计时')
  const dt = page.getByRole('dialog', { name: /^召回演练 RD/ })
  await expect(dt).toContainText(batchNo)

  // 详情弹窗过一遍 axe
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await dt.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])

  // 第一家客户联系不上，其余都联系上；仓库实盘照账面填
  const lines = dt.locator('.el-table__row:visible')
  const count = await lines.count()
  for (let i = 0; i < count; i++) {
    const line = lines.nth(i)
    await line.getByRole('button', { name: '登记' }).click()
    const rc = page.getByRole('dialog', { name: /^登记联系结果/ })
    const label = await rc.locator('.el-form-item__label').allTextContents()
    if (i === 0) {
      await rc.locator('.el-radio-button').filter({ hasText: '联系不上' }).click()
      await rc.locator('#rd-note').fill('E2E 电话两次未接')
    }
    const book = label.join(' ').match(/实盘数量（账面 ([\d.,]+)）/)
    if (book) await rc.locator('#rd-qty').fill(book[1].replace(/,/g, ''))
    await rc.getByRole('button', { name: '保存联系结果' }).click()
    await toast(page, '已登记联系结果')
    await expect(rc).toBeHidden()
  }
  await expect(dt).toContainText('联系不上')
  await expect(dt).toContainText('没达标，要先转 CAPA 才能提交')
  await dt.getByRole('button', { name: '转 CAPA' }).click()
  const cp = page.getByRole('dialog', { name: '召回演练没达标，转 CAPA' })
  await cp.locator('#rd-capa-desc').fill('E2E 更新客户紧急联系人名单')
  await cp.getByRole('button', { name: '生成 CAPA' }).click()
  await toast(page, '已生成 CAPA')
  await dt.locator('#rd-summary').fill('E2E 第一家客户联系不上')
  await dt.getByRole('button', { name: '提交审核' }).click()
  await toast(page, '等质量安全负责人审核')
  const mine = rows.filter({ hasText: '待审核' }).first()
  await expect(mine).toContainText('没达标')

  await login(page, 'qso1')
  await page.goto('/')
  await expect(page.locator('main')).toContainText('召回演练待审核')
  await page.goto('/quality-events?tab=drills')
  await rows.filter({ hasText: '待审核' }).first().getByRole('button', { name: '审核' }).click()
  await dt.locator('#rd-review-pwd').fill(DEMO)
  await dt.getByRole('button', { name: '审核通过' }).click()
  await toast(page, '已审核')
  await expect(rows.filter({ hasText: '待审核' })).toHaveCount(0)
})

test('委托方提供物料验收标准：受托厂在门户确认品牌供料的验收标准，质量部可以登记线下交接', async ({ page }) => {
  // 前面的用例会完成或取消示例委托单，这里自己下一张（精华液：精华瓶、彩盒、烟酰胺、透明质酸钠是品牌供料）
  await login(page, 'admin', 'Admin@123456')
  await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const get = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const oem = (await get('/partners')).find((p) => p.code === 'OEM-A3')
    const fg = (await get('/items')).find((i) => i.code === 'FG-SER-001')
    await fetch('/api/mfg-orders', { method: 'POST', headers: h, body: JSON.stringify({ factoryId: oem.id, fgItemId: fg.id, plannedQty: 100 }) })
  })
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => {
      const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
    })
  }

  await login(page, 'qa1')
  await page.goto('/specs?tab=oem')
  const rows = page.locator('main .el-table__row:visible')
  await expect(rows.filter({ hasText: 'PK-BTL-001' }).first()).toContainText('已确认')
  await expect(rows.filter({ hasText: 'PK-BTL-001' }).first()).toContainText('门户确认')
  await expect(rows.filter({ hasText: 'RM-NIA-001' }).first()).toContainText('没有生效的标准')
  await expect(rows.filter({ hasText: 'RM-NIA-001' }).first()).toContainText('Niacinamide')
  const box = rows.filter({ hasText: 'PK-BOX-002' }).first()
  await expect(box).toContainText('待受托厂确认')
  // 线下交接的弹窗过一遍 axe，先不登记，让受托厂在门户确认
  await box.getByRole('button', { name: '登记线下交接' }).click()
  const d = page.getByRole('dialog', { name: /^登记线下交接/ })
  await expect(d).toContainText('禾川生物')
  expect(await axe(d)).toEqual([])
  await d.getByRole('button', { name: '登记交接' }).click()
  await toast(page, '请填写受托厂的接收人')
  await d.getByRole('button', { name: '取消' }).click()

  await login(page, 'oem1')
  await page.getByRole('tab', { name: /物料验收标准/ }).click()
  const card = page.locator('.order').filter({ hasText: '精华彩盒 v2' })
  await expect(card).toContainText('印刷内容')
  await expect(card).toContainText('待受托厂确认')
  await expect(page.locator('.order').filter({ hasText: '烟酰胺' })).toContainText('品牌方还没有提供标准')
  await expect(page.locator('.order').filter({ hasText: '烟酰胺' })).toContainText('Niacinamide')
  expect(await axe(page.locator('main'))).toEqual([])
  await card.getByRole('button', { name: '确认收到第 1 版' }).click()
  await toast(page, '已确认收到 精华彩盒 v2')
  await expect(card).toContainText('已确认')
  await expect(card.getByRole('button', { name: /确认收到/ })).toHaveCount(0)

  await login(page, 'qa1')
  await page.goto('/specs?tab=oem')
  await expect(rows.filter({ hasText: 'PK-BOX-002' }).first()).toContainText('门户确认')
  await expect(rows.filter({ hasText: 'PK-BOX-002' }).first().getByRole('button', { name: '登记线下交接' })).toHaveCount(0)
})

test('贮存环境：录入温湿度先提示超限，导入记录仪 CSV 超限生成偏差，选区域看趋势图', async ({ page }) => {
  await login(page, 'purchase1') // 有仓库角色：能录入、导入，不能设区域和作废
  await page.goto('/storage-env')
  await expect(page.getByRole('button', { name: '新增区域' })).toHaveCount(0)
  const rows = page.locator('main .el-table__row:visible')
  const wh = rows.filter({ hasText: '华东主仓常温区' })
  await expect(wh).toContainText('温度 10–30℃，湿度 ≤75%')
  await expect(wh).toContainText('正常')

  // 记录仪导出的 CSV：英文表头、斜杠日期、带秒；昨晚 20:30 超温，21:00 恢复
  const day = new Date(Date.now() - 86400000).toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' }).replace(/-/g, '/')
  await wh.getByRole('button', { name: '导入' }).click()
  const im = dialog(page, '导入温湿度记录：华东主仓常温区')
  await im.locator('input[type=file]').setInputFiles({ name: 'logger.csv', mimeType: 'text/csv',
    buffer: Buffer.from(['Time,Temperature(°C),Humidity(%RH)', `${day} 20:00:00,24.36,52`, `${day} 20:30:00,31.2℃,55%`, `${day} 21:00:00,25.0,53`].join('\r\n') + '\r\n') })
  await expect(im.getByText('预检通过：3 条温湿度记录')).toBeVisible()
  await expect(im.getByText('超限 1 条，新的超限 1 次，各生成一份偏差')).toBeVisible()
  await im.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入 3 条温湿度记录')

  // 手工录入：填超限的值先提示，改回正常再保存
  await wh.getByRole('button', { name: '录入' }).click()
  const rc = dialog(page, '录入温湿度：华东主仓常温区')
  await rc.locator('#er-temp').fill('33.5')
  await rc.locator('#er-rh').fill('50')
  await expect(rc).toContainText('温度高于上限 30℃，保存后会生成偏差')
  await rc.locator('#er-temp').fill('23')
  await rc.locator('#er-rh').click()
  await expect(rc).not.toContainText('保存后会生成偏差')
  await rc.getByRole('button', { name: '保存记录' }).click()
  await toast(page, '已保存，在范围内')

  // 超限页签：新的一次已恢复，偏差待处理；详情列出主仓现有的批次
  await page.getByRole('tab', { name: /^超限/ }).click()
  const ex = rows.filter({ hasText: '31.2℃' })
  await expect(ex).toContainText('已恢复')
  await expect(ex).toContainText('处理中')
  await ex.getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^温湿度超限 TH/ })
  await expect(dt).toContainText('温度 31.2℃ 高于上限 30℃')
  await expect(dt).toContainText('可能受影响的批次')
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  // 记录页签选区域：温度、湿度两张趋势图，键盘能逐条看
  await page.getByRole('tab', { name: /^记录/ }).click()
  await page.getByRole('combobox', { name: '区域' }).click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '华东主仓常温区' }).click()
  const charts = page.locator('.env-trend')
  await expect(charts).toHaveCount(2)
  await charts.first().locator('.plot').focus()
  await page.keyboard.press('ArrowLeft')
  await expect(charts.first().locator('.tip')).toContainText('℃')
  await expect(rows.filter({ hasText: '31.2℃' })).toContainText('超限')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await page.locator('main').evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])
})

test('贮存和运输：成品有运输条件，销售登记发运，途中超温生成偏差，质量部门作废后可以重登', async ({ page }) => {
  await login(page, 'sales1') // 销售能登记运输记录，不能设运输条件、不能作废
  await page.goto('/storage-env?tab=transport')
  await expect(page.getByRole('heading', { name: '贮存和运输' })).toBeVisible()
  const pane = page.locator('#pane-transport')
  await expect(pane.getByRole('button', { name: '设定运输条件' })).toHaveCount(0)
  const rows = pane.locator('.el-table__row:visible')
  await expect(rows.filter({ hasText: '烟酰胺精华液 30ml' }).first()).toContainText('5–30℃，记录途中温度')
  // 示例：京东那单顺丰发运、第一批从禾川到仓都登记了
  await expect(rows.filter({ hasText: '顺丰速运（示例）' })).toContainText('符合')
  await expect(rows.filter({ hasText: '禾川生物自有货车（示例）' })).toContainText('受托厂成品到仓')

  // 待登记：今天华东主仓的出库单（天猫那单），点登记带出设了运输条件的单据
  await rows.filter({ hasText: '销售发运 · 华东主仓' }).first().getByRole('button', { name: '登记' }).click()
  const d = dialog(page, '登记运输记录')
  await expect(d).toContainText('天猫旗舰店（示例）')
  await expect(d).toContainText('运输条件：5–30℃，记录途中温度')
  await expect(d).toContainText('选中的产品要求记录途中温度，保存后会生成偏差')
  await d.locator('#tr-carrier').fill('中通快递（E2E）')
  await d.locator('.el-form-item').filter({ hasText: '途中记录了温度' }).locator('.el-switch').click()
  await expect(d).not.toContainText('保存后会生成偏差')
  await d.locator('#tr-low').fill('20')
  await d.getByRole('spinbutton', { name: '途中最高温度' }).fill('33')
  await d.getByRole('button', { name: '保存运输记录' }).click()
  await toast(page, '不符合：最高温度 33℃ 高于上限 30℃')
  const rec = rows.filter({ hasText: '中通快递（E2E）' })
  await expect(rec).toContainText('不符合')
  await expect(rec).toContainText('偏差 DV')
  await rec.getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^运输记录 YS/ })
  await expect(dt).toContainText('天猫旗舰店（示例）')
  await expect(dt).toContainText('20–33℃')
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(rec.getByRole('button', { name: '作废' })).toHaveCount(0)

  // 总览有不符合的待办；质量部门作废后这张出库单回到待登记
  await login(page, 'qa1')
  await page.goto('/')
  await expect(page.getByText('运输条件不符合').first()).toBeVisible()
  await page.goto('/storage-env?tab=transport')
  await rows.filter({ hasText: '中通快递（E2E）' }).getByRole('button', { name: '作废' }).click()
  await page.locator('.el-message-box input').fill('E2E：温度抄错了')
  await page.locator('.el-message-box').getByRole('button', { name: '作废' }).click()
  await toast(page, '已作废')
  await expect(rows.filter({ hasText: '中通快递（E2E）' })).toContainText('已作废')
  await expect(rows.filter({ hasText: '销售发运 · 华东主仓' }).first()).toBeVisible()
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await page.locator('main').evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])
})

test('留样地点：住所不需要报告，其他经营场所按首次留样算截止日，登记报告后待办消失；放行默认选默认地点', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/')
  await expect(page.getByText('留样地点待报告').first()).toBeVisible()
  await page.goto('/qms?tab=retainSites')
  const pane = page.locator('#pane-retainSites')
  const rows = pane.locator('.el-table__row')
  const hq = rows.filter({ hasText: '品质部留样室' })
  await expect(hq).toContainText('默认')
  await expect(hq).toContainText('不需要报告')
  const ec = rows.filter({ hasText: '华东主仓留样柜' })
  await expect(ec).toContainText('待报告')
  await expect(ec).toContainText('截止')
  // 不在所在地的其他经营场所不能登记
  await pane.getByRole('button', { name: '登记留样地点' }).click()
  const sd = dialog(page, '登记留样地点')
  await sd.locator('#rs-code').fill('RS-E2E')
  await sd.locator('#rs-name').fill('E2E 外地仓')
  await sd.getByText('其他经营场所').click()
  await sd.locator('#rs-address').fill('外省某市某路 1 号')
  await sd.getByRole('button', { name: '保存留样地点' }).click()
  await toast(page, '其他经营场所要在住所或主要经营场所所在地')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const axe = (loc) => loc.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(await axe(sd)).toEqual([])
  await sd.getByRole('button', { name: '取消' }).click()

  // 登记报告
  await ec.getByRole('button', { name: '登记报告' }).click()
  const rp = dialog(page, '登记报告：华东主仓留样柜')
  await expect(rp).toContainText('首次留样')
  await rp.locator('#rp-authority').fill('浦东新区市场监督管理局（E2E）')
  await rp.locator('#rp-ref').fill('E2E-001')
  expect(await axe(rp)).toEqual([])
  await rp.getByRole('button', { name: '登记报告' }).click()
  await toast(page, '华东主仓留样柜：已报告')
  await expect(ec).toContainText('回执 E2E-001')
  await expect(ec.getByRole('button', { name: '作废报告' })).toBeVisible()
  expect(await axe(page.locator('main'))).toEqual([])
  await page.goto('/')
  await expect(page.locator('main')).toContainText('总览')
  await expect(page.getByText('留样地点待报告')).toHaveCount(0)

  // 留样台账显示地点
  await page.goto('/qms?tab=retains')
  await expect(page.locator('#pane-retains .el-table__row').first()).toContainText('品质部留样室')

  // 放行弹窗默认选默认地点
  await login(page, 'qso1')
  await page.goto('/quality')
  const fgRow = page.locator('.el-table__row').filter({ has: page.getByRole('button', { name: '上市放行审核' }) }).first()
  await fgRow.getByRole('button', { name: '上市放行审核' }).click()
  const rel = dialog(page, '成品上市放行')
  await expect(rel.locator('.el-form-item').filter({ hasText: '留样地点' }).locator('.el-select')).toContainText('品质部留样室（住所）')
  await expect(rel.getByText('存放位置')).toBeVisible()
  // 精华液的包材没有设计稿：提示人工核对标签上的生产企业，默认不拦
  await expect(rel.getByText('标签上的生产企业 · 没有设计稿')).toBeVisible()
  await expect(rel.locator('#rel-label-note')).toBeVisible()
  await rel.getByRole('button', { name: '取消' }).click()
})

test('留样观察：作废录错的观察，重新登记为异常后生成偏差', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/qms?tab=retains')
  // 示例数据里两份精华液留样今天观察过；取一份今天有观察记录的
  const held = (await api(page, '/qms/retains')).filter((r) => r.status === 'HELD' && r.observations.some((o) => !o.voided && o.observedOn === r.observe?.lastObservedOn))
  expect(held.length).toBeGreaterThan(0)
  const target = held[0]
  const pane = page.locator('#pane-retains')
  await pane.getByPlaceholder('搜索批号、产品、地点').fill(target.batchNo)
  const row = pane.locator('.el-table__row').filter({ hasText: target.batchNo }).first()
  await expect(row).toContainText('下次')
  await row.locator('.el-table__expand-icon').click()
  const detail = pane.locator('.detail').filter({ hasText: '观察' }).first()
  await expect(detail).toContainText('外观性状、色泽、气味、包装密封')
  await detail.getByRole('button', { name: '作废' }).first().click()
  const box = page.locator('.el-message-box')
  await box.locator('input').fill('E2E 录错了')
  await box.getByRole('button', { name: '确认作废' }).click()
  await toast(page, '已作废')
  await expect(pane.locator('.detail').first()).toContainText('已作废：E2E 录错了')

  await pane.getByRole('button', { name: /登记留样观察/ }).click()
  const d = dialog(page, '登记留样观察')
  const rows = d.locator('.el-table__row')
  await expect(rows.first()).toBeVisible()
  // 只登记这一份（其他留样今天已经观察过）
  const n = await rows.count()
  for (let i = 0; i < n; i++) {
    const r = rows.nth(i)
    const cb = r.getByRole('checkbox')
    const mine = (await r.innerText()).includes(target.batchNo)
    if ((await cb.isChecked()) !== mine) await r.locator('.el-checkbox').click()
  }
  const mineRow = rows.filter({ hasText: target.batchNo })
  await mineRow.getByText('异常', { exact: true }).click()
  await expect(d.getByText('异常的留样要写明异常情况')).toBeVisible()
  await expect(d.getByRole('button', { name: /登记观察结果/ })).toBeDisabled()
  await mineRow.getByRole('textbox').fill('E2E 轻微分层')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await d.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])
  await d.getByRole('button', { name: '登记观察结果（1 份）' }).click()
  await toast(page, '偏差')
  await expect(d).toBeHidden()
  await expect(pane.locator('.detail').first()).toContainText('E2E 轻微分层')
  await expect(pane.locator('.detail').first()).toContainText('偏差 DV-')
  // 偏差页能看到这份重大偏差
  const devs = await api(page, '/qms/deviations')
  expect(devs.some((x) => x.batchNo === target.batchNo && x.level === 'MAJOR' && x.title.startsWith('留样观察异常'))).toBe(true)
})

test('产品销售记录：列出法规要求的内容，缺的标出来，价格只给销售看，能导出', async ({ page }) => {
  await login(page, 'sales1')
  await page.goto('/sales?tab=records')
  const table = page.locator('.rec-table')
  // 示例数据里两张出库单没有定价，客户有示例地址和联系方式，精华液标签净含量 30mL
  await expect(table.locator('.el-table__row').first()).toBeVisible()
  await expect(table).toContainText('30mL')
  await expect(table).toContainText('示例地址')
  await expect(table).toContainText('限期使用')
  await expect(table).toContainText('没有价格')
  await expect(page.locator('.el-alert').filter({ hasText: '缺的内容' })).toBeVisible()
  await expect(table.getByText('含税单价')).toBeVisible()
  await page.getByText('只看不全的').click()
  await expect(table.getByText('齐全', { exact: true })).toHaveCount(0)
  const [xlsx] = await Promise.all([page.waitForEvent('download'), page.getByRole('button', { name: '导出销售记录' }).click()])
  expect(xlsx.suggestedFilename()).toMatch(/^产品销售记录-/)
  // 出库单列表也标出来
  await page.locator('.seg').getByText('销售出库单').click()
  await expect(page.locator('.el-table__row').filter({ hasText: '京东自营' }).first()).toContainText('不全')

  // QA 看得到记录，看不到价格
  await login(page, 'qa1')
  await page.goto('/sales?tab=records')
  await expect(page.locator('.rec-table')).toContainText('30mL')
  await expect(page.locator('.rec-table').getByText('含税单价')).toHaveCount(0)
  await expect(page.getByText('价格只有销售、财务和管理员能看')).toBeVisible()
})

test('出库后补单价：缺单价的行列出来，补上后进应收、占额度；没进对账单的可以改价，QA 看不到；销售在对账结算只看到客户应收', async ({ page }) => {
  await login(page, 'sales1')
  // 总览待办：示例数据里京东和天猫各有一张没定价的出库单（前面经销商审核发货的也没定价）
  await page.goto('/')
  await expect(page.getByText('出库行没有单价').first()).toBeVisible()
  await page.goto('/sales?tab=unpriced')
  const card = page.locator('.el-card').filter({ hasText: '补上单价前不进应收对账单' })
  const tmRow = card.locator('.el-table__row').filter({ hasText: '天猫旗舰店' })
  await expect(tmRow).toHaveCount(1)
  const before = await card.locator('.el-table__row').count()
  await expect(page.locator('.seg')).toContainText(`缺单价（${before}）`)
  await tmRow.getByRole('spinbutton', { name: /含税单价/ }).fill('99')
  await page.getByRole('button', { name: '保存 1 行单价' }).click()
  await toast(page, '已补 1 行单价')
  await expect(card.locator('.el-table__row')).toHaveCount(before - 1)
  await expect(page.locator('.seg')).toContainText(before > 1 ? `缺单价（${before - 1}）` : '缺单价')

  // 销售进对账结算只看到客户应收：没有应付对账单、进项发票和应付账龄
  await page.locator('nav').getByRole('link', { name: '对账结算' }).click()
  await expect(page.getByRole('tab', { name: '客户应收对账' })).toHaveAttribute('aria-selected', 'true')
  await expect(page.getByRole('tab', { name: '对账单', exact: true })).toHaveCount(0)
  await expect(page.getByRole('tab', { name: '进项发票台账' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '生成对账单' })).toHaveCount(0)
  await expect(page.locator('.kpi-card')).toHaveCount(1)
  await expect(page.locator('.kpi-card')).toContainText('待回款客户应收')
  await page.getByRole('tab', { name: '账龄分析' }).click()
  await expect(page.getByRole('radio', { name: '应收账龄（客户）' })).toBeChecked()
  await expect(page.getByText('应付账龄（供应商/受托厂）')).toHaveCount(0)
  await expect(page.locator('.el-message--error')).toHaveCount(0)

  // 生成应收单前提示还没补的
  await page.getByRole('tab', { name: '客户应收对账' }).click()
  await page.getByRole('button', { name: '生成客户应收单' }).click()
  const arDlg = dialog(page, '生成客户应收对账单')
  await arDlg.locator('.el-select').first().click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '京东自营入仓' }).click()
  await expect(arDlg.locator('.el-alert')).toContainText('1 行出库没有单价')
  await arDlg.getByRole('button', { name: '取消' }).click()

  // 出库单上改价（财务也能改）：要写原因
  await login(page, 'finance1')
  await page.goto('/sales')
  const tmOrder = page.locator('.el-table__row').filter({ hasText: '天猫旗舰店' }).filter({ hasText: '¥99' }).first()
  await tmOrder.getByRole('button', { name: /^改 .* 的单价$/ }).click()
  const rp = dialog(page, '更正出库单价')
  await expect(rp).toContainText('现在 ¥99')
  await rp.locator('#rp-price').fill('108')
  await rp.getByRole('button', { name: '确认改价' }).click()
  await toast(page, '请写明更正原因')
  await rp.locator('#rp-reason').fill('按年度合同价更正')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  const bad = await rp.evaluate(async (e) => {
    const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
    return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
  })
  expect(bad).toEqual([])
  await rp.getByRole('button', { name: '确认改价' }).click()
  await toast(page, '的单价已更正')
  await expect(page.locator('.el-table__row').filter({ hasText: '天猫旗舰店' }).filter({ hasText: '¥108' }).first()).toBeVisible()

  // QA 没有缺单价页签，也没有改价按钮
  await login(page, 'qa1')
  await page.goto('/sales?tab=unpriced')
  await expect(page.locator('.seg').getByText('缺单价')).toHaveCount(0)
  await expect(page.getByRole('button', { name: /^改 .* 的单价$/ })).toHaveCount(0)
})

test('受控文件培训考核：确认已读后由质量人员登记考核，没通过可以补考', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/docs')
  const open = async () => {
    await page.locator('.el-table__row').filter({ hasText: 'SOP-QA-001' }).getByRole('button', { name: '详情' }).click()
    return page.getByRole('dialog', { name: /^受控文件 SOP-QA-001/ })
  }
  let dt = await open()
  // 前面的用例已设生产计划岗位、prod1 已确认；打开考核
  await dt.locator('.roles-row').getByRole('button', { name: '修改' }).click()
  await dt.locator('.roles-row').getByText('确认后还要考核').click()
  await dt.locator('.roles-row').getByRole('button', { name: '保存' }).click()
  await toast(page, '已修改确认岗位')
  await expect(dt.getByText('考核通过 0 / 1')).toBeVisible()
  await expect(dt.locator('.ack-box')).toContainText('待考核')

  await dt.getByRole('button', { name: '登记考核' }).click()
  const as = page.getByRole('dialog', { name: /登记考核/ })
  const line = as.locator('.assess-line').first()
  await line.getByText('未通过', { exact: true }).click()
  await line.getByRole('spinbutton').fill('55')
  await as.getByRole('button', { name: '保存考核结果' }).click()
  await toast(page, '请写明原因和补考安排')
  await line.getByRole('textbox').fill('E2E 称量步骤答错')
  await as.getByRole('button', { name: '保存考核结果' }).click()
  await toast(page, '已登记 1 人的考核结果')
  await expect(dt.locator('.ack-box')).toContainText('考核未通过')

  // 补考通过
  await dt.getByRole('button', { name: '登记考核' }).click()
  await as.locator('.el-form-item').filter({ hasText: '考核方式' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '现场操作' }).click()
  await as.locator('.assess-line').first().getByText('通过', { exact: true }).click()
  await as.getByRole('button', { name: '保存考核结果' }).click()
  await toast(page, '已登记 1 人的考核结果')
  await expect(dt.getByText('考核通过 1 / 1')).toBeVisible()
  await expect(dt.getByRole('button', { name: '登记考核' })).toHaveCount(0)
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  // 导出培训考核记录
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出培训考核记录' }).click()
  expect((await download).suggestedFilename()).toMatch(/^培训考核记录-.*\.xlsx$/)
})

test('制度覆盖：受控文件标注对应的制度，按检查要点汇总已建立和缺的制度', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/docs?tab=procedures')
  const row = (label) => page.locator('.el-table__row').filter({ hasText: label }).first()
  // 示例 SOP-QA-001 标了物料放行，前面的用例已签批生效
  await expect(row('物料放行')).toContainText('已建立')
  await expect(row('物料放行')).toContainText('SOP-QA-001')
  await expect(row('产品放行')).toContainText('缺')
  await row('物料放行').getByRole('link', { name: 'SOP-QA-001' }).click()
  const dt = page.getByRole('dialog', { name: /^受控文件 SOP-QA-001/ })
  const pr = dt.locator('.proc-row')
  await expect(pr).toContainText('物料进货查验')
  await pr.getByRole('button', { name: '修改' }).click()
  await pr.locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: /^产品放行$/ }).click()
  await page.keyboard.press('Escape')
  await pr.getByRole('button', { name: '保存' }).click()
  await toast(page, '已修改对应的制度')
  await expect(pr).toContainText('产品放行')
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row('产品放行')).toContainText('已建立')
})

test('变更控制：评估生成行动项、QSO 批准、负责人完成、QSO 关闭', async ({ page }) => {
  test.setTimeout(240_000)
  const open = async () => {
    await page.goto('/changes')
    await page.locator('.el-table__row').filter({ hasText: '甘油增加第二供应商' }).getByRole('button', { name: '详情' }).click()
    return page.getByRole('dialog', { name: /^变更 CC/ })
  }
  await login(page, 'qa1')
  let dt = await open()
  await dt.locator('#cc-impact').fill('E2E：供应商变更，需验证首批')
  await dt.getByText('验证', { exact: true }).click()
  await dt.getByRole('button', { name: '保存评估' }).click()
  await toast(page, '评估已保存')
  await expect(dt.locator('.el-table__row').filter({ hasText: '完成验证' })).toBeVisible()

  await login(page, 'qso1')
  dt = await open()
  await dt.locator('#cc-password').fill(DEMO)
  await dt.getByRole('button', { name: '批准变更' }).click()
  await toast(page, '已批准')
  await expect(dt.getByRole('button', { name: '关闭变更' })).toBeDisabled()

  await login(page, 'qa1')
  dt = await open()
  await dt.locator('.el-table__row').filter({ hasText: '完成验证' }).getByRole('button', { name: '登记完成' }).click()
  await page.locator('.el-message-box input').fill('E2E 首批验证合格')
  await page.locator('.el-message-box').getByRole('button', { name: '登记完成' }).click()
  await toast(page, '已登记完成')

  await login(page, 'qso1')
  dt = await open()
  await dt.locator('#cc-close-note').fill('E2E 第二供应商已投用')
  await dt.locator('#cc-password').fill(DEMO)
  await dt.getByRole('button', { name: '关闭变更' }).click()
  await toast(page, '变更已关闭')
  await expect(dt.getByText('已关闭').first()).toBeVisible()
})

test('发起配方变更：可以关联实施中的变更，选项读完前不能保存', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/formulas')
  await page.getByRole('button', { name: '发起配方变更' }).first().click()
  const dr = dialog(page, '发起配方变更')
  // 开关默认关闭：选填
  await expect(dr.getByText('关联的变更（选填）')).toBeVisible()
  await expect(dr.getByRole('button', { name: '保存草稿' })).toBeEnabled()
  await dr.getByRole('button', { name: '取消' }).click()
})

test('研发配方时算原料成本：按含量试算、手填单价、建成草稿，销售和只读账号没有入口', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/formulas?tab=cost')
  const pane = page.locator('.el-tab-pane').filter({ hasText: '试算不保存' })
  const pick = async (i, code) => {
    await pane.getByLabel(`第 ${i} 行原料`).click()
    await page.getByRole('option', { name: new RegExp(code) }).click()
    // 等下拉收起，否则下一行会点到正在收起的那个
    await expect(page.getByRole('option')).toHaveCount(0)
  }
  const total = pane.getByTestId('formula-cost-total')
  const amount = async (label, value) => {
    await pane.getByLabel(label, { exact: true }).fill(value)
    await pane.getByLabel(label, { exact: true }).press('Tab')
  }
  await amount('每件净含量（g）', '50')
  // 烟酰胺 50 g × 4% = 0.002 kg × 180 = 0.36；甘油 50 g × 10% = 0.005 kg × 12 = 0.06
  await pick(1, 'RM-NIA-001')
  await amount('第 1 行含量', '4')
  await expect(total).toHaveText('¥0.36')
  await pane.getByRole('button', { name: '添加一行' }).click()
  await pick(2, 'RM-GLY-002')
  await amount('第 2 行含量', '10')
  await expect(total).toHaveText('¥0.42')
  await expect(pane.getByTestId('formula-cost-per-kg')).toHaveText('¥8.4')
  // 供应商给了新报价，先手填着算
  await amount('甘油的试算单价', '20')
  await expect(total).toHaveText('¥0.46')
  // 换成按每件用量填，数值跟着换算，成本不变
  await pane.getByText('每件用量', { exact: true }).first().click()
  await expect(pane.getByLabel('第 1 行每件用量')).toHaveValue('0.002000')
  await expect(total).toHaveText('¥0.46')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  expect(await pane.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))).toEqual([])

  // 选了成品能带入生效配方，和生效版本比较；再打开变更草稿，内容带过去，弹窗里同样算成本
  await expect(pane.getByRole('button', { name: '用这个配方发起变更' })).toBeDisabled()
  await pane.getByLabel('成品', { exact: true }).click()
  await page.getByRole('option', { name: /FG-CRM-002/ }).click()
  await pane.getByRole('button', { name: /带入生效配方/ }).click()
  await expect(pane.getByText('没有变化')).toBeVisible()
  await pane.getByRole('button', { name: '用这个配方发起变更' }).click()
  const dr = dialog(page, '发起配方变更')
  // 只算原料，生效配方里的包材要跟着带进草稿
  await expect(dr.getByTestId('formula-cost-total')).toHaveText('¥1.348')
  await expect(dr.locator('.bom-row').filter({ hasText: 'PK-JAR-003' })).toHaveCount(1)
  await expect(dr.locator('.cost')).not.toContainText('PK-JAR-003')
  await dr.getByRole('button', { name: '取消' }).click()

  for (const u of ['sales1', 'viewer1']) {
    await login(page, u)
    await page.goto('/formulas?tab=cost')
    await expect(page.getByText('配方和用量不对销售和只读账号开放').first()).toBeVisible()
    await expect(page.getByRole('tab', { name: '成本试算' })).toHaveCount(0)
  }
})

test('标签设计稿：对照成分表逐项评审，上传文件后 QSO 批准', async ({ page }) => {
  await login(page, 'qso1')
  await page.goto('/artworks')
  await page.locator('.el-table__row').filter({ hasText: 'PK-JAR-003' }).getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^设计稿 LA/ })
  await expect(dt.getByText('角鲨烷').first()).toBeVisible()
  await expect(dt.getByRole('button', { name: '批准', exact: true })).toBeDisabled()
  await expect(dt.getByText('自有工厂（示例）').first()).toBeVisible()
  const items = dt.locator('.label-item')
  await expect(items).toHaveCount(15)
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  expect(await dt.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))).toEqual([])
  // 普通化妆品没有注册证书编号，警示用语标在彩盒上：选不标注要写说明，写了才能批准
  for (const row of await items.all()) {
    const omit = ['REG_NO', 'WARNING'].includes(await row.getAttribute('data-item'))
    await row.getByText(omit ? '不标注' : '符合', { exact: true }).click()
  }
  await expect(dt.getByRole('button', { name: '批准', exact: true })).toBeDisabled()
  await dt.getByLabel('特殊化妆品注册证书编号的说明').fill('普通化妆品')
  await dt.getByLabel('安全警示用语的说明').fill('标在彩盒上')
  await expect(dt.getByRole('button', { name: '批准', exact: true })).toBeEnabled()
  await dt.locator('#aw-password').fill(DEMO)
  await dt.getByRole('button', { name: '批准', exact: true }).click()
  await toast(page, '还没有上传设计稿文件')
  await dt.locator('input[type=file]').setInputFiles(pdfFile('面霜瓶设计稿-v1.pdf'))
  await toast(page, '已上传')
  await dt.getByRole('button', { name: '批准', exact: true }).click()
  await toast(page, '已批准')
  await expect(dt.getByText('已批准').first()).toBeVisible()
  await expect(dt.locator('.el-table__row').filter({ hasText: '安全警示用语' })).toContainText('标在彩盒上')
})

test('包材放行：要确认印刷内容一致，供应商送来的还要有这家的签样；放行后记入印刷批次', async ({ page }) => {
  test.setTimeout(120_000)
  await login(page, 'purchase1')
  const batchNo = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const j = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const jar = (await j('/items')).find((i) => i.code === 'PK-JAR-003')
    const mp = (await j('/partners')).find((p) => p.code === 'SUP-MP')
    const wh = (await j('/warehouses')).find((w) => w.code === 'WH-MAIN')
    const po = await fetch('/api/purchase-orders', { method: 'POST', headers: h, body: JSON.stringify({ supplierId: mp.id, lines: [{ itemId: jar.id, qty: 100, unitPrice: 3.5, taxRate: 13 }] }) }).then((r) => r.json())
    const rc = await fetch(`/api/purchase-orders/${po.id}/receipts`, { method: 'POST', headers: h, body: JSON.stringify({ lines: [{ poLineId: po.lines[0].id, qty: 100, extBatchNo: 'E2E-JAR-1', warehouseId: wh.id }] }) }).then((r) => r.json())
    return rc.batchNos[0]
  })
  const openRelease = async () => {
    await page.goto('/quality')
    await page.locator('.el-table__row').filter({ hasText: batchNo }).getByRole('button', { name: '检验放行' }).click()
    const d = dialog(page, '物料检验放行')
    await expect(d.getByText(/印刷内容与已批准的设计稿 LA-.* 第 1 版一致/)).toBeVisible()
    await d.getByPlaceholder('内部检验或供应商 COA 编号').fill('COA-JAR')
    await d.getByPlaceholder('例如：外观、气味、含量检测符合内控标准').fill('印刷清晰')
    await d.locator('input[type=password]').fill(DEMO)
    await expect(d.getByRole('button', { name: '签批' })).toBeDisabled()
    await d.getByText(/印刷内容与已批准的设计稿/).click()
    return d
  }
  // 明瓶包装还没有签样：勾了印刷内容也放不了
  await login(page, 'qa1')
  let d = await openRelease()
  await expect(d.getByText('明瓶包装（示例） 还没有这一版设计稿的签样')).toBeVisible()
  await expect(d.getByRole('button', { name: '签批' })).toBeDisabled()
  await d.getByRole('button', { name: '取消' }).click()

  // 采购登记打样、上传样张
  await login(page, 'purchase1')
  await page.goto('/artworks')
  await page.locator('.el-table__row').filter({ hasText: 'PK-JAR-003' }).getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^设计稿 LA/ })
  await expect(dt.getByText('还没有打样')).toBeVisible()
  await dt.getByRole('button', { name: '登记打样' }).click()
  const pc = page.getByRole('dialog', { name: '登记打样' })
  await pc.locator('#pf-supplier').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'SUP-MP' }).click()
  await pc.locator('#pf-note').fill('E2E 首次打样')
  await pc.getByRole('button', { name: '保存打样' }).click()
  await toast(page, '请上传样张')
  const pf = page.getByRole('dialog', { name: /^包材打样 PF/ })
  await pf.locator('input[type=file]').setInputFiles(pdfFile('面霜瓶样张.pdf'))
  await toast(page, '已上传')
  // 采购不能签样
  await expect(pf.getByRole('button', { name: '签样' })).toHaveCount(0)

  // 质量逐项核对后签样
  await login(page, 'qa1')
  await page.goto('/artworks')
  await page.locator('.el-table__row').filter({ hasText: 'PK-JAR-003' }).getByRole('button', { name: '详情' }).click()
  await dt.getByRole('link', { name: /^PF/ }).click()
  await expect(pf.getByRole('button', { name: '签样' })).toBeDisabled()
  for (const label of ['文字和全成分表与设计稿一致', '颜色与设计稿或色卡一致', '条码、二维码能扫出且内容正确', '尺寸、刀模和出血位正确', '材质和印刷工艺符合要求', '批号和限期使用日期的喷印位置清楚']) {
    await pf.getByText(label).click()
  }
  await pf.locator('#pf-password').fill(DEMO)
  await pf.getByRole('button', { name: '签样' }).click()
  await toast(page, '已签样')
  await pf.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(dt.getByText('现行签样')).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  // 有签样了，可以放行；放行后设计稿详情里能看到这个批次
  d = await openRelease()
  await expect(d.getByText(/签样 PF-.*明瓶包装（示例） 第 1 次打样/)).toBeVisible()
  await d.getByRole('button', { name: '签批' }).click()
  await toast(page, '已放行')
  await page.goto('/artworks')
  await page.locator('.el-table__row').filter({ hasText: 'PK-JAR-003' }).getByRole('button', { name: '详情' }).click()
  await expect(dt.locator('.el-table__row').filter({ hasText: batchNo })).toContainText('E2E-JAR-1')
})

test('标签设计稿改版关联变更：选实施中的标签变更，两边都能看到', async ({ page }) => {
  await login(page, 'qa1')
  const changeNo = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const j = async (r) => { const x = await r.json(); if (!r.ok) throw new Error(JSON.stringify(x)); return x }
    const c = await j(await fetch('/api/changes', { method: 'POST', headers: h, body: JSON.stringify({ title: 'E2E 面霜瓶改警示语', changeType: 'LABEL', reason: '新规', description: '改警示用语' }) }))
    await j(await fetch(`/api/changes/${c.change.id}/assess`, { method: 'POST', headers: h, body: JSON.stringify({ risk: 'LOW', impact: '只改标签', needFiling: false, needStability: false, needLabel: false, needValidation: false }) }))
    return c.change.changeNo
  })
  await login(page, 'qso1')
  await page.evaluate(async (no) => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const c = (await (await fetch('/api/changes', { headers: h })).json()).find((x) => x.changeNo === no)
    const r = await fetch(`/api/changes/${c.id}/approve`, { method: 'POST', headers: h, body: JSON.stringify({ password: 'Demo@12345' }) })
    if (!r.ok) throw new Error(await r.text())
  }, changeNo)

  await login(page, 'qa1')
  await page.goto('/artworks')
  await page.getByRole('button', { name: '提交设计稿' }).click()
  const cr = dialog(page, '提交设计稿')
  await cr.locator('#aw-fg').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'FG-CRM-002' }).click()
  await cr.locator('#aw-pk').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'PK-JAR-003' }).click()
  await cr.locator('.el-form-item').filter({ hasText: '关联的变更' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: changeNo }).click()
  await cr.locator('#aw-note').fill('E2E 改警示用语')
  await cr.getByRole('button', { name: '保存设计稿' }).click()
  await toast(page, '请选择这个包材的标签有没有标注生产企业')
  await cr.getByText('标注了', { exact: true }).click()
  await cr.locator('.el-form-item').filter({ hasText: '标注的生产企业' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'OWN-01' }).click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'OEM-A3' }).click()
  await cr.locator('#aw-note').click()
  await cr.getByLabel('怎么看出是 自有工厂（示例） 生产的').fill('批号以 OW 开头')
  await cr.getByLabel('怎么看出是 禾川生物（示例） 生产的').fill('批号以 A3 开头')
  await cr.getByRole('button', { name: '保存设计稿' }).click()
  await toast(page, '请上传文件')
  const dt = page.getByRole('dialog', { name: /^设计稿 LA/ })
  await expect(dt.getByText('第 2 版').first()).toBeVisible()
  await expect(dt.getByRole('link', { name: changeNo })).toBeVisible()
  await dt.getByRole('button', { name: '关闭', exact: true }).click()

  await page.goto('/changes')
  await page.getByRole('link', { name: changeNo }).click()
  const cd = page.getByRole('dialog', { name: /^变更 CC/ })
  await expect(cd.getByText('关联的标签设计稿')).toBeVisible()
  await expect(cd.getByText('关联的设计稿批准或退回之前，这项变更不能关闭。')).toBeVisible()
})

test('主数据：原料的 CAS 号保存时校验校验位', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/master')
  await page.getByRole('button', { name: '新增物料' }).click()
  const d = dialog(page, '新增物料')
  await d.locator('#it-code').fill('RM-E2E-CAS')
  await d.locator('#it-name').fill('E2E 原料')
  await d.locator('#it-shelf').fill('24')
  // 校验位不对（正确的是 7732-18-5）
  await d.locator('#it-cas').fill('7732-18-4')
  await d.getByRole('button', { name: '保存', exact: true }).click()
  await toast(page, '校验位不对')
  await d.locator('#it-cas').fill('7732-18-5')
  await d.getByRole('button', { name: '保存', exact: true }).click()
  await toast(page, '已保存')
  await expect(page.locator('.el-table__row').filter({ hasText: 'RM-E2E-CAS' })).toContainText('CAS 7732-18-5')
})

test('供应商账号可以填邮箱接收提醒，提醒页列出会发给谁', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/users')
  await page.getByRole('button', { name: '新增账号' }).click()
  const d = dialog(page, '新增账号')
  await d.getByText('代工厂门户', { exact: true }).click()
  await expect(d.locator('#us-email')).toBeHidden()
  await d.getByText('供应商门户', { exact: true }).click()
  await expect(d.locator('#us-email')).toBeVisible()
  await expect(d.getByText('接收待确认采购单、交期和资质提醒')).toBeVisible()
  await d.getByRole('button', { name: '取消' }).click()
  await page.goto('/notifications')
  await expect(page.getByText('“立即发送一次”不会发给供应商')).toBeVisible()
})

test('供应商管理页能看到准时交货和综合评分', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/qms?tab=audits')
  await expect(page.getByRole('columnheader', { name: /准时/ })).toBeVisible()
  // 不能被右边固定的操作列挡住：曾经列太宽，分数根本看不到
  const row = page.locator('.el-table__row').filter({ hasText: 'SUP-HC' }).first()
  const score = row.locator('.el-tag').filter({ hasText: /^[ABCD]$/ })
  await expect(score).toBeVisible()
  // 单位多时这一行在屏幕下面，先上下滚到位；滚第一格，不会带着表格左右滚
  await row.locator('td').first().scrollIntoViewIfNeeded()
  const covered = await score.evaluate((el) => {
    const r = el.getBoundingClientRect()
    const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
    return !(el === hit || el.contains(hit))
  })
  expect(covered).toBe(false)
})

test('期初库存导入：预检报错，改对后签批写入，能查到批次和留样', async ({ page }) => {
  await login(page, 'qso1')
  await page.goto('/inventory-ops')
  await page.getByRole('button', { name: '期初库存导入' }).click()
  const d = dialog(page, '批量导入期初库存')
  const header = '物料编码,批号,状态,仓库编码,数量,生产日期,有效期,外部批号,来源单位编码,检验报告编号,留样数量,留样地点'
  const csv = (rows) => ({ name: 'opening.csv', mimeType: 'text/csv', buffer: Buffer.from('﻿' + [header, ...rows].join('\r\n') + '\r\n') })
  const input = d.locator('input[type=file]')
  await input.setInputFiles(csv(['NOPE,E2E-OB-X,已放行,WH-MAIN,1,2026-09-01,,,,COA,,', 'FG-SER-001,E2E-OB-Y,已放行,WH-MAIN,1,2026-09-01,,,,QC,,']))
  await expect(d.getByText('物料编码 NOPE 不存在')).toBeVisible()
  await expect(d.getByText('留样数量和留样地点')).toBeVisible()
  await expect(d.getByRole('button', { name: /确认导入/ })).toBeDisabled()

  await input.setInputFiles(csv(['RM-GLY-002,E2E-OB-RM,已放行,WH-MAIN,12.5,2026-09-01,,SUP-1,,COA-OLD,,', 'FG-SER-001,E2E-OB-FG,已放行,WH-MAIN,100,2026-09-01,,,,QC-OLD,6,留样室 Z-1']))
  await expect(d.getByText('预检通过：2 个批次')).toBeVisible()
  await d.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '请输入签批密码')
  await d.locator('#im-pwd').fill(DEMO)
  await d.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入 2 个批次')

  await page.goto('/trace')
  await page.locator('#trace-no').fill('E2E-OB-FG')
  await page.getByRole('button', { name: '追溯' }).click()
  await expect(page.getByText('期初导入').first()).toBeVisible()
  await page.goto('/qms?tab=retains')
  await expect(page.locator('.el-table__row').filter({ hasText: 'E2E-OB-FG' }).getByText('留样室 Z-1')).toBeVisible()

  // 其它角色看不到入口
  await login(page, 'qa1')
  await page.goto('/inventory-ops')
  await expect(page.getByRole('button', { name: '期初库存导入' })).toHaveCount(0)
})

test('设备校准：不合格自动停用并生成偏差，批记录不能选用', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/qms?tab=equipment')
  // 同页的偏差表里也会写设备编号，只在设备台账里找
  const row = page.getByRole('tabpanel', { name: /^设备/ }).locator('.el-table__row').filter({ hasText: 'EQ-SC-01' })
  await expect(row.getByText('天后到期')).toBeVisible()
  await row.getByRole('button', { name: '登记校准' }).click()
  const d = dialog(page, '登记校准')
  await page.locator('#cal-cert').fill('CAL-E2E-1')
  await d.getByRole('button', { name: '登记校准结果' }).click()
  await toast(page, '校准结果已登记')
  await expect(row.getByText('天后到期')).toHaveCount(0)

  await row.getByRole('button', { name: '登记校准' }).click()
  await d.locator('.el-form-item').filter({ hasText: '结论' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '不合格' }).click()
  await page.locator('#cal-note').fill('偏差超出允差')
  await d.getByRole('button', { name: '登记校准结果' }).click()
  await toast(page, '已登记并生成偏差，设备现在停用中')
  await expect(row.getByText('停用')).toBeVisible()
  // 不合格的那次能看到这段时间用过它的工单
  await row.locator('.el-table__expand-icon').click()
  await page.getByRole('button', { name: '看用过它的工单' }).click()
  const affected = page.getByRole('dialog', { name: /^用过.*的工单$/ })
  await expect(affected).toContainText('共 0 张')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  expect(await affected.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))).toEqual([])

  await page.goto('/qms')
  const deviations = page.getByRole('tabpanel', { name: /^偏差（/ })
  const deviation = deviations.getByRole('row').filter({ hasText: 'EQ-SC-01' })
  await expect(deviation.getByText('重大偏差', { exact: true })).toBeVisible()
})

test('上线准备：批量导入首版配方，上线检查列出还缺什么', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  // 示例数据开着：必须提示；新成品还没配方：列出来
  await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    await fetch('/api/items', { method: 'POST', headers: h, body: JSON.stringify({ code: 'FG-E2E-NEW', name: 'E2E 新成品', itemType: 'FG', unit: '瓶', banned: false, shelfMonths: 36, netG: 30, active: true }) })
  })
  await page.goto('/golive')
  await expect(page.getByText('必须处理，系统还不能投入使用')).toBeVisible()
  await expect(page.locator('.row').filter({ hasText: '示例数据' }).getByText('必须处理')).toBeVisible()
  const formula = page.locator('.row').filter({ hasText: '成品配方' })
  await expect(formula.getByText('FG-E2E-NEW')).toBeVisible()

  await page.goto('/master')
  await page.getByRole('tab', { name: 'BOM' }).click()
  await page.getByRole('button', { name: '批量导入首版配方' }).click()
  const d = dialog(page, '批量导入首版配方')
  const csv = (rows) => ({ name: 'bom.csv', mimeType: 'text/csv', buffer: Buffer.from('\ufeff' + ['成品编码,物料编码,单耗,供料方式', ...rows].join('\r\n') + '\r\n') })
  await d.locator('input[type=file]').setInputFiles(csv(['FG-E2E-NEW,NOPE,0.001,品牌供料']))
  await expect(d.getByText('物料编码 NOPE 不存在')).toBeVisible()
  await d.locator('input[type=file]').setInputFiles(csv(['FG-E2E-NEW,RM-GLY-002,0.001,品牌供料', 'FG-E2E-NEW,PK-BTL-001,1,品牌供料']))
  await expect(d.getByText('预检通过：1 个成品的配方')).toBeVisible()
  await d.getByRole('button', { name: /确认导入/ }).click()
  await toast(page, '已导入 1 个成品的配方')

  await expect(page.locator('.boms .el-card').filter({ hasText: 'FG-E2E-NEW' })).toContainText('首版待签批')

  // 导入的首版还没生效，质量安全负责人看过再批量签批
  await page.goto('/golive')
  await expect(formula).toContainText('首版配方还没有签批')
  await login(page, 'qso1')
  await page.goto('/formulas')
  await page.getByRole('button', { name: /^批量签批首版配方/ }).click()
  const first = dialog(page, '批量签批首版配方')
  const line = first.locator('.el-table__row').filter({ hasText: 'FG-E2E-NEW' })
  await expect(line).toContainText('0.001 kg')
  await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
  expect(await first.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`))).toEqual([])
  await line.locator('.el-checkbox').click()
  await first.locator('#ff-pwd').fill(DEMO)
  await first.getByRole('button', { name: '签批 1 个首版配方' }).click()
  await toast(page, '1 个首版配方已生效')

  await page.goto('/golive')
  await expect(page.locator('.row').filter({ hasText: '成品配方' }).getByText('都已录入并签批')).toBeVisible()
  // 管控参数只读显示生效值和环境变量，没有修改入口
  const controls = page.locator('.controls')
  const sup = controls.locator('tr').filter({ hasText: '受托生产监督周期' })
  await expect(sup.getByText('90 天').first()).toBeVisible()
  await expect(sup.getByText('SCM_OEM_SUPERVISION_INTERVAL_DAYS')).toBeVisible()
  await expect(controls.getByRole('button')).toHaveCount(0)
})

test('导入选错文件时说清楚：错表头、Excel 工作簿；分号分隔和 UTF-16 能读', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/master')
  await page.getByRole('tab', { name: 'BOM' }).click()
  await page.getByRole('button', { name: '批量导入首版配方' }).click()
  const d = dialog(page, '批量导入首版配方')
  const input = d.locator('input[type=file]')
  await input.setInputFiles({ name: 'wrong.csv', mimeType: 'text/csv', buffer: Buffer.from('甲,乙\r\n1,2\r\n') })
  await expect(d.getByText(/表头缺少/)).toBeVisible()
  await input.setInputFiles({ name: 'book.xlsx', mimeType: 'application/octet-stream', buffer: Buffer.from('PK\x03\x04这是工作簿') })
  await expect(d.getByText(/Excel 工作簿/)).toBeVisible()
  const row = 'FG-SER-001;RM-GLY-002;0.001;品牌供料'
  await input.setInputFiles({ name: 'semi.csv', mimeType: 'text/csv', buffer: Buffer.from(`成品编码;物料编码;单耗;供料方式\r\n${row}\r\n`) })
  await expect(d.getByText(/共 1 行/)).toBeVisible()
  const u16 = Buffer.from(`\uFEFF成品编码\t物料编码\t单耗\t供料方式\r\n${row.replaceAll(';', '\t')}\r\n`, 'utf16le')
  await input.setInputFiles({ name: 'unicode.txt', mimeType: 'text/plain', buffer: u16 })
  await expect(d.getByText(/共 1 行/)).toBeVisible()
})

test('无障碍：所有页面 axe 无违规，侧栏可以用键盘走', async ({ page }) => {
  test.setTimeout(240000)
  const audit = async (path) => {
    await page.goto(path)
    await page.waitForLoadState('networkidle').catch(() => {})
    await page.waitForTimeout(150)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    const bad = await page.evaluate(async () => {
      const r = await window.axe.run(document, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
    })
    expect(bad, path).toEqual([])
  }
  await page.goto('/login')
  await page.evaluate(() => localStorage.clear())
  await audit('/login')
  await login(page, 'admin', 'Admin@123456')
  const pages = ['/', '/analytics', '/planning', '/purchase', '/purchase?tab=terms', '/compliance', '/compliance?tab=evidence', '/compliance?tab=regulatory', '/compliance?tab=materials', '/stability', '/specs', '/specs?tab=oem', '/specs?tab=factory', '/npd', '/docs', '/self-checks', '/qms?tab=records', '/qso', '/qso?tab=reports', '/qso?tab=evaluation', '/org', '/staff', '/staff?tab=plans', '/staff?tab=sessions', '/oem-contracts', '/oem-contracts?tab=orders', '/supplier-files', '/supplier-files?tab=licenses', '/supplier-files?tab=changes', '/oem-supervision', '/oem-supervision?tab=factories', '/oem-supervision?tab=orders', '/storage-env', '/storage-env?tab=records', '/storage-env?tab=excursions', '/storage-env?tab=transport', '/changes', '/artworks', '/supplier-returns', '/supplier-returns?tab=replacements', '/sourcing', '/settlement', '/settlement?tab=prepayments', '/settlement?tab=fees', '/production', '/production?tab=readiness', '/quality', '/stock', '/inventory-ops', '/scan', '/sales', '/sales?tab=records', '/sales?tab=unpriced', '/returns',
    '/dealer-orders', '/integration', '/trace', '/quality-events', '/quality-events?tab=staff', '/quality-events?tab=causeChecks', '/quality-events?tab=drills', '/qms', '/qms?tab=approved', '/qms?tab=keyMaterials', '/qms?tab=rawSamples', '/qms?tab=retainSites', '/purchase-rules', '/serials', '/audit', '/master', '/formulas', '/formulas?tab=standards', '/formulas?tab=products', '/golive', '/users', '/notifications']
  for (const p of pages) await audit(p)
  // 深色单独算一遍对比度，抽业务最常用的几页
  await page.emulateMedia({ colorScheme: 'dark' })
  for (const p of ['/', '/purchase', '/stock', '/quality-events', '/qms']) await audit(p)
  await page.emulateMedia({ colorScheme: 'light' })

  await page.goto('/')
  await page.waitForLoadState('networkidle').catch(() => {})
  await page.keyboard.press('Tab')
  await expect(page.locator(':focus')).toHaveText('总览')
  await page.keyboard.press('Tab')
  await page.keyboard.press('Enter')
  await expect(page).toHaveURL(/\/analytics/)
  await expect(page.locator('nav [aria-current=page]')).toHaveText('经营看板')
})

test('手机宽度：侧栏是抽屉，弹窗不超出屏幕，确认按钮够得到，门户能填数量', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 })
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/purchase')
  // 侧栏默认藏起来，内容占满宽度；展开后选菜单会自动收起
  await expect(page.locator('nav.menu')).toBeHidden()
  expect(await page.locator('main').evaluate((e) => e.getBoundingClientRect().width)).toBeGreaterThan(340)
  await page.getByRole('button', { name: '展开菜单' }).click()
  await page.locator('nav.menu').getByRole('link', { name: '库存作业' }).click()
  await expect(page).toHaveURL(/\/inventory-ops/)
  await expect(page.locator('nav.menu')).toBeHidden()

  for (const [path, open] of [['/purchase', '新建采购单'], ['/inventory-ops', '仓间调拨'], ['/master', '批量导入']]) {
    await page.goto(path)
    await page.getByRole('button', { name: open }).click()
    const box = await page.locator('.el-dialog:visible').boundingBox()
    expect(box.x, path).toBeGreaterThanOrEqual(0)
    expect(box.x + box.width, path).toBeLessThanOrEqual(375)
    await page.keyboard.press('Escape')
  }
  // 放行确认这类长句不能被截断
  const mo = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const get = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const oem = (await get('/partners')).find((p) => p.kind === 'OEM')
    const fg = (await get('/items')).find((i) => i.code === 'FG-SER-001')
    const m = await fetch('/api/mfg-orders', { method: 'POST', headers: h, body: JSON.stringify({ factoryId: oem.id, fgItemId: fg.id, plannedQty: 1 }) }).then((r) => r.json())
    await fetch(`/api/mfg-orders/${m.id}/issue`, { method: 'POST', headers: h })
    return m.moNo
  })
  await page.goto('/production')
  await page.locator('tr').filter({ hasText: mo }).getByRole('button', { name: '完工入库' }).first().click()
  const dlg = page.locator('.el-dialog:visible')
  await expect(dlg.getByText('受托厂已完成出厂放行')).toBeVisible()
  const clipped = await dlg.evaluate((e) => e.scrollWidth - e.clientWidth)
  expect(clipped).toBeLessThanOrEqual(1)

  await login(page, 'dealer1')
  const qty = page.getByRole('spinbutton', { name: '订购数量' }).first()
  await expect(qty).toBeVisible()
  expect((await qty.boundingBox()).x + (await qty.boundingBox()).width).toBeLessThanOrEqual(375)
  await page.setViewportSize({ width: 1280, height: 720 })
})

test('无障碍：供应商门户和它的弹窗 axe 无违规', async ({ page }) => {
  await login(page, 'sup1')
  const check = async (scope) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    const violations = await page.evaluate(async (sel) => {
      const r = await window.axe.run(sel ? document.querySelector(sel) : document, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)
    }, scope)
    expect(violations).toEqual([])
  }
  await expect(page.getByRole('heading', { name: '采购订单协同' })).toBeVisible()
  await expect(page.locator('.order').first()).toBeVisible()
  await check()
  await page.getByRole('tab', { name: '本单位资料' }).click()
  await expect(page.getByText('资质编号')).toBeVisible()
  await check()
  await page.getByRole('tab', { name: /进行中/ }).click()
  await page.locator('.order').filter({ hasText: '已通知' }).first().getByRole('button', { name: '修改交期' }).click()
  await expect(page.locator('.el-dialog:visible')).toBeVisible()
  await page.waitForTimeout(400)
  await check('.el-dialog__wrapper, .el-overlay-dialog')
})

test('无障碍：常用弹窗 axe 无违规', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const audit = async (path, open) => {
    await page.goto(path)
    await page.getByRole('button', { name: open }).click()
    await expect(page.locator('.el-dialog:visible')).toBeVisible()
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    const bad = await page.locator('.el-dialog:visible').evaluate(async (e) => {
      const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map((v) => `${v.id} ×${v.nodes.length}：${v.nodes[0].target[0]}`)
    })
    expect(bad, open).toEqual([])
  }
  await audit('/purchase', '新建采购单')
  await audit('/sales', '新建出库单')
  await audit('/returns', '登记退货')
  await audit('/inventory-ops', '仓间调拨')
  await audit('/production', '新建生产 / 委托单')
  await audit('/oem-contracts', '登记合同')
  await audit('/oem-supervision', '登记监督')
  await audit('/storage-env', '新增区域')
  await audit('/storage-env?tab=transport', '登记运输记录')
  await audit('/qms', '登记偏差')
  await audit('/artworks', '提交设计稿')
})

test('登录过期不丢表单：就地重新输入密码，填的内容还在，再提交成功', async ({ page }) => {
  await login(page, 'qa1')
  await page.goto('/qms')
  await page.getByRole('button', { name: '登记偏差' }).click()
  const d = dialog(page, '登记偏差')
  await page.locator('#dv-title').fill('E2E 过期前填写的偏差')
  await page.locator('#dv-desc').fill('写了很长一段调查内容，不能因为令牌过期就丢掉')
  // 模拟令牌到期
  await page.evaluate(() => localStorage.setItem('scm_token', 'expired-token'))
  await d.getByRole('button', { name: '登记偏差' }).click()
  const re = dialog(page, '登录已过期')
  await expect(re).toBeVisible()
  await expect(page).toHaveURL(/\/qms/)
  // 密码错不关闭，表单也还在
  await re.getByLabel('密码').fill('错误密码')
  await re.getByRole('button', { name: '重新登录' }).click()
  await toast(page, '账号或密码不正确')
  await expect(re).toBeVisible()
  await re.getByLabel('密码').fill(DEMO)
  await re.getByRole('button', { name: '重新登录' }).click()
  await expect(re).toBeHidden()
  await expect(page.locator('#dv-desc')).toHaveValue('写了很长一段调查内容，不能因为令牌过期就丢掉')
  await d.getByRole('button', { name: '登记偏差' }).click()
  await toast(page, '偏差已登记')
  await expect(page.getByText('E2E 过期前填写的偏差').first()).toBeVisible()
})

test('名称里的脚本标签只当文字显示', async ({ page }) => {
  await login(page, 'admin', 'Admin@123456')
  const name = '<img src=x onerror="window.__xss=1">'
  await page.evaluate(async (n) => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    await fetch('/api/items', { method: 'POST', headers: h, body: JSON.stringify({ code: 'FG-E2E-XSS', name: n, itemType: 'FG', unit: '瓶', banned: false, shelfMonths: 36, active: true }) })
  }, name)
  await page.goto('/master')
  await page.getByPlaceholder('搜索编码、名称、INCI、CAS、备案编号').fill('FG-E2E-XSS')
  await expect(page.getByText(name).first()).toBeVisible()
  expect(await page.evaluate(() => window.__xss)).toBeUndefined()
  expect(await page.locator('main img[src="x"]').count()).toBe(0)
})

test('追溯：按供应商批号也能查到，打印时只留报告内容', async ({ page }) => {
  await login(page, 'qa1')
  const b = (await api(page, '/batches')).find((x) => x.itemType === 'RM' && x.extBatchNo)
  await page.goto('/trace')
  await page.locator('#trace-no').fill(b.extBatchNo)
  await page.getByRole('button', { name: '追溯', exact: true }).click()
  await expect(page.getByText('不是系统批号')).toBeVisible()
  await expect(page.getByText('供应商批号')).toBeVisible()
  await page.getByRole('button', { name: b.batchNo, exact: true }).click()
  await expect(page.getByRole('button', { name: '打印追溯报告' })).toBeVisible()
  await expect(page).toHaveURL(new RegExp(`no=${b.batchNo}`))

  await page.locator('#trace-no').fill('完全不存在-999')
  await page.getByRole('button', { name: '追溯', exact: true }).click()
  await toast(page, '也没有匹配的供应商或受托厂批号')

  await page.goto(`/trace?no=${encodeURIComponent(b.batchNo)}`)
  await expect(page.getByRole('button', { name: '打印追溯报告' })).toBeVisible()
  await page.emulateMedia({ media: 'print' })
  await expect(page.locator('nav.menu')).toBeHidden()
  await expect(page.locator('#trace-no')).toBeHidden()
  await expect(page.getByRole('button', { name: '打印追溯报告' })).toBeHidden()
  await expect(page.getByText('批次追溯报告')).toBeVisible()
  await page.emulateMedia({ media: 'screen' })
})

test('委托生产单的附件区提示受托厂能看到，自产单和批次不提示', async ({ page }) => {
  await login(page, 'prod1')
  const hint = '受托厂能在门户里看到这里的所有附件'
  const orders = await api(page, '/mfg-orders')
  const open = async (moNo) => {
    await page.goto('/production')
    await page.getByPlaceholder(/搜索单号/).fill(moNo)
    await page.locator('.el-table__row').filter({ hasText: moNo }).first().getByRole('button', { name: '明细' }).click()
    await expect(page.locator('.el-drawer .att')).toBeVisible()
  }
  await open(orders.find((m) => m.moType === 'OEM').moNo)
  await expect(page.locator('.el-drawer').getByText(hint)).toBeVisible()
  const own = orders.find((m) => m.moType === 'OWN')
  if (own) {
    await open(own.moNo)
    await expect(page.locator('.el-drawer').getByText(hint)).toHaveCount(0)
  }
  await page.goto(`/trace?no=${encodeURIComponent((await api(page, '/stock'))[0].batchNo)}`)
  await expect(page.locator('.att').first()).toBeVisible()
  await expect(page.getByText(hint)).toHaveCount(0)
})

test('偏差闭环看板可筛出超期阻断项并定位旧台账记录', async ({ page }) => {
  await login(page, 'qa1')
  const [deviation] = await api(page, '/qms/deviations')
  const overdue = {
    itemId: deviation.id, itemType: 'DEVIATION', itemTypeLabel: '偏差调查',
    refNo: deviation.deviationNo, title: deviation.title, daysLeft: -2,
    riskLevel: 'OVERDUE', riskLabel: '重大偏差超期', blockingRelease: true, dueSoon: false
  }
  const upcoming = {
    ...overdue, itemId: -1, refNo: 'DEV-CLOSURE-SOON', daysLeft: 2,
    riskLevel: 'BLOCKING', riskLabel: '阻断放行·临期', dueSoon: true
  }
  await page.route('**/api/qms/deviations', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/qms/closure-board', (route) => route.fulfill({
    json: { totalCount: 2, overdueCount: 1, blockingCount: 2, dueSoonCount: 1, verifyPendingCount: 0, rows: [overdue, upcoming] }
  }))

  await page.goto('/qms')
  await page.getByRole('tab', { name: /^闭环升级监控/ }).click()
  const overdueRow = page.getByRole('row').filter({ hasText: overdue.refNo })
  const upcomingRow = page.getByRole('row').filter({ hasText: upcoming.refNo })
  await page.getByText('阻断放行 (2)', { exact: true }).click()
  await expect(overdueRow).toBeVisible()
  await expect(upcomingRow).toBeVisible()
  await page.getByText('3天内到期 (1)', { exact: true }).click()
  await expect(upcomingRow).toBeVisible()
  await expect(overdueRow).toHaveCount(0)

  await page.getByText('阻断放行 (2)', { exact: true }).click()
  await overdueRow.getByRole('button', { name: '去处理' }).click()
  await expect(page.getByRole('tab', { name: /^偏差（/, selected: true })).toBeVisible()
  await expect(overdueRow).toContainText(deviation.title)
})

test('门户账号进不了内部页面', async ({ page }) => {
  await login(page, 'dealer1')
  await expect(page).toHaveURL(/\/portal\/dealer/)
  await page.goto('/stock')
  await expect(page).toHaveURL(/\/portal\/dealer/)
  await expect(page.getByText('库存作业')).toHaveCount(0)
})

test('连续 5 次输错密码锁定账号', async ({ page }) => {
  for (let i = 1; i <= 5; i++) {
    await login(page, 'viewer1', `wrong-${i}`, { expectOk: false })
    if (i < 5) await toast(page, '账号或密码不正确')
  }
  await toast(page, '已锁定')
})

test('批次信息更正：QA 申请，QSO 签批，追溯保留新旧值和双方账号', async ({ page }) => {
  const axe = async (loc) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    const violations = await loc.evaluate(async (e) => {
      const r = await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })
      return r.violations.map(v => [v.id, v.nodes.map(n => n.target)])
    })
    expect(violations).toEqual([])
  }
  await login(page, 'qa1')
  const batch = (await api(page, '/batches')).find(b => b.itemType === 'RM' && b.extBatchNo)
  const url = '/trace?no=' + encodeURIComponent(batch.batchNo)
  await page.goto(url)
  await page.getByRole('button', { name: '申请更正批次信息' }).click()
  const request = dialog(page, '申请更正批次信息')
  await expect(request.getByText('影响范围', { exact: true })).toBeVisible()
  await expect(request).toContainText(batch.extBatchNo)
  await request.getByLabel('新外部批号').fill('E2E-FIX-62')
  await request.getByLabel('更正原因').fill('核对供应商标签照片')
  await axe(request)
  await request.getByRole('button', { name: '提交更正申请' }).click()
  await expect(page.locator('article').filter({ hasText: 'E2E-FIX-62' })).toContainText('待审批')

  await login(page, 'qso1')
  await page.goto('/quality?tab=corrections')
  await expect(page.getByRole('tab', { name: '批次更正', selected: true })).toBeVisible()
  const row = page.locator('article').filter({ hasText: 'E2E-FIX-62' })
  await row.getByRole('button', { name: '审批更正' }).click()
  const approval = dialog(page, '批次更正详情')
  await expect(approval.getByText('影响范围', { exact: true })).toBeVisible()
  await expect(approval).toContainText('核对供应商标签照片')
  await axe(approval)
  await approval.getByLabel('签批密码').fill(DEMO)
  await approval.getByRole('button', { name: '签批更正' }).click()
  await expect(row).toContainText('已更正')
  await page.goto(url)
  await expect(row).toContainText(batch.extBatchNo + ' → E2E-FIX-62')
  await expect(row).toContainText('qa1')
  await expect(row).toContainText('qso1')
  await expect(row).toContainText('核对供应商标签照片')
})

test('质量安全负责人从直达链接打开记录管理两本台账', async ({ page }) => {
  await login(page, 'qso1')
  await page.goto('/qms?tab=records')
  await expect(page.getByRole('tab', { name: '记录管理' })).toHaveAttribute('aria-selected', 'true')
  await expect(page.getByRole('button', { name: '登记账号权限复核' })).toBeVisible()
  await expect(page.getByRole('button', { name: '登记备份恢复演练' })).toBeVisible()
})

test('受托厂条件变化、在库检查、部门评估、验收结果：页签能打开，停止委托和恢复', async ({ page }) => {
  test.setTimeout(120_000)
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const main = page.locator('main')
  const rows = page.locator('main .el-table__row:visible')

  await login(page, 'qa1')
  // 在库检查：登记一次，全部正常
  await page.goto('/storage-env?tab=stockChecks')
  await rows.filter({ has: page.getByRole('button', { name: '登记检查' }) }).first().getByRole('button', { name: '登记检查' }).click()
  const ck = page.getByRole('dialog', { name: /^登记在库检查/ })
  await expect(ck.locator('.el-table__row').first()).toBeVisible()
  expect(await axe(ck)).toEqual([])
  await ck.getByRole('button', { name: '取消' }).click()
  expect(await axe(main)).toEqual([])
  // 验收结果
  await page.goto('/specs?tab=oemResults')
  await expect(page.getByRole('tab', { name: /验收结果/ })).toHaveAttribute('aria-selected', 'true')
  await expect(rows.first()).toBeVisible()
  expect(await axe(main)).toEqual([])

  // 登记一次变化，QSO 停止委托，再恢复（不影响后面的用例）
  await page.goto('/oem-supervision?tab=changes')
  await page.getByRole('button', { name: '登记变化' }).click()
  const cr = dialog(page, '登记受托厂条件变化')
  await cr.locator('.el-form-item').filter({ hasText: '受托生产企业' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '禾川' }).click()
  await cr.getByText('产能和人手', { exact: true }).click()
  await cr.locator('.el-form-item').filter({ hasText: '怎么知道的' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '监督检查发现' }).click()
  await cr.locator('#oc-desc').fill('E2E 灌装人员减少一半')
  expect(await axe(cr)).toEqual([])
  await cr.getByRole('button', { name: '登记变化' }).click()
  await toast(page, '等质量安全负责人评估')

  await login(page, 'qso1')
  await page.goto('/oem-supervision?tab=changes')
  const row = rows.filter({ hasText: '产能和人手' }).first()
  await row.getByRole('button', { name: '评估' }).click()
  const as = page.getByRole('dialog', { name: /^评估 BH/ })
  await as.getByText('停止委托', { exact: true }).click()
  await as.locator('#oc-opinion').fill('E2E 人手不够，不能保证灌装质量')
  await as.locator('#oc-orders').fill('E2E 已发料的做完')
  await as.locator('#oc-replace').fill('E2E 先不更换')
  await as.locator('#oc-pwd').fill(DEMO)
  expect(await axe(as)).toEqual([])
  await as.getByRole('button', { name: '签批停止委托' }).click()
  await toast(page, '已评估：停止委托')
  await expect(row).toContainText('停止委托')
  await row.getByRole('button', { name: '详情' }).click()
  const dt = page.getByRole('dialog', { name: /^受托厂条件变化 BH/ })
  await dt.locator('#oc-resume').fill('E2E 已补齐人员并现场复核')
  await dt.locator('#oc-resume-pwd').fill(DEMO)
  expect(await axe(dt)).toEqual([])
  await dt.getByRole('button', { name: '签批恢复委托' }).click()
  await toast(page, '已恢复委托')
  await dt.getByRole('button', { name: '关闭', exact: true }).last().click()
  expect(await axe(main)).toEqual([])

  // 部门责任制评估
  await page.goto('/qso?tab=deptAssessments')
  await expect(page.getByRole('tab', { name: '部门责任制评估' })).toHaveAttribute('aria-selected', 'true')
  expect(await axe(main)).toEqual([])

  // 受托厂门户的验收结果
  await login(page, 'oem1')
  await page.getByRole('tab', { name: /物料验收结果/ }).click()
  expect(await axe(main)).toEqual([])
})

test('产品执行的标准：登记、签批、登记到现行备案、打印；其他规格关联后按主规格折算配方', async ({ page }) => {
  test.setTimeout(180_000)
  const choose = async (scope, label, option) => {
    await scope.locator('.el-form-item').filter({ hasText: label }).locator('.el-select').first().click()
    await page.getByRole('option').filter({ hasText: option, visible: true }).first().click()
  }
  const axe = async (where) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    const bad = await page.evaluate(async () => (await window.axe.run(document, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
    expect(bad, where).toEqual([])
  }
  // 示例：精华液齐全，面霜没有
  await login(page, 'qa1')
  await page.goto('/formulas?tab=standards')
  const row = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002', visible: true })
  await expect(row).toContainText('没有登记')
  await row.getByRole('button', { name: '登记 FG-CRM-002 的标准' }).click()
  const c = dialog(page, '登记产品执行的标准')
  const purposes = c.getByRole('textbox', { name: /的使用目的$/ })
  await expect(purposes.first()).toBeVisible()
  await sleep(500) // 弹窗动画结束再查，动画中半透明会算错对比度
  await axe('登记标准')
  for (let i = 0; i < await purposes.count(); i++) await purposes.nth(i).fill('保湿剂')
  await c.locator('#sc-process').fill('乳化、降温、灌装')
  for (const [i, text] of ['白色', '膏体', '无异味'].entries()) await c.getByRole('textbox', { name: `感官指标第 ${i + 1} 项要求` }).fill(text)
  await c.getByRole('textbox', { name: '微生物和理化指标第 1 项名称' }).fill('E2E 耐热')
  await c.getByRole('textbox', { name: '微生物和理化指标第 1 项要求' }).fill('无分层')
  await c.locator('#sc-usage').fill('取适量涂抹')
  await c.locator('#sc-storage').fill('阴凉干燥')
  await c.locator('#sc-note').fill('首版')
  await c.getByRole('button', { name: '保存并送签批' }).click()
  await toast(page, '至少一项质量管理措施')
  await c.locator('.el-select').filter({ has: page.getByRole('combobox', { name: '微生物和理化指标第 1 项质量管理措施' }) }).click()
  await page.getByRole('option', { name: '全项检验', exact: true }).click()
  await page.keyboard.press('Escape')
  await c.getByRole('button', { name: '保存并送签批' }).click()
  await toast(page, '已保存，等待质量安全负责人签批')
  await expect(row).toContainText('待签批第 1 版')

  await login(page, 'qso1')
  await page.goto('/formulas?tab=standards')
  await row.getByRole('button', { name: '查看 FG-CRM-002 的标准' }).click()
  const d = dialog(page, '产品执行的标准：')
  await expect(d).toContainText('E2E 耐热')
  await sleep(500)
  await axe('标准详情')
  await d.locator('#st-pwd').fill(DEMO)
  await d.getByRole('button', { name: '签批这一版' }).click()
  await toast(page, '已签批')
  await expect(row).toContainText('现行注册备案还没有登记填报的是哪一版')

  await page.goto('/formulas?tab=filings')
  const filing = page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002', visible: true }).filter({ hasText: '现行' }).first()
  await filing.getByRole('button', { name: /^(详情|补登)/ }).last().click()
  const fd = dialog(page, '备案资料：')
  await fd.getByRole('button', { name: '登记执行的标准' }).click()
  await choose(fd, '已签批的版本', '第 1 版')
  await fd.getByPlaceholder('例如：和备案平台上的资料核对一致').fill('按备案资料核对')
  await fd.locator('#fk-pwd-standard').fill(DEMO)
  await fd.getByRole('button', { name: '签批登记执行的标准' }).click()
  await toast(page, '执行的标准已登记')
  await expect(fd).toContainText('第 1 版，标准编号')

  const list = await api(page, '/plm/standards')
  const cream = list.find((x) => x.fgCode === 'FG-CRM-002')
  expect(cream.filedVersion).toBe(1)
  await page.goto(`/standard-print?id=${cream.filedStandardId}`)
  await expect(page.locator('article')).toContainText('四、微生物和理化指标及质量控制措施')
  await expect(page.locator('article')).toContainText(cream.filingNo)

  // 其他规格：净含量是面霜的两倍
  await login(page, 'admin', 'Admin@123456')
  const main = (await api(page, '/items')).find((x) => x.code === 'FG-CRM-002')
  const status = await page.evaluate(async (m) => (await fetch('/api/items', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` },
    body: JSON.stringify({ code: 'FG-CRM-BIG', name: '面霜大规格', itemType: 'FG', unit: m.unit, active: true, banned: false, shelfMonths: m.shelfMonths, netG: Number(m.netG) * 2, eyeCare: m.eyeCare, childCare: m.childCare }) })).status, main)
  expect(status).toBe(200)
  await login(page, 'qso1')
  await page.goto('/formulas?tab=products')
  await page.getByRole('button', { name: '给 FG-CRM-002 关联规格' }).click()
  const l = dialog(page, '关联规格：')
  await choose(l, '其他规格', 'FG-CRM-BIG')
  await l.locator('#ps-reason').fill('同一备案凭证')
  await l.locator('#ps-pwd').fill(DEMO)
  await sleep(300)
  await axe('关联规格')
  await l.getByRole('button', { name: '签批关联' }).click()
  await toast(page, '规格已关联')
  await expect(page.locator('.el-table__row').filter({ hasText: 'FG-CRM-002', visible: true })).toContainText('面霜大规格')

  await login(page, 'admin', 'Admin@123456')
  await page.goto('/master')
  await page.getByRole('tab', { name: 'BOM' }).click()
  await page.locator('.el-card').filter({ hasText: 'FG-CRM-BIG' }).last().getByRole('button', { name: '录入首版配方' }).click()
  const b = dialog(page, '录入首版配方：面霜大规格')
  await expect(b).toContainText('原料已按净含量从主规格折算好')
  await expect(b.locator('#bom-qty-0')).not.toHaveValue('')
  await b.getByRole('button', { name: '保存首版配方' }).click()
  await toast(page, '首版配方已保存')

  // 销售看得到状态，看不到内容（只读账号 viewer1 被前面的锁定用例锁住了）
  await login(page, 'sales1')
  await page.goto('/formulas?tab=standards')
  await expect(row).toContainText('现行第 1 版')
  await expect(page.getByRole('button', { name: '查看 FG-CRM-002 的标准' })).toHaveCount(0)
})

test('委托生产的例外：代采两个批号、寄存仓损耗、申报不一致、整批报废、加工费改价、冻结成品判不合格', async ({ page }) => {
  test.setTimeout(150_000)
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  await login(page, 'prod1')
  const [first, second] = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const get = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const post = async (u, b) => {
      const r = await fetch(`/api${u}`, { method: 'POST', headers: h, body: JSON.stringify(b || {}) })
      const body = await r.json()
      if (!r.ok) throw new Error(body.message)
      return body
    }
    const factoryId = (await get('/partners')).find((p) => p.code === 'OEM-A3').id
    const fgItemId = (await get('/items')).find((i) => i.code === 'FG-SER-001').id
    const out = []
    for (let i = 0; i < 2; i++) {
      const m = await post('/mfg-orders', { factoryId, fgItemId, plannedQty: 10 })
      await post(`/mfg-orders/${m.id}/issue`)
      out.push(m.moNo)
    }
    return out
  })

  // 受托厂：一种代采原料用了两个批号，分两行登记
  await login(page, 'oem1')
  const card = page.locator('section.order').filter({ hasText: first })
  await card.getByRole('button', { name: '申报完工与出厂放行' }).click()
  const rp = dialog(page, '完工与出厂放行申报')
  await rp.locator('.el-form-item').filter({ hasText: '本厂成品批号' }).locator('input').fill('HC-TWO-01')
  await rp.locator('.el-form-item').filter({ hasText: '出厂检验报告编号' }).locator('input').fill('QC-TWO-01')
  await rp.locator('.el-form-item').filter({ hasText: '质量放行人' }).locator('input').fill('禾川 QA')
  await rp.locator('#rp-retain').fill('1')
  for (const input of await rp.getByPlaceholder('原料批号').all()) await input.fill('EXT-A')
  const qty = rp.getByLabel(/第 1 个批号的用量$/).first()
  const half = Number(await qty.inputValue()) / 2
  await qty.fill(String(half))
  await qty.press('Tab')
  await rp.getByRole('button', { name: '加一个批号' }).first().click()
  await expect(rp.getByLabel(/第 2 个批号的用量$/)).not.toHaveValue('')
  await rp.getByRole('textbox', { name: /第 2 个批号$/ }).fill('EXT-A')
  await rp.getByText('本厂质量安全负责人已审核批准生产和质量记录').click()
  await rp.getByText('本厂已完成出厂检验并合格').click()
  await rp.getByRole('button', { name: '提交申报' }).click()
  await toast(page, '批号相同')
  await rp.getByRole('textbox', { name: /第 2 个批号$/ }).fill('EXT-B')
  await sleep(300)
  expect(await axe(rp)).toEqual([])
  await rp.getByRole('button', { name: '提交申报' }).click()
  await toast(page, '申报已提交')

  // 质量部门：寄存仓里打翻 1 个，记到这张单上
  await login(page, 'qa1')
  await page.goto('/production')
  const line = (no) => page.locator('.el-table__row').filter({ hasText: no }).first()
  const drawer = page.locator('.el-drawer:visible')
  await line(first).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('EXT-B')
  await drawer.getByRole('button', { name: '登记寄存仓损耗' }).click()
  const ls = dialog(page, `登记寄存仓损耗：${first}`)
  await ls.locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '瓶' }).first().click()
  await ls.locator('#ol-qty').fill('1')
  await ls.locator('#ol-reason').fill('受托厂卸货时打碎')
  await ls.locator('#ol-password').fill(DEMO)
  await sleep(300)
  expect(await axe(ls)).toEqual([])
  await ls.getByRole('button', { name: '签批损耗' }).click()
  await toast(page, '损耗已登记')
  await expect(drawer.getByText('寄存仓损耗', { exact: true })).toBeVisible()
  await page.locator('.el-drawer__close-btn').click()

  // 第二张单整批没有做成
  await line(second).getByRole('button', { name: '明细' }).click()
  await drawer.getByRole('button', { name: '整批报废' }).click()
  const sc = dialog(page, `整批报废：${second}`)
  await expect(sc).toContainText('将核销的物料')
  await sc.locator('#os-reason').fill('乳化失败，整锅报废')
  await sc.locator('#os-password').fill(DEMO)
  await sleep(300)
  expect(await axe(sc)).toEqual([])
  await sc.getByRole('button', { name: '签批整批报废' }).click()
  await toast(page, '已整批报废')
  await expect(drawer.getByRole('button', { name: '整批报废' })).toHaveCount(0)
  await page.locator('.el-drawer__close-btn').click()
  await expect(line(second)).toContainText('乳化失败')

  // 完工：两个批号带出来，改了产量要写原因
  await login(page, 'prod1')
  await page.goto('/production')
  await line(first).getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, '完工入库')
  await expect(done.getByRole('textbox', { name: /第 2 个批号$/ })).toHaveValue('EXT-B')
  await expect(done).toContainText('净发料少于理论用量的 95%')
  await expect(done.locator('#cp-diff-note')).toHaveCount(0)
  await done.locator('#cp-qty').fill('9')
  await done.locator('#cp-qty').press('Tab')
  await expect(done).toContainText('和受托厂申报不一致的原因（实际产量）')
  await done.locator('#cp-received').fill('9')
  await done.locator('#cp-balance').fill('打碎 1 个瓶子')
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '写明原因')
  await done.locator('#cp-diff-note').fill('到货清点 9 瓶')
  await sleep(300)
  expect(await axe(done)).toEqual([])
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '已入库')
  await line(first).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('实际产量申报 10，登记 9')
  const batchNo = (await api(page, '/mfg-orders')).find((m) => m.moNo === first).outBatchNo
  // 按第二个批号也能查到这批成品
  expect(JSON.stringify(await api(page, '/trace/search?q=EXT-B'))).toContain(batchNo)

  // 加工费改高要另一个人签批
  await login(page, 'purchase1')
  await page.goto('/production')
  const setFee = async (value, reason) => {
    await line(first).getByRole('button', { name: '加工费' }).click()
    const fee = dialog(page, `委外加工费：${first}`)
    await fee.locator('input').first().fill(value)
    await fee.locator('input').last().fill(reason)
    await fee.getByRole('button', { name: '保存加工费' }).click()
  }
  await setFee('2', '')
  await toast(page, '委外加工费已保存')
  await setFee('3', '新报价单')
  await toast(page, '要另一位同事签批')
  const pane = page.locator('.el-card').filter({ hasText: '待签批的加工费改价' }).first()
  await expect(pane).toContainText('新报价单')
  await expect(pane.getByRole('button', { name: '同意' })).toHaveCount(0)
  await login(page, 'finance1')
  await page.goto('/production')
  await pane.getByRole('button', { name: '同意' }).click()
  const fc = dialog(page, `同意加工费改价：${first}`)
  await fc.locator('#fc-password').fill(DEMO)
  await sleep(300)
  expect(await axe(fc)).toEqual([])
  await fc.getByRole('button', { name: '签批新加工费' }).click()
  await toast(page, '新加工费已生效')
  await expect(line(first)).toContainText('加工费 ¥3')

  // 冻结的成品直接判不合格
  await login(page, 'qso1')
  const frozen = await page.evaluate(async ({ no, password }) => (await fetch('/api/quality/freeze', { method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` },
    body: JSON.stringify({ batchNos: [no], reason: '复检菌落总数超标', password }) })).status, { no: batchNo, password: DEMO })
  expect(frozen).toBe(200)
  await page.goto('/quality')
  await page.locator('.el-table__row').filter({ hasText: batchNo }).getByRole('button', { name: '判不合格' }).click()
  const rj = dialog(page, `冻结成品判不合格：${batchNo}`)
  await rj.locator('#rej-note').fill('调查确认是产品质量问题')
  await rj.locator('#rej-password').fill(DEMO)
  await sleep(300)
  expect(await axe(rj)).toEqual([])
  await rj.getByRole('button', { name: '签批判不合格' }).click()
  await toast(page, '已判定不合格')
})

test('受托厂手里的物料：签收差异、余料留厂、对账、退回和销毁', async ({ page }) => {
  test.setTimeout(150_000)
  const axe = async (el) => {
    await sleep(300)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  await login(page, 'prod1')
  const { moNo, bottle } = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const get = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const post = async (u, b) => {
      const r = await fetch(`/api${u}`, { method: 'POST', headers: h, body: JSON.stringify(b || {}) })
      const body = await r.json()
      if (!r.ok) throw new Error(body.message)
      return body
    }
    const factoryId = (await get('/partners')).find((p) => p.code === 'OEM-A3').id
    const fgItemId = (await get('/items')).find((i) => i.code === 'FG-SER-001').id
    const m = await post('/mfg-orders', { factoryId, fgItemId, plannedQty: 10 })
    await post(`/mfg-orders/${m.id}/issue`)
    const d = await get(`/mfg-orders/${m.id}`)
    const r = d.requirements.find((x) => x.supplyMode === 'BRAND' && x.itemName.includes('瓶'))
    return { moNo: m.moNo, bottle: r.picks[0].batchNo }
  })

  // 受托厂签收：瓶子少 1 个，要写明情况
  await login(page, 'oem1')
  await page.getByRole('tab', { name: /来料和料账/ }).click()
  await page.locator('.todo').filter({ hasText: moNo }).getByRole('button', { name: '清点并签收' }).click()
  const sign = dialog(page, `签收来料：${moNo}`)
  await sign.getByLabel(new RegExp(`${bottle} 的实收数量`)).fill('9')
  await sign.getByLabel(new RegExp(`${bottle} 的实收数量`)).press('Tab')
  await sign.getByRole('button', { name: '确认签收' }).click()
  await toast(page, '差异情况')
  await sign.getByLabel(new RegExp(`${bottle} 的差异说明`)).fill('卸货时打碎 1 个')
  expect(await axe(sign)).toEqual([])
  await sign.getByRole('button', { name: '确认签收' }).click()
  await toast(page, '差异等质量部门处理')
  await expect(page.locator('.todo').filter({ hasText: moNo })).toHaveCount(0)
  expect(await axe(page.locator('main'))).toEqual([])

  // 质量部门把少的 1 个登记成损耗
  await login(page, 'qa1')
  await page.goto('/production?tab=consignment')
  await expect(page.locator('.todo').filter({ hasText: '打碎 1 个' })).toContainText('没处理前这张单不能完工')
  await page.locator('.todo').filter({ hasText: '打碎 1 个' }).getByRole('button', { name: '处理签收差异' }).click()
  const rs = dialog(page, `处理签收差异：${moNo}`)
  await rs.locator('#om-rs-note').fill('照片核实，确实破损')
  await rs.locator('#om-rs-pwd').fill(DEMO)
  expect(await axe(rs)).toEqual([])
  await rs.getByRole('button', { name: '签批处理结果' }).click()
  await toast(page, '签收差异已处理')
  await expect(page.locator('.todo').filter({ hasText: '打碎 1 个' })).toHaveCount(0)

  // 受托厂申报：做了 10 件计划里的 6 件，瓶子剩 3 个留厂
  await login(page, 'oem1')
  await page.locator('section.order').filter({ hasText: moNo }).getByRole('button', { name: '申报完工与出厂放行' }).click()
  const rp = dialog(page, '完工与出厂放行申报')
  await rp.locator('.el-form-item').filter({ hasText: '实际产量' }).locator('input').fill('6')
  await rp.locator('.el-form-item').filter({ hasText: '本厂成品批号' }).locator('input').fill('HC-LEFT-01')
  await rp.locator('.el-form-item').filter({ hasText: '出厂检验报告编号' }).locator('input').fill('QC-LEFT-01')
  await rp.locator('.el-form-item').filter({ hasText: '质量放行人' }).locator('input').fill('禾川 QA')
  await rp.locator('#rp-retain').fill('1')
  for (const input of await rp.getByPlaceholder('原料批号').all()) await input.fill('EXT-LEFT')
  await rp.getByLabel(new RegExp(`${bottle} 的余料数量`)).fill('3')
  await rp.getByLabel(new RegExp(`${bottle} 的余料数量`)).press('Tab')
  await rp.getByPlaceholder('说明偏差原因').fill('灌装机故障，提前收线')
  await rp.getByText('本厂质量安全负责人已审核批准生产和质量记录').click()
  await rp.getByText('本厂已完成出厂检验并合格').click()
  expect(await axe(rp)).toEqual([])
  await rp.getByRole('button', { name: '提交申报' }).click()
  await toast(page, '申报已提交')

  // 完工：余料带出来，入库后变成可以给下一张单用的
  await login(page, 'prod1')
  await page.goto('/production')
  await page.locator('.el-table__row').filter({ hasText: moNo }).first().getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, '完工入库')
  await expect(done.getByLabel(new RegExp(`${bottle} 的余料数量`))).toHaveValue('3.0000')
  await expect(done.locator('#cp-diff-note')).toHaveCount(0)
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '已入库')
  await page.getByRole('tab', { name: /受托厂物料/ }).click()
  await page.getByLabel('搜索料账').fill(bottle)
  const ledger = page.locator('.el-card').last().locator('.el-table__row').filter({ hasText: bottle })
  await expect(ledger).toContainText('下一张单先用')
  expect(await axe(page.locator('main'))).toEqual([])
  const site = page.locator('.el-card').first().locator('.el-table__row').first()

  // 退回 1 个
  await site.getByRole('button', { name: '退回余料' }).click()
  const back = dialog(page, '退回余料')
  await back.getByLabel(new RegExp(`${bottle} 的退回数量`)).fill('1')
  await back.locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '主仓' }).first().click()
  await back.locator('#om-ds-reason').fill('先退 1 个比对')
  expect(await axe(back)).toEqual([])
  await back.getByRole('button', { name: '确认退回' }).click()
  await toast(page, '余料已退回自有仓')
  await expect(page.locator('.el-card').last()).toContainText('退回自有仓')

  // 受托厂对账：每批照账面填，瓶子少报 1 个
  await login(page, 'oem1')
  await page.getByRole('tab', { name: /来料和料账/ }).click()
  const mine = await api(page, '/portal/oem/materials')
  await page.getByRole('button', { name: '盘点并对账' }).first().click()
  const cnt = dialog(page, '提交寄存仓盘点')
  for (const r of mine.ledger) {
    await cnt.getByLabel(new RegExp(`${r.batchNo} 的实盘数量`)).fill(String(r.batchNo === bottle ? r.qty - 1 : r.qty))
  }
  await cnt.getByLabel('盘点人').click()
  await cnt.getByLabel(new RegExp(`${bottle} 的差异说明`)).fill('找不到 1 个')
  expect(await axe(cnt)).toEqual([])
  await cnt.getByRole('button', { name: '提交盘点结果' }).click()
  await toast(page, '差异等质量部门处理')
  await expect(page.locator('main')).toContainText('上次盘点有差异')

  // 质量部门按实盘调整，再销毁剩下的 1 个，提示上传证明
  await login(page, 'qso1')
  await page.goto('/production?tab=consignment')
  await page.getByRole('button', { name: '处理对账差异' }).click()
  const cv = dialog(page, '寄存物料对账')
  await cv.locator('#om-cv-note').fill('现场复核确认少 1 个')
  await cv.locator('#om-cv-pwd').fill(DEMO)
  expect(await axe(cv)).toEqual([])
  await cv.getByRole('button', { name: '签批处理结果' }).click()
  await toast(page, '对账差异已处理')
  await page.locator('.el-card').first().getByRole('button', { name: '销毁余料' }).first().click()
  const ds = dialog(page, '销毁余料')
  await ds.getByLabel(new RegExp(`${bottle} 的销毁数量`)).fill('1')
  await ds.locator('#om-ds-reason').fill('瓶身划伤')
  await ds.locator('#om-ds-method').fill('现场粉碎')
  await ds.locator('#om-ds-witness').fill('禾川 李工')
  await ds.locator('#om-ds-pwd').fill(DEMO)
  expect(await axe(ds)).toEqual([])
  await ds.getByRole('button', { name: '签批销毁' }).click()
  await toast(page, '请上传销毁证明')
  const dv = page.locator('.el-dialog:visible').filter({ hasText: '现场粉碎' })
  await expect(dv).toContainText('还没有上传销毁证明')
  await dv.locator('input[type=file]').setInputFiles(pdfFile('销毁证明.pdf'))
  await expect(dv).toContainText('销毁证明.pdf')
  await dv.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(page.locator('.el-card').last().locator('.el-table__row').first()).toContainText('已上传')
  for (const v of ['签收记录', '对账记录', '退回和销毁']) {
    await page.locator('.el-radio-button').filter({ hasText: v }).click()
    expect(await axe(page.locator('main'))).toEqual([])
  }

  // 手机上也能看到余料和待办
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/production?tab=consignment')
  await expect(page.locator('.el-card').first()).toContainText(/在厂 \d+ 批/)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390)
})

test('放行凭据和合同条款：受托厂审核分开体系和产能、放行选报告文件、合同补充确认、线下停产通知', async ({ page }) => {
  test.setTimeout(150_000)
  const axe = async (el) => {
    await sleep(300)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const pick = async (select, text) => {
    await select.click()
    await page.locator('.el-select-dropdown__item:visible').filter({ hasText: text }).first().click()
    await expect(page.locator('.el-select-dropdown__item:visible')).toHaveCount(0) // 完全收起再点下一个
  }
  const selectOf = (scope, id) => scope.locator('.el-select').filter({ has: page.locator(`#${id}`) })

  // 停产以后就不能再下单了，先留一张没发料的委托单
  await login(page, 'prod1')
  const moNo = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const get = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const factoryId = (await get('/partners')).find((p) => p.code === 'OEM-A3').id
    const fgItemId = (await get('/items')).find((i) => i.code === 'FG-SER-001').id
    const r = await fetch('/api/mfg-orders', { method: 'POST', headers: h, body: JSON.stringify({ factoryId, fgItemId, plannedQty: 10 }) }).then((x) => x.json())
    if (!r.moNo) throw new Error(r.message)
    return r.moNo
  })

  // 受托厂审核：体系和产能分别填，少一项不能签批
  await login(page, 'qa1')
  await page.goto('/qms?tab=audits')
  await page.locator('main .el-table__row:visible').filter({ hasText: 'OEM-A3' }).getByRole('button', { name: '登记审核' }).click()
  const ad = dialog(page, '登记供应商审核')
  await ad.locator('#ad-auditor').fill('张质检')
  await ad.locator('#ad-pwd').fill(DEMO)
  await pick(selectOf(ad, 'ad-system'), '合格')
  await ad.locator('#ad-system-note').fill('E2E 抽查批记录 5 份，制度执行到位')
  await ad.getByRole('button', { name: '签批审核结论' }).click()
  await toast(page, '请分别填写')
  await pick(selectOf(ad, 'ad-capacity'), '合格')
  await ad.locator('#ad-capacity-note').fill('E2E 灌装线 2 条，满足委托数量')
  expect(await axe(ad)).toEqual([])
  await ad.getByRole('button', { name: '签批审核结论' }).click()
  await toast(page, '审核结论已签批')

  // 上市放行：委托生产的批次没选报告文件不能签批，当场上传后自动选上
  await login(page, 'qso1')
  await page.goto('/quality')
  // 前面的用例会留下没检验的批次，要取检验合格、没被拦住的那批，不能取第一行
  const batchNo = await page.evaluate(async () => {
    const get = (u) => fetch(`/api${u}`, { headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}` } }).then((r) => r.json())
    for (const b of (await get('/quality/queue')).pendingRelease.filter((x) => x.itemName.includes('烟酰胺精华液'))) {
      if (!(await get(`/quality/batches/${b.id}/inspections`)).blocker) return b.batchNo
    }
    return null
  })
  expect(batchNo).toBeTruthy()
  const fgRow = page.locator('.el-table__row').filter({ hasText: batchNo }).filter({ has: page.getByRole('button', { name: '上市放行审核' }) }).first()
  await fgRow.getByRole('button', { name: '上市放行审核' }).click()
  const rel = dialog(page, '成品上市放行')
  await expect(rel.getByText('委托生产的批次至少选一份')).toBeVisible()
  for (const box of await rel.locator('.checks .el-checkbox').all()) await box.click()
  await rel.locator('#rel-report').fill('QC-E2E-01')
  await rel.locator('#rel-rq').fill('1')
  await rel.locator('#rel-rl').fill('B-02')
  await rel.getByText('准予上市放行').click()
  await rel.locator('#rel-note').fill('E2E 检验合格')
  await rel.locator('#rel-password').fill(DEMO)
  await rel.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '请勾选看过的出厂检验报告文件')
  await rel.locator('.reports input[type=file]').setInputFiles(pdfFile('出厂检验报告-E2E.pdf'))
  await toast(page, '已上传 出厂检验报告-E2E.pdf')
  await expect(rel.locator('.reports .el-checkbox').filter({ hasText: '出厂检验报告-E2E.pdf' })).toHaveClass(/is-checked/)
  expect(await axe(rel)).toEqual([])
  await rel.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已上市放行')

  // 以前签批的合同缺后加的约定：质量安全负责人补充确认（新签的合同都确认过，这里把读到的数据改成缺一项）
  let sent = null
  await page.route(/\/api\/oem-contracts(\/\d+\/supplement)?$/, async (route) => {
    if (route.request().method() === 'POST') {
      sent = route.request().postDataJSON()
      const id = Number(route.request().url().match(/oem-contracts\/(\d+)/)[1])
      const all = await api(page, '/oem-contracts?raw=1')
      return route.fulfill({ json: all.contracts.find((c) => c.id === id) })
    }
    const res = await route.fetch()
    const body = await res.json()
    body.contracts.filter((c) => c.status === 'ACTIVE').forEach((c) => { c.missingClauses = body.clauses.filter((x) => x.code === 'STANDARDS') })
    return route.fulfill({ response: res, json: body })
  })
  await page.goto('/oem-contracts')
  await page.locator('main .el-table__row').filter({ hasText: '委托加工合同及质量协议（示例）' }).getByRole('button', { name: '详情' }).click()
  const ct = page.getByRole('dialog', { name: /^委托生产合同 HT/ })
  await expect(ct.getByText('这份合同还有约定没确认')).toBeVisible()
  await ct.locator('.el-checkbox').first().click()
  await ct.locator('#sp-note').fill('原合同第 5 条')
  await ct.locator('#sp-pwd').fill(DEMO)
  expect(await axe(ct)).toEqual([])
  await ct.getByRole('button', { name: '签批补充确认' }).click()
  await toast(page, '约定已全部确认')
  expect(sent).toMatchObject({ checked: ['STANDARDS'], note: '原合同第 5 条' })
  // 签批后页面会重取列表：等拦截处理完再撤，否则请求还在半路就报“已处理”
  await page.unrouteAll({ behavior: 'wait' })

  // 召回停产：受托厂没在门户确认，质量部电话通知后登记
  const recall = await page.evaluate(async (password) => {
    const h = { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` }
    const stock = await fetch('/api/stock', { headers: h }).then((r) => r.json())
    let last = null
    // 要一批出过库、没有在召回的，逐批试
    for (const no of new Set(stock.filter((x) => x.itemCode === 'FG-SER-001').map((x) => x.batchNo))) {
      last = await fetch('/api/recalls', { method: 'POST', headers: h, body: JSON.stringify({ batchNo: no, reason: 'E2E 线下停产通知', password, stopProduction: true }) }).then((r) => r.json())
      if (last.recallNo) break
    }
    return last
  }, DEMO)
  expect(recall.recallNo, recall.message).toBeTruthy()
  await page.goto('/quality-events?tab=recalls')
  await page.locator('main .el-table__row:visible').filter({ hasText: recall.recallNo }).getByRole('button', { name: '详情' }).click()
  const drawer = page.locator('.el-drawer:visible')
  const stopRow = drawer.locator('.el-table__row').filter({ hasText: moNo })
  await expect(stopRow).toContainText('受托厂未确认')
  await stopRow.getByRole('button', { name: '登记线下通知' }).click()
  const sn = dialog(page, `登记线下停产通知：${moNo}`)
  await sn.locator('#sn-receiver').fill('王厂长')
  await sn.locator('#sn-at').fill(new Date(Date.now() + 8 * 3600 * 1000).toISOString().slice(0, 19).replace('T', ' '))
  await sn.locator('#sn-at').press('Enter')
  expect(await axe(sn)).toEqual([])
  await sn.getByRole('button', { name: '登记停产通知' }).click()
  await toast(page, '已登记停产通知')
  await expect(stopRow).toContainText('王厂长')
  expect(await axe(drawer)).toEqual([])
})

test('委托单审批、变更、受托厂接单和异议、分批完工、结束、打印', async ({ page }) => {
  test.setTimeout(180_000)
  const ADMIN = 'Admin@123456'
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const line = (no) => page.locator('.el-table__row').filter({ hasText: no }).first()
  const drawer = page.locator('.el-drawer:visible')
  const approvals = page.locator('.el-card').filter({ hasText: '待审批的委托单和变更' })
  const setLine = async (qty) => {
    await login(page, 'admin', ADMIN)
    await page.goto('/purchase-rules')
    await page.getByRole('button', { name: '修改委托单审批线' }).click()
    const dlg = dialog(page, '修改委托单审批线')
    await dlg.locator('#oa-rule-qty').fill(qty)
    await dlg.locator('#oa-rule-reason').fill('冒烟测试')
    await dlg.locator('#oa-rule-password').fill(ADMIN)
    await sleep(300)
    expect(await axe(dlg)).toEqual([])
    await dlg.getByRole('button', { name: '签批修改' }).click()
    await toast(page, '委托单审批线已修改')
  }
  // 前面的用例发起过停产的召回，先解除，否则这个成品不能下单
  await login(page, 'qso1')
  const lifted = await page.evaluate(async (password) => {
    const h = { 'Content-Type': 'application/json', Authorization: `Bearer ${localStorage.getItem('scm_token')}` }
    const out = []
    for (const r of (await fetch('/api/recalls', { headers: h }).then((x) => x.json())).filter((x) => x.stopActive)) {
      const res = await fetch(`/api/recalls/${r.id}/lift-stop`, { method: 'POST', headers: h, body: JSON.stringify({ reason: 'E2E 原因已查清', password }) })
      if (!res.ok) out.push((await res.json()).message)
    }
    return out
  }, DEMO)
  expect(lifted).toEqual([])
  await setLine('20')
  await expect(page.locator('main')).toContainText('计划数量 20 起要审批')

  // 达到审批线的要另一个人批准，批准前受托厂看不到
  await login(page, 'prod1')
  const mo = await page.evaluate(async () => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }
    const get = (u) => fetch(`/api${u}`, { headers: h }).then((r) => r.json())
    const factoryId = (await get('/partners')).find((p) => p.code === 'OEM-A3').id
    const fgItemId = (await get('/items')).find((i) => i.code === 'FG-SER-001').id
    return fetch('/api/mfg-orders', { method: 'POST', headers: h, body: JSON.stringify({ factoryId, fgItemId, plannedQty: 20 }) }).then((r) => r.json())
  })
  const no = mo.moNo
  expect(no, mo.message).toBeTruthy()
  await page.goto('/production')
  await expect(line(no)).toContainText('等另一位同事审批')
  await expect(page.locator('.el-table__row').filter({ hasText: no }).last().getByRole('button', { name: '发料' })).toHaveCount(0)
  await login(page, 'oem1')
  await expect(page.locator('section.order').first()).toBeVisible()
  await expect(page.locator('section.order').filter({ hasText: no })).toHaveCount(0)
  const approve = async (what) => {
    await login(page, 'admin', ADMIN)
    await page.goto('/production')
    await approvals.locator('.el-table__row').filter({ hasText: no }).getByRole('button', { name: '批准' }).click()
    const dlg = dialog(page, `批准${what}：${no}`)
    await dlg.locator('#oa-password').fill(ADMIN)
    await sleep(300)
    expect(await axe(dlg)).toEqual([])
    await dlg.getByRole('button', { name: `批准${what}` }).click()
    await toast(page, `${no} 已批准`)
  }
  await approve('委托单')

  // 受托厂提异议，品牌方答复后再接单
  const card = page.locator('section.order').filter({ hasText: no })
  await login(page, 'oem1')
  await card.getByRole('button', { name: '提出异议' }).click()
  await page.locator('.el-message-box input').fill('灌装线周四前排满')
  await page.getByRole('button', { name: '提交异议' }).click()
  await toast(page, '异议已提交')
  await login(page, 'prod1')
  await page.goto('/production')
  await line(no).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('受托厂有异议：灌装线周四前排满')
  await drawer.getByRole('button', { name: '答复异议' }).click()
  await page.locator('.el-message-box input').fill('周五开始可以')
  await page.getByRole('button', { name: '答复受托厂' }).click()
  await toast(page, '等受托厂重新确认')
  await login(page, 'oem1')
  await expect(card).toContainText('周五开始可以')
  await card.getByRole('button', { name: '确认接单' }).click()
  await dialog(page, `回传进度：${no}`).getByRole('button', { name: '回传给品牌方' }).click()
  await toast(page, '已回传')
  await expect(card.getByRole('button', { name: '确认接单' })).toHaveCount(0)

  // 发料后加量：又达到审批线，批准后是第 2 版，按新数量补发
  await login(page, 'prod1')
  await page.evaluate(async (id) => {
    const h = { Authorization: `Bearer ${localStorage.getItem('scm_token')}` }
    const r = await fetch(`/api/mfg-orders/${id}/issue`, { method: 'POST', headers: h })
    if (!r.ok) throw new Error((await r.json()).message)
  }, mo.id)
  await page.goto('/production')
  await line(no).getByRole('button', { name: '明细' }).click()
  await drawer.getByRole('button', { name: '变更数量或日期' }).click()
  const ch = dialog(page, `变更：${no}`)
  await ch.locator('#mc-qty').fill('30')
  await ch.locator('#mc-reason').fill('大促加量')
  await sleep(300)
  expect(await axe(ch)).toEqual([])
  await ch.getByRole('button', { name: '保存变更' }).click()
  await toast(page, '等另一位同事批准后生效')
  await expect(drawer).toContainText('有变更在等审批')
  await approve('变更')
  await login(page, 'prod1')
  await page.goto('/production')
  await expect(line(no)).toContainText('第 2 版')
  await line(no).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('计划数量 20 改为 30')
  await drawer.getByRole('button', { name: '按新数量补发' }).click()
  await toast(page, '已按新的计划数量补发')
  await expect(drawer.getByRole('button', { name: '按新数量补发' })).toHaveCount(0)
  await sleep(300)
  expect(await axe(drawer)).toEqual([])

  // 受托厂确认第 2 版，先申报 10 个，还有后续批次
  await login(page, 'oem1')
  await expect(card).toContainText('请确认第 2 版')
  await sleep(300)
  expect(await axe(card)).toEqual([])
  // 接单时交期往后推：要选原因、写说明
  await card.getByRole('button', { name: '确认接单' }).click()
  const cf = dialog(page, `确认 ${no} 第 2 版`)
  await cf.locator('#pg-date').fill('2099-01-05')
  await cf.locator('#pg-date').press('Tab')
  await cf.getByRole('button', { name: '确认接单' }).click()
  await toast(page, '请选择延期原因')
  await cf.locator('.el-select').click()
  await page.getByRole('option', { name: '产能或排期' }).click()
  await cf.locator('#pg-note').fill('灌装线检修')
  await sleep(300)
  expect(await axe(cf)).toEqual([])
  await cf.getByRole('button', { name: '确认接单' }).click()
  await toast(page, '已确认')
  await expect(card).toContainText('本厂承诺交期 2099-01-05')
  await expect(card).toContainText('延期：产能或排期')

  // 品牌方看得到延期；受托厂电话里答复的也能登记，提前不用写原因
  await login(page, 'prod1')
  await page.goto('/production')
  await expect(line(no)).toContainText('承诺 2099-01-05')
  await line(no).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('灌装线检修')
  await drawer.getByRole('button', { name: '登记承诺交期' }).click()
  const pr = dialog(page, `登记承诺交期：${no}`)
  await pr.locator('#pr-date').fill('2099-01-04')
  await pr.locator('#pr-date').press('Tab')
  await pr.locator('#pr-person').fill('王工')
  await pr.locator('#pr-note').fill('电话答复，能提前一天')
  await sleep(300)
  expect(await axe(pr)).toEqual([])
  await pr.getByRole('button', { name: '登记交期' }).click()
  await toast(page, '承诺交期已登记')
  await expect(drawer).toContainText('受托厂 王工，品牌方登记')
  await page.goto('/')
  await expect(page.locator('main')).toContainText('受托厂交期晚于计划')
  await login(page, 'oem1')
  await card.getByRole('button', { name: '申报完工与出厂放行' }).click()
  const rp = dialog(page, '完工与出厂放行申报')
  await rp.getByText('这张单还有后续批次').click()
  await rp.locator('.el-form-item').filter({ hasText: '实际产量' }).first().locator('input').fill('10')
  await rp.locator('.el-form-item').filter({ hasText: '本厂成品批号' }).locator('input').fill('HC-PART-01')
  await rp.locator('.el-form-item').filter({ hasText: '出厂检验报告编号' }).locator('input').fill('QC-PART-01')
  await rp.locator('.el-form-item').filter({ hasText: '质量放行人' }).locator('input').fill('禾川 QA')
  await rp.locator('#rp-retain').fill('1')
  for (const input of await rp.getByPlaceholder('原料批号').all()) await input.fill('EXT-P')
  await expect(rp.getByLabel(/的用料数量$/).first()).not.toHaveValue('')
  await rp.getByText('本厂质量安全负责人已审核批准生产和质量记录').click()
  await rp.getByText('本厂已完成出厂检验并合格').click()
  await sleep(300)
  expect(await axe(rp)).toEqual([])
  await rp.getByRole('button', { name: '提交申报' }).click()
  await toast(page, '申报已提交')

  // 品牌方按申报入库第一批，单子继续；最后不再生产，结束委托单
  await login(page, 'prod1')
  await page.goto('/production')
  await line(no).getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, '完工入库')
  await expect(done.locator('#cp-more')).toBeChecked()
  await expect(done.locator('#cp-qty')).toHaveValue('10')
  await expect(done.locator('#cp-diff-note')).toHaveCount(0)
  await sleep(300)
  expect(await axe(done)).toEqual([])
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '已入库')
  await expect(line(no)).toContainText('已完工 10')
  await expect(line(no).getByRole('button', { name: '取消' })).toHaveCount(0)
  await line(no).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('第 1 批')
  await expect(drawer.getByText('分批核销', { exact: true }).first()).toBeVisible()
  await drawer.getByRole('button', { name: '结束委托单' }).click()
  await page.locator('.el-message-box input').fill('后续改新配方')
  await page.locator('.el-message-box').getByRole('button', { name: '结束委托单' }).click()
  await toast(page, `${no} 已结束`)
  await expect(drawer).toContainText('后续改新配方')

  await page.goto(`/mo-print?id=${mo.id}`)
  await expect(page.locator('article')).toContainText(`${no}（第 2 版）`)
  await expect(page.locator('article')).toContainText('以前各版作废')
  expect(await axe(page.locator('.print-page'))).toEqual([])
  await setLine('')
  await expect(page.locator('main')).toContainText('不审批')

  await page.goto('/analytics')
  const perf = page.locator('.el-card').filter({ hasText: '受托厂绩效考核台账' })
  await expect(perf.locator('.el-table__row').filter({ hasText: 'OEM-A3' })).toContainText('准时')
  await sleep(300)
  expect(await axe(perf)).toEqual([])
  await page.goto('/notifications')
  await expect(page.locator('main')).toContainText('受托厂提醒')
})

test('不合格成品：加工费协议价带入、返工、退回受托厂销毁、扣款进对账单', async ({ page }) => {
  test.setTimeout(180_000)
  const axe = async (el) => {
    await sleep(300)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const option = (text) => page.locator('.el-select-dropdown__item:visible').filter({ hasText: text }).first()
  const row = (text) => page.locator('main .el-table__row').filter({ hasText: text }).first()

  // 采购登记受托厂的加工费协议价，下委托单时带入
  await login(page, 'purchase1')
  await page.goto('/purchase')
  await page.getByRole('button', { name: '协议价', exact: true }).click()
  const pl = dialog(page, '协议价 / 价目表')
  await pl.locator('.el-select').first().click()
  await option('禾川').click()
  await pl.locator('.el-select').nth(1).click()
  await option('FG-SER-001').click()
  await pl.getByLabel('含税单位加工费').fill('8')
  await pl.getByLabel('含税单位加工费').press('Tab')
  expect(await axe(pl)).toEqual([])
  await pl.getByRole('button', { name: '新增协议价' }).click()
  await toast(page, '协议价已保存')

  // 做好一批，上市放行时判不合格
  await login(page, 'prod1')
  const { moNo, batchNo } = await page.evaluate(async (password) => {
    const json = { 'Content-Type': 'application/json' }
    const client = (token) => async (u, b) => {
      const r = await fetch(`/api${u}`, { method: b ? 'POST' : 'GET', headers: { ...json, Authorization: `Bearer ${token}` }, body: b && JSON.stringify(b) })
      const body = await r.json()
      if (!r.ok) throw new Error(body.message)
      return body
    }
    const call = client(localStorage.getItem('scm_token'))
    const factoryId = (await call('/partners')).find((p) => p.code === 'OEM-A3').id
    const fgItemId = (await call('/items')).find((i) => i.code === 'FG-SER-001').id
    const warehouseId = (await call('/warehouses')).find((w) => w.code === 'WH-MAIN').id
    const m = await call('/mfg-orders', { factoryId, fgItemId, plannedQty: 10 })
    await call(`/mfg-orders/${m.id}/issue`, {})
    const d = await call(`/mfg-orders/${m.id}`)
    const day = new Date(Date.now() + 8 * 3600 * 1000).toISOString().slice(0, 10)
    const done = await call(`/mfg-orders/${m.id}/complete`, {
      actualQty: 10, mfgDate: day, extBatchNo: 'HC-NG-01', warehouseId, oemReleased: true,
      extMaterials: d.requirements.filter((r) => r.supplyMode === 'OEM').map((r) => ({ itemId: r.itemId, extBatchNo: 'EXT-NG', qty: r.requiredQty }))
    })
    const out = done.outputs[0]
    const { token } = await (await fetch('/api/auth/login', { method: 'POST', headers: json, body: JSON.stringify({ username: 'qso1', password }) })).json()
    await client(token)(`/quality/batches/${out.batchId}/market-release`, { decision: 'REJECTED', reportNo: 'FR-NG-01', note: '泵头漏液', password })
    return { moNo: m.moNo, batchNo: out.batchNo }
  }, DEMO)

  // QA 下返工单，QSO 批准
  await login(page, 'qa1')
  await page.goto('/quality?tab=ncr')
  await page.getByPlaceholder('搜索批号、物料、往来单位、原因').fill(batchNo)
  await row(batchNo).getByRole('button', { name: '下返工单' }).click()
  const rk = dialog(page, `下返工单：${batchNo}`)
  await expect(rk.locator('#rk-qty')).toHaveValue('10')
  await rk.locator('#rk-qty').fill('6')
  await rk.locator('#rk-reason').fill('压盖力矩不足，泵头漏液')
  await rk.locator('#rk-assessment').fill('料体检验合格，只换泵头')
  await rk.locator('#rk-plan').fill('拆下泵头，换新泵头后重新检漏')
  await rk.locator('#rk-doc').fill('RW-2026-01')
  expect(await axe(rk)).toEqual([])
  await rk.getByRole('button', { name: '交质量部门批准' }).click()
  await toast(page, '等质量部门批准')
  await expect(row(batchNo)).toContainText('返工：')
  await login(page, 'qso1')
  await page.goto('/production')
  const wait = page.locator('.el-card').filter({ hasText: '待批准的返工单' })
  const rework = await wait.locator('.el-table__row').filter({ hasText: batchNo }).locator('.mono').first().innerText()
  await wait.locator('.el-table__row').filter({ hasText: batchNo }).getByRole('button', { name: '批准' }).click()
  const ra = dialog(page, `批准返工：${rework}`)
  await expect(ra).toContainText('只换泵头')
  await ra.locator('#rw-password').fill(DEMO)
  expect(await axe(ra)).toEqual([])
  await ra.getByRole('button', { name: '签批返工' }).click()
  await toast(page, '已批准')
  await expect(wait).toHaveCount(0)

  // 发出的是这批不合格成品，完工登记返工日期
  await login(page, 'prod1')
  await page.goto('/production')
  await row(rework).getByRole('button', { name: '发料' }).click()
  const drawer = page.locator('.el-drawer:visible')
  await expect(drawer).toContainText('返工内容')
  await expect(drawer.getByText('待返工成品')).toBeVisible()
  await drawer.getByRole('button', { name: '确认发料' }).click()
  await toast(page, '发料')
  await login(page, 'oem1')
  const card = page.locator('section.order').filter({ hasText: rework })
  await expect(card).toContainText('换新泵头后重新检漏')
  await expect(card).not.toContainText('料体检验合格')
  expect(await axe(card)).toEqual([])
  await login(page, 'prod1')
  await page.goto('/production')
  await row(rework).getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, `完工入库：${rework}`)
  await expect(done.locator('.el-form-item').filter({ hasText: '返工日期' })).toBeVisible()
  await expect(done.locator('#cp-qty')).toHaveValue('6')
  await done.locator('#cp-ext').fill('HC-NG-01R')
  await done.getByText('受托厂已完成出厂放行').click()
  expect(await axe(done)).toEqual([])
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '已入库')
  await row(rework).getByRole('button', { name: '明细' }).click()
  await expect(drawer).toContainText('返工日期')
  expect(await axe(drawer)).toEqual([])
  const reworkId = (await api(page, '/mfg-orders')).find((m) => m.moNo === rework).id
  await page.goto(`/mo-print?id=${reworkId}`)
  await expect(page.locator('article')).toContainText('委托返工单')
  await expect(page.locator('article')).toContainText('RW-2026-01')

  // 剩下的 4 个退回受托厂销毁
  await login(page, 'purchase1')
  await page.goto('/supplier-returns')
  await page.getByRole('button', { name: '发起退供' }).click()
  const rs = dialog(page, '发起退供')
  await rs.locator('.el-select').first().click()
  await option('禾川').click()
  await rs.locator('.el-select').nth(1).click()
  await option(batchNo).click()
  await expect(rs.locator('#rs-qty')).toHaveValue('4.0000')
  await rs.getByText('受托厂销毁，要交销毁证明').click()
  await rs.locator('#rs-reason').fill('泵头漏液，不再返工')
  expect(await axe(rs)).toEqual([])
  await rs.getByRole('button', { name: '提交质量签批' }).click()
  await toast(page, '等质量签批')
  await login(page, 'qa1')
  await page.goto('/supplier-returns')
  await row(batchNo).getByRole('button', { name: '签批' }).click()
  const sg = dialog(page, '签批退供')
  await expect(sg).toContainText('受托厂销毁')
  await sg.locator('#rs-password').fill(DEMO)
  await sg.getByRole('button', { name: '签批并扣库存' }).click()
  await toast(page, '已签批')
  await login(page, 'purchase1')
  await page.goto('/supplier-returns')
  await row(batchNo).getByRole('button', { name: '登记物流' }).click()
  const sh = dialog(page, '登记退货物流')
  await sh.locator('#rs-carrier').fill('德邦物流')
  await sh.locator('#rs-tracking').fill('DB-NG-01')
  await sh.getByRole('button', { name: '保存物流信息' }).click()
  await toast(page, '退货物流已登记')

  // 采购登记物料损失扣款
  await page.goto('/settlement?tab=charges')
  await page.getByRole('button', { name: '登记扣款' }).click()
  const oc = dialog(page, '登记受托厂扣款')
  await oc.locator('.el-select').first().click()
  await option('禾川').click()
  await oc.locator('.el-select').nth(1).click()
  await option(moNo).click()
  await expect(oc).toContainText('这批没有结算过加工费')
  await oc.locator('.el-select').nth(2).click()
  await option('物料损失').click()
  await expect(oc.locator('#oc-amount')).not.toHaveValue('')
  await oc.locator('#oc-amount').fill('66')
  await oc.locator('#oc-reason').fill('4 个报废的料钱')
  expect(await axe(oc)).toEqual([])
  await oc.getByRole('button', { name: '发给受托厂确认' }).click()
  await toast(page, '等受托厂确认')
  await expect(row(moNo)).toContainText('待受托厂确认')
  const chargeNo = await row(moNo).locator('.mono').first().innerText()
  await sleep(300)
  expect(await axe(page.locator('main'))).toEqual([])

  // 受托厂签收退回，确认扣款
  await login(page, 'oem1')
  await page.getByRole('tab', { name: /退回和扣款/ }).click()
  const back = page.locator('section.order').filter({ hasText: batchNo }).filter({ hasText: '退回不合格成品' })
  await expect(back).toContainText('由本厂销毁')
  expect(await axe(page.locator('main'))).toEqual([])
  await back.getByRole('button', { name: '确认收到退回' }).click()
  await toast(page, '已签收')
  const ch = page.locator('section.order').filter({ hasText: chargeNo })
  await ch.getByRole('button', { name: '确认扣款' }).click()
  await page.locator('.el-message-box').getByRole('button', { name: '同意扣减' }).click()
  await toast(page, '已确认扣款')
  await expect(ch).toContainText('在下一张对账单里扣减')

  // 扣款自动进对账单；销毁证明补传后提醒消失
  await login(page, 'purchase1')
  await page.goto('/settlement')
  await page.getByRole('button', { name: '生成对账单' }).click()
  const st = dialog(page, '生成对账单')
  await st.locator('.el-select').first().click()
  await option('禾川').click()
  await expect(st).toContainText(`物料损失 ${chargeNo}`)
  await page.goto('/supplier-returns')
  await expect(row(batchNo)).toContainText('缺销毁证明')
  await row(batchNo).getByRole('button', { name: '销毁证明' }).click()
  const pf = dialog(page, '销毁证明：')
  await pf.locator('input[type=file]').setInputFiles(pdfFile('销毁证明.pdf'))
  await toast(page, '已上传')
  await expect(pf).toContainText('销毁证明.pdf')
  await pf.locator('.el-dialog__headerbtn').click()
  await expect(row(batchNo)).not.toContainText('缺销毁证明')
})

test('分段委托：料体配制单、半成品检验放行、灌装单用料体、合同写明工序', async ({ page }) => {
  test.setTimeout(180_000)
  const axe = async (el) => {
    await sleep(300)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const option = (text) => page.locator('.el-select-dropdown__item:visible').filter({ hasText: text }).first()
  const row = (text) => page.locator('main .el-table__row').filter({ hasText: text }).first()
  const drawer = page.locator('.el-drawer:visible')
  // 工序、数量填好后保存，返回单号
  const create = async (stage, qty, hint) => {
    await page.goto('/production')
    await page.getByRole('button', { name: '新建生产 / 委托单' }).click()
    const d = dialog(page, '新建生产 / 委托单')
    await d.locator('.el-form-item').filter({ has: page.locator('#mo-factory') }).locator('.el-select').click()
    await option('禾川生物').click()
    await d.locator('#mo-stage').getByText(stage, { exact: true }).click()
    await d.locator('.el-form-item').filter({ has: page.locator('#mo-fg') }).locator('.el-select').click()
    await option('FG-SER-001').click()
    await d.locator('#mo-qty').fill(qty)
    await d.locator('#mo-qty').press('Tab')
    await expect(d).toContainText(hint)
    await expect(d.getByText('已就绪')).toBeVisible()
    expect(await axe(d)).toEqual([])
    const [res] = await Promise.all([
      page.waitForResponse((r) => r.url().endsWith('/api/mfg-orders') && r.request().method() === 'POST'),
      d.getByRole('button', { name: '保存' }).click()
    ])
    const mo = await res.json()
    expect(mo.moNo, mo.message).toBeTruthy()
    return mo
  }
  // 发料成功后抽屉自己会关，等它关掉再打开明细看
  const issue = async (no) => {
    await row(no).getByRole('button', { name: '发料' }).click()
    await drawer.getByRole('button', { name: '确认发料' }).click()
    await toast(page, '发料')
    await expect(drawer).toBeHidden()
    await row(no).getByRole('button', { name: '明细' }).click()
  }

  // 半成品在物料里登记：属于哪个成品、使用期限和依据
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/master')
  await page.getByPlaceholder('搜索编码、名称、INCI、CAS、备案编号').fill('SF-SER-001')
  await expect(row('SF-SER-001')).toContainText('配制后 30 天内灌装')
  await page.getByRole('button', { name: '新增物料' }).click()
  const it = dialog(page, '新增物料')
  await it.locator('#it-code').fill('SF-CRM-E2E')
  await it.locator('#it-name').fill('面霜料体（E2E）')
  await it.locator('.el-form-item').filter({ has: page.locator('#it-type') }).locator('.el-select').click()
  await option('半成品（料体）').click()
  await it.locator('.el-form-item').filter({ has: page.locator('#it-bulk-of') }).locator('.el-select').click()
  await option('FG-CRM-002').click()
  await it.locator('#it-days').fill('45')
  await it.getByRole('button', { name: '保存' }).click()
  await toast(page, '使用期限（天）和依据')
  await it.locator('#it-basis').fill('存放验证报告 E2E-01')
  expect(await axe(it)).toEqual([])
  await it.getByRole('button', { name: '保存' }).click()
  await toast(page, '已保存')

  // 配制单：按 kg 下单，只发原料
  await login(page, 'prod1')
  const bulk = await create('料体配制', '0.3', '约 10 件')
  await expect(row(bulk.moNo)).toContainText('料体配制')
  await expect(row(bulk.moNo)).toContainText('0.3 kg')
  await issue(bulk.moNo)
  await expect(drawer).toContainText('用于 烟酰胺精华液 30ml')
  await expect(drawer).not.toContainText('精华瓶')
  await page.goto(`/mo-print?id=${bulk.id}`)
  await expect(page.locator('article')).toContainText('配制后 30 天内灌装')

  // 受托厂看到只做配制，料体也要留样，按重量填
  await login(page, 'oem1')
  const card = page.locator('section.order').filter({ hasText: bulk.moNo })
  await expect(card).toContainText('本厂做：料体配制')
  await expect(card).toContainText('× 0.3 kg')
  await card.getByRole('button', { name: '申报完工与出厂放行' }).click()
  const rp = dialog(page, `完工与出厂放行申报：${bulk.moNo}`)
  await expect(rp.getByText('配制日期')).toBeVisible()
  await rp.locator('#rp-retain').fill('0.02')
  await rp.locator('.el-form-item').filter({ hasText: '本厂料体批号' }).locator('input').fill('HC-BULK-01')
  await rp.locator('.el-form-item').filter({ hasText: '出厂检验报告编号' }).locator('input').fill('FR-BULK-01')
  await rp.getByPlaceholder('本厂质量负责人姓名').fill('李四')
  for (const lot of await rp.locator('[id^=rp-xb]').all()) await lot.fill('EXT-BULK')
  await rp.getByText('本厂质量安全负责人已审核批准生产和质量记录').click()
  await rp.getByText('本厂已完成出厂检验并合格').click()
  expect(await axe(rp)).toEqual([])
  await rp.getByRole('button', { name: '提交申报' }).click()
  await toast(page, '申报已提交')

  // 完工后是待检的半成品
  await login(page, 'prod1')
  await page.goto('/production')
  await row(bulk.moNo).getByRole('button', { name: '完工入库' }).click()
  const done = dialog(page, `完工入库：${bulk.moNo}`)
  await expect(done.getByText('配制日期')).toBeVisible()
  await expect(done.locator('#cp-qty')).toHaveValue('0.3')
  await expect(done.locator('#cp-received')).toHaveValue('0.28')
  await expect(done.locator('#cp-received-note')).toHaveValue('受托厂留样 0.02 kg')
  expect(await axe(done)).toEqual([])
  await done.getByRole('button', { name: '确认入库' }).click()
  await toast(page, '待检验放行')
  const batchNo = (await api(page, `/mfg-orders/${bulk.id}`)).mo.outBatchNo

  // 质检按半成品放行
  await login(page, 'qa1')
  await page.goto('/quality')
  await row(batchNo).getByRole('button', { name: '检验放行' }).click()
  const qc = dialog(page, `半成品检验放行：${batchNo}`)
  await expect(qc).toContainText('最晚')
  await qc.locator('#qc-report').fill('BULK-E2E')
  await qc.locator('#qc-note').fill('外观、pH、黏度合格')
  await qc.locator('#qc-password').fill(DEMO)
  expect(await axe(qc)).toEqual([])
  await qc.getByRole('button', { name: '签批', exact: true }).click()
  await toast(page, '已放行')

  // 灌装单：发料体和包材
  await login(page, 'prod1')
  const fill = await create('灌装和包装', '9', '要用 烟酰胺精华液料体 0.27 kg')
  await issue(fill.moNo)
  await expect(drawer).toContainText('用料体 烟酰胺精华液料体')
  await expect(drawer).toContainText(batchNo)
  expect(await axe(drawer)).toEqual([])
  await login(page, 'oem1')
  await page.getByRole('tab', { name: /物料验收标准/ }).click()
  await expect(page.locator('main')).toContainText('烟酰胺精华液料体')

  // 追溯：半成品是配制出来的，去向是灌装单
  await login(page, 'qa1')
  await page.goto(`/trace?no=${batchNo}`)
  await expect(page.locator('main')).toContainText('生产方')
  await expect(page.locator('main')).toContainText(fill.moNo)

  // 合同按成品写明委托的工序
  await login(page, 'purchase1')
  await page.goto('/oem-contracts')
  await page.getByRole('button', { name: '登记合同' }).click()
  const ed = dialog(page, '登记委托生产合同')
  await ed.locator('.el-form-item').filter({ hasText: '委托生产的成品' }).locator('.el-select').first().click()
  await option('FG-CRM-002').click()
  await ed.locator('#oc-title').click()
  await ed.locator('.stage-row .el-select').click()
  await option('灌装和包装').click()
  expect(await axe(ed)).toEqual([])
  await ed.getByRole('button', { name: '保存草稿' }).click()
  await toast(page, '已登记')
  await expect(page.getByRole('dialog', { name: /^委托生产合同 HT/ })).toContainText('（灌装和包装）')

  // 成品有效期从哪天算：质量安全负责人改，已经发料的灌装单不变
  await login(page, 'qso1')
  await page.goto('/purchase-rules')
  const shelf = page.locator('.el-card').filter({ hasText: '分段委托的成品有效期从哪天算' })
  await expect(shelf).toContainText('现在：从料体配制日期算')
  const sign = async (button, title, reason) => {
    await shelf.getByRole('button', { name: button }).click()
    const d = dialog(page, title)
    await d.locator('#sf-reason').fill(reason)
    await d.locator('#sf-password').fill(DEMO)
    expect(await axe(d)).toEqual([])
    await d.getByRole('button', { name: '签批修改' }).click()
    await expect(d).toBeHidden()
  }
  await sign('改为从灌装日期算', '改为：成品有效期从灌装日期算', '试验用了放满期限的料体')
  await expect(shelf).toContainText('现在：从灌装日期算')
  await expect(shelf).toContainText('料体配制日期 → 灌装日期')
  expect((await api(page, `/mfg-orders/${fill.id}`)).mo.shelfFrom).toBe('BULK')
  await sign('改为从配制日期算', '改为：成品有效期从料体配制日期算', '改回默认')
  await expect(shelf).toContainText('现在：从料体配制日期算')
})

test('预付款：采购申请、财务签批付款，对账单审批时自动抵扣，剩下的登记退回', async ({ page }) => {
  test.setTimeout(180_000)
  const axe = async (el) => {
    await sleep(300)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const row = (text) => page.locator('.el-table__row').filter({ hasText: text })
  const option = (text) => page.locator('.el-select-dropdown__item:visible').filter({ hasText: text })
  const post = (url, body) => page.evaluate(async ([url, body]) => {
    const r = await fetch(`/api${url}`, { method: 'POST', headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
    if (!r.ok) throw new Error(`${url} ${r.status} ${await r.text()}`)
    return r.json()
  }, [url, body])

  // 用新建的供应商：前面的用例给示例供应商开过门户账号，开了就不能凭回签单确认对账。这里下单 1000 元
  await login(page, 'admin', 'Admin@123456')
  const supplierId = (await post('/partners', { code: 'SUP-PP-E2E', name: '预付款供应商', kind: 'SUPPLIER' })).id
  await qualify(page, supplierId)
  await login(page, 'purchase1')
  const item = (await api(page, '/items')).find((i) => i.code === 'RM-GLY-002').id
  const wh = (await api(page, '/warehouses')).find((w) => w.code === 'WH-MAIN').id
  const po = await post('/purchase-orders', { supplierId, lines: [{ itemId: item, qty: 100, unitPrice: 10, taxRate: 13 }] })

  await page.goto('/settlement?tab=prepayments')
  await page.getByRole('button', { name: '申请预付款' }).click()
  const cr = dialog(page, '申请预付款')
  await cr.locator('.el-select').first().click()
  await option('预付款供应商').click()
  await cr.locator('.el-select').nth(1).click()
  await option(po.poNo).click()
  await expect(cr).toContainText('最多还能预付')
  await cr.getByRole('button', { name: '合计的 30%' }).click()
  await expect(cr.locator('#pp-amount')).toHaveValue('300.00')
  await cr.locator('#pp-terms').fill('下单付三成定金')
  expect(await axe(cr)).toEqual([])
  await cr.getByRole('button', { name: '提交财务审批' }).click()
  await toast(page, '等财务审批')
  await expect(row(po.poNo)).toContainText('待审批')
  await expect(row(po.poNo).getByRole('button', { name: '审批' })).toHaveCount(0)
  expect(await axe(page.locator('main'))).toEqual([])

  // 财务从总览进来，签批、登记付款
  await login(page, 'finance1')
  await page.locator('li').filter({ hasText: '预付款待审批' }).filter({ hasText: po.poNo }).getByRole('button', { name: '去处理' }).click()
  await row(po.poNo).getByRole('button', { name: '审批' }).click()
  const ap = dialog(page, '审批预付款')
  await ap.locator('#pp-password').fill(DEMO)
  await ap.getByRole('button', { name: '签批审批' }).click()
  await toast(page, '已审批，等付款')
  await row(po.poNo).getByRole('button', { name: '登记付款' }).click()
  const pay = dialog(page, '登记预付款付款')
  await pay.locator('#pp-ref').fill('BANK-PP-E2E')
  expect(await axe(pay)).toEqual([])
  await pay.getByRole('button', { name: '登记付款' }).click()
  await toast(page, '已登记付款')
  await expect(row(po.poNo)).toContainText('已付款')

  // 到货 20 kg 放行，这张单在对账单里是 200 元
  await login(page, 'purchase1')
  const got = await post(`/purchase-orders/${po.id}/receipts`, { lines: [{ poLineId: po.lines[0].id, qty: 20, extBatchNo: 'MP-PP-E2E', warehouseId: wh }] })
  await login(page, 'qa1')
  const batch = (await api(page, `/batches?keyword=${got.batchNos[0]}`)).find((b) => b.batchNo === got.batchNos[0])
  await post(`/quality/batches/${batch.id}/material-decision`, { decision: 'RELEASED', reportNo: 'COA-PP-E2E', note: '合格', password: DEMO })
  await login(page, 'purchase1')
  const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
  const st = await post('/statements', { supplierId, periodTo: today })
  await post(`/statements/${st.id}/offline-confirm`, { confirmedOn: today, reference: '回签', password: DEMO })
  await post(`/statements/${st.id}/invoice`, { invoiceNo: 'PP-E2E-1', invoiceDate: today, amount: st.totalAmount })

  // 审批前先看到会抵多少，审批后自动抵扣
  await login(page, 'finance1')
  await page.goto('/settlement')
  await row(st.statementNo).getByRole('button', { name: '审批' }).click()
  const sa = dialog(page, '审批：')
  await expect(sa).toContainText('自动抵扣 ¥200.00')
  expect(await axe(sa)).toEqual([])
  await sa.locator('#ap-password').fill(DEMO)
  await sa.getByRole('button', { name: '签批审批' }).click()
  await toast(page, '预付款抵扣')
  await row(st.statementNo).getByRole('link', { name: st.statementNo }).click()
  await expect(dialog(page, '对账单：')).toContainText('预付款抵扣')
  await dialog(page, '对账单：').getByRole('button', { name: '关闭', exact: true }).click()

  // 剩下的 100 登记对方退回
  await page.goto('/settlement?tab=prepayments')
  await expect(row(po.poNo)).toContainText('已抵')
  await row(po.poNo).getByRole('button', { name: '登记退回' }).click()
  const rf = dialog(page, '登记预付款退回')
  await expect(rf.locator('#pp-refund')).toHaveValue('100.00')
  await rf.getByRole('button', { name: '登记退回' }).click()
  await toast(page, '已登记退回')
  await expect(row(po.poNo)).toContainText('已抵扣和退回')
  await row(po.poNo).getByRole('link').click()
  const dt = dialog(page, '预付款：')
  await expect(dt).toContainText(st.statementNo)
  await expect(dt).toContainText('BANK-PP-E2E')
  expect(await axe(dt)).toEqual([])
})

test('杂费：采购登记运费，财务签批后进物流公司的对账单', async ({ page }) => {
  test.setTimeout(180_000)
  const axe = async (el) => {
    await sleep(300)
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const row = (text) => page.locator('.el-table__row').filter({ hasText: text })
  const option = (text) => page.locator('.el-select-dropdown__item:visible').filter({ hasText: text })

  // 物流公司只收费用，不用审核
  await login(page, 'admin', 'Admin@123456')
  await page.evaluate(async () => {
    const r = await fetch('/api/partners', { method: 'POST', headers: { Authorization: `Bearer ${localStorage.getItem('scm_token')}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ code: 'SUP-FEE-E2E', name: '顺达物流', kind: 'SUPPLIER', defaultTaxRate: 9 }) })
    if (!r.ok) throw new Error(await r.text())
  })

  await login(page, 'purchase1')
  await page.goto('/settlement?tab=fees')
  await page.getByRole('button', { name: '登记杂费' }).click()
  const cr = dialog(page, '登记杂费')
  await cr.locator('.el-select').first().click()
  await option('顺达物流').click()
  await expect(cr.locator('#pf-tax')).toHaveValue('9.00')
  await cr.locator('.el-select').nth(1).click()
  await option('运费').click()
  await cr.locator('#pf-amount').fill('327')
  await cr.locator('#pf-desc').fill('甘油到华东主仓，2 托')
  // 物流公司没有自己的单子，列出最近的单子，可以关联送的那张采购单
  await cr.locator('.el-select').nth(2).click()
  await option('PO').first().click()
  expect(await axe(cr)).toEqual([])
  await cr.getByRole('button', { name: '提交财务审批' }).click()
  await toast(page, '等财务审批')
  const dt = dialog(page, '杂费：')
  await dt.locator('input[type=file]').setInputFiles(pdfFile('运单.pdf'))
  await expect(dt).toContainText('运单.pdf')
  expect(await axe(dt)).toEqual([])
  await dt.getByRole('button', { name: '关闭', exact: true }).click()
  await expect(row('顺达物流')).toContainText('待审批')
  await expect(row('顺达物流').getByRole('button', { name: '审批' })).toHaveCount(0)
  expect(await axe(page.locator('main'))).toEqual([])

  // 财务从总览进来签批
  await login(page, 'finance1')
  await page.locator('li').filter({ hasText: '杂费待审批' }).filter({ hasText: '顺达物流' }).getByRole('button', { name: '去处理' }).click()
  await row('顺达物流').getByRole('button', { name: '审批' }).click()
  const ap = dialog(page, '审批杂费')
  await expect(ap).toContainText('运单.pdf')
  await ap.locator('#pf-password').fill(DEMO)
  expect(await axe(ap)).toEqual([])
  await ap.getByRole('button', { name: '签批审批' }).click()
  await toast(page, '会进这家单位的下一张对账单')
  await expect(row('顺达物流')).toContainText('待对账')

  // 采购生成对账单：没有来料，只有这笔运费
  await login(page, 'purchase1')
  await page.goto('/settlement')
  await page.getByRole('button', { name: '生成对账单' }).click()
  const st = dialog(page, '生成对账单')
  await st.locator('.el-select').first().click()
  await option('顺达物流').click()
  await expect(st).toContainText('甘油到华东主仓，2 托')
  await expect(st).toContainText('杂费 ¥327.00')
  expect(await axe(st)).toEqual([])
  await st.getByRole('button', { name: '生成并发给供应商' }).click()
  await toast(page, '等供应商确认')
  await row('顺达物流').getByRole('link').first().click()
  await expect(dialog(page, '对账单：')).toContainText('含税货款和杂费')
  await dialog(page, '对账单：').getByRole('button', { name: '关闭', exact: true }).click()

  // 进了对账单的不能作废，能点到那张对账单
  await page.goto('/settlement?tab=fees')
  await expect(row('顺达物流')).toContainText('已进对账单')
  await expect(row('顺达物流').getByRole('button', { name: '作废' })).toHaveCount(0)
  await row('顺达物流').getByRole('link', { name: /^ST/ }).click()
  await expect(row('顺达物流')).toContainText('凭回签单确认')
})

test('自有生产：开关、工艺路线签批、余料退库要质量确认', async ({ page }) => {
  test.setTimeout(150_000)
  const axe = async (el) => {
    await page.addScriptTag({ path: 'node_modules/axe-core/axe.min.js' })
    return el.evaluate(async (e) => (await window.axe.run(e, { runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa'] } })).violations.map((v) => `${v.id}：${v.nodes[0].target[0]}`))
  }
  const option = (text) => page.locator('.el-select-dropdown__item:visible').filter({ hasText: text })

  // 工艺路线：生产岗提交，质量安全负责人签批后生效
  await login(page, 'prod1')
  await page.goto('/formulas?tab=routing')
  const pane = page.locator('.panes')
  await pane.locator('.el-select').first().click()
  await option('FG-CRM-002').click()
  await expect(pane).toContainText('现行第')
  await pane.locator('.step').nth(1).getByLabel('过程检验上限').fill('78')
  await pane.locator('#rt-note').click()
  await pane.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '请填写变更说明')
  await pane.locator('#rt-note').fill('E2E 收紧乳化温度上限')
  expect(await axe(pane)).toEqual([])
  await pane.getByRole('button', { name: '提交签批' }).click()
  await toast(page, '已提交')
  await expect(pane.locator('.pend')).toContainText('乳化温度 70–80 ℃ → 乳化温度 70–78 ℃')
  await expect(pane.getByRole('button', { name: '提交签批' })).toHaveCount(0)

  // 从总览待办进来直接看到这一版
  await login(page, 'qso1')
  await page.goto('/')
  await page.locator('li').filter({ hasText: 'E2E 收紧乳化温度上限' }).getByRole('button', { name: '去处理' }).first().click()
  await expect(pane.locator('.pend')).toContainText('E2E 收紧乳化温度上限')
  await pane.getByRole('button', { name: '签批工艺路线' }).click()
  const rd = dialog(page, '签批工艺路线')
  await rd.locator('#rd-pwd').fill(DEMO)
  expect(await axe(rd)).toEqual([])
  await rd.getByRole('button', { name: '批准工艺路线' }).click()
  await toast(page, '工艺路线已生效')
  await expect(pane).toContainText('以前的版本')
  await expect(pane.locator('.pend')).toHaveCount(0)

  // 下一张自产单，申请退一点料，质量部门确认以后才回仓库
  await login(page, 'prod1')
  await page.goto('/production')
  await page.getByRole('button', { name: '新建生产 / 委托单' }).click()
  const mk = dialog(page, '新建生产 / 委托单')
  await mk.locator('.el-select:has(#mo-factory)').click()
  await option('自有工厂').click()
  await mk.locator('.el-select:has(#mo-fg)').click()
  await option('FG-CRM-002').click()
  await mk.locator('#mo-qty').fill('10')
  await mk.getByRole('button', { name: '保存', exact: true }).click()
  await toast(page, '已保存')
  const mo = (await api(page, '/mfg-orders')).find((m) => m.moType === 'OWN' && m.status === 'PLANNED')
  await page.goto(`/production?mo=${mo.id}`)
  const drawer = page.locator('.el-drawer')
  await expect(drawer).toContainText(mo.moNo)
  await page.goto('/production')
  const line = page.locator('.el-table__row').filter({ hasText: mo.moNo })
  await line.getByRole('button', { name: '发料' }).click()
  await page.getByRole('button', { name: '确认发料' }).click()
  await toast(page, '已按先到期先出发料')
  await line.getByRole('button', { name: '退库' }).click()
  const ret = dialog(page, '生产余料退库')
  await expect(ret).toContainText('退回要由质量部门确认')
  await ret.locator('textarea').fill('E2E 没用完')
  await ret.getByRole('button', { name: '申请退库' }).click()
  await toast(page, '已申请退库')

  await login(page, 'qa1')
  await page.goto(`/production?mo=${mo.id}`)
  const asked = drawer.locator('.el-table__row').filter({ hasText: 'E2E 没用完' }).first()
  await expect(asked).toContainText('待')
  await asked.getByRole('button', { name: '确认' }).click()
  const mr = dialog(page, '确认余料能不能退回仓库')
  await mr.locator('#mr-pwd').fill(DEMO)
  expect(await axe(mr)).toEqual([])
  await mr.getByRole('button', { name: '确认退回仓库' }).click()
  await toast(page, '余料已退回仓库')
  await expect(asked).toContainText('qa1')

  // 有没完工的自产工单，不能关闭自有生产
  await login(page, 'admin', 'Admin@123456')
  await page.goto('/production')
  await page.getByRole('button', { name: '自有生产：已打开' }).click()
  const sw = dialog(page, '关闭自有生产')
  await expect(sw).toContainText('张自产工单没有完工')
  await expect(sw.getByRole('button', { name: '关闭自有生产' })).toBeDisabled()
  expect(await axe(sw)).toEqual([])
})
