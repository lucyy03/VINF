param(
    [string]$RunName = 'full-20261101',
    [string]$BuildTag = 'final',
    [string]$CrawlDirectory = 'crawler-output/2026-10-22_17-15-40_1520030084247990884',
    [string]$CrawlArchive = 'target/crawl-20261031-113047-779.tar',
    [string]$ExternalCapture = 'evaluation-results/external-20261109',
    [string]$JavaHome = 'C:\Program Files\Amazon Corretto\jdk17.0.14_7',
    [switch]$WaitForDownload
)
$ErrorActionPreference = 'Continue'
Set-Location $PSScriptRoot
if ($RunName -notmatch '^[A-Za-z0-9_-]+$') { throw 'RunName must be a simple name' }
if ($BuildTag -notmatch '^[A-Za-z0-9_-]+$') { throw 'BuildTag must be a simple name' }
$env:JAVA_HOME = $JavaHome
$taskJava = Join-Path $JavaHome 'bin/java.exe'
if (-not (Test-Path -LiteralPath $taskJava)) { throw 'Java 17 not found' }
$taskOutput = Join-Path $PSScriptRoot "full-results/$RunName"
[void][IO.Directory]::CreateDirectory($taskOutput)
$taskRunLock = [IO.File]::Open((Join-Path $taskOutput 'runner.lock'),[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
$taskStatus = Join-Path $taskOutput 'run-status.tsv'
if (-not (Test-Path -LiteralPath $taskStatus)) { [IO.File]::WriteAllText($taskStatus,"time_utc`tstage`tstate`tdetail`n") }
function Record-Stage([string]$Stage,[string]$State,[string]$Detail) {
    $line = [DateTime]::UtcNow.ToString('o')+"`t$Stage`t$State`t$Detail"
    Add-Content -LiteralPath $taskStatus -Value $line -Encoding UTF8
    Write-Output $line
}
$taskBuildRelative = "target/frozen-$RunName-$BuildTag"
$taskBuild = Join-Path $PSScriptRoot $taskBuildRelative
try {
    if (-not (Test-Path -LiteralPath "$taskBuild/READY")) {
        if (Test-Path -LiteralPath $taskBuild) { throw 'Incomplete frozen build exists; choose a new BuildTag' }
        Record-Stage 'build' 'RUNNING' 'Java17 Spark profile and frozen application classes'
        & mvn -q '-Dmaven.repo.local=.maven-repository' -Pspark package dependency:copy-dependencies '-DincludeScope=runtime' '-DoutputDirectory=target/spark-runtime' dependency:build-classpath '-Dmdep.outputFile=target/full-classpath.txt' '-DincludeScope=runtime'
        if ($LASTEXITCODE -ne 0) { throw 'Full build failed' }
        [void][IO.Directory]::CreateDirectory($taskBuild)
        Copy-Item -LiteralPath 'target/classes' -Destination "$taskBuild/classes" -Recurse -Force
        Copy-Item -LiteralPath 'target/musicbrainz-crawler-1.0.jar' -Destination "$taskBuild/application.jar" -Force
        Copy-Item -LiteralPath 'target/full-classpath.txt' -Destination "$taskBuild/classpath.txt" -Force
        [IO.File]::WriteAllText("$taskBuild/READY",'Frozen Java17 application for this run')
    }
    $taskClasspath = "$taskBuild/classes;" + [IO.File]::ReadAllText("$taskBuild/classpath.txt").Trim()
    function Invoke-App([string]$Main,[string[]]$AppArgs) {
        & $taskJava -cp $taskClasspath $Main @AppArgs
        if ($LASTEXITCODE -ne 0) { throw "Java stage failed: $Main" }
    }
    Record-Stage 'download' 'RUNNING' 'ALL 71 XML shards; pinned snapshot; no pilot subset'
    if ($WaitForDownload) {
        $taskDeadline = [DateTime]::UtcNow.AddHours(48)
        $taskRestarts = 0
        while (-not (Test-Path -LiteralPath 'wiki-input/full/FULL-DUMP-COMPLETE')) {
            if ([DateTime]::UtcNow -gt $taskDeadline) { throw 'Download wait timed out; inspect target/full-wiki-download.log and resume' }
            $taskDownloader = @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match '(exec.mainClass=WikiFullDownload|\sWikiFullDownload\s)' })
            if ($taskDownloader.Count -eq 0) {
                if ($taskRestarts -ge 3) { throw 'Downloader stopped repeatedly; inspect download log before manual resume' }
                $taskRestarts++
                Record-Stage 'download' 'RESUMING' "Previous downloader stopped; attempt $taskRestarts; completed shards preserved"
                Invoke-App -Main 'WikiFullDownload' -AppArgs @('wiki-input/full')
            }
            Start-Sleep -Seconds 10
        }
    } else { Invoke-App -Main 'WikiFullDownload' -AppArgs @('wiki-input/full') }
    Record-Stage 'download' 'COMPLETE' 'All expected files present and recorded'
    $taskSpark = "spark-output/$RunName"
    if (-not (Test-Path -LiteralPath "$taskSpark/COMPLETE")) {
        Record-Stage 'spark' 'RUNNING' $taskSpark
        & powershell -NoProfile -ExecutionPolicy Bypass -File run-spark.ps1 -CrawlDirectory $CrawlDirectory -WikiInput 'wiki-input/full/enwiki-*-pages-articles-multistream*.xml-p*.bz2' -OutputName $RunName -SkipBuild -StageCrawl -CrawlArchive $CrawlArchive -FullDumpManifest 'wiki-input/full/download-manifest.tsv' -ApplicationJar "$taskBuildRelative/application.jar"
        if (-not (Test-Path -LiteralPath "$taskSpark/COMPLETE")) { throw 'Full Spark failed; use a NEW RunName for retry' }
    }
    $taskCoverage = Import-Csv "$taskSpark/statistics.tsv" -Delimiter "`t" | Where-Object metric -eq 'wiki_coverage'
    if ($taskCoverage.value -ne 'full-snapshot') { throw 'Refusing partial snapshot as a full run' }
    Record-Stage 'spark' 'COMPLETE' $taskSpark
    $taskIndex = "lucene-output/$RunName"
    if (-not (Test-Path -LiteralPath "$taskIndex/COMPLETE")) { Invoke-App -Main 'MusicBrainzLucene' -AppArgs @('build','--spark',$taskSpark,'--index',$taskIndex) }
    Record-Stage 'index' 'COMPLETE' $taskIndex
    if (-not (Test-Path -LiteralPath "$taskOutput/paired/COMPLETE")) {
        Invoke-App -Main 'LuceneEvaluation' -AppArgs @('--spark',$taskSpark,'--index',$taskIndex,'--output',"$taskOutput/paired",'--legacy-index','index-output/2026-10-22_17-15-40_1520030084247990884_8318327257569521283')
    }
    if (-not (Test-Path -LiteralPath "$taskOutput/similarity/COMPLETE")) { Invoke-App -Main 'LuceneSimilarityEvaluation' -AppArgs @('--index',$taskIndex,'--output',"$taskOutput/similarity") }
    Record-Stage 'evaluation' 'COMPLETE' 'Paired text and genre similarity; immutable actual TSV results'
    if (-not (Test-Path -LiteralPath "$taskOutput/external/status.txt")) { Invoke-App -Main 'ExternalComparison' -AppArgs @('--index',$taskIndex,'--results',$ExternalCapture,'--output',"$taskOutput/external") }
    foreach ($taskReport in @('CONSULTATION-25-11.md','CONSULTATION-09-12.md','SECOND-SUBMISSION.md')) {
        if ((Test-Path -LiteralPath $taskReport) -and -not (Test-Path -LiteralPath "$taskOutput/prior-$taskReport")) { Copy-Item -LiteralPath $taskReport -Destination "$taskOutput/prior-$taskReport" }
    }
    Invoke-App -Main 'FinalProjectReport' -AppArgs @('--spark',$taskSpark,'--index',$taskIndex,'--results',$taskOutput,'--report','SECOND-SUBMISSION.md')
    foreach ($taskReport in @('CONSULTATION-25-11.md','CONSULTATION-09-12.md','SECOND-SUBMISSION.md')) { Copy-Item -LiteralPath $taskReport -Destination "$taskOutput/$taskReport" -Force }
    foreach ($taskFile in @('statistics.tsv','spark-config.tsv','schemas.tsv','wiki_inputs.tsv','full-download-manifest.tsv')) { Copy-Item -LiteralPath "$taskSpark/$taskFile" -Destination "$taskOutput/spark-$taskFile" -Force }
    $taskNote = "`n## Full snapshot run $RunName`n`nCompleted full-snapshot pipeline: $taskSpark; index: $taskIndex. Exact counts and measured tables: $taskOutput. See SECOND-SUBMISSION.md. External status: " + [IO.File]::ReadAllText("$taskOutput/external/status.txt").Trim() + ". GitHub/wiki publication is separate.`n"
    $taskNote += "`nActual completed Spark statistics:`n``````text`n" + [IO.File]::ReadAllText("$taskSpark/statistics.tsv") + "```````n"
    Add-Content -LiteralPath 'SPARK-LUCENE-OSOBNE.md' -Value $taskNote -Encoding UTF8
    [IO.File]::WriteAllText("$taskOutput/DATA-PIPELINE-COMPLETE",'Full snapshot Spark, Lucene and local evaluation completed; see external/status.txt and publication checklist')
    Record-Stage 'data-pipeline' 'COMPLETE' 'Full data and generated reports; Google and publication states remain explicit'
    & powershell -NoProfile -ExecutionPolicy Bypass -File package-project.ps1
    if ($LASTEXITCODE -ne 0) { throw 'Source ZIP failed' }
    Record-Stage 'package' 'COMPLETE' 'Source ZIP created in target'
} catch {
    Record-Stage 'pipeline' 'FAILED' $_.Exception.Message
    throw
} finally {
    $taskRunLock.Dispose()
}
