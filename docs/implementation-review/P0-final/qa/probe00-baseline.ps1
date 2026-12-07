$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'
$log  = @()

function Call([string]$method, [string]$path, [string]$token, $bodyObj, [string]$rawBody, [string]$contentType) {
  $hdr = @{}
  if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 60; UseBasicParsing = $true }
  if ($bodyObj -ne $null) {
    $params['ContentType'] = 'application/json; charset=utf-8'
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes(($bodyObj | ConvertTo-Json -Depth 10))
  }
  if (-not [string]::IsNullOrEmpty($rawBody)) {
    $params['ContentType'] = $contentType
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes($rawBody)
  }
  try {
    $resp = Invoke-WebRequest @params
    return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content }
  } catch {
    if ($_.Exception.Response) {
      $code = [int]$_.Exception.Response.StatusCode
      try { $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt = $sr.ReadToEnd() } catch { $txt = '' }
      return [pscustomobject]@{ status = $code; body = $txt }
    }
    return [pscustomobject]@{ status = -1; body = 'CONNECTION_FAILED: ' + $_.Exception.Message }
  }
}
function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b = $r.body; if ($b.Length -gt 1200) { $b = $b.Substring(0,1200) + '...' }; return "[$($r.status)] $b" }

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'; $tadm = Login 'demo_admin'
$log += "TOKENS alice=$($ta.Length) bob=$($tb.Length) admin=$($tadm.Length)"

$log += "`n### GET /auth/me (alice)"
$log += S (Call 'GET' '/api/v1/auth/me' $ta)
$log += "`n### GET /auth/grants?status=ACTIVE&limit=50"
$log += S (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)
$log += "`n### GET /workspace/apps"
$log += S (Call 'GET' '/api/v1/workspace/apps' $ta)
$log += "`n### GET /extensions/tools"
$log += S (Call 'GET' '/api/v1/extensions/tools' $ta)
$log += "`n### GET /providers"
$log += S (Call 'GET' '/api/v1/providers' $ta)
$log += "`n### GET /files?limit=5"
$log += S (Call 'GET' '/api/v1/files?limit=5' $ta)
$log += "`n### GET /kb/bases"
$log += S (Call 'GET' '/api/v1/kb/bases' $ta)
$log += "`n### GET /chat/sessions?limit=5"
$log += S (Call 'GET' '/api/v1/chat/sessions?limit=5' $ta)
$log += "`n### GET /memories?limit=5"
$log += S (Call 'GET' '/api/v1/memories?limit=5' $ta)
$log += "`n### GET /tasks/runs?limit=5"
$log += S (Call 'GET' '/api/v1/tasks/runs?limit=5' $ta)
$log += "`n### GET /workspace/notifications?limit=5"
$log += S (Call 'GET' '/api/v1/workspace/notifications?limit=5' $ta)
$log += "`n### 未匹配路由（DEF-006 回归）"
$log += S (Call 'GET' '/api/v1/definitely-not-a-route' $ta)
$log += "`n### GET /tools/timers（DEF-007 回归，预期 405）"
$log += S (Call 'GET' '/api/v1/tools/timers' $ta)
$log += "`n### GET /kb/documents 缺 kbId（DEF-004 回归，预期 400）"
$log += S (Call 'GET' '/api/v1/kb/documents' $ta)
$log += "`n### POST /tasks/runs sourceType=BOGUS（DEF-008 回归，预期 400）"
$log += S (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal = '回归探测'; sourceType = 'BOGUS' })
$log += "`n### DELETE /memories/xxx 缺 expectedVersion（DEF-005 回归，预期 400）"
$log += S (Call 'DELETE' '/api/v1/memories/mem_not_exist' $ta)

$log -join "`n" | Set-Content -LiteralPath "$dir\00-baseline.txt" -Encoding utf8
"WROTE 00-baseline.txt"
