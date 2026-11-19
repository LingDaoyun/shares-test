// @vitest-environment jsdom

import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchShortTermCatchUp, fetchShortTermLimitUpBoard, fetchShortTermLimitUpIndustry, fetchShortTermMarketBreadth, fetchShortTermMarketFundDirection, fetchStockDaily, fetchStockIntraday } from '../../api/client'
import { LimitUpBoardPanel } from './LimitUpBoardPanel'
import { fetchMarketThemes } from '../../api/marketThemes'
import type { ShortTermLimitUpBoardSnapshot, ShortTermLimitUpStock } from '../../types'

vi.mock('../../api/marketThemes', () => ({ fetchMarketThemes: vi.fn(), fetchMarketThemeDetail: vi.fn() }))

vi.mock('../../api/client', () => ({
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
describe('Limit-up industry third-level detail', () => {
  let host: HTMLDivElement
  let root: Root
  beforeEach(() => {
    ;(globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
    vi.resetAllMocks()
    vi.mocked(fetchMarketThemes).mockResolvedValue({ tradeDate: null, fetchedAt: "2026-10-26T07:00:00Z", status: "UNAVAILABLE", source: "东方财富概念板块", totalConceptCount: 0, excludedStructuralCount: 0, validQuoteCount: 0, themes: [], dataGaps: ["题材源暂不可用"] })
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue(board)
    vi.mocked(fetchStockDaily).mockResolvedValue({ symbol: sealed.symbol, adjustMode: 'QFQ', volumeUnit: '手',
      source: '日线来源', fetchedAt: board.fetchedAt,
      bars: [{ tradeDate: board.tradeDate, open: 10, close: 11, high: 11, low: 10, volume: 1000 }] })
    vi.mocked(fetchStockIntraday).mockResolvedValue({ symbol: sealed.symbol, tradeDate: board.tradeDate,
      source: '分时来源', volumeUnit: '手', fetchedAt: board.fetchedAt,
      points: [{ minute: '2026-10-08T14:59:00', price: 11, averagePrice: 10.5, volume: 100, amount: 110000 }] })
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
  })
  async function openBoard() {
    await act(async () => { root.render(<LimitUpBoardPanel />) })
    await act(async () => { Array.from(host.querySelectorAll("button")).find(button => button.textContent === "行业")?.click() })
  }
  async function openIndustry() {
    await openBoard()
    const button = document.querySelector<HTMLButtonElement>('section[aria-label="涨停行业卡片"] button')
    expect(button).not.toBeNull()
    await act(async () => { button?.focus(); button?.click() })
  }
  function topDialog() {
    const dialogs = document.querySelectorAll<HTMLElement>('[role="dialog"]')
    return dialogs[dialogs.length - 1]
  }

  it('opens a homepage stock directly on daily charts and switches tabs without opening industry details', async () => {
    await openBoard()
    expect(fetchStockDaily).not.toHaveBeenCalled()
    const stockButton = host.querySelector<HTMLButtonElement>('button[aria-label="查看封板样本行情"]')
    expect(stockButton).not.toBeNull()
    expect(stockButton!.parentElement?.closest('button')).toBeNull()
    await act(async () => { stockButton!.focus(); stockButton!.click() })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog().textContent).toContain('封板样本 · 600001')
    expect(topDialog().textContent).not.toContain('半导体 · 涨停明细')
    expect(fetchStockDaily).toHaveBeenCalledExactlyOnceWith('600001')
    expect(fetchStockIntraday).not.toHaveBeenCalled()
    const tabs = topDialog().querySelectorAll<HTMLButtonElement>('[role="tab"]')
    expect(Array.from(tabs, tab => tab.textContent)).toEqual(['日K', '分时'])
    expect(tabs[0].getAttribute('aria-selected')).toBe('true')
    await act(async () => { tabs[1].click() })
    expect(fetchStockIntraday).toHaveBeenCalledExactlyOnceWith('600001')
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    await act(async () => { topDialog().dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })) })
    expect(document.querySelector('[role="dialog"]')).toBeNull()
    expect(document.activeElement).toBe(stockButton)
    expect(fetchShortTermLimitUpBoard).toHaveBeenCalledTimes(1)
  })

  it('opens charts from the industry stock name and returns to that industry when closed', async () => {
    await openIndustry()
    const industryDialog = topDialog()
    const stockButton = industryDialog.querySelector<HTMLButtonElement>('button[aria-label="查看封板样本行情"]')
    expect(stockButton).not.toBeNull()
    await act(async () => { stockButton!.focus(); stockButton!.click() })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(2)
    expect(fetchStockDaily).toHaveBeenCalledExactlyOnceWith('600001')
    expect(topDialog().querySelector('[role="tab"][aria-selected="true"]')?.textContent).toBe('日K')
    await act(async () => { topDialog().dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })) })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog()).toBe(industryDialog)
    expect(document.activeElement).toBe(stockButton)
    expect(document.body.style.overflow).toBe('hidden')
  })

  it('groups media subindustries together while requesting the anchor with its original source industry', async () => {
    const stocks = [
      { ...sealed, name: '影视样本', industry: '影视院线' },
      { ...sealed, symbol: '600002', name: '游戏样本', industry: '游戏Ⅱ' },
      { ...sealed, symbol: '600003', name: '电视样本', industry: ' 电视广播 ' },
      { ...sealed, symbol: '600004', name: '北巴传媒', industry: '汽车服务' },
    ]
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks })
    vi.mocked(fetchShortTermCatchUp).mockReturnValue(new Promise(() => {}))
    await openBoard()
    const mediaButton = host.querySelector<HTMLButtonElement>('button[aria-label="查看传媒涨停明细"]')
    expect(mediaButton).not.toBeNull()
    expect(mediaButton!.closest('article')?.textContent).toContain('涨停 3 家')
    expect(host.querySelector('button[aria-label="查看汽车服务涨停明细"]')?.closest('article')?.textContent).toContain('北巴传媒')
    expect(host.querySelector('button[aria-label="查看游戏Ⅱ涨停明细"]')).toBeNull()
    await act(async () => { mediaButton!.click() })
    expect(topDialog().querySelectorAll('tbody tr')).toHaveLength(3)
    expect(topDialog().textContent).not.toContain('北巴传媒')
    await act(async () => { topDialog().querySelector<HTMLButtonElement>('button[aria-label="设游戏样本为观察锚点"]')!.click() })
    expect(fetchShortTermCatchUp).toHaveBeenCalledWith('游戏Ⅱ', board.tradeDate, '600002', undefined)
  })

  it('closes only the stock chart on Escape before its focus transfer completes', async () => {
    await openIndustry()
    const industryDialog = topDialog()
    vi.mocked(window.requestAnimationFrame).mockImplementation(() => 1)
    const stockButton = industryDialog.querySelector<HTMLButtonElement>('button[aria-label="查看封板样本行情"]')!
    await act(async () => { stockButton.focus(); stockButton.click() })
    await act(async () => { stockButton.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })) })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog()).toBe(industryDialog)
    expect(document.activeElement).toBe(stockButton)
  })

  it('opens all industry stocks from a three-stock card preview and preserves full seal details', async () => {
    const stocks = Array.from({ length: 4 }, (_, index) => ({
      ...sealed, symbol: `60000${index}`, name: `行业样本${index}`,
      consecutiveBoards: 4 - index, statDays: 5, statBoards: 4,
      lastSealTime: '14:15:00', sealBreakCount: 2,
    }))
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks, industryStats: [] })
    await openBoard()

    const card = host.querySelector<HTMLButtonElement>('button[aria-label="查看半导体涨停明细"]')
    expect(card).not.toBeNull()
    expect(card?.closest('article')?.textContent).toContain('涨停 4 家')
    expect(card?.closest('article')?.textContent).toContain('行业样本2')
    expect(card?.closest('article')?.textContent).not.toContain('行业样本3')
    expect(host.textContent).not.toContain('查看看板')
    expect(document.querySelector('[role="dialog"]')).toBeNull()
    expect(host.querySelector('table')).toBeNull()
    await act(async () => { card?.focus(); card?.click() })

    const table = topDialog().querySelector('table[aria-label="已涨停股票"]')
    expect(Array.from(table!.querySelectorAll('tbody tr')).map(row => row.querySelector('td')?.textContent))
      .toEqual(stocks.map(stock => `${stock.name}${stock.symbol}`))
    expect(table?.textContent).toContain('5天4板')
    expect(table?.textContent).toContain('末次封板')
    expect(table?.textContent).toContain('14:15')
    expect(table?.textContent).toContain('炸板次数')
    expect(table?.textContent).toContain('2 次')
    expect(table?.textContent).toContain('封板资金')
    expect(table?.textContent).toContain('0.20 亿')
    expect(table?.querySelector('button[aria-label="查看行业样本0分时和日线"]')).not.toBeNull()

    const back = Array.from(topDialog().querySelectorAll('button')).find(button => button.textContent?.includes('返回涨停看板'))
    await act(async () => { back?.click() })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(document.activeElement).toBe(card)
    expect(host.querySelector('table')).toBeNull()
  })

  it('shows the sealed snapshot without the removed rising and saved-feedback modules or a detail request', async () => {
    await openIndustry()

    expect(fetchShortTermLimitUpIndustry).not.toHaveBeenCalled()
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog().textContent).toContain('半导体 · 涨停明细')
    expect(topDialog().textContent).toContain('已涨停 · 1 家')
    expect(topDialog().textContent).not.toContain('未涨停上涨股')
    expect(topDialog().textContent).not.toContain('首次留样与隔日价格反馈')
    expect(topDialog().textContent).toContain('关联补涨观察')
    expect(topDialog().querySelectorAll('tbody tr')).toHaveLength(1)
    expect(topDialog().textContent).toContain('600001')
  })

  it('keeps the complete selected snapshot including normalized industry members', async () => {
    const stocks = [sealed, {
      ...sealed, symbol: '600002', name: '空格行业样本', industry: ' 半导体 ',
    }]
    vi.mocked(fetchShortTermLimitUpBoard).mockResolvedValue({ ...board, stocks, industryStats: [] })
    await openIndustry()

    const table = topDialog().querySelector('table[aria-label="已涨停股票"]')
    expect(table?.querySelectorAll('tbody tr')).toHaveLength(2)
    expect(table?.textContent).toContain('空格行业样本')
    expect(topDialog().textContent).toContain('已涨停 · 2 家')
    expect(topDialog().textContent).toContain('涨停快照 2026-10-08 15:00:00')
    expect(fetchShortTermLimitUpIndustry).not.toHaveBeenCalled()
  })

  it('selects a sealed row as the observation anchor while leaving its common board explicit', async () => {
    vi.mocked(fetchShortTermCatchUp).mockImplementation(async (industry, tradeDate, leaderSymbol) => ({
      industry, tradeDate, leaderSymbol, leader: sealed, boardCode: null, boardName: null,
      fetchedAt: board.fetchedAt, marketTimestamp: null, status: 'SELECT_BOARD',
      relatedBoards: [{ code: 'BK1001', name: '核实板块' }], quoteSource: null,
      expectedMemberCount: 0, fetchedMemberCount: 0, validQuoteCount: 0, historyValidCount: 0,
      historyCoveragePercent: null, risingCount: null, sealedCount: null, eligibleCandidateCount: 0,
      displayedCount: 0, truncatedCount: 0, historyDates: [], nextTradingDate: null,
      candidates: [], evidence: [], contraryEvidence: [], dataGaps: []
    }))
    await openIndustry()
    expect(fetchShortTermCatchUp).not.toHaveBeenCalled()
    const anchorButton = topDialog().querySelector<HTMLButtonElement>('button[aria-label="设封板样本为观察锚点"]')!
    await act(async () => { anchorButton.click() })
    expect(fetchShortTermCatchUp).toHaveBeenLastCalledWith('半导体', board.tradeDate, sealed.symbol, undefined)
    expect(topDialog().querySelector<HTMLSelectElement>('select[aria-label="已封板锚点"]')?.value).toBe(sealed.symbol)
    expect(topDialog().querySelector<HTMLSelectElement>('select[aria-label="供应商共同板块"]')?.value).toBe('')
    expect(topDialog().querySelector('button[aria-label="查看封板样本分时和日线"]')).not.toBeNull()
    const anchorSelect = topDialog().querySelector<HTMLSelectElement>('select[aria-label="已封板锚点"]')!
    await act(async () => {
      anchorSelect.focus(); anchorSelect.value = ''
      anchorSelect.dispatchEvent(new Event('change', { bubbles: true }))
    })
    const currentSelect = topDialog().querySelector<HTMLSelectElement>('select[aria-label="已封板锚点"]')!
    expect(currentSelect.value).toBe('')
    expect(document.activeElement).toBe(currentSelect)
    await act(async () => { currentSelect.dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', bubbles: true, cancelable: true
    })) })
    expect(document.querySelector('[role="dialog"]')).toBeNull()
  })

  it('returns to the existing board without reloading it when the third-level detail closes', async () => {
    await openIndustry()
    const back = Array.from(topDialog().querySelectorAll('button')).find(b => b.textContent?.includes('返回涨停看板'))
    await act(async () => { back?.click() })

    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(host.textContent).toContain('涨停明细')
    expect(fetchShortTermLimitUpBoard).toHaveBeenCalledTimes(1)
  })

  it('opens industry details after closing market sentiment without reloading the home board', async () => {
    await openBoard()
    const marketButton = Array.from(host.querySelectorAll('button'))
      .find(button => button.textContent === '市场情绪与行业分布')
    expect(marketButton).toBeDefined()
    await act(async () => { marketButton!.focus(); marketButton!.click() })
    expect(topDialog().textContent).toContain('最新可用涨跌数据')
    await act(async () => { topDialog().querySelector<HTMLButtonElement>('button[aria-label="关闭详情"]')!.click() })

    const industryCard = host.querySelector<HTMLButtonElement>('button[aria-label="查看半导体涨停明细"]')!
    await act(async () => { industryCard.focus(); industryCard.click() })
    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(topDialog().textContent).toContain('半导体 · 涨停明细')
    expect(topDialog().textContent).not.toContain('最新可用涨跌数据')
    expect(fetchShortTermLimitUpBoard).toHaveBeenCalledTimes(1)
  })

  it('Escape closes the industry layer and restores focus to its homepage card', async () => {
    await openIndustry()
    await act(async () => { topDialog().dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', bubbles: true, cancelable: true
    })) })

    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(host.textContent).toContain('涨停明细')
    expect(document.body.style.overflow).not.toBe('hidden')
    expect(document.activeElement?.getAttribute('aria-label')).toBe('查看半导体涨停明细')
  })

  it('an immediate Escape before focus transfers still closes only the industry layer', async () => {
    vi.mocked(window.requestAnimationFrame).mockImplementation(() => 1)
    await openIndustry()
    expect(document.activeElement?.getAttribute('aria-label')).toBe('查看半导体涨停明细')
    await act(async () => { document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', bubbles: true, cancelable: true
    })) })

    expect(document.querySelectorAll('[role="dialog"]')).toHaveLength(0)
    expect(host.textContent).toContain('市场情绪与行业分布')
    expect(host.textContent).toContain('涨停明细')
    expect(document.activeElement?.getAttribute('aria-label')).toBe('查看半导体涨停明细')
  })
})
