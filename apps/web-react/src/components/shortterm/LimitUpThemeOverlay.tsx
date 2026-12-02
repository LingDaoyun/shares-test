import { ArrowLeft } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Button } from '../ui/Button'
import { Tag } from '../ui/Badge'
import { DetailOverlay } from '../ui/DetailOverlay'
import { LimitBoardSource } from './LimitBoardSource'
import { StockKlineButton } from './StockKlineButton'
import { changeClass, formatAmount, formatDateTime, formatPercent, formatPerSharePrice, formatSignedPercent } from '../../lib/format'
import type { ShortTermLimitBoardContext, ShortTermLimitUpStock } from '../../types'

export interface LimitUpThemeSelection {
  theme: string
  context: ShortTermLimitBoardContext | null
  tradeDate: string
  fetchedAt: string
  limitUpStocks: ShortTermLimitUpStock[]
  firstBoardOnly?: boolean
}

export function LimitUpThemeOverlay({ selection, onClose }: {
  selection: LimitUpThemeSelection
  onClose: () => void
}) {
  const sealed = selection.limitUpStocks

  return (
    <DetailOverlay
      open
      title={`${selection.theme} · ${selection.firstBoardOnly ? '首板涨停明细' : '涨停明细'}`}
      subtitle={`${selection.tradeDate} · 已涨停 ${sealed.length} 家`}
      onClose={onClose}
    >
      <div className="flex flex-col gap-5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Button variant="ghost" icon={<ArrowLeft className="h-4 w-4" />} onClick={onClose}>返回涨停看板</Button>
          <span className="text-xs text-ink-400">涨停快照 {formatDateTime(selection.fetchedAt)}</span>
        </div>
        <section className="flex flex-col gap-2">
          <h3 className="text-sm font-semibold text-ink-900">已涨停 · {sealed.length} 家</h3>
          <p className="text-xs text-ink-500">{selection.firstBoardOnly
            ? '仅展示连续涨停板数为 1 的个股，按首次封板时间排列。'
            : '全部涨停股票，按连板高度及首次封板时间排列。'}</p>
          <StockTable stocks={sealed} context={selection.context} theme={selection.theme} tradeDate={selection.tradeDate} />
        </section>
      </div>
    </DetailOverlay>
  )
}

function StockTable({ stocks, context, theme, tradeDate }: {
  stocks: ShortTermLimitUpStock[]
  context: ShortTermLimitBoardContext | null
  theme: string
  tradeDate: string
}) {
  const [copyNotice, setCopyNotice] = useState<{ message: string } | null>(null)
  const copyAttempt = useRef(0)
  useEffect(() => {
    if (!copyNotice) return
    const timer = window.setTimeout(() => setCopyNotice(null), 2000)
    return () => window.clearTimeout(timer)
  }, [copyNotice])

  async function copyValue(value: string, label: '名称' | '代码') {
    const attempt = ++copyAttempt.current
    let message: string
    try {
      await navigator.clipboard.writeText(value)
      message = `已复制${label} ${value}`
    } catch {
      message = '复制失败，请允许浏览器访问剪贴板后重试'
    }
    if (attempt === copyAttempt.current) setCopyNotice({ message })
  }

  if (!stocks.length) return <p className="py-3 text-xs text-ink-500">该组暂无涨停股票。</p>
  return (
    <div className="rounded-xl border border-line-soft">
      <table className="w-full table-fixed text-left text-xs max-md:block" aria-label="已涨停股票">
        <thead className="bg-line-soft/70 text-ink-600 max-md:sr-only">
          <tr>
            <th scope="col" className="w-28 px-3 py-2.5 font-medium">名称 / 代码</th>
            <th scope="col" className="px-3 py-2.5 font-medium">当日复盘依据</th>
            <th scope="col" className="w-[29%] px-3 py-2.5 font-medium">行情与封板</th>
          </tr>
        </thead>
        <tbody className="max-md:block">
          {stocks.map(stock => {
            const detail = context?.up[stock.symbol]
            return <tr key={stock.symbol} className="border-t border-line-soft align-top max-md:block max-md:first:border-t-0">
              <td className="px-3 py-4 max-md:block max-md:pb-1">
                <div className="flex flex-col items-start gap-1.5">
                  <button type="button" aria-label={`复制股票名称${stock.name}`} title="点击复制股票名称"
                    className="max-w-full cursor-copy rounded text-left text-sm font-semibold text-ink-900 hover:text-brand-700 focus-visible:outline-brand-500"
                    onClick={() => void copyValue(stock.name, '名称')}>{stock.name}</button>
                  <button type="button" aria-label={`复制股票代码${stock.symbol}`} title="点击复制股票代码"
                    className="tabular cursor-copy rounded text-left text-xs text-ink-600 hover:text-brand-700 focus-visible:outline-brand-500"
                    onClick={() => void copyValue(stock.symbol, '代码')}>{stock.symbol}</button>
                  <StockKlineButton symbol={stock.symbol} name={stock.name} tradeDate={tradeDate}
                    className="!justify-start !border-0 !px-0 !py-0.5 !text-xs text-brand-700"
                    review={{ reason: detail?.fullReason || detail?.reason || null, theme }} />
                </div>
              </td>
              <td className="break-words px-3 py-4 max-md:block max-md:py-2">
                <div className="space-y-1.5">
                  <p className="whitespace-pre-line text-sm leading-6 text-ink-900">{detail?.reason || '暂无当日原因说明'}</p>
                  <LimitBoardSource context={context} detail={detail} />
                </div>
              </td>
              <td className="px-3 py-4 max-md:block max-md:pt-1">
                <StockMetrics stock={stock} />
              </td>
            </tr>
          })}
        </tbody>
      </table>
      <div role="status" aria-live="polite" className="pointer-events-none fixed inset-x-0 bottom-6 z-10 flex justify-center">
        {copyNotice && <span className="rounded-lg bg-ink-900 px-3 py-2 text-sm text-white shadow-soft">{copyNotice.message}</span>}
      </div>
    </div>
  )
}

function StockMetrics({ stock }: { stock: ShortTermLimitUpStock }) {
  const boards = stock.statDays > 0 && stock.statBoards > 0
    ? `${stock.statDays}天${stock.statBoards}板`
    : stock.consecutiveBoards > 0 ? `${stock.consecutiveBoards} 板` : '—'
  const metrics = [
    { label: '现价', value: formatPerSharePrice(stock.latestPrice) },
    { label: '涨幅', value: formatSignedPercent(stock.changePercent), color: changeClass(stock.changePercent) },
    { label: '成交额', value: formatAmount(stock.amount) },
    { label: '换手率', value: formatPercent(stock.turnoverRate) },
    { label: '连板', value: <Tag tone={stock.consecutiveBoards >= 3 ? 'danger' : stock.consecutiveBoards >= 2 ? 'warning' : 'neutral'}>{boards}</Tag> },
    { label: '首次封板', value: stock.firstSealTime?.slice(0, 5) ?? '—' },
    { label: '末次封板', value: stock.lastSealTime?.slice(0, 5) ?? '—' },
    { label: '炸板次数', value: stock.sealBreakCount >= 0 ? `${stock.sealBreakCount} 次` : '—' },
    { label: '封板资金', value: formatAmount(stock.sealFunds) },
  ]

  return <dl className="grid grid-cols-3 gap-x-2 gap-y-2 rounded-lg bg-line-soft/40 p-2.5">
    {metrics.map(({ label, value, color }) => <div key={label}>
      <dt className="text-[11px] text-ink-500">{label}</dt>
      <dd className={`tabular mt-0.5 font-medium ${color ?? 'text-ink-800'}`}>{value}</dd>
    </div>)}
  </dl>
}
