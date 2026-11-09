param([Parameter(ValueFromRemainingArguments=$true)][string[]]$LuceneArgs)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if (-not $LuceneArgs -or $LuceneArgs[0] -notin @('build','search')) { throw 'Use build or search followed by Lucene options.' }
    & mvn -q '-Dmaven.repo.local=.maven-repository' compile dependency:build-classpath '-Dmdep.outputFile=target/lucene-classpath.txt'
    if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
    # Preserve Lucene phrase quotes on Windows PowerShell 5 as well as PS 7.
    function Quote-NativeArgument([string]$Value) {
        $escaped = [regex]::Replace($Value, '(\\*)"', '$1$1\"')
        $escaped = [regex]::Replace($escaped, '(\\+)$', '$1$1')
        return '"' + $escaped + '"'
    }
    $classpath = (Join-Path $PSScriptRoot 'target/classes') + [IO.Path]::PathSeparator + [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'target/lucene-classpath.txt')).Trim()
    $nativeArgs = @('-cp', $classpath, 'MusicBrainzLucene') + $LuceneArgs
    $start = New-Object System.Diagnostics.ProcessStartInfo
    $start.FileName = 'java'
    $start.UseShellExecute = $false
    $start.Arguments = (($nativeArgs | ForEach-Object { Quote-NativeArgument $_ }) -join ' ')
    $process = [System.Diagnostics.Process]::Start($start)
    $process.WaitForExit()
    if ($process.ExitCode -ne 0) { throw 'Java Lucene command failed' }
} finally { Pop-Location }
