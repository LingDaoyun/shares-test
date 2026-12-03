import { describe, expect, it } from 'vitest'
import { limitUpTheme } from './limitUpTheme'

describe('limitUpTheme', () => {
  it.each([
    { name: '黑芝麻', label: '黑色食养', topics: ['健康食品', '广西国资'] },
    { name: '香飘飘', label: '饮料', topics: ['饮料', '零食量贩'] },
    { name: '阳光乳业', label: '低温乳制品', topics: ['送奶上户', '乳品'] },
  ])('keeps $name in 大消费 with either the review or just the daily keywords', ({ label, topics }) => {
    expect(limitUpTheme({ primaryTheme: label, topics, reason: null })).toBe('大消费')
    expect(limitUpTheme({ topics: [label, ...topics], reason: null })).toBe('大消费')
  })

  it('classifies the reviewed thesis before incidental products or company background', () => {
    expect(limitUpTheme({ primaryTheme: '国产算力', topics: ['算力租赁', '重组推进', '苎麻纺织'], reason: null })).toBe('国产算力')
    expect(limitUpTheme({ primaryTheme: '稀土永磁', topics: ['机器人磁材', '稀土永磁'], reason: null })).toBe('资源材料')
    expect(limitUpTheme({ primaryTheme: '消费电子', topics: ['智能手机'], reason: null })).toBe('科技硬件')
    expect(limitUpTheme({ topics: ['乳品包装设备', '饮料'], reason: null })).not.toBe('大消费')
  })

  it('uses the leading Tonghuashun catalyst before a conflicting daily review theme', () => {
    const context = { source: '同花顺涨停池', primaryTheme: '机器人', reason: null }
    expect(limitUpTheme({ ...context, topics: ['涨停', '华为昇腾', '算力', '机器人'] })).toBe('国产算力')
    expect(limitUpTheme({ ...context, topics: ['机器人', '华为昇腾'] })).toBe('机器人')
    expect(limitUpTheme({ ...context, topics: ['新厂投产', '华为昇腾'] })).toBe('机器人')
  })

  it.each([
    ['先进封装', '科技硬件'], ['MLCC离型膜', '科技硬件'], ['合成生物', '医药生物'],
    ['创新药', '医药生物'], ['地下管网', '地产基建'], ['锌锰电池', '能源与电池'],
    ['水电', '能源与电池'], ['外骨骼机器人', '机器人'], ['华为昇腾', '国产算力'],
    ['海外算力', '海外算力'], ['算力租赁', '算力'], ['矿用轮胎涨价', '周期涨价'],
  ])('maps the same %s to %s through both sources', (label, family) => {
    expect(limitUpTheme({ primaryTheme: label, topics: [], reason: null })).toBe(family)
    expect(limitUpTheme({ topics: [label], reason: null })).toBe(family)
  })

  it('uses the lead catalyst for generic announcements without treating background as the driver', () => {
    expect(limitUpTheme({ primaryTheme: '公告利好', topics: ['存储芯片', '并购重组恢复审核'], reason: null })).toBe('科技硬件')
    expect(limitUpTheme({ primaryTheme: '公告利好', topics: ['撤销退市风险警示', '白酒'], reason: null })).toBe('事件驱动')
  })

  it('does not turn unrecognized or missing evidence into one-stock cards', () => {
    expect(limitUpTheme()).toBe('题材待确认')
    expect(limitUpTheme({ topics: ['首板', '新厂投产', '湖南国资'], reason: null })).toBe('题材待确认')
    expect(limitUpTheme({ topics: ['涨停', '创新药'], reason: null })).toBe('医药生物')
  })
})
