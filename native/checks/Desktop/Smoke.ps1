#Requires -Version 7.4
[CmdletBinding()]
param(
    [string]$AppName,
    [string]$Executable,
    [switch]$RenderClose
)
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'

# The project may be checked out directly or as this workspace's nested Git clone.
$native=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$repo=Split-Path $native -Parent
$project=if((Split-Path $repo -Leaf) -eq '.trinity-upstream'){Split-Path $repo -Parent}else{$repo}
$runs=Join-Path $project '.runs'
$tools=Join-Path $runs 'desktop'

function Assert-TrinityTestPath([string]$Path) {
    $full=[IO.Path]::GetFullPath($Path)
    if(!$full.StartsWith($project+'\',[StringComparison]::OrdinalIgnoreCase) -or
        $full -notmatch '^[A-Za-z]:\\' -or $full.Substring(2).Contains(':')){
        throw 'Use an ordinary file inside this project.'
    }
    for($item=$full;$item -and $item -ne $project;$item=Split-Path $item -Parent){
        if((Test-Path -LiteralPath $item) -and
            (Get-Item -LiteralPath $item -Force).Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)){
            throw 'Use ordinary test folders without links.'
        }
    }
}

if($Executable){
    $Executable=[IO.Path]::GetFullPath($Executable,$PWD.Path)
    Assert-TrinityTestPath $Executable
    if(!$AppName){$AppName=[IO.Path]::GetFileNameWithoutExtension($Executable)}
}else{
    if(!$AppName){
        $xml=[xml][IO.File]::ReadAllText((Join-Path $native 'windows\Trinity.Windows.csproj'))
        $AppName=$xml.Project.PropertyGroup.AssemblyName
    }
    $Executable=Join-Path $native "windows\tests\Layout\bin\Release\net10.0-windows\win-x64\$AppName.exe"
}
if($AppName -cnotmatch '^Trinity-Windows-v([0-9]+\.[0-9]+\.[0-9]+)\z'){throw 'Choose a versioned Trinity Windows build.'}
$version=$Matches[1]
$stage=Join-Path $runs "DesktopCheck-v$version"
Assert-TrinityTestPath $Executable
Assert-TrinityTestPath $stage
Assert-TrinityTestPath $tools
if([IO.Path]::GetFileName($Executable) -ne "$AppName.exe" -or !(Test-Path -LiteralPath $Executable -PathType Leaf)){
    throw 'Build the matching Windows app first, or pass -Executable pointing to it.'
}
# Require the adjacent fixture so studio discovery never falls back to another installation.
foreach($relative in 'Trinity-v2.81.0\bin\ffmpeg.exe','Trinity-v2.81.0\bin\ffprobe.exe','java-tools\trinity-ai\engine\sd-cli.exe'){
    $fixture=Join-Path $runs $relative
    Assert-TrinityTestPath $fixture
    if(!(Test-Path -LiteralPath $fixture -PathType Leaf)){throw 'Prepare the isolated media and AI fixtures in .runs first.'}
}
$models=Join-Path $runs 'java-tools\trinity-ai\models'
Assert-TrinityTestPath $models
$fixtures=Get-ChildItem -LiteralPath $models -File -Filter '*.safetensors'
if(!$fixtures){throw 'The isolated model fixture is missing.'}
foreach($fixture in $fixtures){Assert-TrinityTestPath $fixture.FullName}
if($RenderClose){Assert-TrinityTestPath (Join-Path $runs 'Trinity-v2.81.0\output')}

$id=[Guid]::NewGuid().ToString('N')
$temp=Join-Path $tools "tmp\$id"
foreach($folder in $stage,$tools){
    Assert-TrinityTestPath $folder
    [void][IO.Directory]::CreateDirectory($folder)
}
$names=@("$AppName.exe","$AppName.dll","$AppName.runtimeconfig.json","$AppName.deps.json")
if(Get-ChildItem -LiteralPath $stage -Force | Where-Object {$_.Name -notin $names}){
    throw 'The dedicated desktop test directory contains unexpected files.'
}
foreach($name in $names){
    $source=Join-Path (Split-Path $Executable -Parent) $name
    $target=Join-Path $stage $name
    Assert-TrinityTestPath $source
    Assert-TrinityTestPath $target
    if(!(Test-Path -LiteralPath $source -PathType Leaf)){throw "Missing $name in the Windows build."}
    if($name -match '\.(exe|dll)$'){
        $info=[Diagnostics.FileVersionInfo]::GetVersionInfo($source)
        if($info.ProductName -ne 'Trinity for Windows' -or $info.ProductVersion.Split('+')[0] -ne $version){
            throw "Expected the matching Trinity build for $name."
        }
    }
    if($source -ne $target){
        $scratch=Join-Path $tools ([IO.Path]::GetRandomFileName())
        [IO.File]::Copy($source,$scratch)
        try{
            if((Get-FileHash -LiteralPath $source).Hash -ne (Get-FileHash -LiteralPath $scratch).Hash){
                throw 'A desktop test artifact failed its checksum.'
            }
            [IO.File]::Move($scratch,$target,$true)
        }finally{
            if(Test-Path -LiteralPath $scratch){Remove-Item -LiteralPath $scratch}
        }
    }
}

$vars=@{
    DOTNET_CLI_HOME="$tools\dotnet"
    DOTNET_ADD_GLOBAL_TOOLS_TO_PATH='0'
    DOTNET_GENERATE_ASPNET_CERTIFICATE='false'
    DOTNET_NOLOGO='1'
    DOTNET_CLI_TELEMETRY_OPTOUT='1'
    DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE='1'
    DOTNET_CLI_USE_MSBUILD_SERVER='0'
    UseSharedCompilation='false'
    NUGET_PACKAGES="$tools\packages"
    TEMP=$temp
    TMP=$temp
}
$old=@{}
$app=$null
$driver=$null
$stdout=Join-Path $temp 'driver.out'
$stderr=Join-Path $temp 'driver.err'
Assert-TrinityTestPath $temp
if(Test-Path -LiteralPath $temp){throw 'Desktop test scratch directory already exists.'}
[void][IO.Directory]::CreateDirectory($temp)
try{
    foreach($key in $vars.Keys){
        $old[$key]=[Environment]::GetEnvironmentVariable($key,'Process')
        [Environment]::SetEnvironmentVariable($key,$vars[$key],'Process')
    }
    dotnet build (Join-Path $PSScriptRoot 'Desktop.csproj') -c Release --artifacts-path "$tools\artifacts" -o "$tools\driver" --verbosity quiet
    if($LASTEXITCODE){throw 'Desktop test driver build failed.'}
    $app=Start-Process -FilePath (Join-Path $stage "$AppName.exe") -ArgumentList '--background-check' -WorkingDirectory $stage -WindowStyle Hidden -PassThru
    $arguments=@($app.Id,$app.StartTime.ToUniversalTime().Ticks,$version)
    if($RenderClose){$arguments+='--render-close'}
    $driver=Start-Process -FilePath "$tools\driver\TrinityDesktopChecks.exe" -ArgumentList $arguments -WorkingDirectory $project -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $seconds=if($RenderClose){70}else{30}
    if(!$driver.WaitForExit($seconds*1000)){throw "Desktop test exceeded the $seconds second limit."}
    $driver.WaitForExit()
    Get-Content -LiteralPath $stdout -Encoding utf8
    if($driver.ExitCode -ne 0){
        Get-Content -LiteralPath $stderr -Encoding utf8
        throw 'Desktop interaction test failed.'
    }
    if(!$app.WaitForExit(2000) -or $app.ExitCode -ne 0){throw 'Studio exit was not clean.'}
    Write-Output "Passed $AppName Windows desktop check."
}finally{
    $finished=$true
    foreach($process in $driver,$app){
        if($null -eq $process){continue}
        if(!$process.HasExited){
            if($process -eq $app){[void]$process.CloseMainWindow()}
            if(!$process.WaitForExit(3000)){$finished=$false}
        }
        $process.Dispose()
    }
    foreach($key in $old.Keys){[Environment]::SetEnvironmentVariable($key,$old[$key],'Process')}
    Assert-TrinityTestPath $temp
    if(!$finished){
        Write-Warning 'One test process is still active. Its scratch folder was preserved. No forced exit was requested.'
    }elseif((Resolve-Path -LiteralPath $temp).Path -eq (Join-Path $tools "tmp\$id")){
        Remove-Item -LiteralPath $temp -Recurse -Force
    }
}
