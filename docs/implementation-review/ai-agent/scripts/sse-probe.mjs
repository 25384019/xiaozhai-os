// SSE 探针：订阅 URL，收集全部事件（含 event 名 / id / data），超时或流结束即输出 JSON。
// 用法: node sse-probe.mjs <url> <bearerToken> [timeoutMs] [outFile]
import fs from 'node:fs';

const [url, token, timeoutMs = '60000', outFile] = process.argv.slice(2);
const controller = new AbortController();
const timer = setTimeout(() => controller.abort(), Number(timeoutMs));

const events = [];
let rawLines = 0;

function record(ev) {
  events.push(ev);
}

try {
  const res = await fetch(url, {
    headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' },
    signal: controller.signal,
  });
  console.log('HTTP', res.status, res.headers.get('content-type'));
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buf = '';
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    const parts = buf.split('\n');
    buf = parts.pop();
    for (const line of parts) {
      rawLines++;
      if (line.startsWith('event:')) record({ kind: 'event', name: line.slice(6).trim() });
      else if (line.startsWith('id:')) record({ kind: 'id', id: line.slice(3).trim() });
      else if (line.startsWith('data:')) record({ kind: 'data', data: line.slice(5).trim() });
      else if (line.startsWith(':')) record({ kind: 'comment', text: line });
    }
  }
} catch (e) {
  console.log('STREAM END:', e.name, e.message);
} finally {
  clearTimeout(timer);
}

// 合并成「每个事件一个对象」的易读结构
const frames = [];
let cur = null;
for (const e of events) {
  if (e.kind === 'id') {
    cur = { id: e.id, event: null, data: null };
    frames.push(cur);
  } else if (e.kind === 'event') {
    // 注意：部分终态帧（task.stream.end）不带 id 行，若当前帧已有 event 名则另起一帧，
    // 否则会把前一个事件（如 task.completed）覆盖掉。
    if (!cur || cur.event !== null) {
      cur = { id: null, event: null, data: null };
      frames.push(cur);
    }
    cur.event = e.name;
  } else if (e.kind === 'data') {
    if (!cur) {
      cur = { id: null, event: null, data: null };
      frames.push(cur);
    }
    cur.data = e.data;
  }
}

const summary = { url, rawLines, frameCount: frames.length, events: frames.map(f => f.event), frames };
console.log(JSON.stringify(summary, null, 2));
if (outFile) fs.writeFileSync(outFile, JSON.stringify(summary, null, 2), 'utf8');