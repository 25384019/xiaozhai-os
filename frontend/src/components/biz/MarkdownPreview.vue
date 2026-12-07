<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ markdown: string }>()

/**
 * 极简 Markdown 渲染器（零依赖，避免引入第三方包）。
 * 先整体 HTML 转义，再拼接受控标签，保证不会执行用户输入里的脚本。
 */
function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function renderInline(value: string): string {
  return value
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')
    .replace(
      /\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g,
      '<a href="$2" target="_blank" rel="noreferrer noopener">$1</a>'
    )
}

const html = computed(() => {
  const source = escapeHtml(props.markdown || '')
  const lines = source.split(/\r?\n/)
  const out: string[] = []
  const codeLines: string[] = []
  let paragraphLines: string[] = []
  let listType: 'ul' | 'ol' | null = null
  let inCode = false

  const flushParagraph = () => {
    if (paragraphLines.length > 0) {
      out.push(`<p>${renderInline(paragraphLines.join(' '))}</p>`)
      paragraphLines = []
    }
  }

  const closeList = () => {
    if (listType) {
      out.push(`</${listType}>`)
      listType = null
    }
  }

  const openList = (type: 'ul' | 'ol') => {
    if (listType !== type) {
      closeList()
      out.push(`<${type}>`)
      listType = type
    }
  }

  lines.forEach((line) => {
    if (line.trim().startsWith('```')) {
      if (inCode) {
        out.push(`<pre><code>${codeLines.join('\n')}</code></pre>`)
        codeLines.length = 0
        inCode = false
      } else {
        flushParagraph()
        closeList()
        inCode = true
      }
      return
    }
    if (inCode) {
      codeLines.push(line)
      return
    }
    if (!line.trim()) {
      flushParagraph()
      closeList()
      return
    }
    const heading = /^(#{1,6})\s+(.*)$/.exec(line)
    if (heading) {
      flushParagraph()
      closeList()
      const level = heading[1].length
      out.push(`<h${level}>${renderInline(heading[2])}</h${level}>`)
      return
    }
    if (/^(-{3,}|\*{3,})$/.test(line.trim())) {
      flushParagraph()
      closeList()
      out.push('<hr />')
      return
    }
    if (/^>\s?/.test(line)) {
      flushParagraph()
      closeList()
      out.push(`<blockquote>${renderInline(line.replace(/^>\s?/, ''))}</blockquote>`)
      return
    }
    const unordered = /^[-*]\s+(.*)$/.exec(line)
    if (unordered) {
      flushParagraph()
      openList('ul')
      out.push(`<li>${renderInline(unordered[1])}</li>`)
      return
    }
    const ordered = /^\d+\.\s+(.*)$/.exec(line)
    if (ordered) {
      flushParagraph()
      openList('ol')
      out.push(`<li>${renderInline(ordered[1])}</li>`)
      return
    }
    paragraphLines.push(line.trim())
  })

  if (inCode) {
    out.push(`<pre><code>${codeLines.join('\n')}</code></pre>`)
  }
  flushParagraph()
  closeList()
  return out.join('\n')
})
</script>

<template>
  <div class="md-preview" v-html="html" />
</template>

<style scoped>
.md-preview {
  font-size: 14px;
  line-height: 1.78;
  color: var(--ink, #17252d);
  word-break: break-word;
}

.md-preview :deep(h1),
.md-preview :deep(h2),
.md-preview :deep(h3),
.md-preview :deep(h4),
.md-preview :deep(h5),
.md-preview :deep(h6) {
  margin: 14px 0 8px;
  line-height: 1.4;
}

.md-preview :deep(h1) {
  font-size: 20px;
}

.md-preview :deep(h2) {
  font-size: 17px;
}

.md-preview :deep(h3) {
  font-size: 15px;
}

.md-preview :deep(p) {
  margin: 8px 0;
}

.md-preview :deep(ul),
.md-preview :deep(ol) {
  margin: 8px 0;
  padding-left: 22px;
}

.md-preview :deep(li) {
  margin: 3px 0;
}

.md-preview :deep(code) {
  background: var(--inset, #e8f0f3);
  color: var(--ink, #17252d);
  border-radius: 5px;
  padding: 1px 6px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
}

.md-preview :deep(pre) {
  background: var(--deep, #182a32);
  color: #e2edf0;
  border-radius: 10px;
  padding: 12px 14px;
  overflow-x: auto;
}

.md-preview :deep(pre code) {
  background: transparent;
  color: inherit;
  padding: 0;
}

.md-preview :deep(blockquote) {
  margin: 8px 0;
  padding: 7px 12px;
  border-left: 3px solid var(--accent-line, #42909c);
  background: var(--soft, rgba(255, 255, 255, 0.45));
  color: var(--secondary, #40545d);
  border-radius: 0 8px 8px 0;
}

.md-preview :deep(a) {
  color: var(--accent-ink, #215b67);
}

.md-preview :deep(hr) {
  border: none;
  border-top: 1px solid var(--line, rgba(62, 91, 105, 0.14));
  margin: 14px 0;
}
</style>
