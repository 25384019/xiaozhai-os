/**
 * KaTeX 数学公式渲染。
 *
 * 安全基线（与 docs/development/DECISION-LOG.md D-007 一致）：
 * - `trust: false`：禁用 \href / \url / \includegraphics / \htmlClass 等
 *   可插入任意 URL 或 HTML 属性的命令；
 * - `throwOnError: false`：非法公式只标记错误颜色，不抛异常、不打断渲染；
 * - `output: 'html'`：不输出 MathML，保持 DOM 轻量。
 * 因此 renderToString 的产物可以安全地交给 v-html。
 */
import katex from 'katex'
import 'katex/dist/katex.min.css'

const MAX_CACHE_ENTRIES = 200
const cache = new Map<string, string>()

function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

/** 渲染 TeX；任何异常都降级成转义后的行内代码，绝不让坏公式炸掉整页。 */
export function renderTex(tex: string, displayMode: boolean): string {
  const source = tex.trim()
  if (!source) return ''
  const key = `${displayMode ? 'D' : 'I'}:${source}`
  const cached = cache.get(key)
  if (cached) return cached

  let html: string
  try {
    html = katex.renderToString(source, {
      displayMode,
      throwOnError: false,
      trust: false,
      strict: 'ignore',
      output: 'html',
      errorColor: '#e5484d'
    })
  } catch {
    html = `<code class="md-tex-fallback">${escapeHtml(source)}</code>`
  }

  if (cache.size >= MAX_CACHE_ENTRIES) {
    const oldest = cache.keys().next().value
    if (oldest !== undefined) cache.delete(oldest)
  }
  cache.set(key, html)
  return html
}
