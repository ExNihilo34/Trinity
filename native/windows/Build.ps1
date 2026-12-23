[CmdletBinding()]
param([switch] $SkipClientTests)
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
if(!$SkipClientTests){& "$PSScriptRoot/../checks/Packaging.ps1"}
$dist=Join-Path $PSScriptRoot 'dist\Trinity-Windows-v3.3.3'
$qa=Join-Path $PSScriptRoot '.build\qa'
$buildRoot=Join-Path $PSScriptRoot '.build'
$old=@{}
$vars=@{
    DOTNET_CLI_HOME=$buildRoot
    DOTNET_ADD_GLOBAL_TOOLS_TO_PATH='0'
    DOTNET_NOLOGO='1'
    DOTNET_CLI_TELEMETRY_OPTOUT='1'
    DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE='1'
    DOTNET_CLI_USE_MSBUILD_SERVER='0'
    UseSharedCompilation='false'
    NUGET_PACKAGES=(Join-Path $buildRoot 'packages')
    TEMP=(Join-Path $buildRoot 'tmp')
    TMP=(Join-Path $buildRoot 'tmp')
}
function Invoke-TrinitySdk {
    & dotnet @args
    if ($LASTEXITCODE -ne 0) { throw "Trinity build failed during dotnet $($args[0])." }
}
Push-Location -LiteralPath $PSScriptRoot
try {
    foreach($name in $vars.Keys){
        $old[$name]=[Environment]::GetEnvironmentVariable($name,'Process')
        [Environment]::SetEnvironmentVariable($name,$vars[$name],'Process')
    }
    New-Item -ItemType Directory -Force -Path $qa,$vars.TEMP | Out-Null
    if(-not $SkipClientTests -and (Test-Path -LiteralPath '../checks/ClientChecks.csproj')) {
        Invoke-TrinitySdk restore ../checks/ClientChecks.csproj --configfile NuGet.Config
        Invoke-TrinitySdk run --project ../checks/ClientChecks.csproj -c Release --no-restore
        Invoke-TrinitySdk restore ../checks/MediaLibrary/MediaLibrary.csproj --configfile NuGet.Config
        Invoke-TrinitySdk run --project ../checks/MediaLibrary/MediaLibrary.csproj -c Release --no-restore
        foreach($check in 'ModelLibrary','Downloads','Native'){
            $path="../checks/$check/$check.csproj"
            Invoke-TrinitySdk restore $path --configfile NuGet.Config
            Invoke-TrinitySdk run --project $path -c Release --no-restore
        }
    }
    Invoke-TrinitySdk restore tests/Layout/Layout.csproj --configfile NuGet.Config
    Invoke-TrinitySdk run --project tests/Layout/Layout.csproj -c Release --no-restore -- $qa
    Invoke-TrinitySdk publish Trinity.Windows.csproj -c Release --no-restore --no-self-contained -o $dist
    $exe=Join-Path $dist 'Trinity-Windows-v3.3.3.exe'
    if(-not (Test-Path -LiteralPath $exe -PathType Leaf)){throw 'Missing published executable.'}
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'README.md') -Destination $dist -Force
    Write-Output "Built $exe"
} finally {
    foreach($name in $old.Keys){ [Environment]::SetEnvironmentVariable($name,$old[$name],'Process') }
    Pop-Location
}
