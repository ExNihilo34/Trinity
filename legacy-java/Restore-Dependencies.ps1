#requires -Version 5.1
<#
.SYNOPSIS
Restore the five pinned Windows dependencies beside this script, without replacing existing files.
.DESCRIPTION
The default fetches only missing dependencies. -SourceDirectory implies -Offline.
-FFmpegArchive supplies a local essentials ZIP. -VerifyOnly never downloads or writes.
#>
[CmdletBinding()]
param(
    [Alias('OfflineSource','Source')][ValidateNotNullOrEmpty()][string] $SourceDirectory,
    [ValidateNotNullOrEmpty()][string] $FFmpegArchive,
    [switch] $Offline,
    [switch] $VerifyOnly
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) { throw 'This restore script is for Windows.' }

$maven = 'https://repo.maven.apache.org/maven2'
$archiveUrl = 'https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip'
$archiveHash = 'B9BBBB3ACECE000CBEEC994F856649354E52C773807841E78908374B24D658FD'
$files = @(
    @{ Name='gson-2.11.0.jar'; Folder='lib'; Bytes=298435
       Hash='57928D6E5A6EDEB2ABD3770A8F95BA44DCE45F3B23B7A9DC2B309C581552A78B'
       Url="$maven/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar" }
    @{ Name='jcodec-0.2.5.jar'; Folder='lib'; Bytes=2068570
       Hash='890329DAD124E8B739C1D6602A59A53C8A474DADDFF265C2561E21C498496C81'
       Url="$maven/org/jcodec/jcodec/0.2.5/jcodec-0.2.5.jar" }
    @{ Name='jcodec-javase-0.2.5.jar'; Folder='lib'; Bytes=14008
       Hash='8A72FF7560BCE1C89C1D815816D1304383BB4048AFEEB91F200B7A1E213AB6AE'
       Url="$maven/org/jcodec/jcodec-javase/0.2.5/jcodec-javase-0.2.5.jar" }
    @{ Name='ffmpeg.exe'; Folder='bin'; Bytes=110590976
       Hash='ED8F66CB877087A96F5BBB40A2944F0E764F2AD8870D5CB647360D912E62BC07' }
    @{ Name='ffprobe.exe'; Folder='bin'; Bytes=110374912
       Hash='DF0199F606FAA88E9AD192732A7C3987ACFB647663534C297772E17730611A08' }
)

function Get-TrinityLocalPath([string] $Path) {
    # Avoid network shares, alternate providers, junctions and symbolic links on both reads and writes.
    if ([string]::IsNullOrWhiteSpace($Path) -or $Path -match '^(?:[\\/]{2})|::') {
        throw 'Choose a path on a local Windows drive.'
    }
    $full = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Path)
    if ($full -notmatch '^[A-Z]:\\[^:]*$') { throw 'Choose a path on a local Windows drive.' }
    $prefix = [IO.Path]::GetPathRoot($full)
    if ([IO.DriveInfo]::new($prefix).DriveType -eq [IO.DriveType]::Network) {
        throw 'Copy the dependency files to a local drive first.'
    }
    $current = $prefix
    foreach ($part in $full.Substring($prefix.Length).Split('\')) {
        if (!$part) { continue }
        $current = [IO.Path]::Combine($current, $part)
        try { $flags = [IO.File]::GetAttributes($current) }
        catch [IO.FileNotFoundException], [IO.DirectoryNotFoundException] { break }
        if ($flags -band [IO.FileAttributes]::ReparsePoint) {
            throw 'Use ordinary local files and folders without symbolic links or junctions.'
        }
    }
    return $full
}

function Assert-TrinityFile([string] $Path, [hashtable] $Item) {
    $stream = [IO.File]::OpenRead($Path)
    try {
        if ($stream.Length -ne $Item.Bytes -or (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash -ne $Item.Hash) {
            throw "Unexpected size or SHA-256 for $($Item.Name). Check your source and move any mismatched file aside manually."
        }
    } finally { $stream.Dispose() }
}

$root = Get-TrinityLocalPath $PSScriptRoot
$temporary = [Collections.Generic.List[string]]::new()

function Copy-TrinityPayload([IO.Stream] $Stream, [long] $Limit, [switch] $Network) {
    $path = [IO.Path]::Combine($root, '.trinity-restore-' + [Guid]::NewGuid().ToString('N') + '.tmp')
    $output = [IO.File]::Open($path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $temporary.Add($path)
        $buffer = [byte[]]::new(131072)
        while ($true) {
            if ($Network) {
                # ResponseHeadersRead ends HttpClient's request timeout once headers arrive.
                $read = $Stream.ReadAsync($buffer, 0, $buffer.Length)
                if (!$read.Wait(60000)) { throw 'Download stalled.' }
                $count = $read.Result
            } else { $count = $Stream.Read($buffer, 0, $buffer.Length) }
            if (!$count) { break }
            if ($count -gt $Limit - $output.Length) { throw 'Dependency exceeds its permitted size.' }
            $output.Write($buffer, 0, $count)
        }
    } finally { $output.Dispose() }
    return $path
}

function Receive-TrinityPayload([uri] $Url, [long] $Limit, [string] $Name) {
    if ($Offline -or $VerifyOnly) { throw "Offline mode needs a local copy of $Name." }
    Add-Type -AssemblyName System.Net.Http
    $handler = [Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect = $false
    $handler.UseCookies = $false
    $handler.UseDefaultCredentials = $false
    $handler.UseProxy = $false
    $client = [Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromMinutes(2)
    $client.DefaultRequestHeaders.UserAgent.ParseAdd('Trinity-Dependency-Restore/1.0')
    $hosts = @('repo.maven.apache.org','www.gyan.dev','gyan.dev','github.com',
               'objects.githubusercontent.com','release-assets.githubusercontent.com')
    Write-Host "Fetching $Name..."
    try {
        for ($hop = 0; $hop -le 6; $hop++) {
            if ($Url.Scheme -ne 'https' -or $Url.Port -ne 443 -or $Url.UserInfo -or $Url.Host -notin $hosts) {
                throw 'Unexpected redirect.'
            }
            $response = $client.GetAsync($Url, [Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
            try {
                if ([int]$response.StatusCode -in 301,302,303,307,308) {
                    if (!$response.Headers.Location) { throw 'Missing redirect.' }
                    $Url = [Uri]::new($Url, $response.Headers.Location)
                    continue
                }
                if ([int]$response.StatusCode -ne 200 -or $response.Content.Headers.ContentLength -gt $Limit) {
                    throw 'Unexpected download response.'
                }
                $body = $response.Content.ReadAsStreamAsync().GetAwaiter().GetResult()
                return Copy-TrinityPayload $body $Limit -Network
            } finally { $response.Dispose() }
        }
        throw 'Redirect limit reached.'
    } catch {
        # Do not print request headers, redirect addresses or server responses.
        throw "Could not fetch $Name. Check the connection or use a verified offline copy. See RESTORE.md."
    } finally { $client.Dispose() }
}

function Copy-TrinityArchive([string] $Path, [array] $Tools) {
    Add-Type -AssemblyName System.IO.Compression
    $stream = [IO.File]::OpenRead($Path)
    try {
        if ($stream.Length -gt 256MB -or (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash -ne $archiveHash) {
            throw 'The ZIP does not match FFmpeg 9.1 essentials. Use the original ZIP or verified EXEs with -SourceDirectory.'
        }
        $stream.Position = 0
        $zip = [IO.Compression.ZipArchive]::new($stream, [IO.Compression.ZipArchiveMode]::Read, $true)
        try {
            foreach ($item in $Tools) {
                # Archive names are only selectors. No ZIP path is ever used as an output path.
                $pattern = '^(?:[^/\\]+/)?bin/' + [regex]::Escape($item.Name) + '$'
                $matchesFound = @($zip.Entries | Where-Object { $_.FullName -match $pattern })
                if ($matchesFound.Count -ne 1 -or $matchesFound[0].Length -ne $item.Bytes) {
                    throw "Expected one matching $($item.Name) in the archive."
                }
                $inputStream = $matchesFound[0].Open()
                try { $item.Staged = Copy-TrinityPayload $inputStream $item.Bytes }
                finally { $inputStream.Dispose() }
                Assert-TrinityFile $item.Staged $item
            }
        } finally { $zip.Dispose() }
    } finally { $stream.Dispose() }
}

# Inspect every existing destination before making a network request or creating a file.
$missing = @()
foreach ($item in $files) {
    $dir = Get-TrinityLocalPath ([IO.Path]::Combine($root, $item.Folder))
    if ([IO.File]::Exists($dir)) { throw "Expected a directory named $($item.Folder)." }
    $item.Target = Get-TrinityLocalPath ([IO.Path]::Combine($dir, $item.Name))
    if ([IO.Directory]::Exists($item.Target)) { throw "Expected a file named $($item.Name)." }
    if ([IO.File]::Exists($item.Target)) {
        Assert-TrinityFile $item.Target $item
        Write-Host "Verified $($item.Name)"
    } else { $missing += $item }
}
if ($missing.Count -eq 0) { Write-Host 'All five dependencies verified.'; return }
if ($VerifyOnly) { throw "Missing dependencies: $($missing.Name -join ', ')" }
if ($PSBoundParameters.ContainsKey('SourceDirectory')) {
    $Offline = $true
    $SourceDirectory = Get-TrinityLocalPath $SourceDirectory
    if (![IO.Directory]::Exists($SourceDirectory)) { throw 'The offline source directory was not found.' }
}
if ($PSBoundParameters.ContainsKey('FFmpegArchive')) {
    $FFmpegArchive = Get-TrinityLocalPath $FFmpegArchive
    if (![IO.File]::Exists($FFmpegArchive)) { throw 'The specified FFmpeg ZIP was not found.' }
}

try {
    $fromZip = @()
    foreach ($item in $missing) {
        if ($item.Folder -eq 'bin' -and $FFmpegArchive) { $fromZip += $item; continue }
        if ($SourceDirectory) {
            $sourceFile = Get-TrinityLocalPath ([IO.Path]::Combine($SourceDirectory, $item.Folder, $item.Name))
            if (![IO.File]::Exists($sourceFile)) {
                $sourceFile = Get-TrinityLocalPath ([IO.Path]::Combine($SourceDirectory, $item.Name))
            }
            if (![IO.File]::Exists($sourceFile)) { throw "Offline source missing $($item.Name)." }
            $inputStream = [IO.File]::OpenRead($sourceFile)
            try { $item.Staged = Copy-TrinityPayload $inputStream $item.Bytes }
            finally { $inputStream.Dispose() }
        } elseif ($item.Folder -eq 'lib') {
            $item.Staged = Receive-TrinityPayload $item.Url $item.Bytes $item.Name
        } else { $fromZip += $item; continue }
        Assert-TrinityFile $item.Staged $item
    }
    if ($fromZip.Count) {
        if (!$FFmpegArchive) { $FFmpegArchive = Receive-TrinityPayload $archiveUrl 256MB 'FFmpeg essentials ZIP' }
        Copy-TrinityArchive $FFmpegArchive $fromZip
    }
    # Publish only after the entire set has passed. File.Move fails if another writer got there first.
    foreach ($item in $missing) {
        $target = Get-TrinityLocalPath $item.Target
        $staged = Get-TrinityLocalPath $item.Staged
        Assert-TrinityFile $staged $item
        [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))
        [IO.File]::Move($staged, $target)
        [void]$temporary.Remove($staged)
        Write-Host "Restored $($item.Name)"
    }
    Write-Host 'All five dependencies verified. See TESTING.md for the Java build instructions.'
} finally {
    foreach ($path in $temporary) {
        if ([IO.File]::Exists($path)) { [IO.File]::Delete($path) }
    }
}
