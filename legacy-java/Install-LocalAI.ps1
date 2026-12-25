[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$base = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\java-tools\trinity-ai'))
$tmp = Join-Path $base 'downloads'
$engine = Join-Path $base 'engine'
$models = Join-Path $base 'models'
$curl = Join-Path $env:SystemRoot 'System32\curl.exe'
foreach ($dir in @($base,$tmp,$models)) {
    if (!(Test-Path -LiteralPath $dir)) { New-Item -Path $dir -ItemType Directory | Out-Null }
}
function Get-TrinityFile([string]$Url, [string]$Expected, [string]$Destination) {
    $name = Split-Path -Leaf $Destination
    $file = $Destination
    if (!(Test-Path -LiteralPath $Destination)) {
        $file = Join-Path $tmp ($name + '.' + [Guid]::NewGuid().ToString('N') + '.partial')
        Write-Host "Downloading $name"
        & $curl -q --fail --location --proto '=https' --connect-timeout 20 --retry 2 --max-time 3600 --progress-bar --output $file $Url
        if ($LASTEXITCODE -ne 0) { throw "Transfer interrupted. Close setup and retry. The incomplete file is in $tmp." }
    }
    Write-Host "Checking $name"
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash -ne $Expected) {
        throw "Unexpected file contents. Move $file to a separate folder and run setup again."
    }
    if ($file -ne $Destination) { Move-Item -LiteralPath $file -Destination $Destination }
}
$archive = Join-Path $tmp 'sd-master-96eeca1-bin-win-vulkan-x64.zip'
Get-TrinityFile 'https://github.com/leejet/stable-diffusion.cpp/releases/download/master-1282-96eeca1/sd-master-96eeca1-bin-win-vulkan-x64.zip' 'd485f1439d70c6f2d7a768e2e69206281e591fc448da7da2cca22a8b23ac1550' $archive
if (!(Test-Path -LiteralPath $engine)) {
    $stage = Join-Path $tmp ('engine-' + [Guid]::NewGuid().ToString('N'))
    Expand-Archive -LiteralPath $archive -DestinationPath $stage
    Move-Item -LiteralPath $stage -Destination $engine
} else {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($archive)
    try {
        $names = @()
        foreach ($entry in $zip.Entries) {
            if ($entry.Name -notmatch '^sd-cli\.exe$|\.dll$') { continue }
            $names += $entry.Name
            $path = Join-Path $engine $entry.Name
            $stream = $entry.Open()
            try { $expected = (Get-FileHash -Algorithm SHA256 -InputStream $stream).Hash }
            finally { $stream.Dispose() }
            if (!(Test-Path -LiteralPath $path) -or (Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash -ne $expected) {
                throw "Unexpected engine files. Move $engine to a separate folder and rerun setup."
            }
        }
        foreach ($dll in Get-ChildItem -LiteralPath $engine -Filter '*.dll') {
            if ($names -notcontains $dll.Name) { throw "Unexpected DLL. Move $engine to a separate folder and rerun setup." }
        }
    } finally { $zip.Dispose() }
}
$model = Join-Path $models 'v1-5-pruned-emaonly-fp16.safetensors'
Get-TrinityFile 'https://huggingface.co/Comfy-Org/stable-diffusion-1.5/resolve/88ab1c3fe1ac966875589a4539aecafcdd3ede59/v1-5-pruned-emaonly-fp16.safetensors' 'e9476a13728cd75d8279f6ec8bad753a66a1957ca375a1464dc63b37db6e3916' $model
Write-Host 'Ready. In Trinity choose SD 1.5 under Renderer and generate a picture.'
