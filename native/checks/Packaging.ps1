#Requires -Version 7.4
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. "$PSScriptRoot/../ReleaseInputs.ps1"

function Test-TrinityPackageInputs {
    $parent = [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetFullPath($PSScriptRoot))
    $leaf = 'packaging-check-' + [Guid]::NewGuid().ToString('N')
    $root = [IO.Path]::Combine($parent, $leaf)
    $subfolder = [IO.Path]::Combine($root, 'windows')
    $manifest = [IO.Path]::Combine($root, 'SOURCE-FILES.md')
    $listed = @('SOURCE-FILES.md', 'README.md', 'windows/Main.cs')
    $unlisted = @('preview.png', 'notes.md', 'Local.Config', 'extra.ps1', 'windows/extra.ps1')
    $created = [Collections.Generic.List[string]]::new()

    function Write-TrinityCheckManifest([string[]] $Entries) {
        $lines = @('# Source files', '') + @($Entries | ForEach-Object { '- ' + $_ })
        [IO.File]::WriteAllLines($manifest, [string[]] $lines)
    }

    function Assert-TrinityCheckList {
        $files = Get-TrinitySourceFiles -Root $root
        $expected = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach ($entry in $listed) {
            [void] $expected.Add([IO.Path]::GetFullPath($entry, $root))
        }
        foreach ($file in $files) {
            if ($file -isnot [IO.FileInfo] -or !$file.Exists -or !$expected.Remove($file.FullName)) {
                throw 'Packaging must return each listed FileInfo once and exclude every unlisted file.'
            }
        }
        if ($expected.Count) { throw 'Packaging omitted a listed file.' }
    }

    function Assert-TrinityCheckRejected([string] $Reason, [string] $Entry) {
        Write-TrinityCheckManifest ($listed + $Entry)
        try { $null = Get-TrinitySourceFiles -Root $root }
        catch { return }
        throw "Packaging accepted a manifest with $Reason."
    }

    # Create exclusively. If a directory already exists, never enter its cleanup block.
    $null = New-Item -ItemType Directory -Path $root -ErrorAction Stop
    $madeSubfolder = $false
    try {
        $null = New-Item -ItemType Directory -Path $subfolder -ErrorAction Stop
        $madeSubfolder = $true
        foreach ($entry in ($listed + $unlisted)) {
            $path = [IO.Path]::GetFullPath($entry, $root)
            [IO.File]::Open($path, [IO.FileMode]::CreateNew).Dispose()
            $created.Add($path)
            [IO.File]::WriteAllText($path, 'Synthetic packaging fixture')
        }
        Write-TrinityCheckManifest $listed
        Assert-TrinityCheckList

        # Even invalid entries point at synthetic files when normalized, where possible.
        Assert-TrinityCheckRejected 'a duplicate' 'windows/Main.cs'
        Assert-TrinityCheckRejected 'a duplicate with different casing' 'WINDOWS/main.CS'
        Assert-TrinityCheckRejected 'parent traversal' 'windows/../notes.md'
        Assert-TrinityCheckRejected 'traversal out of the root' "../$leaf/notes.md"
        Assert-TrinityCheckRejected 'an absolute path' ([IO.Path]::Combine($root, 'notes.md'))
        Assert-TrinityCheckRejected 'a rooted path' '/notes.md'
        Assert-TrinityCheckRejected 'a backslash' 'windows\extra.ps1'
        Assert-TrinityCheckRejected 'a drive-relative path' 'C:notes.md'
        Assert-TrinityCheckRejected 'a missing file' 'windows/Absent.cs'
        Assert-TrinityCheckRejected 'an asterisk wildcard' 'windows/*.ps1'
        Assert-TrinityCheckRejected 'a question-mark wildcard' 'windows/extr?.ps1'
        Assert-TrinityCheckRejected 'a bracket wildcard' 'windows/[e]xtra.ps1'
        Assert-TrinityCheckRejected 'a directory instead of a file' 'windows'
        Write-TrinityCheckManifest $listed
        Assert-TrinityCheckList
    }
    finally {
        # Remove only individually created files. Refuse links, and leave unexpected files alone.
        $directories = @($root)
        if ($madeSubfolder) { $directories += $subfolder }
        foreach ($directory in $directories) {
            $item = Get-Item -LiteralPath $directory -Force
            if ($item -isnot [IO.DirectoryInfo] -or $item.FullName -cne $directory -or
                ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
                ($directory -ceq $root -and ($item.Parent.FullName -cne $parent -or $item.Name -cne $leaf)) -or
                ($directory -ceq $subfolder -and $item.Parent.FullName -cne $root)) {
                throw 'Refusing cleanup outside the disposable packaging check directory.'
            }
        }
        foreach ($path in $created) {
            if ([IO.Path]::GetDirectoryName($path) -cnotin $directories) {
                throw 'Refusing to remove a file outside the packaging check directory.'
            }
            [IO.File]::Delete($path)
        }
        if ($madeSubfolder) { [IO.Directory]::Delete($subfolder, $false) }
        [IO.Directory]::Delete($root, $false)
    }
    Write-Output 'Passed packaging allowlist, duplicate, unsafe path, missing file and directory checks.'
}

Test-TrinityPackageInputs
