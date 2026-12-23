#Requires -Version 7.4
param([switch]$LocalAI,[switch]$QA)
$ErrorActionPreference="Stop"
$destination=if($QA){Join-Path $PSScriptRoot '.build\qa'}else{Join-Path $PSScriptRoot 'dist'}
$exe=Join-Path $destination 'Trinity-Companion-v3.0.10\Trinity-Companion-v3.0.10.exe'
$locations=@(
    $destination
    (Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Programs\Oracle')
    (Join-Path ([Environment]::GetFolderPath('UserProfile')) 'AppData\Local\Programs\Oracle')
)
$root=$locations | Where-Object {Test-Path -LiteralPath (Join-Path $_ 'Trinity-v2.81.0\Trinity-v2.81.0.jar')} | Select-Object -First 1
if(!$root){throw 'Trinity v2.81.0 must be installed for this check.'}
if(!(Test-Path -LiteralPath $exe -PathType Leaf)){throw 'Build the Companion first.'}
$engine=Join-Path $root 'java-tools\jre1.8.0_321\bin\java.exe'
$jar=Join-Path $root 'Trinity-v2.81.0\Trinity-v2.81.0.jar'
if((Get-FileHash -LiteralPath $engine).Hash -ne 'FAA5C6546D441AFD71EC9026B8AE1BB54578792340864F8E92B04960C6228DC2' -or
    (Get-FileHash -LiteralPath $jar).Hash -ne '799A8A45023FB2B69989E1F06452D29A35E9921414999048D106223DFE64EF7E'){
    throw 'Unexpected Trinity engine or Java runtime.'
}
foreach($port in 18792,18793){
 $listen=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,$port)
 try{$listen.ExclusiveAddressUse=$true;$listen.Start()}finally{$listen.Stop()}
}
$jobDir=Join-Path $PSScriptRoot ('.build\tests\companion-'+[Guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($jobDir)
$testEnvironment=@{JAVA_TOOL_OPTIONS=$null;_JAVA_OPTIONS=$null;JDK_JAVA_OPTIONS=$null;CLASSPATH=$null;FFREPORT=$null;TEMP=$jobDir;TMP=$jobDir}
$javaArgs=@('-Xmx512m','-Djava.awt.headless=true','-Dfile.encoding=UTF-8',('-Duser.home="'+$jobDir+'"'),('-Djava.io.tmpdir="'+$jobDir+'"'),('-Dtrinity.data="'+$jobDir+'\session"'),('-Dtrinity.profiles="'+$jobDir+'\profiles"'),'-jar',('"'+$jar+'"'),'--no-browser','--port','18793')
$origin="http://127.0.0.1:18792"
$headers=@{'Origin'=$origin;'X-Trinity'='1'}
$ProgressPreference='SilentlyContinue'
$server=$null
$helper=$null
try{
 $server=Start-Process -WindowStyle Hidden -WorkingDirectory $jobDir -FilePath $engine -ArgumentList $javaArgs -PassThru -Environment $testEnvironment
 $helper=Start-Process -WindowStyle Hidden -WorkingDirectory $jobDir -FilePath $exe -ArgumentList '--local-test' -PassThru -Environment $testEnvironment
 $watch=[Diagnostics.Stopwatch]::StartNew()
 $health=$null
 Start-Sleep -Milliseconds 1500
 do {
  if($helper.HasExited -or $server.HasExited){throw 'Test process exited'}
  try {
   $health=Invoke-RestMethod -Uri "$origin/api/health" -NoProxy -TimeoutSec 45
   if($health.java){break}
  } catch [System.Net.Http.HttpRequestException] {}
  Start-Sleep -Milliseconds 250
 } while($watch.Elapsed.TotalSeconds -lt 25)
 if(!$health.java){throw 'Timed out waiting for Java illustration engine'}
 foreach($endpoint in '/','/app.js','/app.css','/api/current','/api/health'){
  $res=Invoke-WebRequest -Uri "$origin$endpoint" -UseBasicParsing -NoProxy -TimeoutSec 45
  if(!$res.Headers['Content-Security-Policy'] -or ($res.Headers['Cache-Control'] -join '') -ne 'no-store'){throw "Headers $endpoint"}
 }
 $health=$res.Content|ConvertFrom-Json
 if(!$health.java){throw 'Java illustration engine offline'}
 $initial=Invoke-RestMethod -Uri "$origin/api/current" -NoProxy -TimeoutSec 8
 if($initial.status -ne 'idle' -or !$initial.revision){throw 'Missing new session revision'}
 $headers['X-Trinity-Revision']=[string]$initial.revision
 $upscale=@{Uri="$origin/api/upscale";Method='Post';ContentType='application/json';NoProxy=$true;TimeoutSec=40}
 $valid='{"factor":2}'
 foreach($reject in @(@{},@{'X-Trinity'='1'},@{Origin=$origin},@{Origin='https://invalid.example';'X-Trinity'='1'})){
  if((Invoke-WebRequest @upscale -Headers $reject -Body $valid -SkipHttpErrorCheck).StatusCode -ne 403){throw 'Upscaling access check'}
 }
 if((Invoke-WebRequest @upscale -Headers $headers -Body $valid -SkipHttpErrorCheck).StatusCode -ne 409){throw 'Missing picture'}
 foreach($invalid in '{}','null','{"factor":"4"}','{"factor":0}','{"factor":3}','{"factor":8}','{"factor":2,"factor":4}','{"factor":2,"id":"sample"}','{"factor":2,"path":"sample"}'){
  if((Invoke-WebRequest @upscale -Headers $headers -Body $invalid -SkipHttpErrorCheck).StatusCode -ne 400){throw 'Unexpected enlargement request accepted'}
 }
 foreach($case in @(@('/api/jobs',404),@("/api/image?revision=$($initial.revision)",404),@('/api/profiles',404),@('/api/current',403))){
  $h=if($case[1] -eq 403){@{Origin='https://invalid.example'}}else{@{}}
  $res=Invoke-WebRequest -Uri ($origin+$case[0]) -SkipHttpErrorCheck -Headers $h -NoProxy -TimeoutSec 8
  if($res.StatusCode -ne $case[1]){throw "Route failed $($case[0])"}
 }
 $body='{"prompt":"A city at night","renderer":"java","width":512,"height":512,"seed":0}'
 $post=@{Uri="$origin/api/create";Method='Post';ContentType='application/json';NoProxy=$true;TimeoutSec=15}
 if((Invoke-WebRequest @post -Body $body -SkipHttpErrorCheck).StatusCode -ne 403){throw 'Header enforcement'}
 if((Invoke-WebRequest @post -Headers $headers -Body ($body.Replace('512','2048')) -SkipHttpErrorCheck).StatusCode -ne 400){throw 'Limits'}
 $job=Invoke-RestMethod @post -Headers $headers -Body $body
 for($n=0;$n -lt 50 -and $job.status -notin @('completed','failed','cancelled');$n++){Start-Sleep -Milliseconds 200;$job=Invoke-RestMethod "$origin/api/current" -NoProxy -TimeoutSec 8}
 if($job.status -ne 'completed' -or $job.seed -ne 0){throw 'Job completion'}
 $imageUrl="$origin/api/image?revision=$($job.revision)"
 $image=Invoke-WebRequest -Uri $imageUrl -NoProxy -TimeoutSec 12
 if($image.Content.Length -lt 1024 -or $image.Content[0] -ne 137 -or $image.Content[1] -ne 80 -or $image.Content[18] -ne 2){throw 'PNG missing'}
 "PASS. Offline private session, three UI files, current job, no-store, blocked history, blocked wrong origin and missing header, size validation, 512px city render and PNG ($($image.Content.Length) bytes)."
 if((Invoke-WebRequest @upscale -Headers $headers -Body $valid -SkipHttpErrorCheck).StatusCode -ne 409){throw 'Stale image reference accepted'}
 if((Invoke-WebRequest @post -Headers $headers -Body $body -SkipHttpErrorCheck).StatusCode -ne 409){throw 'Stale creation accepted'}
 if((Invoke-WebRequest -Uri "$origin/api/cancel" -Method Post -ContentType 'application/json' -NoProxy -TimeoutSec 8 -Headers $headers -Body '{}' -SkipHttpErrorCheck).StatusCode -ne 409){throw 'Stale cancel accepted'}
 if((Invoke-WebRequest -Uri "$origin/api/image?revision=$($initial.revision)" -NoProxy -TimeoutSec 8 -SkipHttpErrorCheck).StatusCode -ne 409){throw 'Stale download accepted'}
 "PASS. Stale create, cancel, download and enlargement requests rejected."
 $seen=@{'Origin'=$origin;'X-Trinity'='1';'X-Trinity-Revision'=[string]$job.revision}
 foreach($factor in 2,4){
  $resized=Invoke-WebRequest @upscale -Headers $seen -Body (@{factor=$factor}|ConvertTo-Json -Compress)
  $data=$resized.Content
  if(($resized.Headers['Content-Type'] -join '') -ne 'image/png' -or ($resized.Headers['Cache-Control'] -join '') -ne 'no-store' -or ($resized.Headers['Content-Disposition'] -join '') -notmatch "Trinity-0-${factor}x.png"){throw 'PNG download headers'}
  if($data.Length -lt 1024 -or [Convert]::ToHexString($data,0,8) -ne '89504E470D0A1A0A'){throw 'Enlargement returned invalid PNG'}
  $dimension=512*$factor
  foreach($offset in 16,20){
   if([Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($data,$offset)) -ne $dimension){throw 'Unexpected enlarged dimensions'}
  }
  $kept=Invoke-WebRequest $imageUrl -NoProxy -TimeoutSec 12
  if(![System.Linq.Enumerable]::SequenceEqual([byte[]]$image.Content,[byte[]]$kept.Content)){throw 'Original pixels changed'}
  "PASS. ${factor}x enlargement $dimension x $dimension, no cache, current PNG unchanged."
 }

 if($LocalAI){
  if(!$health.local){throw 'Local AI unavailable. Check the selected model and Local only setting.'}
  $prompt='A small blue glass teapot on a pale wooden table, studio still life, soft side lighting'
  $body=@{prompt=$prompt;renderer='local';width=512;height=512;seed=3518;model=$health.model}
  foreach($kind in 'create','refine'){
   if($kind -eq 'refine'){$body.source=$true;$body.strength=0.25}
   $post.TimeoutSec=60
   $next=Invoke-RestMethod @post -Headers $seen -Body ($body|ConvertTo-Json -Compress)
   $seen['X-Trinity-Revision']=[string]$next.revision
   for($n=0;$n -lt 420 -and $next.status -notin @('completed','failed','cancelled');$n++){
    Start-Sleep -Milliseconds 500
    $next=Invoke-RestMethod "$origin/api/current" -NoProxy -TimeoutSec 15
   }
   if($next.status -ne 'completed' -or $next.seed -ne 3518){throw "Local render failed $kind $($next.status)"}
   $png=Invoke-WebRequest -Uri "$origin/api/image?revision=$($next.revision)" -NoProxy -TimeoutSec 15
   if($png.Content.Length -lt 1024 -or $png.Content[0] -ne 137 -or $png.Content[1] -ne 80){throw 'Missing local PNG'}
   [IO.File]::WriteAllBytes("$jobDir\$kind.png",$png.Content)
   "PASS Windows Local AI $kind $($png.Content.Length) bytes, 512 pixels, seed 3518"
  }
  "Output $jobDir"
 }
}finally{
 foreach($p in @($helper,$server)){if($p -and !$p.HasExited){$p.Kill();$p.WaitForExit()}}
}
