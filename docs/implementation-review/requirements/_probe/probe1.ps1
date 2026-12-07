$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\requirements\_probe'

function Call([string]$method, [string]$path, [string]$token, $bodyObj) {
  $hdr = @{}
  if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{
    Uri = "$base$path"; Method = $method; Headers = $hdr
    TimeoutSec = 30; UseBasicParsing = $true
  }
  if ($bodyObj -ne $null) {
    $params['ContentType'] = 'application/json; charset=utf-8'
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes(($bodyObj | ConvertTo-Json -Depth 8))
  }
  for ($i = 0; $i -lt 3; $i++) {
    try {
      $resp = Invoke-WebRequest @params
      return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content }
    } catch {
      if ($_.Exception.Response) {
        $code = [int]$_.Exception.Response.StatusCode
        $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream())
        $txt = $sr.ReadToEnd()
        return [pscustomobject]@{ status = $code; body = $txt }
      }
      Start-Sleep -Milliseconds 800
    }
  }
  return [pscustomobject]@{ status = -1; body = 'CONNECTION_FAILED' }
}

function Login([string]$u) {
  $r = Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }
  $j = $r.body | ConvertFrom-Json
  return $j.accessToken
}

$ta = Login 'demo_alice'
$tb = Login 'demo_bob'
"LOGIN alice status token_len=$($ta.Length)"
"LOGIN bob   status token_len=$($tb.Length)"
$ta | Set-Content -LiteralPath "$dir\ta.txt" -NoNewline
$tb | Set-Content -LiteralPath "$dir\tb.txt" -NoNewline

$paths = @(
  '/api/v1/auth/me',
  '/api/v1/files?limit=10',
  '/api/v1/kb/bases',
  '/api/v1/kb/folders?kbId=kbb_alice_default',
  '/api/v1/memories?limit=10',
  '/api/v1/chat/sessions?limit=10',
  '/api/v1/providers',
  '/api/v1/tasks/todos?limit=10',
  '/api/v1/tasks/runs?limit=10',
  '/api/v1/auth/grants?status=ACTIVE&limit=20',
  '/api/v1/auth/approvals?status=PENDING&limit=20',
  '/api/v1/extensions/tools',
  '/api/v1/music/tracks?limit=10',
  '/api/v1/sys/health',
  '/api/v1/sys/audit-events?limit=5',
  '/api/v1/workspace/apps',
  '/api/v1/workspace/recent',
  '/api/v1/workspace/notifications?limit=5'
)

$rows = @()
foreach ($p in $paths) {
  $ra = Call 'GET' $p $ta $null
  $rb = Call 'GET' $p $tb $null
  $ba = $ra.body; $bb = $rb.body
  if ($ba.Length -gt 900) { $ba = $ba.Substring(0,900) }
  if ($bb.Length -gt 500) { $bb = $bb.Substring(0,500) }
  $rows += "===== $p`n-- alice [$($ra.status)]: $ba`n-- bob   [$($rb.status)]: $bb`n"
  "$p  alice=$($ra.status) bob=$($rb.status)"
}
$rows -join "`n" | Set-Content -LiteralPath "$dir\probe1.out.txt" -Encoding utf8