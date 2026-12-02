// @vitest-environment jsdom
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import type { ShortTermLimitUpBoardSnapshot, ShortTermMarketBreadth } from '../../types'
import { LimitUpBoardDetail, LimitUpThemeCards } from './LimitUpBoardPanel'

const snapshot: ShortTermLimitUpBoardSnapshot = {
  tradeDate: '2026-08-21',
  fetchedAt: '2026-08-21T15:26:00Z',
  available: true,
  unavailableReason: null,
  stocks: [
    {
      symbol: '000017',
      name: '深中华A',
      industry: '饰品',
      latestPrice: 7.11,
      changePercent: 10.06,
      amount: 294182288,
      turnoverRate: 9.43,
      consecutiveBoards: 2,
      statDays: 2,
      statBoards: 2,
      sealFunds: 39809601,
      firstSealTime: '09:25:00',
      lastSealTime: '09:39:09',
      sealBreakCount: 1
    },
    {
      symbol: '002209',
      name: '达 意 隆',
      industry: '专用设备',
      latestPrice: 13.16,
      changePercent: 10.03,
      amount: 206290574,
      turnoverRate: 9.94,
      consecutiveBoards: 1,
      statDays: 1,
      statBoards: 1,
      sealFunds: 23922248,
      firstSealTime: '09:25:00',
      lastSealTime: '09:42:36',
      sealBreakCount: 0
    }
  ],
  brokenBoardAvailable: true,
  brokenStocks: [],
  industryStats: [
    {
      industry: '饰品',
      limitUpCount: 1,
      maxConsecutiveBoards: 2,
      totalAmount: 294182288,
      leaders: ['深中华A']
    },
    {
      industry: '专用设备',
      limitUpCount: 1,
      maxConsecutiveBoards: 1,
      totalAmount: 206290574,
      leaders: ['达 意 隆']
    }
  ],
  sentiment: {
    limitUpCount: 2,
    brokenCount: 1,
    limitDownCount: 0,
    sealBreakRatioPercent: 33.33,
    maxConsecutiveBoards: 2,
    boards2PlusCount: 1,
    boards3PlusCount: 0,
    sealedBeforeTenCount: 2,
    sealedMorningCount: 0,
    sealedAfternoonCount: 0,
    sealedTailCount: 0,
    earlySealSharePercent: 100,
    tone: '情绪冰点',
    explanation: '涨停 2 家，炸板 1 家（炸板率 33.33%），最高 2 连板。'
  },
  marketTurnover: {
    tradeDate: '2026-08-21',
    todayVolumeHands: 990849782,
    previousVolumeHands: 1103204190,
    volumeChangePercent: -10.18,
    todayAmountYuan: 1879264405345,
    label: '显著缩量',
    explanation: '上证指数+深证综指成交量 2026-08-21 合计 990849782 手，前一日 1103204190 手。'
  },
  dataGaps: []
}

const breadth: ShortTermMarketBreadth = {
  tradeDate: '2026-08-21', fetchedAt: '2026-08-21T15:26:00Z',
  advancing: 2500, declining: 3000, unchanged: 50, excludedCount: 10,
  totalCount: 5560, source: '东方财富行情'
}

describe('Market breadth timing', () => {
  it('shows an unavailable intraday volume comparison without inventing contraction', () => {
    const html = renderToStaticMarkup(<LimitUpBoardDetail snapshot={{ ...snapshot,
      marketTurnover: { ...snapshot.marketTurnover!, label: '盘中暂不可比', todayVolumeHands: null,
        previousVolumeHands: null, volumeChangePercent: null }
    }} breadth={breadth} loading={false} error={null} onRefresh={() => undefined} />)
    expect(html).toContain('盘中暂不可比')
    expect(html).not.toContain('显著缩量')
    expect(html).not.toContain('NaN')
  })

  function renderBreadth(value: ShortTermMarketBreadth) {
    const props = { snapshot, breadth: value, loading: false, error: null, onRefresh: () => undefined }
    return renderToStaticMarkup(<LimitUpBoardDetail {...props} />)
  }

  it('shows the quote timestamp range separately from the fetch time and labels missing timestamps', () => {
    const html = renderBreadth({ ...breadth,
      marketTimestampFrom: '2026-08-21T06:58:00Z', marketTimestampTo: '2026-08-21T07:00:00Z', missingTimestampCount: 3
    } as ShortTermMarketBreadth)
    expect(html).toContain('最新可用涨跌数据')
    expect(html).toContain('源时间 2026-08-21 14:58:00 至 2026-08-21 15:00:00')
    expect(html).toContain('获取时间 2026-08-21 23:26:00')
    expect(html).toContain('3 只缺少源时间')
  })

  it('labels a missing source timestamp as unknown instead of using the fetch time', () => {
    const html = renderBreadth(breadth)
    expect(html).toContain('源时间 未知')
    expect(html).toContain('获取时间 2026-08-21 23:26:00')
    expect(html).not.toContain('源时间 2026-08-21 23:26:00')
  })

  it('shows a single source timestamp when the endpoints are the same', () => {
    const html = renderBreadth({ ...breadth,
      marketTimestampFrom: '2026-08-21T07:00:00Z', marketTimestampTo: '2026-08-21T07:00:00Z', missingTimestampCount: 0
    } as ShortTermMarketBreadth)
    expect(html).toContain('源时间 2026-08-21 15:00:00')
    expect(html).not.toContain(' 至 ')
    expect(html).not.toContain('只缺少源时间')
  })
})

function contextFor(stocks: ShortTermLimitUpBoardSnapshot['stocks'], themes: string[]) {
  return { tradeDate: snapshot.tradeDate, source: '当日复盘', sourceUrl: '', down: {}, up: Object.fromEntries(
    stocks.flatMap((stock, i) => themes[i] ? [[stock.symbol, { primaryTheme: themes[i], topics: [themes[i]], reason: null }]] : [])
  ) }
}

describe('LimitUpThemeCards', () => {
  it('shows theme cards by count with only three stock previews in server order', () => {
    const stocks = [
      { ...snapshot.stocks[0], symbol: '600001', name: '饰品高标', industry: '饰品', consecutiveBoards: 6 },
      { ...snapshot.stocks[0], symbol: '600002', name: '芯片高标', industry: ' 半导体 ', consecutiveBoards: 4, firstSealTime: '10:00:00' },
      { ...snapshot.stocks[0], symbol: '600003', name: '未知高标', industry: null, consecutiveBoards: 3 },
      { ...snapshot.stocks[0], symbol: '600004', name: '芯片早封', industry: '半导体', consecutiveBoards: 2, firstSealTime: '09:25:00' },
      { ...snapshot.stocks[0], symbol: '600005', name: '芯片晚封', industry: '半导体', consecutiveBoards: 2, firstSealTime: '10:10:00' },
      { ...snapshot.stocks[0], symbol: '600006', name: '未知首板', industry: '  ', consecutiveBoards: 1 },
      { ...snapshot.stocks[0], symbol: '600007', name: '芯片缺时', industry: '半导体', consecutiveBoards: 1, firstSealTime: null },
    ]
    stocks.forEach(Object.freeze)
    Object.freeze(stocks)
    const container = document.createElement('div')
    container.innerHTML = renderToStaticMarkup(
      <LimitUpThemeCards snapshot={{ ...snapshot, stocks, industryStats: [] }}
        context={contextFor(stocks, ['黄金', '国产算力', '', '国产算力', '国产算力', '', '国产算力'])} />
    )

    expect(container.querySelector('table')).toBeNull()
    const groups = Array.from(container.querySelectorAll('section[aria-label="涨停题材卡片"] button[aria-label$="涨停明细"]'))
    expect(groups).toHaveLength(3)
    const expectedGroups = [
      { theme: '国产算力', count: 4, rows: ['芯片高标', '芯片早封', '芯片晚封'] },
      { theme: '资源材料', count: 1, rows: ['饰品高标'] },
      { theme: '题材待确认', count: 2, rows: ['未知高标', '未知首板'] },
    ]
    groups.forEach((group, index) => {
      const expected = expectedGroups[index]
      expect(group.getAttribute('aria-label')).toBe(`查看${expected.theme}涨停明细`)
      expect(group.textContent).toContain(`涨停 ${expected.count} 家`)
      const positions = expected.rows.map(name => group.textContent!.indexOf(name))
      expect(positions.every(position => position >= 0)).toBe(true)
      expect(positions).toEqual([...positions].sort((a, b) => a - b))
    })
    expect(groups[0].textContent).toContain('最高 4 板')
    expect(groups[0].textContent).toContain('还有 1 只')
    expect(container.textContent).not.toContain('芯片缺时')
  })

  it('shows the first six themes in stable order when counts tie', () => {
    const themes = ['大消费', '国产算力', '机器人', '科技硬件', '能源与电池', '农业', '医药生物', '资源材料', '商业航天']
    const stocks = themes.map((_, index) => ({
      ...snapshot.stocks[0], symbol: `60000${index}`, industry: '纺织制造',
    }))
    const container = document.createElement('div')
    container.innerHTML = renderToStaticMarkup(
      <LimitUpThemeCards snapshot={{ ...snapshot, stocks }} context={contextFor(stocks, themes)} />
    )
    const cards = Array.from(container.querySelectorAll('section[aria-label="涨停题材卡片"] button[aria-label$="涨停明细"]'))
    expect(cards.map(card => card.getAttribute('aria-label'))).toEqual(
      themes.slice(0, 6).map(theme => `查看${theme}涨停明细`)
    )
    expect(container.querySelector('[aria-label="涨停题材分页"]')).not.toBeNull()
  })

  it('counts consecutive-board tiers independently of multi-day statistics and labels unknown values', () => {
    const counts = [1, 2, 3, 5, 0, -1, Number.NaN, Number.POSITIVE_INFINITY, 1.5, null, undefined]
    const stocks = counts.map((count, index) => ({
      ...snapshot.stocks[0], symbol: `6000${index.toString().padStart(2, '0')}`, industry: '半导体',
      consecutiveBoards: count as number, statDays: 9, statBoards: 7,
    }))
    const container = document.createElement('div')
    container.innerHTML = renderToStaticMarkup(
      <LimitUpThemeCards snapshot={{ ...snapshot, stocks }} />
    )
    const card = container.querySelector('button')!

    expect(card.textContent).toContain('涨停 11 家')
    expect(card.textContent).toContain('首板 1 家')
    expect(card.textContent).toContain('二板 1 家')
    expect(card.textContent).toContain('三板及以上 2 家')
    expect(card.textContent).toContain('连板未知 7 家')
    expect(card.textContent).toContain('最高 5 板')
    expect(card.textContent).toContain('9天7板')
    expect(card.textContent).not.toContain('最高 7 板')
    expect(card.textContent).not.toContain('NaN')
  })

  it('keeps the maximum unknown when every consecutive-board count is invalid', () => {
    const container = document.createElement('div')
    container.innerHTML = renderToStaticMarkup(
      <LimitUpThemeCards snapshot={{ ...snapshot, stocks: [{
        ...snapshot.stocks[0], consecutiveBoards: 0, statDays: 0, statBoards: 0,
      }] }} />
    )

    expect(container.textContent).toContain('首板 0 家')
    expect(container.textContent).toContain('连板未知 1 家')
    expect(container.textContent).toContain('最高连板未知')
    expect(container.textContent).not.toContain('最高 0 板')
  })

})

describe('LimitUpBoardDetail', () => {
  it('shows limit-down counts beside breadth and keeps missing counts distinct from zero', () => {
    const available = renderToStaticMarkup(
      <LimitUpBoardDetail snapshot={snapshot} breadth={breadth} loading={false} error={null} onRefresh={() => undefined} />
    )
    const firstMetrics = available.match(/<dl[^>]*>([\s\S]*?)<\/dl>/)?.[1]
    expect(firstMetrics).toContain('上涨')
    expect(firstMetrics).toContain('下跌')
    expect(firstMetrics).toContain('平盘')
    expect(firstMetrics).toContain('跌停')
    expect(firstMetrics).toContain('0 家')

    const missingSnapshot = { ...snapshot, sentiment: { ...snapshot.sentiment!, limitDownCount: null } }
    const missing = renderToStaticMarkup(
      <LimitUpBoardDetail snapshot={missingSnapshot} breadth={breadth} loading={false} error={null} onRefresh={() => undefined} />
    )
    const missingMetrics = missing.match(/<dl[^>]*>([\s\S]*?)<\/dl>/)?.[1]
    expect(missingMetrics).toContain('跌停')
    expect(missingMetrics).toContain('待补充')
  })

  it('renders the market metrics without duplicating homepage industry cards', () => {
    const html = renderToStaticMarkup(
      <LimitUpBoardDetail
        snapshot={snapshot}
        loading={false}
        error={null}
        onRefresh={() => undefined}
      />
    )

    expect(html).toContain('共 2 只涨停')
    expect(html).toContain('10 点前封板占比')
    expect(html).toContain('100.00%')
    expect(html).toContain('量能对比(量)')
    expect(html).toContain('显著缩量 -10.18%')
    expect(html).toContain('今日两市成交额')
    expect(html).toContain('18792.64 亿')
    expect(html).not.toContain('涨停题材卡片')
    expect(html).not.toContain('深中华A')
    expect(html).toContain('快照口径')
  })

  it('retains successful market metrics with an explicit stale-snapshot warning after a board refresh fails', () => {
    const html = renderToStaticMarkup(
      <LimitUpBoardDetail snapshot={snapshot} breadth={breadth} loading={false} error="更新超时" onRefresh={() => undefined} />
    )

    expect(html).toContain('涨停看板获取失败：更新超时')
    expect(html).toContain('当前保留上次快照（旧快照）')
    expect(html).toContain('共 2 只涨停')
    expect(html).toContain('10 点前封板占比')
    expect(html).toContain('跌停家数取自')
  })

  it('keeps the unavailable reason inside the market dialog body', () => {
    const html = renderToStaticMarkup(
      <LimitUpBoardDetail
        snapshot={{
          tradeDate: '2026-08-16',
          fetchedAt: '2026-08-16T01:00:00Z',
          available: false,
          unavailableReason: '当日涨停池为空',
          stocks: [],
          brokenBoardAvailable: false,
          brokenStocks: [],
          industryStats: [],
          sentiment: null,
          marketTurnover: null,
          dataGaps: []
        }}
        loading={false}
        error={null}
        onRefresh={() => undefined}
      />
    )

    expect(html).toContain('当日涨停池为空')
    expect(html).not.toContain('行业聚合')
  })
})
