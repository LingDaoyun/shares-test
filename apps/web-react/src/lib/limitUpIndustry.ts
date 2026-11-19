// 申万 2021 传媒二级行业，以及数据源省略/转换罗马数字的名称。
// 来源：申万研究《申万行业分类标准》(2021-06-22)
// https://stock.finance.sina.com.cn/stock/go.php/vReport_Show/kind/search/rptid/677694372085/index.phtml
const MEDIA_INDUSTRIES = new Set([
  '传媒',
  '游戏', '游戏Ⅱ', '游戏II',
  '社交', '社交Ⅱ', '社交II',
  '数字媒体', '广告营销', '影视院线', '出版',
  '电视广播', '电视广播Ⅱ', '电视广播II'
])

/** Display grouping only; keep each stock's source industry for API queries. */
export function getLimitUpIndustryGroup(industry: string | null | undefined): string {
  const name = industry?.trim() || '未分类'
  return MEDIA_INDUSTRIES.has(name) ? '传媒' : name
}
