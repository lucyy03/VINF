$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$projectRoot = $PSScriptRoot
$target = Join-Path $projectRoot 'target'
[void][System.IO.Directory]::CreateDirectory($target)
$archivePath = Join-Path $target ('musicbrainz-project-code-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '.zip')
$sourceFiles = @(Get-ChildItem -LiteralPath $projectRoot -File | Where-Object {
    $_.Name -notin @('SPARK-LUCENE-OSOBNE.md','WIKI-KONZULTACIA-4.md') -and ($_.Extension -in '.java', '.ps1', '.md' -or $_.Name -in 'pom.xml', 'crawl-seeds.tsv', '.gitattributes', '.gitignore', 'CONSULTATION-11-11-wiki.txt', 'SPARK-VALIDATION.tsv')
})
$sourceFiles += @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'spark') -File | Where-Object {
    $_.Extension -in '.java', '.ps1', '.py', '.sh', '.yaml' -or $_.Name -eq 'Dockerfile'
})
$sourceFiles += @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'test-fixtures') -File -Filter '*.tsv')
if (Test-Path -LiteralPath (Join-Path $projectRoot 'lucene-results')) {
    $sourceFiles += @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'lucene-results') -File -Filter '*.tsv' | Where-Object { $_.Name -ne 'baseline.tsv' })
}
$sourceFiles += @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'test-fixtures/namejoin') -File -Recurse)
foreach ($name in @('final-expanded-20261128','final-expanded-musicbrainz-20261128','final-submission-musicbrainz-20261128','final-submission-all-20261128','final-submission-wiki-20261128','ranking-musicbrainz-20261128','ranking-all-20261128','ranking-wiki-20261128')) {
    $dir = Join-Path $projectRoot "lucene-results/$name"
    if (Test-Path -LiteralPath $dir) { $sourceFiles += @(Get-ChildItem -LiteralPath $dir -File -Filter '*.tsv' | Where-Object { $_.Name -ne 'baseline.tsv' }) }
}
$htmlFixtures = @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'test-fixtures/final-sample/html') -File -Filter '*.html')
foreach ($resultDirectory in @('evaluation-results','full-results')) {
    $resultPath = Join-Path $projectRoot $resultDirectory
    if (Test-Path -LiteralPath $resultPath) {
        $sourceFiles += @(Get-ChildItem -LiteralPath $resultPath -File -Recurse | Where-Object {
            $_.Extension -in '.tsv','.md','.txt' -and $_.Name -ne 'baseline.tsv' -and $_.FullName -notmatch '[\\/]raw[\\/]'
        })
    }
}
if (Test-Path -LiteralPath (Join-Path $projectRoot 'lucene-similarity-results')) {
    $sourceFiles += @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'lucene-similarity-results') -File -Filter '*.tsv')
}
if ($htmlFixtures.Count -ne 20) { throw 'Expected exactly 20 portable HTML fixtures.' }
$sourceFiles += $htmlFixtures
foreach ($sourceFile in $sourceFiles) {
    if ([System.IO.File]::ReadAllText($sourceFile.FullName) -match '\b(?:pk|sk)\.[A-Za-z0-9_.-]{20,}') {
        throw "Mapbox token-shaped value found; redact before packaging: $($sourceFile.Name)"
    }
}
$archive = [System.IO.Compression.ZipFile]::Open($archivePath, [System.IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($sourceFile in ($sourceFiles | Sort-Object FullName)) {
        $entryName = $sourceFile.FullName.Substring($projectRoot.Length + 1).Replace('\', '/')
        [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $archive, $sourceFile.FullName, $entryName, [System.IO.Compression.CompressionLevel]::Optimal)
    }
} finally { $archive.Dispose() }
$verify = [System.IO.Compression.ZipFile]::OpenRead($archivePath)
try {
    if ($verify.Entries.Count -ne $sourceFiles.Count) { throw 'Archive entry count mismatch.' }
    foreach ($entry in $verify.Entries) {
        if ($entry.FullName -notmatch '^([^/]+\.(java|ps1|md)|pom\.xml|crawl-seeds\.tsv|\.gitattributes|\.gitignore|CONSULTATION-11-11-wiki\.txt|SPARK-VALIDATION\.tsv|spark/([^/]+\.(java|ps1|py|sh|yaml)|Dockerfile)|lucene-(results|similarity-results)/[A-Za-z0-9_./-]+\.tsv|(evaluation-results|full-results)/[A-Za-z0-9_./-]+\.(tsv|md|txt)|test-fixtures/[^/]+\.tsv|test-fixtures/namejoin/(COMPLETE|(entities|wiki_pages|joined_pairs|enriched_entities|release_events)/part-[0-9]+)|test-fixtures/final-sample/html/[0-9]+\.html)$') {
            throw "Unexpected archive entry: $($entry.FullName)"
        }
    }
} finally { $verify.Dispose() }
Write-Output "Source ZIP: $archivePath"
Write-Output "Verified files: $($sourceFiles.Count)"
Write-Output 'Includes 20 copied final-corpus HTML fixtures for the default offline tests.'
Write-Output 'Dependencies, browsers, the full corpus and generated indexes are not included.'
Write-Output 'Default tests: .\test-project.ps1; optional external data tests: -Corpus or -FinalCorpus.'
