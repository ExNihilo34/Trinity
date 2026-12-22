[CmdletBinding()]
param(
    [string] $Jdk = $env:JAVA_HOME,
    [string] $Runtime,
    [switch] $Test
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if (!$Runtime) {
    $candidates = @(
        (Join-Path $PSScriptRoot '..\java-tools\jre1.8.0_321'),
        (Join-Path $PSScriptRoot 'jre1.8.0_321'),
        (Join-Path $env:ProgramFiles 'Java\jre1.8.0_321')
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath (Join-Path $candidate 'bin\java.exe')) { $Runtime = $candidate; break }
    }
}
if ($Test -and (!$Runtime -or !(Test-Path -LiteralPath (Join-Path $Runtime 'bin\java.exe')))) {
    throw 'Testing needs 64-bit Java 8 Update 321. Pass its home directory with -Runtime.'
}
Push-Location -LiteralPath $PSScriptRoot
try {
    if (!$Jdk) {
        $command = Get-Command javac.exe -ErrorAction SilentlyContinue
        if ($command) { $Jdk = Split-Path -Parent (Split-Path -Parent $command.Source) }
        else { throw 'Set JAVA_HOME to a JDK or pass the JDK directory with -Jdk.' }
    }
    $compiler = Join-Path $Jdk 'bin\javac.exe'
    $packer = Join-Path $Jdk 'bin\jar.exe'
    if (!(Test-Path -LiteralPath $compiler)) { throw 'Specify a JDK with -Jdk. A runtime alone cannot compile the project.' }
    # Builds are offline. Restoring prerequisites is an explicit, separate step.
    & (Join-Path $PSScriptRoot 'Restore-Dependencies.ps1') -VerifyOnly
    $jar = 'Trinity-v2.15.0.jar'
    $out = Join-Path ([IO.Path]::GetTempPath()) ('trinity-compile-' + [Guid]::NewGuid().ToString('N'))
    $classes = Join-Path $out 'classes'
    $testClasses = Join-Path $out 'tests'
    New-Item -ItemType Directory -Path $classes,$testClasses | Out-Null
    $target = @('--release','8','-Xlint:-options')
    if ((Get-Content -LiteralPath (Join-Path $Jdk 'release') | Select-String '^JAVA_VERSION="1\.8\.')) {
        $target = @('-source','1.8','-target','1.8')
    }
    $sources = @(Get-ChildItem -Path 'src\trinity\*.java' -File | ForEach-Object { $_.FullName })
    & $compiler @target -encoding UTF-8 -cp 'lib/*' -d $classes @sources
    if ($LASTEXITCODE -ne 0) { throw 'Trinity compilation failed.' }
    $class = [IO.File]::ReadAllBytes((Join-Path $classes 'trinity\Trinity.class'))
    if ($class[6] -ne 0 -or $class[7] -ne 52) { throw 'Expected Java 8 bytecode.' }
    $candidate = Join-Path $out $jar
    & $packer cfm $candidate MANIFEST.MF -C $classes . web
    if ($LASTEXITCODE -ne 0) { throw 'Could not create executable JAR.' }
    Write-Output "Compiled $jar for Java 8."
    # The candidate runs beside the application to resolve its relative libraries and tools.
    $scratchJar = Join-Path $PSScriptRoot ('trinity-check-' + [Guid]::NewGuid().ToString('N') + '.jar')
    [IO.File]::Copy($candidate,$scratchJar)
    if ($Test) {
        $java = Join-Path $Runtime 'bin\java.exe'
        & $java -jar $scratchJar --check-runtime
        if ($LASTEXITCODE -ne 0) { throw 'Testing requires Oracle Java 8u321 x64.' }
        $tests = @(Get-ChildItem -Path 'tests\*Test.java' -File | Sort-Object Name)
        $testFiles = @($tests | ForEach-Object { $_.FullName })
        & $compiler @target -encoding UTF-8 -cp "$scratchJar;lib/*" -d $testClasses @testFiles
        if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed.' }
        foreach ($testFile in $tests) {
            Write-Output "Running $($testFile.BaseName)"
            & $java '-Dfile.encoding=UTF-8' '-Djava.awt.headless=true' -cp "$testClasses;$scratchJar;lib/*" "trinity.$($testFile.BaseName)"
            if ($LASTEXITCODE -ne 0) { throw "Failed $($testFile.BaseName)" }
        }
        Write-Output "Passed $($tests.Count) test suites."
    }
    # Swap only after the requested checks pass. Keep the previous JAR on compilation or test failure.
    $published = Join-Path $PSScriptRoot $jar
    if ([IO.File]::Exists($published)) {
        # Windows PowerShell binds an ordinary $null string as an invalid empty backup path.
        [IO.File]::Replace($scratchJar,$published,[System.Management.Automation.Language.NullString]::Value)
    } else {
        [IO.File]::Move($scratchJar,$published)
    }
    Write-Output "Built $jar for Java 8."
} finally {
    if ((Get-Variable -Name scratchJar -Scope Local -ErrorAction SilentlyContinue) -and [IO.File]::Exists($scratchJar)) {
        [IO.File]::Delete($scratchJar)
    }
    Pop-Location
    if ((Get-Variable -Name out -ErrorAction SilentlyContinue) -and $out -and (Test-Path -LiteralPath $out)) {
        $tmpRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')
        $actual = (Resolve-Path -LiteralPath $out).Path
        if ((Split-Path -Parent $actual) -eq $tmpRoot -and (Split-Path -Leaf $actual) -match '^trinity-compile-[a-f0-9]{32}$') {
            Remove-Item -LiteralPath $actual -Recurse -Force
        }
    }
}
