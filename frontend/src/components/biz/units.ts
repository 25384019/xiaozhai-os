/**
 * 单位换算引擎（AC-TOOL-001）。
 *
 * 覆盖 8 大类：长度 / 质量 / 面积 / 体积 / 温度 / 时间 / 速度 / 数据存储。
 * 线性类别用「统一基准单位 + 系数」换算；
 * 温度是仿射（非线性）换算，单列一套 toKelvin / fromKelvin 逻辑，绝不套系数。
 */

import { formatNumber } from './calculator'

export type UnitCategoryKey =
  | 'length'
  | 'mass'
  | 'area'
  | 'volume'
  | 'temperature'
  | 'time'
  | 'speed'
  | 'data'

export interface UnitDef {
  key: string
  label: string
  symbol: string
}

export interface UnitCategory {
  key: UnitCategoryKey
  label: string
  description: string
  kind: 'linear' | 'temperature'
  units: UnitDef[]
  /** 线性类别：单位 -> 基准单位的系数 */
  factors: Record<string, number>
  defaultFrom: string
  defaultTo: string
}

function units(list: Array<[string, string, string]>): UnitDef[] {
  return list.map(([key, label, symbol]) => ({ key, label, symbol }))
}

export const UNIT_CATEGORIES: UnitCategory[] = [
  {
    key: 'length',
    label: '长度',
    description: '基准单位：米（m）',
    kind: 'linear',
    units: units([
      ['mm', '毫米', 'mm'],
      ['cm', '厘米', 'cm'],
      ['m', '米', 'm'],
      ['km', '千米', 'km'],
      ['in', '英寸', 'in'],
      ['ft', '英尺', 'ft'],
      ['yd', '码', 'yd'],
      ['mi', '英里', 'mi']
    ]),
    factors: { mm: 0.001, cm: 0.01, m: 1, km: 1000, in: 0.0254, ft: 0.3048, yd: 0.9144, mi: 1609.344 },
    defaultFrom: 'm',
    defaultTo: 'ft'
  },
  {
    key: 'mass',
    label: '质量',
    description: '基准单位：千克（kg）',
    kind: 'linear',
    units: units([
      ['mg', '毫克', 'mg'],
      ['g', '克', 'g'],
      ['kg', '千克', 'kg'],
      ['t', '吨', 't'],
      ['oz', '盎司', 'oz'],
      ['lb', '磅', 'lb'],
      ['jin', '市斤', '斤']
    ]),
    factors: {
      mg: 0.000001,
      g: 0.001,
      kg: 1,
      t: 1000,
      oz: 0.028349523125,
      lb: 0.45359237,
      jin: 0.5
    },
    defaultFrom: 'kg',
    defaultTo: 'lb'
  },
  {
    key: 'area',
    label: '面积',
    description: '基准单位：平方米（m²）',
    kind: 'linear',
    units: units([
      ['mm2', '平方毫米', 'mm²'],
      ['cm2', '平方厘米', 'cm²'],
      ['m2', '平方米', 'm²'],
      ['km2', '平方千米', 'km²'],
      ['ha', '公顷', 'ha'],
      ['mu', '亩', '亩'],
      ['acre', '英亩', 'acre'],
      ['ft2', '平方英尺', 'ft²']
    ]),
    factors: {
      mm2: 0.000001,
      cm2: 0.0001,
      m2: 1,
      km2: 1000000,
      ha: 10000,
      mu: 10000 / 15,
      acre: 4046.8564224,
      ft2: 0.09290304
    },
    defaultFrom: 'm2',
    defaultTo: 'ft2'
  },
  {
    key: 'volume',
    label: '体积',
    description: '基准单位：升（L）',
    kind: 'linear',
    units: units([
      ['ml', '毫升', 'mL'],
      ['l', '升', 'L'],
      ['cm3', '立方厘米', 'cm³'],
      ['m3', '立方米', 'm³'],
      ['floz', '液量盎司（美制）', 'fl oz'],
      ['gal', '加仑（美制）', 'gal']
    ]),
    factors: {
      ml: 0.001,
      l: 1,
      cm3: 0.001,
      m3: 1000,
      floz: 0.0295735295625,
      gal: 3.785411784
    },
    defaultFrom: 'l',
    defaultTo: 'gal'
  },
  {
    key: 'temperature',
    label: '温度',
    description: '摄氏 / 华氏 / 开尔文，按绝对温标非线性换算',
    kind: 'temperature',
    units: units([
      ['c', '摄氏度', '°C'],
      ['f', '华氏度', '°F'],
      ['k', '开尔文', 'K']
    ]),
    factors: {},
    defaultFrom: 'c',
    defaultTo: 'f'
  },
  {
    key: 'time',
    label: '时间',
    description: '基准单位：秒（s）',
    kind: 'linear',
    units: units([
      ['ms', '毫秒', 'ms'],
      ['s', '秒', 's'],
      ['min', '分钟', 'min'],
      ['h', '小时', 'h'],
      ['day', '天', 'd'],
      ['week', '周', 'w']
    ]),
    factors: { ms: 0.001, s: 1, min: 60, h: 3600, day: 86400, week: 604800 },
    defaultFrom: 'h',
    defaultTo: 'min'
  },
  {
    key: 'speed',
    label: '速度',
    description: '基准单位：米每秒（m/s）',
    kind: 'linear',
    units: units([
      ['mps', '米每秒', 'm/s'],
      ['kph', '千米每小时', 'km/h'],
      ['mph', '英里每小时', 'mph'],
      ['knot', '节', 'kn']
    ]),
    factors: { mps: 1, kph: 1 / 3.6, mph: 0.44704, knot: 0.5144444444444445 },
    defaultFrom: 'kph',
    defaultTo: 'mps'
  },
  {
    key: 'data',
    label: '数据存储',
    description: '十进制（KB=1000B）与二进制（KiB=1024B）并列',
    kind: 'linear',
    units: units([
      ['bit', '比特', 'bit'],
      ['byte', '字节', 'B'],
      ['kb', '千字节', 'KB'],
      ['mb', '兆字节', 'MB'],
      ['gb', '吉字节', 'GB'],
      ['tb', '太字节', 'TB'],
      ['kib', 'KiB', 'KiB'],
      ['mib', 'MiB', 'MiB'],
      ['gib', 'GiB', 'GiB'],
      ['tib', 'TiB', 'TiB']
    ]),
    factors: {
      bit: 0.125,
      byte: 1,
      kb: 1000,
      mb: 1e6,
      gb: 1e9,
      tb: 1e12,
      kib: 1024,
      mib: 1048576,
      gib: 1073741824,
      tib: 1099511627776
    },
    defaultFrom: 'gb',
    defaultTo: 'mib'
  }
]

export function getUnitCategory(key: UnitCategoryKey): UnitCategory | undefined {
  return UNIT_CATEGORIES.find((category) => category.key === key)
}

export function findUnit(category: UnitCategory, unitKey: string): UnitDef | undefined {
  return category.units.find((unit) => unit.key === unitKey)
}

function toKelvin(value: number, unitKey: string): number {
  switch (unitKey) {
    case 'c':
      return value + 273.15
    case 'f':
      return ((value - 32) * 5) / 9 + 273.15
    case 'k':
      return value
    default:
      throw new Error(`未知温度单位：${unitKey}`)
  }
}

function fromKelvin(kelvin: number, unitKey: string): number {
  switch (unitKey) {
    case 'c':
      return kelvin - 273.15
    case 'f':
      return ((kelvin - 273.15) * 9) / 5 + 32
    case 'k':
      return kelvin
    default:
      throw new Error(`未知温度单位：${unitKey}`)
  }
}

/** 核心换算：返回目标单位下的数值；未知类别/单位或非法温度会抛错 */
export function convertValue(
  value: number,
  categoryKey: UnitCategoryKey,
  fromKey: string,
  toKey: string
): number {
  if (!Number.isFinite(value)) {
    throw new Error('请输入有效数字')
  }
  const category = getUnitCategory(categoryKey)
  if (!category) {
    throw new Error(`未知换算类别：${categoryKey}`)
  }
  if (category.kind === 'temperature') {
    const kelvin = toKelvin(value, fromKey)
    if (kelvin < -1e-9) {
      throw new Error('温度不能低于绝对零度（0 K）')
    }
    return fromKelvin(kelvin, toKey)
  }
  const fromFactor = category.factors[fromKey]
  const toFactor = category.factors[toKey]
  if (fromFactor === undefined || toFactor === undefined) {
    throw new Error(`未知单位：${fromKey} / ${toKey}`)
  }
  return (value * fromFactor) / toFactor
}

/** 换算结果格式化：保留 10 位有效数字，去掉尾随 0，极端值用科学计数法 */
export function formatConverted(value: number): string {
  if (!Number.isFinite(value)) return '—'
  if (value === 0) return '0'
  const magnitude = Math.abs(value)
  if (magnitude >= 1e15 || magnitude < 1e-9) {
    return value.toExponential(6).replace(/\.?0+e/, 'e')
  }
  return formatNumber(Number(value.toPrecision(10)))
}
