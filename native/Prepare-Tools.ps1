#Requires -Version 7.4
<#
.SYNOPSIS
Prepare a new Windows release folder for native rendering without a Java installation.
.DESCRIPTION
By default this only copies the two verified, local media tools. Run after Package.ps1.
-InstallAI opts into a large download from the parent repository's pinned installer.
#>
[CmdletBinding()]
param(
    [string]$ReleaseFolder=(Join-Path (Split-Path $PSScriptRoot -Parent) 'releases\Trinity-Native-v3.0.10'),
    [string]$MediaSource=(Join-Path (Split-Path $PSScriptRoot -Parent) 'bin'),
    [switch]$InstallAI,
    [switch]$VerifyOnly
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
function Resolve-TrinityLocalDirectory([string]$Directory){
    $path=(Get-Item -LiteralPath $Directory -Force).FullName
    if($path -notmatch '^[A-Za-z]:\\' -or [IO.DriveInfo]::new([IO.Path]::GetPathRoot($path)).DriveType -eq 'Network'){
        throw 'Use a folder on a local Windows drive.'
    }
    for($node=[IO.DirectoryInfo]::new($path);$null -ne $node;$node=$node.Parent){
        if(!$node.Exists -or $node.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)){throw 'Use an ordinary folder without links.'}
    }
    return $path
}
$release=Resolve-TrinityLocalDirectory $ReleaseFolder
$app=Join-Path $release 'Trinity-Windows-v3.0.10\Trinity-Windows-v3.0.10.exe'
if(!(Test-Path -LiteralPath $app -PathType Leaf)){throw 'Run Package.ps1 first, then select the folder containing the Windows app folder.'}
if($InstallAI -and $VerifyOnly){throw 'Choose verification or installation.'}
$tools=@{
    'ffmpeg.exe'='ED8F66CB877087A96F5BBB40A2944F0E764F2AD8870D5CB647360D912E62BC07'
    'ffprobe.exe'='DF0199F606FAA88E9AD192732A7C3987ACFB647663534C297772E17730611A08'
}
function Test-TrinityMediaFile([string]$Path,[string]$Expected){
    $file=Get-Item -LiteralPath $Path -Force
    if($file.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint) -or (Get-FileHash -LiteralPath $file.FullName).Hash -ne $Expected){
        throw "Unrecognized media tool $($file.Name). Restore the pinned build."
    }
}
$engine=Join-Path $release 'Trinity-v2.81.0'
$bin=Join-Path $engine 'bin'
foreach($dir in $engine,$bin){
    if(Test-Path -LiteralPath $dir){[void](Resolve-TrinityLocalDirectory $dir)}
}
if(!$VerifyOnly){
    $source=Resolve-TrinityLocalDirectory $MediaSource
    foreach($key in $tools.Keys){Test-TrinityMediaFile (Join-Path $source $key) $tools[$key]}
    [void][IO.Directory]::CreateDirectory($bin)
    foreach($key in $tools.Keys){
        $target=Join-Path $bin $key
        if(!(Test-Path -LiteralPath $target)){
            [IO.File]::Copy((Join-Path $source $key),$target,$false)
        }
    }
}
foreach($key in $tools.Keys){Test-TrinityMediaFile (Join-Path $bin $key) $tools[$key]}
Write-Output 'Media tools verified. Native camera moves, grades, frames and Lanczos are ready.'
if($InstallAI){
    $installer=Join-Path (Split-Path $PSScriptRoot -Parent) 'Install-LocalAI.ps1'
    if(!(Test-Path -LiteralPath $installer -PathType Leaf)){throw 'Use the full Trinity repository to install Local AI.'}
    if(Test-Path -LiteralPath (Join-Path $release 'java-tools')){throw 'This folder already has local tools. Use a fresh release for initial setup.'}
    # That installer resolves ../java-tools relative to its script directory.
    $script=Join-Path $engine ('setup-'+[Guid]::NewGuid().ToString('N')+'.ps1')
    [IO.File]::Copy($installer,$script,$false)
    try{& $script}finally{[IO.File]::Delete($script)}
}
