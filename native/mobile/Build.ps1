[CmdletBinding()]
param([switch]$QA)
$ErrorActionPreference='Stop'
$build=Join-Path $PSScriptRoot '.build'
$destination=if($QA){Join-Path $build 'qa'}else{Join-Path $PSScriptRoot 'dist'}
$output=Join-Path $destination 'Trinity-Companion-v3.0.10'
$vars=@{
    DOTNET_CLI_HOME=$build
    DOTNET_CLI_TELEMETRY_OPTOUT='1'
    DOTNET_ADD_GLOBAL_TOOLS_TO_PATH='0'
    DOTNET_NOLOGO='1'
    DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE='1'
    DOTNET_CLI_USE_MSBUILD_SERVER='0'
    UseSharedCompilation='false'
    NUGET_PACKAGES=(Join-Path $build 'packages')
    TEMP=(Join-Path $build 'tmp')
    TMP=(Join-Path $build 'tmp')
}
$previous=@{}
Push-Location -LiteralPath $PSScriptRoot
try {
    foreach($name in $vars.Keys) {
        $previous[$name]=[Environment]::GetEnvironmentVariable($name,'Process')
        [Environment]::SetEnvironmentVariable($name,$vars[$name],'Process')
    }
    [void][IO.Directory]::CreateDirectory($vars.TEMP)
    dotnet restore Trinity.Companion.csproj --configfile ../windows/NuGet.Config
    if($LASTEXITCODE){throw 'Restore failed'}
    dotnet publish Trinity.Companion.csproj -c Release --no-restore --no-self-contained -o $output
    if($LASTEXITCODE){throw 'Build failed'}
    Copy-Item -LiteralPath 'README.md' -Destination $output -Force
    foreach($file in 'Trinity-Companion-v3.0.10.exe','wwwroot/index.html','wwwroot/app.js','wwwroot/app.css') {
        if(!(Test-Path -LiteralPath (Join-Path $output $file) -PathType Leaf)){throw "Missing $file"}
    }
    Write-Output "Built $output"
} finally {
    foreach($name in $previous.Keys){[Environment]::SetEnvironmentVariable($name,$previous[$name],'Process')}
    Pop-Location
}
