import type { ShortTermLimitBoardStockContext } from '../../types'

// These rules classify the dated catalyst, never the company's name or registered industry.
// Use explicit product matches for consumer goods: e.g. dairy and dairy packaging machinery trade differently.
const consumerTopics = new Set([
  '大消费', '促消费', '新消费', '消费复苏', '消费刺激', '消费品以旧换新',
  '食品', '食品饮料', '食品加工', '健康食品', '休闲食品', '功能食品', '预制食品', '速冻食品', '黑色食养', '食养',
  '饮料', '软饮料', '固体饮料', '植物蛋白饮料', '功能饮料', '茶饮', '茶饮料', '奶茶', '咖啡', '零食', '休闲零食', '零食量贩',
  '乳业', '乳品', '乳制品', '低温乳品', '低温乳制品', '常温乳制品', '高端乳制品', '牛奶', '鲜奶', '低温奶', '奶粉', '送奶上户',
  '酒类', '白酒', '啤酒', '黄酒', '葡萄酒', '调味品', '粮油', '餐饮', '旅游', '文旅', '文旅消费', '景区', '免税', '酒店', '酒店餐饮',
  '百货', '百货零售', '零售百货', '商贸零售', '商业零售', '零售', '商超', '连锁超市',
  '服装', '服装家纺', '服装服饰', '鞋服', '纺织服饰', '家纺', '家居', '家电', '白色家电', '小家电',
  '美妆', '化妆品', '黄金珠宝', '珠宝首饰', '宠物食品',
])

const mainThemes: [string, RegExp][] = [
  ['国产算力', /^(?:国产(?:AI|GPU|算力芯片)|华为昇腾|昇腾(?:算力|芯片|服务器)?|信创算力)/i],
  ['海外算力', /^(?:海外算力|北美算力|海外智算|算力出海)/],
  ['算力', /^(?:算力(?:租赁|基础设施|服务|中心)?|(?:绿色)?智算中心|数据中心|AIDC)$/i],
  ['机器人', /^(?:(?:人形|具身智能|工业|外骨骼|巡防|服务|协作|人型)?机器人|具身智能|灵巧手)/],
  ['科技硬件', /^(?:AI硬件|AI服务器|半导体|芯片|国产芯片|存储芯片|集成电路|先进封装|封测|光刻(?:机|胶)|光模块|光通信|高速铜缆|高速数据线|铜缆高速连接|消费电子|电子元(?:件|器件)|被动元件|铝电解电容器|MLCC|CPO|PCB|高速覆铜板|智能手机)/i],
  ['医药生物', /^(?:医疗|医药|生物医药|生物制药|合成生物|创新药|新药|中药|化学制药|细胞(?:免疫|治疗)|阿尔茨海默病新药|基因治疗|疫苗|原料药|CXO)/i],
  ['汽车产业链', /^(?:新能源汽车|智能驾驶|无人驾驶|车路云|汽车整车|汽车零部件|汽车电子|智能网联汽车)/],
  ['能源与电池', /^(?:能源电力|新能源|电池|绿色电力|绿电|电力|水电|核电|火电|风电|光伏|储能|氢能|固态电池|动力电池|锂电|钠电|锌锰电池|燃料电池|特高压|智能电网)/],
  ['资源材料', /^(?:稀土(?:永磁|磁材|资源)?|有色金属|稀有金属|战略资源|小金属|贵金属|矿产资源|黄金|铜矿|锂矿|钨矿|铀矿|钢铁|煤炭|石油|石化|化工材料|基础化工|新材料|金属铬|环氧丙烷|铟靶新材)$/],
  ['地产基建', /^(?:地产|房地产|基建|新型城镇化|城市更新|城中村改造|地下管网|水利(?:建设|管道|工程)?|建筑工程|建筑建材|保障房|公建物业)/],
  ['数字经济', /^(?:网络安全|数据安全|信息安全|商用密码|信创|国产软件|软件服务|数据要素|大数据|人工智能应用|AI应用|大模型|数字货币|金融科技|云计算)/i],
  ['商业航天', /^(?:航天产业链|卫星(?:导航|通信|互联网)|北斗(?:导航|应用)?|航天发射|商业火箭|可回收火箭)/],
  ['国防军工', /^(?:军工|国防装备|军贸|航母|军用无人机|航空发动机)/],
  ['高端制造', /^(?:工业母机|机床|数控机床|精密机床|工业自动化|智能制造|高端装备)/],
  ['农业', /^(?:现代农业|种植业|种业|农药|农化|化肥|农机|养殖|养猪|生猪|水产养殖|粮食安全)/],
  ['金融', /^(?:大金融|多元金融|银行|证券|券商|保险|期货)$/],
  ['文化传媒', /^(?:文化传媒|影视|电影|游戏|短剧|动漫|出版|数字文化)/],
  ['低空经济', /^(?:低空经济|通用航空|飞行汽车|eVTOL)/i],
  ['周期涨价', /(?:产品涨价|资源涨价|周期涨价|轮胎涨价|运价上涨|化工涨价|金属涨价)$/],
  ['事件驱动', /^(?:并购重组|重大资产重组|资产重组|重组推进|重组审核|并购重组恢复审核|拟(?:并购|收购)|要约收购|控股股东变更|控制权变更|撤销.*风险警示|摘帽|回购|股份回购|股东增持|业绩预增)/],
]

function mainTheme(label?: string): string | undefined {
  if (!label) return undefined
  if (consumerTopics.has(label)) return '大消费'
  return mainThemes.find(([name, pattern]) => label === name || pattern.test(label))?.[0]
}

const nonThemes = /^(?:涨停|大涨|首板|连板|一字板|换手板|反包板|股价异动|股价异常波动|暂无题材|暂无|其他|未知|无|未分类|[-—]+|\d+(?:天\d+)?板)$/

function leadTopicTheme(topics?: readonly string[]): string | undefined {
  const lead = topics?.map(topic => topic.trim()).find(topic => topic && !nonThemes.test(topic))
  return mainTheme(lead)
}

export function tonghuashunLimitUpTheme(context?: ShortTermLimitBoardStockContext): string | undefined {
  return context?.source === '同花顺涨停池' ? leadTopicTheme(context.topics) : undefined
}

export function limitUpTheme(context?: ShortTermLimitBoardStockContext): string {
  const officialTheme = tonghuashunLimitUpTheme(context)
  if (officialTheme) return officialTheme
  const reviewed = context?.primaryTheme?.trim()
  return mainTheme(reviewed) ?? leadTopicTheme(context?.topics)
    ?? (reviewed === '公告利好' || reviewed === '公告' ? '事件驱动' : '题材待确认')
}
