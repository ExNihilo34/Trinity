#Requires -Version 7.2
# Builds Trinity into dist/Trinity-v<version>. Works offline.
[CmdletBinding()]
param([switch]$Test, [switch]$Render)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'; $env:DOTNET_NOLOGO = '1'
$root = $PSScriptRoot
$version = ([xml](Get-Content -Raw "$root/studio/Trinity.csproj")).Project.PropertyGroup.Version
if ((Get-Content -Raw "$root/studio/Shell/Studio.cs") -notmatch ('Version = "' + [regex]::Escape($version) + '"')) { throw 'The app and the project disagree about the version.' }
if ((Get-Content -Raw "$root/CHANGELOG.md") -notmatch ('(?m)^## v' + [regex]::Escape($version) + '\b')) { throw "Add v$version to CHANGELOG.md first." }
$out = "$root/dist/Trinity-v$version"
if (Test-Path -LiteralPath $out) { Remove-Item -LiteralPath $out -Recurse -Force }
dotnet publish "$root/studio/Trinity.csproj" -c Release -o $out -v q
if ($LASTEXITCODE) { throw 'The build failed.' }
Copy-Item "$root/docs/START-HERE.md" "$out/START HERE.md"
$exe = Get-Item "$out/Trinity.exe"
if ($exe.VersionInfo.ProductVersion -ne $version) { throw "Unexpected version $($exe.VersionInfo.ProductVersion)." }
Write-Output "Built Trinity v$version"

if ($Test -or $Render) {
    $names = 'Downloads', 'MediaLibrary', 'ModelLibrary', 'Upscale', 'Render', 'Studio'
    foreach ($name in $names) {
        dotnet build "$root/checks/$name/$name.csproj" -c Release -v q
        if ($LASTEXITCODE) { throw "The $name checks did not compile." }
    }
    $shots = "$root/.build/screens"
    [void](New-Item -ItemType Directory -Force $shots)
    $runs = @(
        @('Downloads'), @('MediaLibrary'), @('ModelLibrary', '--synthetic'),
        (@('Upscale') + @(if ($Render) { '--ai' })), (@('Render', '--media') + @(if ($Render) { '--ai' })), @('Studio', $shots, 'ui'), @('Studio', $shots, 'phone'))
    if ($Render) { $runs += , @('Studio', $shots, 'render') }
    $failed = $runs | ForEach-Object -ThrottleLimit 4 -Parallel {
        $name = $_[0]; $rest = @($_ | Select-Object -Skip 1)
        $file = Get-ChildItem "$using:root/checks/$name/bin/Release/*/*.exe" | Where-Object BaseName -in $name, "${name}Checks" | Select-Object -First 1
        $text = & $file.FullName @rest 2>&1 | Out-String
        if ($LASTEXITCODE) { Write-Host "FAIL $($_ -join ' ')`n$text"; $name } else { Write-Host "PASS $name $($rest | Select-Object -Last 1)" }
    }
    if ($failed) { throw "Failed: $($failed -join ', ')" }
    Write-Output 'Every check passed.'
}
