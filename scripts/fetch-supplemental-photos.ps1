param([string] $Destination = 'data/supplemental-photos')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$destinationPath = [IO.Path]::GetFullPath((Join-Path $root $Destination))
New-Item -ItemType Directory -Path $destinationPath -Force | Out-Null
$sourcePath = Join-Path $root 'src/main/resources/data/supplemental_photo_sources.csv'
$rows = Import-Csv -LiteralPath $sourcePath -Encoding UTF8
foreach ($row in $rows) {
    $target = Join-Path $destinationPath $row.file
    Invoke-WebRequest -Uri $row.imageUrl -OutFile $target -TimeoutSec 40 `
        -UserAgent 'OceanFishCourseProject/1.0 (educational biodiversity attribution)'
    $size = (Get-Item -LiteralPath $target).Length
    if ($size -eq 0 -or $size -gt 2097152) { throw "Unexpected image size for $($row.fishId)" }
}
Copy-Item -LiteralPath $sourcePath -Destination (Join-Path $destinationPath 'manifest.csv') -Force
Write-Host "Downloaded $($rows.Count) supplemental images to $destinationPath"