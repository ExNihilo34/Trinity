#Requires -Version 7.4
# Paths come only from the reviewed list, including when packaging from a source ZIP.
function Get-TrinitySourceFiles {
    [CmdletBinding()]
    param([Parameter(Mandatory)][string]$Root)
    $manifest = 'SOURCE-FILES.md'
    $parent = Get-Item -LiteralPath $Root -Force -ErrorAction Stop
    if (!$parent.PSIsContainer -or $parent.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)) {
        throw 'Choose an ordinary source directory.'
    }
    $list = Get-Item -LiteralPath (Join-Path $Root $manifest) -Force -ErrorAction Stop
    if ($list.PSIsContainer -or $list.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)) {
        throw 'A regular source list is required.'
    }
    $known = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $items = [Collections.Generic.List[IO.FileInfo]]::new()
    foreach ($line in [IO.File]::ReadAllLines($list.FullName)) {
        if (!$line.StartsWith('- ')) { continue }
        $name = $line.Substring(2)
        if ($name -notmatch '^[A-Za-z0-9_ .+/-]+$' -or !$known.Add($name)) {
            throw 'Duplicate or invalid entry in the source list.'
        }
        $path = $parent.FullName
        foreach ($part in $name.Split('/')) {
            if (!$part -or $part.Trim() -ne $part -or $part.EndsWith('.') -or
                $part -match '^(?:bin|obj|dist|build|\.build|\.git|releases|Backups|\.env)$') {
                throw 'Unsafe source path.'
            }
            $path = Join-Path $path $part
            $file = Get-Item -LiteralPath $path -Force -ErrorAction Stop
            if ($file.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)) {
                throw 'Remove the link from the listed source tree.'
            }
        }
        if ($file.PSIsContainer) { throw 'List files individually.' }
        $items.Add($file)
    }
    if (!$known.Contains($manifest) -or $known.Count -lt 2) { throw 'Incomplete source list.' }
    return $items.ToArray()
}
