import { describe, expect, it } from 'vitest'
import { getLimitUpIndustryGroup } from './limitUpIndustry'

describe('getLimitUpIndustryGroup', () => {
  it('groups the live media subindustries together without changing stock industry data', () => {
    const stocks = [
      { name: '金逸影视', industry: '影视院线' },
      { name: '凯撒文化', industry: '游戏Ⅱ' },
      { name: '华数传媒', industry: '电视广播' },
      { name: '北巴传媒', industry: '汽车服务' }
    ]

    expect(stocks.map(stock => getLimitUpIndustryGroup(stock.industry))).toEqual([
      '传媒', '传媒', '传媒', '汽车服务'
    ])
    expect(stocks.map(stock => stock.industry)).toEqual(['影视院线', '游戏Ⅱ', '电视广播', '汽车服务'])
  })

  it.each([
    '传媒', '游戏', '游戏Ⅱ', '游戏II',
    '社交', '社交Ⅱ', '社交II',
    '数字媒体', '广告营销', '影视院线', '出版',
    '电视广播', '电视广播Ⅱ', '电视广播II'
  ])('recognizes the documented media industry label %s', industry => {
    expect(getLimitUpIndustryGroup(industry)).toBe('传媒')
  })

  it('trims surrounding whitespace before grouping', () => {
    expect(getLimitUpIndustryGroup('  游戏Ⅱ  ')).toBe('传媒')
    expect(getLimitUpIndustryGroup('  汽车服务  ')).toBe('汽车服务')
  })

  it.each([null, undefined, '', '  '])('puts a missing industry %s in 未分类', industry => {
    expect(getLimitUpIndustryGroup(industry)).toBe('未分类')
  })

  it.each(['汽车服务', '通信服务', '文化传媒服务', '未知行业', 'IT服务Ⅱ'])('preserves unrelated or unknown label %s', industry => {
    expect(getLimitUpIndustryGroup(industry)).toBe(industry)
  })
})
