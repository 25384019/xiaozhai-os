$ErrorActionPreference='Continue'
$out='E:\java-training\workspace\docs\implementation-review\api'
$base='http://127.0.0.1:8080/api/v1'
$tokA = (Get-Content "$out\_tokA.txt" -Raw).Trim()
$tokB = (Get-Content "$out\_tokB.txt" -Raw).Trim()
$tokM = (Get-Content "$out\_tokM.txt" -Raw).Trim()

function Req($method,$path,$token,$bodyPath=$null,$extraHeaders=@{}){
  $args = @('-s','-o','NUL','-w','%{http_code}','-X',$method,"$base$path")
  if($token){ $args += @('-H',"Authorization: Bearer $token") }
  foreach($k in $extraHeaders.Keys){ $args += @('-H',"${k}: $($extraHeaders[$k])") }
  if($bodyPath){ $args += @('-H','Content-Type: application/json','--data-binary',"@$bodyPath") }
  $code = & curl.exe @args
  return [int]$code
}
function ReqBody($method,$path,$token,$bodyPath=$null){
  $a = @('-s','-X',$method,"$base$path")
  if($token){ $a += @('-H',"Authorization: Bearer $token") }
  if($bodyPath){ $a += @('-H','Content-Type: application/json','--data-binary',"@$bodyPath") }
  return (& curl.exe @a)
}
function WriteBody($name,$content){
  $f="$out\_b_$name.json"
  [IO.File]::WriteAllText($f,$content,(New-Object Text.UTF8Encoding($false)))
  return $f
}

$results=@()
# ---------- GET list sweep as alice ----------
$gets = @('/auth/me','/auth/grants','/auth/approvals','/workspace/apps','/workspace/recent','/workspace/notifications','/files','/kb/bases','/chat/sessions','/memories','/providers','/tasks/todos','/tasks/runs','/extensions/tools','/music/tracks','/sys/health','/sys/audit-events')
foreach($p in $gets){
  $body = ReqBody 'GET' $p $tokA
  $code = Req 'GET' $p $tokA
  $keys=''; $cnt=''
  try{ $o=$body|ConvertFrom-Json; if($o -is [pscustomobject]){$keys=($o.PSObject.Properties.Name -join ',')}; if($o.PSObject.Properties.Name -contains 'items'){$cnt="items=$($o.items.Count)"} }catch{}
  $results += [pscustomobject]@{method='GET';path=$p;status=$code;keys=$keys;info=$cnt;token='alice'}
  "{0,-42} {1,-4} [{2}] {3}" -f $p,$code,$keys,$cnt
}
$results | ConvertTo-Json -Depth 5 | Set-Content -Encoding UTF8 "$out\_sweep_get.json"