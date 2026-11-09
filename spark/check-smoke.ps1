param([Parameter(Mandatory=$true)][string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath (Join-Path $OutputDirectory 'COMPLETE'))) { throw 'Pipeline did not complete' }
$stats = @{}
Import-Csv -LiteralPath (Join-Path $OutputDirectory 'statistics.tsv') -Delimiter "`t" | ForEach-Object { $stats[$_.metric] = $_.value }
foreach ($expectation in @{musicbrainz_entities=20; wiki_main_namespace_pages=4; unique_joined_wiki_pages=2; relevant_wiki_pages=2; wiki_reader='xml'}.GetEnumerator()) {
    if ($stats[$expectation.Key] -ne [string]$expectation.Value) { throw "Unexpected $($expectation.Key): $($stats[$expectation.Key])" }
}
$joined = @(Get-ChildItem -LiteralPath (Join-Path $OutputDirectory 'joined_evidence') -File | Where-Object { $_.Name.StartsWith('part-') } | Get-Content -Encoding UTF8)
if (-not ($joined | Where-Object { $_ -match "`t102`tWe Got It 4 Cheap canonical`t" })) { throw 'Redirect did not resolve to canonical page ID 102' }
$entities = @(Get-ChildItem -LiteralPath (Join-Path $OutputDirectory 'enriched_entities') -File | Where-Object { $_.Name.StartsWith('part-') } | Get-Content -Encoding UTF8)
$original = @($entities | ForEach-Object { ($_ -split "`t")[1] } | Sort-Object -Unique)
if ($original.Count -ne 20) { throw 'Left join lost MusicBrainz entities' }
Write-Output 'Spark XML smoke passed: 20 entities; 4 main-namespace pages; 2 relevant pages retained; unrelated town excluded; redirect and left join verified.'
