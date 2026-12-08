/**
 * Shiki 代码高亮（按需增量）。
 *
 * 设计要点：
 * 1. 使用 fine-grained bundle：只注册本项目需要的语言与两套主题，
 *    不把 360 种语言全部打进构建产物（比 `shiki/bundle/web` 小得多）；
 * 2. 高亮器是模块级单例，第一次真正需要时才 `import()`，Vite 会切成独立 chunk；
 * 3. 高亮结果按 `lang + code` 缓存。聊天流式输出时文本每 ~20ms 增长一次，
 *    只要代码块内容没变化就直接命中缓存，不会反复重新解析同一段代码；
 * 4. 双主题输出 CSS 变量（--shiki-light / --shiki-dark），切换主题不重新高亮。
 */
import type { HighlighterCore } from 'shiki/core'

const LANGS = {
  typescript: () => import('shiki/langs/typescript.mjs'),
  javascript: () => import('shiki/langs/javascript.mjs'),
  tsx: () => import('shiki/langs/tsx.mjs'),
  jsx: () => import('shiki/langs/jsx.mjs'),
  vue: () => import('shiki/langs/vue.mjs'),
  python: () => import('shiki/langs/python.mjs'),
  java: () => import('shiki/langs/java.mjs'),
  bash: () => import('shiki/langs/bash.mjs'),
  shell: () => import('shiki/langs/shell.mjs'),
  json: () => import('shiki/langs/json.mjs'),
  css: () => import('shiki/langs/css.mjs'),
  html: () => import('shiki/langs/html.mjs'),
  sql: () => import('shiki/langs/sql.mjs'),
  xml: () => import('shiki/langs/xml.mjs'),
  go: () => import('shiki/langs/go.mjs'),
  rust: () => import('shiki/langs/rust.mjs'),
  yaml: () => import('shiki/langs/yaml.mjs'),
  markdown: () => import('shiki/langs/markdown.mjs'),
  diff: () => import('shiki/langs/diff.mjs')
} as const

const LANG_NAMES = Object.keys(LANGS) as Array<keyof typeof LANGS>

/** 常见别名 → 已注册语言名。 */
const ALIASES: Record<string, keyof typeof LANGS> = {
  js: 'javascript',
  mjs: 'javascript',
  cjs: 'javascript',
  ts: 'typescript',
  mts: 'typescript',
  cts: 'typescript',
  py: 'python',
  sh: 'bash',
  zsh: 'bash',
  shellscript: 'shell',
  yml: 'yaml',
  md: 'markdown',
  htm: 'html',
  jsonc: 'json',
  json5: 'json',
  mysql: 'sql',
  postgres: 'sql'
}

const MAX_CACHE_ENTRIES = 240
const cache = new Map<string, string>()
let highlighterPromise: Promise<HighlighterCore> | null = null

function cacheKey(lang: string, code: string): string {
  return `${lang}\u0000${code}`
}

function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

async function loadHighlighter(): Promise<HighlighterCore> {
  if (highlighterPromise) return highlighterPromise
  highlighterPromise = (async () => {
    const [{ createHighlighterCore }, { createJavaScriptRegexEngine }, themes] = await Promise.all([
      import('shiki/core'),
      import('shiki/engine/javascript'),
      Promise.all([
        import('shiki/themes/github-light.mjs'),
        import('shiki/themes/github-dark.mjs')
      ])
    ])
    const langs = await Promise.all(LANG_NAMES.map((name) => LANGS[name]()))
    return createHighlighterCore({
      themes: [themes[0].default, themes[1].default],
      langs: langs.map((mod) => mod.default),
      engine: createJavaScriptRegexEngine()
    })
  })().catch((error: unknown) => {
    // 失败后允许下次重试，避免一次解析异常永久禁用高亮
    highlighterPromise = null
    throw error
  })
  return highlighterPromise
}

/** 同步读取缓存；没有则返回 null（流式渲染时先展示纯文本，命中缓存再替换）。 */
export function peekHighlight(lang: string, code: string): string | null {
  return cache.get(cacheKey(lang, code)) ?? null
}

function resolveLang(highlighter: HighlighterCore, lang: string): string {
  const normalized = lang.trim().toLowerCase()
  if (!normalized) return 'text'
  const aliased = ALIASES[normalized] ?? normalized
  const loaded = highlighter.getLoadedLanguages() as string[]
  return loaded.includes(aliased) ? aliased : 'text'
}

/** 高亮一段代码；失败时回退为转义后的纯文本，永远不抛给渲染层。 */
export async function highlightCode(lang: string, code: string): Promise<string> {
  const key = cacheKey(lang, code)
  const cached = cache.get(key)
  if (cached) return cached

  let html: string
  try {
    const highlighter = await loadHighlighter()
    html = highlighter.codeToHtml(code, {
      lang: resolveLang(highlighter, lang),
      themes: { light: 'github-light', dark: 'github-dark' },
      defaultColor: false
    })
  } catch {
    html = `<pre class="shiki shiki-fallback"><code>${escapeHtml(code)}</code></pre>`
  }

  if (cache.size >= MAX_CACHE_ENTRIES) {
    const oldest = cache.keys().next().value
    if (oldest !== undefined) cache.delete(oldest)
  }
  cache.set(key, html)
  return html
}
