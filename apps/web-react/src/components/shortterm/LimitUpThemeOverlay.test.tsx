// @vitest-environment jsdom

import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchShortTermCatchUp, fetchShortTermLimitBoardContext, fetchShortTermLimitUpBoard, fetchShortTermLimitUpIndustry, fetchShortTermMarketBreadth, fetchShortTermMarketFundDirection, fetchStockIntraday } from '../../api/client'
import { LimitUpBoardPanel } from './LimitUpBoardPanel'
import { fetchMarketThemes } from '../../api/marketThemes'
import type { ShortTermLimitUpBoardSnapshot, ShortTermLimitUpStock } from '../../types'

vi.mock('../../api/marketThemes', () => ({ fetchMarketThemes: vi.fn(), fetchMarketThemeDetail: vi.fn() }))

vi.mock('../../api/client', () => ({
  fetchShortTermLimitBoardContext: vi.fn(),
  fetchShortTermLimitUpBoard: vi.fn(), fetchShortTermMarketBreadth: vi.fn(), fetchShortTermLimitUpIndustry: vi.fn(),
  fetchShortTermCatchUp: vi.fn(), fetchShortTermCatchUpFollowUp: vi.fn(), fetchStockDaily: vi.fn(), fetchStockIntraday: vi.fn(),
  fetchShortTermMarketFundDirection: vi.fn()
}))

const sealed: ShortTermLimitUpStock = {
  symbol: '600001', name: '封板样本', industry: '半导体', latestPrice: 11, changePercent: 10,
  amount: 100000000, turnoverRate: 2, consecutiveBoards: 2, statDays: 2, statBoards: 2,
  sealFunds: 20000000, firstSealTime: '09:35:00', lastSealTime: '09:35:00', sealBreakCount: 0
}
const board: ShortTermLimitUpBoardSnapshot = {
  tradeDate: '2026-10-08', fetchedAt: '2026-10-08T07:00:00Z', available: true, unavailableReason: null,
  stocks: [sealed], brokenBoardAvailable: true, brokenStocks: [],
  industryStats: [{ industry: '半导体', limitUpCount: 1, maxConsecutiveBoards: 2, totalAmount: 100000000, leaders: ['封板样本'] }],
  sentiment: { limitUpCount: 1, brokenCount: 0, limitDownCount: 0, sealBreakRatioPercent: 0,
    maxConsecutiveBoards: 2, boards2PlusCount: 1, boards3PlusCount: 0, sealedBeforeTenCount: 1,
    sealedMorningCount: 0, sealedAfternoonCount: 0, sealedTailCount: 0, earlySealSharePercent: 100,
    tone: '中性震荡', explanation: '测试快照' }, marketTurnover: null, dataGaps: []
}
describe('Limit-up theme detail', () => {
  let host: HTMLDivElement
  let root: Root
  beforeEach(() => {
    ;(globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
    vi.resetAllMocks()
    vi.mocked(fetchMarketThemes).mockResolvedValue({ tradeDate: null, fetchedAt: "2026-10-26T07:00:00Z", status: "UNAVAILABLE", source: "东方财富概念板块", totalConceptCount: 0, excludedStructuralCount: 0, validQuoteCount: 0, themes: [], dataGaps: ["题材源暂不可用"] })
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue(board)
    vi.mocked(fetchShortTermLimitBoardContext).mockResolvedValue({ tradeDate: board.tradeDate, source: '', sourceUrl: '', up: Object.fromEntries(
      Array.from({ length: 4 }, (_, i) => [String(600000 + i), {
        primaryTheme: '国产算力', topics: ['算力租赁'], reason: '拟收购算力资产',
        themeSource: '复盘题材表', themeSourceUrl: 'https://example.com/themes',
        source: '当日解读', sourceUrl: 'https://example.com/review'
      }])
    ), down: {} })
    vi.mocked(fetchShortTermMarketBreadth).mockResolvedValue(null as never)
    vi.mocked(fetchShortTermMarketFundDirection).mockResolvedValue({
      topInflows: [], topOutflows: [], coveredIndustryCount: 0, expectedIndustryCount: 0,
      coverageRatio: null, tradeDate: null, fetchedAt: null, sourceName: '行业资金流未返回', dataGaps: []
    })
    vi.mocked(fetchShortTermLimitUpIndustry).mockResolvedValue({
      tradeDate: board.tradeDate, industry: '半导体', fetchedAt: board.fetchedAt,
      limitUpCount: 1, limitUpStocks: [sealed], risingStocks: [], risingAvailable: true,
      dataGaps: [], quoteSource: null,
    })
    host = document.createElement('div'); document.body.append(host); root = createRoot(host)
    vi.spyOn(window, 'requestAnimationFrame').mockImplementation(callback => { callback(0); return 1 })
    vi.spyOn(window, 'cancelAnimationFrame').mockImplementation(() => undefined)
  })
  afterEach(() => {
    act(() => root.unmount()); host.remove()
    delete (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })
  async function openBoard() {
    await act(async () => { root.render(<LimitUpBoardPanel />) })
    const themeView = Array.from(host.querySelectorAll('button')).find(button => button.textContent === '题材涨停')
    expect(themeView).toBeDefined()
    await act(async () => { themeView?.click() })
  }
  async function openTheme() {
    await openBoard()
    const button = document.querySelector<HTMLButtonElement>('section[aria-label="涨停题材卡片"] button')
    expect(button).not.toBeNull()
    await act(async () => { button?.focus(); button?.click() })
  }
  function topDialog() {
    const dialogs = document.querySelectorAll<HTMLElement>('[role="dialog"]')
    return dialogs[dialogs.length - 1]
  }

  it('copies the name and zero-prefixed code independently without opening a stock chart', async () => {
    const writeText = vi.fn<(value: string) => Promise<void>>().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    const stock = { ...sealed, symbol: '000716', name: '黑芝麻' }
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks: [stock] })
    await openTheme()
    const dialog = topDialog()
    const identity = dialog.querySelector<HTMLTableCellElement>('table[aria-label="已涨停股票"] tbody td')!
    const name = identity.querySelector<HTMLButtonElement>(`button[aria-label="复制股票名称${stock.name}"]`)!
    const code = identity.querySelector<HTMLButtonElement>(`button[aria-label="复制股票代码${stock.symbol}"]`)!
    const chart = identity.querySelector<HTMLButtonElement>(`button[aria-label="查看${stock.name}分时和日线"]`)!
    expect(Array.from(identity.querySelectorAll('button'))).toEqual([name, code, chart])
    expect(name?.textContent).toContain(stock.name)
    expect(code?.textContent).toContain(stock.symbol)
    expect(chart?.textContent).toContain('分时 / 日线')

    await act(async () => { name.click() })
    expect(writeText).toHaveBeenNthCalledWith(1, '黑芝麻')
    expect(dialog.querySelector('[role="status"]')?.textContent).toBe('已复制名称 黑芝麻')
    await act(async () => { code.click() })
    expect(writeText).toHaveBeenNthCalledWith(2, '000716')
    expect(dialog.querySelector('[role="status"]')?.textContent).toBe('已复制代码 000716')

    writeText.mockRejectedValueOnce(new Error('Clipboard write denied'))
    await act(async () => { code.click() })
    expect(dialog.querySelector('[role="status"]')?.textContent).toContain('复制失败')
    expect(writeText).toHaveBeenCalledTimes(3)
    expect(fetchStockIntraday).not.toHaveBeenCalled()
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog()).toBe(dialog)
  })

  it('counts food and drink under one consumer theme and shows only reasons and sources in its detail', async () => {
    const stocks = [
      { ...sealed, symbol: '000716', name: '黑芝麻', industry: '休闲食品' },
      { ...sealed, symbol: '603711', name: '香飘飘', industry: '饮料乳品' },
      { ...sealed, symbol: '001318', name: '阳光乳业', industry: '饮料乳品' },
      { ...sealed, symbol: '600156', name: '华升股份', industry: '纺织制造' }
    ]
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks })
    vi.mocked(fetchShortTermLimitBoardContext).mockResolvedValue({
      tradeDate: board.tradeDate, source: '交易日复盘', sourceUrl: 'https://example.com/daily', down: {}, up: {
        '000716': { primaryTheme: '大消费', topics: ['黑色食养', '广西国资'], reason: '当日复盘提及糊类食品销售。' },
        '603711': { primaryTheme: '饮料', topics: ['零食量贩'], reason: '当日复盘提及冲泡奶茶业务。' },
        '001318': { topics: ['低温乳制品', '送奶上户'], reason: null },
        '600156': { primaryTheme: '国产算力', topics: ['拟收购易信科技', '麻纺'], reason: '当日复盘提及拟收购的算力资产。' }
      }
    })
    await openBoard()
    const cards = Array.from(host.querySelectorAll<HTMLButtonElement>('section[aria-label="涨停题材卡片"] button[aria-label$="涨停明细"]'))
    expect(cards.map(card => card.getAttribute('aria-label'))).toEqual(['查看大消费涨停明细', '查看国产算力涨停明细'])
    expect(cards[0].textContent).toContain('涨停 3 家')
    expect(cards[1].textContent).toContain('华升股份')
    await act(async () => { cards[0].click() })
    const rows = Array.from(topDialog().querySelectorAll<HTMLTableRowElement>('table[aria-label="已涨停股票"] tbody tr'))
    expect(rows).toHaveLength(3)
    rows.forEach((row, i) => expect(row.cells[0].textContent).toContain(stocks[i].name))
    expect(rows[0].cells[1].textContent).toContain('当日复盘提及糊类食品销售。')
    expect(rows[1].cells[1].textContent).toContain('当日复盘提及冲泡奶茶业务。')
    expect(rows[2].cells[1].textContent).toContain('暂无当日原因说明')
    expect(rows[2].cells[1].querySelector('a[href="https://example.com/daily"]')?.textContent).toBe('交易日复盘')
    expect(topDialog().textContent).not.toMatch(/黑色食养|广西国资|饮料|零食量贩|低温乳制品|送奶上户/)
    await act(async () => { topDialog().querySelector<HTMLButtonElement>('button[aria-label="关闭详情"]')!.click() })
    const ladderButton = Array.from(host.querySelectorAll('button')).find(button => button.textContent === '龙榜')!
    await act(async () => { ladderButton.click() })
    const ladder = host.querySelector('section[aria-label="龙榜"]')!
    const entries = Array.from(ladder.querySelectorAll('li'))
    entries.slice(0, 3).forEach((entry, index) => {
      expect(entry.textContent).toContain(stocks[index].name)
      expect(entry.textContent).toContain('大消费')
    })
    expect(ladder.textContent).not.toMatch(/黑色食养|广西国资|饮料|零食量贩|低温乳制品|送奶上户|休闲食品|纺织制造/)
    expect(entries[3].textContent).toContain('国产算力')
  })

  it('opens all theme stocks from a three-stock card preview and preserves full seal details', async () => {
    const stocks = Array.from({ length: 4 }, (_, index) => ({
      ...sealed, symbol: `60000${index}`, name: `行业样本${index}`,
      consecutiveBoards: 4 - index, statDays: 5, statBoards: 4,
      lastSealTime: '14:15:00', sealBreakCount: 2,
    }))
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks, industryStats: [] })
    await openBoard()

    const card = host.querySelector<HTMLButtonElement>('button[aria-label="查看国产算力涨停明细"]')
    expect(card).not.toBeNull()
    expect(card?.textContent).toContain('涨停 4 家')
    expect(card?.textContent).toContain('行业样本2')
    expect(card?.textContent).not.toContain('行业样本3')
    expect(host.textContent).not.toContain('查看看板')
    expect(document.querySelector('[role="dialog"]')).toBeNull()
    expect(host.querySelector('table')).toBeNull()
    await act(async () => { card?.focus(); card?.click() })

    const table = topDialog().querySelector<HTMLTableElement>('table[aria-label="已涨停股票"]')!
    expect(Array.from(table.querySelectorAll('thead th'), header => header.textContent))
      .toEqual(['名称 / 代码', '当日复盘依据', '行情与封板'])
    const rows = Array.from(table.tBodies[0].rows)
    expect(rows).toHaveLength(stocks.length)
    rows.forEach((row, index) => {
      expect(row.cells).toHaveLength(3)
      const [identity, evidence, metrics] = Array.from(row.cells)
      expect(identity.textContent).toContain(stocks[index].name)
      expect(identity.textContent).toContain(stocks[index].symbol)
      expect(identity.querySelector(`button[aria-label="查看${stocks[index].name}分时和日线"]`)).not.toBeNull()
      expect(evidence.textContent).toContain('拟收购算力资产')
      expect(evidence.querySelector('a[href="https://example.com/review"]')).not.toBeNull()
      const definitions = Object.fromEntries(Array.from(metrics.querySelectorAll('dl dt'), term =>
        [term.textContent, term.nextElementSibling?.textContent]))
      expect(definitions).toEqual({
        现价: '11.00 元/股', 涨幅: '+10.00%', 成交额: '1.00 亿', 换手率: '2.00%',
        连板: '5天4板', 首次封板: '09:35', 末次封板: '14:15', 炸板次数: '2 次', 封板资金: '0.20 亿'
      })
    })
    expect(table.querySelector('button[aria-label$="为观察锚点"]')).toBeNull()

    const back = Array.from(topDialog().querySelectorAll('button')).find(button => button.textContent?.includes('返回涨停看板'))
    await act(async () => { back?.click() })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(document.activeElement).toBe(card)
    expect(host.querySelector('table')).toBeNull()
  })

  it('shows the sealed snapshot without the removed rising and saved-feedback modules or a detail request', async () => {
    await openTheme()

    expect(fetchShortTermLimitUpIndustry).not.toHaveBeenCalled()
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog().textContent).toContain('国产算力 · 涨停明细')
    expect(topDialog().textContent).toContain('已涨停 · 1 家')
    expect(topDialog().textContent).not.toContain('未涨停上涨股')
    expect(topDialog().textContent).not.toContain('首次留样与隔日价格反馈')
    expect(topDialog().textContent).not.toMatch(/关联补涨观察|已封板锚点|供应商共同板块|刷新关联观察/)
    expect(topDialog().querySelector('section[aria-label="关联补涨观察"]')).toBeNull()
    expect(topDialog().querySelector('select')).toBeNull()
    expect(fetchShortTermCatchUp).not.toHaveBeenCalled()
    expect(topDialog().querySelectorAll('tbody tr')).toHaveLength(1)
    expect(topDialog().textContent).toContain('600001')
    expect(topDialog().textContent).toContain('拟收购算力资产')
    expect(topDialog().querySelector('a[href="https://example.com/themes"]')?.textContent).toBe('复盘题材表')
    const reviewLinks = topDialog().querySelectorAll('a[href="https://example.com/review"]')
    expect(reviewLinks).toHaveLength(1)
    expect(reviewLinks[0].textContent).toBe('当日解读')
  })

  it('keeps the complete selected snapshot including theme members from different industries', async () => {
    const stocks = [sealed, {
      ...sealed, symbol: '600002', name: '纺织样本', industry: ' 纺织制造 ',
    }]
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks, industryStats: [] })
    await openTheme()

    const table = topDialog().querySelector('table[aria-label="已涨停股票"]')
    expect(table?.querySelectorAll('tbody tr')).toHaveLength(2)
    expect(table?.textContent).toContain('纺织样本')
    expect(topDialog().textContent).toContain('已涨停 · 2 家')
    expect(topDialog().textContent).toContain('涨停快照 2026-10-08 15:00:00')
    expect(fetchShortTermLimitUpIndustry).not.toHaveBeenCalled()
  })

  it('opens a selected theme member’s full dated review from its chart button', async () => {
    const second = { ...sealed, symbol: '600002', name: '第二只股票' }
    const fullReason = '公司披露新增订单。\n\n公告第二段列明订单金额与执行期限。'
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks: [sealed, second] })
    vi.mocked(fetchShortTermLimitBoardContext).mockResolvedValue({
      tradeDate: board.tradeDate, source: '复盘来源', sourceUrl: 'https://example.com/review', down: {}, up: {
        [sealed.symbol]: { primaryTheme: '国产算力', topics: [], reason: '第一只股票的原因' },
        [second.symbol]: { primaryTheme: '国产算力', topics: [], reason: '公司披露新增订单。', fullReason }
      }
    })
    vi.mocked(fetchStockIntraday).mockResolvedValue({
      symbol: second.symbol, tradeDate: board.tradeDate, fetchedAt: board.fetchedAt,
      source: '分时行情', volumeUnit: '手', points: []
    })
    await openTheme()
    const themeDialog = topDialog()
    expect(themeDialog.textContent).not.toContain('公告第二段')
    const trigger = themeDialog.querySelector<HTMLButtonElement>('button[aria-label="查看第二只股票分时和日线"]')!
    await act(async () => { trigger.click() })
    const chart = topDialog()
    expect(chart).not.toBe(themeDialog)
    expect(chart.querySelector('section[aria-label="分时行情"]')).not.toBeNull()
    const review = Array.from(chart.querySelectorAll('button')).find(button => button.textContent === '复盘原因')!
    await act(async () => { review.click() })
    expect(chart.textContent).toContain(second.name)
    expect(chart.textContent).toContain(board.tradeDate)
    expect(chart.textContent).toContain('国产算力')
    expect(chart.textContent).toContain(fullReason)
    expect(chart.textContent).not.toContain('第一只股票的原因')
    expect(chart.querySelector('section[aria-label="复盘原因"] a')).toBeNull()
    await act(async () => { chart.querySelector<HTMLButtonElement>('button[aria-label="关闭详情"]')!.click() })
    expect(topDialog()).toBe(themeDialog)
    expect(fetchShortTermCatchUp).not.toHaveBeenCalled()
  })

  it('returns to the existing board without reloading it when the third-level detail closes', async () => {
    await openTheme()
    const back = Array.from(topDialog().querySelectorAll('button')).find(b => b.textContent?.includes('返回涨停看板'))
    await act(async () => { back?.click() })

    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(host.textContent).toContain('涨停明细')
    expect(fetchShortTermLimitUpBoard).toHaveBeenCalledTimes(1)
  })

  it('opens theme details after closing market sentiment without reloading the home board', async () => {
    await openBoard()
    const marketButton = Array.from(host.querySelectorAll('button'))
      .find(button => button.textContent === '市场情绪与行业分布')
    expect(marketButton).toBeDefined()
    await act(async () => { marketButton!.focus(); marketButton!.click() })
    expect(topDialog().textContent).toContain('最新可用涨跌数据')
    await act(async () => { topDialog().querySelector<HTMLButtonElement>('button[aria-label="关闭详情"]')!.click() })

    const themeCard = host.querySelector<HTMLButtonElement>('button[aria-label="查看国产算力涨停明细"]')!
    await act(async () => { themeCard.focus(); themeCard.click() })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog().textContent).toContain('国产算力 · 涨停明细')
    expect(topDialog().textContent).not.toContain('最新可用涨跌数据')
    expect(fetchShortTermLimitUpBoard).toHaveBeenCalledTimes(1)
  })

  it('Escape closes the theme layer and restores focus to its homepage card', async () => {
    await openTheme()
    await act(async () => { topDialog().dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', bubbles: true, cancelable: true
    })) })

    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(host.textContent).toContain('涨停明细')
    expect(document.body.style.overflow).not.toBe('hidden')
    expect(document.activeElement?.getAttribute('aria-label')).toBe('查看国产算力涨停明细')
  })

  it('an immediate Escape before focus transfers still closes only the theme layer', async () => {
    vi.mocked(window.requestAnimationFrame).mockImplementation(() => 1)
    await openTheme()
    expect(document.activeElement?.getAttribute('aria-label')).toBe('查看国产算力涨停明细')
    await act(async () => { document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', bubbles: true, cancelable: true
    })) })

    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(host.textContent).toContain('市场情绪与行业分布')
    expect(host.textContent).toContain('涨停明细')
    expect(document.activeElement?.getAttribute('aria-label')).toBe('查看国产算力涨停明细')
  })
})
