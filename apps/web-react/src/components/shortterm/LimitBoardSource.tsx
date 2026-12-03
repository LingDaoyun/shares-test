import type { ShortTermLimitBoardContext, ShortTermLimitBoardStockContext } from '../../types'
import { tonghuashunLimitUpTheme } from './limitUpTheme'

export function LimitBoardSource({ context, detail }: {
  context: ShortTermLimitBoardContext | null
  detail?: ShortTermLimitBoardStockContext
}) {
  if (!detail || !context) return null
  const url = detail.sourceUrl || context.sourceUrl
  const name = detail.source || context.source
  const officialTheme = tonghuashunLimitUpTheme(detail)
  const references = [
    { label: '题材归属', show: officialTheme || detail.primaryTheme,
      name: officialTheme ? name : detail.themeSource || name, url: officialTheme ? url : detail.themeSourceUrl || url },
    { label: '复盘关键词', show: detail.topics.length, name, url },
    { label: '涨停原因', show: detail.reason, name: detail.reasonSource || name, url: detail.reasonSourceUrl || url }
  ]
  const sources = new Map<string, { labels: string[]; name: string; url: string }>()
  for (const ref of references) {
    if (!ref.show || !ref.name) continue
    const key = ref.url || ref.name
    const existing = sources.get(key)
    if (existing) existing.labels.push(ref.label)
    else sources.set(key, { labels: [ref.label], name: ref.name, url: ref.url })
  }
  return <>{Array.from(sources, ([key, source]) =>
    <span key={key} className="block text-[11px] text-ink-500">{source.labels.join('、')}来源 {source.url
      ? <a href={source.url} target="_blank" rel="noreferrer" className="text-brand-700 hover:underline">{source.name}</a>
      : source.name}</span>)}</>
}
