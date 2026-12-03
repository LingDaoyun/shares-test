import { afterEach, expect, it, vi } from 'vitest'

afterEach(() => vi.unstubAllEnvs())

it.each(['/', '/shares-test/'])('sends API requests beneath the Vite base %s', async (base) => {
  vi.resetModules()
  vi.stubEnv('BASE_URL', base)
  const { default: axios } = await import('axios')
  const adapter = axios.defaults.adapter
  axios.defaults.adapter = async (config) => ({
    data: axios.getUri(config),
    status: 200,
    statusText: 'OK',
    headers: {},
    config
  })

  try {
    const [client, fiveDay, news, themes, hotspots, daily] = await Promise.all([
      import('./client'), import('./fiveDay'), import('./news'), import('./marketThemes'),
      import('./hotspots'), import('./dailyShortTerm')
    ])
    expect(await Promise.all([
      client.fetchShortTermLimitUpBoard(),
      fiveDay.fetchFiveDayHistory(),
      news.fetchFinancialNews(),
      themes.fetchMarketThemes(),
      hotspots.fetchHotspotSnapshot(),
      daily.fetchDailyShortTermSnapshot()
    ])).toEqual([
      `${base}api/short-term/limit-up-board`,
      `${base}api/five-day/history?strategy=v1`,
      `${base}api/news/current`,
      `${base}api/short-term/market-themes`,
      `${base}api/hotspots/current`,
      `${base}api/short-term/daily-scan/latest`
    ])
  } finally {
    axios.defaults.adapter = adapter
  }
})
