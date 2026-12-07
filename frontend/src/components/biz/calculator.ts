/**
 * 计算器表达式引擎（AC-TOOL-001）。
 *
 * 安全红线：**全程不使用 eval / new Function**。
 * 这里手写了 tokenizer + 递归下降 parser（生成 AST），再对 AST 求值，
 * 因此非法输入只会得到可读错误，不会执行任意代码、不会崩溃。
 *
 * 支持的语法：
 *   - 四则运算 + - * /，一元正负号
 *   - 小数（如 3.14）
 *   - 括号（嵌套）
 *   - 百分比后缀 `%`：
 *       `50%`        => 0.5
 *       `200 * 15%`  => 30      （乘除时按 0.01 处理）
 *       `200 + 10%`  => 220     （加减时相对左操作数，符合日常计算器直觉）
 *       `200 - 10%`  => 180
 *   - 全角符号自动归一（（ ） ＋ － × ÷ ％ ．）
 */

export class CalculatorError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'CalculatorError'
  }
}

const FULL_WIDTH_MAP: Record<string, string> = {
  '（': '(',
  '）': ')',
  '＋': '+',
  '－': '-',
  '−': '-',
  '×': '*',
  '÷': '/',
  '＊': '*',
  '／': '/',
  '％': '%',
  '．': '.'
}

export function normalizeExpression(input: string): string {
  return input
    .split('')
    .map((char) => FULL_WIDTH_MAP[char] ?? char)
    .join('')
    .trim()
}

export type CalcTokenType = 'number' | 'operator' | 'lparen' | 'rparen' | 'percent'

export interface CalcToken {
  type: CalcTokenType
  value: string
  /** 0 起始的字符位置，用于报错定位 */
  position: number
}

/** 手写词法分析：任何非法字符都给出明确中文提示 */
export function tokenize(input: string): CalcToken[] {
  const source = normalizeExpression(input)
  const tokens: CalcToken[] = []
  let index = 0

  while (index < source.length) {
    const char = source[index]

    if (char === ' ' || char === '\t' || char === '\n' || char === '\r') {
      index += 1
      continue
    }

    if (/[0-9.]/.test(char)) {
      const start = index
      let dotCount = 0
      while (index < source.length && /[0-9.]/.test(source[index])) {
        if (source[index] === '.') dotCount += 1
        index += 1
      }
      const raw = source.slice(start, index)
      if (raw === '.' || dotCount > 1) {
        throw new CalculatorError(`数字格式不正确：「${raw}」（位置 ${start + 1}）`)
      }
      tokens.push({ type: 'number', value: raw, position: start })
      continue
    }

    if (char === '+' || char === '-' || char === '*' || char === '/') {
      tokens.push({ type: 'operator', value: char, position: index })
      index += 1
      continue
    }

    if (char === '(') {
      tokens.push({ type: 'lparen', value: char, position: index })
      index += 1
      continue
    }

    if (char === ')') {
      tokens.push({ type: 'rparen', value: char, position: index })
      index += 1
      continue
    }

    if (char === '%') {
      tokens.push({ type: 'percent', value: char, position: index })
      index += 1
      continue
    }

    throw new CalculatorError(`不支持的字符「${char}」（位置 ${index + 1}）`)
  }

  return tokens
}

type BinaryOperator = '+' | '-' | '*' | '/'

type ExprNode =
  | { kind: 'number'; value: number }
  | { kind: 'percent'; child: ExprNode }
  | { kind: 'negate'; child: ExprNode }
  | { kind: 'binary'; operator: BinaryOperator; left: ExprNode; right: ExprNode }

/** 递归下降 parser：additive -> multiplicative -> unary -> postfix(%) -> primary */
class ExpressionParser {
  private index = 0

  constructor(private readonly tokens: CalcToken[]) {}

  parse(): ExprNode {
    if (this.tokens.length === 0) {
      throw new CalculatorError('请输入算式，例如 (1.5 + 2) × 3')
    }
    const node = this.parseAdditive()
    const rest = this.peek()
    if (rest) {
      if (rest.type === 'rparen') {
        throw new CalculatorError('括号不匹配：多了一个右括号「)」')
      }
      throw new CalculatorError(`表达式不完整：「${rest.value}」前面缺少运算符`)
    }
    return node
  }

  private peek(): CalcToken | undefined {
    return this.tokens[this.index]
  }

  private parseAdditive(): ExprNode {
    let left = this.parseMultiplicative()
    for (;;) {
      const token = this.peek()
      if (!token || token.type !== 'operator') {
        return left
      }
      const operator = token.value
      if (operator !== '+' && operator !== '-') {
        return left
      }
      this.index += 1
      const right = this.parseMultiplicative()
      left = { kind: 'binary', operator, left, right }
    }
  }

  private parseMultiplicative(): ExprNode {
    let left = this.parseUnary()
    for (;;) {
      const token = this.peek()
      if (!token || token.type !== 'operator') {
        return left
      }
      const operator = token.value
      if (operator !== '*' && operator !== '/') {
        return left
      }
      this.index += 1
      const right = this.parseUnary()
      left = { kind: 'binary', operator, left, right }
    }
  }

  private parseUnary(): ExprNode {
    const token = this.peek()
    if (token && token.type === 'operator' && (token.value === '+' || token.value === '-')) {
      this.index += 1
      const child = this.parseUnary()
      return token.value === '-' ? { kind: 'negate', child } : child
    }
    return this.parsePostfix()
  }

  private parsePostfix(): ExprNode {
    let node = this.parsePrimary()
    while (this.peek()?.type === 'percent') {
      this.index += 1
      node = { kind: 'percent', child: node }
    }
    return node
  }

  private parsePrimary(): ExprNode {
    const token = this.peek()
    if (!token) {
      throw new CalculatorError('表达式不完整：缺少数字或左括号')
    }
    if (token.type === 'number') {
      this.index += 1
      const value = Number(token.value)
      if (!Number.isFinite(value)) {
        throw new CalculatorError(`数字格式不正确：「${token.value}」`)
      }
      return { kind: 'number', value }
    }
    if (token.type === 'lparen') {
      this.index += 1
      const inner = this.parseAdditive()
      const close = this.peek()
      if (!close || close.type !== 'rparen') {
        throw new CalculatorError('括号不匹配：缺少对应的右括号「)」')
      }
      this.index += 1
      return inner
    }
    if (token.type === 'rparen') {
      throw new CalculatorError('括号不匹配：右括号前面缺少数字或左括号')
    }
    throw new CalculatorError(`表达式不完整：运算符「${token.value}」后面缺少数字`)
  }
}

function evaluateNode(node: ExprNode): number {
  switch (node.kind) {
    case 'number':
      return node.value
    case 'negate':
      return -evaluateNode(node.child)
    case 'percent':
      return evaluateNode(node.child) / 100
    case 'binary': {
      const left = evaluateNode(node.left)
      if (node.operator === '+' || node.operator === '-') {
        // 百分号在加减法里解释为「相对左操作数」，更符合日常计算器习惯
        if (node.right.kind === 'percent') {
          const ratio = evaluateNode(node.right.child) / 100
          const delta = left * ratio
          return node.operator === '+' ? left + delta : left - delta
        }
        const right = evaluateNode(node.right)
        return node.operator === '+' ? left + right : left - right
      }
      const right = evaluateNode(node.right)
      if (right === 0) {
        throw new CalculatorError('除数不能为 0')
      }
      return node.operator === '*' ? left * right : left / right
    }
    default:
      throw new CalculatorError('表达式解析失败，请检查输入')
  }
}

export interface EvaluationResult {
  value: number
  display: string
}

/** 对外求值入口：返回数值与展示字符串；任何非法输入抛 CalculatorError */
export function evaluateExpression(input: string): EvaluationResult {
  const ast = new ExpressionParser(tokenize(input)).parse()
  const value = evaluateNode(ast)
  if (!Number.isFinite(value)) {
    throw new CalculatorError('结果超出可计算范围（数值溢出）')
  }
  return { value, display: formatNumber(value) }
}

/** 数字展示：消除 0.1+0.2 这类二进制浮点尾差，极端值转科学计数法 */
export function formatNumber(value: number): string {
  if (!Number.isFinite(value)) return '—'
  if (Object.is(value, -0)) return '0'
  if (Number.isInteger(value) && Math.abs(value) < 1e15) {
    return String(value)
  }
  const magnitude = Math.abs(value)
  if (magnitude !== 0 && (magnitude >= 1e15 || magnitude < 1e-9)) {
    return value.toExponential(8).replace(/\.?0+e/, 'e')
  }
  return String(Number(value.toPrecision(12)))
}

// ---------------------------------------------------------------------------
// 历史记录（localStorage 持久化，可清空；只存算式与结果，不含任何账号信息）
// ---------------------------------------------------------------------------

export interface CalcHistoryEntry {
  id: string
  expression: string
  display: string
  createdAt: string
}

const HISTORY_KEY = 'xiaozhaios.calculator.history.v1'
const MAX_HISTORY = 50

let entrySeq = 0

function nextEntryId(): string {
  entrySeq += 1
  return `${Date.now().toString(36)}-${entrySeq}`
}

function isValidEntry(value: unknown): value is CalcHistoryEntry {
  if (value === null || typeof value !== 'object') return false
  const entry = value as Partial<CalcHistoryEntry>
  return (
    typeof entry.id === 'string' &&
    typeof entry.expression === 'string' &&
    typeof entry.display === 'string' &&
    typeof entry.createdAt === 'string'
  )
}

export function loadHistory(): CalcHistoryEntry[] {
  try {
    const raw = window.localStorage.getItem(HISTORY_KEY)
    if (!raw) return []
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed.filter(isValidEntry).slice(0, MAX_HISTORY)
  } catch {
    return []
  }
}

export function saveHistory(entries: CalcHistoryEntry[]): void {
  try {
    window.localStorage.setItem(HISTORY_KEY, JSON.stringify(entries.slice(0, MAX_HISTORY)))
  } catch {
    // 存储不可用时历史仅保留在内存
  }
}

export function clearHistory(): void {
  try {
    window.localStorage.removeItem(HISTORY_KEY)
  } catch {
    // 忽略
  }
}

export function createHistoryEntry(expression: string, display: string): CalcHistoryEntry {
  return {
    id: nextEntryId(),
    expression,
    display,
    createdAt: new Date().toISOString()
  }
}
