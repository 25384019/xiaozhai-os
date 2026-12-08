/**
 * 零依赖 Markdown 渲染器（受控子集）。
 *
 * 与项目的安全约定保持一致：
 * - 所有用户输入先做 HTML 转义，再拼接受控标签，绝不直接透传原始 HTML；
 * - 链接只允许 http(s) / mailto / 站内绝对路径；
 * - 图片只允许 http(s) 与站内 `/api/` 路径，站内图片由调用方带 Bearer 拉取后替换为 blob URL；
 * - 数学公式交给 KaTeX（trust=false），其产物是可信 HTML。
 *
 * 同时返回围栏代码块清单，交给 Shiki 异步高亮：代码块在初次渲染时是
 * 转义后的纯文本，只有内容变化的那一块才会重新高亮（配合 shiki.ts 的缓存），
 * 满足「流式输出不反复重解析整段」的要求。
 */
import { renderTex } from './katex'

export interface CodeBlockRef {
  /** 与 DOM 上 data-code-key 对应 */
  key: string
  lang: string
  code: string
  /** 围栏未闭合（流式输出中），此时跳过高亮，避免每来一个字符都重算 */
  open: boolean
}

export interface MarkdownRenderResult {
  html: string
  codes: CodeBlockRef[]
}

export function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function hashString(value: string): string {
  let hash = 5381
  for (let index = 0; index < value.length; index += 1) {
    hash = ((hash << 5) + hash + value.charCodeAt(index)) | 0
  }
  return (hash >>> 0).toString(36)
}

function safeUrl(url: string): string | null {
  const value = url.trim()
  if (!value) return null
  if (/^https?:\/\//i.test(value)) return value
  if (/^mailto:/i.test(value)) return value
  if (/^\/[^\s]*$/.test(value)) return value
  return null
}

function renderLink(label: string, url: string): string {
  const safe = safeUrl(url)
  if (!safe) return escapeHtml(`[${label}](${url})`)
  return `<a href="${escapeHtml(safe)}" target="_blank" rel="noreferrer noopener">${escapeHtml(label)}</a>`
}

function renderImage(alt: string, url: string): string {
  const safe = safeUrl(url)
  if (!safe || /^mailto:/i.test(safe)) return escapeHtml(`![${alt}](${url})`)
  const escapedAlt = escapeHtml(alt)
  const escapedSrc = escapeHtml(safe)
  // 站内文件需要 Bearer Token，交给 MarkdownPreview 异步换取 blob URL
  if (safe.startsWith('/api/')) {
    return `<img class="md-image" data-auth-src="${escapedSrc}" alt="${escapedAlt}" loading="lazy" />`
  }
  return `<img class="md-image" src="${escapedSrc}" alt="${escapedAlt}" loading="lazy" referrerpolicy="no-referrer" />`
}

function renderInline(raw: string): string {
  const stash: string[] = []
  const keep = (html: string): string => {
    stash.push(html)
    return `\u0000${stash.length - 1}\u0000`
  }

  let text = raw

  // 0. Milkdown Crepe 的序列化器会把硬换行写成原始 HTML `<br />`。
  //    先把它收成受控的换行标签，避免被当成普通文本转义后显示字面量。
  text = text.replace(/<br\s*\/?>/gi, () => keep('<br />'))

  // 1. 行内代码（先占位，避免其中的 * _ $ 被当成强调或公式）
  text = text.replace(/`([^`\n]+)`/g, (_match, code: string) => keep(`<code>${escapeHtml(code)}</code>`))

  // 2. 行内公式 $...$：不匹配 $$，内容首尾不接空白（规避 "$5 and $10" 这类金额）
  text = text.replace(/(?<!\\)\$(?!\$)([^$\n]+?)(?<!\\)\$/g, (match: string, tex: string) => {
    if (!tex.trim() || /^\s|\s$/.test(tex)) return match
    // U+FFFC 是编辑器序列化时留下的占位符，不是合法 TeX，原样保留为文本
    if (tex.includes('\uFFFC')) return match
    return keep(renderTex(tex, false))
  })

  // 3. 图片、链接（在转义前解析，才能正确取出原始 URL）
  text = text.replace(/!\[([^\]]*)\]\(([^)\s]+)\)/g, (_match, alt: string, url: string) =>
    keep(renderImage(alt, url))
  )
  text = text.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_match, label: string, url: string) =>
    keep(renderLink(label, url))
  )

  // 4. 剩余纯文本转义，再处理强调标记
  text = escapeHtml(text)
  text = text.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
  text = text.replace(/__([^_]+)__/g, '<strong>$1</strong>')
  text = text.replace(/(^|[^*])\*([^*\n]+)\*(?!\*)/g, '$1<em>$2</em>')
  text = text.replace(/(^|[^_])_([^_\n]+)_(?!_)/g, '$1<em>$2</em>')
  text = text.replace(/~~([^~]+)~~/g, '<del>$1</del>')

  // 5. 还原占位内容
  return text.replace(/\u0000(\d+)\u0000/g, (_match, index: string) => stash[Number(index)] ?? '')
}

function parseTableRow(line: string): string[] {
  let content = line.trim()
  if (content.startsWith('|')) content = content.slice(1)
  if (content.endsWith('|')) content = content.slice(0, -1)
  return content.split('|').map((cell) => cell.trim())
}

function isTableSeparator(line: string): boolean {
  if (!line.includes('|')) return false
  const cells = parseTableRow(line)
  return cells.length > 0 && cells.every((cell) => /^:?-{2,}:?$/.test(cell))
}

function startsBlock(line: string): boolean {
  const text = line.trim()
  return (
    /^ {0,3}(`{3,}|~{3,})/.test(line) ||
    /^ {0,3}#{1,6}\s/.test(line) ||
    /^ {0,3}>/.test(line) ||
    /^ {0,3}[-*+]\s+/.test(line) ||
    /^ {0,3}\d+[.)]\s+/.test(line) ||
    text.startsWith('$$') ||
    /^ {0,3}([-*_])\s*(?:\1\s*){2,}$/.test(text)
  )
}

function renderParagraph(lines: string[]): string {
  const text = lines
    .map((line) => line.replace(/\s+$/, ''))
    .join(' ')
    .trim()
  return text ? `<p>${renderInline(text)}</p>` : ''
}

export function renderMarkdown(source: string): MarkdownRenderResult {
  const normalized = (source ?? '').replace(/\r\n?/g, '\n')
  const lines = normalized.split('\n')
  const out: string[] = []
  const codes: CodeBlockRef[] = []
  let index = 0

  while (index < lines.length) {
    const line = lines[index]
    const trimmed = line.trim()

    if (!trimmed) {
      index += 1
      continue
    }

    // ---- 独立的换行标签（Crepe 序列化硬换行的形式） ----
    if (/^<br\s*\/?>$/i.test(trimmed)) {
      out.push('<br />')
      index += 1
      continue
    }

    // ---- 围栏代码块 ----
    const fence = /^ {0,3}(`{3,}|~{3,})(.*)$/.exec(line)
    if (fence) {
      const marker = fence[1][0]
      const info = fence[2].trim()
      const lang = info.split(/\s+/)[0] ?? ''
      const body: string[] = []
      index += 1
      let closed = false
      const closing = new RegExp(`^ {0,3}${marker === '`' ? '`' : '~'}{${fence[1].length},}\\s*$`)
      while (index < lines.length) {
        if (closing.test(lines[index])) {
          closed = true
          index += 1
          break
        }
        body.push(lines[index])
        index += 1
      }
      const code = body.join('\n')
      const key = `code-${codes.length}-${hashString(`${lang}\u0000${code}`)}`
      codes.push({ key, lang, code, open: !closed })
      out.push(
        `<pre class="md-code" data-code-key="${key}"><code class="md-code-pending">${escapeHtml(code)}</code></pre>`
      )
      continue
    }

    // ---- 块级公式 $$...$$ ----
    if (trimmed.startsWith('$$')) {
      const single = /^\$\$([\s\S]+)\$\$$/.exec(trimmed)
      if (single) {
        out.push(`<div class="md-math-block">${renderTex(single[1], true)}</div>`)
        index += 1
        continue
      }
      const body: string[] = []
      index += 1
      while (index < lines.length) {
        if (lines[index].trim() === '$$') {
          index += 1
          break
        }
        body.push(lines[index])
        index += 1
      }
      out.push(`<div class="md-math-block">${renderTex(body.join('\n'), true)}</div>`)
      continue
    }

    // ---- 标题 ----
    const heading = /^(#{1,6})\s+(.*)$/.exec(line)
    if (heading) {
      const level = heading[1].length
      out.push(`<h${level}>${renderInline(heading[2])}</h${level}>`)
      index += 1
      continue
    }

    // ---- 分隔线 ----
    if (/^ {0,3}([-*_])\s*(?:\1\s*){2,}$/.test(trimmed)) {
      out.push('<hr />')
      index += 1
      continue
    }

    // ---- 引用 ----
    if (/^ {0,3}>/.test(line)) {
      const body: string[] = []
      while (index < lines.length && /^ {0,3}>/.test(lines[index])) {
        body.push(lines[index].replace(/^ {0,3}>\s?/, ''))
        index += 1
      }
      out.push(`<blockquote>${renderParagraph(body)}</blockquote>`)
      continue
    }

    // ---- GFM 表格 ----
    if (line.includes('|') && index + 1 < lines.length && isTableSeparator(lines[index + 1])) {
      const headers = parseTableRow(line)
      index += 2
      const rows: string[][] = []
      while (index < lines.length && lines[index].trim() && lines[index].includes('|')) {
        rows.push(parseTableRow(lines[index]))
        index += 1
      }
      const headHtml = headers.map((cell) => `<th>${renderInline(cell)}</th>`).join('')
      const bodyHtml = rows
        .map((row) => {
          const cells = headers.map((_, cellIndex) => `<td>${renderInline(row[cellIndex] ?? '')}</td>`)
          return `<tr>${cells.join('')}</tr>`
        })
        .join('')
      out.push(
        `<div class="md-table-wrap"><table class="md-table"><thead><tr>${headHtml}</tr></thead><tbody>${bodyHtml}</tbody></table></div>`
      )
      continue
    }

    // ---- 列表（单层） ----
    const unordered = /^ {0,3}[-*+]\s+(.*)$/.exec(line)
    const ordered = /^ {0,3}\d+[.)]\s+(.*)$/.exec(line)
    if (unordered || ordered) {
      const isOrdered = !unordered
      const items: string[] = []
      while (index < lines.length) {
        const match = isOrdered
          ? /^ {0,3}\d+[.)]\s+(.*)$/.exec(lines[index])
          : /^ {0,3}[-*+]\s+(.*)$/.exec(lines[index])
        if (!match) break
        items.push(`<li>${renderInline(match[1])}</li>`)
        index += 1
      }
      const tag = isOrdered ? 'ol' : 'ul'
      out.push(`<${tag}>${items.join('')}</${tag}>`)
      continue
    }

    // ---- 段落 ----
    const paragraph: string[] = []
    while (index < lines.length) {
      const current = lines[index]
      if (!current.trim()) break
      if (paragraph.length > 0 && startsBlock(current)) break
      paragraph.push(current)
      index += 1
    }
    out.push(renderParagraph(paragraph))
  }

  return { html: out.join('\n'), codes }
}
