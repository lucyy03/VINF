param([string]$OutputDirectory = 'target/spark-fixture')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$fixture = Join-Path $root $OutputDirectory
if (Test-Path -LiteralPath $fixture) { throw "Fixture directory already exists: $fixture" }
[void](New-Item -ItemType Directory -Path (Join-Path $fixture 'html') -Force)
$utf8 = New-Object System.Text.UTF8Encoding($false)
$golden = Import-Csv -LiteralPath (Join-Path $root 'test-fixtures/final-corpus-golden-20.tsv') -Delimiter "`t"
$pages = @("id`turl`tdepth`tstatus`tcontent_type`thtml_file")
foreach ($row in ($golden | Sort-Object page_id -Unique)) {
    Copy-Item -LiteralPath (Join-Path $root ('test-fixtures/final-sample/' + $row.html_file)) -Destination (Join-Path $fixture $row.html_file)
    $pages += "$($row.page_id)`t$($row.source_url)`t0`t200`ttext/html`t$($row.html_file)"
}
[IO.File]::WriteAllLines((Join-Path $fixture 'pages.tsv'), $pages, $utf8)
# Synthetic data tests the join. These are NOT real Wikipedia dump measurements.
$wiki = @'
<mediawiki>
<page><title>Radiohead</title><ns>0</ns><id>100</id><revision><text xml:space="preserve">{{Infobox musical artist
| genre = [[Alternative rock]]
| origin = [[Abingdon-on-Thames]], England
| years_active = 1985&#8211;present
| label = [[XL Recordings]]
}}
'''Radiohead''' are an English rock band.
[[Category:English rock groups]]</text></revision></page>
<page><title>We Got It 4 Cheap</title><ns>0</ns><id>101</id><redirect title="We Got It 4 Cheap canonical"/><revision><text>#REDIRECT [[We Got It 4 Cheap canonical]]</text></revision></page>
<page><title>We Got It 4 Cheap canonical</title><ns>0</ns><id>102</id><revision><text xml:space="preserve">{{Infobox album
| genre = [[Hip hop]]
| artist = [[Clipse]]
}}
'''We Got It 4 Cheap''' is a synthetic fixture article.</text></revision></page>
<page><title>Talk:Radiohead</title><ns>1</ns><id>103</id><revision><text>Excluded namespace</text></revision></page>
<page><title>Moved Page</title><ns>0</ns><id>105</id><revision><text>Renamed while the dump was written.</text></revision></page>
<page><title>Moved Page</title><ns>0</ns><id>106</id><revision><text>Same title, newer page id.</text></revision></page>
<page><title>Unrelated Town</title><ns>0</ns><id>104</id><revision><text>A town. [[Category:Towns]]</text></revision></page>
</mediawiki>
'@
[IO.File]::WriteAllText((Join-Path $fixture 'wiki.xml'), $wiki, $utf8)
Write-Output "Prepared 20 saved HTML pages and SYNTHETIC wiki: $fixture"
