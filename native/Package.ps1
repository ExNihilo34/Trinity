#Requires -Version 7.4
[CmdletBinding()]
param([switch]$UseBuilt, [string]$Destination=(Split-Path $PSScriptRoot -Parent))
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$version='3.0.10'
$name="Trinity-Native-v$version"
$release=Join-Path $Destination "releases\$name"
$backup=Join-Path $Destination "Backups\$name"
if((Test-Path -LiteralPath $release) -or (Test-Path -LiteralPath $backup)){
    throw 'This release already exists. Supply a fresh folder with -Destination to keep both copies.'
}
if(!$UseBuilt){
    & "$PSScriptRoot\windows\Build.ps1"
    & "$PSScriptRoot\mobile\Build.ps1"
}
function New-TrinityArchive([string]$Root,[string]$Folder,[string]$Filename,[IO.FileInfo[]]$Files){
    $path=Join-Path $backup $Filename
    $expected=@{}
    $zip=[IO.Compression.ZipFile]::Open($path,[IO.Compression.ZipArchiveMode]::Create)
    try{
        foreach($file in $Files){
            if($file.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)){throw 'Unexpected link in release files.'}
            $relative=[IO.Path]::GetRelativePath($Root,$file.FullName).Replace('\','/')
            if($relative.StartsWith('../')){throw 'File outside release folder.'}
            $key="$Folder/$relative"
            $expected[$key]=(Get-FileHash -LiteralPath $file.FullName).Hash
            [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$file.FullName,$key,[IO.Compression.CompressionLevel]::Optimal)
        }
    }finally{$zip.Dispose()}
    $zip=[IO.Compression.ZipFile]::OpenRead($path)
    try{
        if(!$expected.Count -or $zip.Entries.Count -ne $expected.Count){throw 'Incorrect archive entry count.'}
        foreach($entry in $zip.Entries){
            $inputFile=$entry.Open()
            try{$actual=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($inputFile))}
            finally{$inputFile.Dispose()}
            if($expected[$entry.FullName] -ne $actual){throw "Failed to verify $($entry.FullName)"}
        }
    }finally{$zip.Dispose()}
    $hash=(Get-FileHash -LiteralPath $path).Hash.ToLowerInvariant()
    Set-Content -LiteralPath ($path+'.sha256') -Value "$hash  $Filename" -Encoding ascii
    Write-Output "Verified $Filename ($($expected.Count) files)"
}
foreach($dir in $release,$backup){[void][IO.Directory]::CreateDirectory($dir)}
foreach($module in @('windows','mobile')){
    $app=if($module -eq 'windows'){"Trinity-Windows-v$version"}else{"Trinity-Companion-v$version"}
    $built=Join-Path $PSScriptRoot "$module\dist\$app"
    $output=Join-Path $release $app
    $exe=Join-Path $built "$app.exe"
    if((Get-Item -LiteralPath $exe).VersionInfo.ProductVersion.Split('+')[0] -ne $version){throw "Incorrect version of $app"}
    $required=@("$app.exe","$app.dll","$app.deps.json","$app.runtimeconfig.json",'README.md')
    if($module -eq 'mobile'){
        $required+="$app.staticwebassets.endpoints.json"
        foreach($asset in 'app.js','app.css','index.html'){
            $required+="wwwroot\$asset"
            foreach($end in '.br','.gz'){
                if(Test-Path -LiteralPath "$built\wwwroot\$asset$end"){$required+="wwwroot\$asset$end"}
            }
        }
    }
    foreach($item in $required){
        $to=Join-Path $output $item
        [void][IO.Directory]::CreateDirectory((Split-Path $to -Parent))
        [IO.File]::Copy((Join-Path $built $item),$to,$false)
    }
    New-TrinityArchive $output $app "$app-x64.zip" (Get-ChildItem -LiteralPath $output -File -Recurse)
}
$source=Get-ChildItem -LiteralPath $PSScriptRoot -File -Recurse -Force | Where-Object {
    $relative=[IO.Path]::GetRelativePath($PSScriptRoot,$_.FullName)
    $relative -notmatch '(^|[\\/])(bin|obj|dist|build|\.build|\.qa|packages|Backups|releases)[\\/]' -and
    ($_.Name -eq '.gitignore' -or $_.Extension -in '.cs','.csproj','.xaml','.ps1','.Config','.md','.png','.js','.cjs','.css','.html','.swift','.command','.sh','.plist')
}
New-TrinityArchive $PSScriptRoot $name "$name-source.zip" $source
Copy-Item -LiteralPath "$PSScriptRoot\START HERE.md" -Destination $release
Write-Output "Ready in $release"
